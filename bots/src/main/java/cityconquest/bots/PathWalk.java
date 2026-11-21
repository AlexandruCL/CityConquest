package cityconquest.bots;

import java.util.List;

/** Walks a street polyline at a steady speed, turning round at each end. */
public final class PathWalk implements Movement {
    private final List<LatLon> points;
    private final double[] at; // cumulative distance of each point
    private final double speedMs;
    private double s;
    private int direction = 1;
    private double walked;
    private double lastSpeedKmh;

    public PathWalk(List<LatLon> points, double speedMs, double startFraction) {
        if (points.size() < 2) throw new IllegalArgumentException("a path needs two points");
        this.points = List.copyOf(points);
        this.speedMs = speedMs;
        at = new double[points.size()];
        for (int i = 1; i < points.size(); i++) at[i] = at[i - 1] + points.get(i - 1).distanceTo(points.get(i));
        s = Math.max(0, Math.min(1, startFraction)) * length();
    }

    public double length() {
        return at[at.length - 1];
    }

    @Override
    public LatLon next(double seconds) {
        double left = speedMs * seconds;
        walked += left;
        lastSpeedKmh = seconds > 0 ? speedMs * 3.6 : 0;
        while (left > 0) {
            double room = direction > 0 ? length() - s : s;
            if (left <= room) {
                s += direction * left;
                left = 0;
            } else {
                s = direction > 0 ? length() : 0;
                left -= room;
                direction = -direction;
            }
        }
        return position();
    }

    @Override
    public LatLon position() {
        int i = 1;
        while (i < at.length - 1 && at[i] < s) i++;
        double seg = at[i] - at[i - 1];
        double f = seg == 0 ? 0 : (s - at[i - 1]) / seg;
        return points.get(i - 1).toward(points.get(i), f);
    }

    @Override
    public double speedKmh() {
        return lastSpeedKmh;
    }

    @Override
    public double walkedM() {
        return walked;
    }
}
