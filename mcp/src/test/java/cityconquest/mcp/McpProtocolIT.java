package cityconquest.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "arena.auth=dev")
class McpProtocolIT {
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @MockitoBean ArenaClients upstream;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void discoversTheReadToolsAndTheDefaultProposeToolsAndRequiresAuthentication() throws Exception {
        assertThat(rpc(null, "tools/list", Map.of()).statusCode()).isEqualTo(401);
        var result = result("dev-mcp", "tools/list", Map.of());
        assertThat(result.path("tools").findValuesAsString("name")).containsExactlyInAnyOrder(
                "list_suspicion_cases", "get_player_movement_summary", "get_hex_dominance", "get_known_false_positive_zones",
                "list_proposals", "propose_sanction", "propose_case_dismissal", "propose_capture_hold",
                "propose_detector_rule", "propose_hex_mask", "propose_hex_weight");
    }

    @Test
    void readToolReturnsLiveStructuredDataAndValidatesArguments() throws Exception {
        when(upstream.query(ArgumentMatchers.any(), ArgumentMatchers.eq("/v1/detector/false-positive-zones")))
                .thenReturn(json.readTree("""
                    {"zones":[{"zone":"tram-corridor","rules":["TELEPORT"]}]}
                    """));
        var read = call("dev-mcp", "get_known_false_positive_zones", Map.of());
        assertThat(read.path("isError").asBoolean()).isFalse();
        assertThat(read.path("structuredContent").path("zones").findValuesAsString("zone")).containsExactly("tram-corridor");
        assertThat(read.path("structuredContent").has("detectorOverrides")).as("the detector did not answer").isFalse();
        var invalid = call("dev-mcp", "get_player_movement_summary", Map.of("playerId", "p", "days", 8));
        assertThat(invalid.path("isError").asBoolean()).isTrue();
        assertThat(invalid.path("content").get(0).path("text").asText()).contains("input validation");
    }

    @Test
    void zonesCarryTheDetectorOverridesWhenTheDetectorAnswers() throws Exception {
        when(upstream.query(ArgumentMatchers.any(), ArgumentMatchers.eq("/v1/detector/false-positive-zones")))
                .thenReturn(json.readTree("""
                    {"zones":[{"zone":"old_town","rules":["TELEPORT","ACCURACY"]}]}
                    """));
        when(upstream.detectorOverrides()).thenReturn(Optional.of(json.readTree("""
                {"old_town":{"accuracyGateM":30.0}}
                """)));
        var read = call("dev-mcp", "get_known_false_positive_zones", Map.of());
        assertThat(read.path("isError").asBoolean()).isFalse();
        assertThat(read.path("structuredContent").path("detectorOverrides").path("old_town").path("accuracyGateM").asDouble()).isEqualTo(30.0);
    }

    @Test
    void proposalScopeAndUpstreamFailureAreReportedAsToolErrors() throws Exception {
        var proposal = Map.<String, Object>of("playerIds", List.of("p"),
                "level", "WARN", "caseIds", List.of("case"), "rationale", "Evidence verified");
        var forbidden = call("dev-mcp", "propose_sanction", proposal);
        assertThat(forbidden.path("isError").asBoolean()).isTrue();
        assertThat(forbidden.path("content").get(0).path("text").asText()).contains("scope");

        var disabled = call("dev-mcp-proposer", "propose_sanction", proposal);
        assertThat(disabled.path("content").get(0).path("text").asText()).contains("disabled");

        when(upstream.query(ArgumentMatchers.any(), ArgumentMatchers.eq("/v1/detector/false-positive-zones")))
                .thenThrow(new ResourceAccessException("connection refused"));
        var offline = call("dev-mcp", "get_known_false_positive_zones", Map.of());
        assertThat(offline.path("isError").asBoolean()).isTrue();
        assertThat(offline.path("content").get(0).path("text").asText()).contains("upstream");
    }

    private JsonNode call(String token, String name, Map<String, Object> arguments) throws Exception {
        return result(token, "tools/call", Map.of("name", name, "arguments", arguments));
    }

    private JsonNode result(String token, String method, Map<String, Object> params) throws Exception {
        var response = rpc(token, method, params);
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body()).path("result");
    }

    private HttpResponse<String> rpc(String token, String method, Map<String, Object> params) throws Exception {
        var body = json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .timeout(Duration.ofSeconds(10)).header("Accept", "application/json, text/event-stream")
                .header("Content-Type", "application/json").header("X-Agent-Run-Id", "test-run")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
