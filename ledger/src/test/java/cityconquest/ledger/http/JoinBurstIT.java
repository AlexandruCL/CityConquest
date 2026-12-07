package cityconquest.ledger.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import cityconquest.ledger.support.LedgerIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * 2,000 joins in one burst against the built jar as a child JVM with the image's heap (70% of 450 MiB = 315 MiB).
 * No Spring context in this JVM; the child has its own database (burstdb), consumer group and the relay on.
 */
class JoinBurstIT {
    private static final PostgreSQLContainer PG = LedgerIntegrationTest.sharedPostgres();
    private static final Pattern PORT = Pattern.compile("Tomcat started on port (\\d+)");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int PLAYERS = 2000;
    private static final Duration RETRY_WINDOW = Duration.ofSeconds(60);

    private static String burstUrl() {
        return PG.getJdbcUrl().replace("/" + PG.getDatabaseName(), "/burstdb");
    }

    /** One counter per "METHOD outcome", e.g. "POST 201", "POST timeout", "GET 503". */
    private final Map<String, LongAdder> outcomes = new ConcurrentHashMap<>();

    private void count(String key) {
        outcomes.computeIfAbsent(key, k -> new LongAdder()).increment();
    }

    private final AtomicInteger joined = new AtomicInteger();
    private final AtomicInteger meOk = new AtomicInteger();
    private final AtomicLong lastJoinNanos = new AtomicLong();
    private final AtomicLong firstConnectFailure = new AtomicLong();

    /** Sends until the answer is not retryable or the deadline passes; returns the last response, or null (timeout / connect failure). */
    private HttpResponse<String> send(HttpClient client, String method, HttpRequest.Builder request, long deadline) throws InterruptedException {
        while (true) {
            HttpResponse<String> r = null;
            String failure = null;
            try {
                r = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                count(method + " " + r.statusCode());
                if (r.statusCode() != 503) {
                    return r;
                }
            } catch (HttpTimeoutException e) {
                failure = "timeout"; // HttpConnectTimeoutException is a subclass
            } catch (ConnectException e) {
                // the message tells a refused connect (ledger not accepting) from a bind error (client out of ports)
                failure = "connect failure: " + (e.getCause() == null ? e.getMessage() : e.getCause().toString());
                firstConnectFailure.compareAndSet(0, System.nanoTime());
            } catch (IOException e) {
                failure = "other io error"; // a reset or an EOF: kept apart so that a Windows backlog reset shows up
            }
            if (failure != null) {
                count(method + " " + failure);
            }
            if (System.nanoTime() + Duration.ofSeconds(1).toNanos() > deadline) {
                return r;
            }
            Thread.sleep(1000);
        }
    }

