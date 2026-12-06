package cityconquest.gateway;

import static cityconquest.gateway.GatewayIT.position;
import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Week 2: the gateway's fan-out of hex.progress.v1 and game.events.v1 to the sockets around each hex, with one
 * conflating write queue per socket. Done-when: the slow-socket test keeps the heap flat (design H8).
 */
class FanOutIT {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final double LAT = 45.75372, LON = 21.22571;

    static GatewayMain.Gateway gateway;
    static Geo geo;
    static URI play;
    static int port;
    static String cell, region, neighbour, far;

    @BeforeAll
    static void start() throws Exception {
        geo = new Geo(H3Core.newInstance());
        cell = geo.cell(LAT, LON);
        region = geo.region(cell);
        neighbour = geo.disk(cell, 1).stream().filter(c -> !c.equals(cell) && geo.region(c).equals(region))
                .findFirst().orElseThrow();
        far = geo.disk(cell, 6).stream().filter(c -> geo.region(c).equals(region) && !geo.disk(cell, 1).contains(c))
                .findFirst().orElseThrow();
        port = TestKafka.freePort();
        // a small Vert.x write queue, so a stalled socket is full after a few frames
        var settings = new GatewaySettings(port, TestKafka.bootstrap(), "", 1000, 1000,
                new Hysteresis.Settings(15, 2), false, 2, 1, 4096, GatewaySettings.Auth.DEV, 200);
        gateway = GatewayMain.start(settings, (id, bearer) -> CompletableFuture.completedFuture(new Membership("BLUE", 0)),
                token -> { throw new IllegalStateException(); });
        TestKafka.await("the fan-out at the end of its topics", gateway::ready);
        play = URI.create("ws://127.0.0.1:" + port + "/play");
    }

    @AfterAll
    static void stop() {
        if (gateway != null) gateway.close();
    }

    /** A client that said hello and stands in {@code cell}, once the gateway has taken its position. */
    static GatewayIT.Client player(String id) throws Exception {
        GatewayIT.Client c = GatewayIT.Client.open(play);
        c.send("{\"type\":\"hello\",\"playerId\":\"" + id + "\",\"lastDeviceSeq\":0}");
        assertThat(c.next().get("type").stringValue()).isEqualTo("welcome");
        long published = gateway.metrics().published.get();
        c.send(position(1, LAT, LON));
        // the socket follows its hexes before the ping is sent, so a sent ping means it is subscribed
        TestKafka.await("the position of " + id, () -> gateway.metrics().published.get() > published);
        return c;
    }

    static String progress(String h3, int blue, long version) {
        return "{\"type\":\"HexProgress\",\"h3\":\"" + h3 + "\",\"region\":\"" + region + "\",\"owner\":null,"
                + "\"ownerVersion\":0,\"progress\":{\"RED\":0,\"BLUE\":" + blue + ",\"GREEN\":0},"
                + "\"presence\":{\"RED\":0,\"BLUE\":1,\"GREEN\":0},\"contested\":false,\"version\":" + version + "}";
    }

    static void send(String topic, String key, String value) throws Exception {
        TestKafka.producer().send(new ProducerRecord<>(topic, key, value)).get(5, TimeUnit.SECONDS);
    }

    @Test
    void progressReachesThePlayersHexAndTheRingButNotFarHexes() throws Exception {
        try (GatewayIT.Client c = player("fan_" + UUID.randomUUID().toString().substring(0, 6))) {
            // one key, one partition: the three arrive in this order
            send(FanOut.PROGRESS_TOPIC, region, progress(far, 10, 1));
            send(FanOut.PROGRESS_TOPIC, region, progress(cell, 20, 2));
            send(FanOut.PROGRESS_TOPIC, region, progress(neighbour, 30, 3));
            JsonNode first = c.next("hexProgress"), second = c.next("hexProgress");
            assertThat(first.get("h3").stringValue()).isEqualTo(cell);
            assertThat(first.get("progress").get("BLUE").intValue()).isEqualTo(20);
            assertThat(first.get("presence").get("BLUE").intValue()).isEqualTo(1);
            assertThat(second.get("h3").stringValue()).isEqualTo(neighbour);
        }
    }

