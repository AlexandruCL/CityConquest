package cityconquest.gateway;

import java.util.List;

import com.uber.h3core.H3Core;
import com.uber.h3core.util.LatLng;

/** Metres on the ground for the gateway's checks. Distances are a few hundred metres, so a local plane is enough. */
public final class Geo {
    public static final int RES = 9;
    private static final double EARTH_M = 6_371_008.8;

    private final H3Core h3;

    public Geo(H3Core h3) {
        this.h3 = h3;
    }

    /** The resolution-9 cell of a position (design §3.12: the server computes the cell, the client sends none). */
    public String cell(double lat, double lon) {
        return h3.latLngToCellAddress(lat, lon, RES);
    }

    /** The cell and the {@code k} rings around it. */
    public List<String> disk(String cell, int k) {
        return h3.gridDisk(cell, k);
    }

    /** Whether the string is a valid resolution-9 cell. */
    public boolean isCell(String s) {
        // isValidCell parses the hex first and throws on a string that is not hex
        return s != null && s.matches("[0-9a-f]{15}") && h3.isValidCell(s) && h3.getResolution(s) == RES;
    }

    /** The resolution-6 parent, the region key of contracts/topics.md. */
    public String region(String cell) {
        return h3.cellToParentAddress(cell, 6);
    }

    /**
     * How far the point lies from the border of {@code cell}: the shortest distance to any of its edges. For a point
     * in the cell, how deep inside it is.
     */
    public double metresFromBorder(String cell, double lat, double lon) {
        List<LatLng> ring = h3.cellToBoundary(cell);
        double cos = Math.cos(Math.toRadians(lat));
        double best = Double.MAX_VALUE;
        for (int i = 0; i < ring.size(); i++) {
            LatLng a = ring.get(i), b = ring.get((i + 1) % ring.size());
            // the point is the origin of the plane
            double ax = x(a.lng - lon, cos), ay = y(a.lat - lat);
            double bx = x(b.lng - lon, cos), by = y(b.lat - lat);
            best = Math.min(best, toSegment(ax, ay, bx, by));
        }
        return best;
    }

    /** Great-circle distance in metres. */
    public static double metres(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double s = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(s)));
    }

    private static double x(double dLon, double cos) {
        return Math.toRadians(dLon) * EARTH_M * cos;
    }

    private static double y(double dLat) {
        return Math.toRadians(dLat) * EARTH_M;
    }

    /** Distance from the origin to the segment a-b. */
    private static double toSegment(double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
        double px = ax + t * dx, py = ay + t * dy;
        return Math.sqrt(px * px + py * py);
    }
}
