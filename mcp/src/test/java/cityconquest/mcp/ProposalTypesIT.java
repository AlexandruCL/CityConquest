package cityconquest.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

/** Each propose tool is offered once the ledger accepts its type (LEDGER_PROPOSAL_TYPES). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "arena.auth=dev", "arena.proposal-types=SANCTION,CASE_DISMISSAL,CAPTURE_HOLD,DETECTOR_RULE,HEX_MASK,HEX_WEIGHT"})
class ProposalTypesIT {
    @LocalServerPort int port;
    @Autowired JsonMapper json;
    @MockitoBean ArenaClients upstream;

    @Test
    void everyProposeToolIsOfferedWhenTheLedgerAcceptsEveryType() throws Exception {
        var body = json.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of()));
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Accept", "application/json, text/event-stream").header("Content-Type", "application/json")
                .header("Authorization", "Bearer dev-mcp").header("X-Agent-Run-Id", "test-run")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(json.readTree(response.body()).path("result").path("tools").findValuesAsString("name"))
                .hasSize(11).contains("propose_detector_rule", "propose_hex_mask", "propose_hex_weight", "propose_capture_hold");
    }
}