    @Test
    void twoThousandJoinsInOneSecondKeepTheLedgerAlive() throws Exception {
        try (Connection admin = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             var st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS burstdb WITH (FORCE)");
            st.execute("CREATE DATABASE burstdb");
        }
        String java = ProcessHandle.current().info().command().orElseThrow();
        Path jar = Path.of(System.getProperty("basedir", "."), "target", "game-ledger.jar"); // finalName in pom.xml
        assertThat(jar).exists();
        Path log = Path.of(System.getProperty("basedir", "."), "target", "burst.log");
        // the image's flags, with the heap fixed at 70% of 450 MiB
        var pb = new ProcessBuilder(java, "-Xmx315m", "--enable-native-access=ALL-UNNAMED", "-jar", jar.toString());
        Map<String, String> env = pb.environment();
        env.put("GAMEDB_URL", burstUrl());
        env.put("GAMEDB_USER", PG.getUsername());
        env.put("GAMEDB_PASSWORD", PG.getPassword());
        env.put("KAFKA_BOOTSTRAP", LedgerIntegrationTest.sharedRedpanda().getBootstrapServers());
        env.put("AUTH", "dev");
        env.put("POINTS_ENABLED", "false");
        env.put("HOUSEKEEPING_ENABLED", "false");
        env.put("SERVER_PORT", "0");
        env.put("SPRING_KAFKA_CONSUMER_GROUP_ID", "cc-ledger-burst");
        env.put("SPRING_KAFKA_CONSUMER_AUTO_OFFSET_RESET", "latest"); // never replay commands earlier classes left behind
        env.put("RELAY_ENABLED", "true");
        pb.redirectErrorStream(true).redirectOutput(log.toFile());
        Process child = pb.start();
        AtomicBoolean sampling = new AtomicBoolean(true);
        try {
            int port = port(child, log);
            Connection burstdb = DriverManager.getConnection(burstUrl(), PG.getUsername(), PG.getPassword()); // Flyway has run by now
            String base = "http://localhost:" + port;

            // highest number of client connections on the server during the run (the sampler's own one included)
            AtomicInteger maxConnections = new AtomicInteger();
            AtomicInteger samplerErrors = new AtomicInteger();
            Thread.ofPlatform().daemon().start(() -> {
                try (Connection c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
                     var q = c.createStatement()) {
                    while (sampling.get()) {
                        try (ResultSet rs = q.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'client backend'")) {
                            rs.next();
                            maxConnections.accumulateAndGet(rs.getInt(1), Math::max);
                        }
                        Thread.sleep(100);
                    }
                } catch (Exception e) {
                    samplerErrors.incrementAndGet();
                }
            });

            // readiness: UP before the burst starts (Tomcat's port line comes first), then about once a second during it
            HttpClient probe = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
            var readinessRequest = HttpRequest.newBuilder(URI.create(base + "/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(5)).build();
            long upBy = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (!probe.send(readinessRequest, HttpResponse.BodyHandlers.ofString()).body().contains("\"UP\"")) {
                assertThat(System.nanoTime()).as("readiness UP before the burst").isLessThan(upBy);
                Thread.sleep(200);
            }
            Map<String, Integer> readiness = new TreeMap<>();
            AtomicBoolean burstRunning = new AtomicBoolean(true);
            Thread poller = Thread.ofPlatform().daemon().start(() -> {
                while (burstRunning.get()) {
                    String key;
                    try {
                        var r = probe.send(readinessRequest, HttpResponse.BodyHandlers.ofString());
                        key = r.statusCode() + (r.body().contains("\"UP\"") ? " UP" : " not UP");
                    } catch (Exception e) {
                        key = e.getClass().getSimpleName();
                    }
                    synchronized (readiness) {
                        readiness.merge(key, 1, Integer::sum);
                    }
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });

            // the burst: 2,000 virtual threads released together; as in the bots, a request times out after 5 s
            HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5)).build();
            CountDownLatch go = new CountDownLatch(1);
            long start;
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < PLAYERS; i++) {
                    int n = i;
                    executor.submit(() -> {
                        go.await();
                        long deadline = System.nanoTime() + RETRY_WINDOW.toNanos();
                        String auth = "Bearer dev-burst" + n;
                        var join = HttpRequest.newBuilder(URI.create(base + "/v1/players")).timeout(Duration.ofSeconds(5))
                                .header("Authorization", auth).header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString("{\"handle\":\"burst" + n + "\",\"teamId\":\"RED\"}"));
                        HttpResponse<String> r = send(client, "POST", join, deadline);
                        if (r != null && (r.statusCode() == 201 || (r.statusCode() == 409 && r.body().contains("already joined")))) {
                            joined.incrementAndGet();
                            lastJoinNanos.accumulateAndGet(System.nanoTime(), Math::max);
                            var me = HttpRequest.newBuilder(URI.create(base + "/v1/players/me")).timeout(Duration.ofSeconds(5))
                                    .header("Authorization", auth).GET();
                            HttpResponse<String> m = send(client, "GET", me, deadline);
                            if (m != null && m.statusCode() == 200) {
                                meOk.incrementAndGet();
                            }
                        }
                        return null;
                    });
                }
                start = System.nanoTime();
                go.countDown();
            } // close() waits for all tasks
            long burstMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            burstRunning.set(false);
            poller.interrupt();
            long lastJoin = lastJoinNanos.get() == 0 ? System.nanoTime() : lastJoinNanos.get();

