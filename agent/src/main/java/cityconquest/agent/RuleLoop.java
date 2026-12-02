package cityconquest.agent;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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

/** Gather, pre-group into clusters, diagnose each cluster, validate, act; it only proposes. Act files sanctions and dismissals only (WK3-3 adds the rest). */
@Component
public class RuleLoop {

    /** The active run's ID, read on the calling thread into the MCP transport context for X-Agent-Run-Id. */
    static final ThreadLocal<String> RUN_ID = new ThreadLocal<>();

    static final int MAX_PROPOSALS = 8;

    /** Movement summaries the model may ask for, in total per run ("Extra reads"). */
    static final int MOVEMENT_READS = 6;

    static final double DOMINANCE_SHARE = 0.90;
    static final int MAX_HEXES = 30;

    public record Run(String runId, String status, boolean dryRun, String day, int caseCount, List<ClusterVerdict> clusters,
                      List<Proposal> proposals, List<String> unclear, List<String> skipped, String summary) {}

    /** One cluster of the run JSON; provider is the one that gave the verdict. */
    public record ClusterVerdict(String pattern, String zone, List<String> caseIds, String verdict, String action, String provider) {}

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

    record Case(String caseId, String playerId, List<String> ruleHits, double modelScore, String zone,
                String featureSummary, List<String> evidenceIds, List<String> hexes) {

        // shortcut: the Week 2 fields only, for ProviderChainTest; remove when that test passes the Week 3 fields.
        Case(String caseId, String playerId, List<String> ruleHits, double modelScore, String zone) {
            this(caseId, playerId, ruleHits, modelScore, zone, null, null, null);
        }
    }

    record Cases(List<Case> cases) {}

    record Zone(String zone, List<String> rules) {}

    record Zones(List<Zone> zones) {}

    /** Proposals are kept for the run's steps only (WK2-9). */
    record Gathered(List<Case> cases, List<Zone> zones, JsonNode dominance, JsonNode proposals) {}

    /** What act files for one cluster: a sanction (level set) or a dismissal. */
    record Group(String tool, String level, String pattern, String zone, List<Case> cases, String rationale) {}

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
            List<ProviderChain.Cluster> clusters = preGroup(cases, gathered.zones(), gathered.dominance());
            step(runId, "GROUP", null, null, Map.of("clusters", clusters.stream().map(c -> label(c.pattern(), c.zone())).toList()));
            Set<String> unclear = new HashSet<>();
            List<ClusterVerdict> verdicts = new ArrayList<>();
            List<Group> grouped = diagnose(runId, clusters, unclear, verdicts);
            List<Group> groups = validate(grouped, unclear);
            step(runId, "VALIDATE", null, null, Map.of("groups", groups, "unclear", List.copyOf(unclear)));

