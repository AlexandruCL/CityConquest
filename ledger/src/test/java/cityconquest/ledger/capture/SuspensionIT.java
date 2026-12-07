package cityconquest.ledger.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.List;

import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;

/**
 * Suspension fences a contributor by the sanction itself, not by the sanction version: every command here carries the
 * stored version. Captures call CaptureService directly, /me goes over HTTP. Players ("sus_*") and hexes are private to
 * this class; pl_0417 and pl_1102 are not used.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class SuspensionIT extends LedgerIntegrationTest {
    private static final String REGION = "861ec2a17ffffff";
    private static final String ENGINE_TS = "2026-12-09T18:03:30.004Z";
    private static final OffsetDateTime ENGINE = OffsetDateTime.parse(ENGINE_TS);

    @Autowired CaptureService service;
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();

    /** (Re)creates the player at sanction version 1 with no sanctions and no holds. */
    private void player(String id) {
        jdbc.sql("DELETE FROM capture_hold WHERE player_id = :id").param("id", id).update();
        jdbc.sql("DELETE FROM sanction WHERE player_id = :id").param("id", id).update();
        jdbc.sql("""
                INSERT INTO player (id, handle, team_id, sanction_version, joined_at) VALUES (:id, :id, 'BLUE', 1, now())
                ON CONFLICT (id) DO UPDATE SET sanction_version = 1""").param("id", id).update();
    }

    private void sanction(String player, String level, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        jdbc.sql("INSERT INTO sanction (id, player_id, level, starts_at, ends_at, proposal_id) VALUES (:id, :p, :l, :s, :e, :pr)")
                .param("id", "sus-" + player + "-" + level).param("p", player).param("l", level).param("s", startsAt)
                .param("e", endsAt).param("pr", "sus-proposal-" + player).update();
    }

    private static CaptureCommand.Contributor c(String id) {
        return new CaptureCommand.Contributor(id, 1); // the stored version: version fencing cannot drop anyone
    }

    private static CaptureCommand command(String id, String h3, String toTeam, String fromTeam, long seen,
            CaptureCommand.Contributor... contributors) {
        return new CaptureCommand(id, h3, REGION, toTeam, fromTeam, seen, List.of(contributors), ENGINE_TS);
    }

    private List<String> acceptedContributors(String captureId) {
        assertThat(jdbc.sql("SELECT status FROM capture WHERE id = :id").param("id", captureId).query(String.class).list())
                .containsExactly("ACCEPTED");
        return json.readTree(jdbc.sql("SELECT contributors::text FROM capture WHERE id = :id").param("id", captureId)
                .query(String.class).single()).valueStream().map(n -> n.path("playerId").asString()).toList();
    }

    /** BLUE owns the hex (owner_version 1) after a capture by an unsanctioned player. */
    private void ownedByBlue(String h3, String owner) {
        player(owner);
        service.capture(command("sus-first-" + h3, h3, "BLUE", null, 0, c(owner)));
    }

    private void assertRefusedAsSanctioned(String captureId, String h3, String fenced) {
        assertThat(count("capture WHERE id = '" + captureId + "'")).isZero();
        assertThat(jdbc.sql("SELECT owner_team FROM hex WHERE h3 = :h").param("h", h3).query(String.class).single()).isEqualTo("BLUE");
        assertThat(jdbc.sql("SELECT owner_version FROM hex WHERE h3 = :h").param("h", h3).query(Long.class).single()).isEqualTo(2);
        JsonNode r = outbox("CaptureRejected").stream().filter(e -> e.path("captureId").asString().equals(captureId)).findFirst().orElseThrow();
        assertThat(r.path("reason").asString()).isEqualTo("SANCTIONED");
        assertThat(r.path("currentOwnerVersion").asLong()).isEqualTo(2);
        assertThat(r.path("fencedPlayers").valueStream().map(JsonNode::asString).toList()).containsExactly(fenced);
    }

    private JsonNode me(String player) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/players/me"))
                .header("Authorization", "Bearer dev-" + player).GET().build();
        var r = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        return json.readTree(r.body());
    }

    @Test
    void suspendedContributorWithTheCurrentVersionIsDropped() {
        player("sus_drop_1");
        player("sus_drop_2");
        sanction("sus_drop_1", "SUSPEND_24H", ENGINE, ENGINE.plusDays(1)); // starts_at = engineTs counts as suspended
        service.capture(command("sus-drop", "89fd00000000001", "BLUE", null, 0, c("sus_drop_1"), c("sus_drop_2")));

        assertThat(acceptedContributors("sus-drop")).containsExactly("sus_drop_2");
        assertThat(count("domain_event WHERE type = 'CaptureRejected'")).isZero();
    }

    @Test
    void loneSuspendedContributorIsRejectedAsSanctioned() {
        String h24 = "89fd00000000002";
        String h7d = "89fd00000000003";
        ownedByBlue(h24, "sus_lone_owner_1");
        ownedByBlue(h7d, "sus_lone_owner_2");
        player("sus_lone_24h");
        player("sus_lone_7d");
        sanction("sus_lone_24h", "SUSPEND_24H", ENGINE.minusHours(1), ENGINE.plusHours(23));
        sanction("sus_lone_7d", "SUSPEND_7D", ENGINE.minusHours(1), ENGINE.plusDays(7));

        service.capture(command("sus-lone-24h", h24, "RED", "BLUE", 1, c("sus_lone_24h")));
        service.capture(command("sus-lone-7d", h7d, "RED", "BLUE", 1, c("sus_lone_7d")));

        assertRefusedAsSanctioned("sus-lone-24h", h24, "sus_lone_24h");
        assertRefusedAsSanctioned("sus-lone-7d", h7d, "sus_lone_7d");
    }

    @Test
    void suspensionThatEndedBeforeEngineTsDoesNotFence() {
        player("sus_ended_1");
        player("sus_ended_2");
        player("sus_ended_3");
        sanction("sus_ended_1", "SUSPEND_24H", ENGINE.minusDays(2), ENGINE.minusDays(1));
        sanction("sus_ended_2", "SUSPEND_7D", ENGINE.minusDays(2), ENGINE); // ends_at is exclusive
        sanction("sus_ended_3", "SUSPEND_7D", ENGINE.minusDays(2), ENGINE.plusNanos(1000)); // one microsecond later: still active
        service.capture(command("sus-ended", "89fd00000000004", "BLUE", null, 0, c("sus_ended_1"), c("sus_ended_2"), c("sus_ended_3")));

        assertThat(acceptedContributors("sus-ended")).containsExactly("sus_ended_1", "sus_ended_2");
    }

    @Test
    void warnAndShadowFlagDoNotFenceTheCurrentVersion() {
        player("sus_soft_warn");
        player("sus_soft_shadow");
        sanction("sus_soft_warn", "WARN", ENGINE.minusHours(1), ENGINE.plusDays(1));
        sanction("sus_soft_shadow", "SHADOW_FLAG", ENGINE.minusHours(1), ENGINE.plusDays(1));
        service.capture(command("sus-soft", "89fd00000000005", "BLUE", null, 0, c("sus_soft_warn"), c("sus_soft_shadow")));

        assertThat(acceptedContributors("sus-soft")).containsExactly("sus_soft_warn", "sus_soft_shadow");
    }

    @Test
    void meShowsSuspendedWhileActiveAndActiveAfterwards() throws Exception {
        player("sus_me_1");
        sanction("sus_me_1", "SUSPEND_7D", OffsetDateTime.now().minusHours(1), OffsetDateTime.now().plusHours(1));
        assertThat(me("sus_me_1").path("status").asString()).isEqualTo("SUSPENDED");
        assertThat(jdbc.sql("SELECT status FROM player WHERE id = 'sus_me_1'").query(String.class).single()).isEqualTo("ACTIVE");

        // the suspension ends: move ends_at into the past instead of waiting
        jdbc.sql("UPDATE sanction SET ends_at = now() - interval '1 second' WHERE player_id = 'sus_me_1'").update();
        assertThat(me("sus_me_1").path("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void meShowsActiveForWarnAndShadowFlag() throws Exception {
        player("sus_me_warn");
        player("sus_me_shadow");
        sanction("sus_me_warn", "WARN", OffsetDateTime.now().minusHours(1), OffsetDateTime.now().plusHours(1));
        sanction("sus_me_shadow", "SHADOW_FLAG", OffsetDateTime.now().minusHours(1), OffsetDateTime.now().plusHours(1));

        assertThat(me("sus_me_warn").path("status").asString()).isEqualTo("ACTIVE");
        assertThat(me("sus_me_shadow").path("status").asString()).isEqualTo("ACTIVE");
    }
}
