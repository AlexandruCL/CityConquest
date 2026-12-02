package cityconquest.mockmcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Plain-HTTP JSON-RPC against POST /mcp (stateless Streamable HTTP) on a random port. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MockMcpIT {

    // Maven runs the tests with agent-mock-mcp/ as the working directory.
    private static final Path TOOLS_JSON = Path.of("..", "contracts", "mcp", "tools.json");

    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    /** The JSON-RPC result; unwraps an SSE "data:" line when the server answers as an event stream. */
    private JsonNode rpc(String method, String params) throws Exception {
        String request = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}";
        String body = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(request)).build(), HttpResponse.BodyHandlers.ofString()).body();
        String payload = body.lines().filter(l -> l.startsWith("data:")).map(l -> l.substring(5).trim()).findFirst().orElse(body);
        return json.readTree(payload).get("result");
    }

    private JsonNode callTool(String name, String arguments) throws Exception {
        JsonNode result = rpc("tools/call", "{\"name\":\"" + name + "\",\"arguments\":" + arguments + "}");
        assertThat(result.path("isError").asBoolean(false)).isFalse();
        return json.readTree(result.get("content").get(0).get("text").asString());
    }

    @Test
    void toolsListHasTheElevenNamesOfTheContract() throws Exception {
        List<String> expected = new ArrayList<>();
        json.readTree(TOOLS_JSON.toFile()).forEach(t -> expected.add(t.get("name").asString()));
        List<String> actual = new ArrayList<>();
        rpc("tools/list", "{}").get("tools").forEach(t -> actual.add(t.get("name").asString()));

        assertThat(expected).hasSize(11);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void listSuspicionCasesReturnsFourCannedCases() throws Exception {
        JsonNode cases = callTool("list_suspicion_cases", "{\"day\":\"2026-12-09\",\"minScore\":0.5,\"limit\":200}").get("cases");

        assertThat(cases).hasSize(4);
        assertThat(cases.findValuesAsString("caseId")).containsExactly("case_0193c8a1", "case_0193c8b7", "case_0193c8d4", "case_0193c8c2");
        assertThat(cases.findValuesAsString("playerId")).containsExactly("pl_0417", "pl_1102", "pl_0581", "pl_0733");
        JsonNode tram = cases.get(2);
        assertThat(tram.get("ruleHits")).extracting(JsonNode::asString).containsExactly("SPEED", "STEPS");
        assertThat(tram.get("modelScore").asDouble()).isEqualTo(0.76);
        assertThat(tram.get("zone").asString()).isEqualTo("tram_corridor");
        assertThat(tram.get("evidenceIds")).extracting(JsonNode::asString).containsExactly("pos_93001", "pos_93002");
        assertThat(tram.get("hexes")).extracting(JsonNode::asString).containsExactly("891ec2a1d2bffff", "891ec2a1d2fffff");
    }

    @Test
    void proposeSanctionReturnsPendingWithItsDedupeKey() throws Exception {
        JsonNode proposal = callTool("propose_sanction",
                "{\"playerIds\":[\"pl_0417\"],\"level\":\"WARN\",\"caseIds\":[\"case_0193c8a1\"],\"rationale\":\"test\"}");

        assertThat(proposal.get("proposalId").asString()).isEqualTo("prop_mock_0001");
        assertThat(proposal.get("status").asString()).isEqualTo("PENDING");
        assertThat(proposal.get("dedupeKey").asString()).isEqualTo("mock:propose_sanction");
        assertThat(proposal.get("duplicateOf").isNull()).isTrue();
    }

    @Test
    void healthNeedsNoAuthorization() throws Exception {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).get("status").asString()).isEqualTo("UP");
    }
}
