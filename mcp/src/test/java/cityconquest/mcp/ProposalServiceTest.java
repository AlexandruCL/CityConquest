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

    private void evidence(String id, String player) {
        when(clients.query(caller, "/v1/cases/{id}", id)).thenReturn(json.readTree("""
                {"caseId":"%s","playerId":"%s","evidenceIds":["pos_a"]}
                """.formatted(id, player)));
    }
}
