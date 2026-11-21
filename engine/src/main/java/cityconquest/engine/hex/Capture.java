package cityconquest.engine.hex;

import java.util.List;

import cityconquest.engine.Team;

/** A capture decided by a hex; becomes CaptureCompleted once the actor stamps engineTs. */
public record Capture(String commandId, String h3, String region, Team toTeam, Team fromTeam,
                      long seenOwnerVersion, List<Contributor> contributors) {

    /** Deterministic: the same hex, version and team always give the same ID, so a re-send is a ledger duplicate. */
    static String commandId(String h3, long seenOwnerVersion, Team toTeam) {
        return "cap-" + h3 + "-" + seenOwnerVersion + "-" + toTeam;
    }
}
