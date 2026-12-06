package cityconquest.ledger.match;

import java.security.Principal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

import cityconquest.ledger.outbox.OutboxWriter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Match start and stop (ADMIN). They record the match and publish MatchStarted and MatchStopped on game.events.v1;
 * points and captures do not depend on them. A match id is used once; at most one match runs at a time.
 */
@RestController
@RequestMapping("/v1/matches/{id}")
class MatchController {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._:-]{1,180}");

    record Match(String matchId, String status, Instant startedAt, Instant stoppedAt) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    MatchController(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    @PostMapping("/start")
    @Transactional
    Match start(Principal principal, @PathVariable String id) {
        check(id);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM match WHERE id = :id)").param("id", id).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "match " + id + " exists already; a match id is used once");
        }
        try {
            jdbc.sql("INSERT INTO match (id, status, started_at, started_by) VALUES (:id, 'RUNNING', :now, :by)")
                    .param("id", id).param("now", now.atOffset(ZoneOffset.UTC)).param("by", principal.getName()).update();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "another match is running, or match " + id + " exists");
        }
        ObjectNode event = event("MatchStarted", id, 1, now, principal.getName());
        outbox.append("MatchStarted", id, id, 1, event);
        return new Match(id, "RUNNING", now, null);
    }

    @PostMapping("/stop")
    @Transactional
    Match stop(Principal principal, @PathVariable String id) {
        check(id);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant started = jdbc.sql("""
                UPDATE match SET status = 'STOPPED', stopped_at = :now, stopped_by = :by
                WHERE id = :id AND status = 'RUNNING' RETURNING started_at""")
                .param("now", now.atOffset(ZoneOffset.UTC)).param("by", principal.getName()).param("id", id)
                .query((rs, n) -> rs.getTimestamp(1).toInstant()).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "match " + id + " is not running"));
        ObjectNode event = event("MatchStopped", id, 2, now, principal.getName());
        event.put("startedAt", started.toString());
        outbox.append("MatchStopped", id, id, 2, event);
        return new Match(id, "STOPPED", started, now);
    }

    private ObjectNode event(String type, String id, long version, Instant now, String by) {
        ObjectNode e = json.createObjectNode();
        e.put("type", type);
        e.put("aggregateId", id);
        e.put("aggregateVersion", version);
        e.put("matchId", id);
        e.put("occurredAt", now.toString());
        e.put("by", by);
        return e;
    }

    private static void check(String id) {
        if (!ID.matcher(id).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "match id must match [A-Za-z0-9._:-]{1,180}");
        }
    }
}
