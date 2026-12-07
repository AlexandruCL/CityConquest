package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.redpanda.RedpandaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class KafkaSinkIT {
    static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void botsWritePresencePingsKeyedByPlayerWithTheirTeamAndCell() throws Exception {
        try (RedpandaContainer redpanda = new RedpandaContainer("redpandadata/redpanda:v26.2.7")) {
            redpanda.start();
            try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", redpanda.getBootstrapServers()))) {
                admin.createTopics(List.of(new NewTopic("presence.pings.v1", 24, (short) 1))).all().get();
            }
            SwarmOptions options = SwarmOptions.parse(new String[] {"--bots", "6", "--sink", "kafka", "--team", "all",
                    "--interval-ms", "200", "--duration-s", "2", "--join", "false", "--kafka", redpanda.getBootstrapServers()}, Map.of());
            SwarmStats stats = new BotSwarm(options).run();
            assertThat(stats.connected.get()).isEqualTo(6);
            assertThat(stats.sendFailures.get()).isZero();

            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            try (var consumer = new KafkaConsumer<>(Map.<String, Object>of(
                    "bootstrap.servers", redpanda.getBootstrapServers(), "group.id", "it", "auto.offset.reset", "earliest"),
                    new StringDeserializer(), new StringDeserializer())) {
                consumer.subscribe(List.of("presence.pings.v1"));
                long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (records.size() < stats.positionsSent.get() && System.nanoTime() < end) {
                    consumer.poll(Duration.ofMillis(200)).forEach(records::add);
                }
            }
            assertThat(records).hasSize((int) stats.positionsSent.get());
            assertThat(records.stream().map(ConsumerRecord::key).collect(Collectors.toSet())).hasSize(6);
            for (ConsumerRecord<String, String> r : records) {
                JsonNode n = JSON.readTree(r.value());
                assertThat(n.get("playerId").stringValue()).isEqualTo(r.key());
                assertThat(n.get("h3").stringValue()).isEqualTo("891e1928ecfffff");
                assertThat(n.get("sanctionVersion").intValue()).isZero();
                assertThat(n.get("mockFlag").booleanValue()).isFalse();
                var trace = r.headers().lastHeader("traceparent");
                assertThat(trace).as("traceparent header, as the gateway writes").isNotNull();
                assertThat(new String(trace.value())).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
            }
            // one trace per bot connection, a new span per position
            Map<String, Set<String>> traces = records.stream().collect(Collectors.groupingBy(ConsumerRecord::key,
                    Collectors.mapping(r -> new String(r.headers().lastHeader("traceparent").value()).substring(3, 35),
                            Collectors.toSet())));
            assertThat(traces.values()).allSatisfy(ids -> assertThat(ids).hasSize(1));
            assertThat(records.stream().map(r -> new String(r.headers().lastHeader("traceparent").value())).distinct().count())
                    .isEqualTo(records.size());
            Map<String, String> teamOf = records.stream().collect(Collectors.toMap(ConsumerRecord::key,
                    r -> JSON.readTree(r.value()).get("team").stringValue(), (a, b) -> a));
            assertThat(teamOf).containsEntry("bot_0001", "RED").containsEntry("bot_0002", "BLUE").containsEntry("bot_0003", "GREEN");
            assertThat(Set.copyOf(teamOf.values())).containsExactlyInAnyOrder("RED", "BLUE", "GREEN");
        }
    }
}