            List<Proposal> proposals = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (Group g : groups) {
                String key = (g.tool().equals("propose_sanction") ? "sanction:" : "dismiss:") + label(g.pattern(), g.zone()) + ":" + day;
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
            return new Run(runId, "COMPLETED", dryRun, day.toString(), cases.size(), verdicts, proposals, unclearIds, skipped, summary);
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

    /**
     * Section 1 "Pre-group": clusters of pattern and zone in first-case order, then DOMINANCE when a hex has a team above 0.90.
     * Only TRANSIT_PASSENGER and OLD_TOWN_MULTIPATH, defined by their zone, carry one (Alex, W3 D1).
     */
    static List<ProviderChain.Cluster> preGroup(List<Case> cases, List<Zone> zones, JsonNode dominance) {
        Map<String, Set<String>> zoneRules = zones.stream().collect(Collectors.toMap(Zone::zone, z -> Set.copyOf(z.rules()), (a, b) -> a));
        Map<String, ProviderChain.Cluster> clusters = new LinkedHashMap<>();
        for (Case c : cases) {
            String pattern = pattern(c, zoneRules);
            String zone = pattern.equals("TRANSIT_PASSENGER") || pattern.equals("OLD_TOWN_MULTIPATH") ? c.zone() : null;
            Set<String> rules = zone == null ? null : zoneRules.get(zone);
            clusters.computeIfAbsent(label(pattern, zone), k -> new ProviderChain.Cluster(pattern, zone,
                    rules == null ? null : rules.stream().sorted().toList(), new ArrayList<>(), null, 0, null)).cases().add(c);
        }
        List<ProviderChain.Cluster> out = new ArrayList<>(clusters.values());
        List<Map<String, Object>> hexes = new ArrayList<>();
        for (JsonNode h : dominance.path("hexes")) {
            boolean dominated = false;
            for (JsonNode share : h.path("timeShare")) {
                dominated |= share.asDouble() > DOMINANCE_SHARE;
            }
            if (dominated && hexes.size() < MAX_HEXES) {
                Map<String, Object> hex = new LinkedHashMap<>();
                hex.put("h3", h.path("h3").asString());
                hex.put("timeShare", h.path("timeShare"));
                hexes.add(hex);
            }
        }
        if (!hexes.isEmpty()) {
            out.add(new ProviderChain.Cluster("DOMINANCE", null, null, List.of(), hexes, 0, null));
        }
        return out;
    }

    /** The pattern of a case: section 1 "Pre-group", first match wins. */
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

    /** The cluster part of a dedupe_key: the pattern, and @zone when the cluster has one. */
    private static String label(String pattern, String zone) {
        return zone == null ? pattern : pattern + "@" + zone;
    }

    /**
     * One diagnosis per cluster (MIXED and rule-only mode take the rule-only verdict without a model call), with at most
     * MOVEMENT_READS movement reads per run and one second ask; every model call is a GROUP step. Returns what act may file.
     */
    private List<Group> diagnose(String runId, List<ProviderChain.Cluster> clusters, Set<String> unclear, List<ClusterVerdict> verdicts) {
        ProviderChain.Session session = chain == null ? null : chain.start();
        int movementLeft = MOVEMENT_READS;
        List<Group> groups = new ArrayList<>();
        for (ProviderChain.Cluster c : clusters) {
            ProviderChain.Result result = diagnose(runId, session, withMovement(c, movementLeft, null));
            Set<String> players = c.cases().stream().map(Case::playerId).collect(Collectors.toSet());
            // Only players of the cluster are read: the model's list is not trusted as tool input.
            List<String> asked = result.diagnosis().needMovementFor().stream()
                    .filter(players::contains).distinct().limit(movementLeft).toList();
            if (!asked.isEmpty()) {
                movementLeft -= asked.size();
                Map<String, Object> movement = new LinkedHashMap<>();
                asked.forEach(p -> movement.put(p, movement(runId, p)));
                result = diagnose(runId, session, withMovement(c, 0, movement));
            }
            Diagnosis d = result.diagnosis();
            List<String> caseIds = c.cases().stream().map(Case::caseId).toList();
            verdicts.add(new ClusterVerdict(c.pattern(), c.zone(), caseIds, d.verdict().name(), d.action(), result.provider()));
            if (d.action().equals("SANCTION")) {
                // Section 1 "Sanction level": by pattern; the model may only lower it to WARN.
                String level = "WARN".equals(d.level()) || c.pattern().equals("SPEED_CAPTURE") ? "WARN" : "SUSPEND_24H";
                groups.add(new Group("propose_sanction", level, c.pattern(), c.zone(), c.cases(), d.rationale()));
            } else if (d.action().startsWith("DISMISS")) {
                groups.add(new Group("propose_case_dismissal", null, c.pattern(), c.zone(), c.cases(), d.rationale()));
            } else {
                // NONE; WEIGHT has no cases and is filed from WK3-3.
                unclear.addAll(caseIds);
            }
        }
        return groups;
    }

    private ProviderChain.Result diagnose(String runId, ProviderChain.Session session, ProviderChain.Cluster cluster) {
        if (session == null) {
            return new ProviderChain.Result(ProviderChain.ruleOnlyVerdict(cluster), ProviderChain.RULE_ONLY, List.of());
        }
        ProviderChain.Result result = session.diagnose(cluster);
        Map<String, Object> input = Map.of("cluster", label(cluster.pattern(), cluster.zone()), "ask", cluster.movement() == null ? 1 : 2);
        for (ProviderChain.Attempt a : result.attempts()) {
            step(runId, "GROUP", null, input, a);
        }
        return result;
    }

    private static ProviderChain.Cluster withMovement(ProviderChain.Cluster c, int budget, Map<String, Object> movement) {
        return new ProviderChain.Cluster(c.pattern(), c.zone(), c.zoneRules(), c.cases(), c.hexes(), budget, movement);
    }

    /** get_player_movement_summary for 7 days; a failed read reaches the model as its error instead of failing the run. */
    private Object movement(String runId, String playerId) {
        Map<String, Object> args = Map.of("playerId", playerId, "days", 7);
        Object out;
        try {
            CallToolResult result = mcp.callTool(new CallToolRequest("get_player_movement_summary", args));
            out = Boolean.TRUE.equals(result.isError()) ? Map.of("error", text(result)) : output(text(result));
        } catch (RuntimeException e) {
            out = Map.of("error", String.valueOf(e.getMessage()));
        }
        step(runId, "GATHER", "get_player_movement_summary", args, out);
        return out;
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
                sanctions.add(new Group(g.tool(), g.level(), g.pattern(), g.zone(), kept, g.rationale()));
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
        args.put("rationale", g.rationale());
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

    private static String text(CallToolResult result) {
        return result.content().stream().filter(TextContent.class::isInstance)
                .map(c -> ((TextContent) c).text()).collect(Collectors.joining("\n"));
    }
}
