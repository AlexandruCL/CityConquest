package cityconquest.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

/** detectorOverrides from fairplay-detector's GET /v1/rules, absent when it does not answer within 2 s. */
class ArenaClientsTest {

    private static HttpServer detector(long delayMs, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/rules", exchange -> {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static ArenaClients clients(String detectorUrl) {
        return new ArenaClients("http://127.0.0.1:1", "http://127.0.0.1:1", detectorUrl);
    }

    @Test
    void overridesAreReadFromTheDetectorsRules() throws Exception {
        HttpServer server = detector(0, "{\"defaults\":{},\"overrides\":{\"old_town\":{\"accuracyGateM\":30.0}}}");
        try {
            assertThat(clients("http://127.0.0.1:" + server.getAddress().getPort()).detectorOverrides()).hasValueSatisfying(o ->
                    assertThat(o.path("old_town").path("accuracyGateM").asDouble()).isEqualTo(30.0));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aDetectorSlowerThanTwoSecondsGivesNoOverrides() throws Exception {
        HttpServer server = detector(3000, "{\"overrides\":{}}");
        try {
            long start = System.nanoTime();
            assertThat(clients("http://127.0.0.1:" + server.getAddress().getPort()).detectorOverrides()).isEmpty();
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2900);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aDetectorThatIsDownGivesNoOverrides() {
        assertThat(clients("http://127.0.0.1:1").detectorOverrides()).isEmpty();
    }
}
