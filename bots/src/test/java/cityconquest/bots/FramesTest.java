package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FramesTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Path SCHEMAS = Path.of("..", "contracts", "schemas");
    static final Frames.Fix FIX = new Frames.Fix(7, new LatLon(45.7537212345, 21.2257098765), 8.54, 4.23, 12, false,
            Instant.parse("2026-11-21T10:00:00.250Z"));

    static List<String> required(String schema) throws Exception {
        List<String> out = new ArrayList<>();
        JSON.readTree(Files.readString(SCHEMAS.resolve(schema))).get("required").forEach(n -> out.add(n.stringValue()));
        return out;
    }

    static List<String> fields(String json) {
        return JSON.readTree(json).propertyNames().stream().toList();
    }

    @Test
    void framesCarryEveryRequiredFieldOfTheirSchema() throws Exception {
        assertThat(fields(Frames.hello("bot_0001"))).containsAll(required("PlayHello.schema.json"));
        assertThat(fields(Frames.position(FIX))).containsAll(required("PlayPosition.schema.json"));
        assertThat(fields(Frames.ping("bot_0001", "RED", "s1", "891e1928ecfffff", FIX)))
                .containsAll(required("PlayerPosition.schema.json"));
    }

    @Test
    void thePositionFrameHasNoCellAndRoundedNumbers() {
        JsonNode n = JSON.readTree(Frames.position(FIX));
        assertThat(n.get("type").stringValue()).isEqualTo("position");
        assertThat(n.has("h3")).isFalse();
        assertThat(n.get("lat").doubleValue()).isEqualTo(45.753721);
        assertThat(n.get("accuracyM").doubleValue()).isEqualTo(8.5);
        assertThat(n.get("speedKmh").doubleValue()).isEqualTo(4.2);
        assertThat(n.get("deviceSeq").longValue()).isEqualTo(7);
        assertThat(n.get("deviceTs").stringValue()).isEqualTo("2026-11-21T10:00:00.250Z");
    }

    @Test
    void readsTheTypeOfServerFrames() {
        assertThat(Frames.type("{\"type\":\"welcome\",\"playerId\":\"p\"}")).isEqualTo("welcome");
        assertThat(Frames.type("{\"type\":3}")).isNull();
        assertThat(Frames.type("nope")).isNull();
    }

    @Test
    void parsesOptions() {
        SwarmOptions o = SwarmOptions.parse(new String[] {"--bots", "3", "--sink", "kafka", "--scenario", "walk",
                "--team", "all", "--interval-ms", "500", "--duration-s", "0", "--prefix", "cheat"}, Map.of("KAFKA_BOOTSTRAP", "k:9092"));
        assertThat(o.bots()).isEqualTo(3);
        assertThat(o.sink()).isEqualTo(SwarmOptions.Sink.KAFKA);
        assertThat(o.scenario()).isEqualTo(SwarmOptions.Scenario.WALK);
        assertThat(o.kafka()).isEqualTo("k:9092");
        assertThat(o.interval()).isEqualTo(Duration.ofMillis(500));
        assertThat(o.duration()).isZero();
        assertThat(List.of(o.team(1), o.team(2), o.team(3), o.team(4))).containsExactly("RED", "BLUE", "GREEN", "RED");
        assertThat(o.playerId(12)).isEqualTo("cheat_0012");

        SwarmOptions d = SwarmOptions.parse(new String[0], Map.of());
        assertThat(d.bots()).isEqualTo(50);
        assertThat(d.wsUrl().toString()).isEqualTo("ws://127.0.0.1:8082/play");
        assertThat(d.team(7)).isEqualTo("BLUE");

        assertThatThrownBy(() -> SwarmOptions.parse(new String[] {"--team", "PINK"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SwarmOptions.parse(new String[] {"--bots"}, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
