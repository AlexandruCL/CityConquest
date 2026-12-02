package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.stub.McpStubApplication;

/** The agent on a random port against a stub MCP server (the four read tools, three canned cases) started in the test on another random port. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // The test classpath carries the MCP server starter; keep it from opening /mcp on the agent.
        properties = "spring.ai.mcp.server.enabled=false")
class AgentRunIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    private static ConfigurableApplicationContext stub;

    /** Command-line arguments that point a second agent context at the test's Postgres. */
    private static String[] withDb(String... args) {
        String[] db = { "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword() };
        return java.util.stream.Stream.concat(java.util.Arrays.stream(args), java.util.Arrays.stream(db)).toArray(String[]::new);
    }

    @BeforeAll
    static void startStub() {
        stub = SpringApplication.run(McpStubApplication.class, McpStubApplication.ARGS);
    }

    @AfterAll
    static void stopStub() {
        stub.close();
    }

    @DynamicPropertySource
    static void mcpUrl(DynamicPropertyRegistry registry) {
        registry.add("agent.mcp.url", () -> "http://localhost:" + stub.getEnvironment().getProperty("local.server.port"));
    }

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    private HttpResponse<String> send(int port, String method, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Accept", "application/json");
        if (body != null) {
            b.header("Content-Type", "application/json");
        }
        return http.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void assertProblem(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
    }

    @Test
    void runCallsListSuspicionCasesAndReturnsACompletedRun() throws Exception {
        HttpResponse<String> response = send(port, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"2026-12-09\"}");

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode run = json.readTree(response.body());
        assertThat(run.get("runId").asString()).startsWith("run_");
        assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.get("dryRun").asBoolean()).isTrue();
        assertThat(run.get("day").asString()).isEqualTo("2026-12-09");
        assertThat(run.get("caseCount").asInt()).isEqualTo(3);
        assertThat(run.get("summary").asString()).isEqualTo("3 cases, 2 proposals, 1 unclear, 0 skipped");
    }

    /** The stub serves the mock MCP's the mock MCP canned cases and two zones: the "Expected rule-only run on the mock" row. */
    @Test
    void runOnStubFilesExpectedProposals() throws Exception {
        JsonNode run = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"2026-12-09\"}").body());

        JsonNode proposals = run.get("proposals");
        assertThat(proposals).hasSize(2);
        JsonNode sanction = proposals.get(0);
        assertThat(sanction.get("tool").asString()).isEqualTo("propose_sanction");
        assertThat(sanction.get("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(sanction.get("dedupeKey").asString()).isEqualTo("sanction:TELEPORT_MOCK:2026-12-09");
        assertThat(sanction.get("caseIds")).extracting(JsonNode::asString).containsExactly("case_0193c8a1");
        assertThat(sanction.get("playerIds")).extracting(JsonNode::asString).containsExactly("pl_0417");
        JsonNode dismissal = proposals.get(1);
        assertThat(dismissal.get("tool").asString()).isEqualTo("propose_case_dismissal");
        assertThat(dismissal.get("pattern").asString()).isEqualTo("OLD_TOWN_MULTIPATH");
        assertThat(dismissal.get("dedupeKey").asString()).isEqualTo("dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-09");
        assertThat(dismissal.get("caseIds")).extracting(JsonNode::asString).containsExactly("case_0193c8c2");
        assertThat(run.get("unclear")).extracting(JsonNode::asString).containsExactly("case_0193c8b7");
        assertThat(run.get("skipped")).isEmpty();
    }

    @Test
    void runSendsAgentRunIdHeader() throws Exception {
        McpStubApplication.RUN_ID_HEADERS.clear();

        JsonNode run = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"2026-12-09\"}").body());

        assertThat(McpStubApplication.RUN_ID_HEADERS).hasSizeGreaterThanOrEqualTo(4)
                .containsOnly(run.get("runId").asString());
    }

    @Test
    void gatherDeadlineGives502() throws Exception {
        McpStubApplication.delayMs = 5000;
        try (ConfigurableApplicationContext slow = SpringApplication.run(AgentApplication.class,
                withDb("--server.port=0", "--spring.ai.mcp.server.enabled=false", "--agent.gather-deadline=500ms",
                "--agent.mcp.url=http://localhost:" + stub.getEnvironment().getProperty("local.server.port")))) {
            int slowPort = Integer.parseInt(slow.getEnvironment().getProperty("local.server.port"));

            HttpResponse<String> response = send(slowPort, "POST", "/v1/runs", "{\"dryRun\":true}");

            assertThat(response.statusCode()).isEqualTo(502);
            assertProblem(response);
            assertThat(json.readTree(response.body()).get("detail").asString()).isEqualTo("MCP server unavailable");
        } finally {
            McpStubApplication.delayMs = 0;
        }
    }

    @Test
    void getReturnsTheStoredRun() throws Exception {
        JsonNode created = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":true}").body());

        HttpResponse<String> response = send(port, "GET", "/v1/runs/" + created.get("runId").asString(), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body())).isEqualTo(created);
    }

    @Test
    void getUnknownRunReturns404() throws Exception {
        HttpResponse<String> response = send(port, "GET", "/v1/runs/run_unknown", null);

        assertThat(response.statusCode()).isEqualTo(404);
        assertProblem(response);
    }

    @Test
    void missingDryRunReturns400() throws Exception {
        HttpResponse<String> response = send(port, "POST", "/v1/runs", "{\"day\":\"2026-12-09\"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertProblem(response);
        assertThat(json.readTree(response.body()).get("detail").asString()).isEqualTo("dryRun is required");
    }

    @Test
    void badDayReturns400() throws Exception {
        HttpResponse<String> response = send(port, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"09.12.2026\"}");

        assertThat(response.statusCode()).isEqualTo(400);
        assertProblem(response);
        assertThat(json.readTree(response.body()).get("detail").asString()).isEqualTo("day must be YYYY-MM-DD");
    }

    @Test
    void missingBodyReturns400() throws Exception {
        HttpResponse<String> response = send(port, "POST", "/v1/runs", null);

        assertThat(response.statusCode()).isEqualTo(400);
        assertProblem(response);
    }

    /** No run ID comes back on an error, so the test reads the FAILED run from agentdb. */
    @Test
    void mcpServerDownReturns502AndStoresFailedRun() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        JdbcClient db = JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        db.sql("DELETE FROM agent_step").update();
        db.sql("DELETE FROM agent_run").update();
        try (ConfigurableApplicationContext down = SpringApplication.run(AgentApplication.class,
                withDb("--server.port=0", "--spring.ai.mcp.server.enabled=false", "--agent.mcp.url=http://localhost:" + closedPort))) {
            int downPort = Integer.parseInt(down.getEnvironment().getProperty("local.server.port"));

            HttpResponse<String> response = send(downPort, "POST", "/v1/runs", "{\"dryRun\":true}");

            assertThat(response.statusCode()).isEqualTo(502);
            assertProblem(response);
            assertThat(db.sql("SELECT status FROM agent_run").query(String.class).list()).containsExactly("FAILED");
        }
    }

    /** H15: provider 1 (gemini) answers 429, provider 2 (groq) answers a valid Diagnosis; gemini is asked once for the whole run. */
    @Test
    void runFinishesWhenFirstProviderGives429() throws Exception {
        JdbcClient db = JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        try (cityconquest.stub.LlmStub gemini = new cityconquest.stub.LlmStub(); cityconquest.stub.LlmStub groq = new cityconquest.stub.LlmStub()) {
            gemini.status = 429;
            try (ConfigurableApplicationContext live = SpringApplication.run(AgentApplication.class,
                    withDb("--server.port=0", "--spring.ai.mcp.server.enabled=false", "--agent.llm.mode=live",
                            "--agent.llm.gemini.base-url=" + gemini.url(), "--agent.llm.gemini.api-key=k", "--agent.llm.gemini.model=gem",
                            "--agent.llm.groq.base-url=" + groq.url(), "--agent.llm.groq.api-key=k", "--agent.llm.groq.model=grq",
                            "--agent.mcp.url=http://localhost:" + stub.getEnvironment().getProperty("local.server.port")))) {
                int livePort = Integer.parseInt(live.getEnvironment().getProperty("local.server.port"));

                HttpResponse<String> response = send(livePort, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"2026-12-12\"}");

                assertThat(response.statusCode()).isEqualTo(201);
                JsonNode run = json.readTree(response.body());
                assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
                String runId = run.get("runId").asString();
                assertThat(db.sql("SELECT DISTINCT output->>'provider' FROM agent_step WHERE run_id = ? AND kind = 'GROUP' AND output->>'provider' IS NOT NULL AND output->>'error' IS NULL")
                        .param(runId).query(String.class).list()).containsExactly("groq");
                assertThat(db.sql("SELECT output->>'error' FROM agent_step WHERE run_id = ? AND kind = 'GROUP' AND output->>'provider' = 'gemini'")
                        .param(runId).query(String.class).list()).hasSize(1).allSatisfy(e -> assertThat(e).contains("429"));
                assertThat(groq.hits.get()).isGreaterThanOrEqualTo(1);
            }
        }
    }

    @Test
    void healthNeedsNoAuthorization()throws Exception {
        HttpResponse<String> response = send(port, "GET", "/actuator/health", null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).get("status").asString()).isEqualTo("UP");
    }
}
