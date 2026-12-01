package cityconquest.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

import cityconquest.engine.hex.Rules;
import com.typesafe.config.ConfigFactory;
import com.uber.h3core.H3Core;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.redpanda.RedpandaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Week 2 done-when: the engine restarts without double capture. The ledger's part is played by records written to
 * hex.owners.v1 and game.events.v1 as game-ledger's outbox writes them; each test starts and stops its own engines.
 */
class RestartIT {
    static final RedpandaContainer REDPANDA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Duration TICK = Duration.ofMillis(250); // pending timeout 15 ticks = 3.75 s

    static KafkaProducer<String, String> producer;
    static H3Core h3core;

    @BeforeAll
    static void start() throws Exception {
        REDPANDA.start();
        try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic("presence.pings.v1", 24, (short) 1),
                    new NewTopic("hex.progress.v1", 12, (short) 1),
                    new NewTopic("game.commands.v1", 12, (short) 1),
                    new NewTopic("hex.owners.v1", 12, (short) 1).configs(Map.of("cleanup.policy", "compact")),
                    new NewTopic("game.events.v1", 12, (short) 1),
                    new NewTopic("game.events.v1.cc-zone-engine.dlt", 3, (short) 1),
                    new NewTopic("presence.pings.v1.cc-zone-engine.dlt", 3, (short) 1),
                    new NewTopic("hex.owners.v1.cc-zone-engine.dlt", 3, (short) 1))).all().get();
        }
        producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()),
                new StringSerializer(), new StringSerializer());
        h3core = H3Core.newInstance();
    }

    @AfterAll
    static void stop() {
        if (producer != null) producer.close();
    }

    static EngineMain.Engine engine() throws Exception {
        var settings = new EngineSettings(REDPANDA.getBootstrapServers(), "earliest", 0, TICK, Duration.ofSeconds(30),
                Duration.ofMinutes(5), new Rules(10, 25, 2, 10, 15));
        EngineMain.Engine engine = EngineMain.start(settings, ConfigFactory.load());
        engine.ready().get(60, TimeUnit.SECONDS);
        return engine;
    }

    /** A cell near Piața Victoriei; each test takes its own. */
    static String cell(double northM) {
        return h3core.latLngToCellAddress(45.75372 + northM / 111_000.0, 21.22571, 9);
    }

    static String region(String h3) {
        return h3core.cellToParentAddress(h3, 6);
    }

    void owner(String h3, String team, long version) throws Exception {
        producer.send(new ProducerRecord<>("hex.owners.v1", h3, """
                {"h3":"%s","ownerTeam":%s,"ownerVersion":%d,"weight":1,"masked":false}"""
                .formatted(h3, team == null ? "null" : "\"" + team + "\"", version))).get();
    }

    void joined(String prefix, int n, String team) throws Exception {
        for (int i = 1; i <= n; i++) {
            String id = "%s_%04d".formatted(prefix, i);
            producer.send(new ProducerRecord<>("game.events.v1", id, """
                    {"type":"PlayerJoined","aggregateId":"%s","aggregateVersion":0,"playerId":"%s","handle":"%s","teamId":"%s"}"""
                    .formatted(id, id, id, team)));
        }
        producer.flush();
    }

    /** n players named prefix_0001... sending a position in {@code h3} every 250 ms, the deviceSeq rising. */
    static ScheduledExecutorService bots(String prefix, int n, String h3) {
        AtomicLong seq = new AtomicLong(System.currentTimeMillis());
        ScheduledExecutorService bots = Executors.newSingleThreadScheduledExecutor();
        bots.scheduleAtFixedRate(() -> {
            long s = seq.incrementAndGet();
            for (int i = 1; i <= n; i++) {
                String id = "%s_%04d".formatted(prefix, i);
                producer.send(new ProducerRecord<>("presence.pings.v1", id, """
                        {"type":"PlayerPosition","playerId":"%s","deviceSeq":%d,"h3":"%s","lat":45.75,"lon":21.22,\
                        "accuracyM":5,"speedKmh":0.5,"steps":0,"mockFlag":false,"deviceTs":"%s","serverTs":"%s"}"""
                        .formatted(id, s, h3, Instant.now(), Instant.now())));
            }
        }, 0, 250, TimeUnit.MILLISECONDS);
        return bots;
    }

    /** Reads game.commands.v1 from now on and hands out each command once, per hex. */
    static final class Commands implements AutoCloseable {
        private final KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.<String, Object>of(
                "bootstrap.servers", REDPANDA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest"),
                new StringDeserializer(), new StringDeserializer());
        private final List<JsonNode> unread = new ArrayList<>();

        Commands() {
            consumer.subscribe(List.of("game.commands.v1"));
            while (consumer.assignment().isEmpty()) consumer.poll(Duration.ofMillis(100)); // assigned: "latest" is now
            consumer.seekToEnd(consumer.assignment());
            consumer.assignment().forEach(consumer::position);
        }

        /** The commands for {@code h3} not handed out yet, waiting at most {@code max} for {@code enough} of them. */
        List<JsonNode> captures(String h3, Duration max, int enough) {
            long end = System.nanoTime() + max.toNanos();
            List<JsonNode> out = take(h3);
            while (System.nanoTime() < end && out.size() < enough) {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> unread.add(JSON.readTree(r.value())));
                out.addAll(take(h3));
            }
            return out;
        }

        private List<JsonNode> take(String h3) {
            Predicate<JsonNode> ours = n -> n.get("h3").stringValue().equals(h3);
            List<JsonNode> out = unread.stream().filter(ours).toList();
            unread.removeIf(ours);
            return new ArrayList<>(out);
        }

        @Override
        public void close() {
            consumer.close();
        }
    }

    static JsonNode get(EngineMain.Engine engine, String path) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JSON.readTree(http.send(HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + engine.http().port() + path)).build(),
                    HttpResponse.BodyHandlers.ofString()).body());
        }
    }

    @Test
    void positionsWaitUntilTheOwnersAreReadSoTheFirstCaptureCarriesTheLedgersVersion() throws Exception {
        String h3 = cell(0);
        owner(h3, "RED", 5);         // the ledger's newest owner, written before the engine starts
        joined("early", 20, "BLUE");
        ScheduledExecutorService bots = bots("early", 20, h3); // positions are waiting on the topic already
        try (Commands commands = new Commands()) {
            Thread.sleep(1_000);
            EngineMain.Engine engine = engine();
            try {
                // ready means positions are read; by then the owners and joins written before the start are in
                assertThat(engine.metrics().bootstrapMs.get()).isNotNegative();
                assertThat(engine.metrics().ownersConsumed.get()).isPositive();
                assertThat(engine.metrics().eventsConsumed.get()).isGreaterThanOrEqualTo(20);
                List<JsonNode> seen = commands.captures(h3, Duration.ofSeconds(30), 1);
                assertThat(seen).singleElement().satisfies(cmd -> {
                    assertThat(cmd.get("commandId").stringValue()).isEqualTo("cap-" + h3 + "-5-BLUE");
                    assertThat(cmd.get("fromTeam").stringValue()).isEqualTo("RED");
                    assertThat(cmd.get("seenOwnerVersion").longValue()).isEqualTo(5);
                    assertThat(cmd.get("contributors")).hasSize(20);
                });
                assertThat(get(engine, "/v1/stats").get("bootstrapMs").longValue()).isNotNegative();
            } finally {
                engine.stop();
            }
        } finally {
            bots.shutdownNow();
        }
    }

    @Test
    void aRestartedEngineCapturesNoHexTwice() throws Exception {
        String accepted = cell(400);  // the ledger accepted its capture before the restart
        String unanswered = cell(800); // the engine stopped while its capture waited for the ledger
        joined("keep", 30, "BLUE");
        joined("wait", 30, "GREEN");
        ScheduledExecutorService keep = bots("keep", 30, accepted);
        ScheduledExecutorService wait = bots("wait", 30, unanswered);
        try (Commands commands = new Commands()) {
            EngineMain.Engine first = engine();
            JsonNode capture;
            List<JsonNode> pending;
            try {
                capture = commands.captures(accepted, Duration.ofSeconds(30), 1).getFirst();
                assertThat(capture.get("commandId").stringValue()).isEqualTo("cap-" + accepted + "-0-BLUE");
                owner(accepted, "BLUE", 1); // HexCaptured, then the owner record
                pending = commands.captures(unanswered, Duration.ofSeconds(30), 1);
                assertThat(pending).hasSize(1);
                Thread.sleep(1_000);
                assertThat(get(first, "/v1/hexes/" + accepted + "/live").get("ownerVersion").longValue()).isEqualTo(1);
            } finally {
                first.stop();
            }

            EngineMain.Engine second = engine(); // the bots keep playing through the restart
            try {
                // well past the pending timeout (3.75 s): the accepted hex is BLUE's, the unanswered one is sent again
                List<JsonNode> afterAccepted = commands.captures(accepted, Duration.ofSeconds(10), Integer.MAX_VALUE);
                assertThat(afterAccepted).as("no second capture of a hex the ledger gave to BLUE").isEmpty();
                JsonNode live = get(second, "/v1/hexes/" + accepted + "/live");
                assertThat(live.get("owner").stringValue()).isEqualTo("BLUE");
                assertThat(live.get("ownerVersion").longValue()).isEqualTo(1);
                assertThat(live.get("presence").get("BLUE").intValue()).isEqualTo(30);

                List<JsonNode> again = commands.captures(unanswered, Duration.ofSeconds(1), Integer.MAX_VALUE);
                again.addAll(pending);
                assertThat(again).as("a re-send keeps the commandId, so the ledger's dedup takes it once")
                        .extracting(n -> n.get("commandId").stringValue())
                        .containsOnly("cap-" + unanswered + "-0-GREEN");
            } finally {
                second.stop();
            }
        } finally {
            keep.shutdownNow();
            wait.shutdownNow();
        }
    }

    @Test
    void aStaleCaptureIsRejectedAndTheHexWaitsForTheOwnerRecordBeforeCapturingAgain() throws Exception {
        String h3 = cell(1200);
        joined("stale", 10, "BLUE");
        ScheduledExecutorService bots = bots("stale", 10, h3);
        try (Commands commands = new Commands()) {
            EngineMain.Engine engine = engine();
            try {
                JsonNode stale = commands.captures(h3, Duration.ofSeconds(30), 1).getFirst();
                assertThat(stale.get("seenOwnerVersion").longValue()).isZero();

                // the ledger is at version 3 and refuses it; its owner record comes later
                producer.send(new ProducerRecord<>("game.events.v1", region(h3), """
                        {"type":"CaptureRejected","eventId":"%s","aggregateId":"%s","aggregateVersion":3,"captureId":"%s",\
                        "h3":"%s","region":"%s","reason":"STALE","currentOwnerVersion":3,"ledgerTs":"%s"}"""
                        .formatted(UUID.randomUUID(), h3, stale.get("commandId").stringValue(), h3, region(h3), Instant.now())))
                        .get();
                assertThat(commands.captures(h3, Duration.ofSeconds(6), Integer.MAX_VALUE))
                        .as("nothing while the hex waits for the ledger's owner").isEmpty();
                JsonNode stats = get(engine, "/v1/stats");
                assertThat(stats.get("capturesResynced").longValue()).isEqualTo(1);

                owner(h3, "GREEN", 3);
                List<JsonNode> next = commands.captures(h3, Duration.ofSeconds(30), 1);
                assertThat(next).singleElement().satisfies(cmd -> {
                    assertThat(cmd.get("commandId").stringValue()).isEqualTo("cap-" + h3 + "-3-BLUE");
                    assertThat(cmd.get("fromTeam").stringValue()).isEqualTo("GREEN");
                });
            } finally {
                engine.stop();
            }
        } finally {
            bots.shutdownNow();
        }
    }
}
