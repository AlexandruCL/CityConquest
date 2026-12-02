package cityconquest.ledger.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;

import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * Fencing on the capture path. The tests call CaptureService directly. Players ("fen_*") and hexes are private to this
 * class: the shared database keeps players and holds between classes, so the fixture players pl_0417 and pl_1102 are not used.
 */
class FencingIT extends LedgerIntegrationTest {
    private static final String REGION = "861ec2a17ffffff";
    private static final String ENGINE_TS = "2026-12-09T18:03:30.004Z";
    private static final OffsetDateTime ENGINE = OffsetDateTime.parse(ENGINE_TS);

    @Autowired CaptureService service;

    /** (Re)creates the player with the given stored sanction version and no holds. */
    private void player(String id, long sanctionVersion) {
        jdbc.sql("DELETE FROM capture_hold WHERE player_id = :id").param("id", id).update();
        jdbc.sql("""
                INSERT INTO player (id, handle, team_id, sanction_version, joined_at) VALUES (:id, :id, 'BLUE', :v, now())
                ON CONFLICT (id) DO UPDATE SET sanction_version = :v""")
                .param("id", id).param("v", sanctionVersion).update();
    }

    private void hold(String player, OffsetDateTime startsAt, OffsetDateTime until) {
        jdbc.sql("INSERT INTO capture_hold (player_id, starts_at, until, proposal_id) VALUES (:p, :s, :u, :prop)")
                .param("p", player).param("s", startsAt).param("u", until).param("prop", "fen-proposal-" + player).update();
    }

    private static CaptureCommand.Contributor c(String id, long sanctionVersion) {
        return new CaptureCommand.Contributor(id, sanctionVersion);
    }

    private static CaptureCommand command(String id, String h3, String toTeam, String fromTeam, long seen,
            CaptureCommand.Contributor... contributors) {
        return new CaptureCommand(id, h3, REGION, toTeam, fromTeam, seen, List.of(contributors), ENGINE_TS);
    }

    private JsonNode storedContributors(String captureId) {
        return json.readTree(jdbc.sql("SELECT contributors::text FROM capture WHERE id = :id").param("id", captureId)
                .query(String.class).single());
    }

    private static List<String> strings(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }

