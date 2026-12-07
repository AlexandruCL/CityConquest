package cityconquest.ledger.player;

import java.security.Principal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import cityconquest.ledger.outbox.OutboxWriter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@RestController
@RequestMapping("/v1/players")
class PlayerController {
    record JoinRequest(@NotBlank @Size(min = 3, max = 20) String handle, @NotBlank String teamId) {}

    record Player(String id, String handle, String teamId, String status, long sanctionVersion, Instant joinedAt) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    PlayerController(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    /** One transaction: the insert and its PlayerJoined outbox row; a 400 or 409 throws before the write and rolls back. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Player join(Principal principal, @Valid @RequestBody JoinRequest body) {
        String caller = principal.getName();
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
        Player player = find(caller);
        ObjectNode joined = json.createObjectNode();
        joined.put("type", "PlayerJoined");
        joined.put("aggregateId", player.id());
        joined.put("aggregateVersion", 0);
        joined.put("playerId", player.id());
        joined.put("handle", player.handle());
        joined.put("teamId", player.teamId());
        joined.put("sanctionVersion", player.sanctionVersion());
        joined.put("joinedAt", player.joinedAt().toString());
        outbox.append("PlayerJoined", player.id(), player.id(), 0, joined);
        return player;
    }

    record SanctionView(String level, Instant startsAt, Instant endsAt, String proposalId) {}

    record Me(String id, String handle, String teamId, String status, long sanctionVersion, Instant joinedAt,
            List<SanctionView> sanctions) {}

    @GetMapping("/me")
    Me me(Principal principal) {
        Player p = find(principal.getName());
        // A WARN has no ends_at: it stays listed for 30 days after starts_at. SHADOW_FLAG is never shown.
        List<SanctionView> sanctions = jdbc.sql("""
                SELECT level, starts_at, ends_at, proposal_id FROM sanction
                WHERE player_id = :id AND level <> 'SHADOW_FLAG'
                  AND ((ends_at IS NULL AND starts_at > now() - interval '30 days') OR ends_at > now() - interval '30 days')
                ORDER BY starts_at DESC, id""")
                .param("id", p.id())
                .query((rs, n) -> new SanctionView(rs.getString("level"),
                        rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                        Optional.ofNullable(rs.getObject("ends_at", OffsetDateTime.class)).map(OffsetDateTime::toInstant).orElse(null),
                        rs.getString("proposal_id")))
                .list();
        // Computed on read, so no job ends a suspension; SUSPENDED is never stored.
        boolean suspended = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM sanction WHERE player_id = :id AND level IN ('SUSPEND_24H','SUSPEND_7D')
                  AND starts_at <= now() AND ends_at > now())""")
                .param("id", p.id()).query(Boolean.class).single();
        return new Me(p.id(), p.handle(), p.teamId(), suspended ? "SUSPENDED" : p.status(), p.sanctionVersion(),
                p.joinedAt(), sanctions);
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
