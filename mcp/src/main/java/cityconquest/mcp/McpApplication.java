package cityconquest.mcp;

import java.util.Map;

import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import org.springframework.ai.mcp.server.webmvc.autoconfigure.McpServerStatelessWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.databind.json.JsonMapper;

@SpringBootApplication(exclude = McpServerStatelessWebMvcAutoConfiguration.class)
public class McpApplication {
    public static void main(String[] args) { SpringApplication.run(McpApplication.class, args); }

    @Bean WebMvcStatelessServerTransport transport(JsonMapper json) {
        return WebMvcStatelessServerTransport.builder()
                .jsonMapper(new JacksonMcpJsonMapper(json)).messageEndpoint("/mcp")
                .contextExtractor(request -> {
                    var principal = (Authentication) request.servletRequest().getUserPrincipal();
                    if (principal == null) return McpTransportContext.EMPTY;
                    return McpTransportContext.create(Map.of("caller", new Caller(
                            principal, request.headers().firstHeader(HttpHeaders.AUTHORIZATION),
                            request.headers().firstHeader("X-Agent-Run-Id"))));
                }).build();
    }

    @Bean RouterFunction<ServerResponse> routes(WebMvcStatelessServerTransport transport) {
        return transport.getRouterFunction();
    }

    record Caller(Authentication principal, String authorization, String runId) {
        boolean has(String scope) {
            return principal.getAuthorities().stream()
                    .anyMatch(authority -> authority.getAuthority().equals("SCOPE_" + scope));
        }
    }
}
