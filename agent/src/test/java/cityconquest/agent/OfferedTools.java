package cityconquest.agent;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;

/** The tools/list answer of a fake MCP client: the five propose tools the agent files, minus the ones a test drops. */
final class OfferedTools {

    static final List<String> PROPOSE = List.of("propose_sanction", "propose_case_dismissal", "propose_detector_rule",
            "propose_hex_mask", "propose_hex_weight");

    private OfferedTools() {}

    static ListToolsResult except(String... dropped) {
        Set<String> drop = Set.of(dropped);
        return new ListToolsResult(PROPOSE.stream().filter(n -> !drop.contains(n))
                .map(n -> Tool.builder().name(n).inputSchema(Map.of("type", "object")).build()).toList(), null);
    }
}
