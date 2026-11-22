package cityconquest.gateway;

/**
 * Keeps a player in their cell while GPS jitters across a border (plan W2 Week 1, design risk 6). A player moves to a
 * new cell once a position lies at least {@code marginM} past the border of the current one, or once {@code fixes}
 * positions in a row fall in the same new cell. The first position sets the cell. Not thread-safe: one per player,
 * used under the player's lock.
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
        pendingFixes = raw.equals(pending) ? pendingFixes + 1 : 1;
        pending = raw;
        if (pendingFixes >= settings.fixes() || geo.metresFromBorder(cell, lat, lon) >= settings.marginM()) {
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
