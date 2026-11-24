package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PlayFramesTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Path SCHEMAS = Path.of("..", "contracts", "schemas");
    static final String POSITION = """
            {"type":"position","deviceSeq":1,"lat":45.75372,"lon":21.22571,"accuracyM":8.5,"speedKmh":4.2,
             "steps":0,"mockFlag":false,"deviceTs":"2026-11-16T10:00:00.000Z"}""";

    final PlayFrames frames = new PlayFrames();

    static List<String> required(String schema) throws Exception {
        List<String> out = new ArrayList<>();
        JSON.readTree(Files.readString(SCHEMAS.resolve(schema))).get("required").forEach(n -> out.add(n.stringValue()));
        return out;
    }

    static List<String> fields(String json) {
        return JSON.readTree(json).propertyNames().stream().toList();
    }

    String withField(String field, String value) {
        var n = frames.parse(POSITION);
        if (value == null) n.remove(field);
        else n.set(field, JSON.readTree(value));
        return n.toString();
    }

    @Test
    void readsTheSchemaExamples() throws Exception {
        for (String schema : List.of("PlayHello.schema.json", "PlayPosition.schema.json")) {
            JsonNode example = JSON.readTree(Files.readString(SCHEMAS.resolve(schema))).get("examples").get(0);
            var frame = frames.parse(example.toString());
            if (schema.startsWith("PlayHello")) assertThat(frames.hello(frame).playerId()).isEqualTo("pl_0417");
            else assertThat(frames.position(frame).deviceSeq()).isEqualTo(1);
        }
    }

    @Test
    void writesEveryRequiredFieldOfTheSchemas() throws Exception {
        var p = frames.position(frames.parse(POSITION));
        String ping = frames.ping(new PlayFrames.Ping("pl_0417", "pl_0417-s1", "891e1928ecfffff", "891e1928ecfffff",
                null, "BLUE", 0L, Instant.parse("2026-11-16T10:00:00.150Z"), p));
        assertThat(fields(ping)).containsAll(required("PlayerPosition.schema.json"));
        assertThat(fields(frames.welcome("pl_0417", 0, "s"))).containsAll(required("PlayWelcome.schema.json"));
        assertThat(fields(frames.stubHexProgress("891e1928ecfffff", "BLUE"))).containsAll(required("PlayHexProgress.schema.json"));
    }

    @Test
    void thePingCarriesTheGatewaysCellTimeAndTeam() {
        var p = frames.position(frames.parse(POSITION));
        JsonNode n = JSON.readTree(frames.ping(new PlayFrames.Ping("pl_0417", "pl_0417-s1", "891e1928ecfffff",
                "891e1928ed7ffff", 12.345, "BLUE", 2L, Instant.parse("2026-11-16T10:00:00.150Z"), p)));
        assertThat(n.get("type").stringValue()).isEqualTo("PlayerPosition");
        assertThat(n.get("h3").stringValue()).isEqualTo("891e1928ecfffff");
        assertThat(n.get("rawH3").stringValue()).isEqualTo("891e1928ed7ffff");
        assertThat(n.get("serverTs").stringValue()).isEqualTo("2026-11-16T10:00:00.150Z");
        assertThat(n.get("deviceTs").stringValue()).isEqualTo("2026-11-16T10:00:00Z");
        assertThat(n.get("distanceM").doubleValue()).isEqualTo(12.3);
        assertThat(n.get("team").stringValue()).isEqualTo("BLUE");
        assertThat(n.get("sanctionVersion").longValue()).isEqualTo(2);
    }

    @Test
    void anUnknownTeamAndTheFirstDistanceAreLeftOut() {
        var p = frames.position(frames.parse(POSITION));
        JsonNode n = JSON.readTree(frames.ping(new PlayFrames.Ping("pl_0417", "s", "891e1928ecfffff", "891e1928ecfffff",
                null, null, null, Instant.parse("2026-11-16T10:00:00.150Z"), p)));
        assertThat(n.has("team")).isFalse();
        assertThat(n.has("sanctionVersion")).isFalse();
        assertThat(n.has("distanceM")).isFalse();
    }

    @Test
    void theStubFrameShowsThePlayerAndNoProgress() {
        JsonNode n = JSON.readTree(frames.stubHexProgress("891e1928ecfffff", "GREEN"));
        assertThat(n.get("owner").isNull()).isTrue();
        assertThat(n.get("presence").get("GREEN").intValue()).isEqualTo(1);
        assertThat(n.get("presence").get("RED").intValue()).isZero();
        assertThat(n.get("progress").get("GREEN").intValue()).isZero();
    }

    @Test
    void refusesWhatIsNotAnObjectWithAType() {
        assertThatThrownBy(() -> frames.parse("nope")).hasMessage("not JSON");
        assertThatThrownBy(() -> frames.parse("[1]")).hasMessage("not a JSON object");
        assertThatThrownBy(() -> frames.parse("{\"type\":3}")).hasMessage("missing type");
    }

    @Test
    void refusesABadHello() {
        assertThatThrownBy(() -> frames.hello(frames.parse("{\"type\":\"hello\",\"lastDeviceSeq\":0}")))
                .hasMessageStartingWith("hello: playerId");
        assertThatThrownBy(() -> frames.hello(frames.parse("{\"type\":\"hello\",\"playerId\":\"a b\",\"lastDeviceSeq\":0}")))
                .hasMessageStartingWith("hello: playerId");
        assertThatThrownBy(() -> frames.hello(frames.parse("{\"type\":\"hello\",\"playerId\":\"p\",\"lastDeviceSeq\":-1}")))
                .hasMessage("hello: lastDeviceSeq must be an integer of at least 0");
    }

    @Test
    void refusesABadPosition() {
        assertThatThrownBy(() -> frames.position(frames.parse(withField("lat", null)))).hasMessage("position: lat must be a number");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("lat", "91")))).hasMessage("position: lat out of range");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("lon", "\"21\"")))).hasMessage("position: lon must be a number");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("deviceSeq", "1.5"))))
                .hasMessage("position: deviceSeq must be an integer of at least 0");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("speedKmh", "-1")))).hasMessage("position: speedKmh below 0");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("mockFlag", "\"no\""))))
                .hasMessage("position: mockFlag must be a boolean");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("deviceTs", "\"2026-11-16T10:00:00+02:00\""))))
                .hasMessage("position: deviceTs must be a date-time ending in Z");
        assertThatThrownBy(() -> frames.position(frames.parse(withField("deviceTs", "\"yesterdayZ\""))))
                .hasMessage("position: deviceTs must be a date-time ending in Z");
    }

    @Test
    void extraFieldsAreAllowed() {
        assertThat(frames.position(frames.parse(withField("heading", "90"))).lat()).isEqualTo(45.75372);
    }
}
