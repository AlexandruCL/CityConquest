package cityconquest.ledger.player;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;

/** Real HTTP against the running context on a random port. Each case uses its own player id; the player table is not truncated. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class PlayersIT extends LedgerIntegrationTest {
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();

    private static String newPlayer() {
        return "pl_" + UUID.randomUUID();
    }

    private HttpResponse<String> call(String method, String path, String authorization, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (authorization != null) {
            b.header("Authorization", authorization);
        }
        if (body != null) {
            b.header("Content-Type", "application/json");
        }
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> join(String player, String handle, String team) throws Exception {
        return call("POST", "/v1/players", "Bearer dev-" + player,
                "{\"handle\":\"" + handle + "\",\"teamId\":\"" + team + "\"}");
    }

    private void assertProblem(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(r.body()).path("status").asInt()).isEqualTo(status);
    }

    @Test
    void joinCreatesPlayerAndReturns201() throws Exception {
        String id = newPlayer();
        var r = join(id, "ana", "RED");

        assertThat(r.statusCode()).isEqualTo(201);
        JsonNode p = json.readTree(r.body());
        assertThat(p.path("id").asString()).isEqualTo(id);
        assertThat(p.path("handle").asString()).isEqualTo("ana");
        assertThat(p.path("teamId").asString()).isEqualTo("RED");
        assertThat(p.path("status").asString()).isEqualTo("ACTIVE");
        assertThat(p.path("sanctionVersion").asLong()).isZero();
        assertThat(p.path("joinedAt").asString()).isNotBlank();
        assertThat(count("player WHERE id = '" + id + "'")).isEqualTo(1);
    }

    @Test
    void meReturnsTheCallersProfile() throws Exception {
        String id = newPlayer();
        join(id, "bob", "BLUE");
        var r = call("GET", "/v1/players/me", "Bearer dev-" + id, null);

        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode p = json.readTree(r.body());
        assertThat(p.path("id").asString()).isEqualTo(id);
        assertThat(p.path("handle").asString()).isEqualTo("bob");
        assertThat(p.path("teamId").asString()).isEqualTo("BLUE");
        assertThat(p.path("status").asString()).isEqualTo("ACTIVE");
        assertThat(p.path("sanctionVersion").asLong()).isZero();
        assertThat(p.path("joinedAt").asString()).isNotBlank();
    }

    @Test
    void meWithoutPlayerRowReturns404() throws Exception {
        assertProblem(call("GET", "/v1/players/me", "Bearer dev-" + newPlayer(), null), 404);
    }

    @Test
    void joinTwiceReturns409() throws Exception {
        String id = newPlayer();
        assertThat(join(id, "cyrus", "GREEN").statusCode()).isEqualTo(201);
        assertProblem(join(id, "cyrus2", "RED"), 409);
        assertThat(handleOf(id)).isEqualTo("cyrus");
    }

    private String handleOf(String id) {
        return jdbc.sql("SELECT handle FROM player WHERE id = :id").param("id", id).query(String.class).single();
    }

    @Test
    void joinWithTakenHandleReturns409() throws Exception {
        String first = newPlayer();
        String second = newPlayer();
        assertThat(join(first, "zoe", "RED").statusCode()).isEqualTo(201);
        var r = join(second, "Zoe", "BLUE");

        assertProblem(r, 409);
        assertThat(json.readTree(r.body()).path("detail").asString()).contains("taken");
        assertThat(count("player WHERE id = '" + second + "'")).isZero();
        assertThat(handleOf(first)).isEqualTo("zoe");
        assertThat(jdbc.sql("SELECT team_id FROM player WHERE id = :id").param("id", first).query(String.class).single()).isEqualTo("RED");
    }

    @Test
    void joinWithTooShortHandleReturns400() throws Exception {
        String id = newPlayer();
        var r = join(id, "ab", "RED");
        assertProblem(r, 400);
        assertThat(json.readTree(r.body()).path("detail").asText()).isEqualTo("handle: size must be between 3 and 20");
        assertThat(count("player WHERE id = '" + id + "'")).isZero();
    }

    @Test
    void validationDetailIsEnglishWhateverTheAcceptLanguage() throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/players"))
                .header("Authorization", "Bearer dev-" + newPlayer())
                .header("Content-Type", "application/json")
                .header("Accept-Language", "fr")
                .POST(HttpRequest.BodyPublishers.ofString("{\"handle\":\"ab\",\"teamId\":\"RED\"}"))
                .build();
        var r = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertProblem(r, 400);
        assertThat(json.readTree(r.body()).path("detail").asText()).isEqualTo("handle: size must be between 3 and 20");
    }

    @Test
    void joinWithTooLongHandleReturns400() throws Exception {
        String id = newPlayer();
        var r = join(id, "a".repeat(21), "RED");
        assertProblem(r, 400);
        assertThat(json.readTree(r.body()).path("detail").asText()).isEqualTo("handle: size must be between 3 and 20");
        assertThat(count("player WHERE id = '" + id + "'")).isZero();
    }

    @Test
    void joinWithHandleAtTheLimitsReturns201() throws Exception {
        assertThat(join(newPlayer(), "lim", "RED").statusCode()).isEqualTo(201);
        assertThat(join(newPlayer(), "l".repeat(20), "RED").statusCode()).isEqualTo(201);
    }

    @Test
    void joinWithUnknownTeamReturns400() throws Exception {
        String id = newPlayer();
        assertProblem(join(id, "dee", "PINK"), 400);
        assertThat(count("player WHERE id = '" + id + "'")).isZero();
    }

    @Test
    void joinWithBlankHandleReturns400() throws Exception {
        String id = newPlayer();
        var r = join(id, "   ", "RED");
        assertProblem(r, 400);
        assertThat(json.readTree(r.body()).path("detail").asText()).isEqualTo("handle: must not be blank");
        assertThat(count("player WHERE id = '" + id + "'")).isZero();
    }

    @Test
    void missingAuthorizationReturns401() throws Exception {
        assertProblem(call("GET", "/v1/players/me", null, null), 401);
    }

    @Test
    void tokenWithoutDevPrefixReturns401() throws Exception {
        assertProblem(call("GET", "/v1/players/me", "Bearer " + newPlayer(), null), 401);
    }

    @Test
    void healthNeedsNoAuthorization() throws Exception {
        assertThat(call("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
    }
}
