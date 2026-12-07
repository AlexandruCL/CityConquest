package cityconquest.ledger.support;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.redpanda.RedpandaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Base for ITs: one postgres:17 and one Redpanda per JVM (never stopped by hand; Ryuk removes them), tables emptied before each test. */
@SpringBootTest
public abstract class LedgerIntegrationTest {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");
    static final RedpandaContainer REDPANDA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");

    static {
        POSTGRES.start();
        REDPANDA.start();
        // compose creates the topics in an init container; here the test setup does (same names, 12 / 3 partitions)
        try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", REDPANDA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic("game.commands.v1", 12, (short) 1),
                    new NewTopic("game.events.v1", 12, (short) 1),
                    new NewTopic("hex.owners.v1", 12, (short) 1),
                    new NewTopic("game.commands.v1.cc-ledger.dlt", 3, (short) 1))).all().get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("GAMEDB_URL", POSTGRES::getJdbcUrl);
        r.add("GAMEDB_USER", POSTGRES::getUsername);
        r.add("GAMEDB_PASSWORD", POSTGRES::getPassword);
        r.add("KAFKA_BOOTSTRAP", REDPANDA::getBootstrapServers);
        r.add("ledger.points.enabled", () -> "false"); // tests call PointsJob.tick themselves
        r.add("ledger.housekeeping.enabled", () -> "false"); // tests call HousekeepingJob.tick themselves
    }

    @Autowired protected JdbcClient jdbc;
    protected final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void cleanState() {
        jdbc.sql("TRUNCATE capture, hex, domain_event, processed_command").update();
    }

    protected static String bootstrap() {
        return REDPANDA.getBootstrapServers();
    }

    /** The shared containers for tests without a Spring context (OutboxCrashIT); the first call starts them. */
    public static PostgreSQLContainer sharedPostgres() {
        return POSTGRES;
    }

    public static RedpandaContainer sharedRedpanda() {
        return REDPANDA;
    }

    /** Payloads of the outbox rows of one type, oldest first. */
    protected List<JsonNode> outbox(String type) {
        return jdbc.sql("SELECT payload::text FROM domain_event WHERE type = :t ORDER BY seq").param("t", type)
                .query(String.class).list().stream().map(json::readTree).toList();
    }

    protected long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    protected static void await(Duration max, String what, BooleanSupplier condition) {
        long end = System.nanoTime() + max.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("timed out waiting for " + what);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }
}
