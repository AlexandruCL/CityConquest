package cityconquest.ledger.hex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import cityconquest.ledger.capture.CaptureCommand;
import cityconquest.ledger.capture.CaptureService;
import cityconquest.ledger.points.AwardTeamPoints;
import cityconquest.ledger.points.PointsService;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** setMasked and setWeight, called directly (no HTTP endpoint). Hexes "89fe1..." and "c_*" players are private to this class. */
class HexChangesIT extends LedgerIntegrationTest {
    private static final String ENGINE_TS = "2026-12-09T18:03:30.004Z";

    @Autowired HexService service;
    @Autowired CaptureService captures;
    @Autowired PointsService points;

    @BeforeEach
    void cleanPoints() {
        jdbc.sql("TRUNCATE team_points").update(); // the base class does not empty it
    }

    private static String proposalId() {
        return "prop_" + UUID.randomUUID();
    }

    private void capture(String id, String h3, String team, long seen) {
        captures.capture(new CaptureCommand(id, h3, Region.of(h3), team, null, seen,
                List.of(new CaptureCommand.Contributor("c_hexchanges", 0)), ENGINE_TS));
    }

    private HexService.HexView view(String h3) {
        return jdbc.sql("SELECT h3, owner_team, owner_version, weight, masked FROM hex WHERE h3 = :h").param("h", h3)
                .query((rs, n) -> new HexService.HexView(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getInt(4), rs.getBoolean(5)))
                .single();
    }

    private long blueAt(String minute) {
        return jdbc.sql("SELECT points FROM team_points WHERE team_id = 'BLUE' AND minute = :m")
                .param("m", Timestamp.from(Instant.parse(minute))).query(Long.class).single();
    }

