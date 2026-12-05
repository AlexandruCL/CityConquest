package cityconquest.agent;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import cityconquest.agent.RuleLoop.Run;

@RestController
public class RunController {

    public record RunRequest(Boolean dryRun, String day) {}

    private final RuleLoop loop;
    private final AgentStore store;

    public RunController(RuleLoop loop, AgentStore store) {
        this.loop = loop;
        this.store = store;
    }

    @PostMapping("/v1/runs")
    @ResponseStatus(HttpStatus.CREATED)
    public Run create(@RequestBody(required = false) RunRequest request) {
        if (request == null || request.dryRun() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "dryRun is required");
        }
        LocalDate day;
        try {
            day = request.day() == null ? LocalDate.now(ZoneOffset.UTC).minusDays(1) : LocalDate.parse(request.day());
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "day must be YYYY-MM-DD");
        }
        String runId = "run_" + UUID.randomUUID();
        // W3C trace ID: 32 lowercase hex, random.
        String traceId = UUID.randomUUID().toString().replace("-", "");
        if (!store.takeLease(runId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another run is in progress");
        }
        try {
            store.insertRun(runId, traceId, day, request.dryRun(), "MANUAL");
            Run run;
            try {
                run = loop.run(runId, traceId, day, request.dryRun());
            } catch (RuntimeException e) {
                boolean mcpDown = e instanceof RuleLoop.GatherFailed;
                store.finishRun(new Run(runId, traceId, "FAILED", request.dryRun(), day.toString(), 0, List.of(), List.of(), List.of(), List.of(),
                        mcpDown ? "MCP server unavailable" : "Run failed", "MANUAL"));
                throw mcpDown ? new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MCP server unavailable", e) : e;
            }
            store.finishRun(run);
            return run;
        } finally {
            store.releaseLease(runId);
        }
    }

    @GetMapping("/v1/runs/{id}")
    public Run get(@PathVariable String id) {
        return store.findRun(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run " + id + " not found"));
    }

    @GetMapping("/v1/runs/{id}/trace")
    public AgentStore.Trace trace(@PathVariable String id) {
        return store.trace(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run " + id + " not found"));
    }
}
