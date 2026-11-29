package cityconquest.ledger.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;

import cityconquest.ledger.LedgerApplication;
import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.env.Environment;

/** AUTH=dev (the default): "Bearer dev-id" tokens and the roles and scopes of the identity table. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class DevSecurityIT extends LedgerIntegrationTest {
    @Value("${local.server.port}") int port;
    @Autowired Environment env;

    private HttpResponse<String> call(String method, String path, String token, String body) throws Exception {
        return new Http(port).call(method, path, token == null ? null : "Bearer " + token, body);
    }

    private void assertProblem(HttpResponse<String> r, int status) {
        assertThat(r.statusCode()).isEqualTo(status);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(json.readTree(r.body()).path("status").asInt()).isEqualTo(status);
    }

    @Test
    void moderatorDevTokenHasModeratorRole() throws Exception {
        for (String path : new String[] {"/v1/proposals/prop_x/approve", "/v1/proposals/prop_x/reject"}) {
            assertThat(call("POST", path, "dev-moderator", "{}").statusCode()).as("dev-moderator " + path).isNotIn(401, 403);
            assertThat(call("POST", path, "dev-admin", "{}").statusCode()).as("dev-admin " + path).isNotIn(401, 403);
            assertProblem(call("POST", path, "dev-somebody", "{}"), 403);
        }
    }

    @Test
    void mcpProposerDevTokenHasProposeScope() throws Exception {
        assertThat(call("POST", "/v1/proposals", "dev-mcp-proposer", "{}").statusCode()).isNotIn(401, 403);
        assertProblem(call("POST", "/v1/proposals", "dev-mcp", "{}"), 403);
        assertProblem(call("POST", "/v1/proposals", "dev-somebody", "{}"), 403);
    }

    @Test
    void reservedDevTokensAreNotPlayers() throws Exception {
        for (String reserved : new String[] {"dev-moderator", "dev-admin", "dev-mcp", "dev-mcp-proposer"}) {
            assertProblem(call("GET", "/v1/players/me", reserved, null), 403);
        }
    }

    @Test
    void invalidDevIdReturns401() throws Exception {
        for (String token : new String[] {"dev-a b", "dev-", "dev-a/b", "dev-a;b", "dev-" + "a".repeat(181)}) {
            assertProblem(call("GET", "/v1/players/me", token, null), 401);
        }
        // the limit itself is valid: 180 characters pass authentication (404: no player row)
        assertThat(call("GET", "/v1/players/me", "dev-" + "a".repeat(180), null).statusCode()).isEqualTo(404);
        assertThat(call("GET", "/v1/players/me", "dev-a:b.c_d-e", null).statusCode()).isEqualTo(404);
    }

    @Test
    void unknownAuthModeRefusesToStart() {
        // command-line arguments outrank application.yml, where mode is ${AUTH:dev}
        var app = new SpringApplicationBuilder(LedgerApplication.class).web(WebApplicationType.SERVLET);
        assertThatThrownBy(() -> app.run("--ledger.auth.mode=bogus", "--server.port=0", "--management.server.port=-1",
                "--ledger.points.enabled=false",
                "--GAMEDB_URL=" + env.getProperty("GAMEDB_URL"),
                "--GAMEDB_USER=" + env.getProperty("GAMEDB_USER"),
                "--GAMEDB_PASSWORD=" + env.getProperty("GAMEDB_PASSWORD"),
                "--KAFKA_BOOTSTRAP=" + env.getProperty("KAFKA_BOOTSTRAP")))
                .rootCause().hasMessage("AUTH must be dev or oidc");
    }
}
