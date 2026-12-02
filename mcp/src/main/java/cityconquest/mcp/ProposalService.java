package cityconquest.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class ProposalService {
    private static final RedisScript<Long> RESERVE = RedisScript.of("""
            if redis.call('SISMEMBER', KEYS[1], ARGV[1]) == 1 then return 1 end
            if redis.call('SCARD', KEYS[1]) >= 10 then return 0 end
            redis.call('SADD', KEYS[1], ARGV[1])
            redis.call('EXPIRE', KEYS[1], 86400)
            return 1
            """, Long.class);

    private final ArenaClients client;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final boolean enabled;

    ProposalService(ArenaClients client, StringRedisTemplate redis, JsonMapper json,
            @Value("${arena.proposals-enabled}") boolean enabled) {
        this.client = client;
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
    }

    /** The ledger proposal type of each propose tool. */
    static final Map<String, String> TYPES = Map.of(
            "propose_sanction", "SANCTION", "propose_case_dismissal", "CASE_DISMISSAL",
            "propose_capture_hold", "CAPTURE_HOLD", "propose_detector_rule", "DETECTOR_RULE",
            "propose_hex_mask", "HEX_MASK", "propose_hex_weight", "HEX_WEIGHT");

    /** Default threshold of each rule parameter W2 lets a proposal change; newValue stays within half to double (Alex, W3 D1). */
    static final Map<String, Map<String, Double>> RULE_DEFAULTS = Map.of(
            "TELEPORT", Map.of("teleportM", 1000.0, "teleportWithinMs", 30000.0, "accuracyGateM", 40.0),
            "SPEED", Map.of("speedKmh", 20.0, "speedForMs", 60000.0),
            "MOCK_FLAG", Map.of("mockPositions", 3.0),
            "ACCURACY", Map.of("accuracyGateM", 40.0, "accuracyJumps", 3.0, "accuracyJumpM", 100.0),
            "STEPS", Map.of("stepsMinDistanceM", 300.0, "stepLengthM", 0.75, "stepsShare", 0.25));

    JsonNode submit(McpApplication.Caller caller, String tool, JsonNode args) {
        String run = identifier(caller.runId());
        String type = TYPES.get(tool);
        if (type == null) throw new IllegalArgumentException("Unknown propose tool");
        var proposal = json.createObjectNode().put("type", type);
        Set<String> cases;
        Set<String> players = Set.of();
        Object decision;
        switch (type) {
            case "SANCTION" -> {
                cases = ids(args.path("caseIds"), 50);
                players = ids(args.path("playerIds"), 10);
                decision = args.path("level").asText();
                proposal.put("level", (String) decision).put("rationale", text(args, "rationale", 2000));
                proposal.set("playerIds", json.valueToTree(players));
                proposal.set("caseIds", json.valueToTree(cases));
            }
            case "CASE_DISMISSAL" -> {
                cases = ids(args.path("caseIds"), 50);
                decision = text(args, "pattern", 200);
                proposal.put("pattern", (String) decision).put("rationale", text(args, "rationale", 2000));
                proposal.set("caseIds", json.valueToTree(cases));
            }
            case "CAPTURE_HOLD" -> {
                String player = identifier(args.path("playerId").asText(null));
                String caseId = identifier(args.path("caseId").asText(null));
                int minutes = integer(args, "minutes", 1, 10);
                cases = Set.of(caseId);
                players = Set.of(player);
                decision = String.valueOf(minutes);
                proposal.put("playerId", player).put("minutes", minutes).put("caseId", caseId)
                        .put("rationale", optionalText(args, "rationale"));
            }
            case "DETECTOR_RULE" -> {
                String rule = args.path("rule").asText();
                String parameter = args.path("parameter").asText();
                Double fallback = RULE_DEFAULTS.getOrDefault(rule, Map.of()).get(parameter);
                if (fallback == null) throw new IllegalArgumentException("Rule " + rule + " has no parameter " + parameter);
                double value = number(args, "newValue", fallback / 2, fallback * 2);
                String zone = args.hasNonNull("zone") ? identifier(args.path("zone").asText()) : null;
                cases = ids(args.path("evidence"), 50);
                decision = String.join("|", rule, parameter, String.valueOf(value), zone == null ? "*" : zone);
                proposal.put("rule", rule).put("parameter", parameter).put("newValue", value).put("zone", zone)
                        .put("rationale", optionalText(args, "rationale"));
                proposal.set("caseIds", json.valueToTree(cases));
            }
            case "HEX_MASK" -> {
                Set<String> hexes = hexes(args.path("hexes"));
                String reason = args.path("reason").asText();
                if (!Set.of("TRANSIT", "UNSAFE", "PRIVATE").contains(reason)) throw new IllegalArgumentException("Invalid reason");
                cases = ids(args.path("evidence"), 50);
                decision = String.join("|", String.join(",", hexes), reason);
                proposal.put("reason", reason);
                proposal.set("hexes", json.valueToTree(hexes));
                proposal.set("caseIds", json.valueToTree(cases));
            }
            default -> { // HEX_WEIGHT
                Set<String> hexes = hexes(args.path("hexes"));
                double weight = number(args, "weight", 0.25, 3);
                Instant until = future(args, "until");
                // Evidence is the weighted cells themselves or case IDs; only case IDs are read back from arena-query.
                Set<String> evidence = ids(args.path("evidence"), 50);
                cases = new TreeSet<>(evidence);
                cases.removeIf(hexes::contains);
                decision = String.join("|", String.join(",", hexes), String.valueOf(weight), until.toString());
                proposal.put("weight", weight).put("until", until.toString());
                proposal.set("hexes", json.valueToTree(hexes));
                proposal.set("evidence", json.valueToTree(evidence));
            }
        }
        if (!enabled) throw new IllegalArgumentException("Ledger proposal API is disabled");
        validateEvidence(caller, cases, players, !players.isEmpty());

        // The digest of the arguments holds the run budget; the caller's own key, when given, is the ledger's key.
        String digest = digest(json.writeValueAsString(List.of(tool, cases, players, decision)));
        String key = args.hasNonNull("dedupeKey") ? ledgerKey(args.path("dedupeKey").asText()) : digest;
        String budget = "cc:mcp:run:" + digest(caller.principal().getName() + ":" + run);
        // A retry reserves the same slot. The ledger must enforce Idempotency-Key durably.
        if (!Long.valueOf(1).equals(redis.execute(RESERVE, List.of(budget), digest))) {
            throw new IllegalArgumentException("Run already submitted ten distinct proposals");
        }
        proposal.put("dedupeKey", key);
        return client.propose(caller, key, proposal);
    }

    /**
     * The caller's dedupe_key in a form the ledger accepts today.
     * shortcut: @ is sent as . and # as -, until W1 widens the ledger's dedupeKey pattern to take them.
     */
    static String ledgerKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9._:@#-]{1,200}")) throw new IllegalArgumentException("Invalid dedupeKey");
        return key.replace('@', '.').replace('#', '-');
    }

    private static Set<String> hexes(JsonNode node) {
        if (!node.isArray() || node.isEmpty() || node.size() > 30) throw new IllegalArgumentException("Invalid number of hexes");
        Set<String> hexes = new TreeSet<>();
        for (JsonNode hex : node) {
            if (!hex.asText().matches("[0-9a-f]{15}") || !hexes.add(hex.asText())) throw new IllegalArgumentException("Invalid hex");
        }
        return hexes;
    }

    private static int integer(JsonNode args, String field, int min, int max) {
        JsonNode value = args.path(field);
        if (!value.isIntegralNumber() || value.asInt() < min || value.asInt() > max)
            throw new IllegalArgumentException(field + " must be an integer in [" + min + "," + max + "]");
        return value.asInt();
    }

    private static double number(JsonNode args, String field, double min, double max) {
        JsonNode value = args.path(field);
        if (!value.isNumber() || value.asDouble() < min || value.asDouble() > max)
            throw new IllegalArgumentException(field + " must be in [" + min + "," + max + "]");
        return value.asDouble();
    }

    private static Instant future(JsonNode args, String field) {
        Instant value;
        try {
            value = Instant.parse(args.path(field).asText());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        if (!value.isAfter(Instant.now())) throw new IllegalArgumentException(field + " must be in the future");
        return value;
    }

    private static String optionalText(JsonNode args, String field) {
        String value = args.path(field).asText("");
        if (value.length() > 2000) throw new IllegalArgumentException("Invalid " + field);
        return value;
    }

    private void validateEvidence(McpApplication.Caller caller, Set<String> cases, Set<String> players, boolean sanction) {
        var verifiedPlayers = new HashSet<String>();
        for (String id : cases) {
            JsonNode evidence;
            try {
                evidence = client.query(caller, "/v1/cases/{id}", id);
            } catch (HttpClientErrorException.NotFound e) {
                throw new IllegalArgumentException("Unknown case evidence");
            }
            if (evidence == null || !id.equals(evidence.path("caseId").asText()) ||
                    !evidence.path("evidenceIds").isArray() || evidence.path("evidenceIds").isEmpty()) {
                throw new IllegalArgumentException("Case has no verified evidence");
            }
            verifiedPlayers.add(evidence.path("playerId").asText());
        }
        if (sanction && !verifiedPlayers.equals(players))
            throw new IllegalArgumentException("Evidence must cover exactly the proposed players");
    }

    static String identifier(String id) {
        if (id == null || !id.matches("[A-Za-z0-9._:-]{1,180}"))
            throw new IllegalArgumentException("Invalid or missing identifier");
        return id;
    }

    private static Set<String> ids(JsonNode node, int limit) {
        if (!node.isArray() || node.isEmpty() || node.size() > limit)
            throw new IllegalArgumentException("Invalid number of identifiers");
        Set<String> ids = new TreeSet<>();
        for (JsonNode id : node) {
            if (!ids.add(identifier(id.asText()))) throw new IllegalArgumentException("Duplicate identifier");
        }
        return ids;
    }

    private static String text(JsonNode args, String field, int max) {
        String value = args.path(field).asText();
        if (value.isBlank() || value.length() > max) throw new IllegalArgumentException("Invalid " + field);
        return value;
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
