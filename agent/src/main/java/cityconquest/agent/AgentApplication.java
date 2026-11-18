package cityconquest.agent;

import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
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
        };
    }

    @Bean
    CannedChatModel chatModel(@Value("${agent.llm.mode}") String mode) {
        if (!"canned".equals(mode)) {
            throw new IllegalStateException("Only LLM_MODE=canned is supported in Week 1");
        }
        return new CannedChatModel();
    }
}
