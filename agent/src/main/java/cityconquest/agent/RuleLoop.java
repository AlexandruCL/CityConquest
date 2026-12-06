package cityconquest.agent;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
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
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import cityconquest.agent.Diagnosis.Verdict;

/** Gather, pre-group into clusters, diagnose each cluster, validate, act; it only proposes. */
@Component
public class RuleLoop {

    private static final Logger log = LoggerFactory.getLogger(RuleLoop.class);

    /** MDC keys of the active run, read on the calling thread into the MCP transport context for X-Agent-Run-Id and traceparent. */
    static final String RUN_ID = "runId";
    static final String TRACE_ID = "traceId";

    static final int MAX_PROPOSALS = 8;

    /** Movement summaries the model may ask for, in total per run ("Extra reads"). */
    static final int MOVEMENT_READS = 6;

    static final double DOMINANCE_SHARE = 0.90;
    static final int MAX_HEXES = 30;
    static final int SANCTION_BATCH = 10;
    static final int DISMISSAL_BATCH = 50;
    static final int REPEAT_DAYS = 14;

    /** The dedupe_key actions in proposal order (section 1 "Proposal order and cap"). */
    static final List<String> KINDS = List.of("sanction", "dismiss", "rule", "mask", "weight");

    static final Map<String, String> TOOLS = Map.of("sanction", "propose_sanction", "dismiss", "propose_case_dismissal",
            "rule", "propose_detector_rule", "mask", "propose_hex_mask", "weight", "propose_hex_weight");

    /** The list_proposals proposalType of each action, for repeats. HEX_MASK and HEX_WEIGHT are in no contract yet. */
    static final Map<String, String> TYPES = Map.of("sanction", "SANCTION", "dismiss", "CASE_DISMISSAL",
            "rule", "DETECTOR_RULE", "mask", "HEX_MASK", "weight", "HEX_WEIGHT");

    /** Section 1 "Sanction level": by pattern; the model may only lower it to WARN. */
    static final Map<String, String> LEVELS = Map.of("TELEPORT_MOCK", "SUSPEND_24H", "SPEED_CAPTURE", "WARN");

    public record Run(String runId, String traceId, String status, boolean dryRun, String day, int caseCount,
                      List<ClusterVerdict> clusters, List<Proposal> proposals, List<String> unclear, List<Skipped> skipped,
                      String summary, String trigger) {

        /** A run stored before the trigger column has none in its result JSON. */
        Run withTrigger(String t) {
            return new Run(runId, traceId, status, dryRun, day, caseCount, clusters, proposals, unclear, skipped, summary, t);
        }
    }

    /** One cluster of the run JSON; provider is the one that gave the verdict. */
    public record ClusterVerdict(String pattern, String zone, List<String> caseIds, String verdict, String action, String provider) {}

    /** args are the tool arguments sent (or a dry run would send), without rationale. */
    public record Proposal(String tool, String dedupeKey, List<String> caseIds, List<String> playerIds,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String level,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String pattern,
                           Map<String, Object> args, String rationale, String provider,
                           String proposalId,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String error) {}

    /** reason is linked, duplicate, repeat, tool not offered, no hexes or over limit. */
    public record Skipped(String dedupeKey, String reason) {}

    /** A gather read, or the tools/list before acting, failed or missed the deadline. */
    static class GatherFailed extends RuntimeException {
        GatherFailed(Throwable cause) {
            super(cause);
        }
    }

    record Case(String caseId, String playerId, List<String> ruleHits, double modelScore, String zone,
                String featureSummary, List<String> evidenceIds, List<String> hexes) {}

    record Cases(List<Case> cases) {}

    record Zone(String zone, List<String> rules) {}

    /** detectorOverrides: fairplay-detector's rule values in force, zone (or *) to parameter to value; null when arena-mcp has none. */
    record Zones(List<Zone> zones, Map<String, Map<String, Double>> detectorOverrides) {}

    /** One list_proposals entry: its ProposalCreated fields merged with its latest state. */
    record Listed(String proposalType, String status, String dedupeKey, List<String> caseIds, List<String> playerIds,
                  String pattern, Instant occurredAt) {}

    record ListedProposals(List<Listed> proposals) {}

    record Gathered(List<Case> cases, List<Zone> zones, JsonNode dominance, List<Listed> proposals,
                    Map<String, Map<String, Double>> overrides) {}

