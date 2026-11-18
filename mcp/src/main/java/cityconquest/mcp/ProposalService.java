package cityconquest.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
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

    JsonNode submit(McpApplication.Caller caller, String tool, JsonNode args) {
        String run = identifier(caller.runId());
        Set<String> cases = ids(args.path("caseIds"), 50);
        boolean sanction = tool.equals("propose_sanction");
        Set<String> players = sanction ? ids(args.path("playerIds"), 10) : Set.of();
        String rationale = text(args, "rationale", 2000);
        String decision = sanction ? args.path("level").asText() : text(args, "pattern", 200);
        if (!enabled) throw new IllegalArgumentException("Ledger proposal API is disabled");
        validateEvidence(caller, cases, players, sanction);

        String key = digest(json.writeValueAsString(List.of(tool, cases, players, decision)));
        String budget = "cc:mcp:run:" + digest(caller.principal().getName() + ":" + run);
        // A retry reserves the same slot. The ledger must enforce Idempotency-Key durably.
        if (!Long.valueOf(1).equals(redis.execute(RESERVE, List.of(budget), key))) {
            throw new IllegalArgumentException("Run already submitted ten distinct proposals");
        }

        var proposal = json.createObjectNode().put("type", sanction ? "SANCTION" : "CASE_DISMISSAL")
                .put("rationale", rationale).put("dedupeKey", key);
        proposal.set("caseIds", json.valueToTree(cases));
        if (sanction) {
            proposal.put("level", decision);
            proposal.set("playerIds", json.valueToTree(players));
        } else {
            proposal.put("pattern", decision);
        }
        return client.propose(caller, key, proposal);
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
