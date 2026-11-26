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
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * An MCP server with the four read tools of a run, answering the mock MCP's canned cases and zones.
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

    /** list_suspicion_cases sleeps this long before answering. */
    public static volatile long delayMs = 0;

    /** When set, list_suspicion_cases counts `entered` down and waits (at most 5 s) for `hold`. */
    public static volatile CountDownLatch entered;
    public static volatile CountDownLatch hold;

    static final String CASES = """
            { "cases": [
              { "caseId": "case_0193c8a1", "playerId": "pl_0417", "day": "2026-12-09",
                "ruleHits": ["TELEPORT", "MOCK_FLAG"], "modelScore": 0.97,
                "featureSummary": "jump 5.2 km in 8 s, mock flag on", "evidenceIds": ["pos_88213", "pos_88214"] },
              { "caseId": "case_0193c8b7", "playerId": "pl_1102", "day": "2026-12-09",
                "ruleHits": ["SPEED"], "modelScore": 0.81,
                "featureSummary": "38 km/h for 6 min on foot", "evidenceIds": ["pos_90122", "pos_90123"] },
              { "caseId": "case_0193c8c2", "playerId": "pl_0733", "day": "2026-12-09",
                "ruleHits": ["ACCURACY"], "modelScore": 0.62,
                "featureSummary": "accuracy above 60 m in the old town", "evidenceIds": ["pos_91007"], "zone": "old_town" }
            ] }""";

    static final String ZONES = """
            { "zones": [
              { "zone": "tram_line_1", "rules": ["SPEED"] },
              { "zone": "old_town", "rules": ["ACCURACY", "TELEPORT"] }
            ] }""";

    @Component
    public static class Tools {
        @McpTool(name = "list_suspicion_cases", description = "Three canned cases.")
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
            return CASES;
        }

        @McpTool(name = "propose_sanction", description = "Accepts a sanction proposal.")
        public String proposeSanction(@McpToolParam java.util.List<String> playerIds, @McpToolParam String level,
                @McpToolParam java.util.List<String> caseIds, @McpToolParam String rationale) {
            return "{\"proposalId\":\"prop_" + java.util.UUID.randomUUID() + "\"}";
        }

        @McpTool(name = "propose_case_dismissal", description = "Accepts a dismissal proposal.")
        public String proposeDismissal(@McpToolParam String pattern, @McpToolParam java.util.List<String> caseIds,
                @McpToolParam String rationale) {
            return "{\"proposalId\":\"prop_" + java.util.UUID.randomUUID() + "\"}";
        }

        @McpTool(name = "get_known_false_positive_zones", description = "Two canned zones.")
        public String zones() {
            return ZONES;
        }

        @McpTool(name = "get_hex_dominance", description = "No hexes.")
        public String hexDominance(@McpToolParam String from, @McpToolParam String to) {
            return "{\"hexes\":[]}";
        }

        @McpTool(name = "list_proposals", description = "No proposals.")
        public String listProposals(@McpToolParam int sinceDays) {
            return "{\"proposals\":[]}";
        }
    }

    @Component
    public static class RunIdRecorder implements Filter {
        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
            if (request instanceof HttpServletRequest http && http.getRequestURI().equals("/mcp")) {
                String id = http.getHeader("X-Agent-Run-Id");
                RUN_ID_HEADERS.add(id == null ? "-" : id);
            }
            chain.doFilter(request, response);
        }
    }
}
