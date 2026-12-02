package cityconquest.agent;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Agent v0: gather, group, validate, act; it only proposes. Unless LLM_MODE is rule-only, each group's verdict from the chain is recorded, not acted on (until WK3-2). */
@Component
public class RuleLoop {

    /** The active run's ID, read on the calling thread into the MCP transport context for X-Agent-Run-Id. */
    static final ThreadLocal<String> RUN_ID = new ThreadLocal<>();

    static final int MAX_PROPOSALS = 8;

    public record Run(String runId, String status, boolean dryRun, String day, int caseCount,
                      List<Proposal> proposals, List<String> unclear, List<String> skipped, String summary) {}

    public record Proposal(String tool, String dedupeKey, List<String> caseIds, List<String> playerIds,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String level,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String pattern,
                           String proposalId,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String error) {}

    /** A gather read failed or missed the deadline. */
    static class GatherFailed extends RuntimeException {
        GatherFailed(Throwable cause) {
            super(cause);
        }
    }

    record Case(String caseId, String playerId, List<String> ruleHits, double modelScore, String zone) {}

    record Cases(List<Case> cases) {}

    record Zone(String zone, List<String> rules) {}

    record Zones(List<Zone> zones) {}

    /** Dominance and proposals are kept for the run's steps only (WK2-9). */
    record Gathered(List<Case> cases, List<Zone> zones, JsonNode dominance, JsonNode proposals) {}

    record Group(String tool, String level, String pattern, List<Case> cases) {}

    private final McpSyncClient mcp;
    private final JsonMapper json;
    private final Duration gatherDeadline;
    private final AgentStore store;
    private final ProviderChain chain;

    @Autowired
    public RuleLoop(List<McpSyncClient> mcpClients, JsonMapper json, @Value("${agent.gather-deadline}") Duration gatherDeadline,
                    AgentStore store, ProviderChain chain) {
        this.mcp = mcpClients.getFirst();
        this.json = json;
        this.gatherDeadline = gatherDeadline;
        this.store = store;
        this.chain = chain;
    }

    // shortcut: no store and no chain, so no steps, no links and no model calls, for RuleLoopTest; remove when that test passes them.
    RuleLoop(List<McpSyncClient> mcpClients, JsonMapper json, Duration gatherDeadline) {
        this(mcpClients, json, gatherDeadline, null, null);
    }

    public Run run(String runId, LocalDate day, boolean dryRun) {
        RUN_ID.set(runId);
        try {
            Gathered gathered = gather(runId, day);
            List<Case> cases = gathered.cases();
            step(runId, "GATHER", null, null, Map.of("caseCount", cases.size(), "zoneCount", gathered.zones().size()));
            Set<String> unclear = new HashSet<>();
            List<Group> grouped = group(cases, gathered.zones(), unclear);
            step(runId, "GROUP", null, null, Map.of("groups", grouped, "unclear", List.copyOf(unclear)));
            if (chain != null && !chain.ruleOnly()) {
                diagnose(runId, grouped, gathered.zones());
            }
            List<Group> groups = validate(grouped, unclear);
            step(runId, "VALIDATE", null, null, Map.of("groups", groups, "unclear", List.copyOf(unclear)));

            List<Proposal> proposals = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (Group g : groups) {
                String key = (g.tool().equals("propose_sanction") ? "sanction:" : "dismiss:") + g.pattern() + ":" + day;
                if (store != null && store.isLinked(key)) {
                    skipped.add(key);
                } else if (proposals.size() == MAX_PROPOSALS) {
                    g.cases().forEach(c -> unclear.add(c.caseId()));
                } else {
                    Proposal p = dryRun ? proposal(g, key, null, null) : act(runId, g, key);
                    if (p.proposalId() != null && store != null) {
                        store.link(key, runId, p.tool(), p.proposalId());
                    }
                    proposals.add(p);
                }
            }
            step(runId, "ACT", null, null, Map.of("proposals", proposals, "skipped", skipped));
            List<String> unclearIds = cases.stream().map(Case::caseId).filter(unclear::contains).toList();
            String summary = cases.size() + " cases, " + proposals.size() + " proposals, "
                    + unclearIds.size() + " unclear, " + skipped.size() + " skipped";
            step(runId, "REPORT", null, null, Map.of("summary", summary));
            return new Run(runId, "COMPLETED", dryRun, day.toString(), cases.size(), proposals, unclearIds, skipped, summary);
        } finally {
            RUN_ID.remove();
        }
    }

