package cityconquest.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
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
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import cityconquest.agent.Diagnosis.Verdict;
import cityconquest.agent.ProviderChain.Cluster;
import cityconquest.agent.ProviderChain.Result;
import cityconquest.agent.RuleLoop.ClusterVerdict;
import cityconquest.agent.RuleLoop.Run;
import cityconquest.stub.LlmStub;

/** The diagnose step of RuleLoop against a fake MCP client and a fake chain (a mocked Session) or the real chain over a stub provider. */
class DiagnoseTest {

    private static final LocalDate DAY = LocalDate.parse("2026-12-09");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ZONES = "{\"zones\":[{\"zone\":\"old_town\",\"rules\":[\"ACCURACY\"]}]}";
    private static final String NO_HEXES = "{\"hexes\":[]}";
    private static final String DOMINANCE = "{\"hexes\":[{\"h3\":\"891ec2a1d23ffff\",\"timeShare\":{\"BLUE\":0.96,\"RED\":0.04}}]}";

    private final List<CallToolRequest> calls = Collections.synchronizedList(new ArrayList<>());

    private static String kase(String id, String player, String zone, String... hits) {
        String rules = String.join(",", Arrays.stream(hits).map(h -> "\"" + h + "\"").toList());
        return "{\"caseId\":\"" + id + "\",\"playerId\":\"" + player + "\",\"ruleHits\":[" + rules + "],\"modelScore\":0.97,"
                + "\"featureSummary\":\"f\",\"evidenceIds\":[\"pos_" + id + "a\",\"pos_" + id + "b\"]"
                + (zone == null ? "" : ",\"zone\":\"" + zone + "\"") + "}";
    }

    private static CallToolResult ok(String text) {
        return CallToolResult.builder().addTextContent(text).isError(false).build();
    }

    private Run run(ProviderChain chain, String dominance, String... cases) {
        McpSyncClient client = mock(McpSyncClient.class);
        when(client.listTools()).thenReturn(OfferedTools.except());
        when(client.callTool(any(CallToolRequest.class))).thenAnswer(inv -> {
            CallToolRequest r = inv.getArgument(0);
            calls.add(r);
            return switch (r.name()) {
                case "list_suspicion_cases" -> ok("{\"cases\":[" + String.join(",", cases) + "]}");
                case "get_known_false_positive_zones" -> ok(ZONES);
                case "get_hex_dominance" -> ok(dominance);
                case "list_proposals" -> ok("{\"proposals\":[]}");
                case "get_player_movement_summary" -> ok("{\"playerId\":\"" + r.arguments().get("playerId") + "\",\"km\":3}");
                default -> ok("{\"proposalId\":\"prop_1\"}");
            };
        });
        return new RuleLoop(List.of(client), JSON, Duration.ofSeconds(5), null, chain).run("run_test", DAY, true);
    }

    private long movementReads() {
        return calls.stream().filter(c -> c.name().equals("get_player_movement_summary")).count();
    }

    /** A chain whose session answers with the function and records every cluster it is asked about. */
    private static ProviderChain fake(List<Cluster> asked, Function<Cluster, Diagnosis> reply) {
        ProviderChain chain = mock(ProviderChain.class);
        ProviderChain.Session session = mock(ProviderChain.Session.class);
        when(chain.start()).thenReturn(session);
        when(session.diagnose(any(Cluster.class))).thenAnswer(inv -> {
            Cluster c = inv.getArgument(0);
            asked.add(c);
            return new Result(reply.apply(c), "fake", List.of());
        });
        return chain;
    }

    private static Diagnosis asking(String pattern, List<String> players) {
        return new Diagnosis(pattern, Verdict.UNCLEAR, "NONE", null, List.of(), players, "r");
    }

    private static List<String> players(Cluster c) {
        return c.cases().stream().map(RuleLoop.Case::playerId).toList();
    }

    @Test
    void oneModelCallPerClusterExceptMixed() {
        try (LlmStub gemini = new LlmStub()) {
            MockEnvironment env = new MockEnvironment().withProperty("agent.llm.gemini.base-url", gemini.url())
                    .withProperty("agent.llm.gemini.api-key", "k").withProperty("agent.llm.gemini.model", "m");
            ProviderChain chain = new ProviderChain(env, JSON, "live", Duration.ofSeconds(30), 0.1);

            Run run = run(chain, DOMINANCE, kase("c1", "p1", null, "TELEPORT", "MOCK_FLAG"), kase("c2", "p2", null, "SPEED"),
                    kase("c3", "p3", null, "ACCURACY"));

            assertThat(run.clusters()).extracting(ClusterVerdict::pattern)
                    .containsExactly("TELEPORT_MOCK", "SPEED_CAPTURE", "MIXED", "DOMINANCE");
            assertThat(gemini.hits.get()).isEqualTo(3);
            assertThat(run.clusters()).extracting(ClusterVerdict::provider)
                    .containsExactly("gemini", "gemini", "rule-only", "gemini");
        }
    }

