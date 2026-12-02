package cityconquest.ledger.player;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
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

    private long joinedRows(String player) {
        return count("domain_event WHERE type = 'PlayerJoined' AND key = '" + player + "'");
    }

    @Test
    void joinWritesOnePlayerJoinedAndARefusedJoinWritesNone() throws Exception {
        String id = newPlayer();
        String handle = "j" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(join(id, handle, "BLUE").statusCode()).isEqualTo(201);

        var rows = jdbc.sql("SELECT event_id, aggregate_id, aggregate_version, type, key, payload::text FROM domain_event WHERE key = :k")
                .param("k", id).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6)}).list();
        assertThat(rows).hasSize(1);
        String[] row = rows.get(0);
        assertThat(row[1]).isEqualTo(id);
        assertThat(row[2]).isEqualTo("0");
        assertThat(row[3]).isEqualTo("PlayerJoined");
        assertThat(row[4]).isEqualTo(id);
        JsonNode e = json.readTree(row[5]);
        assertThat(e.path("type").asString()).isEqualTo("PlayerJoined");
        assertThat(UUID.fromString(e.path("eventId").asString()).toString()).isEqualTo(e.path("eventId").asString()).isEqualTo(row[0]);
        assertThat(e.path("aggregateId").asString()).isEqualTo(id);
        assertThat(e.path("aggregateVersion").asLong()).isZero();
        assertThat(e.path("playerId").asString()).isEqualTo(id);
        assertThat(e.path("handle").asString()).isEqualTo(handle);
        assertThat(e.path("teamId").asString()).isEqualTo("BLUE");
        assertThat(e.path("sanctionVersion").asLong()).isZero();
        assertThat(e.path("joinedAt").asString()).endsWith("Z");
        assertThat(e.path("ledgerTs").asString()).endsWith("Z");
        var joinedAt = java.time.Instant.parse(e.path("joinedAt").asString());
        assertThat(java.time.Instant.parse(e.path("ledgerTs").asString())).isAfterOrEqualTo(joinedAt);

        // same caller again: 409, still one row
        assertProblem(join(id, handle, "BLUE"), 409);
        assertThat(joinedRows(id)).isEqualTo(1);

        // taken handle, other caller: 409, no row
        String other = newPlayer();
        assertProblem(join(other, handle, "RED"), 409);
        assertThat(joinedRows(other)).isZero();

        // unknown team, fresh caller: 400, no row
        String stray = newPlayer();
        assertProblem(join(stray, "j" + UUID.randomUUID().toString().substring(0, 8), "PINK"), 400);
        assertThat(joinedRows(stray)).isZero();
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

    // ---- sanctions on /me ----

    private static OffsetDateTime ago(long hours) {
        return OffsetDateTime.now().minusHours(hours).truncatedTo(ChronoUnit.MICROS);
    }

    private void sanction(String player, String level, OffsetDateTime startsAt, OffsetDateTime endsAt, String proposal) {
        jdbc.sql("INSERT INTO sanction (id, player_id, level, starts_at, ends_at, proposal_id) VALUES (:id, :p, :l, :s, :e, :pr)")
                .param("id", "sa_" + UUID.randomUUID()).param("p", player).param("l", level)
                .param("s", startsAt).param("e", endsAt).param("pr", proposal).update();
    }

    private JsonNode sanctionsOf(String player) throws Exception {
        var r = call("GET", "/v1/players/me", "Bearer dev-" + player, null);
        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode s = json.readTree(r.body()).path("sanctions");
        assertThat(s.isArray()).isTrue();
        return s;
    }

    @Test
    void meListsActiveAndRecentSanctionsNewestFirst() throws Exception {
        String id = "me_" + UUID.randomUUID();
        join(id, "n" + UUID.randomUUID().toString().substring(0, 8), "RED");
        assertThat(sanctionsOf(id)).isEmpty();

        // inserted out of order on purpose
        OffsetDateTime warnStart = ago(240);
        OffsetDateTime endedStart = ago(48);
        OffsetDateTime endedEnd = ago(24);
        OffsetDateTime activeStart = ago(1);
        OffsetDateTime activeEnd = activeStart.plusDays(7);
        sanction(id, "WARN", warnStart, null, "pr_warn");
        sanction(id, "SUSPEND_7D", activeStart, activeEnd, "pr_active");
        sanction(id, "SUSPEND_24H", endedStart, endedEnd, "pr_ended");

        JsonNode s = sanctionsOf(id);
        assertThat(s).hasSize(3);
        assertThat(s.get(0).path("level").asString()).isEqualTo("SUSPEND_7D");
        assertThat(s.get(0).path("proposalId").asString()).isEqualTo("pr_active");
        assertThat(Instant.parse(s.get(0).path("startsAt").asString())).isEqualTo(activeStart.toInstant());
        assertThat(Instant.parse(s.get(0).path("endsAt").asString())).isEqualTo(activeEnd.toInstant());
        assertThat(s.get(1).path("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(s.get(1).path("proposalId").asString()).isEqualTo("pr_ended");
        assertThat(Instant.parse(s.get(1).path("startsAt").asString())).isEqualTo(endedStart.toInstant());
        assertThat(Instant.parse(s.get(1).path("endsAt").asString())).isEqualTo(endedEnd.toInstant());
        assertThat(s.get(2).path("level").asString()).isEqualTo("WARN");
        assertThat(s.get(2).path("proposalId").asString()).isEqualTo("pr_warn");
        assertThat(Instant.parse(s.get(2).path("startsAt").asString())).isEqualTo(warnStart.toInstant());
        // a WARN has no end: the key is present, as JSON null
        assertThat(s.get(2).has("endsAt")).isTrue();
        assertThat(s.get(2).get("endsAt").isNull()).isTrue();
    }

    @Test
    void meNeverListsShadowFlag() throws Exception {
        String id = "me_" + UUID.randomUUID();
        join(id, "n" + UUID.randomUUID().toString().substring(0, 8), "BLUE");
        sanction(id, "SHADOW_FLAG", ago(1), null, "pr_shadow_open");
        sanction(id, "SHADOW_FLAG", ago(5), ago(2), "pr_shadow_ended");
        assertThat(sanctionsOf(id)).isEmpty();

        sanction(id, "WARN", ago(3), null, "pr_warn");
        JsonNode s = sanctionsOf(id);
        assertThat(s).hasSize(1);
        assertThat(s.get(0).path("level").asString()).isEqualTo("WARN");
        assertThat(s.get(0).path("proposalId").asString()).isEqualTo("pr_warn");
    }

    @Test
    void meDropsSanctionsEndedOverThirtyDaysAgo() throws Exception {
        String id = "me_" + UUID.randomUUID();
        join(id, "n" + UUID.randomUUID().toString().substring(0, 8), "GREEN");
        // dropped: suspension ended 31 days ago, WARN started 31 days ago
        sanction(id, "SUSPEND_24H", ago(32 * 24), ago(31 * 24), "pr_old_suspension");
        sanction(id, "WARN", ago(31 * 24), null, "pr_old_warn");
        // kept: suspension ended 29 days ago, WARN started 29 days ago
        sanction(id, "SUSPEND_7D", ago(37 * 24), ago(29 * 24), "pr_recent_suspension");
        sanction(id, "WARN", ago(29 * 24), null, "pr_recent_warn");

        JsonNode s = sanctionsOf(id);
        assertThat(s).hasSize(2);
        assertThat(s.get(0).path("proposalId").asString()).isEqualTo("pr_recent_warn");
        assertThat(s.get(1).path("proposalId").asString()).isEqualTo("pr_recent_suspension");
    }
}
