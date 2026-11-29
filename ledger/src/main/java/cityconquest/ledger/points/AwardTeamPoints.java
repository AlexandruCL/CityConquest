package cityconquest.ledger.points;

import java.time.Instant;
import java.util.Objects;

/** AwardTeamPoints from game.commands.v1 (contracts/schemas/AwardTeamPoints.schema.json). A bad value throws, so the record goes to retry and the DLT. */
public record AwardTeamPoints(String commandId, String seasonId, String minute) {
    public AwardTeamPoints {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(seasonId, "seasonId");
        Objects.requireNonNull(minute, "minute");
        Instant.parse(minute);
    }
}