    /** A cluster as it was last asked, its diagnosis and the provider that gave it. */
    record Diagnosed(ProviderChain.Cluster cluster, Diagnosis diagnosis, String provider) {}

    /** A cluster that passed the validator: the cases a proposal may carry and, for a sanction, the level. */
    record Valid(Diagnosed diagnosed, List<Case> cases, String level) {}

    /** One proposal act may file; kind is its dedupe_key action, pattern the cluster's, args without rationale. */
    record Plan(String kind, String key, List<Case> cases, String level, String pattern, Map<String, Object> args,
                String rationale, String provider) {}

    private final McpSyncClient mcp;
    private final JsonMapper json;
    private final Duration gatherDeadline;
    private final AgentStore store;
    private final ProviderChain chain;
    private final String seasonEnd;

    @Autowired
    public RuleLoop(List<McpSyncClient> mcpClients, JsonMapper json, @Value("${agent.gather-deadline}") Duration gatherDeadline,
                    AgentStore store, ProviderChain chain, @Value("${agent.season-end}") String seasonEnd) {
        this.mcp = mcpClients.getFirst();
        this.json = json;
        this.gatherDeadline = gatherDeadline;
        this.store = store;
        this.chain = chain;
        this.seasonEnd = seasonEnd;
    }

    // shortcut: season S1's end written out, for DiagnoseTest; remove when that test passes it.
    RuleLoop(List<McpSyncClient> mcpClients, JsonMapper json, Duration gatherDeadline, AgentStore store, ProviderChain chain) {
        this(mcpClients, json, gatherDeadline, store, chain, "2027-02-01T00:00:00Z");
    }

    // shortcut: no store and no chain, so no steps, no links and no model calls, for RuleLoopTest; remove when that test passes them.
    RuleLoop(List<McpSyncClient> mcpClients, JsonMapper json, Duration gatherDeadline) {
        this(mcpClients, json, gatherDeadline, null, null);
    }

    // shortcut: a fresh trace ID, for RuleLoopTest and DiagnoseTest; remove when they pass one.
    Run run(String runId, LocalDate day, boolean dryRun) {
        return run(runId, UUID.randomUUID().toString().replace("-", ""), day, dryRun);
    }

    public Run run(String runId, String traceId, LocalDate day, boolean dryRun) {
        MDC.put(RUN_ID, runId);
        MDC.put(TRACE_ID, traceId);
        try {
            log.info("Run started: day {}, dryRun {}", day, dryRun);
            Gathered gathered = gather(runId, day);
            List<Case> cases = gathered.cases();
            step(runId, "GATHER", null, null, Map.of("caseCount", cases.size(), "zoneCount", gathered.zones().size()));
            List<ProviderChain.Cluster> clusters = preGroup(cases, gathered.zones(), gathered.dominance());
            step(runId, "GROUP", null, null, Map.of("clusters", clusters.stream().map(c -> label(c.pattern(), c.zone())).toList()));
            List<ClusterVerdict> verdicts = new ArrayList<>();
            List<Diagnosed> diagnosed = diagnose(runId, clusters, verdicts);
            Set<String> unclear = new HashSet<>();
            Map<String, String> failures = new LinkedHashMap<>();
            List<Plan> plans = plans(validate(diagnosed, unclear, failures), day, seasonEnd);
            step(runId, "VALIDATE", null, null, Map.of("plans", plans.stream().map(Plan::key).toList(),
                    "failures", failures, "unclear", List.copyOf(unclear)));

            List<Proposal> proposals = new ArrayList<>();
            List<Skipped> skipped = new ArrayList<>();
            // Read once before the first propose call; a dry run reads it too, so it reports the same skips.
            Set<String> offered = plans.isEmpty() ? Set.of() : offeredTools(runId);
            for (Plan p : plans) {
                String reason = skipReason(p, offered, gathered.proposals(), day, gathered.overrides());
                if (reason != null) {
                    skipped.add(new Skipped(p.key(), reason));
                } else if (proposals.size() == MAX_PROPOSALS) {
                    if (p.kind().equals("sanction") || p.kind().equals("dismiss")) {
                        p.cases().forEach(c -> unclear.add(c.caseId()));
                    } else {
                        skipped.add(new Skipped(p.key(), "over limit"));
                    }
                } else {
                    Proposal proposal = dryRun ? proposal(p, null, null) : act(runId, p);
                    if (proposal.proposalId() != null && store != null) {
                        store.link(p.key(), runId, proposal.tool(), proposal.proposalId());
                    }
                    proposals.add(proposal);
                }
            }
            step(runId, "ACT", null, null, Map.of("proposals", proposals, "skipped", skipped));
            List<String> unclearIds = cases.stream().map(Case::caseId).filter(unclear::contains).toList();
            String summary = cases.size() + " cases, " + proposals.size() + " proposals, "
                    + unclearIds.size() + " unclear, " + skipped.size() + " skipped";
            step(runId, "REPORT", null, null, Map.of("summary", summary));
            log.info("Run completed: {}", summary);
            return new Run(runId, traceId, "COMPLETED", dryRun, day.toString(), cases.size(), verdicts, proposals, unclearIds,
                    skipped, summary, "MANUAL");
        } finally {
            MDC.remove(RUN_ID);
            MDC.remove(TRACE_ID);
        }
    }

