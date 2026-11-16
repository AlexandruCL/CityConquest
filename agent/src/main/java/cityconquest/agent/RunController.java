package cityconquest.agent;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class RunController {

    public record RunRequest(Boolean dryRun) {}

    public record Run(String runId, String status, boolean dryRun, int caseCount, String summary) {}

    // shortcut: runs live in memory and are lost on restart; agentdb holds them from Week 2.
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private final McpSyncClient mcp;
    private final ChatClient chat;
    private final JsonMapper json;

    public RunController(List<McpSyncClient> mcpClients, ChatClient.Builder chat, JsonMapper json) {
        this.mcp = mcpClients.getFirst();
        this.chat = chat.build();
        this.json = json;
    }

    @PostMapping("/v1/runs")
    @ResponseStatus(HttpStatus.CREATED)
    public Run create(@RequestBody(required = false) RunRequest request) {
        if (request == null || !Boolean.TRUE.equals(request.dryRun())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only dryRun=true is supported in Week 1");
        }
        int caseCount = countCases();
        String summary = chat.prompt().user("Review the " + caseCount + " cases listed for yesterday.").call().content();
        Run run = new Run("run_" + UUID.randomUUID(), "COMPLETED", true, caseCount, summary);
        runs.put(run.runId(), run);
        return run;
    }

    @GetMapping("/v1/runs/{id}")
    public Run get(@PathVariable String id) {
        Run run = runs.get(id);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Run " + id + " not found");
        }
        return run;
    }

    private int countCases() {
        try {
            CallToolResult result = mcp.callTool(new CallToolRequest("list_suspicion_cases", Map.of(
                    "day", LocalDate.now(ZoneOffset.UTC).minusDays(1).toString(), "minScore", 0.5, "limit", 200)));
            if (Boolean.TRUE.equals(result.isError()) || !(result.content().getFirst() instanceof TextContent text)) {
                throw new IllegalStateException("list_suspicion_cases failed: " + result.content());
            }
            JsonNode cases = json.readTree(text.text()).get("cases");
            if (cases == null || !cases.isArray()) {
                throw new IllegalStateException("list_suspicion_cases returned no cases array");
            }
            return cases.size();
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MCP server unavailable", e);
        }
    }
}
