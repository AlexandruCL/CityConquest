package cityconquest.fairplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The Week 1 spike: the windowed speed feature on TopologyTestDriver, 30-minute windows as in the Week 2 plan. */
class SpeedFeatureTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String OUT = "fairplay.features.spike";
    static final Instant T0 = Instant.parse("2026-11-16T10:00:00Z"); // a window start
    static final double LAT = 45.75372, LON = 21.22571;
    static final double M_PER_DEG = 111_195.0;

    TopologyTestDriver driver;
    TestInputTopic<String, String> pings;
    TestOutputTopic<String, String> features;

    @BeforeEach
    void start() {
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "cc-fairplay-spike");
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "unused:9092");
        driver = new TopologyTestDriver(SpeedFeature.build(OUT, Duration.ofMinutes(30), Duration.ofMinutes(1)), props);
        pings = driver.createInputTopic(SpeedFeature.PINGS_TOPIC, new StringSerializer(), new StringSerializer());
        features = driver.createOutputTopic(OUT, new StringDeserializer(), new StringDeserializer());
    }

    @AfterEach
    void stop() {
        driver.close();
    }

    /** A PlayerPosition as the gateway writes it; only lat, lon and serverTs matter here. */
    void ping(String player, double northM, Instant serverTs) {
        String v = """
                {"type":"PlayerPosition","playerId":"%s","deviceSeq":1,"h3":"891e1928ecfffff","lat":%s,"lon":%s,
                 "accuracyM":8,"speedKmh":4,"steps":0,"mockFlag":false,"deviceTs":"%s","serverTs":"%s"}"""
                .formatted(player, LAT + northM / M_PER_DEG, LON, serverTs, serverTs);
        pings.pipeInput(player, v, serverTs);
    }

    /** The latest output per player and window start. */
    Map<String, JsonNode> latest() {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        for (var kv : features.readKeyValuesToList()) {
            JsonNode n = JSON.readTree(kv.value);
            assertThat(n.get("playerId").stringValue()).isEqualTo(kv.key);
            out.put(kv.key + "@" + n.get("windowStart").stringValue(), n);
        }
        return out;
    }

    @Test
    void aWalkerAtFiveKmhStaysNearFiveKmh() {
        // 5 km/h is 2.78 m every 2 s
        for (int i = 0; i < 30; i++) ping("pl_walk", i * 2.78, T0.plusSeconds(2L * i));
        JsonNode w = latest().get("pl_walk@" + T0);
        assertThat(w.get("positions").longValue()).isEqualTo(30);
        assertThat(w.get("maxSpeedKmh").doubleValue()).isBetween(4.8, 5.2);
        assertThat(w.get("windowEnd").stringValue()).isEqualTo(T0.plus(Duration.ofMinutes(30)).toString());
    }

    @Test
    void aTeleportShowsAsAnAbsurdSpeed() {
        for (int i = 0; i < 5; i++) ping("pl_tele", i * 2.78, T0.plusSeconds(2L * i));
        ping("pl_tele", 2_000, T0.plusSeconds(10)); // about 2 km in 2 s
        assertThat(latest().get("pl_tele@" + T0).get("maxSpeedKmh").doubleValue()).isGreaterThan(3_000);
    }

    @Test
    void playersAndWindowsAreKeptApart() {
        ping("pl_a", 0, T0);
        ping("pl_b", 0, T0.plusSeconds(1));
        ping("pl_a", 2_000, T0.plusSeconds(2)); // a's teleport
        ping("pl_b", 2.78, T0.plusSeconds(3));
        ping("pl_a", 0, T0.plus(Duration.ofMinutes(31)));
        ping("pl_a", 2.78, T0.plus(Duration.ofMinutes(31)).plusSeconds(2));
        Map<String, JsonNode> w = latest();
        assertThat(w.get("pl_a@" + T0).get("maxSpeedKmh").doubleValue()).isGreaterThan(3_000);
        assertThat(w.get("pl_b@" + T0).get("maxSpeedKmh").doubleValue()).isBetween(4.8, 5.2);
        Instant next = T0.plus(Duration.ofMinutes(30));
        assertThat(w.get("pl_a@" + next).get("maxSpeedKmh").doubleValue()).isBetween(4.8, 5.2);
    }

    @Test
    void aJumpAcrossAWindowBorderIsMissed() {
        // spike finding: tumbling windows start empty, so the jump between the two windows is not measured.
        // Week 2 uses hopping windows or keeps the last position per player outside the window.
        ping("pl_edge", 0, T0.plus(Duration.ofMinutes(30)).minusSeconds(1));
        ping("pl_edge", 2_000, T0.plus(Duration.ofMinutes(30)).plusSeconds(1));
        Map<String, JsonNode> w = latest();
        assertThat(w.values()).allSatisfy(n -> assertThat(n.get("maxSpeedKmh").doubleValue()).isZero());
    }

    @Test
    void aLatePositionCountsButGivesNoSpeed() {
        ping("pl_late", 0, T0.plusSeconds(10));
        ping("pl_late", 2_000, T0.plusSeconds(5)); // arrives after, happened before
        ping("pl_late", 2.78, T0.plusSeconds(12));
        JsonNode w = latest().get("pl_late@" + T0);
        assertThat(w.get("positions").longValue()).isEqualTo(3);
        assertThat(w.get("maxSpeedKmh").doubleValue()).isBetween(4.8, 5.2);
    }

    @Test
    void aRecordThatDoesNotParseIsSkipped() {
        pings.pipeInput("pl_bad", "not json", T0);
        pings.pipeInput("pl_bad", "{\"lat\":45.7}", T0);
        ping("pl_bad", 0, T0.plusSeconds(1));
        assertThat(latest().get("pl_bad@" + T0).get("positions").longValue()).isEqualTo(1);
    }

    @Test
    void eventTimeIsTheServerTimestamp() {
        // the record timestamp says 11:00, serverTs says 10:00: the window follows serverTs
        String v = """
                {"playerId":"pl_ts","lat":45.75,"lon":21.22,"serverTs":"%s"}""".formatted(T0.plusSeconds(5));
        pings.pipeInput("pl_ts", v, T0.plus(Duration.ofHours(1)));
        assertThat(latest()).containsKey("pl_ts@" + T0);
    }
}
