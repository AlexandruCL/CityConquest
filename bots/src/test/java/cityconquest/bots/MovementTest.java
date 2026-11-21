package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Random;

import com.uber.h3core.H3Core;
import org.junit.jupiter.api.Test;

class MovementTest {

    @Test
    void distanceAndMoveAgree() {
        LatLon a = new LatLon(45.75372, 21.22571);
        assertThat(a.distanceTo(new LatLon(46.75372, 21.22571))).isCloseTo(111_195, within(5.0));
        for (int bearing = 0; bearing < 360; bearing += 45) {
            assertThat(a.distanceTo(a.move(bearing, 150))).isCloseTo(150, within(0.01));
        }
        assertThat(a.move(90, 100).lon()).isGreaterThan(a.lon());
        assertThat(a.move(0, 100).lat()).isGreaterThan(a.lat());
    }

    @Test
    void theBundledOsmExtractHasNamedStreetsInCentralTimisoara() {
        List<OsmPaths.Way> ways = OsmPaths.bundled();
        assertThat(ways).hasSize(40);
        assertThat(ways).allSatisfy(w -> {
            assertThat(w.points()).hasSizeGreaterThanOrEqualTo(2);
            assertThat(w.name()).isNotBlank();
            assertThat(w.osmWayId()).isPositive();
            assertThat(w.points()).allSatisfy(p -> {
                assertThat(p.lat()).isBetween(45.70, 45.80);
                assertThat(p.lon()).isBetween(21.15, 21.30);
            });
        });
    }

    @Test
    void aPathWalkKeepsItsSpeedAndTurnsAtTheEnds() {
        List<LatLon> line = List.of(new LatLon(45.7537, 21.2257), new LatLon(45.7537, 21.2270), new LatLon(45.7545, 21.2270));
        PathWalk walk = new PathWalk(line, 1.5, 0);
        double length = walk.length();
        assertThat(length).isBetween(180.0, 200.0);

        LatLon before = walk.position();
        LatLon after = walk.next(10);
        assertThat(before.distanceTo(after)).isCloseTo(15, within(0.5));
        assertThat(walk.speedKmh()).isCloseTo(5.4, within(0.01));

        for (int i = 0; i < 1000; i++) {
            LatLon p = walk.next(2);
            assertThat(p.lat()).isBetween(45.7536, 45.7546);
            assertThat(p.lon()).isBetween(21.2256, 21.2271);
        }
        assertThat(walk.walkedM()).isCloseTo(15 + 1000 * 3, within(0.01));

        PathWalk bounce = new PathWalk(line, 1, 1); // starts at the far end
        bounce.next(length);
        assertThat(bounce.position().distanceTo(line.getFirst())).isLessThan(0.5);
    }

    @Test
    void aHexHoverNeverLeavesItsCell() throws Exception {
        H3Core h3 = H3Core.newInstance();
        String cell = h3.latLngToCellAddress(45.75372, 21.22571, 9);
        for (long seed = 0; seed < 20; seed++) {
            HexHover hover = new HexHover(h3, cell, new Random(seed), 3);
            assertThat(h3.latLngToCellAddress(hover.position().lat(), hover.position().lon(), 9)).isEqualTo(cell);
            for (int i = 0; i < 200; i++) {
                LatLon p = hover.next(2);
                assertThat(h3.latLngToCellAddress(p.lat(), p.lon(), 9)).isEqualTo(cell);
                assertThat(hover.speedKmh()).isBetween(0.0, 3 / 2.0 * 3.6);
            }
        }
    }
}