    @Test
    void capturesAndSanctionsReachThePlayer() throws Exception {
        String id = "fan_" + UUID.randomUUID().toString().substring(0, 6);
        try (GatewayIT.Client c = player(id)) {
            send(FanOut.EVENTS_TOPIC, region, "{\"type\":\"HexCaptured\",\"h3\":\"" + cell + "\",\"region\":\"" + region
                    + "\",\"fromTeam\":null,\"toTeam\":\"BLUE\",\"ownerVersion\":1}");
            JsonNode captured = c.next("hexCaptured");
            assertThat(captured.get("h3").stringValue()).isEqualTo(cell);
            assertThat(captured.get("owner").stringValue()).isEqualTo("BLUE");

            send(FanOut.EVENTS_TOPIC, id, "{\"type\":\"PlayerSanctioned\",\"aggregateId\":\"" + id + "\",\"playerId\":\""
                    + id + "\",\"sanctionVersion\":1,\"level\":\"WARN\",\"endsAt\":null}");
            JsonNode alert = c.next("alert");
            assertThat(alert.get("kind").stringValue()).isEqualTo("SANCTIONED");
            assertThat(alert.get("level").stringValue()).isEqualTo("WARN");

            c.send(position(2, LAT, LON));
            var pings = TestKafka.records(PingPublisher.PINGS_TOPIC, r -> id.equals(r.key()), 2);
            assertThat(JSON.readTree(pings.getLast().value()).get("sanctionVersion").longValue()).isEqualTo(1);
        }
    }

    static String reverted(String h3, String owner, long ownerVersion) {
        return "{\"type\":\"CaptureReverted\",\"aggregateId\":\"" + h3 + "\",\"h3\":\"" + h3 + "\",\"region\":\"" + region
                + "\",\"captureId\":\"cap-" + h3 + "-0-BLUE\",\"revertedTeam\":\"BLUE\",\"ownerTeam\":"
                + (owner == null ? "null" : "\"" + owner + "\"") + ",\"ownerVersion\":" + ownerVersion + ",\"restored\":true}";
    }

    /** WK4-15.b: CaptureReverted reaches the sockets in the hex or one of its 6 neighbours, not a hex further away. */
    @Test
    void captureRevertedAlertsFollowersOfTheHexOnly() throws Exception {
        try (GatewayIT.Client c = player("rev_" + UUID.randomUUID().toString().substring(0, 6))) {
            // one key, one partition: far's alert would come first if it were sent
            send(FanOut.EVENTS_TOPIC, region, reverted(far, "RED", 5));
            send(FanOut.EVENTS_TOPIC, region, reverted(neighbour, null, 7));
            JsonNode alert = c.next("alert");
            assertThat(alert.toString()).isEqualTo("{\"type\":\"alert\",\"kind\":\"CAPTURE_REVERTED\",\"h3\":\""
                    + neighbour + "\",\"owner\":null,\"ownerVersion\":7}");
            send(FanOut.EVENTS_TOPIC, region, reverted(cell, "RED", 8));
            JsonNode own = c.next("alert");
            assertThat(own.get("h3").stringValue()).isEqualTo(cell);
            assertThat(own.get("owner").stringValue()).isEqualTo("RED");
        }
    }

