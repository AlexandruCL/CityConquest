package cityconquest.agent;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.agent.RuleLoop.Proposal;
import cityconquest.agent.RuleLoop.Run;

/**
 * The live capture-hold trigger (week_4_prompt.md section 3): a SuspicionRaised whose ruleHits hold TELEPORT and MOCK_FLAG
 * gets one propose_capture_hold of 10 minutes, once per player per UTC day, with no model. Stored as an agent_run with
 * trigger SIGNAL; it takes no run lease, so a manual run is never blocked. Bad records are logged and skipped.
 */
@Component
@ConditionalOnProperty(name = "agent.trigger.enabled", havingValue = "true")
public class CaptureHoldTrigger {
    static final String TOPIC = "fairplay.signals.v1";
    static final String GROUP = "cc-agent-trigger";
    static final String TOOL = "propose_capture_hold";
    private static final Logger log = LoggerFactory.getLogger(CaptureHoldTrigger.class);

    private final McpSyncClient mcp;
    private final AgentStore store;
    private final JsonMapper json;

    public CaptureHoldTrigger(List<McpSyncClient> mcpClients, AgentStore store, JsonMapper json) {
        this.mcp = mcpClients.getFirst();
        this.store = store;
        this.json = json;
    }

    @KafkaListener(topics = TOPIC, groupId = GROUP)
    public void onSignal(String value) {
        JsonNode n;
        try {
            n = json.readTree(value);
        } catch (RuntimeException e) {
            log.warn("trigger: skipped a record that is not JSON: {}", e.getMessage());
            return;
        }
        if (!"SuspicionRaised".equals(n.path("type").asString(""))) return;
        List<String> hits = n.path("ruleHits").valueStream().map(h -> h.asString("")).toList();
        if (!hits.contains("TELEPORT") || !hits.contains("MOCK_FLAG")) return;
        String playerId = n.path("playerId").asString("");
        String caseId = n.path("caseId").asString("");
        LocalDate day;
        try {
            day = n.hasNonNull("day") ? LocalDate.parse(n.path("day").asString())
                    : Instant.parse(n.path("occurredAt").asString()).atOffset(ZoneOffset.UTC).toLocalDate();
        } catch (RuntimeException e) {
            log.warn("trigger: skipped case {}: no day or occurredAt", caseId);
            return;
        }
        if (playerId.isBlank() || caseId.isBlank()) {
            log.warn("trigger: skipped a SuspicionRaised without playerId or caseId");
            return;
        }
        hold(playerId, caseId, day);
    }

    /** One mini-run: one propose_capture_hold unless the day's key is already linked. */
    void hold(String playerId, String caseId, LocalDate day) {
        String key = "hold:TELEPORT_MOCK:" + day + ":" + playerId;
        if (store.isLinked(key)) return;
        String runId = "run_" + UUID.randomUUID();
        String traceId = UUID.randomUUID().toString().replace("-", "");
        store.insertRun(runId, traceId, day, false, "SIGNAL");
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("playerId", playerId);
        args.put("minutes", 10);
        args.put("caseId", caseId);
        args.put("rationale", "Rule-only: TELEPORT and MOCK_FLAG on " + caseId + ".");
        args.put("dedupeKey", key);
        String proposalId = null, error = null;
        // the MCP transport sends X-Agent-Run-Id and traceparent from these; arena-mcp refuses a propose call without a run id
        MDC.put(RuleLoop.RUN_ID, runId);
        MDC.put(RuleLoop.TRACE_ID, traceId);
        try {
            CallToolResult result = mcp.callTool(new CallToolRequest(TOOL, args));
            String text = result.content().stream().filter(TextContent.class::isInstance)
                    .map(c -> ((TextContent) c).text()).collect(Collectors.joining("\n"));
            store.step(runId, "ACT", TOOL, args, text);
            if (Boolean.TRUE.equals(result.isError())) error = text;
            else proposalId = json.readTree(text).path("proposalId").asString(null);
        } catch (RuntimeException e) {
            error = String.valueOf(e.getMessage());
            store.step(runId, "ACT", TOOL, args, Map.of("error", error));
        } finally {
            MDC.remove(RuleLoop.RUN_ID);
            MDC.remove(RuleLoop.TRACE_ID);
        }
        if (proposalId != null) store.link(key, runId, TOOL, proposalId);
        else if (error == null) error = "No proposalId in the answer";
        Proposal p = new Proposal(TOOL, key, List.of(caseId), List.of(playerId), null, null,
                Map.of("playerId", playerId, "minutes", 10, "caseId", caseId),
                (String) args.get("rationale"), null, proposalId, error);
        String summary = proposalId != null ? "Capture hold " + proposalId + " for " + playerId : "Capture hold failed: " + error;
        store.finishRun(new Run(runId, traceId, proposalId != null ? "COMPLETED" : "FAILED", false, day.toString(), 1,
                List.of(), List.of(p), List.of(), List.of(), summary, "SIGNAL"));
        log.info("trigger: {}", summary);
    }
}
