package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.agent.RuleLoop.Proposal;
import cityconquest.agent.RuleLoop.Run;

/** The loop's rules against a fake MCP client: the four reads answer from the test, propose calls are recorded. */
class RuleLoopTest {

    private static final LocalDate DAY = LocalDate.parse("2026-12-09");
    private static final String ZONES = "{\"zones\":[{\"zone\":\"tram_line_1\",\"rules\":[\"SPEED\"]},"
            + "{\"zone\":\"old_town\",\"rules\":[\"ACCURACY\",\"TELEPORT\"]}]}";

    private final List<CallToolRequest> calls = java.util.Collections.synchronizedList(new ArrayList<>());
    private Function<CallToolRequest, CallToolResult> propose = r -> ok("{\"proposalId\":\"prop_1\"}");

    private static CallToolResult ok(String text) {
        return CallToolResult.builder().addTextContent(text).isError(false).build();
    }

    private static String kase(String id, String player, double score, String zone, String... hits) {
        String rules = String.join(",", Arrays.stream(hits).map(h -> "\"" + h + "\"").toList());
        return "{\"caseId\":\"" + id + "\",\"playerId\":\"" + player + "\",\"ruleHits\":[" + rules + "],\"modelScore\":" + score
                + ",\"evidenceIds\":[\"pos_" + id + "\"]" + (zone == null ? "" : ",\"zone\":\"" + zone + "\"") + "}";
    }

    private Run runWithZones(boolean dryRun, String zones, String... cases) {
        McpSyncClient client = mock(McpSyncClient.class);
        when(client.listTools()).thenReturn(OfferedTools.except());
        when(client.callTool(any(CallToolRequest.class))).thenAnswer(inv -> {
            CallToolRequest r = inv.getArgument(0);
            calls.add(r);
            return switch (r.name()) {
                case "list_suspicion_cases" -> ok("{\"cases\":[" + String.join(",", cases) + "]}");
                case "get_known_false_positive_zones" -> ok(zones);
                case "get_hex_dominance" -> ok("{\"hexes\":[]}");
                case "list_proposals" -> ok("{\"proposals\":[]}");
                default -> propose.apply(r);
            };
        });
        return new RuleLoop(List.of(client), JsonMapper.builder().build(), Duration.ofSeconds(5)).run("run_test", DAY, dryRun);
    }

    private Run run(boolean dryRun, String... cases) {
        return runWithZones(dryRun, ZONES, cases);
    }

    private List<CallToolRequest> proposeCalls() {
        return calls.stream().filter(c -> c.name().startsWith("propose_")).toList();
    }

