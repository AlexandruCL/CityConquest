package cityconquest.fairplay;

import java.util.ArrayList;
import java.util.List;

/**
 * One player's state in the {@code player-windows} store: the last good fix, the run of fast steps, the last 30 minutes
 * as one-minute buckets (a sliding window, design §1.1 and H12, that a jump across a border cannot hide in) and the
 * player's case of the day. JSON in the store and its changelog, so a standby replica or a restart has it all.
 */
public final class PlayerWindow {
    public String playerId;
    public boolean seen;
    public long lastSeq;
    public long lastSeenMs;
    /** The last position within the accuracy gate. */
    public Fix last;
    /** When the current run of steps above the speed limit began, or -1. */
    public long fastSinceMs = -1;
    /** The speed of the last good step, for acceleration, or -1. */
    public double lastStepKmh = -1;
    public List<Minute> minutes = new ArrayList<>();
    /** Today's case, or null while no rule has hit. */
    public Case kase;

    public static final class Fix {
        public double lat, lon;
        public long atMs, seq;
        public String h3;

        public Fix() {}

        Fix(Position p) {
            h3 = p.h3();
            lat = p.lat();
            lon = p.lon();
            atMs = p.atMs();
            seq = p.deviceSeq();
        }
    }

    /** One minute of the window. */
    public static final class Minute {
        public long minute;
        public int positions, mock, lowAccuracy, lowAccuracyJumps, teleports, fastSteps;
        public long steps;
        public double distanceM, accuracySum, maxKmh, maxAccelMs2, maxJumpM, speedGapSum;

        public Minute() {}

        Minute(long minute) {
            this.minute = minute;
        }
    }

    /** The case of one UTC day: every rule that hit, the evidence, and the version W4 keeps the highest of. */
    public static final class Case {
        public String day, caseId;
        public long version;
        public List<String> ruleHits = new ArrayList<>();
        public List<String> evidenceIds = new ArrayList<>();
        /** The distinct cells of the evidence positions, most recent first, at most 30. */
        public List<String> hexes = new ArrayList<>();
        public String zone;
    }
}
