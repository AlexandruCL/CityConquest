package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.agent.ProviderChain.Cluster;
import cityconquest.agent.RuleLoop.Case;
import cityconquest.agent.RuleLoop.Zone;

/** Section 1 "Pre-group": first match wins; only TRANSIT_PASSENGER and OLD_TOWN_MULTIPATH clusters carry a zone. */
class PreGroupTest {

    private static final List<Zone> ZONES = List.of(new Zone("tram_corridor", List.of("SPEED", "STEPS")),
            new Zone("tram_2", List.of("SPEED", "STEPS")), new Zone("old_town", List.of("ACCURACY")));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Case kase(String id, String zone, String... hits) {
        return new Case(id, "pl_" + id, List.of(hits), 0.8, zone, "summary", List.of("pos_" + id), null);
    }

    private static List<Cluster> group(JsonNode dominance, Case... cases) {
        return RuleLoop.preGroup(List.of(cases), ZONES, dominance);
    }

    private static List<Cluster> group(Case... cases) {
        return group(JSON.readTree("{\"hexes\":[]}"), cases);
    }

    private static JsonNode dominance(double... shares) {
        StringBuilder s = new StringBuilder("{\"hexes\":[");
        for (int i = 0; i < shares.length; i++) {
            s.append(i > 0 ? "," : "").append("{\"h3\":\"891ec2a1d2").append(i).append("ffff\",\"timeShare\":{\"BLUE\":").append(shares[i])
                    .append(",\"RED\":").append(1 - shares[i]).append("}}");
        }
        return JSON.readTree(s.append("]}").toString());
    }

    @Test
    void teleportWithMockIsTeleportMock() {
        List<Cluster> clusters = group(kase("c1", null, "TELEPORT", "MOCK_FLAG"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("TELEPORT_MOCK");
        assertThat(clusters.getFirst().zone()).isNull();
    }

    @Test
    void teleportWithMockInsideAZoneIsStillTeleportMock() {
        List<Cluster> clusters = group(kase("c1", "old_town", "TELEPORT", "MOCK_FLAG"), kase("c2", "tram_2", "TELEPORT", "MOCK_FLAG"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("TELEPORT_MOCK");
        assertThat(clusters.getFirst().zone()).isNull();
    }

    @Test
    void speedAndStepsInTramCorridorIsTransit() {
        List<Cluster> clusters = group(kase("c1", "tram_corridor", "SPEED", "STEPS"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("TRANSIT_PASSENGER");
        assertThat(clusters.getFirst().zone()).isEqualTo("tram_corridor");
    }

    @Test
    void speedAndStepsOutsideEveryZoneIsSpeedCapture() {
        List<Cluster> clusters = group(kase("c1", null, "SPEED", "STEPS"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("SPEED_CAPTURE");
        assertThat(clusters.getFirst().zone()).isNull();
    }

    @Test
    void speedInZoneWhoseRulesLackSpeedIsSpeedCapture() {
        List<Cluster> clusters = group(kase("c1", "old_town", "SPEED"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("SPEED_CAPTURE");
        assertThat(clusters.getFirst().zone()).isNull();
    }

    @Test
    void accuracyInOldTownIsMultipath() {
        List<Cluster> clusters = group(kase("c1", "old_town", "ACCURACY"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("OLD_TOWN_MULTIPATH");
        assertThat(clusters.getFirst().zone()).isEqualTo("old_town");
    }

    @Test
    void accuracyOutsideEveryZoneIsMixed() {
        List<Cluster> clusters = group(kase("c1", null, "ACCURACY"));

        assertThat(clusters).hasSize(1);
        assertThat(clusters.getFirst().pattern()).isEqualTo("MIXED");
    }

    @Test
    void clusterKeyIncludesZone() {
        List<Cluster> clusters = group(kase("c1", "tram_corridor", "SPEED", "STEPS"), kase("c2", "tram_2", "SPEED", "STEPS"),
                kase("c3", "tram_corridor", "SPEED", "STEPS"));

        assertThat(clusters).extracting(Cluster::pattern, Cluster::zone)
                .containsExactly(tuple("TRANSIT_PASSENGER", "tram_corridor"), tuple("TRANSIT_PASSENGER", "tram_2"));
        assertThat(clusters.getFirst().cases()).extracting(Case::caseId).containsExactly("c1", "c3");
    }

    @Test
    void dominanceAboveNinetyPercentIsOneCluster() {
        List<Cluster> clusters = group(dominance(0.96, 0.5, 0.91));

        assertThat(clusters).hasSize(1);
        Cluster c = clusters.getFirst();
        assertThat(c.pattern()).isEqualTo("DOMINANCE");
        assertThat(c.cases()).isEmpty();
        assertThat(c.hexes()).extracting(h -> h.get("h3")).containsExactly("891ec2a1d20ffff", "891ec2a1d22ffff");
    }

    @Test
    void dominanceAtNinetyPercentIsNoCluster() {
        assertThat(group(dominance(0.90, 0.5))).isEmpty();
    }
}
