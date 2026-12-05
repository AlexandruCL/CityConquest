package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Week 1 done-when: a fake client sends positions and they appear on the topic. Redpanda runs in Testcontainers; the
 * ledger's part is a lookup that knows the test players' teams. This gateway keeps the Week 1 stub echo on, so every
 * accepted position answers one frame; {@link FanOutIT} covers the real fan-out.
 */
class GatewayIT {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final double LAT = 45.75372, LON = 21.22571; // the /play sample position, Timișoara

    static GatewayMain.Gateway gateway;
    static URI play;
    static int port;
    static String cell;

    @BeforeAll
    static void start() throws Exception {
        cell = H3Core.newInstance().latLngToCellAddress(LAT, LON, 9);
        port = TestKafka.freePort();
        var settings = new GatewaySettings(port, TestKafka.bootstrap(), "", 1, 5,
                new Hysteresis.Settings(15, 2), true, 2, 1, 32768, GatewaySettings.Auth.DEV, 200);
        gateway = GatewayMain.start(settings, (id, bearer) -> CompletableFuture.completedFuture(
                id.startsWith("blue_") && bearer.equals("dev-" + id) ? new Membership("BLUE", 0) : null),
                token -> { throw new IllegalStateException(); });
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
            // the stub echo goes through the conflating queue: one to three frames for one hex, never more
            JsonNode echo = c.next();
            assertThat(echo.get("type").stringValue()).isEqualTo("hexProgress");
            assertThat(echo.get("h3").stringValue()).isEqualTo(cell);
            assertThat(echo.get("presence").get("BLUE").intValue()).isEqualTo(1);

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
            assertThat(records(PingPublisher.PINGS_TOPIC, player, 2)).hasSize(2);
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

    /** H14: malformed positions reach the DLT within 10 s, and the positions after them are still published. */
    @Test
    void poisonPositionsGoToTheDltWithin10SecondsAndLaterOnesStillFlow() throws Exception {
        String player = "blue_" + UUID.randomUUID().toString().substring(0, 6);
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            c.next();
            long sent = System.nanoTime();
            c.send(position(1, LAT, LON).replace("\"lat\":" + LAT, "\"lat\":\"north\""));
            c.send(position(2, 91, LON));
            c.send("{\"type\":\"position\"");
            c.send(position(4, LAT, LON));
            assertThat(records(PingPublisher.DLT_TOPIC, player, 3)).hasSize(3);
            assertThat(Duration.ofNanos(System.nanoTime() - sent)).isLessThan(Duration.ofSeconds(10));
            var pings = records(PingPublisher.PINGS_TOPIC, player, 1);
            assertThat(pings).extracting(r -> JSON.readTree(r.value()).get("deviceSeq").longValue()).containsExactly(4L);
        }
    }

    /** H13: a device clock 5 minutes off changes nothing; the gateway stamps serverTs and keeps deviceTs as sent. */
    @Test
    void aDeviceClockFiveMinutesOffChangesNothing() throws Exception {
        String player = "blue_" + UUID.randomUUID().toString().substring(0, 6);
        try (Client c = Client.open(play)) {
            c.send("{\"type\":\"hello\",\"playerId\":\"" + player + "\",\"lastDeviceSeq\":0}");
            c.next();
            Instant before = Instant.now();
            c.send(position(1, LAT, LON).replaceAll("\"deviceTs\":\"[^\"]+\"", "\"deviceTs\":\"" + before.plusSeconds(300) + "\""));
            c.send(position(2, LAT, LON).replaceAll("\"deviceTs\":\"[^\"]+\"", "\"deviceTs\":\"" + before.minusSeconds(300) + "\""));
            var pings = records(PingPublisher.PINGS_TOPIC, player, 2);
            assertThat(pings).hasSize(2);
            for (var r : pings) {
                JsonNode n = JSON.readTree(r.value());
                Instant server = Instant.parse(n.get("serverTs").stringValue());
                assertThat(server).isBetween(before.minusSeconds(1), Instant.now());
                assertThat(n.get("h3").stringValue()).isEqualTo(cell);
            }
            // the device's own order does not matter either: deviceSeq 2 has the earlier deviceTs and still counts
            assertThat(pings).extracting(r -> JSON.readTree(r.value()).get("deviceSeq").longValue()).containsExactly(1L, 2L);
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

    static List<ConsumerRecord<String, String>> records(String topic, String key, int atLeast) throws Exception {
        return TestKafka.records(topic, r -> key.equals(r.key()), atLeast);
    }

    /**
     * A /play client that queues every text frame it receives. A stalled client stops reading, so the server's writes
     * pile up in the socket as with a phone on a bad network (H8).
     */
    static final class Client implements AutoCloseable {
        final LinkedBlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final HttpClient http = HttpClient.newHttpClient();
        volatile boolean stalled;
        volatile int bytesPerSecond; // 0: read as fast as frames come
        WebSocket ws;
        static final java.util.concurrent.ScheduledExecutorService PACER =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "client-pacer");
                    t.setDaemon(true);
                    return t;
                });

        static Client open(URI uri) throws Exception {
            return open(uri, Map.of());
        }

        static Client open(URI uri, Map<String, String> headers) throws Exception {
            Client c = new Client();
            var builder = c.http.newWebSocketBuilder();
            headers.forEach(builder::header);
            c.ws = builder.buildAsync(uri, new WebSocket.Listener() {
                final StringBuilder partial = new StringBuilder();

                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    partial.append(data);
                    if (last) {
                        c.frames.add(partial.toString());
                        partial.setLength(0);
                    }
                    if (c.stalled) return null;
                    int rate = c.bytesPerSecond;
                    if (rate > 0) {
                        // a slow phone network: the next frame after this one's bytes at the rate
                        long micros = data.length() * 1_000_000L / rate;
                        PACER.schedule(() -> ws.request(1), micros, TimeUnit.MICROSECONDS);
                    } else {
                        ws.request(1);
                    }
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

        void stall() {
            stalled = true;
        }

        void throttle(int bytesPerSecond) {
            this.bytesPerSecond = bytesPerSecond;
        }

        void resume() {
            stalled = false;
            ws.request(1);
        }

        void send(String text) throws Exception {
            ws.sendText(text, true).get(5, TimeUnit.SECONDS);
        }

        JsonNode next() throws Exception {
            String f = frames.poll(5, TimeUnit.SECONDS);
            assertThat(f).as("a frame within 5 s").isNotNull();
            return JSON.readTree(f);
        }

        /** The next frame of {@code type}, skipping others. */
        JsonNode next(String type) throws Exception {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < end) {
                String f = frames.poll(500, TimeUnit.MILLISECONDS);
                if (f != null && type.equals(JSON.readTree(f).path("type").asString())) return JSON.readTree(f);
            }
            throw new AssertionError("no " + type + " frame within 10 s");
        }

        @Override
        public void close() {
            if (!ws.isOutputClosed() && !stalled) {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").orTimeout(2, TimeUnit.SECONDS).exceptionally(e -> null).join();
            }
            // a stalled socket never finishes its close handshake, and close() would wait for it
            ws.abort();
            http.shutdownNow();
        }
    }
}
