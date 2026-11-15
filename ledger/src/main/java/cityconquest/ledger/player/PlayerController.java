package cityconquest.ledger.player;

import java.time.Instant;
import java.time.OffsetDateTime;

import cityconquest.ledger.auth.DevAuthInterceptor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/players")
class PlayerController {
    record JoinRequest(@NotBlank @Size(min = 3, max = 20) String handle, @NotBlank String teamId) {}

    record Player(String id, String handle, String teamId, String status, long sanctionVersion, Instant joinedAt) {}

    private final JdbcClient jdbc;

    PlayerController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Player join(@RequestAttribute(DevAuthInterceptor.CALLER) String caller, @Valid @RequestBody JoinRequest body) {
        boolean team = jdbc.sql("SELECT EXISTS (SELECT 1 FROM team WHERE id = :id)").param("id", body.teamId())
                .query(Boolean.class).single();
        if (!team) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unknown team " + body.teamId());
        }
        int created;
        try {
            // ON CONFLICT (id) only: a handle clash must raise, not be swallowed.
            created = jdbc.sql("""
                    INSERT INTO player (id, handle, team_id, joined_at) VALUES (:id, :handle, :team, now())
                    ON CONFLICT (id) DO NOTHING""")
                    .param("id", caller).param("handle", body.handle()).param("team", body.teamId()).update();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "handle " + body.handle() + " is already taken");
        }
        if (created == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "player " + caller + " has already joined");
        }
        return find(caller);
    }

    @GetMapping("/me")
    Player me(@RequestAttribute(DevAuthInterceptor.CALLER) String caller) {
        return find(caller);
    }

    private Player find(String id) {
        return jdbc.sql("SELECT id, handle, team_id, status, sanction_version, joined_at FROM player WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new Player(rs.getString("id"), rs.getString("handle"), rs.getString("team_id"),
                        rs.getString("status"), rs.getLong("sanction_version"),
                        rs.getObject("joined_at", OffsetDateTime.class).toInstant()))
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no player " + id));
    }
}
