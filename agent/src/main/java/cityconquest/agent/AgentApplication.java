package cityconquest.agent;

import java.util.Map;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class AgentApplication {
    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }

    @Bean
    McpSyncHttpClientRequestCustomizer mcpBearer(@Value("${MCP_AUTH_TOKEN:}") String token) {
        return (request, method, uri, body, context) -> {
            if (!token.isBlank()) request.setHeader("Authorization", "Bearer " + token);
            if (context != null && context.get(RUN_ID) instanceof String runId) request.setHeader("X-Agent-Run-Id", runId);
        };
    }

    private static final String RUN_ID = "runId";

    /** The transport can build a request off the calling thread (after the lazy initialize), so the run ID rides in the transport context, read on the calling thread. */
    @Bean
    McpClientCustomizer<McpClient.SyncSpec> mcpRunId() {
        return (name, spec) -> spec.transportContextProvider(() -> {
            String runId = RuleLoop.RUN_ID.get();
            return runId == null ? McpTransportContext.EMPTY : McpTransportContext.create(Map.of(RUN_ID, runId));
        });
    }

    @Bean
    CannedChatModel chatModel(@Value("${agent.llm.mode}") String mode) {
        if (!"canned".equals(mode)) {
            throw new IllegalStateException("Only LLM_MODE=canned is supported in Week 1");
        }
        return new CannedChatModel();
    }
}
