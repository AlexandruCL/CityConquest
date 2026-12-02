package cityconquest.fairplay;

/** Distances on the sphere; at city scale the error is far below GPS noise. */
final class Geo {
    static final double EARTH_M = 6_371_008.8;

    private Geo() {}

    /** Haversine distance in metres. */
    static double metres(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Metres from a point to the segment a–b (points as [lat, lon]), on a local flat projection. */
    static double toSegmentM(double lat, double lon, double[] a, double[] b) {
        double k = Math.cos(Math.toRadians(lat)) * Math.toRadians(1) * EARTH_M, m = Math.toRadians(1) * EARTH_M;
        double ax = (a[1] - lon) * k, ay = (a[0] - lat) * m, bx = (b[1] - lon) * k, by = (b[0] - lat) * m;
        double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
        double x = ax + t * dx, y = ay + t * dy;
        return Math.sqrt(x * x + y * y);
    }
}