    private void assertAcceptedWith(String captureId, String h3, String... remaining) {
        assertThat(jdbc.sql("SELECT status FROM capture WHERE id = :id").param("id", captureId).query(String.class).list())
                .containsExactly("ACCEPTED");
        assertThat(storedContributors(captureId).valueStream().map(n -> n.path("playerId").asString()).toList())
                .containsExactly(remaining);
        assertThat(strings(outbox("HexCaptured").getFirst().path("contributors"))).containsExactly(remaining);
        assertThat(count("domain_event WHERE type = 'CaptureRejected'")).isZero();
        assertThat(jdbc.sql("SELECT owner_version FROM hex WHERE h3 = :h").param("h", h3).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void newerSanctionVersionDropsThatContributor() {
        player("fen_newer_1", 2); // the command carries 1: sanctioned after the engine built it
        player("fen_newer_2", 0);
        service.capture(command("fen-newer", "89fe00000000001", "BLUE", null, 0, c("fen_newer_1", 1), c("fen_newer_2", 0)));

        assertAcceptedWith("fen-newer", "89fe00000000001", "fen_newer_2");
        // the stored contributors keep the command's {playerId, sanctionVersion} objects
        assertThat(storedContributors("fen-newer")).isEqualTo(json.readTree("[{\"playerId\":\"fen_newer_2\",\"sanctionVersion\":0}]"));
    }

    @Test
    void allContributorsFencedIsRejectedAsSanctionedAndBumpsVersion() {
        String h3 = "89fe00000000002";
        player("fen_all_ok", 0);
        service.capture(command("fen-all-first", h3, "BLUE", null, 0, c("fen_all_ok", 0)));
        jdbc.sql("UPDATE hex SET weight = 3 WHERE h3 = :h").param("h", h3).update();
        player("fen_all_a", 3);
        player("fen_all_b", 1);

        // seen version 0 is stale (owner is at 1); the SANCTIONED refusal skips that check. Command order b, a: the event lists them sorted.
        service.capture(command("fen-all-second", h3, "RED", "BLUE", 0, c("fen_all_b", 0), c("fen_all_a", 2)));

        assertThat(count("capture WHERE id = 'fen-all-second'")).isZero();
        var hex = jdbc.sql("SELECT owner_team, owner_version, weight, masked FROM hex WHERE h3 = :h").param("h", h3)
                .query((rs, n) -> List.of(rs.getString(1), rs.getLong(2), rs.getInt(3), rs.getBoolean(4))).single();
        assertThat(hex).containsExactly("BLUE", 2L, 3, false);

        List<JsonNode> rejected = outbox("CaptureRejected");
        assertThat(rejected).hasSize(1);
        JsonNode r = rejected.getFirst();
        assertThat(r.path("type").asString()).isEqualTo("CaptureRejected");
        assertThat(r.path("captureId").asString()).isEqualTo("fen-all-second");
        assertThat(r.path("h3").asString()).isEqualTo(h3);
        assertThat(r.path("region").asString()).isEqualTo(REGION);
        assertThat(r.path("reason").asString()).isEqualTo("SANCTIONED");
        assertThat(r.path("currentOwnerVersion").asLong()).isEqualTo(2);
        assertThat(r.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(strings(r.path("fencedPlayers"))).containsExactly("fen_all_a", "fen_all_b");
        assertThat(jdbc.sql("SELECT key FROM domain_event WHERE type = 'CaptureRejected'").query(String.class).single())
                .isEqualTo(REGION);
        assertThat(jdbc.sql("SELECT key FROM domain_event WHERE type = 'HexOwner' ORDER BY seq DESC LIMIT 1").query(String.class).single())
                .isEqualTo(h3);

        assertThat(outbox("HexCaptured")).hasSize(1); // only the first capture
        JsonNode owner = outbox("HexOwner").getLast();
        assertThat(owner).isEqualTo(json.readTree("{\"h3\":\"" + h3 + "\",\"ownerTeam\":\"BLUE\",\"ownerVersion\":2,\"weight\":3,\"masked\":false}"));
    }

    @Test
    void sameSanctionVersionCounts() {
        player("fen_same_1", 2);
        service.capture(command("fen-same", "89fe00000000003", "BLUE", null, 0, c("fen_same_1", 2)));

        assertAcceptedWith("fen-same", "89fe00000000003", "fen_same_1");
    }

    @Test
    void heldContributorIsDropped() {
        player("fen_held_1", 0);
        player("fen_held_2", 0);
        hold("fen_held_1", ENGINE.minusHours(1), ENGINE.plusHours(1));
        service.capture(command("fen-held", "89fe00000000004", "BLUE", null, 0, c("fen_held_1", 0), c("fen_held_2", 0)));

        assertAcceptedWith("fen-held", "89fe00000000004", "fen_held_2");
    }

    @Test
    void holdThatEndedBeforeEngineTsDoesNotFence() {
        player("fen_ended_1", 0);
        player("fen_ended_2", 0);
        hold("fen_ended_1", ENGINE.minusHours(2), ENGINE.minusHours(1));
        hold("fen_ended_2", ENGINE.minusHours(2), ENGINE); // until is exclusive
        service.capture(command("fen-ended", "89fe00000000005", "BLUE", null, 0, c("fen_ended_1", 0), c("fen_ended_2", 0)));

        assertAcceptedWith("fen-ended", "89fe00000000005", "fen_ended_1", "fen_ended_2");
    }

    @Test
    void unknownContributorCounts() {
        // no player row: version 0, never held
        service.capture(command("fen-unknown", "89fe00000000006", "BLUE", null, 0, c("fen_unknown_1", 0)));

        assertAcceptedWith("fen-unknown", "89fe00000000006", "fen_unknown_1");
    }
}
