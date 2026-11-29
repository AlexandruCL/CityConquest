package cityconquest.ledger.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import cityconquest.ledger.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** The ledger in OIDC mode: JWTs signed by TestTokens, keys fetched from its JWKS endpoint. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class OidcSecurityIT extends LedgerIntegrationTest {
    static final String ISSUER = "http://issuer.test/realms/cityconquest";
    static final TestTokens TOKENS = new TestTokens();

    @DynamicPropertySource
    static void oidc(DynamicPropertyRegistry r) {
        r.add("ledger.auth.mode", () -> "oidc");
        r.add("ledger.auth.issuer", () -> ISSUER);
        r.add("ledger.auth.jwk-set-uri", TOKENS::jwksUrl);
    }

    @Value("${local.server.port}") int port;

    private Http http() {
        return new Http(port);
    }

    private static Instant inOneHour() {
        return Instant.now().plusSeconds(3600);
    }

    private static String bearer(String jwt) {
        return "Bearer " + jwt;
    }

    private static String playerToken(String sub) {
        return bearer(TOKENS.sign(ISSUER, sub, inOneHour(), List.of("PLAYER"), null));
    }

    private void assertProblem(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(r.body()).path("status").asInt()).isEqualTo(status);
    }

    @Test
    void playerTokenJoinsAndReadsMe() throws Exception {
        String sub = "kc_" + UUID.randomUUID();
        String token = playerToken(sub);
        String handle = "oidc" + UUID.randomUUID().toString().substring(0, 8);

        var joined = http().call("POST", "/v1/players", token, "{\"handle\":\"" + handle + "\",\"teamId\":\"RED\"}");
        assertThat(joined.statusCode()).isEqualTo(201);
        assertThat(json.readTree(joined.body()).path("id").asString()).isEqualTo(sub);

        var me = http().call("GET", "/v1/players/me", token, null);
        assertThat(me.statusCode()).isEqualTo(200);
        JsonNode p = json.readTree(me.body());
        assertThat(p.path("id").asString()).isEqualTo(sub);
        assertThat(p.path("handle").asString()).isEqualTo(handle);
        assertThat(count("player WHERE id = '" + sub + "'")).isEqualTo(1);
    }

    @Test
    void missingTokenReturns401() throws Exception {
        var r = http().call("GET", "/v1/players/me", null, null);
        assertProblem(r, 401);
        assertThat(r.headers().firstValue("WWW-Authenticate")).hasValue("Bearer");
    }

    @Test
    void expiredTokenReturns401() throws Exception {
        // an hour past, far beyond the validator's clock skew
        String jwt = TOKENS.sign(ISSUER, "kc_expired", Instant.now().minusSeconds(3600), List.of("PLAYER"), null);
        assertProblem(http().call("GET", "/v1/players/me", bearer(jwt), null), 401);
    }

    @Test
    void wrongIssuerReturns401() throws Exception {
        String jwt = TOKENS.sign("http://evil.test/realms/cityconquest", "kc_wrong_issuer", inOneHour(), List.of("PLAYER"), null);
        assertProblem(http().call("GET", "/v1/players/me", bearer(jwt), null), 401);
        // control: the same claims with the configured issuer are accepted (404: no player row, but past authentication)
        String good = TOKENS.sign(ISSUER, "kc_wrong_issuer", inOneHour(), List.of("PLAYER"), null);
        assertThat(http().call("GET", "/v1/players/me", bearer(good), null).statusCode()).isEqualTo(404);
    }

    @Test
    void tokenSignedByAnotherKeyReturns401() throws Exception {
        String jwt = TOKENS.signWithOtherKey(ISSUER, "kc_other_key", inOneHour(), List.of("PLAYER"), null);
        assertProblem(http().call("GET", "/v1/players/me", bearer(jwt), null), 401);
    }

    @Test
    void devTokenReturns401InOidcMode() throws Exception {
        assertProblem(http().call("GET", "/v1/players/me", "Bearer dev-someone", null), 401);
    }

    @Test
    void playerTokenCannotApprove403() throws Exception {
        var r = http().call("POST", "/v1/proposals/prop_x/approve", playerToken("kc_player"), "{}");
        assertProblem(r, 403);
    }

    @Test
    void moderatorTokenReachesApprove() throws Exception {
        String jwt = TOKENS.sign(ISSUER, "kc_moderator", inOneHour(), List.of("PLAYER", "MODERATOR"), null);
        var r = http().call("POST", "/v1/proposals/prop_x/approve", bearer(jwt), "{}");
        assertThat(r.statusCode()).isNotIn(401, 403);
    }

    @Test
    void proposeNeedsProposeScope403() throws Exception {
        String readOnly = TOKENS.sign(ISSUER, "kc_agent", inOneHour(), List.of(), "mcp:read");
        assertProblem(http().call("POST", "/v1/proposals", bearer(readOnly), "{}"), 403);
        // contrast: with the scope the request passes authorization (whatever the endpoint then answers)
        String proposer = TOKENS.sign(ISSUER, "kc_agent", inOneHour(), List.of(), "mcp:read mcp:propose");
        assertThat(http().call("POST", "/v1/proposals", bearer(proposer), "{}").statusCode()).isNotIn(401, 403);
    }

    @Test
    void errorsAreProblemJson() throws Exception {
        var unauthorized = http().call("GET", "/v1/players/me", null, null);
        var forbidden = http().call("POST", "/v1/proposals/prop_x/approve", playerToken("kc_player"), "{}");
        assertProblem(unauthorized, 401);
        assertProblem(forbidden, 403);

        JsonNode u = json.readTree(unauthorized.body());
        assertThat(u.path("title").asString()).isEqualTo("Unauthorized");
        assertThat(u.path("detail").asString()).isNotBlank();
        assertThat(u.path("instance").asString()).isEqualTo("/v1/players/me");
        JsonNode f = json.readTree(forbidden.body());
        assertThat(f.path("title").asString()).isEqualTo("Forbidden");
        assertThat(f.path("detail").asString()).isNotBlank();
        assertThat(f.path("instance").asString()).isEqualTo("/v1/proposals/prop_x/approve");
    }

    @Test
    void healthNeedsNoToken() throws Exception {
        assertThat(http().call("GET", "/actuator/health", null, null).statusCode()).isEqualTo(200);
    }
}
