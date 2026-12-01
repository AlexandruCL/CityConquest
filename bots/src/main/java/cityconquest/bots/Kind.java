package cityconquest.bots;

/**
 * What a bot is, with its ground-truth label (design §3.2: "5% labelled cheaters (teleport, spoofed speed, mock flag)";
 * §3.10: the patterns of the seeded night). {@link #pattern()} is the {@code pattern} column of the labels file.
 */
public enum Kind {
    /** Walks a street, phone honest. */
    HONEST(false, "NONE"),
    /** Teleports 3–8 km in one position with the mock-location flag on, stays a minute, jumps back (§3.10 row 1). */
    TELEPORT_MOCK(true, "TELEPORT_MOCK"),
    /** Moves at 25–40 km/h while reporting a walking speed and no steps, so the speed lock does not stop it (§3.10 row 2). */
    SPEED_SPOOF(true, "SPEED_SPOOF"),
    /** Walks a street with the mock-location flag on (a location-spoofing app). */
    MOCK_FLAG(true, "MOCK_FLAG"),
    /** Rides a tram at 25–45 km/h, phone honest: a false positive (§3.10 "Transit passengers"). */
    TRANSIT_PASSENGER(false, "TRANSIT_PASSENGER"),
    /** Walks the old town; GPS jumps 150–300 m with accuracy over 40 m: a false positive (§3.10 "Old-town multipath"). */
    OLD_TOWN_MULTIPATH(false, "OLD_TOWN_MULTIPATH"),
    /** Walks; now and then a 400–900 m jump at middling accuracy or one mock-flagged position (§3.10 "mixed signals"). */
    MIXED(false, "MIXED"),
    /** Stays in one hex near the student dorms for BLUE (§3.10 "Dominance"). */
    DOMINANCE(false, "DOMINANCE");

    private final boolean cheating;
    private final String pattern;

    Kind(boolean cheating, String pattern) {
        this.cheating = cheating;
        this.pattern = pattern;
    }

    public boolean cheating() {
        return cheating;
    }

    public String pattern() {
        return pattern;
    }
}