    /** The outbox columns the relay uses, for the one row of this type: key, aggregate_id, aggregate_version. */
    private void assertRow(String type, String key, String aggregateId, long version) {
        var row = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = :t ORDER BY seq DESC LIMIT 1")
                .param("t", type).query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getLong(3))).single();
        assertThat(row).containsExactly(key, aggregateId, version);
    }

    private void assertHexOwner(String h3, String team, long version, int weight, boolean masked) {
        assertThat(outbox("HexOwner").getLast()).isEqualTo(json.readTree(
                "{\"h3\":\"%s\",\"ownerTeam\":%s,\"ownerVersion\":%d,\"weight\":%d,\"masked\":%s}"
                        .formatted(h3, team == null ? "null" : "\"" + team + "\"", version, weight, masked)));
        assertRow("HexOwner", h3, h3, version);
    }

    @Test
    void maskBumpsVersionKeepsOwnerAndEmitsHexMasked() {
        String h3 = "89fe1000000001f";
        capture("hc-mask-cap", h3, "BLUE", 0); // BLUE owns it at version 1
        String proposal = proposalId();

        service.setMasked(List.of(h3), true, "TRANSIT", proposal);

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, "BLUE", 2, 1, true));
        List<JsonNode> masked = outbox("HexMasked");
        assertThat(masked).hasSize(1);
        JsonNode e = masked.getFirst();
        assertThat(e.path("type").asString()).isEqualTo("HexMasked");
        assertThat(e.path("aggregateId").asString()).isEqualTo(h3);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(e.path("h3").asString()).isEqualTo(h3);
        assertThat(e.path("region").asString()).isEqualTo(Region.of(h3));
        assertThat(e.path("masked").asBoolean()).isTrue();
        assertThat(e.path("reason").asString()).isEqualTo("TRANSIT");
        assertThat(e.path("ownerTeam").asString()).isEqualTo("BLUE");
        assertThat(e.path("ownerVersion").asLong()).isEqualTo(2);
        assertThat(e.path("proposalId").asString()).isEqualTo(proposal);
        assertThat(e.path("eventId").asString()).isNotBlank();
        assertThat(e.path("ledgerTs").asString()).isNotBlank();
        assertRow("HexMasked", Region.of(h3), h3, 2);
        assertHexOwner(h3, "BLUE", 2, 1, true);
    }

    @Test
    void unmaskBumpsVersionAgain() {
        String h3 = "89fe1000000002f";
        service.setMasked(List.of(h3), true, "UNSAFE", null); // unowned hex, row created: version 1
        String proposal = proposalId();

        service.setMasked(List.of(h3), false, null, proposal);

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, null, 2, 1, false));
        List<JsonNode> masked = outbox("HexMasked");
        assertThat(masked).hasSize(2);
        assertThat(masked.getFirst().path("proposalId").isNull()).isTrue();
        JsonNode e = masked.getLast();
        assertThat(e.path("masked").asBoolean()).isFalse();
        assertThat(e.path("reason").isNull()).isTrue();
        assertThat(e.path("ownerTeam").isNull()).isTrue();
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(e.path("ownerVersion").asLong()).isEqualTo(2);
        assertThat(e.path("proposalId").asString()).isEqualTo(proposal);
        assertRow("HexMasked", Region.of(h3), h3, 2);
        assertHexOwner(h3, null, 2, 1, false);

        // the engine's next commandId (cap-<h3>-<seen>-<team>) is new because the version moved: the capture is accepted
        capture("hc-unmask-cap", h3, "RED", 2);
        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, "RED", 3, 1, false));
    }

    @Test
    void maskingAMaskedHexChangesNothing() {
        String h3 = "89fe1000000003f";
        String other = "89fe1000000004f";
        service.setMasked(List.of(h3), true, "PRIVATE", null);
        long events = count("domain_event");

        service.setMasked(List.of(h3), true, "TRANSIT", proposalId()); // another reason does not count as a change
        service.setMasked(List.of(h3, h3), true, "UNSAFE", null); // a duplicate in the list is collapsed

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, null, 1, 1, true));
        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(outbox("HexMasked")).hasSize(1);
        assertThat(outbox("HexMasked").getFirst().path("reason").asString()).isEqualTo("PRIVATE");

        // unmasking a hex that was never masked: the row is created, nothing else
        service.setMasked(List.of(other), false, null, null);
        assertThat(view(other)).isEqualTo(new HexService.HexView(other, null, 0, 1, false));
        assertThat(count("domain_event")).isEqualTo(events);
    }

    @Test
    void captureOnAMaskedHexIsRejected() {
        String h3 = "89fe1000000005f";
        service.setMasked(List.of(h3), true, "TRANSIT", null); // version 1
        long captureEvents = count("domain_event WHERE type = 'HexCaptured'");

        capture("hc-masked-cap", h3, "BLUE", 1); // the version is current: only the mask stops it

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, null, 1, 1, true));
        assertThat(count("capture")).isZero();
        assertThat(count("domain_event WHERE type = 'HexCaptured'")).isEqualTo(captureEvents).isZero();
        List<JsonNode> rejected = outbox("CaptureRejected");
        assertThat(rejected).hasSize(1);
        assertThat(rejected.getFirst().path("captureId").asString()).isEqualTo("hc-masked-cap");
        assertThat(rejected.getFirst().path("h3").asString()).isEqualTo(h3);
        assertThat(rejected.getFirst().path("currentOwnerVersion").asLong()).isEqualTo(1);
    }

    @Test
    void weightChangeBumpsVersionAndEmitsHexWeightChanged() {
        String h3 = "89fe1000000006f";
        String minute1 = "2026-12-10T03:00:00Z";
        String minute2 = "2026-12-10T03:01:00Z";
        capture("hc-weight-cap", h3, "BLUE", 0); // BLUE owns it at version 1, weight 1
        points.award(new AwardTeamPoints("hc-award-1", "S1", minute1));
        assertThat(blueAt(minute1)).isEqualTo(1);
        String proposal = proposalId();

        service.setWeight(List.of(h3), 4, proposal);

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, "BLUE", 2, 4, false));
        List<JsonNode> changed = outbox("HexWeightChanged");
        assertThat(changed).hasSize(1);
        JsonNode e = changed.getFirst();
        assertThat(e.path("type").asString()).isEqualTo("HexWeightChanged");
        assertThat(e.path("aggregateId").asString()).isEqualTo(h3);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(e.path("h3").asString()).isEqualTo(h3);
        assertThat(e.path("region").asString()).isEqualTo(Region.of(h3));
        assertThat(e.path("weight").asInt()).isEqualTo(4);
        assertThat(e.path("previousWeight").asInt()).isEqualTo(1);
        assertThat(e.path("ownerTeam").asString()).isEqualTo("BLUE");
        assertThat(e.path("ownerVersion").asLong()).isEqualTo(2);
        assertThat(e.path("proposalId").asString()).isEqualTo(proposal);
        assertRow("HexWeightChanged", Region.of(h3), h3, 2);
        assertHexOwner(h3, "BLUE", 2, 4, false);

        service.setWeight(List.of(h3), 4, null); // the same weight changes nothing
        assertThat(view(h3).ownerVersion()).isEqualTo(2);
        assertThat(outbox("HexWeightChanged")).hasSize(1);

        points.award(new AwardTeamPoints("hc-award-2", "S1", minute2));
        assertThat(blueAt(minute2)).isEqualTo(4);
        assertThat(blueAt(minute1)).isEqualTo(1); // the earlier minute is not rewritten
    }

    @Test
    void invalidChangesWriteNothing() {
        String valid = "89fe1000000007f";
        List<String> withValid = List.of(valid, "89fe1000000008f");
        List<String> thirtyOne = IntStream.range(0, 31).mapToObj(i -> "89fe1%010x".formatted(i)).toList();

        // 0 or 31 hexes
        assertThatThrownBy(() -> service.setMasked(List.of(), true, "TRANSIT", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setMasked(thirtyOne, true, "TRANSIT", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setWeight(List.of(), 3, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setWeight(thirtyOne, 3, null)).isInstanceOf(IllegalArgumentException.class);
        // a bad H3 among valid ones: wrong shape, upper case, coarser than resolution 6
        for (String bad : List.of("not-an-h3", "89FE1000000008F", "89fe10000000", "851ec2a1fffffff")) {
            List<String> mixed = List.of(valid, bad);
            assertThatThrownBy(() -> service.setMasked(mixed, true, "TRANSIT", null)).as("mask " + bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.setWeight(mixed, 3, null)).as("weight " + bad).isInstanceOf(IllegalArgumentException.class);
        }
        // weight out of 0..10
        assertThatThrownBy(() -> service.setWeight(withValid, -1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setWeight(withValid, 11, null)).isInstanceOf(IllegalArgumentException.class);
        // reason: unknown, missing when masking, present when unmasking
        assertThatThrownBy(() -> service.setMasked(withValid, true, "BOGUS", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setMasked(withValid, true, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setMasked(withValid, false, "TRANSIT", null)).isInstanceOf(IllegalArgumentException.class);
        // proposal id that is not prop_<uuid>
        assertThatThrownBy(() -> service.setMasked(withValid, true, "TRANSIT", "prop_1")).isInstanceOf(IllegalArgumentException.class);

        assertThat(count("hex")).isZero();
        assertThat(count("domain_event")).isZero();
    }
}
