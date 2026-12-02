package cityconquest.mockmcp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** The tools of contracts/mcp/tools.json; each ignores its arguments and returns canned/&lt;tool name&gt;.json. */
@Component
public class MockTools {

    private static String canned(String tool) {
        try {
            return new ClassPathResource("canned/" + tool + ".json").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @McpTool(name = "list_suspicion_cases", description = "Suspicion cases of one day with score at least minScore: rule hits, model score, feature summary, evidence IDs.")
    public String listSuspicionCases(@McpToolParam String day, @McpToolParam double minScore, @McpToolParam int limit) {
        return canned("list_suspicion_cases");
    }

    @McpTool(name = "get_player_movement_summary", description = "Aggregates only, per day for the last `days` days: distance, speed percentiles, jumps, accuracy profile, prior sanctions.")
    public String getPlayerMovementSummary(@McpToolParam String playerId, @McpToolParam int days) {
        return canned("get_player_movement_summary");
    }

    @McpTool(name = "get_hex_dominance", description = "Per hex between from and to, optionally within one region: share of time per team, captures, visits.")
    public String getHexDominance(@McpToolParam String from, @McpToolParam String to, @McpToolParam(required = false) String region) {
        return canned("get_hex_dominance");
    }

    @McpTool(name = "get_known_false_positive_zones", description = "Masked and noisy zones (tram corridors, old-town multipath areas) with their rules.")
    public String getKnownFalsePositiveZones() {
        return canned("get_known_false_positive_zones");
    }

    @McpTool(name = "list_proposals", description = "Proposals of the last sinceDays days, optionally with one status, and their outcomes.")
    public String listProposals(@McpToolParam(required = false) String status, @McpToolParam int sinceDays) {
        return canned("list_proposals");
    }

    @McpTool(name = "propose_sanction", description = "Proposes a sanction for up to 10 players, backed by suspicion cases. Files a proposal; a moderator approves it and game-ledger applies it.")
    public String proposeSanction(@McpToolParam List<String> playerIds, @McpToolParam String level,
            @McpToolParam List<String> caseIds, @McpToolParam String rationale, @McpToolParam(required = false) String dedupeKey) {
        return canned("propose_sanction");
    }

    @McpTool(name = "propose_case_dismissal", description = "Proposes dismissing up to 50 cases as one known false-positive pattern. Files a proposal; a moderator approves it and game-ledger applies it.")
    public String proposeCaseDismissal(@McpToolParam List<String> caseIds, @McpToolParam String pattern, @McpToolParam String rationale, @McpToolParam(required = false) String dedupeKey) {
        return canned("propose_case_dismissal");
    }

    @McpTool(name = "propose_detector_rule", description = "Proposes a new value for one detector rule parameter, optionally for one zone. Files a proposal; a moderator approves it and game-ledger applies it.")
    public String proposeDetectorRule(@McpToolParam String rule, @McpToolParam String parameter, @McpToolParam double newValue,
            @McpToolParam(required = false) String zone, @McpToolParam List<String> evidence, @McpToolParam(required = false) String dedupeKey) {
        return canned("propose_detector_rule");
    }

    @McpTool(name = "propose_hex_mask", description = "Proposes masking up to 30 hexes from play. Files a proposal; a moderator approves it and game-ledger applies it.")
    public String proposeHexMask(@McpToolParam List<String> hexes, @McpToolParam String reason, @McpToolParam List<String> evidence, @McpToolParam(required = false) String dedupeKey) {
        return canned("propose_hex_mask");
    }

    @McpTool(name = "propose_hex_weight", description = "Proposes a capture weight for up to 30 hexes until a given time. Files a proposal; a moderator approves it and game-ledger applies it.")
    public String proposeHexWeight(@McpToolParam List<String> hexes, @McpToolParam double weight, @McpToolParam String until,
            @McpToolParam List<String> evidence, @McpToolParam(required = false) String dedupeKey) {
        return canned("propose_hex_weight");
    }

    @McpTool(name = "propose_capture_hold", description = "Proposes ignoring one player's capture contributions for up to 10 minutes. Reversible, not a sanction; game-ledger auto-approves it within bounds.")
    public String proposeCaptureHold(@McpToolParam String playerId, @McpToolParam int minutes, @McpToolParam String caseId, @McpToolParam(required = false) String dedupeKey) {
        return canned("propose_capture_hold");
    }
}