    @Test
    void teleportWithMockFlagIsSuspended() {
        Run run = run(true, kase("c1", "p1", 0.5, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).hasSize(1);
        Proposal p = run.proposals().getFirst();
        assertThat(p.tool()).isEqualTo("propose_sanction");
        assertThat(p.level()).isEqualTo("SUSPEND_24H");
        assertThat(p.dedupeKey()).isEqualTo("sanction:TELEPORT_MOCK:2026-12-09");
        assertThat(p.caseIds()).containsExactly("c1");
        assertThat(run.unclear()).isEmpty();
    }

    @Test
    void speedOnlyBelowThresholdIsUnclear() {
        Run run = run(true, kase("c1", "p1", 0.81, null, "SPEED"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.unclear()).containsExactly("c1");
    }

    @Test
    void speedOnlyWithScore95IsWarned() {
        Run run = run(true, kase("c1", "p1", 0.95, null, "SPEED"));

        assertThat(run.proposals()).hasSize(1);
        assertThat(run.proposals().getFirst().tool()).isEqualTo("propose_sanction");
        assertThat(run.proposals().getFirst().level()).isEqualTo("WARN");
        assertThat(run.unclear()).isEmpty();
    }

    @Test
    void caseInZoneWithMatchingRulesIsDismissed() {
        Run run = run(true, kase("c1", "p1", 0.62, "old_town", "ACCURACY"));

        assertThat(run.proposals()).hasSize(1);
        Proposal p = run.proposals().getFirst();
        assertThat(p.tool()).isEqualTo("propose_case_dismissal");
        assertThat(p.pattern()).isEqualTo("OLD_TOWN_MULTIPATH");
        assertThat(p.dedupeKey()).isEqualTo("dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-09");
    }

    @Test
    void caseInZoneWithOtherRuleIsNotDismissed() {
        // SPEED is not a rule of old_town, so nothing dismisses it: SPEED_CAPTURE, zone null, a rule-only sanction.
        Run run = run(true, kase("c1", "p1", 0.99, "old_town", "SPEED"));

        assertThat(run.proposals()).extracting(Proposal::tool).containsExactly("propose_sanction");
        assertThat(run.proposals().getFirst().level()).isEqualTo("WARN");
        assertThat(run.proposals().getFirst().dedupeKey()).isEqualTo("sanction:SPEED_CAPTURE:2026-12-09");
        assertThat(run.unclear()).isEmpty();
    }

    @Test
    void caseWithoutZoneIsOutsideEveryZone() {
        // tram_line_1 allows SPEED and old_town allows ACCURACY, but without a zone neither dismisses.
        Run run = run(true, kase("c1", "p1", 0.97, null, "SPEED"), kase("c2", "p2", 0.62, null, "ACCURACY"));

        assertThat(run.proposals()).extracting(Proposal::tool).containsExactly("propose_sanction");
        assertThat(run.proposals().getFirst().level()).isEqualTo("WARN");
        assertThat(run.unclear()).containsExactly("c2");
    }

    @Test
    void atMostEightProposals() {
        StringBuilder zones = new StringBuilder("{\"zones\":[");
        List<String> cases = new ArrayList<>();
        cases.add(kase("sanction", "ps", 0.97, null, "TELEPORT", "MOCK_FLAG"));
        for (int i = 1; i <= 9; i++) {
            zones.append(i > 1 ? "," : "").append("{\"zone\":\"z").append(i).append("\",\"rules\":[\"ACCURACY\"]}");
            cases.add(kase("d" + i, "p" + i, 0.5, "z" + i, "ACCURACY"));
        }
        zones.append("]}");

        Run run = runWithZones(false, zones.toString(), cases.toArray(String[]::new));

        assertThat(run.proposals()).hasSize(8);
        assertThat(run.proposals().getFirst().tool()).isEqualTo("propose_sanction");
        assertThat(proposeCalls()).hasSize(8);
        assertThat(run.unclear()).containsExactly("d8", "d9");
    }

    @Test
    void sanctionPlayersAreExactlyCasePlayers() {
        Run run = run(false,
                kase("c1", "pl_a", 0.97, null, "TELEPORT", "MOCK_FLAG"),
                kase("c2", "pl_b", 0.97, null, "TELEPORT", "MOCK_FLAG"),
                kase("c3", "pl_a", 0.97, null, "TELEPORT", "MOCK_FLAG"),
                kase("c4", "pl_other", 0.81, null, "SPEED"));

        assertThat(run.proposals()).hasSize(1);
        assertThat(run.proposals().getFirst().caseIds()).containsExactly("c1", "c2", "c3");
        assertThat(run.proposals().getFirst().playerIds()).containsExactly("pl_a", "pl_b");
        Map<String, Object> args = proposeCalls().getFirst().arguments();
        assertThat(args.get("playerIds")).isEqualTo(List.of("pl_a", "pl_b"));
    }

    @Test
    void dryRunCallsNoProposeTool() {
        Run run = run(true, kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.dryRun()).isTrue();
        assertThat(run.proposals()).hasSize(1);
        assertThat(run.proposals().getFirst().proposalId()).isNull();
        assertThat(proposeCalls()).isEmpty();
        assertThat(calls).extracting(CallToolRequest::name).containsExactlyInAnyOrder(
                "list_suspicion_cases", "get_known_false_positive_zones", "get_hex_dominance", "list_proposals");
    }

    @Test
    void proposeErrorKeepsProposalWithError() {
        propose = r -> CallToolResult.builder().addTextContent("Ledger proposal API is disabled").isError(true).build();

        Run run = run(false, kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.status()).isEqualTo("COMPLETED");
        assertThat(run.proposals()).hasSize(1);
        assertThat(run.proposals().getFirst().proposalId()).isNull();
        assertThat(run.proposals().getFirst().error()).isEqualTo("Ledger proposal API is disabled");
    }

    private static RuleLoop.Plan rulePlan(String zone, double newValue) {
        java.util.Map<String, Object> args = new java.util.LinkedHashMap<>();
        args.put("rule", "TELEPORT");
        args.put("parameter", "accuracyGateM");
        args.put("newValue", newValue);
        args.put("zone", zone);
        return new RuleLoop.Plan("rule", "rule:OLD_TOWN_MULTIPATH@old_town:2026-12-09", List.of(), null, "OLD_TOWN_MULTIPATH", args, "r", "recorded");
    }

    @Test
    void ruleAlreadyInForceIsSkippedAsAlreadyApplied() {
        java.util.Map<String, java.util.Map<String, Double>> overrides = java.util.Map.of("old_town", java.util.Map.of("accuracyGateM", 30.0));

        assertThat(RuleLoop.alreadyApplied(rulePlan("old_town", 30), overrides)).isTrue();
        assertThat(RuleLoop.alreadyApplied(rulePlan("old_town", 35), overrides)).as("another value").isFalse();
        assertThat(RuleLoop.alreadyApplied(rulePlan("tram_corridor", 30), overrides)).as("another zone").isFalse();
        assertThat(RuleLoop.alreadyApplied(rulePlan(null, 30), java.util.Map.of("*", java.util.Map.of("accuracyGateM", 30.0))))
                .as("every zone is *").isTrue();
        assertThat(RuleLoop.alreadyApplied(rulePlan("old_town", 30), java.util.Map.of())).as("no overrides").isFalse();
    }

    @Test
    void captureHoldOnTheSameCaseDoesNotBlockTheSanction() {
        RuleLoop.Case c = new RuleLoop.Case("case_1", "night_0001", List.of("TELEPORT", "MOCK_FLAG"), 0.97, null, "jump", List.of("pos_1"), null);
        RuleLoop.Plan sanction = new RuleLoop.Plan("sanction", "sanction:TELEPORT_MOCK:2026-12-06", List.of(c), "SUSPEND_24H",
                "TELEPORT_MOCK", java.util.Map.of(), "r", "recorded");
        RuleLoop.Listed hold = new RuleLoop.Listed("CAPTURE_HOLD", "APPLIED", "hold:TELEPORT_MOCK:2026-12-06:night_0001",
                List.of("case_1"), null, null, java.time.Instant.parse("2026-12-06T01:53:03Z"));
        RuleLoop.Listed dismissal = new RuleLoop.Listed("CASE_DISMISSAL", "PENDING", "dismiss:X:2026-12-06",
                List.of("case_1"), null, "X", java.time.Instant.parse("2026-12-06T01:54:00Z"));

        assertThat(RuleLoop.duplicate(sanction, List.of(hold))).isFalse();
        assertThat(RuleLoop.duplicate(sanction, List.of(hold, dismissal))).as("any other type on the case still counts").isTrue();
    }
}
