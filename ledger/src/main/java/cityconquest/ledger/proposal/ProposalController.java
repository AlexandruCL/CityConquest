package cityconquest.ledger.proposal;

import java.math.BigDecimal;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import cityconquest.ledger.capture.RevertSaga;
import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.hex.Region;
import cityconquest.ledger.outbox.OutboxWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Proposals: create (a capture hold is auto-applied), approve and reject. Rules: week_2_prompt.md section 1; DETECTOR_RULE,
 * HEX_MASK and HEX_WEIGHT: alex/week_4/week_4_prompt.md section 3.
 */
@RestController
@RequestMapping("/v1/proposals")
class ProposalController {
    private static final Logger log = LoggerFactory.getLogger(ProposalController.class);
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:@#-]{1,200}");
    private static final List<String> LEVELS = List.of("WARN", "SHADOW_FLAG", "SUSPEND_24H", "SUSPEND_7D");
    private static final List<String> TYPES =
            List.of("SANCTION", "CASE_DISMISSAL", "CAPTURE_HOLD", "DETECTOR_RULE", "HEX_MASK", "HEX_WEIGHT");
    private static final List<String> RULES = List.of("TELEPORT", "SPEED", "MOCK_FLAG", "ACCURACY", "STEPS");
    private static final List<String> REASONS = List.of("TRANSIT", "UNSAFE", "PRIVATE");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,64}");
    private static final Pattern H3 = Pattern.compile("[0-9a-f]{15}");

    record Request(String type, String dedupeKey, List<String> playerIds, String level, List<String> caseIds,
            String rationale, String pattern, String playerId, Integer minutes, String caseId, String rule,
            String parameter, Double newValue, String zone, List<String> hexes, String reason, BigDecimal weight,
            String until, List<String> evidence) {}

    record Answer(String proposalId, String status, String dedupeKey, String duplicateOf) {}

    record Decision(String proposalId, String status, long version) {}

    /** A proposal row as the decision CAS returns it. */
    private record Row(String type, JsonNode payload, JsonNode evidence, long version) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;
    private final RevertSaga revertSaga;
    private final HexService hexes;

    ProposalController(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json, RevertSaga revertSaga, HexService hexes) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
        this.revertSaga = revertSaga;
        this.hexes = hexes;
    }

    /**
     * One transaction: the proposal row and its events (a hold also the capture_hold row). Validation, 409 and
     * duplicates leave nothing behind. A duplicate dedupeKey is answered 200, also when it races another insert:
     * ON CONFLICT DO NOTHING does not abort the transaction, so the existing row can be read after it.
     */
    @PostMapping
    @Transactional
    ResponseEntity<Answer> create(@RequestBody Request body,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(name = "X-Agent-Run-Id", required = false) String agentRunId) {
        validate(body, idempotencyKey);
        Optional<Answer> duplicate = duplicate(body.dedupeKey());
        if (duplicate.isPresent()) {
            return ResponseEntity.ok(duplicate.get());
        }
        boolean hold = body.type().equals("CAPTURE_HOLD");
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        if (hold) {
            // The lock serializes holds of one player; the dedupeKey is read again because a racing twin has committed by now.
            boolean player = jdbc.sql("SELECT id FROM player WHERE id = :id AND status = 'ACTIVE' FOR UPDATE").param("id", body.playerId())
                    .query(String.class).optional().isPresent();
            if (!player) {
                throw bad("unknown player " + body.playerId());
            }
            duplicate = duplicate(body.dedupeKey());
            if (duplicate.isPresent()) {
                return ResponseEntity.ok(duplicate.get());
            }
            boolean recent = jdbc.sql("SELECT EXISTS (SELECT 1 FROM capture_hold WHERE player_id = :p AND starts_at > :t)")
                    .param("p", body.playerId()).param("t", ts(now.minus(Duration.ofMinutes(60))))
                    .query(Boolean.class).single();
            if (recent) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "player " + body.playerId() + " had a capture hold in the last 60 minutes");
            }
        }

        String id = "prop_" + UUID.randomUUID();
        List<String> players = body.playerIds() == null ? List.of() : body.playerIds().stream().sorted().toList();
        List<String> cases = hold ? List.of(body.caseId()) : body.caseIds();
        List<String> cells = body.hexes() == null ? List.of() : body.hexes().stream().distinct().sorted().toList();
        ObjectNode payload = json.createObjectNode();
        String target;
        switch (body.type()) {
            case "SANCTION" -> {
                payload.set("playerIds", json.valueToTree(players));
                payload.put("level", body.level());
                target = String.join(",", players);
            }
            case "CASE_DISMISSAL" -> {
                payload.put("pattern", body.pattern());
                target = body.pattern();
            }
            case "DETECTOR_RULE" -> {
                rule(payload, body);
                target = body.rule() + "." + body.parameter() + "@" + (body.zone() == null ? "*" : body.zone());
            }
            case "HEX_MASK" -> {
                payload.set("hexes", json.valueToTree(cells));
                payload.put("reason", body.reason());
                target = String.join(",", cells);
            }
            case "HEX_WEIGHT" -> {
                payload.set("hexes", json.valueToTree(cells));
                payload.put("weight", body.weight());
                payload.put("until", Instant.parse(body.until()).toString());
                target = String.join(",", cells);
            }
            default -> {
                payload.put("playerId", body.playerId());
                payload.put("minutes", body.minutes());
                target = body.playerId();
            }
        }
        if (agentRunId != null) {
            payload.put("agentRunId", agentRunId);
        }
        String rationale = body.rationale() == null ? "" : body.rationale();
        int inserted = jdbc.sql("""
                INSERT INTO proposal (id, type, target_ref, payload, evidence, rationale, status, dedupe_key, decided_by,
                                      version, created_at)
                VALUES (:id, :type, :target, CAST(:payload AS jsonb), CAST(:evidence AS jsonb), :rationale, :status,
                        :key, :by, :version, :now)
                ON CONFLICT (dedupe_key) DO NOTHING""")
                .param("id", id).param("type", body.type()).param("target", target)
                .param("payload", json.writeValueAsString(payload))
                .param("evidence", json.writeValueAsString(body.type().equals("HEX_WEIGHT")
                        ? json.createObjectNode().set("evidence", json.valueToTree(body.evidence()))
                        : json.createObjectNode().set("caseIds", json.valueToTree(cases))))
                .param("rationale", rationale).param("status", hold ? "APPLIED" : "PENDING").param("key", body.dedupeKey())
                .param("by", hold ? "ledger:auto" : null).param("version", hold ? 3 : 1).param("now", ts(now))
                .update();
        if (inserted == 0) {
            return ResponseEntity.ok(duplicate(body.dedupeKey()).orElseThrow());
        }

        ObjectNode created = event("ProposalCreated", id, body.type(), 1, "PENDING", now);
        created.put("dedupeKey", body.dedupeKey());
        switch (body.type()) {
            case "SANCTION" -> {
                created.set("playerIds", json.valueToTree(players));
                created.put("level", body.level());
            }
            case "CASE_DISMISSAL" -> created.put("pattern", body.pattern());
            case "DETECTOR_RULE" -> rule(created, body);
            case "HEX_MASK" -> {
                created.set("hexes", json.valueToTree(cells));
                created.put("reason", body.reason());
            }
            case "HEX_WEIGHT" -> {
                created.set("hexes", json.valueToTree(cells));
                created.put("weight", body.weight());
                created.put("until", payload.path("until").asString());
                created.set("evidence", json.valueToTree(body.evidence()));
            }
            default -> {
                created.put("playerId", body.playerId());
                created.put("minutes", body.minutes());
            }
        }
        if (cases != null) {
            created.set("caseIds", json.valueToTree(cases));
        }
        created.put("rationale", rationale);
        if (agentRunId != null) {
            created.put("agentRunId", agentRunId);
        }
        outbox.append("ProposalCreated", id, id, 1, created);

        if (hold) {
            Instant until = now.plus(Duration.ofMinutes(body.minutes()));
            jdbc.sql("INSERT INTO capture_hold (player_id, until, proposal_id, starts_at) VALUES (:p, :until, :id, :starts)")
                    .param("p", body.playerId()).param("until", ts(until)).param("id", id).param("starts", ts(now)).update();
            ObjectNode approved = event("ProposalApproved", id, body.type(), 2, "APPROVED", now);
            approved.put("decidedBy", "ledger:auto");
            outbox.append("ProposalApproved", id, id, 2, approved);
            ObjectNode applied = event("ProposalApplied", id, body.type(), 3, "APPLIED", now);
            applied.set("outcome", json.createObjectNode().put("holdUntil", until.toString()));
            outbox.append("ProposalApplied", id, id, 3, applied);

            ObjectNode held = json.createObjectNode();
            held.put("type", "CaptureHoldApplied");
            held.put("aggregateId", body.playerId());
            held.put("aggregateVersion", now.getEpochSecond());
            held.put("playerId", body.playerId());
            held.put("proposalId", id);
            held.put("minutes", body.minutes());
            held.put("startsAt", now.toString());
            held.put("until", until.toString());
            outbox.append("CaptureHoldApplied", body.playerId(), body.playerId(), now.getEpochSecond(), held);
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new Answer(id, hold ? "APPLIED" : "PENDING", body.dedupeKey(), null));
    }

    /** One transaction: CAS PENDING to APPROVED, apply, APPLIED; a 404 or 409 throws before any write. */
    @PostMapping("/{id}/approve")
    @Transactional
    Decision approve(Principal principal, @PathVariable String id) {
        String caller = principal.getName();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Row row = decide(id, "APPROVED", caller);
        ObjectNode approved = event("ProposalApproved", id, row.type(), row.version(), "APPROVED", now);
        approved.put("decidedBy", caller);

        ObjectNode outcome = json.createObjectNode();
        switch (row.type()) {
            case "SANCTION" -> {
                String level = row.payload().path("level").asString();
                Instant ends = switch (level) {
                    case "SUSPEND_24H" -> now.plus(Duration.ofHours(24));
                    case "SUSPEND_7D" -> now.plus(Duration.ofDays(7));
                    default -> null;
                };
                ArrayNode sanctioned = outcome.putArray("sanctionedPlayers");
                List<String> players = new ArrayList<>();
                row.payload().path("playerIds").forEach(p -> players.add(p.asString()));
                players.sort(null); // one fixed lock order, so two approvals that share players cannot deadlock
                for (String player : players) {
                    long sanctionVersion = jdbc.sql("""
                            UPDATE player SET sanction_version = sanction_version + 1 WHERE id = :id
                            RETURNING sanction_version""").param("id", player).query(Long.class).single();
                    String sanctionId = "san_" + UUID.randomUUID();
                    jdbc.sql("""
                            INSERT INTO sanction (id, player_id, level, starts_at, ends_at, proposal_id)
                            VALUES (:id, :player, :level, :starts, :ends, :proposal)""")
                            .param("id", sanctionId).param("player", player).param("level", level)
                            .param("starts", ts(now)).param("ends", ends == null ? null : ts(ends)).param("proposal", id)
                            .update();
                    ObjectNode sanction = json.createObjectNode();
                    sanction.put("type", "PlayerSanctioned");
                    sanction.put("aggregateId", player);
                    sanction.put("aggregateVersion", sanctionVersion);
                    sanction.put("playerId", player);
                    sanction.put("sanctionVersion", sanctionVersion);
                    sanction.put("level", level);
                    sanction.put("sanctionId", sanctionId);
                    sanction.put("proposalId", id);
                    sanction.put("startsAt", now.toString());
                    if (ends == null) {
                        sanction.putNull("endsAt");
                    } else {
                        sanction.put("endsAt", ends.toString());
                    }
                    outbox.append("PlayerSanctioned", player, player, sanctionVersion, sanction);
                    sanctioned.add(player);
                }
                revertSaga.run(id, players, now);
            }
            case "CASE_DISMISSAL" -> outcome.set("dismissedCases", row.evidence().path("caseIds"));
            case "DETECTOR_RULE" -> {
                // fairplay-detector reads these four from the outcome (fairplay/README.md)
                outcome.set("rule", row.payload().path("rule"));
                outcome.set("parameter", row.payload().path("parameter"));
                outcome.set("newValue", row.payload().path("newValue"));
                outcome.set("zone", row.payload().path("zone"));
            }
            case "HEX_MASK" -> {
                String reason = row.payload().path("reason").asString();
                apply(() -> hexes.setMasked(strings(row.payload().path("hexes")), true, reason, id));
                outcome.set("maskedHexes", row.payload().path("hexes"));
                outcome.put("reason", reason);
            }
            case "HEX_WEIGHT" -> {
                BigDecimal weight = row.payload().path("weight").decimalValue();
                Instant until = Instant.parse(row.payload().path("until").asString());
                apply(() -> hexes.setWeight(strings(row.payload().path("hexes")), weight, until, id));
                outcome.set("weightedHexes", row.payload().path("hexes"));
                outcome.put("weight", weight);
                outcome.put("until", until.toString());
            }
            default -> throw new IllegalStateException("a " + row.type() + " proposal is never PENDING");
        }

        long applied = row.version() + 1;
        jdbc.sql("UPDATE proposal SET status = 'APPLIED', version = :v WHERE id = :id").param("v", applied).param("id", id)
                .update();
        outbox.append("ProposalApproved", id, id, row.version(), approved);
        ObjectNode done = event("ProposalApplied", id, row.type(), applied, "APPLIED", now);
        done.set("outcome", outcome);
        outbox.append("ProposalApplied", id, id, applied, done);
        log.info("proposal {} ({}) approved, status APPLIED, by {}", id, row.type(), caller);
        return new Decision(id, "APPLIED", applied);
    }

    @PostMapping("/{id}/reject")
    @Transactional
    Decision reject(Principal principal, @PathVariable String id) {
        String caller = principal.getName();
        Row row = decide(id, "REJECTED", caller);
        ObjectNode rejected = event("ProposalRejected", id, row.type(), row.version(), "REJECTED",
                Instant.now().truncatedTo(ChronoUnit.MILLIS));
        rejected.put("decidedBy", caller);
        outbox.append("ProposalRejected", id, id, row.version(), rejected);
        log.info("proposal {} ({}) rejected, status REJECTED, by {}", id, row.type(), caller);
        return new Decision(id, "REJECTED", row.version());
    }

    record Released(String proposalId, String playerId, Instant until) {}

    /**
     * Ends a running hold now. The player row is locked first, whatever its status, and "now" is taken after the lock, so
     * two releases at once give one 200 and one 409. The proposal row stays as it is.
     */
    @PostMapping("/{id}/release")
    @Transactional
    Released release(Principal principal, @PathVariable String id) {
        String caller = principal.getName();
        Optional<String> type = jdbc.sql("SELECT type FROM proposal WHERE id = :id").param("id", id).query(String.class).optional();
        if (type.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no proposal " + id);
        }
        String player = jdbc.sql("SELECT player_id FROM capture_hold WHERE proposal_id = :id").param("id", id)
                .query(String.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "proposal " + id + " is a " + type.get() + ", not a capture hold"));
        jdbc.sql("SELECT id FROM player WHERE id = :id FOR UPDATE").param("id", player).query(String.class).optional();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        // starts_at <= now < until: only a running hold; the primary key is (player_id, until), so the row is picked by proposal
        Instant starts = jdbc.sql("""
                UPDATE capture_hold SET until = :now WHERE proposal_id = :id AND starts_at <= :now AND until > :now
                RETURNING starts_at""").param("now", ts(now)).param("id", id)
                .query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant()).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "the capture hold of proposal " + id + " is not running"));
        long version = Math.max(now.getEpochSecond(), starts.getEpochSecond() + 1);
        ObjectNode released = json.createObjectNode();
        released.put("type", "CaptureHoldReleased");
        released.put("aggregateId", player);
        released.put("aggregateVersion", version);
        released.put("playerId", player);
        released.put("proposalId", id);
        released.put("startsAt", starts.toString());
        released.put("releasedAt", now.toString());
        released.put("releasedBy", caller);
        outbox.append("CaptureHoldReleased", player, player, version, released);
        log.info("capture hold of proposal {} for {} released by {}", id, player, caller);
        return new Released(id, player, now);
    }

    /** The CAS: zero rows means no such proposal (404) or one that is not PENDING any more (409). */
    private Row decide(String id, String status, String caller) {
        Optional<Row> row = jdbc.sql("""
                UPDATE proposal SET status = :status, decided_by = :by, version = version + 1
                WHERE id = :id AND status = 'PENDING'
                RETURNING type, payload::text, evidence::text, version""")
                .param("status", status).param("by", caller).param("id", id)
                .query((rs, n) -> new Row(rs.getString(1), json.readTree(rs.getString(2)), json.readTree(rs.getString(3)),
                        rs.getLong(4)))
                .optional();
        if (row.isPresent()) {
            return row.get();
        }
        String current = jdbc.sql("SELECT status FROM proposal WHERE id = :id").param("id", id).query(String.class)
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no proposal " + id));
        throw new ResponseStatusException(HttpStatus.CONFLICT, "proposal " + id + " is " + current + ", not PENDING");
    }

    private void rule(ObjectNode node, Request body) {
        node.put("rule", body.rule());
        node.put("parameter", body.parameter());
        node.put("newValue", body.newValue());
        node.put("zone", body.zone());
    }

    /** HexService checks the hexes again at approval; a weight whose until has passed since creation cannot apply (409). */
    private static void apply(Runnable change) {
        try {
            change.run();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "the proposal cannot be applied: " + e.getMessage());
        }
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }

    private Optional<Answer> duplicate(String dedupeKey) {
        return jdbc.sql("SELECT id, status FROM proposal WHERE dedupe_key = :key").param("key", dedupeKey)
                .query((rs, n) -> new Answer(rs.getString(1), rs.getString(2), dedupeKey, rs.getString(1))).optional();
    }

    private ObjectNode event(String type, String id, String proposalType, long version, String status, Instant now) {
        ObjectNode e = json.createObjectNode();
        e.put("type", type);
        e.put("aggregateId", id);
        e.put("aggregateVersion", version);
        e.put("proposalId", id);
        e.put("proposalType", proposalType);
        e.put("status", status);
        e.put("occurredAt", now.toString());
        return e;
    }

    private void validate(Request b, String idempotencyKey) {
        if (b == null || b.type() == null || !TYPES.contains(b.type())) {
            throw bad("type must be one of " + TYPES);
        }
        if (b.dedupeKey() == null || !KEY.matcher(b.dedupeKey()).matches()) {
            throw bad("dedupeKey must match [A-Za-z0-9._:@#-]{1,200}");
        }
        if (idempotencyKey != null && !idempotencyKey.equals(b.dedupeKey())) {
            throw bad("Idempotency-Key must equal dedupeKey");
        }
        String rationale = b.rationale();
        if (rationale != null && rationale.length() > 2000) {
            throw bad("rationale must be at most 2000 characters");
        }
        switch (b.type()) {
            case "SANCTION" -> {
                List<String> ids = b.playerIds();
                if (ids == null || ids.isEmpty() || ids.size() > 10 || ids.stream().anyMatch(i -> i == null || i.isBlank())) {
                    throw bad("playerIds must hold 1 to 10 player ids");
                }
                if (ids.stream().distinct().count() != ids.size()) {
                    throw bad("playerIds must not repeat an id");
                }
                if (b.level() == null || !LEVELS.contains(b.level())) {
                    throw bad("level must be one of " + LEVELS);
                }
                cases(b.caseIds(), 50);
                if (rationale == null || rationale.isBlank()) {
                    throw bad("rationale must not be blank");
                }
                long known = jdbc.sql("SELECT count(*) FROM player WHERE id IN (:ids) AND status = 'ACTIVE'").param("ids", ids)
                        .query(Long.class).single();
                if (known != ids.size()) {
                    throw bad("playerIds name a player that does not exist");
                }
            }
            case "CASE_DISMISSAL" -> {
                cases(b.caseIds(), 50);
                if (b.pattern() == null || b.pattern().isBlank() || b.pattern().length() > 200) {
                    throw bad("pattern must be 1 to 200 characters");
                }
                if (rationale == null || rationale.isBlank()) {
                    throw bad("rationale must not be blank");
                }
            }
            case "DETECTOR_RULE" -> {
                if (b.rule() == null || !RULES.contains(b.rule())) {
                    throw bad("rule must be one of " + RULES);
                }
                if (b.parameter() == null || !NAME.matcher(b.parameter()).matches()) {
                    throw bad("parameter must match [A-Za-z0-9_]{1,64}");
                }
                if (b.newValue() == null || !Double.isFinite(b.newValue()) || b.newValue() <= 0) {
                    throw bad("newValue must be a positive number");
                }
                if (b.zone() != null && !NAME.matcher(b.zone()).matches()) {
                    throw bad("zone must be null or match [A-Za-z0-9_]{1,64}");
                }
                cases(b.caseIds(), 50);
            }
            case "HEX_MASK" -> {
                hexes(b.hexes());
                if (b.reason() == null || !REASONS.contains(b.reason())) {
                    throw bad("reason must be one of " + REASONS);
                }
                cases(b.caseIds(), 50);
            }
            case "HEX_WEIGHT" -> {
                hexes(b.hexes());
                BigDecimal w = b.weight();
                if (w == null || w.compareTo(new BigDecimal("0.25")) < 0 || w.compareTo(new BigDecimal(3)) > 0
                        || w.stripTrailingZeros().scale() > 2) {
                    throw bad("weight must be 0.25 to 3 with at most 2 decimals");
                }
                Instant until;
                try {
                    until = b.until() == null ? null : Instant.parse(b.until());
                } catch (DateTimeParseException e) {
                    until = null;
                }
                if (until == null || !until.isAfter(Instant.now())) {
                    throw bad("until must be a future UTC instant");
                }
                List<String> ev = b.evidence();
                if (ev == null || ev.isEmpty() || ev.size() > 50 || ev.stream().anyMatch(e -> e == null || e.isBlank())) {
                    throw bad("evidence must hold 1 to 50 entries");
                }
            }
            default -> {
                if (b.playerId() == null || b.playerId().isBlank()) {
                    throw bad("playerId must not be blank");
                }
                if (b.minutes() == null || b.minutes() < 1 || b.minutes() > 10) {
                    throw bad("minutes must be 1 to 10");
                }
                if (b.caseId() == null || b.caseId().isBlank()) {
                    throw bad("caseId must not be blank");
                }
            }
        }
    }

    private static void hexes(List<String> hexes) {
        if (hexes == null || hexes.isEmpty() || hexes.size() > 30) {
            throw bad("hexes must hold 1 to 30 h3 cells");
        }
        for (String h : hexes) {
            if (h == null || !H3.matcher(h).matches()) {
                throw bad("not an h3 index: " + h);
            }
            try {
                Region.of(h);
            } catch (IllegalArgumentException e) {
                throw bad(e.getMessage());
            }
        }
    }

    private static void cases(List<String> cases, int max) {
        if (cases == null || cases.isEmpty() || cases.size() > max || cases.stream().anyMatch(c -> c == null || c.isBlank())) {
            throw bad("caseIds must hold 1 to " + max + " case ids");
        }
    }

    private static ResponseStatusException bad(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    private static OffsetDateTime ts(Instant t) {
        return t.atOffset(ZoneOffset.UTC);
    }
}
