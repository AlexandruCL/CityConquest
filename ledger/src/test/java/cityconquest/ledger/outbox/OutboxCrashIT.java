package cityconquest.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * The built ledger jar runs as child JVMs that are killed with destroyForcibly. No Spring context in this JVM:
 * the children use the shared containers and their own database (crashdb), so the cached contexts' relays never see these rows.
 */
class OutboxCrashIT {
    private static final PostgreSQLContainer PG = LedgerIntegrationTest.sharedPostgres();
    private static final Pattern PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private static final AtomicInteger LOGS = new AtomicInteger();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<Child> children = new ArrayList<>();

    /** One child JVM; kill() is idempotent, so the test's own kill and the AfterEach one do not clash. */
    private final class Child {
        final Process process;
        final Path log;
        final int port;

        Child(boolean relay) throws Exception {
            String java = ProcessHandle.current().info().command().orElseThrow();
            Path jar = Path.of(System.getProperty("basedir", "."), "target", "game-ledger.jar"); // finalName in pom.xml
            assertThat(jar).exists();
            log = Path.of(System.getProperty("basedir", "."), "target", "crash-" + LOGS.incrementAndGet() + ".log");
            var pb = new ProcessBuilder(java, "-jar", jar.toString());
            Map<String, String> env = pb.environment();
            env.put("GAMEDB_URL", crashUrl());
            env.put("GAMEDB_USER", PG.getUsername());
            env.put("GAMEDB_PASSWORD", PG.getPassword());
            env.put("KAFKA_BOOTSTRAP", LedgerIntegrationTest.sharedRedpanda().getBootstrapServers());
            env.put("AUTH", "dev");
            env.put("POINTS_ENABLED", "false");
            env.put("SERVER_PORT", "0");
            env.put("SPRING_KAFKA_CONSUMER_GROUP_ID", "cc-ledger-crash");
            env.put("SPRING_KAFKA_CONSUMER_AUTO_OFFSET_RESET", "latest"); // never replay commands earlier classes left behind
            env.put("RELAY_ENABLED", String.valueOf(relay));
            pb.redirectErrorStream(true).redirectOutput(log.toFile());
            process = pb.start();
            children.add(this);
            port = awaitPort();
        }

        private int awaitPort() throws Exception {
            long end = System.nanoTime() + Duration.ofSeconds(120).toNanos();
            while (System.nanoTime() < end) {
                // the log is JSON (ECS): the port sits in the "message" of the Tomcat line
                Matcher m = PORT.matcher(Files.readString(log));
                if (m.find()) {
                    return Integer.parseInt(m.group(1));
                }
                if (!process.isAlive()) {
                    throw new AssertionError("child exited with " + process.exitValue() + ", see " + log);
                }
                Thread.sleep(100);
            }
            throw new AssertionError("child did not report its port in 120 s, see " + log);
        }

        void kill() throws InterruptedException {
            process.destroyForcibly();
            process.waitFor();
        }

        void join(int from, int to) throws Exception {
            var http = new Http(port);
            for (int i = from; i < to; i++) {
                var r = http.call("POST", "/v1/players", "Bearer dev-crash" + i,
                        "{\"handle\":\"crash" + i + "\",\"teamId\":\"RED\"}");
                assertThat(r.statusCode()).as("join %d: %s", i, r.body()).isEqualTo(201);
            }
        }
    }

    private static String crashUrl() {
        return PG.getJdbcUrl().replace("/" + PG.getDatabaseName(), "/crashdb");
    }

    private Connection crashdb;

    @BeforeEach
    void freshDatabase() throws SQLException {
        try (Connection c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             var st = c.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS crashdb WITH (FORCE)");
            st.execute("CREATE DATABASE crashdb");
        }
        crashdb = DriverManager.getConnection(crashUrl(), PG.getUsername(), PG.getPassword());
    }

    @AfterEach
    void killChildren() throws Exception {
        for (Child c : children) {
            c.kill();
        }
        if (crashdb != null) {
            crashdb.close();
        }
    }

