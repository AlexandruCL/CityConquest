package cityconquest.stub;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * An MCP server with the read and propose tools of a run, answering the Week 3 canned data of the mock MCP;
 * start it with --stub.weight=false to leave propose_hex_weight out of tools/list.
 * Outside cityconquest.agent so the agent's component scan skips it.
 */
@Configuration
@EnableAutoConfiguration(exclude = { DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class })
public class McpStubApplication {

    /** Command-line arguments: the agent's application.yml would override plain default properties (server.port). */
    public static final String[] ARGS = {
            "--server.port=0",
            "--spring.ai.mcp.server.protocol=STATELESS",
            "--spring.ai.mcp.server.streamable-http.mcp-endpoint=/mcp",
            "--spring.ai.mcp.client.enabled=false",
            "--agent.mcp.url=http://unused"};

    /** The X-Agent-Run-Id of every request to /mcp ("-" when absent), in arrival order. */
    public static final List<String> RUN_ID_HEADERS = new CopyOnWriteArrayList<>();

    /** The traceparent of every request to /mcp ("-" when absent), in arrival order. */
    public static final List<String> TRACEPARENTS = new CopyOnWriteArrayList<>();

    /** list_suspicion_cases sleeps this long before answering. */
    public static volatile long delayMs = 0;

    /** When set, list_suspicion_cases counts `entered` down and waits (at most 5 s) for `hold`. */
    public static volatile CountDownLatch entered;
    public static volatile CountDownLatch hold;

    /** Includes each case's hexes while true; a test sets it to false for the "no hexes" skip. */
    public static volatile boolean caseHexes = true;

    /** The propose tools called, by name, in arrival order. */
    public static final List<String> PROPOSE_CALLS = new CopyOnWriteArrayList<>();
    /** The dedupeKey argument of each propose call, in call order. */
    public static final List<String> PROPOSE_KEYS = new CopyOnWriteArrayList<>();

    /** playerId|minutes|caseId|rationale of each propose_capture_hold call. */
    public static final List<String> HOLD_ARGS = new CopyOnWriteArrayList<>();

    // The Week 3 canned answers of agent-mock-mcp.
    static final String CASES = """
            { "cases": [
              { "caseId": "case_0193c8a1", "playerId": "pl_0417", "day": "2026-12-09",
                "ruleHits": ["TELEPORT", "MOCK_FLAG"], "modelScore": 0.97,
                "featureSummary": "jump 5.2 km in 8 s, mock flag on", "evidenceIds": ["pos_88213", "pos_88214"] },
              { "caseId": "case_0193c8b7", "playerId": "pl_1102", "day": "2026-12-09",
                "ruleHits": ["SPEED"], "modelScore": 0.81,
                "featureSummary": "38 km/h for 6 min on foot", "evidenceIds": ["pos_90122", "pos_90123"] },
              { "caseId": "case_0193c8d4", "playerId": "pl_0581", "day": "2026-12-09",
                "ruleHits": ["SPEED", "STEPS"], "modelScore": 0.76,
                "featureSummary": "31 km/h along the tram line, no steps", "evidenceIds": ["pos_93001", "pos_93002"],
                "zone": "tram_corridor", "hexes": ["891ec2a1d2bffff", "891ec2a1d2fffff"] },
              { "caseId": "case_0193c8c2", "playerId": "pl_0733", "day": "2026-12-09",
                "ruleHits": ["ACCURACY"], "modelScore": 0.62,
                "featureSummary": "accuracy above 60 m in the old town", "evidenceIds": ["pos_91007"], "zone": "old_town" }
            ] }""";

    static final String ZONES = """
            { "zones": [
              { "zone": "old_town", "rules": ["ACCURACY"] },
              { "zone": "tram_corridor", "rules": ["SPEED", "STEPS"] }
            ] }""";

    static final String DOMINANCE = """
            { "hexes": [
              { "h3": "891ec2a1d23ffff", "timeShare": { "BLUE": 0.96, "RED": 0.03, "GREEN": 0.01 }, "captures": 3, "visits": 41 },
              { "h3": "891ec2a1d27ffff", "timeShare": { "RED": 0.5, "BLUE": 0.1, "GREEN": 0.4 }, "captures": 1, "visits": 17 }
            ] }""";

    static final String PROPOSALS = """
            { "proposals": [
              { "proposalId": "prop_mock_0001", "status": "APPROVED", "outcome": "APPLIED", "proposalType": "SANCTION",
                "dedupeKey": "sanction:TELEPORT_MOCK:2026-11-01", "caseIds": ["case_0193b001"], "playerIds": ["pl_9001"],
                "occurredAt": "2026-11-01T04:00:00Z" },
              { "proposalId": "prop_mock_0002", "status": "REJECTED", "outcome": null, "proposalType": "SANCTION",
                "dedupeKey": "sanction:SPEED_CAPTURE:2026-11-01", "caseIds": ["case_0193b002"], "playerIds": ["pl_9002"],
                "occurredAt": "2026-11-01T04:00:00Z" }
            ] }""";

