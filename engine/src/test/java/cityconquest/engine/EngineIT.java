package cityconquest.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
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

import cityconquest.engine.hex.Rules;
import com.typesafe.config.ConfigFactory;
import com.uber.h3core.H3Core;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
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
 * Week 1 done-when: 50 bots in one hex produce one capture command. The bots are a producer writing
 * presence.pings.v1 as the gateway will; the ledger's part is played by one hex.owners.v1 record.
 */
class EngineIT {
    static final RedpandaContainer REDPANDA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final double LAT = 45.75372, LON = 21.22571; // the /play sample position, Timișoara

    static EngineMain.Engine engine;
    static KafkaProducer<String, String> producer;
    static String h3;
    static String region;

    @BeforeAll
    static void start() throws Exception {
        REDPANDA.start();
        try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic("presence.pings.v1", 24, (short) 1),
                    new NewTopic("hex.progress.v1", 12, (short) 1),
                    new NewTopic("game.commands.v1", 12, (short) 1),
                    new NewTopic("hex.owners.v1", 12, (short) 1),
                    new NewTopic("game.events.v1", 12, (short) 1),
                    new NewTopic("game.events.v1.cc-zone-engine.dlt", 3, (short) 1),
                    new NewTopic("presence.pings.v1.cc-zone-engine.dlt", 3, (short) 1),
                    new NewTopic("hex.owners.v1.cc-zone-engine.dlt", 3, (short) 1))).all().get();
        }
        H3Core h3core = H3Core.newInstance();
        h3 = h3core.latLngToCellAddress(LAT, LON, 9);
        region = h3core.cellToParentAddress(h3, 6);

        var settings = new EngineSettings(REDPANDA.getBootstrapServers(), "earliest", 0, Duration.ofMillis(250),
                Duration.ofSeconds(30), Duration.ofMinutes(5), new Rules(10, 25, 2, 10, 15));
        engine = EngineMain.start(settings, ConfigFactory.load());
        engine.ready().get(60, TimeUnit.SECONDS);
        producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()),
                new StringSerializer(), new StringSerializer());
    }

    @AfterAll
    static void stop() {
        if (producer != null) producer.close();
        if (engine != null) engine.stop();
    }

    @Test
    void fiftyBotsInOneHexProduceOneCaptureCommand() throws Exception {
        // the ledger has the bots on team BLUE (PlayerJoined); their positions, as in the design, carry no team
        for (int i = 1; i <= 50; i++) {
            String id = "bot_%04d".formatted(i);
            producer.send(new ProducerRecord<>("game.events.v1", id,
                    "{\"type\":\"PlayerJoined\",\"aggregateId\":\"" + id + "\",\"playerId\":\"" + id + "\",\"teamId\":\"BLUE\"}"));
        }
        producer.flush();
        AtomicLong seq = new AtomicLong();
        ScheduledExecutorService bots = Executors.newSingleThreadScheduledExecutor();
        bots.scheduleAtFixedRate(() -> {
            long s = seq.incrementAndGet();
            for (int i = 1; i <= 50; i++) {
                String id = "bot_%04d".formatted(i);
                producer.send(new ProducerRecord<>("presence.pings.v1", id, ping(id, s)));
            }
        }, 0, 500, TimeUnit.MILLISECONDS);

        try (KafkaConsumer<String, String> commands = consumer("game.commands.v1")) {
            List<ConsumerRecord<String, String>> seen = pollUntil(commands, Duration.ofSeconds(30), 1);
            assertThat(seen).hasSize(1);
            ConsumerRecord<String, String> record = seen.getFirst();
            JsonNode cmd = JSON.readTree(record.value());
            assertThat(record.key()).isEqualTo(region);
            assertThat(cmd.get("type").stringValue()).isEqualTo("CaptureCompleted");
            assertThat(cmd.get("commandId").stringValue()).isEqualTo("cap-" + h3 + "-0-BLUE");
            assertThat(cmd.get("h3").stringValue()).isEqualTo(h3);
            assertThat(cmd.get("region").stringValue()).isEqualTo(region);
            assertThat(cmd.get("toTeam").stringValue()).isEqualTo("BLUE");
            assertThat(cmd.get("fromTeam").isNull()).isTrue();
            assertThat(cmd.get("seenOwnerVersion").longValue()).isZero();
            assertThat(cmd.get("contributors")).hasSize(50);
            assertThat(cmd.get("contributors").get(0).get("playerId").stringValue()).isEqualTo("bot_0001");
            assertThat(Instant.parse(cmd.get("engineTs").stringValue())).isNotNull();

            // the ledger accepts it and publishes the owner (as game-ledger's outbox would)
            producer.send(new ProducerRecord<>("hex.owners.v1", h3,
                    "{\"h3\":\"" + h3 + "\",\"ownerTeam\":\"BLUE\",\"ownerVersion\":1,\"weight\":1,\"masked\":false}")).get();

            // longer than the pending timeout (15 ticks = 3.75 s): no re-send, no second capture
            assertThat(pollUntil(commands, Duration.ofSeconds(6), Integer.MAX_VALUE)).isEmpty();

            JsonNode live = JSON.readTree(get("/v1/hexes/" + h3 + "/live"));
            assertThat(live.get("owner").stringValue()).isEqualTo("BLUE");
            assertThat(live.get("ownerVersion").longValue()).isEqualTo(1);
            assertThat(live.get("presence").get("BLUE").intValue()).isEqualTo(50);
        } finally {
            bots.shutdownNow();
        }

        try (KafkaConsumer<String, String> progress = consumer("hex.progress.v1")) {
            List<ConsumerRecord<String, String>> all = pollUntil(progress, Duration.ofSeconds(5), Integer.MAX_VALUE);
            assertThat(all).isNotEmpty().allSatisfy(r -> assertThat(r.key()).isEqualTo(region));
            List<JsonNode> bodies = all.stream().map(r -> JSON.readTree(r.value())).toList();
            assertThat(bodies).anySatisfy(p -> {
                assertThat(p.get("progress").get("BLUE").intValue()).isEqualTo(100); // waiting for the ledger
                assertThat(p.get("presence").get("BLUE").intValue()).isEqualTo(50);
            });
            List<JsonNode> owned = bodies.stream().filter(p -> p.get("ownerVersion").longValue() == 1).toList();
            assertThat(owned).isNotEmpty().allSatisfy(p -> {
                assertThat(p.get("owner").stringValue()).isEqualTo("BLUE");
                assertThat(p.get("progress").toString()).isEqualTo("{\"RED\":0,\"BLUE\":0,\"GREEN\":0}");
                assertThat(p.get("contested").booleanValue()).isFalse();
            });
            long versions = all.stream().map(r -> JSON.readTree(r.value()).get("version").longValue()).distinct().count();
            assertThat(versions).isEqualTo(all.size());
        }

        assertThat(get("/health")).contains("\"UP\"");
        JsonNode stats = JSON.readTree(get("/v1/stats"));
        assertThat(stats.get("capturesPublished").longValue()).isEqualTo(1);
        assertThat(stats.get("activeHexes").intValue()).isEqualTo(1);
        assertThat(stats.get("bootstrapMs").longValue()).as("positions started after the start-up read").isNotNegative();
        // reported; the H6 budget (p99 < 20 ms with 400 bots) is the Week 3 hot-hex test, not this short run
        assertThat(stats.get("tickP99Ms").doubleValue()).isPositive();
        assertThat(stats.get("ticks").longValue()).isPositive();
        assertThat(get("/v1/hexes/" + region + "/live")).contains("not active");
    }

    @Test
    void aPingTheEngineCannotUseGoesToItsDeadLetterTopic() throws Exception {
        producer.send(new ProducerRecord<>("presence.pings.v1", "pl_bad", "{\"playerId\":\"pl_bad\",\"h3\":\"" + region + "\"}")).get();
        try (KafkaConsumer<String, String> dlt = consumer("presence.pings.v1.cc-zone-engine.dlt")) {
            List<ConsumerRecord<String, String>> seen = pollUntil(dlt, Duration.ofSeconds(20), 1);
            assertThat(seen).singleElement().satisfies(r -> {
                assertThat(r.key()).isEqualTo("pl_bad");
                assertThat(new String(r.headers().lastHeader("kafka_dlt-original-topic").value(), StandardCharsets.UTF_8))
                        .isEqualTo("presence.pings.v1");
                assertThat(new String(r.headers().lastHeader("kafka_dlt-exception-message").value(), StandardCharsets.UTF_8))
                        .contains("resolution-9");
            });
        }
    }

    static String ping(String playerId, long deviceSeq) {
        return """
                {"type":"PlayerPosition","playerId":"%s","deviceSeq":%d,"h3":"%s","lat":%s,"lon":%s,\
                "accuracyM":5,"speedKmh":0.5,"steps":0,"mockFlag":false,"deviceTs":"%s","serverTs":"%s"}"""
                .formatted(playerId, deviceSeq, h3, LAT, LON, Instant.now(), Instant.now());
    }

    static KafkaConsumer<String, String> consumer(String topic) {
        var c = new KafkaConsumer<>(Map.<String, Object>of(
                "bootstrap.servers", REDPANDA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                new StringDeserializer(), new StringDeserializer());
        c.subscribe(List.of(topic));
        return c;
    }

    /** Polls for up to {@code max}, or until {@code enough} records came. */
    static List<ConsumerRecord<String, String>> pollUntil(KafkaConsumer<String, String> c, Duration max, int enough) {
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        long end = System.nanoTime() + max.toNanos();
        while (System.nanoTime() < end && out.size() < enough) {
            c.poll(Duration.ofMillis(200)).forEach(out::add);
        }
        return out;
    }

    static String get(String path) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + engine.http().port() + path)).build(),
                    HttpResponse.BodyHandlers.ofString()).body();
        }
    }
}
