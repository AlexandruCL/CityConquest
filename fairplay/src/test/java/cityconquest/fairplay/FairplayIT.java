package cityconquest.fairplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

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

/**
 * Week 2 done-when: a teleport bot yields SuspicionRaised within seconds. Two detector instances share the work, each
 * with a standby replica of the other's stores (design §3.6).
 */
class FairplayIT {
    static final RedpandaContainer REDPANDA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");

    static FairplayMain.Fairplay one, two;
    static KafkaProducer<String, String> producer;
    static int portOne;

    @BeforeAll
    static void start() throws Exception {
        REDPANDA.start();
        try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(DetectorTopology.PINGS_TOPIC, 24, (short) 1),
                    new NewTopic(DetectorTopology.SIGNALS_TOPIC, 6, (short) 1),
                    new NewTopic(DetectorTopology.DLT_TOPIC, 3, (short) 1),
                    new NewTopic(DetectorTopology.PROPOSALS_TOPIC, 3, (short) 1))).all().get();
        }
        producer = new KafkaProducer<>(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()),
                new StringSerializer(), new StringSerializer());
        portOne = freePort();
        one = instance(portOne);
        two = instance(freePort());
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!(one.running() && two.running() && standbys() > 0)) {
            if (System.nanoTime() > end) throw new AssertionError("instances not running with standbys");
            Thread.sleep(200);
        }
    }

    static FairplayMain.Fairplay instance(int port) throws Exception {
        var s = new FairplayMain.Settings(REDPANDA.getBootstrapServers(), port,
                Files.createTempDirectory("cc-fairplay-it").toString(), 2, 1, "localhost", "old_town:ACCURACY.accuracyGateM=30");
        return FairplayMain.start(s, new Detector(Detector.Rules.DEFAULT, Zones.timisoara()));
    }

    static long standbys() {
        long n = 0;
        for (var f : List.of(one, two)) {
            for (var t : f.streams().metadataForLocalThreads()) n += t.standbyTasks().size();
        }
        return n;
    }

    @AfterAll
    static void stop() {
        if (producer != null) producer.close();
        if (one != null) one.close();
        if (two != null) two.close();
        REDPANDA.stop();
    }

    static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    static String ping(String player, long seq, double lat, boolean mock, Instant at) {
        return "{\"type\":\"PlayerPosition\",\"playerId\":\"" + player + "\",\"deviceSeq\":" + seq + ",\"h3\":\"891e1928ecfffff\","
                + "\"lat\":" + lat + ",\"lon\":21.30,\"accuracyM\":4,\"speedKmh\":0,\"steps\":0,\"mockFlag\":" + mock
                + ",\"deviceTs\":\"" + at + "\",\"serverTs\":\"" + at + "\"}";
    }

    @Test
    void aTeleportBotYieldsSuspicionRaisedWithinSeconds() throws Exception {
        String player = "pl_tp_" + UUID.randomUUID().toString().substring(0, 6);
        Instant t = Instant.now();
        long sent = System.nanoTime();
        for (int i = 0; i < 4; i++) {
            producer.send(new ProducerRecord<>(DetectorTopology.PINGS_TOPIC, player,
                    ping(player, i + 1, i % 2 == 0 ? 45.81 : 45.86, true, t.plusSeconds(2L * i)))).get();
        }
        try (KafkaConsumer<String, String> c = new KafkaConsumer<>(Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, REDPANDA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            c.subscribe(List.of(DetectorTopology.SIGNALS_TOPIC));
            ConsumerRecord<String, String> both = null;
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (both == null && System.nanoTime() < end) {
                for (var r : c.poll(Duration.ofMillis(200))) {
                    if (player.equals(r.key()) && r.value().contains("MOCK_FLAG")) both = r;
                }
            }
            assertThat(both).as("SuspicionRaised with TELEPORT and MOCK_FLAG").isNotNull();
            assertThat(both.value()).contains("\"TELEPORT\"").contains("\"caseId\":\"case_");
            assertThat(Duration.ofNanos(System.nanoTime() - sent)).isLessThan(Duration.ofSeconds(10));
        }
    }

    @Test
    void healthIsUpAndTheRulesAreServed() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            var health = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + portOne + "/health")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.body()).contains("\"UP\"");
            var rules = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + portOne + "/v1/rules")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(rules.body()).contains("\"teleportM\":1000.0").contains("\"TELEPORT\":0.8")
                    .contains("\"overrides\":{\"old_town\":{\"accuracyGateM\":30.0}}");
        }
    }
}
