package cityconquest.ledger.proposal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import cityconquest.ledger.support.Http;
import cityconquest.ledger.support.LedgerIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** DETECTOR_RULE, HEX_MASK, HEX_WEIGHT (week_4_prompt.md section 3): created, approved by a moderator, applied with their effect. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class Week4ProposalsIT extends LedgerIntegrationTest {
    private static final String A = "891ec2a1d23ffff";
    private static final String B = "891ec2a1d27ffff";

    @Value("${local.server.port}") int port;
    private Http http;

    @BeforeEach
    void client() {
        http = new Http(port);
    }

    private HttpResponse<String> propose(ObjectNode body, String token) throws Exception {
        return http.call("POST", "/v1/proposals", "Bearer " + token, body.toString());
    }

    private String createAndApprove(ObjectNode body) throws Exception {
        var created = propose(body, "dev-mcp-proposer");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = json.readTree(created.body()).path("proposalId").asString();
        var approved = http.call("POST", "/v1/proposals/" + id + "/approve", "Bearer dev-moderator", null);
        assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
        assertThat(json.readTree(approved.body()).path("status").asString()).isEqualTo("APPLIED");
        return id;
    }

    private JsonNode event(String type, String proposalId) {
        return json.readTree(jdbc.sql("SELECT payload::text FROM domain_event WHERE type = :t AND payload->>'proposalId' = :id")
                .param("t", type).param("id", proposalId).query(String.class).single());
    }

    private ObjectNode rule() {
        ObjectNode b = json.createObjectNode().put("type", "DETECTOR_RULE").put("dedupeKey", "rule:" + UUID.randomUUID())
                .put("rule", "TELEPORT").put("parameter", "accuracyGateM").put("newValue", 30.0).put("zone", "old_town")
                .put("rationale", "Multipath in the old town");
        b.putArray("caseIds").add("case_20261205_night_0001");
        return b;
    }

    private ObjectNode mask() {
        ObjectNode b = json.createObjectNode().put("type", "HEX_MASK").put("dedupeKey", "mask:" + UUID.randomUUID())
                .put("reason", "TRANSIT");
        b.putArray("hexes").add(A).add(B);
        b.putArray("caseIds").add("case_20261205_tram_0001");
        return b;
    }

    private ObjectNode weight() {
        ObjectNode b = json.createObjectNode().put("type", "HEX_WEIGHT").put("dedupeKey", "weight:" + UUID.randomUUID())
                .put("weight", 0.5).put("until", Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS).toString());
        b.putArray("hexes").add(A);
        b.putArray("evidence").add("case_20261205_tram_0001").add(A);
        return b;
    }

    @Test
    void detectorRuleIsAppliedWithItsFieldsInTheOutcome() throws Exception {
        String id = createAndApprove(rule());

        JsonNode created = event("ProposalCreated", id);
        assertThat(created.path("proposalType").asString()).isEqualTo("DETECTOR_RULE");
        assertThat(created.path("rule").asString()).isEqualTo("TELEPORT");
        JsonNode outcome = event("ProposalApplied", id).path("outcome");
        assertThat(outcome.path("rule").asString()).isEqualTo("TELEPORT");
        assertThat(outcome.path("parameter").asString()).isEqualTo("accuracyGateM");
        assertThat(outcome.path("newValue").asDouble()).isEqualTo(30.0);
        assertThat(outcome.path("zone").asString()).isEqualTo("old_town");
    }

    @Test
    void detectorRuleForEveryZoneHasANullZone() throws Exception {
        ObjectNode body = rule();
        body.putNull("zone");
        String id = createAndApprove(body);

        JsonNode outcome = event("ProposalApplied", id).path("outcome");
        assertThat(outcome.has("zone")).isTrue();
        assertThat(outcome.path("zone").isNull()).isTrue();
    }

    @Test
    void hexMaskMasksTheHexesThenPublishesTheirOwners() throws Exception {
        String id = createAndApprove(mask());

        List<JsonNode> masked = outbox("HexMasked");
        assertThat(masked).extracting(n -> n.path("h3").asString()).containsExactlyInAnyOrder(A, B);
        assertThat(masked).allSatisfy(n -> {
            assertThat(n.path("masked").asBoolean()).isTrue();
            assertThat(n.path("reason").asString()).isEqualTo("TRANSIT");
            assertThat(n.path("proposalId").asString()).isEqualTo(id);
        });
        assertThat(outbox("HexOwner")).filteredOn(n -> n.path("masked").asBoolean())
                .extracting(n -> n.path("h3").asString()).containsExactlyInAnyOrder(A, B);
        assertThat(seqOf("HexMasked")).isLessThan(seqOf("HexOwner"));
        JsonNode outcome = event("ProposalApplied", id).path("outcome");
        assertThat(outcome.path("maskedHexes")).extracting(JsonNode::asString).containsExactly(A, B);
        assertThat(outcome.path("reason").asString()).isEqualTo("TRANSIT");
    }

    @Test
    void hexWeightChangesTheWeightThenPublishesTheOwnerWithIt() throws Exception {
        ObjectNode body = weight();
        String id = createAndApprove(body);

        JsonNode changed = outbox("HexWeightChanged").getFirst();
        assertThat(changed.path("h3").asString()).isEqualTo(A);
        assertThat(changed.path("weight").decimalValue()).isEqualByComparingTo("0.5");
        assertThat(changed.path("until").asString()).isEqualTo(body.path("until").asString());
        assertThat(outbox("HexOwner").getLast().path("weight").decimalValue()).isEqualByComparingTo("0.5");
        assertThat(seqOf("HexWeightChanged")).isLessThan(seqOf("HexOwner"));
        JsonNode created = event("ProposalCreated", id);
        assertThat(created.path("evidence")).extracting(JsonNode::asString).containsExactly("case_20261205_tram_0001", A);
        assertThat(event("ProposalApplied", id).path("outcome").path("weight").decimalValue()).isEqualByComparingTo("0.5");
    }

    @Test
    void outOfBoundsBodiesAreRefused() throws Exception {
        record Case(String name, ObjectNode body) {}
        Consumer<ObjectNode> none = b -> {};
        List<Case> cases = List.of(
                new Case("unknown rule", with(rule(), b -> b.put("rule", "WALKING"))),
                new Case("zero newValue", with(rule(), b -> b.put("newValue", 0))),
                new Case("no caseIds on a rule", with(rule(), b -> b.remove("caseIds"))),
                new Case("31 hexes", with(mask(), b -> { var a = b.putArray("hexes"); for (int i = 0; i < 31; i++) a.add(A); })),
                new Case("not an h3", with(mask(), b -> b.putArray("hexes").add("zzz"))),
                new Case("unknown reason", with(mask(), b -> b.put("reason", "NOISY"))),
                new Case("weight 0.2", with(weight(), b -> b.put("weight", 0.2))),
                new Case("weight 3.5", with(weight(), b -> b.put("weight", 3.5))),
                new Case("until in the past", with(weight(), b -> b.put("until", "2020-01-01T00:00:00Z"))),
                new Case("no evidence on a weight", with(weight(), b -> b.remove("evidence"))),
                new Case("valid control", with(weight(), none)));
        long before = count("proposal");
        for (Case c : cases) {
            var r = propose(c.body(), "dev-mcp-proposer");
            assertThat(r.statusCode()).as(c.name() + ": " + r.body()).isEqualTo(c.name().equals("valid control") ? 201 : 400);
        }
        assertThat(count("proposal")).isEqualTo(before + 1);
    }

    @Test
    void playerTokenIsRefused() throws Exception {
        assertThat(propose(rule(), "dev-pl_someone").statusCode()).isEqualTo(403);
        var created = propose(mask(), "dev-mcp-proposer");
        String id = json.readTree(created.body()).path("proposalId").asString();
        assertThat(http.call("POST", "/v1/proposals/" + id + "/approve", "Bearer dev-pl_someone", null).statusCode()).isEqualTo(403);
        assertThat(count("proposal WHERE id = '" + id + "' AND status = 'PENDING'")).isEqualTo(1);
    }

    private long seqOf(String type) {
        return jdbc.sql("SELECT min(seq) FROM domain_event WHERE type = :t").param("t", type).query(Long.class).single();
    }

    private static ObjectNode with(ObjectNode body, Consumer<ObjectNode> change) {
        change.accept(body);
        return body;
    }
}
