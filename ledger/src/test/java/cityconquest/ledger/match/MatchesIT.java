package cityconquest.ledger.match;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;

/** POST /v1/matches/{id}/start and /stop: ADMIN only, one running match, events on game.events.v1 (record only). */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class MatchesIT extends LedgerIntegrationTest {
    @Value("${local.server.port}") int port;
    private Http http;

    @BeforeEach
    void client() {
        http = new Http(port);
    }

    @AfterEach
    void stopAll() {
        jdbc.sql("UPDATE match SET status = 'STOPPED', stopped_at = now(), stopped_by = 'test' WHERE status = 'RUNNING'").update();
    }

    private int call(String id, String action, String token) throws Exception {
        return http.call("POST", "/v1/matches/" + id + "/" + action, "Bearer " + token, null).statusCode();
    }

    private static String id() {
        return "m-" + UUID.randomUUID();
    }

    @Test
    void adminStartsAndStopsAMatchWithTwoEvents() throws Exception {
        String id = id();
        var started = http.call("POST", "/v1/matches/" + id + "/start", "Bearer dev-admin", null);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        assertThat(json.readTree(started.body()).path("status").asString()).isEqualTo("RUNNING");
        var stopped = http.call("POST", "/v1/matches/" + id + "/stop", "Bearer dev-admin", null);
        assertThat(stopped.statusCode()).as(stopped.body()).isEqualTo(200);
        assertThat(json.readTree(stopped.body()).path("status").asString()).isEqualTo("STOPPED");

        JsonNode start = outbox("MatchStarted").getLast();
        JsonNode stop = outbox("MatchStopped").getLast();
        assertThat(start.path("matchId").asString()).isEqualTo(id);
        assertThat(start.path("aggregateVersion").asLong()).isEqualTo(1);
        assertThat(start.path("by").asString()).isEqualTo("admin");
        assertThat(stop.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(stop.path("startedAt").asString()).isEqualTo(start.path("occurredAt").asString());
    }

    @Test
    void onlyOneMatchRunsAndAnIdIsUsedOnce() throws Exception {
        String first = id();
        assertThat(call(first, "start", "dev-admin")).isEqualTo(200);
        assertThat(call(id(), "start", "dev-admin")).isEqualTo(409);
        assertThat(call(first, "stop", "dev-admin")).isEqualTo(200);
        assertThat(call(first, "stop", "dev-admin")).isEqualTo(409);
        assertThat(call(first, "start", "dev-admin")).isEqualTo(409);
        assertThat(call(id(), "stop", "dev-admin")).isEqualTo(409);
    }

    @Test
    void moderatorAndPlayerAreRefused() throws Exception {
        String id = id();
        assertThat(call(id, "start", "dev-moderator")).isEqualTo(403);
        assertThat(call(id, "start", "dev-pl_x")).isEqualTo(403);
        assertThat(count("match WHERE id = '" + id + "'")).isZero();
    }

    @Test
    void badIdIs400() throws Exception {
        assertThat(call("bad%20id", "start", "dev-admin")).isEqualTo(400);
    }
}