    private static String proposed(String tool, String dedupeKey) {
        PROPOSE_CALLS.add(tool);
        PROPOSE_KEYS.add(String.valueOf(dedupeKey));
        return "{\"proposalId\":\"prop_" + java.util.UUID.randomUUID() + "\"}";
    }

    @Component
    public static class Tools {
        @McpTool(name = "list_suspicion_cases", description = "Four canned cases.")
        public String listSuspicionCases(@McpToolParam String day, @McpToolParam double minScore, @McpToolParam int limit) throws InterruptedException {
            if (delayMs > 0) {
                Thread.sleep(delayMs);
            }
            CountDownLatch e = entered;
            CountDownLatch h = hold;
            if (e != null) {
                e.countDown();
            }
            if (h != null) {
                h.await(5, TimeUnit.SECONDS);
            }
            return caseHexes ? CASES : CASES.replaceAll(",\\s*\"hexes\":\\s*\\[[^\\]]*\\]", "");
        }

        @McpTool(name = "propose_sanction", description = "Accepts a sanction proposal.")
        public String proposeSanction(@McpToolParam java.util.List<String> playerIds, @McpToolParam String level,
                @McpToolParam java.util.List<String> caseIds, @McpToolParam String rationale, @McpToolParam(required = false) String dedupeKey) {
            return proposed("propose_sanction", dedupeKey);
        }

        @McpTool(name = "propose_case_dismissal", description = "Accepts a dismissal proposal.")
        public String proposeDismissal(@McpToolParam String pattern, @McpToolParam java.util.List<String> caseIds,
                @McpToolParam String rationale, @McpToolParam(required = false) String dedupeKey) {
            return proposed("propose_case_dismissal", dedupeKey);
        }

        @McpTool(name = "propose_detector_rule", description = "Accepts a detector rule proposal.")
        public String proposeRule(@McpToolParam String rule, @McpToolParam String parameter, @McpToolParam double newValue,
                @McpToolParam(required = false) String zone, @McpToolParam java.util.List<String> evidence, @McpToolParam(required = false) String dedupeKey) {
            return proposed("propose_detector_rule", dedupeKey);
        }

        @McpTool(name = "propose_hex_mask", description = "Accepts a hex mask proposal.")
        public String proposeMask(@McpToolParam java.util.List<String> hexes, @McpToolParam String reason,
                @McpToolParam java.util.List<String> evidence, @McpToolParam(required = false) String dedupeKey) {
            return proposed("propose_hex_mask", dedupeKey);
        }

        @McpTool(name = "propose_capture_hold", description = "Accepts a capture hold proposal.")
        public String proposeHold(@McpToolParam String playerId, @McpToolParam int minutes, @McpToolParam String caseId,
                @McpToolParam(required = false) String rationale, @McpToolParam(required = false) String dedupeKey) {
            HOLD_ARGS.add(playerId + "|" + minutes + "|" + caseId + "|" + rationale);
            return proposed("propose_capture_hold", dedupeKey);
        }

        @McpTool(name = "get_known_false_positive_zones", description = "Two canned zones.")
        public String zones() {
            return ZONES;
        }

        @McpTool(name = "get_hex_dominance", description = "One hex above 0.90.")
        public String hexDominance(@McpToolParam String from, @McpToolParam String to) {
            return DOMINANCE;
        }

        @McpTool(name = "list_proposals", description = "Two canned proposals.")
        public String listProposals(@McpToolParam int sinceDays) {
            return PROPOSALS;
        }
    }

    /** Its own component so a context started with --stub.weight=false does not offer propose_hex_weight in tools/list. */
    @Component
    @ConditionalOnProperty(name = "stub.weight", havingValue = "true", matchIfMissing = true)
    public static class WeightTool {
        @McpTool(name = "propose_hex_weight", description = "Accepts a hex weight proposal.")
        public String proposeWeight(@McpToolParam java.util.List<String> hexes, @McpToolParam double weight, @McpToolParam String until,
                @McpToolParam java.util.List<String> evidence, @McpToolParam(required = false) String dedupeKey) {
            return proposed("propose_hex_weight", dedupeKey);
        }
    }

    @Component
    public static class RunIdRecorder implements Filter {
        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
            if (request instanceof HttpServletRequest http && http.getRequestURI().equals("/mcp")) {
                String id = http.getHeader("X-Agent-Run-Id");
                RUN_ID_HEADERS.add(id == null ? "-" : id);
                String tp = http.getHeader("traceparent");
                TRACEPARENTS.add(tp == null ? "-" : tp);
            }
            chain.doFilter(request, response);
        }
    }
}
