package cityconquest.agent;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import cityconquest.agent.RuleLoop.Run;

/** Runs, steps, proposal links and the one-run lease in agentdb. */
@Component
public class AgentStore {

    /** GET /v1/runs/{id}/trace (section 1). */
    public record Trace(String runId, String traceId, List<Step> steps) {}

    public record Step(int seq, String kind, String tool, String provider, String model, JsonNode input, JsonNode output,
                       Integer latencyMs, Integer tokensIn, Integer tokensOut, String error, OffsetDateTime at) {}

    private final JdbcClient db;
    private final JsonMapper json;

    public AgentStore(JdbcClient db, JsonMapper json) {
        this.db = db;
        this.json = json;
    }

    /** True when this run now holds the lease: no lease row, or the previous holder's lease has expired. */
    public boolean takeLease(String runId) {
        return db.sql("""
                INSERT INTO agent_lease(name, run_id, expires_at) VALUES ('steward', ?, now() + interval '10 minutes')
                ON CONFLICT (name) DO UPDATE SET run_id = excluded.run_id, expires_at = excluded.expires_at
                WHERE agent_lease.expires_at < now() RETURNING run_id""")
                .param(runId).query(String.class).optional().isPresent();
    }

    public void releaseLease(String runId) {
        db.sql("DELETE FROM agent_lease WHERE name = 'steward' AND run_id = ?").param(runId).update();
    }

    public void insertRun(String runId, String traceId, LocalDate day, boolean dryRun, String trigger) {
        db.sql("INSERT INTO agent_run(id, trace_id, day, dry_run, status, started_at, trigger) VALUES (?, ?, ?, ?, 'RUNNING', now(), ?)")
                .params(runId, traceId, day, dryRun, trigger).update();
    }

    public void finishRun(Run run) {
        db.sql("UPDATE agent_run SET status = ?, finished_at = now(), case_count = ?, summary = ?, result = ?::jsonb WHERE id = ?")
                .params(run.status(), run.caseCount(), run.summary(), json.writeValueAsString(run), run.runId()).update();
    }

    /** A run still RUNNING has no result yet; it is read from its columns. */
    public Optional<Run> findRun(String runId) {
        return db.sql("SELECT id, trace_id, day, dry_run, status, case_count, summary, result, trigger FROM agent_run WHERE id = ?")
                .param(runId)
                .query((rs, n) -> rs.getString("result") != null ? json.readValue(rs.getString("result"), Run.class).withTrigger(rs.getString("trigger"))
                        : new Run(rs.getString("id"), rs.getString("trace_id"), rs.getString("status"), rs.getBoolean("dry_run"), rs.getString("day"),
                                rs.getInt("case_count"), List.of(), List.of(), List.of(), List.of(), rs.getString("summary"), rs.getString("trigger")))
                .optional();
    }

    /** Steps of one run are appended from one thread, so the next seq is read from the table. */
    public void step(String runId, String kind, String tool, Object input, Object output) {
        db.sql("""
                INSERT INTO agent_step(run_id, seq, kind, tool, input, output, at)
                VALUES (?, (SELECT coalesce(max(seq), 0) + 1 FROM agent_step WHERE run_id = ?), ?, ?, ?::jsonb, ?::jsonb, now())""")
                .params(runId, runId, kind, tool, jsonOrNull(input), jsonOrNull(output)).update();
    }

    /** One model call (or the rule-only verdict) as a DIAGNOSE step. */
    public void diagnoseStep(String runId, Object input, Object output, ProviderChain.Attempt a) {
        db.sql("""
                INSERT INTO agent_step(run_id, seq, kind, input, output, provider, model, latency_ms, tokens_in, tokens_out, error, at)
                VALUES (?, (SELECT coalesce(max(seq), 0) + 1 FROM agent_step WHERE run_id = ?), 'DIAGNOSE', ?::jsonb, ?::jsonb,
                        ?, ?, ?, ?, ?, ?, now())""")
                .params(runId, runId, jsonOrNull(input), jsonOrNull(output), a.provider(), a.model(), (int) a.latencyMs(),
                        a.tokensIn(), a.tokensOut(), a.error())
                .update();
    }

    /** The run's trace ID and steps in seq order; empty when there is no such run. */
    public Optional<Trace> trace(String runId) {
        return db.sql("SELECT trace_id FROM agent_run WHERE id = ?").param(runId)
                .query((rs, n) -> new Trace(runId, rs.getString("trace_id"), List.of())).optional()
                .map(t -> new Trace(runId, t.traceId(), db.sql("""
                        SELECT seq, kind, tool, provider, model, input, output, latency_ms, tokens_in, tokens_out, error, at
                        FROM agent_step WHERE run_id = ? ORDER BY seq""").param(runId)
                        .query((rs, n) -> new Step(rs.getInt("seq"), rs.getString("kind"), rs.getString("tool"), rs.getString("provider"),
                                rs.getString("model"), jsonNode(rs.getString("input")), jsonNode(rs.getString("output")),
                                rs.getObject("latency_ms", Integer.class), rs.getObject("tokens_in", Integer.class),
                                rs.getObject("tokens_out", Integer.class), rs.getString("error"), rs.getObject("at", OffsetDateTime.class)))
                        .list()));
    }

    public boolean isLinked(String dedupeKey) {
        return db.sql("SELECT 1 FROM proposal_link WHERE dedupe_key = ?").param(dedupeKey).query(Integer.class).optional().isPresent();
    }

    public void link(String dedupeKey, String runId, String tool, String proposalId) {
        db.sql("INSERT INTO proposal_link(dedupe_key, run_id, tool, proposal_id, created_at) VALUES (?, ?, ?, ?, now())")
                .params(dedupeKey, runId, tool, proposalId).update();
    }

    private JsonNode jsonNode(String text) {
        return text == null ? null : json.readTree(text);
    }

    private String jsonOrNull(Object value) {
        return value == null ? null : json.writeValueAsString(value);
    }
}
