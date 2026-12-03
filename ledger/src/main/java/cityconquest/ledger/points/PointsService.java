package cityconquest.ledger.points;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.outbox.OutboxWriter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class PointsService {
    private record TeamScore(String team, BigDecimal points) {}

    private final JdbcClient jdbc;
    private final OutboxWriter outbox;
    private final JsonMapper json;

    PointsService(JdbcClient jdbc, OutboxWriter outbox, JsonMapper json) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.json = json;
    }

    /** One transaction: dedupe, one team_points row and one TeamPointsAwarded per team. Callable directly. */
    @Transactional
    public void award(AwardTeamPoints cmd) {
        int fresh = jdbc.sql("INSERT INTO processed_command (command_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", cmd.commandId()).update();
        if (fresh == 0) {
            return; // duplicate
        }
        Instant minute = Instant.parse(cmd.minute());
        long version = minute.getEpochSecond() / 60; // whole minutes since the Unix epoch

        List<TeamScore> scores = jdbc.sql("""
                SELECT t.id, coalesce(sum(CASE WHEN h.bonus_until IS NOT NULL AND h.bonus_until <= :minute THEN 1 ELSE h.weight END), 0)
                FROM team t LEFT JOIN hex h ON h.owner_team = t.id AND h.masked = false
                GROUP BY t.id ORDER BY t.id""")
                .param("minute", java.sql.Timestamp.from(minute))
                .query((rs, n) -> new TeamScore(rs.getString(1), HexService.plain(rs.getBigDecimal(2))))
                .list();

        for (TeamScore s : scores) {
            int inserted = jdbc.sql("""
                    INSERT INTO team_points (season_id, team_id, minute, points)
                    VALUES (:season, :team, :minute, :points) ON CONFLICT DO NOTHING""")
                    .param("season", cmd.seasonId()).param("team", s.team())
                    .param("minute", java.sql.Timestamp.from(minute)).param("points", s.points())
                    .update();
            if (inserted == 0) {
                continue; // this minute was already awarded under another commandId: no second event
            }
            ObjectNode awarded = json.createObjectNode();
            awarded.put("type", "TeamPointsAwarded");
            awarded.put("aggregateId", s.team());
            awarded.put("aggregateVersion", version);
            awarded.put("teamId", s.team());
            awarded.put("seasonId", cmd.seasonId());
            awarded.put("minute", minute.toString());
            awarded.put("points", s.points());
            outbox.append("TeamPointsAwarded", s.team(), s.team(), version, awarded);
        }
    }
}
