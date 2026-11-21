package cityconquest.bots;

/** A WGS 84 point in degrees. */
public record LatLon(double lat, double lon) {
    private static final double EARTH_M = 6_371_008.8;

    /** Great-circle distance in metres. */
    public double distanceTo(LatLon o) {
        double p1 = Math.toRadians(lat), p2 = Math.toRadians(o.lat);
        double dp = p2 - p1, dl = Math.toRadians(o.lon - lon);
        double h = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /** The point {@code metres} away on {@code bearingDeg} (0 = north, 90 = east). */
    public LatLon move(double bearingDeg, double metres) {
        double d = metres / EARTH_M, b = Math.toRadians(bearingDeg);
        double p1 = Math.toRadians(lat), l1 = Math.toRadians(lon);
        double p2 = Math.asin(Math.sin(p1) * Math.cos(d) + Math.cos(p1) * Math.sin(d) * Math.cos(b));
        double l2 = l1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(p1), Math.cos(d) - Math.sin(p1) * Math.sin(p2));
        return new LatLon(Math.toDegrees(p2), Math.toDegrees(l2));
    }

    /** Linear interpolation; fine over the few metres of one street segment. */
    public LatLon toward(LatLon o, double fraction) {
        return new LatLon(lat + (o.lat - lat) * fraction, lon + (o.lon - lon) * fraction);
    }
}
