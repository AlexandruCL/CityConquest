package cityconquest.ledger.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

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
 * The revert saga of a SANCTION approval, over real HTTP. Players ("rev_*") and hexes ("89fe0000000b00x") are private to
 * this class: the shared database keeps players between classes, so the fixture players pl_0417 and pl_1102 are not used.
 * The sanction starts at the approval time, so a capture that is meant to be reverted carries an engineTs after it.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class RevertSagaIT extends LedgerIntegrationTest {
    @Value("${local.server.port}") int port;
    @Autowired CaptureService service;
    @Autowired HexService hexService;
    @Autowired DataSource dataSource;

    // ---- setup ----

    private void player(String id) {
        jdbc.sql("""
                INSERT INTO player (id, handle, team_id, sanction_version, joined_at) VALUES (:id, :id, 'BLUE', 0, now())
                ON CONFLICT (id) DO UPDATE SET sanction_version = 0""").param("id", id).update();
    }

    private static CaptureCommand.Contributor c(String id) {
        return new CaptureCommand.Contributor(id, 0);
    }

    /** Captures through the service as the engine would; {@code ts} is the engineTs. */
    private void capture(String id, String h3, String to, String from, long seen, Instant ts,
            CaptureCommand.Contributor... contributors) {
        service.capture(new CaptureCommand(id, h3, Region.of(h3), to, from, seen, List.of(contributors),
                ts.truncatedTo(ChronoUnit.MILLIS).toString()));
    }

    private static Instant later(long seconds) {
        return Instant.now().plusSeconds(seconds);
    }

    /** Proposes a SANCTION as the agent and approves it as the moderator; returns the proposalId. */
    private String sanction(String level, String... players) throws Exception {
        Http http = new Http(port);
        ObjectNode body = json.createObjectNode();
        body.put("type", "SANCTION");
        var ids = body.putArray("playerIds");
        for (String p : players) {
            ids.add(p);
        }
        body.put("level", level);
        body.putArray("caseIds").add("case_" + UUID.randomUUID());
        body.put("rationale", "Teleports with mock location");
        body.put("dedupeKey", "k-" + UUID.randomUUID());
        var created = http.call("POST", "/v1/proposals", "Bearer dev-mcp-proposer", body.toString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = json.readTree(created.body()).path("proposalId").asString();
        var approved = http.call("POST", "/v1/proposals/" + id + "/approve", "Bearer dev-moderator", null);
        assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
        return id;
    }

    /** Proposes a SANCTION as the agent and leaves it PENDING; returns the proposalId. */
    private String propose(String level, String... players) throws Exception {
        ObjectNode body = json.createObjectNode();
        body.put("type", "SANCTION");
        var ids = body.putArray("playerIds");
        for (String p : players) {
            ids.add(p);
        }
        body.put("level", level);
        body.putArray("caseIds").add("case_" + UUID.randomUUID());
        body.put("rationale", "Teleports with mock location");
        body.put("dedupeKey", "k-" + UUID.randomUUID());
        var created = new Http(port).call("POST", "/v1/proposals", "Bearer dev-mcp-proposer", body.toString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return json.readTree(created.body()).path("proposalId").asString();
    }

    // ---- reading the database ----

    private String status(String captureId) {
        return jdbc.sql("SELECT status FROM capture WHERE id = :id").param("id", captureId).query(String.class).single();
    }

    private Map<String, Object> hex(String h3) {
        return jdbc.sql("SELECT owner_team, owner_version, captured_at, weight, masked FROM hex WHERE h3 = :h")
                .param("h", h3).query().singleRow();
    }

    private List<String> types() {
        return jdbc.sql("SELECT type FROM domain_event ORDER BY seq").query(String.class).list();
    }

    /** The one CaptureReverted row: asserts its outbox columns and returns the payload. */
    private JsonNode onlyReverted(String h3, long aggregateVersion) {
        assertThat(count("domain_event WHERE type = 'CaptureReverted'")).isEqualTo(1);
        var row = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = 'CaptureReverted'")
                .query().singleRow();
        assertThat(row).containsEntry("key", Region.of(h3)).containsEntry("aggregate_id", h3)
                .containsEntry("aggregate_version", aggregateVersion);
        return outbox("CaptureReverted").getFirst();
    }

    private void assertSeamShape(JsonNode e) {
        assertThat(new TreeSet<>(e.propertyNames())).isEqualTo(new TreeSet<>(Fixtures.read("capture-reverted").propertyNames()));
        assertThat(e.path("type").asString()).isEqualTo("CaptureReverted");
        assertThat(e.path("eventId").asString()).isNotBlank();
        assertThat(e.path("reason").asString()).isEqualTo("SANCTIONED");
        assertThat(e.path("ledgerTs").asString()).endsWith("Z");
    }

    /** The CaptureReverted fields that depend on the case. */
    private void assertReverted(JsonNode e, String captureId, String h3, long captureVersion, String revertedTeam,
            String ownerTeam, long ownerVersion, boolean restored, String proposalId, String... players) {
        assertSeamShape(e);
        assertThat(e.path("aggregateId").asString()).isEqualTo(h3);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(captureVersion);
        assertThat(e.path("captureId").asString()).isEqualTo(captureId);
        assertThat(e.path("h3").asString()).isEqualTo(h3);
        assertThat(e.path("region").asString()).isEqualTo(Region.of(h3));
        assertThat(e.path("revertedTeam").asString()).isEqualTo(revertedTeam);
        assertThat(e.has("ownerTeam")).isTrue();
        if (ownerTeam == null) {
            assertThat(e.path("ownerTeam").isNull()).isTrue();
        } else {
            assertThat(e.path("ownerTeam").asString()).isEqualTo(ownerTeam);
        }
        assertThat(e.path("ownerVersion").asLong()).isEqualTo(ownerVersion);
        assertThat(e.path("restored").asBoolean()).isEqualTo(restored);
        assertThat(e.path("proposalId").asString()).isEqualTo(proposalId);
        assertThat(e.path("playerIds")).extracting(JsonNode::asString).containsExactly(players);
    }

    // ---- cases ----

    @Test
    void sanctionAfterAcceptedCaptureRevertsAndRestoresOwner() throws Exception {
        String h3 = "89fe0000000b001";
        player("rev_main_0");
        player("rev_main_1");
        capture("rev-main-0", h3, "RED", null, 0, later(30), c("rev_main_0"));
        capture("rev-main-1", h3, "BLUE", "RED", 1, later(60), c("rev_main_1")); // the capture to revert, hex version 2
        assertThat(hex(h3)).containsEntry("owner_team", "BLUE").containsEntry("owner_version", 2L);

        String proposalId = sanction("SUSPEND_24H", "rev_main_1");

        assertThat(status("rev-main-1")).isEqualTo("REVERTED");
        assertThat(status("rev-main-0")).isEqualTo("ACCEPTED");
        assertThat(hex(h3)).containsEntry("owner_team", "RED").containsEntry("owner_version", 3L).containsEntry("captured_at", null);

        assertReverted(onlyReverted(h3, 2), "rev-main-1", h3, 2, "BLUE", "RED", 3, true, proposalId, "rev_main_1");
        List<JsonNode> owners = outbox("HexOwner");
        JsonNode owner = owners.getLast();
        assertThat(owners).hasSize(3); // two captures and the restore
        assertThat(owner).isEqualTo(json.readTree("{\"h3\":\"" + h3 + "\",\"ownerTeam\":\"RED\",\"ownerVersion\":3,"
                + "\"weight\":" + ((java.math.BigDecimal) hex(h3).get("weight")).stripTrailingZeros().toPlainString() + ",\"masked\":false}"));
        var ownerRow = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = 'HexOwner' ORDER BY seq DESC LIMIT 1")
                .query().singleRow();
        assertThat(ownerRow).containsEntry("key", h3).containsEntry("aggregate_id", h3).containsEntry("aggregate_version", 3L);
        assertThat(types()).endsWith("PlayerSanctioned", "CaptureReverted", "HexOwner", "ProposalApproved", "ProposalApplied");
    }

    @Test
    void cleanContributorLeftKeepsTheCapture() throws Exception {
        String h3 = "89fe0000000b002";
        player("rev_clean_1");
        player("rev_clean_2");
        capture("rev-clean", h3, "BLUE", null, 0, later(60), c("rev_clean_1"), c("rev_clean_2"));
        var hexBefore = hex(h3);

        sanction("SUSPEND_24H", "rev_clean_1");

        assertThat(status("rev-clean")).isEqualTo("ACCEPTED");
        assertThat(count("domain_event WHERE type = 'CaptureReverted'")).isZero();
        assertThat(outbox("HexOwner")).hasSize(1); // the capture's own
        assertThat(hex(h3)).isEqualTo(hexBefore);
        assertThat(types()).endsWith("PlayerSanctioned", "ProposalApproved", "ProposalApplied");
    }

    @Test
    void captureBeforeSanctionStartIsNotReverted() throws Exception {
        String h3 = "89fe0000000b003";
        player("rev_before_1");
        capture("rev-before", h3, "BLUE", null, 0, later(-3600), c("rev_before_1"));
        var hexBefore = hex(h3);

        sanction("SUSPEND_24H", "rev_before_1");

        assertThat(status("rev-before")).isEqualTo("ACCEPTED");
        assertThat(count("domain_event WHERE type = 'CaptureReverted'")).isZero();
        assertThat(outbox("HexOwner")).hasSize(1);
        assertThat(hex(h3)).isEqualTo(hexBefore);
        assertThat(types()).endsWith("PlayerSanctioned", "ProposalApproved", "ProposalApplied");
    }

    @Test
    void revertOfACaptureNoLongerLatestKeepsTheOwner() throws Exception {
        String h3 = "89fe0000000b004";
        player("rev_late_1");
        player("rev_late_2");
        capture("rev-late-1", h3, "BLUE", null, 0, later(30), c("rev_late_1")); // version 1, to be reverted
        capture("rev-late-2", h3, "RED", "BLUE", 1, later(60), c("rev_late_2")); // version 2 is the latest
        var hexBefore = hex(h3);
        assertThat(hexBefore).containsEntry("owner_team", "RED").containsEntry("owner_version", 2L);

        String proposalId = sanction("SUSPEND_7D", "rev_late_1");

        assertThat(status("rev-late-1")).isEqualTo("REVERTED");
        assertThat(status("rev-late-2")).isEqualTo("ACCEPTED");
        assertThat(hex(h3)).isEqualTo(hexBefore);
        assertReverted(onlyReverted(h3, 1), "rev-late-1", h3, 1, "BLUE", "RED", 2, false, proposalId, "rev_late_1");
        assertThat(outbox("HexOwner")).hasSize(2); // the two captures, no restore
        assertThat(types()).endsWith("PlayerSanctioned", "CaptureReverted", "ProposalApproved", "ProposalApplied");
    }

    @Test
    void warnAlsoReverts() throws Exception {
        String h3 = "89fe0000000b005";
        player("rev_warn_1");
        capture("rev-warn", h3, "BLUE", null, 0, later(60), c("rev_warn_1"));

        String proposalId = sanction("WARN", "rev_warn_1");

        assertThat(status("rev-warn")).isEqualTo("REVERTED");
        assertThat(hex(h3)).containsEntry("owner_team", null).containsEntry("owner_version", 2L).containsEntry("captured_at", null);
        assertReverted(onlyReverted(h3, 1), "rev-warn", h3, 1, "BLUE", null, 2, true, proposalId, "rev_warn_1");
        assertThat(outbox("HexOwner").getLast().path("ownerTeam").isNull()).isTrue();
        assertThat(types()).endsWith("PlayerSanctioned", "CaptureReverted", "HexOwner", "ProposalApproved", "ProposalApplied");
    }

    /**
     * The saga locks hexes in h3 order like the mask does. The captures are made so that engine_ts order is the reverse of h3
     * order (without the saga's own lock query it would take the highest h3 first). The mask is HexService.setMasked called
     * directly: the same lock path as a HEX_MASK approval, without the HTTP and proposal steps that make the two start apart.
     * To make the overlap certain, the test holds the lowest hex until both sides wait for it, then lets go: whoever got
     * the lowest hex first then needs the second one, which the other side already holds if the orders differ.
     */
    @Test
    void sagaAndMaskOnTheSameHexesDoNotDeadlock() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 50; round++) {
                String playerId = "rev_dead_" + round;
                player(playerId);
                List<String> h3s = new java.util.ArrayList<>();
                Instant base = later(600);
                for (int i = 0; i < 30; i++) {
                    String h3 = "89fe0000000d%03x".formatted(round * 30 + i);
                    h3s.add(h3);
                    capture("rev-dead-" + round + "-" + i, h3, "RED", null, 0, base.plusSeconds(30 - i), c(playerId)); // later h3, earlier engineTs
                }
                String proposalId = propose("SUSPEND_24H", playerId);

                CountDownLatch go = new CountDownLatch(1);
                Future<Integer> saga = pool.submit(() -> {
                    go.await();
                    return new Http(port).call("POST", "/v1/proposals/" + proposalId + "/approve", "Bearer dev-moderator", null).statusCode();
                });
                Future<?> mask = pool.submit(() -> {
                    go.await();
                    hexService.setMasked(h3s, true, "TRANSIT", null);
                    return null;
                });
                try (Connection blocker = dataSource.getConnection()) {
                    blocker.setAutoCommit(false);
                    try (var st = blocker.prepareStatement("SELECT h3 FROM hex WHERE h3 = ? FOR UPDATE")) {
                        st.setString(1, h3s.getFirst());
                        st.executeQuery().close();
                    }
                    go.countDown();
                    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'").query(Long.class).single() < 2
                            && System.nanoTime() < end) {
                        Thread.sleep(10);
                    }
                    blocker.commit();
                }
                assertThat(saga.get(30, TimeUnit.SECONDS)).as("approve, round " + round).isEqualTo(200);
                mask.get(30, TimeUnit.SECONDS);

                assertThat(count("capture WHERE status = 'REVERTED' AND id LIKE 'rev-dead-" + round + "-%'")).as("reverted, round " + round).isEqualTo(30);
                assertThat(count("hex WHERE masked AND h3 = ANY(ARRAY['" + String.join("','", h3s) + "'])")).as("masked, round " + round).isEqualTo(30);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
