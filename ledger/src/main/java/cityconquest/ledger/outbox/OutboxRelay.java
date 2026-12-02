package cityconquest.ledger.outbox;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes domain_event rows in seq order. One instance publishes at a time: the leader holds a session-level
 * advisory lock on a connection it keeps open. At-least-once: a crash between send and the published_at update
 * re-sends that row.
 */
@Component
public class OutboxRelay implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final String LOCK = "hashtext('cc-ledger-outbox')";

    private record Row(long seq, String type, String key, String payload, String traceparent) {}

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final KafkaProperties kafkaProperties;
    private final long pollMs;
    private final int batchSize;
    private final boolean enabled;

    private volatile boolean running;
    private Thread thread;
    private Connection lockConnection;
    private DefaultKafkaProducerFactory<String, String> producers;
    private KafkaTemplate<String, String> kafka;

    OutboxRelay(DataSource dataSource, JdbcClient jdbc, KafkaProperties kafkaProperties,
                @Value("${ledger.relay.poll-interval-ms}") long pollMs,
                @Value("${ledger.relay.batch-size}") int batchSize,
                @Value("${ledger.relay.enabled}") boolean enabled) {
        this.enabled = enabled;
        this.dataSource = dataSource;
        this.jdbc = jdbc;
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
        releaseLock();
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

    /** True while this instance is the leader. A dead lock connection is dropped; a new one is tried on the next poll. */
    private boolean holdsLock() {
        if (lockConnection != null) {
            try (var st = lockConnection.createStatement()) {
                st.execute("SELECT 1");
                return true;
            } catch (SQLException e) {
                log.warn("outbox lock connection lost, will take a new one", e);
                closeQuietly(lockConnection);
                lockConnection = null;
                return false;
            }
        }
        try {
            Connection c = dataSource.getConnection();
            try (var st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT pg_try_advisory_lock(" + LOCK + ")")) {
                rs.next();
                if (rs.getBoolean(1)) {
                    lockConnection = c;
                    return true;
                }
            } catch (SQLException e) {
                closeQuietly(c);
                throw e;
            }
            closeQuietly(c); // another instance leads; this connection holds no lock
        } catch (SQLException e) {
            log.warn("outbox lock attempt failed", e);
        }
        return false;
    }

    private void releaseLock() {
        if (lockConnection == null) {
            return;
        }
        // the connection goes back to the pool, so the session-level lock must be released explicitly
        try (var st = lockConnection.createStatement()) {
            st.execute("SELECT pg_advisory_unlock(" + LOCK + ")");
        } catch (SQLException e) {
            log.warn("outbox advisory unlock failed", e);
        }
        closeQuietly(lockConnection);
        lockConnection = null;
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException ignored) {
            // nothing to do
        }
    }

    private void publishBatch() throws InterruptedException {
        List<Row> rows = jdbc.sql("""
                SELECT seq, type, key, payload::text, traceparent FROM domain_event
                WHERE published_at IS NULL ORDER BY seq LIMIT :n""")
                .param("n", batchSize)
                .query((ResultSet rs, int n) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)))
                .list();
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
            jdbc.sql("UPDATE domain_event SET published_at = now() WHERE seq = :seq").param("seq", row.seq()).update();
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
