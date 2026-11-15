package cityconquest.ledger.capture;

import java.util.List;
import java.util.Objects;

/** CaptureCompleted from game.commands.v1 (contracts/schemas/CaptureCompleted.schema.json). */
public record CaptureCommand(
        String commandId, String h3, String region, String toTeam, String fromTeam,
        Long seenOwnerVersion, List<Contributor> contributors, String engineTs) {

    public record Contributor(String playerId, long sanctionVersion) {}

    public CaptureCommand {
        Objects.requireNonNull(commandId, "commandId");
        Objects.requireNonNull(h3, "h3");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(toTeam, "toTeam");
        Objects.requireNonNull(seenOwnerVersion, "seenOwnerVersion");
        Objects.requireNonNull(contributors, "contributors");
        Objects.requireNonNull(engineTs, "engineTs");
    }
}