    private long scalar(String sql) throws SQLException {
        try (var st = crashdb.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long published() throws SQLException {
        return scalar("SELECT count(*) FROM domain_event WHERE published_at IS NOT NULL");
    }

    private Set<String> eventIds() throws SQLException {
        Set<String> ids = new TreeSet<>();
        try (var st = crashdb.createStatement(); ResultSet rs = st.executeQuery("SELECT event_id::text FROM domain_event")) {
            while (rs.next()) {
                ids.add(rs.getString(1));
            }
        }
        return ids;
    }

    private void awaitAllPublished() throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        while (scalar("SELECT count(*) FROM domain_event WHERE published_at IS NULL") > 0) {
            assertThat(System.nanoTime()).as("all rows published within 120 s").isLessThan(end);
            Thread.sleep(50);
        }
    }

    /** How often each eventId (of the given ones) is on game.events.v1: reads every partition up to its end offset. */
    private Map<String, Integer> topicCounts(Set<String> wanted) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, LedgerIntegrationTest.sharedRedpanda().getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "crash-read-" + UUID.randomUUID());
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        Map<String, Integer> counts = new HashMap<>();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            var partitions = consumer.partitionsFor("game.events.v1").stream()
                    .map(i -> new TopicPartition(i.topic(), i.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var ends = consumer.endOffsets(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp))) {
                assertThat(System.nanoTime()).as("topic read within 60 s").isLessThan(deadline);
                consumer.poll(Duration.ofMillis(300)).forEach(r -> {
                    String id = JSON.readTree(r.value()).path("eventId").asString();
                    if (wanted.contains(id)) {
                        counts.merge(id, 1, Integer::sum);
                    }
                });
            }
        }
        return counts;
    }

    @Test
    void killAfterCommitPublishesEveryEventOnce() throws Exception {
        Child a = new Child(false);
        a.join(0, 200);
        a.kill();
        assertThat(scalar("SELECT count(*) FROM domain_event WHERE type = 'PlayerJoined'")).isEqualTo(200);
        assertThat(published()).isZero();
        Set<String> ids = eventIds();

        Child b = new Child(true);
        awaitAllPublished();
        b.kill();

        Map<String, Integer> counts = topicCounts(ids);
        assertThat(counts).hasSize(200).allSatisfy((id, n) -> assertThat(n).as(id).isEqualTo(1));
        assertThat(published()).isEqualTo(200);
    }

    @Test
    void killWhilePublishingLosesNothing() throws Exception {
        Child a = new Child(false);
        a.join(0, 1000);
        a.kill();
        assertThat(published()).isZero();
        Set<String> ids = eventIds();
        assertThat(ids).hasSize(1000);

        Child b = new Child(true);
        long atKill;
        long end = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        do {
            atKill = published();
            assertThat(atKill).as("B must not publish past 900 before the kill").isLessThanOrEqualTo(900);
            assertThat(System.nanoTime()).as("B reaches 100 published within 120 s").isLessThan(end);
            Thread.sleep(5);
        } while (atKill < 100);
        b.kill();
        long afterKill = published(); // B is dead: nothing moves any more
        System.out.println("OutboxCrashIT case 2: published when B was killed " + atKill + " (after the kill " + afterKill + ")");
        assertThat(afterKill).isBetween(100L, 900L);

        Child c = new Child(true);
        awaitAllPublished();
        c.kill();

        Map<String, Integer> counts = topicCounts(ids);
        long duplicates = counts.values().stream().filter(n -> n > 1).count();
        System.out.println("OutboxCrashIT case 2: " + counts.size() + " eventIds on the topic, duplicates " + duplicates);
        assertThat(counts).hasSize(1000).allSatisfy((id, n) -> assertThat(n).as(id).isBetween(1, 2));
        assertThat(duplicates).isLessThanOrEqualTo(100);
    }
}
