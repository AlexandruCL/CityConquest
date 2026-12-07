package cityconquest.ledger.player;

import java.security.Principal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import cityconquest.ledger.outbox.OutboxWriter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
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

    private static final Logger log = LoggerFactory.getLogger(PlayerController.class);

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
            if (jdbc.sql("SELECT status FROM player WHERE id = :id").param("id", caller).query(String.class).single()
                    .equals("DELETED")) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "the account of player " + caller + " was deleted");
            }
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
        if (p.status().equals("DELETED")) {
            throw notFound(p.id());
        }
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

    /** Anonymises in one transaction; the player row is locked first, the order captures and sanctions use. */
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void delete(Principal principal) {
        String id = principal.getName();
        String status = jdbc.sql("SELECT status FROM player WHERE id = :id FOR UPDATE").param("id", id)
                .query(String.class).optional().orElse("DELETED");
        if (status.equals("DELETED")) {
            throw notFound(id);
        }
        byte[] random = new byte[6];
        new SecureRandom().nextBytes(random);
        String handle = "deleted_" + HexFormat.of().formatHex(random);
        long version = jdbc.sql("""
                UPDATE player SET handle = :handle, status = 'DELETED', sanction_version = sanction_version + 1
                WHERE id = :id RETURNING sanction_version""")
                .param("handle", handle).param("id", id).query(Long.class).single();
        // The literal type = 'PlayerJoined' lets the planner use the partial index domain_event_player_joined.
        jdbc.sql("""
                UPDATE domain_event SET payload = jsonb_set(payload, '{handle}', to_jsonb(CAST(:handle AS text)))
                WHERE type = 'PlayerJoined' AND aggregate_id = :id""")
                .param("handle", handle).param("id", id).update();
        ObjectNode deleted = json.createObjectNode();
        deleted.put("type", "PlayerDeleted");
        deleted.put("aggregateId", id);
        deleted.put("aggregateVersion", version);
        deleted.put("playerId", id);
        deleted.put("deletedAt", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());
        outbox.append("PlayerDeleted", id, id, version, deleted);
        log.info("player {} deleted their account", id);
    }

    private static ResponseStatusException notFound(String id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "no player " + id);
    }

    private Player find(String id) {
        return jdbc.sql("SELECT id, handle, team_id, status, sanction_version, joined_at FROM player WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new Player(rs.getString("id"), rs.getString("handle"), rs.getString("team_id"),
                        rs.getString("status"), rs.getLong("sanction_version"),
                        rs.getObject("joined_at", OffsetDateTime.class).toInstant()))
                .optional()
                .orElseThrow(() -> notFound(id));
    }
}