    Gathered gather(String runId, LocalDate day) {
        Map<String, Map<String, Object>> args = new LinkedHashMap<>();
        args.put("list_suspicion_cases", Map.of("day", day.toString(), "minScore", 0, "limit", 200));
        args.put("get_known_false_positive_zones", Map.of());
        args.put("get_hex_dominance", Map.of("from", day.minusDays(6).toString(), "to", day.toString()));
        args.put("list_proposals", Map.of("sinceDays", 14));
        List<Callable<String>> reads = args.entrySet().stream().map(e -> read(runId, e.getKey(), e.getValue())).toList();
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<String> out = new ArrayList<>();
            // invokeAll cancels the reads still running at the deadline; get() then throws.
            for (Future<String> f : threads.invokeAll(reads, gatherDeadline.toMillis(), MILLISECONDS)) {
                out.add(f.get());
            }
            // Recorded here, on the run's thread, so seq follows the call order.
            int i = 0;
            for (Map.Entry<String, Map<String, Object>> e : args.entrySet()) {
                step(runId, "GATHER", e.getKey(), e.getValue(), output(out.get(i++)));
            }
            Cases cases = json.readValue(out.get(0), Cases.class);
            Zones zones = json.readValue(out.get(1), Zones.class);
            if (cases.cases() == null || zones.zones() == null) {
                throw new IllegalStateException("list_suspicion_cases or get_known_false_positive_zones answered without its array");
            }
            return new Gathered(cases.cases(), zones.zones(), json.readTree(out.get(2)), json.readTree(out.get(3)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatherFailed(e);
        } catch (DataAccessException e) {
            // agentdb failed while recording a step: not an MCP failure, so not a 502.
            throw e;
        } catch (Exception e) {
            throw new GatherFailed(e);
        } finally {
            threads.shutdownNow();
        }
    }

    private Callable<String> read(String runId, String tool, Map<String, Object> args) {
        return () -> {
            RUN_ID.set(runId);
            CallToolResult result = mcp.callTool(new CallToolRequest(tool, args));
            if (Boolean.TRUE.equals(result.isError())) {
                throw new IllegalStateException(tool + " failed: " + text(result));
            }
            return text(result);
        };
    }

    /** "Agent v0 actions": groups in first-case order; a case no action fits goes to unclear. */
    static List<Group> group(List<Case> cases, List<Zone> zones, Set<String> unclear) {
        Map<String, Set<String>> zoneRules = zones.stream().collect(Collectors.toMap(Zone::zone, z -> Set.copyOf(z.rules()), (a, b) -> a));
        Map<String, Group> groups = new LinkedHashMap<>();
        for (Case c : cases) {
            List<String> hits = c.ruleHits().stream().sorted().toList();
            String hitsPattern = String.join("+", hits);
            Set<String> rules = c.zone() == null ? null : zoneRules.get(c.zone());
            Group g;
            if (hits.equals(List.of("MOCK_FLAG", "TELEPORT"))) {
                g = new Group("propose_sanction", "SUSPEND_24H", hitsPattern, new ArrayList<>());
            } else if (rules != null && !hits.isEmpty() && rules.containsAll(hits)) {
                g = new Group("propose_case_dismissal", null, hitsPattern + "@" + c.zone(), new ArrayList<>());
            } else if (hits.equals(List.of("SPEED")) && rules == null) {
                g = new Group("propose_sanction", "WARN", hitsPattern, new ArrayList<>());
            } else {
                unclear.add(c.caseId());
                continue;
            }
            groups.computeIfAbsent(g.tool() + ":" + g.pattern(), k -> g).cases().add(c);
        }
        return List.copyOf(groups.values());
    }

    /** Week 3 pattern of a case: section 1 "Pre-group", first match wins. */
    static String pattern(Case c, Map<String, Set<String>> zoneRules) {
        List<String> hits = c.ruleHits();
        Set<String> rules = c.zone() == null ? null : zoneRules.get(c.zone());
        boolean speed = hits.contains("SPEED") && Set.of("SPEED", "STEPS").containsAll(hits);
        if (hits.contains("TELEPORT") && hits.contains("MOCK_FLAG")) return "TELEPORT_MOCK";
        if (speed && rules != null && rules.containsAll(hits)) return "TRANSIT_PASSENGER";
        if (speed) return "SPEED_CAPTURE";
        if (hits.contains("ACCURACY") && rules != null && rules.containsAll(hits)) return "OLD_TOWN_MULTIPATH";
        return "MIXED";
    }

    /** One chain call per Week 2 group, named by its first case's pattern; every model call and the verdict go into GROUP steps. */
    private void diagnose(String runId, List<Group> groups, List<Zone> zones) {
        Map<String, Set<String>> zoneRules = zones.stream().collect(Collectors.toMap(Zone::zone, z -> Set.copyOf(z.rules()), (a, b) -> a));
        ProviderChain.Session session = chain.start();
        for (Group g : groups) {
            Case first = g.cases().getFirst();
            Set<String> rules = first.zone() == null ? null : zoneRules.get(first.zone());
            // shortcut: movementBudget 0, as the movement reads come with WK3-2's diagnose step.
            ProviderChain.Cluster cluster = new ProviderChain.Cluster(pattern(first, zoneRules), first.zone(),
                    rules == null ? null : rules.stream().sorted().toList(), g.cases(), null, 0, null);
            ProviderChain.Result result = session.diagnose(cluster);
            Map<String, Object> input = Map.of("group", g.tool() + ":" + g.pattern(), "pattern", cluster.pattern());
            for (ProviderChain.Attempt a : result.attempts()) {
                step(runId, "GROUP", null, input, a);
            }
        }
    }

    /** "Validator": a sanction keeps only cases with at least 2 rule hits or modelScore at least 0.95; sanctions first, then dismissals. */
    static List<Group> validate(List<Group> groups, Set<String> unclear) {
        List<Group> sanctions = new ArrayList<>();
        List<Group> dismissals = new ArrayList<>();
        for (Group g : groups) {
            if (g.tool().equals("propose_case_dismissal")) {
                dismissals.add(g);
                continue;
            }
            List<Case> kept = new ArrayList<>();
            for (Case c : g.cases()) {
                if (c.ruleHits().size() >= 2 || c.modelScore() >= 0.95) {
                    kept.add(c);
                } else {
                    unclear.add(c.caseId());
                }
            }
            if (!kept.isEmpty()) {
                sanctions.add(new Group(g.tool(), g.level(), g.pattern(), kept));
            }
        }
        sanctions.addAll(dismissals);
        return sanctions;
    }

    private Proposal act(String runId, Group g, String key) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (g.level() != null) {
            args.put("playerIds", players(g));
            args.put("level", g.level());
        } else {
            args.put("pattern", g.pattern());
        }
        args.put("caseIds", g.cases().stream().map(Case::caseId).toList());
        args.put("rationale", rationale(g));
        CallToolResult result;
        try {
            result = mcp.callTool(new CallToolRequest(g.tool(), args));
        } catch (RuntimeException e) {
            step(runId, "ACT", g.tool(), args, Map.of("error", String.valueOf(e.getMessage())));
            return proposal(g, key, null, String.valueOf(e.getMessage()));
        }
        step(runId, "ACT", g.tool(), args, output(text(result)));
        if (Boolean.TRUE.equals(result.isError())) {
            return proposal(g, key, null, text(result));
        }
        try {
            String proposalId = json.readTree(text(result)).path("proposalId").asString(null);
            return proposal(g, key, proposalId, proposalId == null ? "No proposalId in the answer" : null);
        } catch (RuntimeException e) {
            return proposal(g, key, null, String.valueOf(e.getMessage()));
        }
    }

