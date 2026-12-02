package cityconquest.agent;

import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import org.slf4j.MDC;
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
            if (context == null) return;
            if (context.get(RuleLoop.RUN_ID) instanceof String runId) request.setHeader("X-Agent-Run-Id", runId);
            // W3C traceparent: the run's trace ID and a new non-zero span ID per request, sampled.
            if (context.get(RuleLoop.TRACE_ID) instanceof String traceId) {
                String spanId = HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
                request.setHeader("traceparent", "00-" + traceId + "-" + spanId + "-01");
            }
        };
    }

    /**
     * The transport can build a request off the calling thread (after the lazy initialize), so the run and trace IDs ride
     * in the transport context, read from the MDC on the calling thread.
     */
    @Bean
    McpClientCustomizer<McpClient.SyncSpec> mcpRunId() {
        return (name, spec) -> spec.transportContextProvider(() -> {
            String runId = MDC.get(RuleLoop.RUN_ID);
            String traceId = MDC.get(RuleLoop.TRACE_ID);
            return runId == null || traceId == null ? McpTransportContext.EMPTY
                    : McpTransportContext.create(Map.of(RuleLoop.RUN_ID, runId, RuleLoop.TRACE_ID, traceId));
        });
    }
}
