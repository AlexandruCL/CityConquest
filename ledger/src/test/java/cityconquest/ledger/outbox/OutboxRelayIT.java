package cityconquest.ledger.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class OutboxRelayIT extends LedgerIntegrationTest {
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String LOCK = "hashtext('cc-ledger-outbox')";

    @Value("${GAMEDB_URL}") String url;
    @Value("${GAMEDB_USER}") String user;
    @Value("${GAMEDB_PASSWORD}") String password;
    @Autowired KafkaTemplate<String, String> kafka;

    private void insert(String type, String key, String aggregateId, long version, String payload) {
        jdbc.sql("""
                INSERT INTO domain_event (event_id, aggregate_id, aggregate_version, type, key, payload)
                VALUES (:id, :agg, :v, :type, :key, CAST(:payload AS jsonb))""")
                .param("id", UUID.randomUUID().toString()).param("agg", aggregateId).param("v", version)
                .param("type", type).param("key", key).param("payload", payload).update();
    }

    private long unpublished() {
        return count("domain_event WHERE published_at IS NULL");
    }

    /** Messages with this key on the topic: waits for `expected` (or WAIT), then keeps reading for `quiet` to catch extras. */
    private List<ConsumerRecord<String, String>> read(String topic, java.util.function.Predicate<ConsumerRecord<String, String>> match,
                                                      int expected, Duration quiet) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "relay-test-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (found.size() < expected && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(300)).forEach(r -> { if (match.test(r)) found.add(r); });
            }
            long end = System.nanoTime() + quiet.toNanos();
            while (System.nanoTime() < end) {
                consumer.poll(Duration.ofMillis(300)).forEach(r -> { if (match.test(r)) found.add(r); });
            }
        }
        return found;
    }

    @Test
    void publishesEventsInSeqOrderAndMarksThemPublished() {
        String key = "order-" + UUID.randomUUID();
        for (int i = 0; i < 250; i++) {
            insert("HexCaptured", key, "agg-" + key, i + 1, "{\"i\":" + i + "}");
        }
        var got = read("game.events.v1", r -> key.equals(r.key()), 250, Duration.ofSeconds(1));

        // at-least-once: a re-send is allowed, so check the first 250 arrive in order and nothing is missing
        assertThat(got.stream().map(r -> json.readTree(r.value()).path("i").asInt()).distinct().toList())
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, 250).boxed().toList());
        assertThat(got.stream().limit(250).map(r -> json.readTree(r.value()).path("i").asInt()).toList())
                .containsExactlyElementsOf(java.util.stream.IntStream.range(0, 250).boxed().toList());
        await(WAIT, "all rows marked published", () -> unpublished() == 0);
        assertThat(count("domain_event WHERE key = '" + key + "' AND published_at IS NOT NULL")).isEqualTo(250);
    }

    @Test
    void routesHexOwnerToCompactedTopicKeyedByHex() {
        String h3 = "8f" + UUID.randomUUID().toString().replace("-", "").substring(0, 13);
        ObjectNode owner = (ObjectNode) Fixtures.read("hex-owner").deepCopy();
        owner.put("h3", h3);
        insert("HexOwner", h3, h3, 1, owner.toString());

        var owners = read("hex.owners.v1", r -> h3.equals(r.key()), 1, Duration.ofSeconds(1));
        var events = read("game.events.v1", r -> h3.equals(r.key()), 1, Duration.ofSeconds(2));

        assertThat(owners).isNotEmpty();
        assertThat(json.readTree(owners.getFirst().value())).isEqualTo(owner);
        assertThat(events).isEmpty();
    }

    @Test
    void routesProposalEventsToProposalTopicKeyedById() {
        String id = "prop_" + UUID.randomUUID();
        ObjectNode created = (ObjectNode) Fixtures.read("proposal-created").deepCopy();
        created.put("proposalId", id).put("aggregateId", id);
        insert("ProposalCreated", id, id, 1, created.toString());

        var proposals = read("proposal.events.v1", r -> id.equals(r.key()), 1, Duration.ofSeconds(1));
        var events = read("game.events.v1", r -> id.equals(r.key()), 1, Duration.ofSeconds(2));

        assertThat(proposals).hasSize(1);
        assertThat(json.readTree(proposals.getFirst().value())).isEqualTo(created);
        assertThat(events).isEmpty();
    }

    @Test
    void onlyTheLockHolderPublishes() throws Exception {
        String key = "lock-" + UUID.randomUUID();
        try (Connection other = DriverManager.getConnection(url, user, password)) {
            takeLockFromRelay(other);
            for (int i = 0; i < 3; i++) {
                insert("HexCaptured", key, "agg-" + key, i + 1, "{\"i\":" + i + "}");
            }
            Thread.sleep(2000); // about ten polls
            assertThat(unpublished()).isEqualTo(3);
            assertThat(read("game.events.v1", r -> key.equals(r.key()), 1, Duration.ofSeconds(1))).isEmpty();
            try (var st = other.createStatement()) {
                st.execute("SELECT pg_advisory_unlock(" + LOCK + ")");
            }
        }
        var got = read("game.events.v1", r -> key.equals(r.key()), 3, Duration.ofSeconds(2));
        assertThat(got).hasSize(3);
        await(WAIT, "rows marked published", () -> unpublished() == 0);
    }

    /**
     * The lock is session-level and the relay keeps its session, so the test ends the relay's session: the relay
     * notices on its next poll, drops the connection and tries a fresh one. Meanwhile the test asks for the lock in a loop.
     */
    private void takeLockFromRelay(Connection other) throws Exception {
        long end = System.nanoTime() + WAIT.toNanos();
        try (var st = other.createStatement()) {
            while (System.nanoTime() < end) {
                st.execute("""
                        SELECT pg_terminate_backend(pid) FROM pg_locks
                        WHERE locktype = 'advisory' AND granted AND pid <> pg_backend_pid()
                          AND objid::bigint = (%s)::bigint & 4294967295""".formatted(LOCK));
                try (ResultSet rs = st.executeQuery("SELECT pg_try_advisory_lock(" + LOCK + ")")) {
                    rs.next();
                    if (rs.getBoolean(1)) {
                        return;
                    }
                }
            }
        }
        throw new AssertionError("could not take the advisory lock from the relay");
    }

    /** Backend pid of this context's relay connection (whichever Connection field the relay has), or -1 while it has none. */
    private static int relayPid(OutboxRelay relay) throws Exception {
        for (var f : OutboxRelay.class.getDeclaredFields()) {
            if (f.getType() == Connection.class) {
                f.setAccessible(true);
                var c = (Connection) f.get(relay);
                return c == null ? -1 : c.unwrap(org.postgresql.PGConnection.class).getBackendPID();
            }
        }
        throw new AssertionError("OutboxRelay has no Connection field");
    }

    /**
     * The cached contexts all share this database and each has a relay; only the lock holder publishes. Ends the session
     * of a holder that is not this context's relay until this context's own relay holds the lock (they race, so it may take a few rounds).
     */
    private void makeOwnRelayLeader(OutboxRelay relay) throws Exception {
        long end = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < end) {
            Integer holder = jdbc.sql("""
                    SELECT pid FROM pg_locks WHERE locktype = 'advisory' AND granted
                      AND objid::bigint = (%s)::bigint & 4294967295""".formatted(LOCK)).query(Integer.class).optional().orElse(null);
            if (holder != null && holder == relayPid(relay)) {
                return;
            }
            if (holder != null) {
                jdbc.sql("SELECT pg_terminate_backend(:pid)").param("pid", holder).query(Boolean.class).single();
            }
            Thread.sleep(250);
        }
        throw new AssertionError("this context's relay never became the leader");
    }

    @Test
    void publishesWhileEveryPoolConnectionIsTaken(@Autowired DataSource dataSource, @Autowired OutboxRelay relay) throws Exception {
        makeOwnRelayLeader(relay);
        // warm-up: the relay creates its Kafka producer on the first send, which must not eat into the 5 s below
        insert("HexCaptured", "warm-" + UUID.randomUUID(), "agg-warm", 1, "{}");
        await(WAIT, "warm-up row published", () -> unpublished() == 0);

        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        List<Connection> held = new ArrayList<>();
        try (Connection own = DriverManager.getConnection(url, user, password)) {
            // stop at the pool's maximum instead of waiting for a refusal: the connection timeout (30 s) cannot be lowered on a running pool
            while (pool.getHikariPoolMXBean().getActiveConnections() < pool.getMaximumPoolSize()) {
                held.add(pool.getConnection());
            }

            String eventId = UUID.randomUUID().toString();
            try (var st = own.prepareStatement("""
                    INSERT INTO domain_event (event_id, aggregate_id, aggregate_version, type, key, payload)
                    VALUES (?, 'agg-full-pool', 1, 'HexCaptured', ?, '{}'::jsonb)""")) {
                st.setString(1, eventId);
                st.setString(2, "full-pool-" + eventId);
                st.executeUpdate();
            }
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            boolean published = false;
            while (!published && System.nanoTime() < deadline) {
                try (var st = own.prepareStatement("SELECT published_at IS NOT NULL FROM domain_event WHERE event_id = ?")) {
                    st.setString(1, eventId);
                    try (ResultSet rs = st.executeQuery()) {
                        published = rs.next() && rs.getBoolean(1);
                    }
                }
                if (!published) {
                    Thread.sleep(100);
                }
            }
            assertThat(published).as("event published within 5 s while the pool is full").isTrue();
        } finally {
            for (Connection c : held) {
                c.close();
            }
        }
    }

    @Test
    void fixtureCaptureReachesTopicsEndToEnd() throws Exception {
        // the fixture with a fresh hex and command id, so messages of other tests on the shared topics cannot match
        String h3 = "8e" + UUID.randomUUID().toString().replace("-", "").substring(0, 13);
        String id = "cap-" + h3;
        ObjectNode command = (ObjectNode) Fixtures.read("capture-completed-first").deepCopy();
        command.put("h3", h3).put("commandId", id);
        String region = command.path("region").asString();

        kafka.send("game.commands.v1", region, command.toString()).get();
        var captured = read("game.events.v1", r -> id.equals(json.readTree(r.value()).path("captureId").asString()), 1, Duration.ofSeconds(1));
        var owners = read("hex.owners.v1", r -> h3.equals(r.key()), 1, Duration.ofSeconds(1));
        assertThat(captured).hasSize(1);
        assertThat(captured.getFirst().key()).isEqualTo(region);
        assertThat(json.readTree(captured.getFirst().value()).path("type").asString()).isEqualTo("HexCaptured");
        assertThat(owners).hasSize(1);

        kafka.send("game.commands.v1", region, command.toString()).get();
        // reads from the start, so the original is counted; a second message would mean the duplicate was published
        assertThat(read("game.events.v1", r -> id.equals(json.readTree(r.value()).path("captureId").asString()), 1, Duration.ofSeconds(2)))
                .hasSize(1);
        assertThat(read("hex.owners.v1", r -> h3.equals(r.key()), 1, Duration.ofSeconds(2))).hasSize(1);
    }
}
