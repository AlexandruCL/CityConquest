package cityconquest.ledger.outbox;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes domain_event rows in seq order. One instance publishes at a time: the leader holds a session-level
 * advisory lock on the relay's own database connection (outside the Hikari pool, so a request burst cannot starve
 * it), which it keeps open and uses for all its queries and updates. At-least-once: a crash between send and the published_at update
 * re-sends that row.
 */
@Component
public class OutboxRelay implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final String LOCK = "hashtext('cc-ledger-outbox')";

    private record Row(long seq, String type, String key, String payload, String traceparent) {}

    private final String url;
    private final String user;
    private final String password;
    private final KafkaProperties kafkaProperties;
    private final long pollMs;
    private final int batchSize;
    private final boolean enabled;

    private volatile boolean running;
    private Thread thread;
    private Connection conn; // the relay's own, outside the pool; touched only by the relay thread and stop()
    private boolean leader;
    private DefaultKafkaProducerFactory<String, String> producers;
    private KafkaTemplate<String, String> kafka;

    OutboxRelay(@Value("${spring.datasource.url}") String url, @Value("${spring.datasource.username}") String user,
                @Value("${spring.datasource.password}") String password, KafkaProperties kafkaProperties,
                @Value("${ledger.relay.poll-interval-ms}") long pollMs,
                @Value("${ledger.relay.batch-size}") int batchSize,
                @Value("${ledger.relay.enabled}") boolean enabled) {
        this.enabled = enabled;
        this.url = url;
        this.user = user;
        this.password = password;
        this.kafkaProperties = kafkaProperties;
        this.pollMs = pollMs;
        this.batchSize = batchSize;
    }

    @Override
    public void start() {
        if (!enabled) {
            log.info("outbox relay disabled (ledger.relay.enabled=false): no polling, no lock, no sends");
            return; // no thread, so stop() finds nothing to release
        }
        running = true;
        thread = new Thread(this::loop, "outbox-relay");
        thread.start(); // returns at once: start-up never waits for the database or the broker
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        dropConnection();
        if (producers != null) {
            producers.destroy();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        while (running) {
            try {
                if (holdsLock()) {
                    publishBatch();
                }
                Thread.sleep(pollMs);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                log.warn("outbox poll failed, trying again", e);
                if (e instanceof SQLException) {
                    dropConnection();
                }
                sleepQuietly();
            }
        }
    }

    private void sleepQuietly() {
        try {
            Thread.sleep(pollMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** True while this instance is the leader. Any failure drops the connection; a new one is opened on a later poll. */
    private boolean holdsLock() throws SQLException {
        if (conn == null) {
            conn = DriverManager.getConnection(url, user, password);
            leader = false;
        }
        if (!leader) { // another instance leads: ask again over the same connection instead of opening a new one
            try (var st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT pg_try_advisory_lock(" + LOCK + ")")) {
                rs.next();
                leader = rs.getBoolean(1);
            }
        }
        return leader;
    }

    /** Closing the session releases the advisory lock. */
    private void dropConnection() {
        if (conn != null) {
            try {
                conn.close();
            } catch (SQLException ignored) {
                // nothing to do
            }
            conn = null;
            leader = false;
        }
    }

    private void publishBatch() throws InterruptedException, SQLException {
        List<Row> rows = new ArrayList<>();
        try (var st = conn.prepareStatement("""
                SELECT seq, type, key, payload::text, traceparent FROM domain_event
                WHERE published_at IS NULL ORDER BY seq LIMIT ?""")) {
            st.setInt(1, batchSize);
            try (ResultSet rs = st.executeQuery()) {
                while (rs.next()) {
                    rows.add(new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
                }
            }
        }
        for (Row row : rows) {
            String topic = "HexOwner".equals(row.type()) ? "hex.owners.v1"
                    : row.type().startsWith("Proposal") ? "proposal.events.v1" : "game.events.v1";
            try {
                template().send(record(topic, row)).get(10, TimeUnit.SECONDS); // wait for the broker's ack
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                log.warn("outbox send of seq {} failed, stopping this pass", row.seq(), e);
                return; // later rows must not overtake this one
            }
            try (var st = conn.prepareStatement("UPDATE domain_event SET published_at = now() WHERE seq = ?")) {
                st.setLong(1, row.seq());
                st.executeUpdate();
            }
        }
    }

    private static ProducerRecord<String, String> record(String topic, Row row) {
        var record = new ProducerRecord<>(topic, row.key(), row.payload());
        if (row.traceparent() != null) {
            record.headers().add(new RecordHeader("traceparent", row.traceparent().getBytes(StandardCharsets.UTF_8)));
        }
        return record;
    }

    /** The relay's own producer (acks=all, idempotent), so Boot's template used for dead letters is untouched. */
    private KafkaTemplate<String, String> template() {
        if (kafka == null) {
            Map<String, Object> props = kafkaProperties.buildProducerProperties();
            props.put(ProducerConfig.ACKS_CONFIG, "all");
            props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
            producers = new DefaultKafkaProducerFactory<>(props);
            kafka = new KafkaTemplate<>(producers);
        }
        return kafka;
    }
}
