package cityconquest.mcp;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Component
class ArenaClients {
    private final RestClient query;
    private final RestClient ledger;
    private final RestClient fairplay;

    ArenaClients(@Value("${arena.query-url}") String queryUrl,
            @Value("${arena.ledger-url}") String ledgerUrl, @Value("${arena.fairplay-url}") String fairplayUrl) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        query = RestClient.builder().baseUrl(queryUrl).requestFactory(factory).build();
        ledger = RestClient.builder().baseUrl(ledgerUrl).requestFactory(factory).build();
        var quick = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
        quick.setReadTimeout(Duration.ofSeconds(2));
        fairplay = RestClient.builder().baseUrl(fairplayUrl).requestFactory(quick).build();
    }

    /** fairplay-detector's rule overrides per zone, or empty when it does not answer within 2 s. */
    Optional<JsonNode> detectorOverrides() {
        try {
            JsonNode overrides = fairplay.get().uri("/v1/rules").retrieve().body(JsonNode.class).get("overrides");
            return overrides != null && overrides.isObject() ? Optional.of(overrides) : Optional.empty();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    JsonNode query(McpApplication.Caller caller, String path, Object... args) {
        return query.get().uri(path, args).header(HttpHeaders.AUTHORIZATION, caller.authorization())
                .retrieve().body(JsonNode.class);
    }

    JsonNode propose(McpApplication.Caller caller, String key, JsonNode proposal) {
        return ledger.post().uri("/v1/proposals").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, caller.authorization())
                .header("Idempotency-Key", key).header("X-Agent-Run-Id", caller.runId())
                .body(proposal).retrieve().body(JsonNode.class);
    }
}
