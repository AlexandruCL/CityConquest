package cityconquest.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

import com.uber.h3core.H3Core;
import org.junit.jupiter.api.Test;

/** What each kind of bot reports over a run, position by position, 2 s apart. */
class BehaviourTest {
    static final double S = 2;
    static final List<OsmPaths.Way> STREETS = OsmPaths.bundled();

    static List<Behaviour.Report> run(Behaviour b, int n) {
        List<Behaviour.Report> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(b.next(S));
        return out;
    }

    static PathWalk walk(long seed) {
        return new PathWalk(STREETS.get((int) (seed % STREETS.size())).points(), 1.4, 0.3);
    }

    static double gap(Behaviour.Report a, Behaviour.Report b) {
        return a.at().distanceTo(b.at());
    }

    @Test
    void aTeleporterJumpsThreeToEightKilometresWithTheMockFlagAndComesBack() {
        for (long seed = 1; seed <= 20; seed++) {
            List<Behaviour.Report> r = run(Behaviour.teleport(walk(seed), 6, new Random(seed)), 600); // 20 minutes
            int out = 0, back = 0;
            for (int i = 1; i < r.size(); i++) {
                double d = gap(r.get(i - 1), r.get(i));
                if (d > 1000) {
                    assertThat(d).as("seed %d jump %d", seed, i).isBetween(3000.0, 8000.0);
                    assertThat(r.get(i).mockFlag()).isTrue();
                    if (r.get(i - 1).mockFlag()) back++;
                    else out++;
                } else {
                    assertThat(d).as("walking or standing still at the far point").isLessThan(10);
                }
                if (!r.get(i).mockFlag()) assertThat(r.get(i - 1).mockFlag() && d > 1000).isFalse();
                assertThat(r.get(i).at().lat()).isBetween(Behaviour.MIN_LAT, Behaviour.MAX_LAT);
                assertThat(r.get(i).at().lon()).isBetween(Behaviour.MIN_LON, Behaviour.MAX_LON);
            }
            assertThat(out).as("seed %d", seed).isGreaterThanOrEqualTo(2);
            assertThat(back).isBetween(out - 1, out);
            // the first jump comes within 2.5 minutes, so even a short run has one
            int first = 0;
            while (!r.get(first).mockFlag()) first++;
            assertThat(first).isLessThanOrEqualTo(76);
        }
    }

    @Test
    void aSpeedSpooferMovesFasterThanTwentyKmhButReportsAWalkingSpeedAndNoSteps() {
        PathWalk fast = new PathWalk(STREETS.get(0).points(), 30 / 3.6, 0.5);
        List<Behaviour.Report> r = run(Behaviour.speedSpoof(fast, 6, new Random(3)), 300);
        assertThat(r).allSatisfy(x -> {
            assertThat(x.speedKmh()).isBetween(3.5, 5.5);
            assertThat(x.steps()).isZero();
            assertThat(x.mockFlag()).isFalse();
        });
        assertThat(fast.walkedM() / (300 * S) * 3.6).as("true speed, km/h").isCloseTo(30.0, org.assertj.core.api.Assertions.within(0.01));
    }

    @Test
    void aMockFlagCheaterWalksHonestlyWithTheFlagOn() {
        List<Behaviour.Report> r = run(Behaviour.mockFlag(walk(4), 6), 100);
        assertThat(r).allSatisfy(x -> assertThat(x.mockFlag()).isTrue());
        assertThat(r.getLast().steps()).isEqualTo(Math.round(1.4 * S * 100 / Behaviour.STEP_M));
    }

    @Test
    void oldTownMultipathJumpsOneHundredFiftyToThreeHundredMetresWithPoorAccuracy() {
        PathWalk w = walk(5);
        Behaviour b = Behaviour.multipath(w, new Random(5));
        int glitches = 0;
        for (int i = 0; i < 2000; i++) {
            Behaviour.Report x = b.next(S);
            double off = x.at().distanceTo(w.position());
            if (x.accuracyM() > 40) {
                glitches++;
                assertThat(off).isBetween(149.0, 301.0);
                assertThat(x.accuracyM()).isBetween(45.0, 80.0);
            } else {
                assertThat(off).isLessThan(0.01);
                assertThat(x.accuracyM()).isBetween(8.0, 20.0);
            }
            assertThat(x.mockFlag()).isFalse();
        }
        assertThat(glitches).isBetween(400, 600); // one in four
    }

    @Test
    void mixedSignalsAreRareMiddlingJumpsAndAnOddMockFlag() {
        PathWalk w = walk(6);
        Behaviour b = Behaviour.mixed(w, 6, new Random(6));
        int jumps = 0, flags = 0;
        for (int i = 0; i < 30_000; i++) {
            Behaviour.Report x = b.next(S);
            double off = x.at().distanceTo(w.position());
            if (off > 1) {
                jumps++;
                assertThat(off).isBetween(399.0, 901.0);
                assertThat(x.accuracyM()).isBetween(15.0, 30.0);
            }
            if (x.mockFlag()) flags++;
        }
        assertThat(jumps).isBetween(140, 260);  // about 1 in 150
        assertThat(flags).isBetween(60, 140);   // about 1 in 300
    }

    @Test
    void tramRidersFollowTheTramAtTramSpeedWithAnHonestPhone() {
        List<OsmPaths.Way> trams = OsmPaths.tram();
        assertThat(trams).hasSize(16).allSatisfy(t -> assertThat(new PathWalk(t.points(), 1, 0).length()).isGreaterThan(900));
        PathWalk ride = new PathWalk(trams.getFirst().points(), 35 / 3.6, 0.2);
        List<Behaviour.Report> r = run(Behaviour.honest(ride, 9, false), 200);
        assertThat(r).allSatisfy(x -> {
            assertThat(x.speedKmh()).isCloseTo(35.0, org.assertj.core.api.Assertions.within(0.001));
            assertThat(x.steps()).isZero();
            assertThat(x.mockFlag()).isFalse();
        });
        for (int i = 1; i < r.size(); i++) assertThat(gap(r.get(i - 1), r.get(i))).isLessThanOrEqualTo(35 / 3.6 * S + 0.5);
    }

    @Test
    void theDominanceHexesAreEightCellsAroundTheStudentDorms() throws Exception {
        H3Core h3 = H3Core.newInstance();
        List<LatLon> dorms = OsmPaths.dorms();
        assertThat(dorms).hasSize(49);
        List<String> cells = OsmPaths.dormCells(h3, 8);
        assertThat(new HashSet<>(cells)).hasSize(8);
        LatLon complex = new LatLon(45.74904, 21.24232); // "Complex Studențesc" in OpenStreetMap
        assertThat(cells).allSatisfy(c -> {
            assertThat(h3.getResolution(c)).isEqualTo(9);
            assertThat(OsmPaths.centre(h3, c).distanceTo(complex)).isLessThan(1500);
            assertThat(dorms.stream().anyMatch(d -> h3.latLngToCellAddress(d.lat(), d.lon(), 9).equals(c))).isTrue();
        });
        assertThat(OsmPaths.dormCells(h3, 8)).isEqualTo(cells);
    }
}
