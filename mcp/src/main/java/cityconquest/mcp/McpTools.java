package cityconquest.mcp;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class McpTools {
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};

    @Bean List<SyncToolSpecification> arenaTools(JsonMapper json, ArenaClients clients, ProposalService proposals,
            @Value("${arena.proposal-types}") Set<String> proposalTypes) throws IOException {
        var registrations = new ArrayList<SyncToolSpecification>();
        try (var input = new ClassPathResource("contracts/tools.json").getInputStream()) {
            for (var spec : json.readTree(input)) {
                String name = spec.path("name").asText();
                boolean read = "read".equals(spec.path("kind").asText());
                if (!read && !proposalTypes.contains(ProposalService.TYPES.get(name))) continue;
                Tool tool = Tool.builder().name(name).description(spec.path("description").asText())
                        .inputSchema(json.convertValue(spec.path("inputSchema"), OBJECT))
                        .outputSchema(json.convertValue(spec.path("outputSchema"), OBJECT)).build();
                registrations.add(new SyncToolSpecification(tool, (context, request) -> {
                    if (!(context.get("caller") instanceof McpApplication.Caller caller)
                            || !caller.has(read ? "mcp:read" : "mcp:propose")) return error("Insufficient scope");
                    var args = json.valueToTree(request.arguments() == null ? Map.of() : request.arguments());
                    try {
                        JsonNode answer = read ? readTool(clients, json, caller, name, args) : proposals.submit(caller, name, args);
                        if (answer == null) return error("Invalid response from upstream service");
                        return CallToolResult.builder().structuredContent(json.convertValue(answer, OBJECT))
                                .addTextContent(answer.toString()).isError(false).build();
                    } catch (IllegalArgumentException | java.time.DateTimeException e) {
                        return error(e.getMessage());
                    } catch (RestClientException | org.springframework.dao.DataAccessException e) {
                        return error("A required upstream service is unavailable or rejected the request");
                    }
                }));
            }
        }
        return List.copyOf(registrations);
    }

    private JsonNode readTool(ArenaClients clients, JsonMapper json, McpApplication.Caller caller,
            String name, JsonNode args) {
        return switch (name) {
            case "list_suspicion_cases" -> json.createObjectNode().set("cases", clients.query(caller,
                    "/v1/cases?day={day}&minScore={score}&limit={limit}", date(args, "day"), args.path("minScore").asDouble(),
                    args.path("limit").asInt()));
            case "get_player_movement_summary" -> clients.query(caller, "/v1/players/{id}/movement?days={days}",
                    ProposalService.identifier(args.path("playerId").asText()), args.path("days").asInt());
            case "get_hex_dominance" -> json.createObjectNode().set("hexes", clients.query(caller,
                    "/v1/stats/dominance?from={from}&to={to}&region={region}&limit=200",
                    date(args, "from"), date(args, "to"), args.path("region").asText("")));
            case "get_known_false_positive_zones" -> {
                JsonNode zones = clients.query(caller, "/v1/detector/false-positive-zones");
                clients.detectorOverrides().ifPresent(o -> ((tools.jackson.databind.node.ObjectNode) zones).set("detectorOverrides", o));
                yield zones;
            }
            case "list_proposals" -> {
                int days = args.path("sinceDays").asInt(-1);
                if (days < 1 || days > 90) throw new IllegalArgumentException("sinceDays must be in [1,90]");
                yield json.createObjectNode().set("proposals", clients.query(caller,
                        "/v1/proposals?status={status}&sinceDays={days}&limit=200", args.path("status").asText(""), days));
            }
            default -> throw new IllegalArgumentException("Unknown read tool");
        };
    }

    private static String date(JsonNode args, String field) {
        return LocalDate.parse(args.path(field).asText()).toString();
    }

    private static CallToolResult error(String reason) {
        return CallToolResult.builder().addTextContent(reason).isError(true).build();
    }
}
