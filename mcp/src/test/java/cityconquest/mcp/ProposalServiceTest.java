package cityconquest.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ProposalServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final ArenaClients clients = mock(ArenaClients.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ProposalService service = new ProposalService(clients, redis, json, true);
    private final McpApplication.Caller caller = new McpApplication.Caller(
            new UsernamePasswordAuthenticationToken("agent", null, List.of()), "Bearer sample", "run-a");

    @Test
    void reorderedEvidenceAndChangedRationaleKeepTheSameLedgerIdempotencyKey() {
        evidence("case-a", "p1");
        evidence("case-b", "p2");
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L);
        when(clients.propose(eq(caller), anyString(), any())).thenReturn(json.readTree("""
                {"proposalId":"prop-a","status":"PENDING","duplicateOf":null}
                """));
        assertThat(service.submit(caller, "propose_sanction", json.readTree("""
                {"caseIds":["case-a","case-b"],"playerIds":["p1","p2"],"level":"WARN","rationale":"First"}
                """)).path("status").asText()).isEqualTo("PENDING");
        service.submit(caller, "propose_sanction", json.readTree("""
                {"caseIds":["case-b","case-a"],"playerIds":["p2","p1"],"level":"WARN","rationale":"Retry"}
                """));
        var keys = ArgumentCaptor.forClass(String.class);
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(clients, times(2)).propose(eq(caller), keys.capture(), body.capture());
        assertThat(keys.getAllValues()).hasSize(2).allMatch(keys.getValue()::equals);
        assertThat(body.getValue().path("dedupeKey").asText()).isEqualTo(keys.getValue());
        assertThat(body.getValue().path("type").asText()).isEqualTo("SANCTION");
    }

    @Test
    void checksEvidenceBeforeReservingAndBlocksAnExhaustedRun() {
        evidence("case-a", "p1");
        assertThatThrownBy(() -> service.submit(caller, "propose_sanction", json.readTree("""
                {"caseIds":["case-a"],"playerIds":["other"],"level":"WARN","rationale":"Evidence mismatch"}
                """))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exactly");
        verifyNoInteractions(redis);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(0L);
        assertThatThrownBy(() -> service.submit(caller, "propose_case_dismissal", json.readTree("""
                {"caseIds":["case-a"],"pattern":"multipath","rationale":"Known false positive"}
                """))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ten distinct");
        verify(clients, times(0)).propose(any(), anyString(), any());
    }

    @Test
    void theCallersDedupeKeyIsTheLedgerKeyWithAtAndHashRewrittenWhileTheDigestHoldsTheBudget() {
        evidence("case-a", "p1");
        accept();
        service.submit(caller, "propose_case_dismissal", json.readTree("""
                {"caseIds":["case-a"],"pattern":"TRANSIT_PASSENGER","rationale":"Tram","dedupeKey":"dismiss:TRANSIT_PASSENGER@tram_corridor:2026-12-02#2"}
                """));
        var key = ArgumentCaptor.forClass(String.class);
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(clients).propose(eq(caller), key.capture(), body.capture());
        assertThat(key.getValue()).isEqualTo("dismiss:TRANSIT_PASSENGER.tram_corridor:2026-12-02-2");
        assertThat(body.getValue().path("dedupeKey").asText()).isEqualTo(key.getValue());
        var reserved = ArgumentCaptor.forClass(String.class);
        verify(redis).execute(any(RedisScript.class), anyList(), reserved.capture());
        assertThat(reserved.getValue()).matches("[0-9a-f]{64}");
    }

    @Test
    void captureHoldIsBoundedChecksThatTheCaseIsThePlayersAndReachesTheLedgerAsCaptureHold() {
        evidence("case-a", "p1");
        assertThatThrownBy(() -> service.submit(caller, "propose_capture_hold", json.readTree("""
                {"playerId":"p1","minutes":11,"caseId":"case-a"}
                """))).hasMessageContaining("minutes");
        assertThatThrownBy(() -> service.submit(caller, "propose_capture_hold", json.readTree("""
                {"playerId":"p2","minutes":5,"caseId":"case-a"}
                """))).hasMessageContaining("exactly");
        when(clients.query(caller, "/v1/cases/{id}", "case-x")).thenThrow(
                org.springframework.web.client.HttpClientErrorException.create(org.springframework.http.HttpStatus.NOT_FOUND, "", null, null, null));
        assertThatThrownBy(() -> service.submit(caller, "propose_capture_hold", json.readTree("""
                {"playerId":"p1","minutes":5,"caseId":"case-x"}
                """))).hasMessageContaining("Unknown case");
        accept();
        service.submit(caller, "propose_capture_hold", json.readTree("""
                {"playerId":"p1","minutes":5,"caseId":"case-a"}
                """));
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(clients).propose(eq(caller), anyString(), body.capture());
        assertThat(body.getValue().path("type").asText()).isEqualTo("CAPTURE_HOLD");
        assertThat(body.getValue().path("playerId").asText()).isEqualTo("p1");
        assertThat(body.getValue().path("minutes").asInt()).isEqualTo(5);
        assertThat(body.getValue().path("caseId").asText()).isEqualTo("case-a");
    }

    @Test
    void detectorRuleAcceptsOnlyListedParametersWithinHalfToDoubleTheDefault() {
        evidence("case-a", "p1");
        assertThatThrownBy(() -> service.submit(caller, "propose_detector_rule", json.readTree("""
                {"rule":"TELEPORT","parameter":"speedKmh","newValue":30,"evidence":["case-a"]}
                """))).hasMessageContaining("no parameter");
        assertThatThrownBy(() -> service.submit(caller, "propose_detector_rule", json.readTree("""
                {"rule":"TELEPORT","parameter":"accuracyGateM","newValue":81,"evidence":["case-a"]}
                """))).hasMessageContaining("newValue");
        accept();
        service.submit(caller, "propose_detector_rule", json.readTree("""
                {"rule":"TELEPORT","parameter":"accuracyGateM","newValue":30,"zone":"old_town","evidence":["case-a"]}
                """));
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(clients).propose(eq(caller), anyString(), body.capture());
        assertThat(body.getValue().path("type").asText()).isEqualTo("DETECTOR_RULE");
        assertThat(body.getValue().path("newValue").asDouble()).isEqualTo(30);
        assertThat(body.getValue().path("zone").asText()).isEqualTo("old_town");
        assertThat(body.getValue().path("caseIds").get(0).asText()).isEqualTo("case-a");
    }

    @Test
    void hexMaskNeedsAKnownReasonAtMostThirtyHexesAndVerifiedCases() {
        assertThatThrownBy(() -> service.submit(caller, "propose_hex_mask", json.readTree("""
                {"hexes":["891ec2a1d23ffff"],"reason":"NOISY","evidence":["case-a"]}
                """))).hasMessageContaining("reason");
        String many = String.join(",", java.util.stream.IntStream.range(0, 31)
                .mapToObj(i -> "\"891ec2a1d%02dffff\"".formatted(i)).toList());
        assertThatThrownBy(() -> service.submit(caller, "propose_hex_mask", json.readTree("""
                {"hexes":[%s],"reason":"TRANSIT","evidence":["case-a"]}
                """.formatted(many)))).hasMessageContaining("number of hexes");
        evidence("case-a", "p1");
        accept();
        service.submit(caller, "propose_hex_mask", json.readTree("""
                {"hexes":["891ec2a1d2bffff","891ec2a1d2fffff"],"reason":"TRANSIT","evidence":["case-a"]}
                """));
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(clients).propose(eq(caller), anyString(), body.capture());
        assertThat(body.getValue().path("type").asText()).isEqualTo("HEX_MASK");
        assertThat(body.getValue().path("hexes").size()).isEqualTo(2);
    }

    @Test
    void hexWeightIsBoundedInTheFutureAndReadsBackOnlyCaseEvidence() {
        assertThatThrownBy(() -> service.submit(caller, "propose_hex_weight", json.readTree("""
                {"hexes":["891ec2a1d23ffff"],"weight":4,"until":"2099-01-01T00:00:00Z","evidence":["891ec2a1d23ffff"]}
                """))).hasMessageContaining("weight");
        assertThatThrownBy(() -> service.submit(caller, "propose_hex_weight", json.readTree("""
                {"hexes":["891ec2a1d23ffff"],"weight":0.5,"until":"2020-01-01T00:00:00Z","evidence":["891ec2a1d23ffff"]}
                """))).hasMessageContaining("future");
        accept();
        service.submit(caller, "propose_hex_weight", json.readTree("""
                {"hexes":["891ec2a1d23ffff"],"weight":0.5,"until":"2099-01-01T00:00:00Z","evidence":["891ec2a1d23ffff"]}
                """));
        verify(clients, times(0)).query(any(), anyString(), any());
        var body = ArgumentCaptor.forClass(JsonNode.class);
        verify(clients).propose(eq(caller), anyString(), body.capture());
        assertThat(body.getValue().path("type").asText()).isEqualTo("HEX_WEIGHT");
        assertThat(body.getValue().path("weight").asDouble()).isEqualTo(0.5);
    }

    private void accept() {
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenReturn(1L);
        when(clients.propose(eq(caller), anyString(), any())).thenReturn(json.readTree("""
                {"proposalId":"prop-a","status":"PENDING","duplicateOf":null}
                """));
    }

    private void evidence(String id, String player) {
        when(clients.query(caller, "/v1/cases/{id}", id)).thenReturn(json.readTree("""
                {"caseId":"%s","playerId":"%s","evidenceIds":["pos_a"]}
                """.formatted(id, player)));
    }
}