            // every PlayerJoined row published, within 60 s of the last join
            long end = lastJoin + Duration.ofSeconds(60).toNanos();
            long unpublished;
            long rows;
            while (true) {
                rows = scalar(burstdb, "SELECT count(*) FROM domain_event WHERE type = 'PlayerJoined'");
                unpublished = scalar(burstdb, "SELECT count(*) FROM domain_event WHERE type = 'PlayerJoined' AND published_at IS NULL");
                if ((rows == PLAYERS && unpublished == 0) || System.nanoTime() > end) {
                    break;
                }
                Thread.sleep(100);
            }
            long publishedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lastJoin);
            long publishedRows = rows - unpublished;
            long players = scalar(burstdb, "SELECT count(*) FROM player");
            Set<String> ids = new TreeSet<>();
            try (var q = burstdb.createStatement(); ResultSet rs = q.executeQuery("SELECT event_id::text FROM domain_event WHERE type = 'PlayerJoined'")) {
                while (rs.next()) {
                    ids.add(rs.getString(1));
                }
            }
            int onTopic = topicIds(ids).size();
            sampling.set(false);

            boolean oom;
            try (Stream<String> lines = Files.lines(log, StandardCharsets.ISO_8859_1)) {
                oom = lines.anyMatch(l -> l.contains("OutOfMemoryError"));
            }
            Map<String, String> summary = new TreeMap<>();
            outcomes.forEach((k, v) -> summary.put(k, String.valueOf(v.sum())));
            System.out.println("JoinBurstIT: outcomes " + summary + "; joined " + joined + " of " + PLAYERS + "; GET /me 200 " + meOk
                    + "; first connect failure after "
                    + (firstConnectFailure.get() == 0 ? "never" : TimeUnit.NANOSECONDS.toMillis(firstConnectFailure.get() - start) + " ms")
                    + "; burst took " + burstMs + " ms; player rows " + players + "; PlayerJoined rows " + rows + ", published "
                    + publishedRows + " (" + publishedMs + " ms after the last join); on the topic " + onTopic
                    + "; readiness " + readiness + "; max client connections " + maxConnections + " of "
                    + scalarText(burstdb, "SHOW max_connections") + " (sampler errors " + samplerErrors + "); child alive "
                    + child.isAlive() + "; OutOfMemoryError in log " + oom);

            long rowsAll = rows;
            long unpublishedAll = unpublished;
            SoftAssertions.assertSoftly(s -> {
                s.assertThat(joined.get()).as("joined of %d", PLAYERS).isEqualTo(PLAYERS);
                s.assertThat(child.isAlive()).as("the child is still the same process").isTrue();
                s.assertThat(oom).as("OutOfMemoryError in %s", log).isFalse();
                synchronized (readiness) {
                    s.assertThat(readiness).as("readiness during the burst").containsOnlyKeys("200 UP");
                }
                s.assertThat(rowsAll).as("PlayerJoined rows").isEqualTo(PLAYERS);
                s.assertThat(unpublishedAll).as("PlayerJoined rows without published_at 60 s after the last join").isZero();
                s.assertThat(onTopic).as("PlayerJoined of burstdb on game.events.v1").isEqualTo(PLAYERS);
            });
            burstdb.close();
        } finally {
            sampling.set(false);
            child.destroyForcibly();
            child.waitFor();
        }
    }

    private static int port(Process child, Path log) throws Exception {
        long end = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        while (System.nanoTime() < end) {
            Matcher m = PORT.matcher(Files.readString(log, StandardCharsets.ISO_8859_1));
            if (m.find()) {
                return Integer.parseInt(m.group(1));
            }
            if (!child.isAlive()) {
                throw new AssertionError("child exited with " + child.exitValue() + ", see " + log);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("child did not report its port in 120 s, see " + log);
    }

    private static long scalar(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String scalarText(Connection c, String sql) throws SQLException {
        try (var st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    /** The given eventIds that are on game.events.v1: reads every partition up to its end offset. */
    private static Set<String> topicIds(Set<String> wanted) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, LedgerIntegrationTest.sharedRedpanda().getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "burst-read-" + UUID.randomUUID());
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        Set<String> found = new HashSet<>();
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
                        found.add(id);
                    }
                });
            }
        }
        return found;
    }
}
