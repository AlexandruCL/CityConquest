package cityconquest.stub;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/** An MCP server with one tool, list_suspicion_cases, returning two cases. Outside cityconquest.agent so the agent's component scan skips it. */
@Configuration
@EnableAutoConfiguration
public class McpStubApplication {

    /** Command-line arguments: the agent's application.yml would override plain default properties (server.port). */
    public static final String[] ARGS = {
            "--server.port=0",
            "--spring.ai.mcp.server.protocol=STATELESS",
            "--spring.ai.mcp.server.streamable-http.mcp-endpoint=/mcp",
            "--spring.ai.mcp.client.enabled=false",
            "--agent.mcp.url=http://unused"};

    @Component
    public static class Tools {
        @McpTool(name = "list_suspicion_cases", description = "Two cases.")
        public String listSuspicionCases(@McpToolParam String day, @McpToolParam double minScore, @McpToolParam int limit) {
            return "{\"cases\":[{\"caseId\":\"case_0193c8a1\"},{\"caseId\":\"case_0193c8b7\"}]}";
        }
    }
}
