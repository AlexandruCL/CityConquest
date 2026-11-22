package cityconquest.gateway;

/**
 * Keeps a player in their cell while GPS jitters across a border (design §3.4, H4). A player moves to a new cell once
 * {@code fixes} positions in a row lie at least {@code marginM} inside it. The design's "15 m inside the new cell or
 * two consecutive positions" read with "or" fails its own H4 test (a bot on a border with 10 m of noise flips 55 times
 * in 10 minutes), so both must hold. The first position sets the cell. Not thread-safe: one per player, used under the
 * player's lock.
 */
public final class Hysteresis {
    public record Settings(double marginM, int fixes) {
        public Settings {
            if (marginM < 0 || fixes < 1) throw new IllegalArgumentException("marginM >= 0 and fixes >= 1");
        }
    }

    private final Settings settings;
    private final Geo geo;
    private String cell;
    private String pending;
    private int pendingFixes;

    public Hysteresis(Settings settings, Geo geo) {
        this.settings = settings;
        this.geo = geo;
    }

    /** Takes the raw cell of a position and returns the player's cell after hysteresis. */
    public String update(String raw, double lat, double lon) {
        if (cell == null || raw.equals(cell)) {
            cell = raw;
            pending = null;
            pendingFixes = 0;
            return cell;
        }
        if (geo.metresFromBorder(raw, lat, lon) < settings.marginM()) {
            // too close to the border to count: the run of deep positions starts again
            pending = null;
            pendingFixes = 0;
            return cell;
        }
        pendingFixes = raw.equals(pending) ? pendingFixes + 1 : 1;
        pending = raw;
        if (pendingFixes >= settings.fixes()) {
            cell = raw;
            pending = null;
            pendingFixes = 0;
        }
        return cell;
    }

    public String cell() {
        return cell;
    }
}
