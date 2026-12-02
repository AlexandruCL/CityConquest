package cityconquest.fairplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DetectorTopologyTest {
    static final JsonMapper JSON = JsonMapper.builder().build();

    TopologyTestDriver driver;
    TestInputTopic<String, String> pings;
    TestOutputTopic<String, String> signals, dlt;

    @BeforeEach
    void start() {
        Properties p = new Properties();
        p.put(StreamsConfig.APPLICATION_ID_CONFIG, DetectorTopology.APPLICATION_ID);
        p.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "unused:9092");
        driver = new TopologyTestDriver(DetectorTopology.build(new Detector(Detector.Rules.DEFAULT, Zones.timisoara())), p);
        pings = driver.createInputTopic(DetectorTopology.PINGS_TOPIC, new StringSerializer(), new StringSerializer());
        signals = driver.createOutputTopic(DetectorTopology.SIGNALS_TOPIC, new StringDeserializer(), new StringDeserializer());
        dlt = driver.createOutputTopic(DetectorTopology.DLT_TOPIC, new StringDeserializer(), new StringDeserializer());
    }

    @AfterEach
    void stop() {
        driver.close();
    }

    static String ping(String player, long seq, double lat, double lon, boolean mock, String serverTs) {
        return "{\"type\":\"PlayerPosition\",\"playerId\":\"" + player + "\",\"deviceSeq\":" + seq + ",\"h3\":\"891e1928ecfffff\","
                + "\"lat\":" + lat + ",\"lon\":" + lon + ",\"accuracyM\":4,\"speedKmh\":0,\"steps\":0,\"mockFlag\":" + mock
                + ",\"deviceTs\":\"" + serverTs + "\",\"serverTs\":\"" + serverTs + "\"}";
    }

    @Test
    void theContractsSamplePositionIsRead() throws Exception {
        String sample = Files.readString(Path.of("..", "contracts", "fixtures", "presence.pings.v1", "pl_0417__position-blue.json"));
        pings.pipeInput("pl_0417", sample);
        assertThat(dlt.isEmpty()).isTrue();
        KeyValueStore<String, PlayerWindow> store = driver.getKeyValueStore(DetectorTopology.STORE);
        assertThat(store.get("pl_0417").seen).isTrue();
    }

    @Test
    void aTeleportWithTheMockFlagBecomesSuspicionRaisedAsW4ReadsIt() throws Exception {
        pings.pipeInput("pl_7", ping("pl_7", 1, 45.81, 21.30, true, "2026-12-09T03:00:00.000Z"));
        pings.pipeInput("pl_7", ping("pl_7", 2, 45.86, 21.30, true, "2026-12-09T03:00:02.000Z"));
        pings.pipeInput("pl_7", ping("pl_7", 3, 45.81, 21.30, true, "2026-12-09T03:00:04.000Z"));
        var out = signals.readKeyValuesToList();
        assertThat(out).hasSize(2);
        assertThat(out.getLast().key).isEqualTo("pl_7");
        JsonNode n = JSON.readTree(out.getLast().value);
        // the fields of IMPLEMENTATION_PLAN.md §8 and contracts/fixtures/fairplay.signals.v1
        JsonNode fixture = JSON.readTree(Files.readString(Path.of("..", "contracts", "fixtures", "fairplay.signals.v1",
                "pl_0417__suspicion-case_0193c8a1.json")));
        fixture.propertyNames().forEach(f -> assertThat(n.has(f)).as(f).isTrue());
        assertThat(n.get("type").stringValue()).isEqualTo("SuspicionRaised");
        assertThat(n.get("caseId").stringValue()).isEqualTo("case_20261209_pl_7");
        assertThat(n.get("ruleHits").toString()).isEqualTo("[\"TELEPORT\",\"MOCK_FLAG\"]");
        assertThat(n.get("modelScore").doubleValue()).isEqualTo(0.94);
        assertThat(n.get("day").stringValue()).isEqualTo("2026-12-09");
        assertThat(n.get("occurredAt").stringValue()).isEqualTo("2026-12-09T03:00:04Z");
        assertThat(n.get("features").get("maxJumpM").doubleValue()).isGreaterThan(5000);
        assertThat(n.get("aggregateVersion").longValue()).isGreaterThan(JSON.readTree(out.getFirst().value).get("aggregateVersion").longValue());
        assertThat(n.has("zone")).isFalse();
    }

    @Test
    void aRecordItCannotReadGoesToTheDeadLetterTopic() {
        pings.pipeInput("pl_8", "{\"type\":\"PlayerPosition\",\"playerId\":\"pl_8\"}");
        pings.pipeInput("pl_9", "not json");
        var dead = dlt.readRecordsToList();
        assertThat(dead).hasSize(2);
        assertThat(new String(dead.getFirst().headers().lastHeader("kafka_dlt-exception-message").value(), StandardCharsets.UTF_8))
                .isEqualTo("lat must be a number");
        assertThat(new String(dead.getFirst().headers().lastHeader("kafka_dlt-original-topic").value(), StandardCharsets.UTF_8))
                .isEqualTo(DetectorTopology.PINGS_TOPIC);
        assertThat(signals.isEmpty()).isTrue();
    }

    @Test
    void anIdlePlayerWithoutACaseIsDeletedOnStreamTime() {
        pings.pipeInput("pl_a", ping("pl_a", 1, 45.81, 21.30, false, "2026-12-09T03:00:00.000Z"));
        // another player moves stream time on by 40 minutes; the punctuator runs every 5
        for (int m = 1; m <= 40; m++) {
            pings.pipeInput("pl_b", ping("pl_b", m, 45.81, 21.30, false, String.format("2026-12-09T03:%02d:00.000Z", m)));
        }
        KeyValueStore<String, PlayerWindow> store = driver.getKeyValueStore(DetectorTopology.STORE);
        assertThat(store.get("pl_a")).isNull();
        assertThat(store.get("pl_b")).isNotNull();
    }
}
