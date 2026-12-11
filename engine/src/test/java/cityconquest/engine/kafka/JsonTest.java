package cityconquest.engine.kafka;

import static cityconquest.engine.Team.BLUE;
import static cityconquest.engine.Team.RED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import cityconquest.engine.Team;
import cityconquest.engine.hex.Capture;
import cityconquest.engine.hex.Contributor;
import cityconquest.engine.hex.HexManager;
import cityconquest.engine.hex.HexOutbound;
import cityconquest.engine.hex.HexSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class JsonTest {
    final Json json = new Json();
    final JsonMapper mapper = JsonMapper.builder().build();
    static final Path CONTRACTS = Path.of("..", "contracts");

    @Test
    void readsAPingWithTheFieldsTheEngineNeeds() {
        String ping = """
                {"playerId":"pl_0417","team":"BLUE","sanctionVersion":2,"h3":"891e1928ecfffff","deviceSeq":7,
                 "lat":45.75372,"lon":21.22571,"extra":"ignored"}""";
        assertThat(json.ping(ping)).isEqualTo(new HexManager.Ping("pl_0417", "891e1928ecfffff", BLUE, 2L, 7L, null));
        // the design's sample frame (§3.5) has no team: the engine takes it from PlayerJoined
        String design = """
                { "type": "PlayerPosition", "playerId": "pl_0417", "deviceSeq": 88213,
                  "h3": "891e1928ecfffff", "lat": 45.75372, "lon": 21.22571,
                  "accuracyM": 8.5, "speedKmh": 4.2, "steps": 6, "mockFlag": false,
                  "deviceTs": "2026-12-09T18:02:11.240Z", "serverTs": "2026-12-09T18:02:11.390Z" }""";
        assertThat(json.ping(design)).isEqualTo(new HexManager.Ping("pl_0417", "891e1928ecfffff", null, null, 88213L, 4.2));
    }

    @Test
    void readsThePlayerEventsTheEngineUsesAndSkipsTheRest() {
        assertThat(json.event("{\"type\":\"PlayerJoined\",\"aggregateId\":\"pl_1\",\"teamId\":\"GREEN\"}"))
                .contains(new HexManager.PlayerJoined("pl_1", Team.GREEN));
        assertThat(json.event("{\"type\":\"PlayerJoined\",\"playerId\":\"pl_2\",\"team\":\"RED\"}"))
                .contains(new HexManager.PlayerJoined("pl_2", RED));
        assertThat(json.event("{\"type\":\"PlayerSanctioned\",\"playerId\":\"pl_1\",\"sanctionVersion\":3}"))
                .contains(new HexManager.PlayerSanctioned("pl_1", 3));
        assertThat(json.event("{\"type\":\"TeamPointsAwarded\",\"teamId\":\"RED\",\"points\":4}")).isEmpty();
        assertThatThrownBy(() -> json.event("{\"type\":\"PlayerJoined\",\"playerId\":\"pl_1\",\"teamId\":\"PINK\"}"))
                .isInstanceOf(Json.InvalidRecord.class);
        assertThatThrownBy(() -> json.event("{\"type\":\"PlayerSanctioned\",\"playerId\":\"pl_1\"}"))
                .isInstanceOf(Json.InvalidRecord.class);
        assertThatThrownBy(() -> json.event("{\"aggregateId\":\"x\"}")).isInstanceOf(Json.InvalidRecord.class);
    }

    @Test
    void readsTheLedgerEventFixtures() throws Exception {
        try (var files = Files.list(CONTRACTS.resolve("fixtures/game.events.v1"))) {
            // the player fixtures (W1 Weeks 2 and 4), the holds, and the accepted, rejected and reverted captures are
            // the ledger events the engine uses; it skips the rest
            Map<String, HexManager.Command> used = Map.of(
                    "pl_0417__player-joined.json", new HexManager.PlayerJoined("pl_0417", BLUE),
                    "pl_0417__player-sanctioned.json", new HexManager.PlayerSanctioned("pl_0417", 1,
                            Instant.parse("2026-12-11T09:00:00Z")),
                    "pl_0555__player-deleted.json", new HexManager.PlayerDeleted("pl_0555", 1),
                    "pl_1102__capture-hold-applied.json", new HexManager.CaptureHold("pl_1102",
                            "prop_a2f4c8e6-1b3d-4a57-9c80-4e6f2b8d0a13", Instant.parse("2026-12-09T18:20:00Z")),
                    "pl_1102__capture-hold-released.json", new HexManager.CaptureHoldReleased("pl_1102",
                            "prop_a2f4c8e6-1b3d-4a57-9c80-4e6f2b8d0a13"),
                    "861ec2a17ffffff__hex-captured.json",
                    new HexManager.HexCaptured("891ec2a1d23ffff", 1, "cap-891ec2a1d23ffff-000001"),
                    "861ec2a17ffffff__capture-rejected.json",
                    new HexManager.CaptureRejected("891ec2a1d23ffff", "cap-891ec2a1d23ffff-000002", 1),
                    "861ec2a17ffffff__capture-rejected-sanctioned.json",
                    new HexManager.CaptureRejected("891ec2a1d23ffff", "cap-891ec2a1d23ffff-1-RED", 2),
                    "861ec2a1fffffff__capture-reverted.json",
                    new HexManager.CaptureReverted("891ec2a1d23ffff", "cap-891ec2a1d23ffff-0-BLUE"));
            for (Path f : files.toList()) {
                var event = json.event(Files.readString(f));
                HexManager.Command expected = used.get(f.getFileName().toString());
                if (expected == null) assertThat(event).as(f.toString()).isEmpty();
                else assertThat(event).as(f.toString()).contains(expected);
            }
        }
    }

    @Test
    void readsSuspensionsHoldsAndDeletes() {
        // WARN and SHADOW_FLAG only raise the version; a suspension also bars the player until endsAt
        assertThat(json.event("""
                {"type":"PlayerSanctioned","playerId":"pl_1","sanctionVersion":2,"level":"WARN","endsAt":null}"""))
                .contains(new HexManager.PlayerSanctioned("pl_1", 2, null));
        assertThat(json.event("""
                {"type":"PlayerSanctioned","playerId":"pl_1","sanctionVersion":3,"level":"SUSPEND_7D",
                 "endsAt":"2026-12-18T10:00:00.000Z"}"""))
                .contains(new HexManager.PlayerSanctioned("pl_1", 3, Instant.parse("2026-12-18T10:00:00Z")));
        assertThatThrownBy(() -> json.event("""
                {"type":"PlayerSanctioned","playerId":"pl_1","sanctionVersion":3,"level":"SUSPEND_24H","endsAt":null}"""))
                .isInstanceOf(Json.InvalidRecord.class);
        assertThatThrownBy(() -> json.event("""
                {"type":"CaptureHoldApplied","playerId":"pl_1","proposalId":"p","until":"soon"}"""))
                .isInstanceOf(Json.InvalidRecord.class);
        assertThat(json.event("{\"type\":\"PlayerDeleted\",\"aggregateId\":\"pl_2\",\"aggregateVersion\":4}"))
                .contains(new HexManager.PlayerDeleted("pl_2", 4));
    }

    @Test
    void readsRejectedAndRevertedCaptures() {
        assertThat(json.event("""
                {"type":"CaptureRejected","aggregateId":"891e1928ecfffff","h3":"891e1928ecfffff",
                 "captureId":"cap-891e1928ecfffff-0-BLUE","reason":"STALE","currentOwnerVersion":3}"""))
                .contains(new HexManager.CaptureRejected("891e1928ecfffff", "cap-891e1928ecfffff-0-BLUE", 3));
        // CaptureReverted (W1 Week 3 draft): the hex is h3, else aggregateId, as on every hex event
        assertThat(json.event("{\"type\":\"CaptureReverted\",\"h3\":\"891e1928ecfffff\",\"captureId\":\"x\"}"))
                .contains(new HexManager.CaptureReverted("891e1928ecfffff", "x"));
        assertThat(json.event("{\"type\":\"CaptureReverted\",\"aggregateId\":\"891e1928ecfffff\"}"))
                .contains(new HexManager.CaptureReverted("891e1928ecfffff"));

        assertThatThrownBy(() -> json.event("{\"type\":\"CaptureRejected\",\"h3\":\"891e1928ecfffff\",\"captureId\":\"c\"}"))
                .isInstanceOf(Json.InvalidRecord.class);
        assertThatThrownBy(() -> json.event(
                "{\"type\":\"CaptureRejected\",\"h3\":\"891e1928ecfffff\",\"currentOwnerVersion\":1}"))
                .isInstanceOf(Json.InvalidRecord.class);
        assertThatThrownBy(() -> json.event("{\"type\":\"CaptureReverted\",\"h3\":\"861e1928fffffff\"}"))
                .as("a region is not a hex").isInstanceOf(Json.InvalidRecord.class);
        assertThatThrownBy(() -> json.event("{\"type\":\"CaptureReverted\"}")).isInstanceOf(Json.InvalidRecord.class);
    }

    @Test
    void readsTheContractPresenceFixtures() throws Exception {
        try (var files = Files.list(CONTRACTS.resolve("fixtures/presence.pings.v1"))) {
            List<Path> all = files.toList();
            assertThat(all).isNotEmpty();
            for (Path f : all) assertThat(json.ping(Files.readString(f)).playerId()).isNotBlank();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "[1]",
            "{\"team\":\"RED\",\"h3\":\"891e1928ecfffff\"}",
            "{\"playerId\":\" \",\"team\":\"RED\",\"h3\":\"891e1928ecfffff\"}",
            "{\"playerId\":\"p\",\"team\":\"PURPLE\",\"h3\":\"891e1928ecfffff\"}",
            "{\"playerId\":\"p\",\"h3\":\"891e1928ecfffff\",\"deviceSeq\":-1}",
            "{\"playerId\":\"p\",\"h3\":\"891e1928ecfffff\",\"speedKmh\":\"fast\"}",
            "{\"playerId\":\"p\",\"team\":\"RED\",\"h3\":\"861e1928fffffff\"}",
            "{\"playerId\":\"p\",\"team\":\"RED\",\"h3\":\"891e1928ecfffff\",\"sanctionVersion\":-1}",
            "{\"playerId\":\"p\",\"team\":\"RED\",\"h3\":\"891e1928ecfffff\",\"sanctionVersion\":\"1\"}"
    })
    void rejectsPingsItCannotUse(String value) {
        assertThatThrownBy(() -> json.ping(value)).isInstanceOf(Json.InvalidRecord.class);
    }

    @Test
    void readsTheLedgerOwnerFixture() throws Exception {
        String fixture = Files.readString(CONTRACTS.resolve("fixtures/hex.owners.v1/891ec2a1d23ffff__hex-owner.json"));
        assertThat(json.owner(fixture)).isEqualTo(new HexManager.Owner("891ec2a1d23ffff", BLUE, 1, false));
        assertThat(json.owner("{\"h3\":\"891ec2a1d23ffff\",\"ownerTeam\":\"RED\",\"ownerVersion\":4,\"masked\":true}").masked())
                .isTrue();
        assertThat(json.owner("{\"h3\":\"891ec2a1d23ffff\",\"ownerTeam\":null,\"ownerVersion\":0}").owner()).isNull();
        assertThatThrownBy(() -> json.owner("{\"h3\":\"891ec2a1d23ffff\",\"ownerTeam\":\"RED\"}"))
                .isInstanceOf(Json.InvalidRecord.class);
    }

    @Test
    void writesHexProgressWithTheFieldsArenaQueryReads() {
        var snapshot = new HexSnapshot("891e1928ecfffff", "861e1928fffffff", null, 0,
                Map.of(RED, 0, BLUE, 40, Team.GREEN, 0), Map.of(RED, 0, BLUE, 2, Team.GREEN, 0), true);
        JsonNode n = mapper.readTree(json.progress(new HexOutbound.HexProgress(snapshot, 1795255200000L, "2026-11-21T10:00:00Z")));

        assertThat(n.get("type").stringValue()).isEqualTo("HexProgress");
        assertThat(n.get("h3").stringValue()).isEqualTo("891e1928ecfffff");
        assertThat(n.get("region").stringValue()).isEqualTo("861e1928fffffff");
        assertThat(n.get("owner").isNull()).isTrue();
        assertThat(n.get("ownerVersion").longValue()).isZero();
        assertThat(n.get("progress").toString()).isEqualTo("{\"RED\":0,\"BLUE\":40,\"GREEN\":0}");
        assertThat(n.get("presence").toString()).isEqualTo("{\"RED\":0,\"BLUE\":2,\"GREEN\":0}");
        assertThat(n.get("contested").booleanValue()).isTrue();
        assertThat(n.get("version").longValue()).isEqualTo(1795255200000L);
        assertThat(n.get("occurredAt").stringValue()).isEqualTo("2026-11-21T10:00:00Z");
    }

    @Test
    void writesCaptureCompletedLikeTheLedgerFixture() throws Exception {
        var capture = new Capture("cap-891ec2a1d23ffff-0-BLUE", "891ec2a1d23ffff", "861ec2a17ffffff", BLUE, null, 0,
                List.of(new Contributor("pl_0417", 0), new Contributor("pl_1102", 0)));
        JsonNode ours = mapper.readTree(json.capture(new HexOutbound.CaptureCompleted(capture, "2026-12-09T18:03:30.004Z")));
        JsonNode fixture = mapper.readTree(Files.readString(
                CONTRACTS.resolve("fixtures/game.commands.v1/861ec2a17ffffff__capture-completed-first.json")));

        assertThat(fieldNames(ours)).isEqualTo(fieldNames(fixture));
        assertThat(ours.get("contributors")).isEqualTo(fixture.get("contributors"));
        assertThat(ours.get("seenOwnerVersion")).isEqualTo(fixture.get("seenOwnerVersion"));
        assertThat(ours.get("toTeam")).isEqualTo(fixture.get("toTeam"));
        assertThat(ours.get("fromTeam")).isEqualTo(fixture.get("fromTeam"));
    }

    private static List<String> fieldNames(JsonNode n) {
        return n.propertyNames().stream().sorted().toList();
    }
}
