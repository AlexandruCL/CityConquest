package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.agent.Diagnosis.Verdict;
import cityconquest.agent.ProviderChain.Cluster;
import cityconquest.agent.ProviderChain.Result;
import cityconquest.agent.RuleLoop.Proposal;
import cityconquest.agent.RuleLoop.Run;
import cityconquest.agent.RuleLoop.Skipped;

/** The Week 3 validator and the proposal cap of RuleLoop, with the model's reply set by each test and a fake MCP client. */
class ValidatorTest {

    private static final LocalDate DAY = LocalDate.parse("2026-12-09");
    private static final String ZONES = "{\"zones\":[{\"zone\":\"old_town\",\"rules\":[\"ACCURACY\"]}]}";
    private static final String KEY_SANCTION = "sanction:TELEPORT_MOCK:2026-12-09";
    private static final String KEY_DISMISS = "dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-09";

    private String listed = "";
    private String zones = ZONES;
    private String dominance = "{\"hexes\":[]}";
    private final List<CallToolRequest> calls = Collections.synchronizedList(new ArrayList<>());
    /** The model's reply per cluster; the default is the rule-only verdict. */
    private Function<Cluster, Diagnosis> reply = ProviderChain::ruleOnlyVerdict;

    private static String kase(String id, String player, double score, String zone, String... hits) {
        String rules = String.join(",", Arrays.stream(hits).map(h -> "\"" + h + "\"").toList());
        return "{\"caseId\":\"" + id + "\",\"playerId\":\"" + player + "\",\"ruleHits\":[" + rules + "],\"modelScore\":" + score
                + ",\"featureSummary\":\"f\",\"evidenceIds\":[\"pos_" + id + "\"]"
                + (zone == null ? "" : ",\"zone\":\"" + zone + "\"") + "}";
    }

    private static String entry(String status, String type, String key, String caseIds, String playerIds, String pattern, String at) {
        return "{\"proposalId\":\"prop_x\",\"status\":\"" + status + "\",\"proposalType\":\"" + type + "\",\"dedupeKey\":\"" + key
                + "\",\"caseIds\":[" + caseIds + "],\"playerIds\":[" + playerIds + "]"
                + (pattern == null ? "" : ",\"pattern\":\"" + pattern + "\"") + ",\"occurredAt\":\"" + at + "\"}";
    }

    private static Diagnosis diag(String pattern, Verdict verdict, String action, String level, String... evidence) {
        return new Diagnosis(pattern, verdict, action, level, List.of(evidence), List.of(), "r");
    }

    private static Diagnosis cheating(Cluster c) {
        return diag(c.pattern(), Verdict.LIKELY_CHEATING, "SANCTION", null);
    }

    private static Diagnosis dismiss(Cluster c) {
        return diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS", null);
    }

    private static CallToolResult ok(String text) {
        return CallToolResult.builder().addTextContent(text).isError(false).build();
    }

    private static String oldTownCase() {
        return kase("c1", "p1", 0.62, "old_town", "ACCURACY");
    }

    private Run run(String... cases) {
        McpSyncClient client = mock(McpSyncClient.class);
        when(client.listTools()).thenReturn(OfferedTools.except());
        when(client.callTool(any(CallToolRequest.class))).thenAnswer(inv -> {
            CallToolRequest r = inv.getArgument(0);
            calls.add(r);
            return ok(switch (r.name()) {
                case "list_suspicion_cases" -> "{\"cases\":[" + String.join(",", cases) + "]}";
                case "get_known_false_positive_zones" -> zones;
                case "get_hex_dominance" -> dominance;
                case "list_proposals" -> "{\"proposals\":[" + listed + "]}";
                default -> "{\"proposalId\":\"prop_1\"}";
            });
        });
        ProviderChain chain = mock(ProviderChain.class);
        ProviderChain.Session session = mock(ProviderChain.Session.class);
        when(chain.start()).thenReturn(session);
        when(session.diagnose(any(Cluster.class))).thenAnswer(inv -> new Result(reply.apply(inv.getArgument(0)), "fake", List.of()));
        return new RuleLoop(List.of(client), JsonMapper.builder().build(), Duration.ofSeconds(5), null, chain).run("run_test", DAY, true);
    }

