package cityconquest.agent;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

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

    // shortcut: runs live in memory and are lost on restart; WK2-9 moves them to agentdb.
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    // shortcut: one run at a time in this process only; WK2-9 replaces it with the agent_lease row.
    private final AtomicBoolean running = new AtomicBoolean();
    private final RuleLoop loop;

    public RunController(RuleLoop loop) {
        this.loop = loop;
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
        if (!running.compareAndSet(false, true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another run is in progress");
        }
        String runId = "run_" + UUID.randomUUID();
        try {
            Run run = loop.run(runId, day, request.dryRun());
            runs.put(runId, run);
            return run;
        } catch (RuleLoop.GatherFailed e) {
            runs.put(runId, new Run(runId, "FAILED", request.dryRun(), day.toString(), 0, List.of(), List.of(), List.of(),
                    "MCP server unavailable"));
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "MCP server unavailable", e);
        } finally {
            running.set(false);
        }
    }

    @GetMapping("/v1/runs/{id}")
    public Run get(@PathVariable String id) {
        Run run = runs.get(id);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Run " + id + " not found");
        }
        return run;
    }
}
