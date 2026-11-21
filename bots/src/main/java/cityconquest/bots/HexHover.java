package cityconquest.bots;

import java.util.Random;

import com.uber.h3core.H3Core;

/**
 * Stays inside one resolution-9 cell: starts at a random point in it and wanders up to {@code maxStepM} per step,
 * never leaving the cell. This is the "50 bots in one hex" movement.
 */
public final class HexHover implements Movement {
    private final H3Core h3;
    private final String cell;
    private final Random random;
    private final double maxStepM;
    private LatLon at;
    private double speedKmh;
    private double walked;

    public HexHover(H3Core h3, String cell, Random random, double maxStepM) {
        this.h3 = h3;
        this.cell = cell;
        this.random = random;
        this.maxStepM = maxStepM;
        var c = h3.cellToLatLng(cell);
        LatLon centre = new LatLon(c.lat, c.lng);
        at = centre;
        for (int i = 0; i < 100; i++) { // res-9 cells are about 170 m across; most points within 80 m are inside
            LatLon p = centre.move(random.nextDouble() * 360, Math.sqrt(random.nextDouble()) * 80);
            if (inside(p)) {
                at = p;
                break;
            }
        }
    }

    @Override
    public LatLon next(double seconds) {
        double step = random.nextDouble() * maxStepM;
        LatLon p = at.move(random.nextDouble() * 360, step);
        if (inside(p)) {
            at = p;
            walked += step;
            speedKmh = seconds > 0 ? step / seconds * 3.6 : 0;
        } else {
            speedKmh = 0;
        }
        return at;
    }

    private boolean inside(LatLon p) {
        return h3.latLngToCellAddress(p.lat(), p.lon(), 9).equals(cell);
    }

    @Override
    public LatLon position() {
        return at;
    }

    @Override
    public double speedKmh() {
        return speedKmh;
    }

    @Override
    public double walkedM() {
        return walked;
    }
}
