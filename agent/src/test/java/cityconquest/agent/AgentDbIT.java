package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.stub.McpStubApplication;

/** What a run leaves in agentdb and how the one-run lease behaves, on a real Postgres and the stub MCP server. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.ai.mcp.server.enabled=false")
class AgentDbIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    private static ConfigurableApplicationContext stub;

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

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient db;

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void cleanTables() {
        for (String table : List.of("agent_step", "agent_run", "proposal_link", "agent_lease")) {
            db.sql("DELETE FROM " + table).update();
        }
    }

    private HttpResponse<String> post(int port, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/runs"))
                .header("Accept", "application/json").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> run(String day, boolean dryRun) throws Exception {
        return post(port, "{\"dryRun\":" + dryRun + ",\"day\":\"" + day + "\"}");
    }

    private CompletableFuture<HttpResponse<String>> runAsync(String day) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return run(day, true);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private int count(String table) {
        return db.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    @Test
    void runAndStepsAreStored() throws Exception {
        HttpResponse<String> response = run("2026-12-09", false);

        assertThat(response.statusCode()).isEqualTo(201);
        JsonNode created = json.readTree(response.body());
        String runId = created.get("runId").asString();
        assertThat(db.sql("SELECT status || '|' || case_count || '|' || dry_run FROM agent_run WHERE id = ?").param(runId)
                .query(String.class).single()).isEqualTo("COMPLETED|4|false");
        assertThat(db.sql("SELECT kind || ':' || coalesce(tool, '-') FROM agent_step WHERE run_id = ? ORDER BY seq")
                .param(runId).query(String.class).list())
                .containsExactly("GATHER:list_suspicion_cases", "GATHER:get_known_false_positive_zones",
                        "GATHER:get_hex_dominance", "GATHER:list_proposals", "GATHER:-", "GROUP:-", "DIAGNOSE:-", "DIAGNOSE:-", "DIAGNOSE:-", "DIAGNOSE:-", "DIAGNOSE:-",
                        "VALIDATE:-", "ACT:tools/list", "ACT:propose_sanction", "ACT:propose_case_dismissal", "ACT:propose_case_dismissal",
                        "ACT:propose_detector_rule", "ACT:propose_hex_mask", "ACT:propose_hex_weight", "ACT:-", "REPORT:-");
        assertThat(db.sql("SELECT seq FROM agent_step WHERE run_id = ? ORDER BY seq").param(runId).query(Integer.class).list())
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21);
        assertThat(db.sql("SELECT dedupe_key FROM proposal_link WHERE run_id = ? ORDER BY dedupe_key").param(runId)
                .query(String.class).list()).containsExactlyInAnyOrder("sanction:TELEPORT_MOCK:2026-12-09",
                        "dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-09", "dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-09",
                        "rule:OLD_TOWN_MULTIPATH@old_town:2026-12-09", "mask:TRANSIT_PASSENGER@tram_corridor:2026-12-09",
                        "weight:DOMINANCE:2026-12-09");
        HttpResponse<String> get = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/runs/" + runId)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(json.readTree(get.body())).isEqualTo(created);
    }

    /** A second agent in live mode: gemini answers the given status, groq answers a valid Diagnosis; returns the run's id. */
    private String liveRun(int geminiStatus, String day) throws Exception {
        try (cityconquest.stub.LlmStub gemini = new cityconquest.stub.LlmStub(); cityconquest.stub.LlmStub groq = new cityconquest.stub.LlmStub()) {
            gemini.status = geminiStatus;
            String[] args = Stream.of("--server.port=0", "--spring.ai.mcp.server.enabled=false", "--agent.llm.mode=live",
                    "--agent.llm.gemini.base-url=" + gemini.url(), "--agent.llm.gemini.api-key=k", "--agent.llm.gemini.model=gem",
                    "--agent.llm.groq.base-url=" + groq.url(), "--agent.llm.groq.api-key=k", "--agent.llm.groq.model=grq",
                    "--agent.mcp.url=http://localhost:" + stub.getEnvironment().getProperty("local.server.port"),
                    "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                    "--spring.datasource.password=" + POSTGRES.getPassword()).toArray(String[]::new);
            try (ConfigurableApplicationContext live = SpringApplication.run(AgentApplication.class, args)) {
                int livePort = Integer.parseInt(live.getEnvironment().getProperty("local.server.port"));
                HttpResponse<String> response = post(livePort, "{\"dryRun\":true,\"day\":\"" + day + "\"}");
                assertThat(response.statusCode()).isEqualTo(201);
                return json.readTree(response.body()).get("runId").asString();
            }
        }
    }

    private JsonNode trace(String runId) throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/runs/" + runId + "/trace")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        return json.readTree(r.body());
    }

    @Test
    void traceListsStepsInSeqOrder() throws Exception {
        JsonNode created = json.readTree(run("2026-12-15", true).body());
        String runId = created.get("runId").asString();

        JsonNode trace = trace(runId);

        assertThat(trace.get("runId").asString()).isEqualTo(runId);
        assertThat(trace.get("traceId").asString()).isEqualTo(created.get("traceId").asString()).matches("[0-9a-f]{32}")
                .isEqualTo(db.sql("SELECT trace_id FROM agent_run WHERE id = ?").param(runId).query(String.class).single());
        JsonNode steps = trace.get("steps");
        assertThat(steps).extracting(s -> s.get("seq").asInt())
                .containsExactlyElementsOf(db.sql("SELECT seq FROM agent_step WHERE run_id = ? ORDER BY seq").param(runId).query(Integer.class).list());
        assertThat(steps).extracting(s -> s.get("kind").asString()).contains("GATHER", "DIAGNOSE", "VALIDATE", "ACT", "REPORT");
        assertThat(steps.get(0).get("seq").asInt()).isEqualTo(1);
        assertThat(steps.get(0).get("kind").asString()).isEqualTo("GATHER");
        assertThat(steps.get(steps.size() - 1).get("kind").asString()).isEqualTo("REPORT");
        assertThat(steps).allSatisfy(s -> assertThat(s.has("at")).isTrue());
    }

    @Test
    void diagnoseStepCarriesProviderModelAndLatency() throws Exception {
        String runId = liveRun(200, "2026-12-16");

        JsonNode diagnose = null;
        for (JsonNode s : trace(runId).get("steps")) {
            if (s.get("kind").asString().equals("DIAGNOSE") && "gemini".equals(s.get("provider").asString())) {
                diagnose = s;
                break;
            }
        }

        assertThat(diagnose).as("a gemini DIAGNOSE step").isNotNull();
        assertThat(diagnose.get("model").asString()).isEqualTo("gem");
        assertThat(diagnose.get("latencyMs").asInt()).isGreaterThanOrEqualTo(0);
        assertThat(diagnose.get("tokensIn").asInt()).isEqualTo(10);
        assertThat(diagnose.get("tokensOut").asInt()).isEqualTo(5);
        assertThat(diagnose.get("error").isNull()).isTrue();
        assertThat(diagnose.get("input").isArray()).isTrue();
        assertThat(diagnose.get("input").get(0).has("role")).isTrue();
        assertThat(diagnose.get("input").get(0).has("content")).isTrue();
        assertThat(diagnose.get("output").asString()).contains("TELEPORT_MOCK");
    }

    @Test
    void failedModelCallIsADiagnoseStepWithError() throws Exception {
        String runId = liveRun(429, "2026-12-17");

        assertThat(db.sql("SELECT error FROM agent_step WHERE run_id = ? AND kind = 'DIAGNOSE' AND provider = 'gemini'").param(runId)
                .query(String.class).list()).hasSize(1).allSatisfy(e -> assertThat(e).contains("429"));
        assertThat(db.sql("SELECT output IS NULL FROM agent_step WHERE run_id = ? AND kind = 'DIAGNOSE' AND provider = 'gemini'").param(runId)
                .query(Boolean.class).single()).isTrue();
        assertThat(db.sql("SELECT count(*) FROM agent_step WHERE run_id = ? AND kind = 'DIAGNOSE' AND provider = 'groq' AND error IS NULL").param(runId)
                .query(Integer.class).single()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void unknownRunTraceIs404() throws Exception {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/runs/run_nope/trace")).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(json.readTree(r.body()).get("detail").asString()).isEqualTo("Run run_nope not found");
    }

    @Test
    void secondRunSkipsLinkedKeys() throws Exception {
        JsonNode first = json.readTree(run("2026-12-10", false).body());
        JsonNode second = json.readTree(run("2026-12-10", false).body());

        assertThat(first.get("proposals")).hasSize(6);
        assertThat(second.get("proposals")).isEmpty();
        assertThat(second.get("skipped")).extracting(s -> s.get("dedupeKey").asString()).containsExactlyInAnyOrder(
                "sanction:TELEPORT_MOCK:2026-12-10", "dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-10",
                "dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-10", "rule:OLD_TOWN_MULTIPATH@old_town:2026-12-10",
                "mask:TRANSIT_PASSENGER@tram_corridor:2026-12-10", "weight:DOMINANCE:2026-12-10");
        assertThat(second.get("skipped")).extracting(s -> s.get("reason").asString()).containsOnly("linked");
        assertThat(second.get("summary").asString()).isEqualTo("4 cases, 0 proposals, 1 unclear, 6 skipped");
        assertThat(count("proposal_link")).isEqualTo(6);
    }

    @Test
    void dryRunStoresNoLinks() throws Exception {
        JsonNode dry = json.readTree(run("2026-12-11", true).body());

        assertThat(dry.get("proposals")).hasSize(6);
        assertThat(count("proposal_link")).isZero();
        assertThat(count("agent_run")).isEqualTo(1);
        // A later real run for the same day is not skipped.
        assertThat(json.readTree(run("2026-12-11", false).body()).get("skipped")).isEmpty();
    }

    @Test
    void twoConcurrentRunsOneWins() throws Exception {
        McpStubApplication.entered = new CountDownLatch(1);
        McpStubApplication.hold = new CountDownLatch(1);
        try {
            CompletableFuture<HttpResponse<String>> first = runAsync("2026-12-12");
            assertThat(McpStubApplication.entered.await(10, TimeUnit.SECONDS)).as("first run reached the stub").isTrue();

            HttpResponse<String> loser = runAsync("2026-12-12").get(10, TimeUnit.SECONDS);

            assertThat(loser.statusCode()).isEqualTo(409);
            assertThat(json.readTree(loser.body()).get("detail").asString()).isEqualTo("Another run is in progress");
            McpStubApplication.hold.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(201);
            assertThat(count("agent_run")).isEqualTo(1);
            assertThat(count("agent_lease")).isZero();
        } finally {
            McpStubApplication.hold.countDown();
            McpStubApplication.entered = null;
            McpStubApplication.hold = null;
        }
    }

    @Test
    void expiredLeaseIsTakenOver() throws Exception {
        db.sql("INSERT INTO agent_lease(name, run_id, expires_at) VALUES ('steward', 'run_live', now() + interval '10 minutes')").update();
        assertThat(run("2026-12-13", true).statusCode()).isEqualTo(409);
        assertThat(db.sql("SELECT run_id FROM agent_lease").query(String.class).single()).isEqualTo("run_live");

        db.sql("UPDATE agent_lease SET run_id = 'run_dead', expires_at = now() - interval '1 minute'").update();

        assertThat(run("2026-12-13", true).statusCode()).isEqualTo(201);
        assertThat(count("agent_lease")).isZero();
    }

    @Test
    void failedRunReleasesLeaseAndIsStoredFailed() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        String[] args = Stream.of("--server.port=0", "--spring.ai.mcp.server.enabled=false", "--agent.mcp.url=http://localhost:" + closedPort,
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword()).toArray(String[]::new);
        try (ConfigurableApplicationContext down = SpringApplication.run(AgentApplication.class, args)) {
            int downPort = Integer.parseInt(down.getEnvironment().getProperty("local.server.port"));

            assertThat(post(downPort, "{\"dryRun\":true,\"day\":\"2026-12-14\"}").statusCode()).isEqualTo(502);
        }

        assertThat(db.sql("SELECT status || '|' || summary FROM agent_run").query(String.class).list())
                .containsExactly("FAILED|MCP server unavailable");
        assertThat(count("agent_lease")).isZero();
        // The lease is free again: the next run is not refused.
        assertThat(run("2026-12-14", true).statusCode()).isEqualTo(201);
    }
}
