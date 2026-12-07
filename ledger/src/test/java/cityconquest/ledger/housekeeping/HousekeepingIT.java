package cityconquest.ledger.housekeeping;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.hex.Region;
import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The minute job: ProposalExpired after 7 days PENDING, and the weight reset 5 minutes after bonus_until. Players are "hk_*",
 * hexes "89fe4...". The schedule is off in the shared setup; the steps are called with a fixed now close to the real one, and
 * proposals are made old by moving created_at back, never by passing a future now (expire sees every PENDING proposal).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class HousekeepingIT extends LedgerIntegrationTest {
    private static final String PROPOSER = "Bearer dev-mcp-proposer";
    private static final String MODERATOR = "Bearer dev-moderator";

    @Value("${local.server.port}") int port;
    @Autowired HousekeepingJob job;
    @Autowired ProposalExpiry expiry;
    @Autowired HexService hexes;

    // ---- proposals ----

    /** A fresh player and a PENDING SANCTION for it, created over HTTP as the agent; created_at is moved back by {@code age}. */
    private String pending(String player, Instant now, java.time.Duration age) throws Exception {
        jdbc.sql("INSERT INTO player (id, handle, team_id, sanction_version, joined_at) VALUES (:id, :id, 'BLUE', 0, now())")
                .param("id", player).update();
        ObjectNode body = json.createObjectNode();
        body.put("type", "SANCTION");
        body.putArray("playerIds").add(player);
        body.put("level", "WARN");
        body.putArray("caseIds").add("case_" + UUID.randomUUID());
        body.put("rationale", "Teleports with mock location");
        body.put("dedupeKey", "hk-" + UUID.randomUUID());
        var created = new Http(port).call("POST", "/v1/proposals", PROPOSER, body.toString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = json.readTree(created.body()).path("proposalId").asString();
        jdbc.sql("UPDATE proposal SET created_at = :t WHERE id = :id").param("t", Timestamp.from(now.minus(age))).param("id", id).update();
        return id;
    }

    private static String hkPlayer() {
        return "hk_" + UUID.randomUUID();
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS); // created_at has microseconds
    }

    private Map<String, Object> proposal(String id) {
        return jdbc.sql("SELECT status, version, decided_by FROM proposal WHERE id = :id").param("id", id).query().singleRow();
    }

    private List<JsonNode> expired(String id) {
        return jdbc.sql("SELECT payload::text FROM domain_event WHERE type = 'ProposalExpired' AND aggregate_id = :id ORDER BY seq")
                .param("id", id).query(String.class).list().stream().map(json::readTree).toList();
    }

    private int decide(String id, String action) throws Exception {
        return new Http(port).call("POST", "/v1/proposals/" + id + "/" + action, MODERATOR, null).statusCode();
    }

    @Test
    void pendingProposalOlderThanSevenDaysExpires() throws Exception {
        Instant now = now();
        String exactly = pending(hkPlayer(), now, java.time.Duration.ofDays(7)); // not strictly older: stays
        String old = pending(hkPlayer(), now, java.time.Duration.ofDays(7).plusMillis(1));

        int n = expiry.expire(now);

        assertThat(n).isGreaterThanOrEqualTo(1);
        assertThat(proposal(exactly)).containsEntry("status", "PENDING").containsEntry("version", 1L);
        assertThat(expired(exactly)).isEmpty();
        assertThat(proposal(old)).containsEntry("status", "EXPIRED").containsEntry("version", 2L).containsEntry("decided_by", null);
        List<JsonNode> events = expired(old);
        assertThat(events).hasSize(1);
        JsonNode e = events.getFirst();
        assertThat(new TreeSet<>(e.propertyNames())).isEqualTo(new TreeSet<>(Fixtures.read("proposal-expired").propertyNames()));
        assertThat(e.path("type").asString()).isEqualTo("ProposalExpired");
        assertThat(e.path("eventId").asString()).isNotBlank();
        assertThat(e.path("aggregateId").asString()).isEqualTo(old);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(e.path("proposalId").asString()).isEqualTo(old);
        assertThat(e.path("proposalType").asString()).isEqualTo("SANCTION");
        assertThat(e.path("status").asString()).isEqualTo("EXPIRED");
        assertThat(e.path("occurredAt").asString()).isEqualTo(now.truncatedTo(ChronoUnit.MILLIS).toString());
        assertThat(e.path("ledgerTs").asString()).endsWith("Z");
        var row = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = 'ProposalExpired' AND aggregate_id = :id")
                .param("id", old).query().singleRow();
        assertThat(row).containsEntry("key", old).containsEntry("aggregate_id", old).containsEntry("aggregate_version", 2L);

        assertThat(expiry.expire(now)).isZero(); // a second run finds nothing new
        assertThat(expired(old)).hasSize(1);
    }

    @Test
    void youngerAndDecidedProposalsStay() throws Exception {
        Instant now = now();
        java.time.Duration eight = java.time.Duration.ofDays(8);
        String young = pending(hkPlayer(), now, java.time.Duration.ofDays(1));
        String rejected = pending(hkPlayer(), now, java.time.Duration.ofMinutes(1));
        String applied = pending(hkPlayer(), now, java.time.Duration.ofMinutes(1));
        assertThat(decide(rejected, "reject")).isEqualTo(200);
        assertThat(decide(applied, "approve")).isEqualTo(200);
        for (String id : List.of(rejected, applied)) {
            jdbc.sql("UPDATE proposal SET created_at = :t WHERE id = :id").param("t", Timestamp.from(now.minus(eight))).param("id", id).update();
        }
        var rejectedBefore = proposal(rejected);
        var appliedBefore = proposal(applied);
        assertThat(rejectedBefore).containsEntry("status", "REJECTED");
        assertThat(appliedBefore).containsEntry("status", "APPLIED");

        expiry.expire(now);

        assertThat(proposal(young)).containsEntry("status", "PENDING").containsEntry("version", 1L);
        assertThat(proposal(rejected)).isEqualTo(rejectedBefore);
        assertThat(proposal(applied)).isEqualTo(appliedBefore);
        for (String id : List.of(young, rejected, applied)) {
            assertThat(expired(id)).as(id).isEmpty();
        }
    }

    @Test
    void approveAfterExpiryReturns409() throws Exception {
        Instant now = now();
        String player = hkPlayer();
        String id = pending(player, now, java.time.Duration.ofDays(8));
        expiry.expire(now);
        assertThat(proposal(id)).containsEntry("status", "EXPIRED");
        long events = count("domain_event");

        assertThat(decide(id, "approve")).isEqualTo(409);
        assertThat(decide(id, "reject")).isEqualTo(409);

        assertThat(proposal(id)).containsEntry("status", "EXPIRED").containsEntry("version", 2L).containsEntry("decided_by", null);
        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(count("sanction WHERE player_id = '" + player + "'")).isZero();
    }

    private void hex(String h3, String team, long version, String weight, boolean masked, Instant bonusUntil) {
        jdbc.sql("""
                INSERT INTO hex (h3, owner_team, owner_version, weight, masked, bonus_until)
                VALUES (:h3, :team, :v, :w, :m, :until)""")
                .param("h3", h3).param("team", team).param("v", version).param("w", new BigDecimal(weight)).param("m", masked)
                .param("until", bonusUntil == null ? null : Timestamp.from(bonusUntil)).update();
    }

    private Map<String, Object> hexRow(String h3) {
        return jdbc.sql("SELECT owner_team, owner_version, weight, masked, bonus_until FROM hex WHERE h3 = :h").param("h", h3)
                .query().singleRow();
    }

    @Test
    void expiredWeightGoesBackToOneWithItsEvents() throws Exception {
        Instant now = now();
        String a = "89fe4000000001f";
        String b = "89fe4000000002f";
        hex(a, "BLUE", 4, "2.5", true, now.minus(6, ChronoUnit.MINUTES));
        hex(b, null, 7, "0.5", false, now.minus(1, ChronoUnit.HOURS));
        String proposal = pending(hkPlayer(), now, java.time.Duration.ofDays(8)); // the same tick expires it

        job.tick(now);

        Map<String, Object> rowA = hexRow(a);
        assertThat((BigDecimal) rowA.get("weight")).isEqualByComparingTo("1");
        assertThat(rowA).containsEntry("owner_team", "BLUE").containsEntry("owner_version", 5L).containsEntry("masked", true)
                .containsEntry("bonus_until", null);
        Map<String, Object> rowB = hexRow(b);
        assertThat((BigDecimal) rowB.get("weight")).isEqualByComparingTo("1");
        assertThat(rowB).containsEntry("owner_team", null).containsEntry("owner_version", 8L).containsEntry("masked", false)
                .containsEntry("bonus_until", null);

        List<JsonNode> changed = outbox("HexWeightChanged");
        assertThat(changed).hasSize(2); // h3 order: a, then b
        assertChanged(changed.get(0), a, "BLUE", 5, "2.5");
        assertChanged(changed.get(1), b, null, 8, "0.5");
        List<JsonNode> owners = outbox("HexOwner");
        assertThat(owners).hasSize(2);
        assertThat(owners.get(0)).isEqualTo(json.readTree(
                "{\"h3\":\"%s\",\"ownerTeam\":\"BLUE\",\"ownerVersion\":5,\"weight\":1,\"masked\":true}".formatted(a)));
        assertThat(owners.get(1)).isEqualTo(json.readTree(
                "{\"h3\":\"%s\",\"ownerTeam\":null,\"ownerVersion\":8,\"weight\":1,\"masked\":false}".formatted(b)));
        for (String h3 : List.of(a, b)) {
            long v = (Long) hexRow(h3).get("owner_version");
            var changedRow = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = 'HexWeightChanged' AND aggregate_id = :h")
                    .param("h", h3).query().singleRow();
            assertThat(changedRow).containsEntry("key", Region.of(h3)).containsEntry("aggregate_version", v);
            var ownerRow = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = 'HexOwner' AND aggregate_id = :h")
                    .param("h", h3).query().singleRow();
            assertThat(ownerRow).containsEntry("key", h3).containsEntry("aggregate_version", v);
        }
        assertThat(jdbc.sql("SELECT type FROM domain_event WHERE type LIKE 'Hex%' ORDER BY seq").query(String.class).list())
                .containsExactly("HexWeightChanged", "HexOwner", "HexWeightChanged", "HexOwner");

        // tick runs both steps under one new traceparent
        assertThat(proposal(proposal)).containsEntry("status", "EXPIRED");
        assertThat(expired(proposal)).hasSize(1);
        // (ProposalCreated came from the HTTP call, with a traceparent of its own)
        List<String> traces = jdbc.sql("SELECT DISTINCT traceparent FROM domain_event WHERE type IN ('ProposalExpired', 'HexWeightChanged', 'HexOwner')")
                .query(String.class).list();
        assertThat(traces).hasSize(1);
        assertThat(traces.getFirst()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
    }

    private void assertChanged(JsonNode e, String h3, String team, long version, String previous) {
        assertThat(e.path("type").asString()).isEqualTo("HexWeightChanged");
        assertThat(e.path("eventId").asString()).isNotBlank();
        assertThat(e.path("aggregateId").asString()).isEqualTo(h3);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(version);
        assertThat(e.path("h3").asString()).isEqualTo(h3);
        assertThat(e.path("region").asString()).isEqualTo(Region.of(h3));
        assertThat(e.path("weight").decimalValue()).isEqualByComparingTo("1");
        assertThat(e.path("previousWeight").decimalValue()).isEqualByComparingTo(previous);
        assertThat(e.has("until")).isTrue();
        assertThat(e.path("until").isNull()).isTrue();
        assertThat(e.has("proposalId")).isTrue();
        assertThat(e.path("proposalId").isNull()).isTrue();
        assertThat(e.has("ownerTeam")).isTrue();
        if (team == null) {
            assertThat(e.path("ownerTeam").isNull()).isTrue();
        } else {
            assertThat(e.path("ownerTeam").asString()).isEqualTo(team);
        }
        assertThat(e.path("ownerVersion").asLong()).isEqualTo(version);
    }

    @Test
    void weightWithinFiveMinutesOfUntilStays() {
        Instant now = now();
        String recent = "89fe4000000003f";
        String boundary = "89fe4000000004f";
        String over = "89fe4000000005f";
        String future = "89fe4000000006f";
        Instant recentUntil = now.minus(4, ChronoUnit.MINUTES);
        Instant boundaryUntil = now.minus(5, ChronoUnit.MINUTES); // strictly more than 5 minutes ago: this stays
        Instant futureUntil = now.plus(1, ChronoUnit.HOURS);
        hex(recent, "BLUE", 2, "2", false, recentUntil);
        hex(boundary, "BLUE", 2, "2", false, boundaryUntil);
        hex(over, "BLUE", 2, "2", false, now.minus(5, ChronoUnit.MINUTES).minusMillis(1)); // control: the job did run
        hex(future, "BLUE", 2, "2", false, futureUntil);

        hexes.resetExpiredWeights(now);

        for (var s : Map.of(recent, recentUntil, boundary, boundaryUntil, future, futureUntil).entrySet()) {
            Map<String, Object> row = hexRow(s.getKey());
            assertThat((BigDecimal) row.get("weight")).as(s.getKey()).isEqualByComparingTo("2");
            assertThat(row).as(s.getKey()).containsEntry("owner_version", 2L);
            assertThat(((Timestamp) row.get("bonus_until")).toInstant()).as(s.getKey()).isEqualTo(s.getValue());
        }
        Map<String, Object> reset = hexRow(over);
        assertThat((BigDecimal) reset.get("weight")).isEqualByComparingTo("1");
        assertThat(reset).containsEntry("owner_version", 3L).containsEntry("bonus_until", null);
        assertThat(outbox("HexWeightChanged")).extracting(e -> e.path("h3").asString()).containsExactly(over);
        assertThat(count("domain_event")).isEqualTo(2); // HexWeightChanged and HexOwner of the one reset
    }

    @Test
    void expiredWeightOfOneOnlyClearsUntil() {
        Instant now = now();
        String h3 = "89fe4000000007f";
        hex(h3, "BLUE", 3, "1", false, now.minus(10, ChronoUnit.MINUTES));

        hexes.resetExpiredWeights(now);

        Map<String, Object> row = hexRow(h3);
        assertThat(row).containsEntry("owner_version", 3L).containsEntry("owner_team", "BLUE").containsEntry("bonus_until", null);
        assertThat((BigDecimal) row.get("weight")).isEqualByComparingTo("1");
        assertThat(count("domain_event")).isZero();
    }
}
