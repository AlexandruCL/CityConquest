package cityconquest.ledger.hex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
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
    private static final Instant UNTIL = Instant.parse("2099-01-01T00:00:00Z"); // far future: the bonus never expires inside a test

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
                .query((rs, n) -> new HexService.HexView(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getBigDecimal(4), rs.getBoolean(5)))
                .single();
    }

    private BigDecimal blueAt(String minute) {
        return jdbc.sql("SELECT points FROM team_points WHERE team_id = 'BLUE' AND minute = :m")
                .param("m", Timestamp.from(Instant.parse(minute))).query(BigDecimal.class).single();
    }

    /** The outbox columns the relay uses, for the one row of this type: key, aggregate_id, aggregate_version. */
    private void assertRow(String type, String key, String aggregateId, long version) {
        var row = jdbc.sql("SELECT key, aggregate_id, aggregate_version FROM domain_event WHERE type = :t ORDER BY seq DESC LIMIT 1")
                .param("t", type).query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getLong(3))).single();
        assertThat(row).containsExactly(key, aggregateId, version);
    }

    /** The last HexOwner payload, parsed and as the raw text the relay sends (so 0.50 would not pass for 0.5). */
    private void assertHexOwner(String h3, String team, long version, String weight, boolean masked) {
        assertThat(outbox("HexOwner").getLast()).isEqualTo(json.readTree(
                "{\"h3\":\"%s\",\"ownerTeam\":%s,\"ownerVersion\":%d,\"weight\":%s,\"masked\":%s}"
                        .formatted(h3, team == null ? "null" : "\"" + team + "\"", version, weight, masked)));
        assertThat(rawLast("HexOwner")).containsPattern(Pattern.compile("\"weight\":\\s*" + Pattern.quote(weight) + "\\s*[,}]"));
        assertRow("HexOwner", h3, h3, version);
    }

    private String rawLast(String type) {
        return jdbc.sql("SELECT payload::text FROM domain_event WHERE type = :t ORDER BY seq DESC LIMIT 1").param("t", type)
                .query(String.class).single();
    }

    @Test
    void maskBumpsVersionKeepsOwnerAndEmitsHexMasked() {
        String h3 = "89fe1000000001f";
        capture("hc-mask-cap", h3, "BLUE", 0); // BLUE owns it at version 1
        String proposal = proposalId();

        service.setMasked(List.of(h3), true, "TRANSIT", proposal);

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, "BLUE", 2, BigDecimal.ONE, true));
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
        assertHexOwner(h3, "BLUE", 2, "1", true);
    }

    @Test
    void unmaskBumpsVersionAgain() {
        String h3 = "89fe1000000002f";
        service.setMasked(List.of(h3), true, "UNSAFE", null); // unowned hex, row created: version 1
        String proposal = proposalId();

        service.setMasked(List.of(h3), false, null, proposal);

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, null, 2, BigDecimal.ONE, false));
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
        assertHexOwner(h3, null, 2, "1", false);

        // the engine's next commandId (cap-<h3>-<seen>-<team>) is new because the version moved: the capture is accepted
        capture("hc-unmask-cap", h3, "RED", 2);
        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, "RED", 3, BigDecimal.ONE, false));
    }

    @Test
    void maskingAMaskedHexChangesNothing() {
        String h3 = "89fe1000000003f";
        String other = "89fe1000000004f";
        service.setMasked(List.of(h3), true, "PRIVATE", null);
        long events = count("domain_event");

        service.setMasked(List.of(h3), true, "TRANSIT", proposalId()); // another reason does not count as a change
        service.setMasked(List.of(h3, h3), true, "UNSAFE", null); // a duplicate in the list is collapsed

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, null, 1, BigDecimal.ONE, true));
        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(outbox("HexMasked")).hasSize(1);
        assertThat(outbox("HexMasked").getFirst().path("reason").asString()).isEqualTo("PRIVATE");

        // unmasking a hex that was never masked: the row is created, nothing else
        service.setMasked(List.of(other), false, null, null);
        assertThat(view(other)).isEqualTo(new HexService.HexView(other, null, 0, BigDecimal.ONE, false));
        assertThat(count("domain_event")).isEqualTo(events);
    }

    @Test
    void captureOnAMaskedHexIsRejected() {
        String h3 = "89fe1000000005f";
        service.setMasked(List.of(h3), true, "TRANSIT", null); // version 1
        long captureEvents = count("domain_event WHERE type = 'HexCaptured'");

        capture("hc-masked-cap", h3, "BLUE", 1); // the version is current: only the mask stops it

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, null, 1, BigDecimal.ONE, true));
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
        assertThat(blueAt(minute1)).isEqualByComparingTo("1");
        String proposal = proposalId();

        service.setWeight(List.of(h3), new BigDecimal("2.75"), UNTIL, proposal);

        assertThat(view(h3)).isEqualTo(new HexService.HexView(h3, "BLUE", 2, new BigDecimal("2.75"), false));
        List<JsonNode> changed = outbox("HexWeightChanged");
        assertThat(changed).hasSize(1);
        JsonNode e = changed.getFirst();
        assertThat(e.path("type").asString()).isEqualTo("HexWeightChanged");
        assertThat(e.path("aggregateId").asString()).isEqualTo(h3);
        assertThat(e.path("aggregateVersion").asLong()).isEqualTo(2);
        assertThat(e.path("h3").asString()).isEqualTo(h3);
        assertThat(e.path("region").asString()).isEqualTo(Region.of(h3));
        assertThat(e.path("weight").asDouble()).isEqualTo(2.75);
        assertThat(e.path("previousWeight").asInt()).isEqualTo(1);
        assertThat(e.path("until").asString()).isEqualTo(UNTIL.toString());
        assertThat(e.path("ownerTeam").asString()).isEqualTo("BLUE");
        assertThat(e.path("ownerVersion").asLong()).isEqualTo(2);
        assertThat(e.path("proposalId").asString()).isEqualTo(proposal);
        assertRow("HexWeightChanged", Region.of(h3), h3, 2);
        assertHexOwner(h3, "BLUE", 2, "2.75", false);

        service.setWeight(List.of(h3), new BigDecimal("2.75"), UNTIL, null); // the same weight and until change nothing
        assertThat(view(h3).ownerVersion()).isEqualTo(2);
        assertThat(outbox("HexWeightChanged")).hasSize(1);

        points.award(new AwardTeamPoints("hc-award-2", "S1", minute2));
        assertThat(blueAt(minute2)).isEqualByComparingTo("2.75");
        assertThat(blueAt(minute1)).isEqualByComparingTo("1"); // the earlier minute is not rewritten
    }

    @Test
    void invalidChangesWriteNothing() {
        BigDecimal W = new BigDecimal("2");
        String valid = "89fe1000000007f";
        List<String> withValid = List.of(valid, "89fe1000000008f");
        List<String> thirtyOne = IntStream.range(0, 31).mapToObj(i -> "89fe1%010x".formatted(i)).toList();

        // 0 or 31 hexes
        assertThatThrownBy(() -> service.setMasked(List.of(), true, "TRANSIT", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setMasked(thirtyOne, true, "TRANSIT", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setWeight(List.of(), W, UNTIL, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setWeight(thirtyOne, W, UNTIL, null)).isInstanceOf(IllegalArgumentException.class);
        // a bad H3 among valid ones: wrong shape, upper case, coarser than resolution 6
        for (String bad : List.of("not-an-h3", "89FE1000000008F", "89fe10000000", "851ec2a1fffffff")) {
            List<String> mixed = List.of(valid, bad);
            assertThatThrownBy(() -> service.setMasked(mixed, true, "TRANSIT", null)).as("mask " + bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.setWeight(mixed, W, UNTIL, null)).as("weight " + bad).isInstanceOf(IllegalArgumentException.class);
        }
        // weight out of 0.25..3
        assertThatThrownBy(() -> service.setWeight(withValid, BigDecimal.ZERO, UNTIL, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setWeight(withValid, new BigDecimal("3.01"), UNTIL, null)).isInstanceOf(IllegalArgumentException.class);
        // reason: unknown, missing when masking, present when unmasking
        assertThatThrownBy(() -> service.setMasked(withValid, true, "BOGUS", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setMasked(withValid, true, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setMasked(withValid, false, "TRANSIT", null)).isInstanceOf(IllegalArgumentException.class);
        // proposal id that is not prop_<uuid>
        assertThatThrownBy(() -> service.setMasked(withValid, true, "TRANSIT", "prop_1")).isInstanceOf(IllegalArgumentException.class);

        assertThat(count("hex")).isZero();
        assertThat(count("domain_event")).isZero();
    }

    @Test
    void halfWeightIsWrittenAsPlainDecimalWithUntil() {
        String h3 = "89fe1000000009f";
        capture("hc-half-cap", h3, "BLUE", 0); // version 1, weight 1
        String proposal = proposalId();

        service.setWeight(List.of(h3), new BigDecimal("0.5"), UNTIL, proposal);

        JsonNode e = outbox("HexWeightChanged").getFirst();
        assertThat(e.path("weight").asDouble()).isEqualTo(0.5);
        assertThat(e.path("previousWeight").asInt()).isEqualTo(1);
        assertThat(e.path("until").asString()).endsWith("Z").isEqualTo(UNTIL.toString());
        assertThat(e.path("proposalId").asString()).isEqualTo(proposal);
        String raw = rawLast("HexWeightChanged");
        assertThat(raw).containsPattern("\"weight\":\\s*0\\.5\\s*[,}]").containsPattern("\"previousWeight\":\\s*1\\s*[,}]");
        assertHexOwner(h3, "BLUE", 2, "0.5", false);
        assertThat(view(h3).weight()).isEqualByComparingTo("0.5");
        assertThat(jdbc.sql("SELECT bonus_until FROM hex WHERE h3 = :h").param("h", h3).query(Timestamp.class).single().toInstant())
                .isEqualTo(UNTIL);
    }

    @Test
    void rejectedWeightsLeaveOwnerVersionAndEventsUnchanged() {
        String h3 = "89fe100000000af";
        capture("hc-reject-cap", h3, "BLUE", 0); // version 1
        long events = count("domain_event");
        Instant future = Instant.now().plusSeconds(3600);

        record Bad(String name, BigDecimal weight, Instant until) {}
        for (Bad bad : List.of(
                new Bad("0.2", new BigDecimal("0.2"), future),
                new Bad("3.01", new BigDecimal("3.01"), future),
                new Bad("0.333", new BigDecimal("0.333"), future),
                new Bad("null weight", null, future),
                new Bad("null until", new BigDecimal("2"), null),
                new Bad("until in the past", new BigDecimal("2"), Instant.now().minusSeconds(60)))) {
            assertThatThrownBy(() -> service.setWeight(List.of(h3), bad.weight(), bad.until(), null)).as(bad.name())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(count("domain_event")).as(bad.name()).isEqualTo(events);
            assertThat(view(h3).ownerVersion()).as(bad.name()).isEqualTo(1);
        }
        assertThat(view(h3).weight()).isEqualByComparingTo("1");
    }

    @Test
    void sameWeightAndSameUntilTwiceWritesOnce() {
        String h3 = "89fe100000000bf";
        capture("hc-twice-cap", h3, "BLUE", 0);

        service.setWeight(List.of(h3), new BigDecimal("1.5"), UNTIL, null);
        long events = count("domain_event");
        service.setWeight(List.of(h3), new BigDecimal("1.50"), UNTIL, null); // 1.50 is the same weight

        assertThat(count("domain_event")).isEqualTo(events);
        assertThat(view(h3).ownerVersion()).isEqualTo(2);
        assertThat(outbox("HexWeightChanged")).hasSize(1);
    }
}