    @Test
    void sanctionNeedsTwoHitsOrScore95() {
        reply = ValidatorTest::cheating;

        Run run = run(kase("c1", "p1", 0.94, null, "SPEED"), kase("c2", "p2", 0.95, null, "SPEED"),
                kase("c3", "p3", 0.70, null, "SPEED", "STEPS"));

        assertThat(run.proposals()).singleElement().satisfies(p -> {
            assertThat(p.tool()).isEqualTo("propose_sanction");
            assertThat(p.caseIds()).containsExactly("c2", "c3");
            assertThat(p.playerIds()).containsExactly("p2", "p3");
        });
        assertThat(run.unclear()).containsExactly("c1");
    }

    @Test
    void teleportMockAtScore094WithTwoHitsIsSanctioned() {
        reply = ValidatorTest::cheating;

        Run run = run(kase("c1", "p1", 0.94, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).singleElement().satisfies(p -> {
            assertThat(p.dedupeKey()).isEqualTo(KEY_SANCTION);
            assertThat(p.level()).isEqualTo("SUSPEND_24H");
        });
        assertThat(run.unclear()).isEmpty();
    }

    @Test
    void actionOutsideAllowedActionsIsUnclear() {
        // DISMISS is not an allowed action of TELEPORT_MOCK.
        reply = c -> diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS", null);

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.unclear()).containsExactly("c1");
    }