    /** H8 (design §3.6): throttle 100 sockets to 5 KB/s → server heap flat; they get the latest state, not a backlog. */
    @Test
    void slowSocketsKeepTheHeapFlatAndGetTheLatestStateNotABacklog() throws Exception {
        List<String> ring = geo.disk(cell, 1).stream().filter(h -> geo.region(h).equals(region)).toList();
        List<GatewayIT.Client> slow = new ArrayList<>();
        try {
            for (int i = 0; i < 100; i++) {
                GatewayIT.Client c = player("slow_" + i + "_" + UUID.randomUUID().toString().substring(0, 4));
                c.frames.clear();
                c.throttle(5 * 1024);
                slow.add(c);
            }
            long heapBefore = usedHeapAfterGc();
            long in = gateway.metrics().fanoutIn.get();
            int records = 40_000;
            String padding = "x".repeat(200); // about 450 bytes a record: 18 MB in all, 1.8 GB as 100 backlogs
            Map<String, Long> latest = new HashMap<>();
            for (int i = 1; i <= records; i++) {
                String h = ring.get(i % ring.size());
                latest.put(h, (long) i);
                String value = progress(h, i % 101, i).replace("\"type\"", "\"pad\":\"" + padding + "\",\"type\"");
                TestKafka.producer().send(new ProducerRecord<>(FanOut.PROGRESS_TOPIC, region, value));
            }
            TestKafka.producer().flush();
            TestKafka.await("the fan-out read every record", () -> gateway.metrics().fanoutIn.get() >= in + records);
            long heapAfter = usedHeapAfterGc();

            assertThat(heapAfter - heapBefore).as("heap growth in bytes").isLessThan(64L << 20);
            assertThat(gateway.metrics().maxPending.get()).as("frames waiting on one socket").isLessThanOrEqualTo(16);
            assertThat(gateway.metrics().conflated.get()).isGreaterThan(records);
            assertThat(gateway.metrics().slowWaits.get()).isPositive();

            // every slow phone ends with the latest version of every hex, after a few hundred frames, not 40 000
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            for (GatewayIT.Client c : slow) {
                Map<String, Long> seen = new HashMap<>();
                int frames = 0;
                while (!seen.equals(latest)) {
                    long left = end - System.nanoTime();
                    String f = left > 0 ? c.frames.poll(left, TimeUnit.NANOSECONDS) : null;
                    assertThat(f).as("the latest state on a 5 KB/s socket within 60 s, got " + seen).isNotNull();
                    JsonNode n = JSON.readTree(f);
                    if (!"hexProgress".equals(n.path("type").asString())) continue;
                    frames++;
                    seen.put(n.get("h3").stringValue(), n.get("version").longValue());
                }
                assertThat(frames).as("hexProgress frames on one slow socket").isLessThan(records / 20);
            }
        } finally {
            slow.forEach(GatewayIT.Client::close);
        }
    }

    @Test
    void aRecordTheFanOutCannotReadGoesToItsDeadLetterTopic() throws Exception {
        String key = "bad_" + UUID.randomUUID();
        send(FanOut.PROGRESS_TOPIC, key, "{\"type\":\"HexProgress\",\"h3\":\"nope\"}");
        var dead = TestKafka.records(FanOut.PROGRESS_TOPIC + "." + FanOut.PROGRESS_GROUP + ".dlt", r -> key.equals(r.key()), 1);
        assertThat(dead).hasSize(1);
        assertThat(new String(dead.getFirst().headers().lastHeader(PingPublisher.DLT_EXCEPTION_MESSAGE).value(),
                StandardCharsets.UTF_8)).contains("resolution-9");
        assertThat(new String(dead.getFirst().headers().lastHeader(PingPublisher.DLT_ORIGINAL_TOPIC).value(),
                StandardCharsets.UTF_8)).isEqualTo(FanOut.PROGRESS_TOPIC);
    }

    @Test
    void healthIsUpOnceTheFanOutFollowsItsTopics() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            var r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/health")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(200);
        }
    }

    static long usedHeapAfterGc() throws InterruptedException {
        var memory = ManagementFactory.getMemoryMXBean();
        for (int i = 0; i < 3; i++) {
            System.gc();
            Thread.sleep(200);
        }
        return memory.getHeapMemoryUsage().getUsed();
    }
}
