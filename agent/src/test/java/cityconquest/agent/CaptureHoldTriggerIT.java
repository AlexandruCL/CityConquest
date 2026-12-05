package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.redpanda.RedpandaContainer;

import cityconquest.stub.McpStubApplication;

/**
 * The live capture-hold trigger (WK4-2) against Redpanda, the test's Postgres and the stub MCP server. The topic has one
 * partition, so a signal that must give no hold is followed by a sentinel signal that gives one: once the sentinel's hold
 * is there, the record before it has been handled.
 */
@Testcontainers
@SpringBootTest(properties = { "spring.ai.mcp.server.enabled=false", "agent.trigger.enabled=true" })
class CaptureHoldTriggerIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Container
    static final RedpandaContainer REDPANDA = new RedpandaContainer("redpandadata/redpanda:v26.2.7");

    private static ConfigurableApplicationContext stub;
    private static KafkaProducer<String, String> producer;

    @BeforeAll
    static void start() throws Exception {
        stub = SpringApplication.run(McpStubApplication.class, McpStubApplication.ARGS);
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, REDPANDA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(CaptureHoldTrigger.TOPIC, 1, (short) 1))).all().get();
        }
        producer = new KafkaProducer<>(Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, REDPANDA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class, ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
    }

    @AfterAll
    static void stop() {
        producer.close();
        stub.close();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("agent.mcp.url", () -> "http://localhost:" + stub.getEnvironment().getProperty("local.server.port"));
        registry.add("spring.kafka.bootstrap-servers", REDPANDA::getBootstrapServers);
    }

    @Autowired JdbcClient db;
    @Autowired KafkaListenerEndpointRegistry listeners;

    @BeforeEach
    void assigned() {
        // auto-offset-reset is latest: a record sent before the partition is assigned would be skipped
        await("the trigger's partition", () -> listeners.getListenerContainers().stream()
                .allMatch(c -> c.getAssignedPartitions() != null && !c.getAssignedPartitions().isEmpty()));
        McpStubApplication.HOLD_ARGS.clear();
    }

    private static String signal(String player, String day, String... hits) {
        return "{\"type\":\"SuspicionRaised\",\"caseId\":\"case_" + day.replace("-", "") + "_" + player + "\",\"playerId\":\"" + player
                + "\",\"ruleHits\":[\"" + String.join("\",\"", hits) + "\"],\"evidenceIds\":[\"pos_" + player + "_1\"],\"modelScore\":0.94,"
                + "\"occurredAt\":\"" + day + "T03:00:00Z\",\"day\":\"" + day + "\",\"aggregateVersion\":1}";
    }

    private static void send(String player, String value) throws Exception {
        producer.send(new ProducerRecord<>(CaptureHoldTrigger.TOPIC, player, value)).get();
    }

    private static String player() {
        return "night_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static List<String> holdsOf(String player) {
        return McpStubApplication.HOLD_ARGS.stream().filter(a -> a.startsWith(player + "|")).toList();
    }

    /** A sentinel hold, so every record sent before it has been read. */
    private static void drain() throws Exception {
        String sentinel = player();
        send(sentinel, signal(sentinel, "2026-12-09", "TELEPORT", "MOCK_FLAG"));
        await("the sentinel's hold", () -> holdsOf(sentinel).size() == 1);
    }

    private static void await(String what, BooleanSupplier done) {
        Instant end = Instant.now().plus(Duration.ofSeconds(30));
        while (!done.getAsBoolean()) {
            assertThat(Instant.now()).as("waiting for " + what).isBefore(end);
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    @Test
    void teleportMockSignalGivesOneHold() throws Exception {
        String p = player();
        send(p, signal(p, "2026-12-09", "TELEPORT", "MOCK_FLAG"));

        await("the hold", () -> holdsOf(p).size() == 1);
        String caseId = "case_20261209_" + p;
        assertThat(holdsOf(p).getFirst()).isEqualTo(p + "|10|" + caseId + "|Rule-only: TELEPORT and MOCK_FLAG on " + caseId + ".");
        String key = "hold:TELEPORT_MOCK:2026-12-09:" + p;
        await("the link", () -> db.sql("SELECT count(*) FROM proposal_link WHERE dedupe_key = ?").param(key).query(Long.class).single() == 1);
        String runId = db.sql("SELECT run_id FROM proposal_link WHERE dedupe_key = ?").param(key).query(String.class).single();
        await("the run's end", () -> "COMPLETED".equals(db.sql("SELECT status FROM agent_run WHERE id = ?").param(runId).query(String.class).single()));
        Map<String, Object> run = db.sql("SELECT trigger, dry_run, day::text AS day FROM agent_run WHERE id = ?").param(runId).query().singleRow();
        assertThat(run).containsEntry("trigger", "SIGNAL").containsEntry("dry_run", false).containsEntry("day", "2026-12-09");
        // arena-mcp refuses a propose call without X-Agent-Run-Id
        assertThat(McpStubApplication.RUN_ID_HEADERS).contains(runId);
    }

    @Test
    void secondSignalSamePlayerSameDayGivesNone() throws Exception {
        String p = player();
        send(p, signal(p, "2026-12-09", "TELEPORT", "MOCK_FLAG"));
        await("the first hold", () -> holdsOf(p).size() == 1);
        String key = "hold:TELEPORT_MOCK:2026-12-09:" + p;
        await("the link", () -> db.sql("SELECT count(*) FROM proposal_link WHERE dedupe_key = ?").param(key).query(Long.class).single() == 1);

        send(p, signal(p, "2026-12-09", "TELEPORT", "MOCK_FLAG", "SPEED"));
        drain();

        assertThat(holdsOf(p)).hasSize(1);
    }

    @Test
    void speedSignalGivesNone() throws Exception {
        String p = player();
        send(p, signal(p, "2026-12-09", "SPEED"));
        send(p, signal(p, "2026-12-09", "TELEPORT"));
        drain();

        assertThat(holdsOf(p)).isEmpty();
        assertThat(db.sql("SELECT count(*) FROM proposal_link WHERE dedupe_key LIKE ?").param("%:" + p).query(Long.class).single()).isZero();
    }

    @Test
    void triggerOffGivesNone() {
        try (ConfigurableApplicationContext off = SpringApplication.run(AgentApplication.class, "--server.port=0",
                "--spring.ai.mcp.server.enabled=false", "--agent.trigger.enabled=false",
                "--agent.mcp.url=http://localhost:" + stub.getEnvironment().getProperty("local.server.port"),
                "--spring.kafka.bootstrap-servers=" + REDPANDA.getBootstrapServers(),
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(), "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword())) {
            assertThat(off.getBeansOfType(CaptureHoldTrigger.class)).isEmpty();
            assertThat(off.getBean(KafkaListenerEndpointRegistry.class).getListenerContainers()).isEmpty();
        }
    }

    @Test
    void triggerDoesNotTakeTheLease() throws Exception {
        db.sql("""
                INSERT INTO agent_lease(name, run_id, expires_at) VALUES ('steward', 'run_manual', now() + interval '10 minutes')
                ON CONFLICT (name) DO UPDATE SET run_id = 'run_manual', expires_at = now() + interval '10 minutes'""").update();
        try {
            String p = player();
            send(p, signal(p, "2026-12-10", "TELEPORT", "MOCK_FLAG"));

            await("the hold while a manual run holds the lease", () -> holdsOf(p).size() == 1);
            assertThat(db.sql("SELECT run_id FROM agent_lease WHERE name = 'steward'").query(String.class).single()).isEqualTo("run_manual");
        } finally {
            db.sql("DELETE FROM agent_lease WHERE run_id = 'run_manual'").update();
        }
    }
}