    @Test
    void sanctionWithFalsePositiveVerdictIsUnclear() {
        reply = c -> diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "SANCTION", null);

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.unclear()).containsExactly("c1");
    }

    @Test
    void unknownEvidenceIdIsUnclear() {
        reply = c -> diag(c.pattern(), Verdict.LIKELY_CHEATING, "SANCTION", null, "pos_not_in_the_case");

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.unclear()).containsExactly("c1");

        // The same reply naming the case's own evidence ID is accepted.
        reply = c -> diag(c.pattern(), Verdict.LIKELY_CHEATING, "SANCTION", null, "pos_c1");
        assertThat(run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG")).proposals()).hasSize(1);
    }

    @Test
    void modelCannotRaiseLevel() {
        // SPEED_CAPTURE is WARN by pattern; a reply asking for more must not file a suspension.
        reply = c -> diag(c.pattern(), Verdict.LIKELY_CHEATING, "SANCTION", "SUSPEND_24H");

        Run run = run(kase("c1", "p1", 0.97, null, "SPEED"));

        assertThat(run.proposals()).extracting(Proposal::level).doesNotContain("SUSPEND_24H", "SUSPEND_7D");

        // Without a level the pattern's own level stands.
        reply = ValidatorTest::cheating;
        assertThat(run(kase("c1", "p1", 0.97, null, "SPEED")).proposals()).extracting(Proposal::level).containsExactly("WARN");
        assertThat(run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG")).proposals()).extracting(Proposal::level)
                .containsExactly("SUSPEND_24H");
    }

    @Test
    void modelMayLowerToWarn() {
        reply = c -> diag(c.pattern(), Verdict.LIKELY_CHEATING, "SANCTION", "WARN");

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).singleElement().satisfies(p -> {
            assertThat(p.dedupeKey()).isEqualTo(KEY_SANCTION);
            assertThat(p.level()).isEqualTo("WARN");
        });
    }

    @Test
    void openProposalWithSameKeyIsDuplicate() {
        listed = entry("PENDING", "SANCTION", KEY_SANCTION, "\"case_other\"", "\"pl_other\"", null, "2026-12-09T03:00:00Z");

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.skipped()).containsExactly(new Skipped(KEY_SANCTION, "duplicate"));
    }

    @Test
    void appliedProposalWithSameKeyIsDuplicate() {
        for (String status : List.of("PENDING", "APPROVED", "APPLIED")) {
            listed = entry(status, "SANCTION", KEY_SANCTION, "\"case_other\"", "\"pl_other\"", null, "2026-12-09T03:00:00Z");

            Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

            assertThat(run.proposals()).as(status).isEmpty();
            assertThat(run.skipped()).as(status).containsExactly(new Skipped(KEY_SANCTION, "duplicate"));
        }
    }

    @Test
    void openProposalWithSameCaseIsDuplicate() {
        listed = entry("APPROVED", "SANCTION", "sanction:SPEED_CAPTURE:2026-12-01", "\"c1\"", "\"pl_other\"", null, "2026-12-01T04:00:00Z");

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.skipped()).containsExactly(new Skipped(KEY_SANCTION, "duplicate"));
    }

    @Test
    void rejectedDismissalSamePatternWithin14DaysIsRepeat() {
        reply = ValidatorTest::dismiss;
        listed = entry("REJECTED", "CASE_DISMISSAL", "dismiss:OLD_TOWN_MULTIPATH@old_town:2026-12-01", "\"case_old\"", "", "OLD_TOWN_MULTIPATH",
                "2026-12-01T04:00:00Z");

        Run run = run(oldTownCase());

        assertThat(run.proposals()).isEmpty();
        assertThat(run.skipped()).containsExactly(new Skipped(KEY_DISMISS, "repeat"));
    }

    @Test
    void rejectedSanctionSamePlayerWithin14DaysIsRepeat() {
        listed = entry("REJECTED", "SANCTION", "sanction:SPEED_CAPTURE:2026-12-01", "\"case_old\"", "\"p1\"", null, "2026-12-01T04:00:00Z");

        Run run = run(kase("c1", "p1", 0.97, null, "TELEPORT", "MOCK_FLAG"));

        assertThat(run.proposals()).isEmpty();
        assertThat(run.skipped()).containsExactly(new Skipped(KEY_SANCTION, "repeat"));
    }

    @Test
    void rejectionOlderThan14DaysIsNotRepeat() {
        reply = ValidatorTest::dismiss;
        // Both rejections are 15 days before the run's day.
        listed = entry("REJECTED", "CASE_DISMISSAL", "dismiss:OLD_TOWN_MULTIPATH@old_town:2026-11-24", "\"case_old\"", "", "OLD_TOWN_MULTIPATH",
                "2026-11-24T12:00:00Z") + "," + entry("REJECTED", "SANCTION", "sanction:TELEPORT_MOCK:2026-11-24", "\"case_old2\"", "\"p2\"", null,
                "2026-11-24T12:00:00Z");

        Run dismissal = run(oldTownCase());
        assertThat(dismissal.proposals()).extracting(Proposal::dedupeKey).containsExactly(KEY_DISMISS);
        assertThat(dismissal.skipped()).isEmpty();

        reply = ValidatorTest::cheating;
        Run sanction = run(kase("c2", "p2", 0.97, null, "TELEPORT", "MOCK_FLAG"));
        assertThat(sanction.proposals()).extracting(Proposal::dedupeKey).containsExactly(KEY_SANCTION);
        assertThat(sanction.skipped()).isEmpty();
    }

    @Test
    void rejectedRuleWithoutPatternMatchesOnKeyPrefixIsRepeat() {
        reply = c -> diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS_AND_RULE", null);
        listed = entry("REJECTED", "DETECTOR_RULE", "rule:OLD_TOWN_MULTIPATH@old_town:2026-12-02", "", "", null, "2026-12-02T04:00:00Z");

        Run run = run(oldTownCase());

        assertThat(run.proposals()).extracting(Proposal::dedupeKey).containsExactly(KEY_DISMISS);
        assertThat(run.skipped()).containsExactly(new Skipped("rule:OLD_TOWN_MULTIPATH@old_town:2026-12-09", "repeat"));
    }

    @Test
    void openProposalFiledUnderTheLedgersFormOfTheKeyIsDuplicate() {
        reply = c -> diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS", null);
        listed = entry("PENDING", "CASE_DISMISSAL", "dismiss:OLD_TOWN_MULTIPATH.old_town:2026-12-09", "\"case_other\"", "", "OLD_TOWN_MULTIPATH", "2026-12-09T03:00:00Z");

        Run run = run(oldTownCase());

        assertThat(run.proposals()).isEmpty();
        assertThat(run.skipped()).containsExactly(new Skipped(KEY_DISMISS, "duplicate"));
    }

    @Test
    void rejectedRuleFiledUnderTheLedgersFormOfTheKeyIsRepeat() {
        reply = c -> diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS_AND_RULE", null);
        listed = entry("REJECTED", "DETECTOR_RULE", "rule:OLD_TOWN_MULTIPATH.old_town:2026-12-02", "", "", null, "2026-12-02T04:00:00Z");

        Run run = run(oldTownCase());

        assertThat(run.skipped()).containsExactly(new Skipped("rule:OLD_TOWN_MULTIPATH@old_town:2026-12-09", "repeat"));
    }

    @Test
    void dominanceHexIdsAreAcceptedAsEvidence() {
        dominance = "{\"hexes\":[{\"h3\":\"891ec2a1d23ffff\",\"timeShare\":{\"BLUE\":0.96,\"RED\":0.04}}]}";
        reply = c -> diag("DOMINANCE", Verdict.LIKELY_FALSE_POSITIVE, "WEIGHT", null, "891ec2a1d23ffff");

        Run run = run();

        assertThat(run.proposals()).singleElement().satisfies(p -> {
            assertThat(p.tool()).isEqualTo("propose_hex_weight");
            assertThat(p.dedupeKey()).isEqualTo("weight:DOMINANCE:2026-12-09");
            assertThat(p.args()).containsEntry("hexes", List.of("891ec2a1d23ffff")).containsEntry("weight", 0.5);
        });
        assertThat(run.skipped()).isEmpty();
    }

    @Test
    void atMostEightProposals() {
        StringBuilder z = new StringBuilder("{\"zones\":[");
        List<String> cases = new ArrayList<>();
        cases.add(kase("s1", "ps", 0.97, null, "TELEPORT", "MOCK_FLAG"));
        for (int i = 1; i <= 9; i++) {
            z.append(i > 1 ? "," : "").append("{\"zone\":\"z").append(i).append("\",\"rules\":[\"ACCURACY\"]}");
            cases.add(kase("d" + i, "p" + i, 0.5, "z" + i, "ACCURACY"));
        }
        zones = z.append("]}").toString();
        reply = c -> c.pattern().equals("OLD_TOWN_MULTIPATH")
                ? diag(c.pattern(), Verdict.LIKELY_FALSE_POSITIVE, "DISMISS_AND_RULE", null) : cheating(c);

        Run run = run(cases.toArray(String[]::new));

        // 1 sanction + 9 dismissals + 9 rules: the first 8 are filed, the rest is unclear (cases) or over limit (rules).
        assertThat(run.proposals()).hasSize(8);
        assertThat(run.proposals().getFirst().tool()).isEqualTo("propose_sanction");
        assertThat(run.unclear()).containsExactly("d8", "d9");
        assertThat(run.skipped()).hasSize(9).allSatisfy(s -> {
            assertThat(s.reason()).isEqualTo("over limit");
            assertThat(s.dedupeKey()).startsWith("rule:");
        });
    }

    @Test
    void elevenPlayersGiveTwoSanctionBatches() {
        reply = ValidatorTest::cheating;

        Run run = run(IntStream.rangeClosed(1, 11).mapToObj(i -> kase("c" + i, "p" + i, 0.97, null, "TELEPORT", "MOCK_FLAG"))
                .toArray(String[]::new));

        assertThat(run.proposals()).extracting(Proposal::dedupeKey).containsExactly(KEY_SANCTION, KEY_SANCTION + "#2");
        assertThat(run.proposals().get(0).playerIds()).hasSize(10);
        assertThat(run.proposals().get(1).playerIds()).containsExactly("p11");
        assertThat(run.proposals().get(1).caseIds()).containsExactly("c11");
        assertThat(run.skipped()).isEmpty();
    }
}