    Gathered gather(String runId, LocalDate day) {
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        Map<String, Map<String, Object>> args = new LinkedHashMap<>();
        args.put("list_suspicion_cases", Map.of("day", day.toString(), "minScore", 0, "limit", 200));
        args.put("get_known_false_positive_zones", Map.of());
        args.put("get_hex_dominance", Map.of("from", day.minusDays(6).toString(), "to", day.toString()));
        args.put("list_proposals", Map.of("sinceDays", REPEAT_DAYS));
        List<Callable<String>> reads = args.entrySet().stream().map(e -> read(mdc, e.getKey(), e.getValue())).toList();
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
            ListedProposals listed = json.readValue(out.get(3), ListedProposals.class);
            if (cases.cases() == null || zones.zones() == null || listed.proposals() == null) {
                throw new IllegalStateException("list_suspicion_cases, get_known_false_positive_zones or list_proposals answered without its array");
            }
            return new Gathered(cases.cases(), zones.zones(), json.readTree(out.get(2)), listed.proposals(),
                    zones.detectorOverrides() == null ? Map.of() : zones.detectorOverrides());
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

    private Callable<String> read(Map<String, String> mdc, String tool, Map<String, Object> args) {
        return () -> {
            if (mdc != null) MDC.setContextMap(mdc);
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
     * MOVEMENT_READS movement reads per run and one second ask; every model call is a DIAGNOSE step.
     */
    private List<Diagnosed> diagnose(String runId, List<ProviderChain.Cluster> clusters, List<ClusterVerdict> verdicts) {
        ProviderChain.Session session = chain == null ? null : chain.start();
        int movementLeft = MOVEMENT_READS;
        List<Diagnosed> out = new ArrayList<>();
        for (ProviderChain.Cluster c : clusters) {
            ProviderChain.Cluster asked = withMovement(c, movementLeft, null);
            ProviderChain.Result result = diagnose(runId, session, asked);
            Set<String> players = c.cases().stream().map(Case::playerId).collect(Collectors.toSet());
            // Only players of the cluster are read: the model's list is not trusted as tool input.
            List<String> wanted = result.diagnosis().needMovementFor().stream()
                    .filter(players::contains).distinct().limit(movementLeft).toList();
            if (!wanted.isEmpty()) {
                movementLeft -= wanted.size();
                Map<String, Object> movement = new LinkedHashMap<>();
                wanted.forEach(p -> movement.put(p, movement(runId, p)));
                asked = withMovement(c, 0, movement);
                result = diagnose(runId, session, asked);
            }
            Diagnosis d = result.diagnosis();
            verdicts.add(new ClusterVerdict(c.pattern(), c.zone(), caseIds(c.cases()), String.valueOf(d.verdict()), d.action(),
                    result.provider()));
            out.add(new Diagnosed(asked, d, result.provider()));
        }
        return out;
    }

    private ProviderChain.Result diagnose(String runId, ProviderChain.Session session, ProviderChain.Cluster cluster) {
        if (session == null) {
            return new ProviderChain.Result(ProviderChain.ruleOnlyVerdict(cluster), ProviderChain.RULE_ONLY, List.of());
        }
        ProviderChain.Result result = session.diagnose(cluster);
        Map<String, Object> ruleOnlyInput = Map.of("cluster", label(cluster.pattern(), cluster.zone()), "ask", cluster.movement() == null ? 1 : 2);
        for (ProviderChain.Attempt a : result.attempts()) {
            // input the messages sent and output the raw reply; the rule-only verdict has neither, so its cluster and verdict.
            if (store != null) {
                store.diagnoseStep(runId, a.messages() != null ? a.messages() : ruleOnlyInput, a.reply() != null ? a.reply() : a.diagnosis(), a);
            }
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

    /**
     * Section 1 "Validator": a failed cluster puts its cases in unclear and its reason in failures. A passing cluster drops
     * cases without evidence IDs and, for a sanction, cases without 2 rule hits or a model score of at least 0.95.
     */
    static List<Valid> validate(List<Diagnosed> diagnosed, Set<String> unclear, Map<String, String> failures) {
        List<Valid> valid = new ArrayList<>();
        for (Diagnosed x : diagnosed) {
            ProviderChain.Cluster c = x.cluster();
            String reason = failure(x);
            if (reason != null) {
                failures.put(label(c.pattern(), c.zone()), reason);
                c.cases().forEach(k -> unclear.add(k.caseId()));
                continue;
            }
            boolean sanction = x.diagnosis().action().equals("SANCTION");
            List<Case> kept = new ArrayList<>();
            for (Case k : c.cases()) {
                boolean evidence = k.evidenceIds() != null && !k.evidenceIds().isEmpty();
                if (evidence && (!sanction || k.ruleHits().size() >= 2 || k.modelScore() >= 0.95)) {
                    kept.add(k);
                } else {
                    unclear.add(k.caseId());
                }
            }
            String level = !sanction ? null : "WARN".equals(x.diagnosis().level()) ? "WARN" : LEVELS.get(c.pattern());
            valid.add(new Valid(x, kept, level));
        }
        return valid;
    }

    /** Why a cluster's diagnosis cannot be acted on, or null. */
    static String failure(Diagnosed x) {
        ProviderChain.Cluster c = x.cluster();
        Diagnosis d = x.diagnosis();
        if (d.verdict() == Verdict.UNCLEAR || "NONE".equals(d.action())) {
            return "verdict " + d.verdict() + ", action " + d.action();
        }
        List<String> allowed = ProviderChain.ALLOWED_ACTIONS.get(c.pattern());
        if (allowed == null) return "pattern " + c.pattern() + " has no allowed actions";
        String schema = ProviderChain.schemaError(d, c, allowed);
        if (schema != null) return schema;
        boolean fits = switch (d.action()) {
            case "SANCTION" -> d.verdict() == Verdict.LIKELY_CHEATING;
            // Any verdict but UNCLEAR, which returned above.
            case "WEIGHT" -> true;
            default -> d.verdict() == Verdict.LIKELY_FALSE_POSITIVE;
        };
        if (!fits) return "verdict " + d.verdict() + " does not fit action " + d.action();
        Set<String> evidence = c.cases().stream().filter(k -> k.evidenceIds() != null)
                .flatMap(k -> k.evidenceIds().stream()).collect(Collectors.toCollection(HashSet::new));
        // A DOMINANCE cluster has no cases: its evidence is its hexes (Alex, W3 D1).
        if (c.hexes() != null) c.hexes().forEach(h -> evidence.add((String) h.get("h3")));
        List<String> unknown = d.evidenceIds().stream().filter(id -> !evidence.contains(id)).toList();
        if (!unknown.isEmpty()) return "evidence IDs not in the cluster's cases: " + unknown;
        return null;
    }

    /** Section 1 "Tool arguments" and "dedupe_key", in proposal order: sanctions, dismissals, rules, masks, weights. */
    static List<Plan> plans(List<Valid> valid, LocalDate day, String seasonEnd) {
        List<Plan> out = new ArrayList<>();
        for (String kind : KINDS) {
            for (Valid v : valid) {
                ProviderChain.Cluster c = v.diagnosed().cluster();
                String action = v.diagnosed().diagnosis().action();
                String rationale = v.diagnosed().diagnosis().rationale();
                String provider = v.diagnosed().provider();
                String key = kind + ":" + label(c.pattern(), c.zone()) + ":" + day;
                List<Case> cases = v.cases();
                switch (kind) {
                    case "sanction" -> {
                        if (!action.equals("SANCTION")) continue;
                        List<String> players = players(cases);
                        for (int i = 0; i * SANCTION_BATCH < players.size(); i++) {
                            List<String> batch = players.subList(i * SANCTION_BATCH, Math.min(players.size(), (i + 1) * SANCTION_BATCH));
                            List<Case> batchCases = cases.stream().filter(k -> batch.contains(k.playerId())).toList();
                            out.add(new Plan(kind, batchKey(key, i), batchCases, v.level(), c.pattern(),
                                    args("playerIds", batch, "level", v.level(), "caseIds", caseIds(batchCases)), rationale, provider));
                        }
                    }
                    case "dismiss" -> {
                        if (!action.startsWith("DISMISS")) continue;
                        for (int i = 0; i * DISMISSAL_BATCH < cases.size(); i++) {
                            List<Case> batch = cases.subList(i * DISMISSAL_BATCH, Math.min(cases.size(), (i + 1) * DISMISSAL_BATCH));
                            out.add(new Plan(kind, batchKey(key, i), batch, null, c.pattern(),
                                    args("caseIds", caseIds(batch), "pattern", c.pattern()), rationale, provider));
                        }
                    }
                    case "rule" -> {
                        if (!action.equals("DISMISS_AND_RULE") || cases.isEmpty()) continue;
                        out.add(new Plan(kind, key, cases, null, c.pattern(), args("rule", "TELEPORT", "parameter", "accuracyGateM",
                                "newValue", 30, "zone", c.zone(), "evidence", caseIds(cases)), rationale, provider));
                    }
                    case "mask" -> {
                        if (!action.equals("DISMISS_AND_MASK") || cases.isEmpty()) continue;
                        List<String> hexes = cases.stream().filter(k -> k.hexes() != null).flatMap(k -> k.hexes().stream())
                                .distinct().limit(MAX_HEXES).toList();
                        out.add(new Plan(kind, key, cases, null, c.pattern(),
                                args("hexes", hexes, "reason", "TRANSIT", "evidence", caseIds(cases)), rationale, provider));
                    }
                    case "weight" -> {
                        if (!action.equals("WEIGHT")) continue;
                        List<String> hexes = c.hexes().stream().map(h -> (String) h.get("h3")).toList();
                        out.add(new Plan(kind, key, List.of(), null, c.pattern(),
                                args("hexes", hexes, "weight", 0.5, "until", seasonEnd, "evidence", hexes), rationale, provider));
                    }
                    default -> throw new IllegalStateException(kind);
                }
            }
        }
        return out;
    }

    private static String batchKey(String key, int index) {
        return index == 0 ? key : key + "#" + (index + 1);
    }

    private static Map<String, Object> args(Object... pairs) {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            args.put((String) pairs[i], pairs[i + 1]);
        }
        return args;
    }

    /** tools/list, all pages; the server being down here fails the run like a gather read. */
    private Set<String> offeredTools(String runId) {
        Set<String> names;
        try {
            names = mcp.listTools().tools().stream().map(Tool::name).collect(Collectors.toCollection(TreeSet::new));
        } catch (RuntimeException e) {
            step(runId, "ACT", "tools/list", null, Map.of("error", String.valueOf(e.getMessage())));
            throw new GatherFailed(e);
        }
        step(runId, "ACT", "tools/list", null, Map.of("tools", names));
        return names;
    }

    /** The first skip reason that applies, or null: linked, duplicate, repeat, already applied, tool not offered, no hexes. */
    private String skipReason(Plan p, Set<String> offered, List<Listed> listed, LocalDate day,
                              Map<String, Map<String, Double>> overrides) {
        if (store != null && store.isLinked(p.key())) return "linked";
        if (duplicate(p, listed)) return "duplicate";
        if (repeat(p, listed, day)) return "repeat";
        if (alreadyApplied(p, overrides)) return "already applied";
        if (!offered.contains(TOOLS.get(p.kind()))) return "tool not offered";
        if (p.kind().equals("mask") && ((List<?>) p.args().get("hexes")).isEmpty()) return "no hexes";
        return null;
    }

    /** A rule proposal whose parameter already has its newValue in its zone (null zone: *) in the detector. */
    static boolean alreadyApplied(Plan p, Map<String, Map<String, Double>> overrides) {
        if (!p.kind().equals("rule")) return false;
        Object zone = p.args().get("zone");
        Double inForce = overrides.getOrDefault(zone == null ? "*" : zone.toString(), Map.of()).get(String.valueOf(p.args().get("parameter")));
        return inForce != null && inForce == ((Number) p.args().get("newValue")).doubleValue();
    }

    /** A PENDING, APPROVED or APPLIED proposal with the same dedupe_key or any of the same case IDs. */
    static boolean duplicate(Plan p, List<Listed> listed) {
        Set<String> ids = Set.copyOf(caseIds(p.cases()));
        // a live capture hold names the same case but is not the night's decision on it (Week 4 trigger)
        return listed.stream().anyMatch(l -> Set.of("PENDING", "APPROVED", "APPLIED").contains(l.status())
                && (p.key().equals(l.dedupeKey()) || ledgerKey(p.key()).equals(l.dedupeKey())
                    || !"CAPTURE_HOLD".equals(l.proposalType()) && l.caseIds() != null && l.caseIds().stream().anyMatch(ids::contains)));
    }

    /** A REJECTED proposal of the same type from the 14 days before the run's day, on any of the same players (sanction) or the same pattern. */
    static boolean repeat(Plan p, List<Listed> listed, LocalDate day) {
        Instant since = day.minusDays(REPEAT_DAYS).atStartOfDay(ZoneOffset.UTC).toInstant();
        Set<String> players = Set.copyOf(players(p.cases()));
        return listed.stream().anyMatch(l -> "REJECTED".equals(l.status()) && TYPES.get(p.kind()).equals(l.proposalType())
                && l.occurredAt() != null && !l.occurredAt().isBefore(since)
                && (p.kind().equals("sanction")
                        ? l.playerIds() != null && l.playerIds().stream().anyMatch(players::contains)
                        : samePattern(p, l)));
    }

    /** Rule, mask and weight tools send no pattern, so an entry without one is matched on its dedupe_key's "<action>:<pattern>" (Alex, W3 D1). */
    private static boolean samePattern(Plan p, Listed l) {
        if (l.pattern() != null || p.kind().equals("dismiss")) return p.pattern().equals(l.pattern());
        return l.dedupeKey() != null && (p.kind() + ":" + p.pattern()).equals(l.dedupeKey().replaceFirst("^([^:]+:[^:@.]+).*$", "$1"));
    }

    /** The form arena-mcp files a key under: @ as . and # as -, until the ledger accepts them (W4 takeover, Q2). */
    static String ledgerKey(String key) {
        return key.replace('@', '.').replace('#', '-');
    }

    private Proposal act(String runId, Plan p) {
        String tool = TOOLS.get(p.kind());
        Map<String, Object> args = new LinkedHashMap<>(p.args());
        // arena-mcp files the proposal under this key, so list_proposals returns it (W4 takeover, Q2).
        args.put("dedupeKey", p.key());
        // Only these two tools take a rationale (contracts/mcp/tools.json).
        if (p.kind().equals("sanction") || p.kind().equals("dismiss")) {
            args.put("rationale", p.rationale());
        }
        CallToolResult result;
        try {
            result = mcp.callTool(new CallToolRequest(tool, args));
        } catch (RuntimeException e) {
            step(runId, "ACT", tool, args, Map.of("error", String.valueOf(e.getMessage())));
            return proposal(p, null, String.valueOf(e.getMessage()));
        }
        step(runId, "ACT", tool, args, output(text(result)));
        if (Boolean.TRUE.equals(result.isError())) {
            return proposal(p, null, text(result));
        }
        try {
            String proposalId = json.readTree(text(result)).path("proposalId").asString(null);
            return proposal(p, proposalId, proposalId == null ? "No proposalId in the answer" : null);
        } catch (RuntimeException e) {
            return proposal(p, null, String.valueOf(e.getMessage()));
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

    /** level only on a sanction and pattern only on a dismissal, as in Week 2. */
    private static Proposal proposal(Plan p, String proposalId, String error) {
        return new Proposal(TOOLS.get(p.kind()), p.key(), caseIds(p.cases()), players(p.cases()),
                p.kind().equals("sanction") ? p.level() : null, p.kind().equals("dismiss") ? p.pattern() : null,
                p.args(), p.rationale(), p.provider(), proposalId, error);
    }

    private static List<String> caseIds(List<Case> cases) {
        return cases.stream().map(Case::caseId).toList();
    }

    private static List<String> players(List<Case> cases) {
        return cases.stream().map(Case::playerId).distinct().toList();
    }

    private static String text(CallToolResult result) {
        return result.content().stream().filter(TextContent.class::isInstance)
                .map(c -> ((TextContent) c).text()).collect(Collectors.joining("\n"));
    }
}
