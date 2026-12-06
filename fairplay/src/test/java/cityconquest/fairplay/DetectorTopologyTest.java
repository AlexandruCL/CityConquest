package cityconquest.fairplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    TestInputTopic<String, String> pings, proposals;
    TestOutputTopic<String, String> signals, dlt;
    final Detector detector = new Detector(Detector.Rules.DEFAULT, Zones.timisoara());
    final List<Long> slept = new ArrayList<>();
    final Map<String, Integer> failures = new HashMap<>();

    @BeforeEach
    void start() {
        Properties p = new Properties();
        p.put(StreamsConfig.APPLICATION_ID_CONFIG, DetectorTopology.APPLICATION_ID);
        p.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "unused:9092");
        // pl_poison always fails, pl_flaky twice: a stand-in for a failure that is not the record's content (H14)
        DetectorTopology.Step step = (w, pos) -> {
            int n = failures.merge(pos.playerId(), 1, Integer::sum);
            if (pos.playerId().equals("pl_poison") || pos.playerId().equals("pl_flaky") && n <= 2) {
                throw new IllegalStateException("boom " + n);
            }
            return detector.accept(w, pos);
        };
        driver = new TopologyTestDriver(DetectorTopology.build(detector, step, new Backoff(slept::add),
                RuleOverrides.parse("")), p);
        proposals = driver.createInputTopic(DetectorTopology.PROPOSALS_TOPIC, new StringSerializer(), new StringSerializer());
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

    @Test
    void aRecordThatKeepsFailingIsRetriedAfter1And2And4SecondsThenDeadLetteredAndTheNextOneFlows() {
        pings.pipeInput("pl_poison", ping("pl_poison", 1, 45.81, 21.30, true, "2026-12-09T03:00:00.000Z"));
        assertThat(slept).containsExactly(1000L, 2000L, 4000L);
        var dead = dlt.readRecordsToList();
        assertThat(dead).hasSize(1);
        assertThat(new String(dead.getFirst().headers().lastHeader("kafka_dlt-exception-message").value(), StandardCharsets.UTF_8))
                .contains("failed after retries").contains("boom 4");
        // the next records still go through, and a flaky one passes on its third try
        pings.pipeInput("pl_flaky", ping("pl_flaky", 1, 45.81, 21.30, true, "2026-12-09T03:00:00.000Z"));
        pings.pipeInput("pl_flaky", ping("pl_flaky", 2, 45.86, 21.30, true, "2026-12-09T03:00:02.000Z"));
        assertThat(signals.readValuesToList()).hasSize(1);
        assertThat(dlt.isEmpty()).isTrue();
        // the failed tries left nothing in the window: the first position counted once
        assertThat(driver.<String, PlayerWindow>getKeyValueStore(DetectorTopology.STORE).get("pl_flaky").minutes.getFirst().positions)
                .isEqualTo(2);
    }

    @Test
    void aDeviceClockFiveMinutesOffChangesNothing() {
        // H13: two players walk the same way; one phone's clock is 5 minutes ahead, the other's 5 behind
        for (int i = 0; i < 60; i++) {
            String server = java.time.Instant.parse("2026-12-09T03:00:00Z").plusSeconds(2L * i).toString();
            for (var who : List.of(Map.entry("pl_ahead", 300), Map.entry("pl_behind", -300))) {
                String device = java.time.Instant.parse(server).plusSeconds(who.getValue()).toString();
                pings.pipeInput(who.getKey(), ping(who.getKey(), i + 1, 45.81 + i * 0.00003, 21.30, false, server)
                        .replace("\"deviceTs\":\"" + server + "\"", "\"deviceTs\":\"" + device + "\""));
            }
        }
        var store = driver.<String, PlayerWindow>getKeyValueStore(DetectorTopology.STORE);
        assertThat(detector.features(store.get("pl_ahead"))).isEqualTo(detector.features(store.get("pl_behind")));
        assertThat(detector.features(store.get("pl_ahead")).maxSpeedKmh()).isBetween(5.0, 7.0);
        assertThat(signals.isEmpty()).isTrue();
    }

    @Test
    void anAppliedDetectorRuleProposalChangesTheRuleInItsZone() {
        proposals.pipeInput("prop_1", "{\"type\":\"ProposalApplied\",\"proposalId\":\"prop_1\",\"proposalType\":\"DETECTOR_RULE\","
                + "\"status\":\"APPLIED\",\"ledgerTs\":\"2026-12-10T08:00:00Z\",\"outcome\":{\"rule\":\"TELEPORT\","
                + "\"parameter\":\"accuracyGateM\",\"newValue\":30,\"zone\":\"old_town\"}}");
        proposals.pipeInput("prop_2", "{\"type\":\"ProposalCreated\",\"proposalId\":\"prop_2\",\"proposalType\":\"DETECTOR_RULE\","
                + "\"rule\":\"SPEED\",\"parameter\":\"speedKmh\",\"newValue\":99}"); // not applied: no effect
        assertThat(detector.overrides().snapshot()).isEqualTo(Map.of("old_town", Map.of("accuracyGateM", 30.0)));
        // in the old town a 1.2 km jump between fixes of 35 m accuracy is GPS noise now (gate 30 m), not a teleport
        pings.pipeInput("pl_ot", ping("pl_ot", 1, 45.7540, 21.2165, false, "2026-12-10T09:00:00.000Z").replace("\"accuracyM\":4", "\"accuracyM\":35"));
        pings.pipeInput("pl_ot", ping("pl_ot", 2, 45.7540, 21.2315, false, "2026-12-10T09:00:02.000Z").replace("\"accuracyM\":4", "\"accuracyM\":35"));
        assertThat(signals.isEmpty()).isTrue();
        // outside the old town the gate stays 40 m and the same jump is a teleport
        pings.pipeInput("pl_out", ping("pl_out", 1, 45.81, 21.30, false, "2026-12-10T09:00:00.000Z").replace("\"accuracyM\":4", "\"accuracyM\":35"));
        pings.pipeInput("pl_out", ping("pl_out", 2, 45.8208, 21.30, false, "2026-12-10T09:00:02.000Z").replace("\"accuracyM\":4", "\"accuracyM\":35"));
        assertThat(signals.readValuesToList()).hasSize(1);
    }

    static String ping(String player, long seq, double lat, boolean mock, String h3, String serverTs) {
        return ping(player, seq, lat, 21.30, mock, serverTs).replace("891e1928ecfffff", h3);
    }

    static String cell(long seq) {
        return String.format("891e1928%07x", seq);
    }

    @Test
    void caseCarriesTheHexesOfItsEvidence() {
        pings.pipeInput("pl_h", ping("pl_h", 1, 45.81, false, cell(1), "2026-12-09T03:00:00.000Z"));
        pings.pipeInput("pl_h", ping("pl_h", 2, 45.86, false, cell(2), "2026-12-09T03:00:02.000Z"));
        JsonNode teleport = JSON.readTree(signals.readValue());
        assertThat(teleport.get("hexes").toString()).isEqualTo("[\"" + cell(2) + "\",\"" + cell(1) + "\"]");

        for (int seq = 3; seq <= 5; seq++) { // three mock positions add MOCK_FLAG; the third one is new evidence
            pings.pipeInput("pl_h", ping("pl_h", seq, seq % 2 == 0 ? 45.86 : 45.81, true, cell(seq % 2 == 0 ? 2 : 1),
                    java.time.Instant.parse("2026-12-09T03:00:00Z").plusSeconds(2L * seq).toString()));
        }
        JsonNode both = JSON.readTree(signals.readValuesToList().getLast());
        assertThat(both.get("ruleHits").toString()).contains("MOCK_FLAG");
        // distinct cells, the most recent evidence first
        assertThat(both.get("hexes").toString()).isEqualTo("[\"" + cell(1) + "\",\"" + cell(2) + "\"]");
    }

    @Test
    void hexesAreCappedAtThirty() {
        for (int seq = 1; seq <= 43; seq++) { // a teleport on every ping, each in its own cell; mock from 41 on
            String at = java.time.Instant.parse("2026-12-09T03:00:00Z").plusSeconds(2L * seq).toString();
            pings.pipeInput("pl_cap", ping("pl_cap", seq, seq % 2 == 0 ? 45.86 : 45.81, seq > 40, cell(seq), at));
        }
        JsonNode last = JSON.readTree(signals.readValuesToList().getLast());
        assertThat(last.get("ruleHits").toString()).contains("MOCK_FLAG");
        List<String> hexes = new ArrayList<>();
        last.get("hexes").forEach(h -> hexes.add(h.stringValue()));
        List<String> expected = new ArrayList<>();
        for (int seq = 43; seq > 13; seq--) expected.add(cell(seq));
        assertThat(hexes).hasSize(30).isEqualTo(expected);
    }

    @Test
    void suspicionRaisedCarriesTheTraceOfThePing() {
        var in = new org.apache.kafka.common.header.internals.RecordHeaders();
        String parent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        in.add("traceparent", parent.getBytes(StandardCharsets.UTF_8));
        pings.pipeInput(new org.apache.kafka.streams.test.TestRecord<>("pl_tr", ping("pl_tr", 1, 45.81, 21.30, false, "2026-12-09T03:00:00.000Z"), in));
        pings.pipeInput(new org.apache.kafka.streams.test.TestRecord<>("pl_tr", ping("pl_tr", 2, 45.86, 21.30, false, "2026-12-09T03:00:02.000Z"), in));
        var out = signals.readRecord();
        String trace = new String(out.headers().lastHeader("traceparent").value(), StandardCharsets.UTF_8);
        assertThat(trace).startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-").doesNotContain("00f067aa0ba902b7").hasSize(55);
    }
}
