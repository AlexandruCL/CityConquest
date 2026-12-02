package cityconquest.ledger.points;

import java.sql.Connection;
import java.sql.ResultSet;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import cityconquest.ledger.trace.Traceparent;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sends AwardTeamPoints for the minute that just ended. Only the leader (session-level advisory lock on a connection
 * it keeps open) sends. The schedule is in {@link PointsSchedule}; tests call {@link #tick} with fixed times.
 */
@Component
public class PointsJob {
    private static final Logger log = LoggerFactory.getLogger(PointsJob.class);
    private static final String LOCK = "hashtext('cc-ledger-points')";

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final KafkaProperties kafkaProperties;
    private final JsonMapper json;

    private Connection lockConnection;
    private Instant lastSent;
    private DefaultKafkaProducerFactory<String, String> producers;
    private KafkaTemplate<String, String> kafka;

    PointsJob(DataSource dataSource, JdbcClient jdbc, KafkaProperties kafkaProperties, JsonMapper json) {
        this.dataSource = dataSource;
        this.jdbc = jdbc;
        this.kafkaProperties = kafkaProperties;
        this.json = json;
    }

    /** Sends the minute before {@code now}, once, if this instance leads and a season covers it. A failed send leaves it unsent. */
    public synchronized void tick(Instant now) {
        Traceparent.set(null); // one new traceparent per tick
        try {
            send(now);
        } finally {
            Traceparent.clear();
        }
    }

    private void send(Instant now) {
        Instant minute = now.truncatedTo(ChronoUnit.MINUTES).minus(1, ChronoUnit.MINUTES);
        if (lastSent != null && !minute.isAfter(lastSent)) {
            return;
        }
        if (!holdsLock()) {
            return;
        }
        List<String> seasons = jdbc.sql("SELECT id FROM season WHERE starts_at <= :m AND :m < ends_at")
                .param("m", java.sql.Timestamp.from(minute)).query(String.class).list();
        if (seasons.size() != 1) {
            if (seasons.size() > 1) {
                log.error("{} seasons cover {}, sending no points", seasons.size(), minute);
            }
            return;
        }
        String season = seasons.get(0);
        ObjectNode cmd = json.createObjectNode();
        cmd.put("type", "AwardTeamPoints");
        cmd.put("commandId", "pts-" + season + "-" + minute);
        cmd.put("seasonId", season);
        cmd.put("minute", minute.toString());
        try {
            var record = new ProducerRecord<>("game.commands.v1", "points", json.writeValueAsString(cmd));
            record.headers().add(new RecordHeader("traceparent", Traceparent.current().getBytes(StandardCharsets.UTF_8)));
            template().send(record).get(10, TimeUnit.SECONDS);
            lastSent = minute;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("points send for {} failed, that minute stays unsent", minute, e);
        }
    }

    /** True while this instance is the leader. A dead lock connection is dropped; a new one is tried on the next tick. */
    private boolean holdsLock() {
        if (lockConnection != null) {
            try (var st = lockConnection.createStatement()) {
                st.execute("SELECT 1");
                return true;
            } catch (SQLException e) {
                log.warn("points lock connection lost, will take a new one", e);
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
            closeQuietly(c); // another instance leads
        } catch (SQLException e) {
            log.warn("points lock attempt failed", e);
        }
        return false;
    }

    @PreDestroy
    synchronized void shutdown() {
        if (lockConnection != null) {
            // the connection goes back to the pool, so the session-level lock must be released explicitly
            try (var st = lockConnection.createStatement()) {
                st.execute("SELECT pg_advisory_unlock(" + LOCK + ")");
            } catch (SQLException e) {
                log.warn("points advisory unlock failed", e);
            }
            closeQuietly(lockConnection);
            lockConnection = null;
        }
        if (producers != null) {
            producers.destroy();
        }
    }

    private static void closeQuietly(Connection c) {
        try {
            c.close();
        } catch (SQLException ignored) {
            // nothing to do
        }
    }

    /** The job's own producer (acks=all, idempotent), like the outbox relay's. */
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
