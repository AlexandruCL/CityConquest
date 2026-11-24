package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.uber.h3core.H3Core;
import com.uber.h3core.util.LatLng;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Week 1 done-when: the border-jitter test. A walker stands on the border of two resolution-9 cells in Timișoara and
 * GPS puts every other fix a few metres on the other side.
 */
class HysteresisTest {
    static final double M_PER_DEG = 111_195.0;

    static Geo geo;
    static String a, b;
    /** The middle of the edge a and b share, and the unit vector from a's centre to b's, in metres east and north. */
    static double midLat, midLon, east, north;

    Hysteresis h;

    @BeforeAll
    static void border() throws Exception {
        H3Core h3 = H3Core.newInstance();
        geo = new Geo(h3);
        a = geo.cell(45.75372, 21.22571); // the /play sample position
        b = h3.gridDisk(a, 1).stream().filter(c -> !c.equals(a)).findFirst().orElseThrow();
        List<LatLng> shared = h3.cellToBoundary(a).stream()
                .filter(v -> h3.cellToBoundary(b).stream().anyMatch(w -> close(v, w))).toList();
        assertThat(shared).hasSize(2);
        midLat = (shared.get(0).lat + shared.get(1).lat) / 2;
        midLon = (shared.get(0).lng + shared.get(1).lng) / 2;
        LatLng ca = h3.cellToLatLng(a), cb = h3.cellToLatLng(b);
        double e = (cb.lng - ca.lng) * M_PER_DEG * Math.cos(Math.toRadians(midLat)), n = (cb.lat - ca.lat) * M_PER_DEG;
        double len = Math.hypot(e, n);
        east = e / len;
        north = n / len;
    }

    static boolean close(LatLng v, LatLng w) {
        return Math.abs(v.lat - w.lat) < 1e-9 && Math.abs(v.lng - w.lng) < 1e-9;
    }

    /** A point {@code m} metres past the border towards b (negative: inside a). */
    static double[] at(double m) {
        double lat = midLat + m * north / M_PER_DEG;
        double lon = midLon + m * east / (M_PER_DEG * Math.cos(Math.toRadians(midLat)));
        return new double[] {lat, lon};
    }

    String fix(double m) {
        double[] p = at(m);
        return h.update(geo.cell(p[0], p[1]), p[0], p[1]);
    }

    @BeforeEach
    void fresh() {
        h = new Hysteresis(new Hysteresis.Settings(15, 2), geo);
    }

    @Test
    void theTestPointsLieOnTheExpectedSides() {
        double[] in = at(-3), out = at(3);
        assertThat(geo.cell(in[0], in[1])).isEqualTo(a);
        assertThat(geo.cell(out[0], out[1])).isEqualTo(b);
        assertThat(geo.metresFromBorder(a, out[0], out[1])).isBetween(2.5, 3.5);
        assertThat(geo.metresFromBorder(b, out[0], out[1])).isBetween(2.5, 3.5);
    }

    @Test
    void jitterAcrossTheBorderNeverChangesTheCell() {
        assertThat(fix(-3)).isEqualTo(a);
        for (int i = 0; i < 50; i++) {
            assertThat(fix(i % 2 == 0 ? 4 : -2)).as("fix %d", i).isEqualTo(a);
        }
    }

    @Test
    void twoFixesInARowFifteenMetresInsideMoveThePlayer() {
        assertThat(fix(-5)).isEqualTo(a);
        assertThat(fix(16)).isEqualTo(a);
        assertThat(fix(17)).isEqualTo(b);
    }

    @Test
    void shallowFixesInTheNewCellNeverMoveThePlayer() {
        assertThat(fix(-5)).isEqualTo(a);
        for (int i = 0; i < 20; i++) assertThat(fix(14)).isEqualTo(a);
    }

    @Test
    void aShallowFixBreaksTheRun() {
        assertThat(fix(-5)).isEqualTo(a);
        assertThat(fix(20)).isEqualTo(a);
        assertThat(fix(10)).isEqualTo(a);
        assertThat(fix(20)).isEqualTo(a);
        assertThat(fix(20)).isEqualTo(b);
    }

    @Test
    void jitterBackFromTheNewCellKeepsTheNewCell() {
        fix(-5);
        fix(20);
        fix(20);
        assertThat(h.cell()).isEqualTo(b);
        for (int i = 0; i < 20; i++) {
            assertThat(fix(i % 2 == 0 ? -4 : 3)).isEqualTo(b);
        }
    }

    @Test
    void theFirstFixSetsTheCell() {
        assertThat(fix(2)).isEqualTo(b);
        assertThat(h.cell()).isEqualTo(b);
    }

    @Test
    void h4ABotOnTheBorderWithTenMetresOfNoiseForTenMinutesChangesCellAtMostTwice() {
        // design §3.6 H4; a position every 2 s (§3.12) for 10 minutes, each within 10 m of a point on the border
        java.util.Random random = new java.util.Random(4);
        double cos = Math.cos(Math.toRadians(midLat));
        String last = null;
        int changes = 0;
        for (int i = 0; i < 300; i++) {
            double r = 10 * Math.sqrt(random.nextDouble()), a = 2 * Math.PI * random.nextDouble();
            double lat = midLat + r * Math.sin(a) / M_PER_DEG, lon = midLon + r * Math.cos(a) / (M_PER_DEG * cos);
            String cell = h.update(geo.cell(lat, lon), lat, lon);
            if (last != null && !cell.equals(last)) changes++;
            last = cell;
        }
        assertThat(changes).isLessThanOrEqualTo(2);
    }
}