    private void step(String runId, String kind, String tool, Object input, Object output) {
        if (store != null) {
            store.step(runId, kind, tool, input, output);
        }
    }

    /** A tool's text as JSON when it parses, else as a JSON string. */
    private Object output(String text) {
        try {
            return json.readTree(text);
        } catch (JacksonException e) {
            return text;
        }
    }

    private static Proposal proposal(Group g, String key, String proposalId, String error) {
        return new Proposal(g.tool(), key, g.cases().stream().map(Case::caseId).toList(), players(g),
                g.level(), g.level() == null ? g.pattern() : null, proposalId, error);
    }

    private static List<String> players(Group g) {
        return g.cases().stream().map(Case::playerId).distinct().toList();
    }

    static String rationale(Group g) {
        if (g.level() == null) {
            Case first = g.cases().getFirst();
            return "Rule-only: " + String.join("+", first.ruleHits().stream().sorted().toList())
                    + " inside known false-positive zone " + first.zone() + ".";
        }
        List<String> hits = g.cases().stream().flatMap(c -> c.ruleHits().stream()).distinct().sorted().toList();
        double min = g.cases().stream().mapToDouble(Case::modelScore).min().orElseThrow();
        double max = g.cases().stream().mapToDouble(Case::modelScore).max().orElseThrow();
        return String.format(Locale.ROOT, "Rule-only: %s on %d cases, rule hits %s, scores %.2f–%.2f.",
                g.pattern(), g.cases().size(), String.join(", ", hits), min, max);
    }

    private static String text(CallToolResult result) {
        return result.content().stream().filter(TextContent.class::isInstance)
                .map(c -> ((TextContent) c).text()).collect(Collectors.joining("\n"));
    }
}
