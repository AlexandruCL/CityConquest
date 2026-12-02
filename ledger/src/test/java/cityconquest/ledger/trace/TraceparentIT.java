package cityconquest.ledger.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import cityconquest.ledger.support.Fixtures;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.node.ObjectNode;

/** Each case uses its own player id and hex (the player table is not truncated; the topics are shared). */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TraceparentIT extends LedgerIntegrationTest {
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String FORMAT = "^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$";
    private static final String GIVEN = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

    @Value("${local.server.port}") int port;
    @Autowired KafkaTemplate<String, String> kafka;
    private final HttpClient http = HttpClient.newHttpClient();

    /** Joins a fresh player; traceparent null sends no header. Returns the player id. */
    private String join(String traceparent) throws Exception {
        String id = "pl_" + UUID.randomUUID();
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/players"))
                .header("Authorization", "Bearer dev-" + id).header("Content-Type", "application/json");
        if (traceparent != null) {
            b.header("traceparent", traceparent);
        }
        HttpResponse<String> r = http.send(b.POST(HttpRequest.BodyPublishers.ofString(
                "{\"handle\":\"t" + id.substring(3, 15) + "\",\"teamId\":\"RED\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(201);
        return id;
    }

    private String stored(String type, String aggregateId) {
        await(WAIT, type + " row for " + aggregateId,
                () -> count("domain_event WHERE type = '" + type + "' AND aggregate_id = '" + aggregateId + "'") == 1);
        return jdbc.sql("SELECT traceparent FROM domain_event WHERE type = :t AND aggregate_id = :a")
                .param("t", type).param("a", aggregateId).query(String.class).single();
    }

    /** The traceparent headers of the records on the topic with this key; waits for the relay to publish one. */
    private List<String> headers(String topic, String key) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "trace-test-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<String> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (found.isEmpty() && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(300))) {
                    if (key.equals(r.key())) {
                        var h = r.headers().lastHeader("traceparent");
                        found.add(h == null ? null : new String(h.value(), StandardCharsets.UTF_8));
                    }
                }
            }
        }
        return found;
    }

    @Test
    void httpTraceparentReachesTheEventAndItsKafkaHeader() throws Exception {
        String id = join(GIVEN);

        assertThat(stored("PlayerJoined", id)).isEqualTo(GIVEN);
        assertThat(headers("game.events.v1", id)).containsExactly(GIVEN);
    }

    @Test
    void commandTraceparentReachesTheEvents() throws Exception {
        String h3 = "8d" + UUID.randomUUID().toString().replace("-", "").substring(0, 13);
        ObjectNode command = (ObjectNode) Fixtures.read("capture-completed-first").deepCopy();
        command.put("h3", h3).put("commandId", "cap-" + h3);
        command.putArray("contributors").addObject().put("playerId", "pl_trace_" + UUID.randomUUID()).put("sanctionVersion", 0);
        var record = new ProducerRecord<>("game.commands.v1", command.path("region").asString(), command.toString());
        record.headers().add("traceparent", GIVEN.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();

        assertThat(stored("HexCaptured", h3)).isEqualTo(GIVEN);
        assertThat(stored("HexOwner", h3)).isEqualTo(GIVEN);
        assertThat(headers("hex.owners.v1", h3)).containsExactly(GIVEN);
    }

    @Test
    void missingTraceparentIsGenerated() throws Exception {
        String id = join(null);

        String value = stored("PlayerJoined", id);
        assertThat(value).matches(FORMAT);
        assertThat(headers("game.events.v1", id)).containsExactly(value);
    }

    @Test
    void malformedTraceparentIsReplaced() throws Exception {
        String bad = "00-0AF7651916CD43DD8448EB211C80319C-b7ad6b7169203331-01"; // upper case is not allowed
        String id = join(bad);

        String value = stored("PlayerJoined", id);
        assertThat(value).matches(FORMAT).isNotEqualTo(bad);
        assertThat(headers("game.events.v1", id)).containsExactly(value);
    }
}