    @Test
    void movementRequestsAreCappedAtSixPerRun() {
        List<Cluster> asked = new ArrayList<>();
        ProviderChain chain = fake(asked, c -> asking(c.pattern(), c.movement() == null ? players(c) : List.of()));
        String[] teleporters = IntStream.range(0, 4).mapToObj(i -> kase("a" + i, "a_p" + i, null, "TELEPORT", "MOCK_FLAG")).toArray(String[]::new);
        String[] speeders = IntStream.range(0, 3).mapToObj(i -> kase("s" + i, "s_p" + i, null, "SPEED")).toArray(String[]::new);
        String[] all = Arrays.copyOf(teleporters, 8);
        System.arraycopy(speeders, 0, all, 4, 3);
        all[7] = kase("o1", "o_p1", "old_town", "ACCURACY");

        run(chain, NO_HEXES, all);

        assertThat(movementReads()).isEqualTo(6);
        // 4 for the first cluster, 2 of 3 for the second, none left for the third, which is asked once.
        assertThat(asked).filteredOn(c -> c.pattern().equals("SPEED_CAPTURE") && c.movement() != null)
                .singleElement().satisfies(c -> assertThat(c.movement()).containsOnlyKeys("s_p0", "s_p1"));
        assertThat(asked).filteredOn(c -> c.pattern().equals("OLD_TOWN_MULTIPATH")).singleElement()
                .satisfies(c -> assertThat(c.movementBudget()).isZero());
    }

    @Test
    void secondAskCarriesMovementAndZeroBudget() {
        List<Cluster> asked = new ArrayList<>();
        ProviderChain chain = fake(asked, c -> asking(c.pattern(), c.movement() == null ? List.of("p1") : List.of()));

        run(chain, NO_HEXES, kase("c1", "p1", null, "TELEPORT", "MOCK_FLAG"), kase("c2", "p2", null, "TELEPORT", "MOCK_FLAG"));

        assertThat(asked).hasSize(2);
        assertThat(asked.get(0).movementBudget()).isEqualTo(6);
        assertThat(asked.get(0).movement()).isNull();
        assertThat(asked.get(1).movementBudget()).isZero();
        assertThat(asked.get(1).movement()).containsOnlyKeys("p1");
        assertThat(calls).filteredOn(c -> c.name().equals("get_player_movement_summary")).singleElement()
                .satisfies(c -> assertThat(c.arguments()).containsEntry("playerId", "p1").containsEntry("days", 7));
    }

    @Test
    void secondReplyMovementRequestIsIgnored() {
        List<Cluster> asked = new ArrayList<>();
        ProviderChain chain = fake(asked, c -> asking(c.pattern(), c.movement() == null ? List.of("p1") : List.of("p2")));

        run(chain, NO_HEXES, kase("c1", "p1", null, "TELEPORT", "MOCK_FLAG"), kase("c2", "p2", null, "TELEPORT", "MOCK_FLAG"));

        assertThat(asked).hasSize(2);
        assertThat(movementReads()).isEqualTo(1);
    }

    @Test
    void recordedModelFillsClusterEvidence() {
        ProviderChain chain = new ProviderChain(new MockEnvironment(), JSON, "recorded", Duration.ofSeconds(30), 0.1);
        RuleLoop.Case a = new RuleLoop.Case("c1", "p1", List.of("TELEPORT", "MOCK_FLAG"), 0.97, null, "f", List.of("pos_1", "pos_2"), null);
        RuleLoop.Case b = new RuleLoop.Case("c2", "p2", List.of("TELEPORT", "MOCK_FLAG"), 0.97, null, "f", List.of("pos_3"), null);

        Result r = chain.start().diagnose(new Cluster("TELEPORT_MOCK", null, null, List.of(a, b), null, 6, null));

        assertThat(r.provider()).isEqualTo("recorded");
        assertThat(r.diagnosis().verdict()).isEqualTo(Verdict.LIKELY_CHEATING);
        assertThat(r.diagnosis().action()).isEqualTo("SANCTION");
        assertThat(r.diagnosis().evidenceIds()).containsExactly("pos_1", "pos_2", "pos_3");

        Run run = run(chain, NO_HEXES, kase("c1", "p1", null, "TELEPORT", "MOCK_FLAG"));
        assertThat(run.clusters()).singleElement().satisfies(c -> {
            assertThat(c.provider()).isEqualTo("recorded");
            assertThat(c.verdict()).isEqualTo("LIKELY_CHEATING");
            assertThat(c.action()).isEqualTo("SANCTION");
        });
    }

    @Test
    void ruleOnlyModeMakesNoModelCall() {
        try (LlmStub gemini = new LlmStub()) {
            MockEnvironment env = new MockEnvironment().withProperty("agent.llm.gemini.base-url", gemini.url())
                    .withProperty("agent.llm.gemini.api-key", "k").withProperty("agent.llm.gemini.model", "m");
            ProviderChain chain = new ProviderChain(env, JSON, "rule-only", Duration.ofSeconds(30), 0.1);

            Run run = run(chain, DOMINANCE, kase("c1", "p1", null, "TELEPORT", "MOCK_FLAG"), kase("c2", "p2", "old_town", "ACCURACY"));

            assertThat(gemini.hits.get()).isZero();
            assertThat(run.clusters()).extracting(ClusterVerdict::provider).containsOnly("rule-only");
            assertThat(run.clusters()).extracting(ClusterVerdict::pattern, ClusterVerdict::action)
                    .containsExactly(tuple("TELEPORT_MOCK", "SANCTION"), tuple("OLD_TOWN_MULTIPATH", "DISMISS"), tuple("DOMINANCE", "NONE"));
        }
    }
}
