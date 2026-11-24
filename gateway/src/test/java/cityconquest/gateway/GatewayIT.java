package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.redpanda.RedpandaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Week 1 done-when: a fake client sends positions and they appear on the topic. Redpanda runs in Testcontainers; the
 * ledger's part is a lookup that knows the test players' teams.
 */
class GatewayIT {
    static final RedpandaContainer REDPANDA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final double LAT = 45.75372, LON = 21.22571; // the /play sample position, Timișoara

    static GatewayMain.Gateway gateway;
    static URI play;
    static int port;
    static String cell;

    @BeforeAll
    static void start() throws Exception {
        REDPANDA.start();
        try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(PingPublisher.PINGS_TOPIC, 24, (short) 1),
                    new NewTopic(PingPublisher.DLT_TOPIC, 3, (short) 1))).all().get();
        }
        cell = H3Core.newInstance().latLngToCellAddress(LAT, LON, 9);
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        var settings = new GatewaySettings(port, REDPANDA.getBootstrapServers(), "", 1, 5,
                new Hysteresis.Settings(15, 2), true, 2);
        gateway = GatewayMain.start(settings, id -> CompletableFuture.completedFuture(
                id.startsWith("blue_") ? new Membership("BLUE", 0) : null));
        play = URI.create("ws://127.0.0.1:" + port + "/play");
    }

    @AfterAll
    static void stop() {
        if (gateway != null) gateway.close();
    }

    @Test
    void positionsFromAFakeClientAppearOnTheTopic() throws Exception {
        String player = "blue_" + UUID.randomUUID().toString().substring(0, 6);
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            JsonNode welcome = c.next();
            assertThat(welcome.get("type").stringValue()).isEqualTo("welcome");
            assertThat(welcome.get("playerId").stringValue()).isEqualTo(player);
            assertThat(welcome.get("lastDeviceSeq").longValue()).isZero();
            for (int seq = 1; seq <= 3; seq++) c.send(position(seq, LAT, LON));
            for (int i = 0; i < 3; i++) {
                JsonNode echo = c.next();
                assertThat(echo.get("type").stringValue()).isEqualTo("hexProgress");
                assertThat(echo.get("h3").stringValue()).isEqualTo(cell);
                assertThat(echo.get("presence").get("BLUE").intValue()).isEqualTo(1);
            }

            List<ConsumerRecord<String, String>> pings = records(PingPublisher.PINGS_TOPIC, player, 3);
            assertThat(pings).hasSize(3);
            for (int i = 0; i < 3; i++) {
                ConsumerRecord<String, String> r = pings.get(i);
                JsonNode n = JSON.readTree(r.value());
                assertThat(r.key()).isEqualTo(player);
                assertThat(n.get("type").stringValue()).isEqualTo("PlayerPosition");
                assertThat(n.get("playerId").stringValue()).isEqualTo(player);
                assertThat(n.get("deviceSeq").longValue()).isEqualTo(i + 1);
                assertThat(n.get("h3").stringValue()).isEqualTo(cell);
                assertThat(n.get("team").stringValue()).isEqualTo("BLUE");
                assertThat(n.get("sanctionVersion").longValue()).isZero();
                assertThat(n.get("sessionId").stringValue()).isEqualTo(welcome.get("sessionId").stringValue());
                assertThat(Instant.parse(n.get("serverTs").stringValue())).isAfter(Instant.now().minusSeconds(60));
            }
        }
    }

    @Test
    void malformedFramesGoToTheDeadLetterTopicAndTheSocketStaysOpen() throws Exception {
        String player = "pl_" + UUID.randomUUID().toString().substring(0, 6);
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            assertThat(c.next().get("type").stringValue()).isEqualTo("welcome");
            String noLat = position(1, LAT, LON).replace("\"lat\":", "\"latitude\":");
            c.send("not json");
            c.send(noLat);
            c.send(position(2, LAT, LON));
            JsonNode echo = c.next();
            assertThat(echo.get("type").stringValue()).isEqualTo("hexProgress");
            assertThat(echo.get("presence").get("BLUE").intValue()).isZero(); // unknown to the ledger: no team

            List<ConsumerRecord<String, String>> dead = records(PingPublisher.DLT_TOPIC, player, 2);
            assertThat(dead).extracting(ConsumerRecord::value).containsExactly("not json", noLat);
            assertThat(dead).extracting(r -> header(r, PingPublisher.DLT_EXCEPTION_MESSAGE))
                    .containsExactly("not JSON", "position: lat must be a number");
            assertThat(header(dead.getFirst(), PingPublisher.DLT_ORIGINAL_TOPIC)).isEqualTo(PingPublisher.PINGS_TOPIC);

            List<ConsumerRecord<String, String>> pings = records(PingPublisher.PINGS_TOPIC, player, 1);
            assertThat(pings).hasSize(1);
            JsonNode n = JSON.readTree(pings.getFirst().value());
            assertThat(n.get("deviceSeq").longValue()).isEqualTo(2);
            assertThat(n.has("team")).isFalse();
        }
    }

    @Test
    void aFirstFrameOtherThanHelloClosesTheSocket() throws Exception {
        try (Client c = Client.open(play)) {
            c.send(position(1, LAT, LON));
            assertThat(c.closed.get(5, TimeUnit.SECONDS)).isEqualTo(1008);
        }
    }

    @Test
    void aReconnectResumesAndDropsReplayedPositions() throws Exception {
        String player = "blue_" + UUID.randomUUID().toString().substring(0, 6);
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            c.next();
            c.send(position(1, LAT, LON));
            c.send(position(2, LAT, LON));
            c.next();
            c.next();
        }
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            JsonNode welcome = c.next();
            assertThat(welcome.get("lastDeviceSeq").longValue()).isEqualTo(2);
            c.send(position(2, LAT, LON)); // sent again after the reconnect
            c.send(position(3, LAT, LON));
            c.next();
            List<ConsumerRecord<String, String>> pings = records(PingPublisher.PINGS_TOPIC, player, 3);
            assertThat(pings).extracting(r -> JSON.readTree(r.value()).get("deviceSeq").longValue())
                    .containsExactly(1L, 2L, 3L);
        }
    }

    @Test
    void aSecondSocketOfThePlayerReplacesTheFirst() throws Exception {
        String player = "blue_" + UUID.randomUUID().toString().substring(0, 6);
        try (Client first = Client.open(play); Client second = Client.open(play)) {
            first.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            first.next();
            second.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            second.next();
            assertThat(first.closed.get(5, TimeUnit.SECONDS)).isEqualTo(4000);
        }
    }

    @Test
    void aFloodIsRateLimited() throws Exception {
        String player = "blue_" + UUID.randomUUID().toString().substring(0, 6);
        long before = gateway.metrics().rateLimited.get();
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            c.next();
            for (int seq = 1; seq <= 50; seq++) c.send(position(seq, LAT, LON));
            Thread.sleep(500);
        }
        // burst 5 including hello, one more per second
        assertThat(gateway.metrics().rateLimited.get() - before).isGreaterThanOrEqualTo(40);
        assertThat(records(PingPublisher.PINGS_TOPIC, player, 4).size()).isLessThanOrEqualTo(6);
    }

    @Test
    void healthAndStatsAnswer() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpResponse<String> health = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/health")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.body()).contains("\"UP\"");
            HttpResponse<String> stats = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/connections/stats")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(JSON.readTree(stats.body()).has("published")).isTrue();
        }
    }

    static String position(long seq, double lat, double lon) {
        return "{\"type\":\"position\",\"deviceSeq\":" + seq + ",\"lat\":" + lat + ",\"lon\":" + lon
                + ",\"accuracyM\":8.5,\"speedKmh\":4.2,\"steps\":0,\"mockFlag\":false,\"deviceTs\":\"" + Instant.now() + "\"}";
    }

    static String header(ConsumerRecord<String, String> r, String name) {
        var h = r.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    /** Every record of {@code key} on the topic, waiting until at least {@code atLeast} came or 15 s passed. */
    static List<ConsumerRecord<String, String>> records(String topic, String key, int atLeast) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, REDPANDA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            List<ConsumerRecord<String, String>> out = new ArrayList<>();
            long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < end) {
                for (var r : consumer.poll(Duration.ofMillis(250))) if (key.equals(r.key())) out.add(r);
                if (out.size() >= atLeast) {
                    // one more short poll so a record too many would show
                    for (var r : consumer.poll(Duration.ofMillis(500))) if (key.equals(r.key())) out.add(r);
                    break;
                }
            }
            return out;
        }
    }

    /** A /play client that queues every text frame it receives. */
    static final class Client implements AutoCloseable {
        final LinkedBlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final HttpClient http = HttpClient.newHttpClient();
        WebSocket ws;

        static Client open(URI uri) throws Exception {
            Client c = new Client();
            c.ws = c.http.newWebSocketBuilder().buildAsync(uri, new WebSocket.Listener() {
                final StringBuilder partial = new StringBuilder();

                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    partial.append(data);
                    if (last) {
                        c.frames.add(partial.toString());
                        partial.setLength(0);
                    }
                    ws.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
                    c.closed.complete(code);
                    return null;
                }
            }).get(5, TimeUnit.SECONDS);
            return c;
        }

        void send(String text) throws Exception {
            ws.sendText(text, true).get(5, TimeUnit.SECONDS);
        }

        JsonNode next() throws Exception {
            String f = frames.poll(5, TimeUnit.SECONDS);
            assertThat(f).as("a frame within 5 s").isNotNull();
            return JSON.readTree(f);
        }

        @Override
        public void close() {
            if (!ws.isOutputClosed()) {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").orTimeout(2, TimeUnit.SECONDS).exceptionally(e -> null).join();
            }
            http.close();
        }
    }
}
