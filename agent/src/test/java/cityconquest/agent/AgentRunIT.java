package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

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

/** The agent on a random port against a stub MCP server (the read and propose tools, four canned cases) started in the test on another random port. */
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
        assertThat(run.get("caseCount").asInt()).isEqualTo(4);
        assertThat(run.get("summary").asString()).isEqualTo("4 cases, 6 proposals, 1 unclear, 0 skipped");
    }

    private static String tool(JsonNode proposal) {
        return proposal.get("tool").asString();
    }

    private static List<String> strings(JsonNode array) {
        return java.util.stream.StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).toList();
    }

    private static int portOf(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
    }

    /** A run on a stub whose tools/list leaves out propose_hex_weight, through a second agent on the same agentdb. */
    private JsonNode runWithoutWeightTool(boolean dryRun, String day) throws Exception {
        String[] noWeight = java.util.stream.Stream.concat(java.util.Arrays.stream(McpStubApplication.ARGS), java.util.stream.Stream.of("--stub.weight=false"))
                .toArray(String[]::new);
        try (ConfigurableApplicationContext offered = SpringApplication.run(McpStubApplication.class, noWeight);
             ConfigurableApplicationContext agent = SpringApplication.run(AgentApplication.class,
                     withDb("--server.port=0", "--spring.ai.mcp.server.enabled=false", "--agent.mcp.url=http://localhost:" + portOf(offered)))) {
            HttpResponse<String> response = send(portOf(agent), "POST", "/v1/runs", "{\"dryRun\":" + dryRun + ",\"day\":\"" + day + "\"}");
            assertThat(response.statusCode()).isEqualTo(201);
            return json.readTree(response.body());
        }
    }

    /** The stub serves the Week 3 canned data of the mock MCP: the "Expected run on the mock" row, with the actions in proposal order. */
    @Test
    void mockRunGivesAllFiveActions() throws Exception {
        McpStubApplication.PROPOSE_CALLS.clear();
        McpStubApplication.PROPOSE_KEYS.clear();

        JsonNode run = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":false,\"day\":\"2026-12-20\"}").body());

        JsonNode proposals = run.get("proposals");
        assertThat(proposals).extracting(AgentRunIT::tool).containsExactly("propose_sanction", "propose_case_dismissal",
                "propose_case_dismissal", "propose_detector_rule", "propose_hex_mask", "propose_hex_weight");
        assertThat(proposals).extracting(p -> p.get("dedupeKey").asString()).containsExactly(
                "sanction:TELEPORT_MOCK:2026-12-20", "dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-20",
                "dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-20", "rule:OLD_TOWN_MULTIPATH@old_town:2026-12-20",
                "mask:TRANSIT_PASSENGER@tram_corridor:2026-12-20", "weight:DOMINANCE:2026-12-20");
        // Each propose call hands its dedupe_key to the MCP server, which files the proposal under it (W4 takeover, Q2).
        assertThat(McpStubApplication.PROPOSE_KEYS).containsExactlyElementsOf(proposals.findValuesAsString("dedupeKey"));
        assertThat(proposals).allSatisfy(p -> {
            assertThat(p.get("proposalId").asString()).startsWith("prop_");
            assertThat(p.get("provider").asString()).isEqualTo("recorded");
            assertThat(p.get("rationale").asString()).isNotBlank();
        });
        JsonNode sanction = proposals.get(0);
        assertThat(sanction.get("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(strings(sanction.get("caseIds"))).containsExactly("case_0193c8a1");
        assertThat(strings(sanction.get("playerIds"))).containsExactly("pl_0417");
        assertThat(strings(sanction.get("args").get("playerIds"))).containsExactly("pl_0417");
        assertThat(sanction.get("args").has("rationale")).isFalse();
        assertThat(strings(proposals.get(1).get("caseIds"))).containsExactly("case_0193c8d4");
        assertThat(proposals.get(1).get("pattern").asString()).isEqualTo("TRANSIT_PASSENGER");
        assertThat(strings(proposals.get(2).get("caseIds"))).containsExactly("case_0193c8c2");
        assertThat(proposals.get(2).get("pattern").asString()).isEqualTo("OLD_TOWN_MULTIPATH");
        JsonNode rule = proposals.get(3).get("args");
        assertThat(rule.get("rule").asString()).isEqualTo("TELEPORT");
        assertThat(rule.get("parameter").asString()).isEqualTo("accuracyGateM");
        assertThat(rule.get("newValue").asInt()).isEqualTo(30);
        assertThat(rule.get("zone").asString()).isEqualTo("old_town");
        JsonNode mask = proposals.get(4).get("args");
        assertThat(strings(mask.get("hexes"))).containsExactly("891ec2a1d2bffff", "891ec2a1d2fffff");
        assertThat(mask.get("reason").asString()).isEqualTo("TRANSIT");
        JsonNode weight = proposals.get(5).get("args");
        assertThat(strings(weight.get("hexes"))).containsExactly("891ec2a1d23ffff");
        assertThat(weight.get("weight").asDouble()).isEqualTo(0.5);
        assertThat(weight.get("until").asString()).isEqualTo("2027-02-01T00:00:00Z");
        assertThat(run.get("clusters")).extracting(c -> c.get("pattern").asString())
                .containsExactly("TELEPORT_MOCK", "SPEED_CAPTURE", "TRANSIT_PASSENGER", "OLD_TOWN_MULTIPATH", "DOMINANCE");
        assertThat(strings(run.get("unclear"))).containsExactly("case_0193c8b7");
        assertThat(run.get("skipped")).isEmpty();
        assertThat(run.get("summary").asString()).isEqualTo("4 cases, 6 proposals, 1 unclear, 0 skipped");
        assertThat(run.get("traceId").asString()).matches("[0-9a-f]{32}");
        assertThat(McpStubApplication.PROPOSE_CALLS).containsExactly("propose_sanction", "propose_case_dismissal", "propose_case_dismissal",
                "propose_detector_rule", "propose_hex_mask", "propose_hex_weight");
    }

    @Test
    void toolNotOfferedIsSkipped() throws Exception {
        McpStubApplication.PROPOSE_CALLS.clear();

        JsonNode run = runWithoutWeightTool(false, "2026-12-21");

        assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(run.get("proposals")).extracting(AgentRunIT::tool).containsExactly("propose_sanction", "propose_case_dismissal",
                "propose_case_dismissal", "propose_detector_rule", "propose_hex_mask");
        assertThat(run.get("skipped")).singleElement().satisfies(s -> {
            assertThat(s.get("dedupeKey").asString()).isEqualTo("weight:DOMINANCE:2026-12-21");
            assertThat(s.get("reason").asString()).isEqualTo("tool not offered");
        });
        assertThat(run.get("summary").asString()).isEqualTo("4 cases, 5 proposals, 1 unclear, 1 skipped");
        assertThat(McpStubApplication.PROPOSE_CALLS).doesNotContain("propose_hex_weight").hasSize(5);
    }

    @Test
    void maskWithoutHexesIsSkipped() throws Exception {
        McpStubApplication.caseHexes = false;
        McpStubApplication.PROPOSE_CALLS.clear();
        try {
            JsonNode run = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":false,\"day\":\"2026-12-22\"}").body());

            assertThat(run.get("status").asString()).isEqualTo("COMPLETED");
            assertThat(run.get("proposals")).extracting(AgentRunIT::tool).containsExactly("propose_sanction", "propose_case_dismissal",
                    "propose_case_dismissal", "propose_detector_rule", "propose_hex_weight");
            assertThat(run.get("skipped")).singleElement().satisfies(s -> {
                assertThat(s.get("dedupeKey").asString()).isEqualTo("mask:TRANSIT_PASSENGER@tram_corridor:2026-12-22");
                assertThat(s.get("reason").asString()).isEqualTo("no hexes");
            });
            assertThat(McpStubApplication.PROPOSE_CALLS).doesNotContain("propose_hex_mask");
        } finally {
            McpStubApplication.caseHexes = true;
        }
    }

    @Test
    void dryRunListsSkippedButProposesNothing() throws Exception {
        McpStubApplication.PROPOSE_CALLS.clear();

        JsonNode run = runWithoutWeightTool(true, "2026-12-23");

        assertThat(run.get("dryRun").asBoolean()).isTrue();
        // The same skip as the real run, from the same tools/list.
        assertThat(run.get("skipped")).singleElement().satisfies(s -> {
            assertThat(s.get("dedupeKey").asString()).isEqualTo("weight:DOMINANCE:2026-12-23");
            assertThat(s.get("reason").asString()).isEqualTo("tool not offered");
        });
        assertThat(run.get("proposals")).hasSize(5).allSatisfy(p -> assertThat(p.get("proposalId").isNull()).isTrue());
        assertThat(McpStubApplication.PROPOSE_CALLS).isEmpty();
    }

    /** The Week 2 expectations that still hold on the Week 3 data: the sanction and the Old Town dismissal are in the run. */
    @Test
    void runOnStubFilesExpectedProposals() throws Exception {
        JsonNode run = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"2026-12-09\"}").body());

        JsonNode proposals = run.get("proposals");
        assertThat(proposals).hasSize(6);
        JsonNode sanction = proposals.get(0);
        assertThat(sanction.get("tool").asString()).isEqualTo("propose_sanction");
        assertThat(sanction.get("level").asString()).isEqualTo("SUSPEND_24H");
        assertThat(sanction.get("dedupeKey").asString()).isEqualTo("sanction:TELEPORT_MOCK:2026-12-09");
        assertThat(sanction.get("caseIds")).extracting(JsonNode::asString).containsExactly("case_0193c8a1");
        assertThat(sanction.get("playerIds")).extracting(JsonNode::asString).containsExactly("pl_0417");
        JsonNode dismissal = proposals.get(2);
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
    void mcpRequestsCarryTraceparentOfTheRun() throws Exception {
        McpStubApplication.TRACEPARENTS.clear();

        JsonNode run = json.readTree(send(port, "POST", "/v1/runs", "{\"dryRun\":true,\"day\":\"2026-12-09\"}").body());

        String traceId = run.get("traceId").asString();
        assertThat(traceId).matches("[0-9a-f]{32}");
        List<String> headers = List.copyOf(McpStubApplication.TRACEPARENTS);
        assertThat(headers).hasSizeGreaterThanOrEqualTo(4).allMatch(h -> h.matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-01$"));
        assertThat(headers).allSatisfy(h -> assertThat(h.substring(3, 35)).isEqualTo(traceId));
        assertThat(headers.stream().map(h -> h.substring(36, 52)).toList()).doesNotHaveDuplicates();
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
                assertThat(db.sql("SELECT DISTINCT provider FROM agent_step WHERE run_id = ? AND kind = 'DIAGNOSE' AND provider IS NOT NULL AND error IS NULL")
                        .param(runId).query(String.class).list()).containsExactly("groq");
                assertThat(db.sql("SELECT error FROM agent_step WHERE run_id = ? AND kind = 'DIAGNOSE' AND provider = 'gemini'")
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
