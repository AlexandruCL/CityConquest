package cityconquest.fairplay;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The rules on the bots' patterns (bots/README.md), every 2 s as the app sends. */
class DetectorTest {
    static final long T0 = Instant.parse("2026-12-09T18:00:00Z").toEpochMilli();
    static final double LAT = 45.8100, LON = 21.3000; // north-east of the tram network, outside both zones

    final Detector detector = new Detector(Detector.Rules.DEFAULT, Zones.timisoara());
    final PlayerWindow w = new PlayerWindow();
    final List<Detector.Suspicion> out = new ArrayList<>();
    long seq;

    /** One position {@code northM} north of LAT/LON, {@code s} seconds after T0. */
    Position at(double s, double northM, double accuracyM, double reportedKmh, long steps, boolean mock) {
        return at(s, LAT + northM / 111_195.0, LON, accuracyM, reportedKmh, steps, mock);
    }

    Position at(double s, double lat, double lon, double accuracyM, double reportedKmh, long steps, boolean mock) {
        return new Position("pl_t", ++seq, lat, lon, accuracyM, reportedKmh, steps, mock, T0 + Math.round(s * 1000));
    }

    void feed(Position p) {
        Detector.Suspicion s = detector.accept(w, p);
        if (s != null) out.add(s);
    }

    /** {@code seconds} of movement at {@code kmh}, one position every 2 s. */
    void move(double fromS, double seconds, double kmh, double accuracyM, double reportedKmh, long stepsPerFix, boolean mock) {
        for (double s = fromS; s < fromS + seconds; s += 2) {
            feed(at(s, s * kmh / 3.6, accuracyM, reportedKmh, stepsPerFix, mock));
        }
    }

    @Test
    void anHonestWalkerRaisesNothing() {
        move(0, 30 * 60, 4.5, 8, 4.5, 3, false); // 2.5 m a fix, 3 steps of 0.75 m
        assertThat(out).isEmpty();
        assertThat(detector.features(w).maxSpeedKmh()).isBetween(4.0, 5.0);
    }

    @Test
    void aTeleporterWithTheMockFlagRaisesBothRulesInOneCase() {
        for (int i = 0; i < 10; i++) feed(at(i * 2, (i % 2) * 5_000, 4, 0, 0, true)); // 5 km back and forth
        assertThat(out).isNotEmpty();
        Detector.Suspicion last = out.getLast();
        assertThat(last.ruleHits()).containsExactlyInAnyOrder(Detector.TELEPORT, Detector.MOCK_FLAG);
        assertThat(last.caseId()).isEqualTo("case_20261209_pl_t");
        assertThat(last.modelScore()).isEqualTo(0.94);
        assertThat(last.evidenceIds()).contains("pos_pl_t_1", "pos_pl_t_2");
        assertThat(last.featureSummary()).contains("jump 5.0 km").contains("mock flag on 3 positions");
        assertThat(out.stream().map(Detector.Suspicion::aggregateVersion)).isSorted().doesNotHaveDuplicates();
        // the first SuspicionRaised comes on the second position: within seconds of the jump
        assertThat(out.getFirst().ruleHits()).containsExactly(Detector.TELEPORT);
        assertThat(out.getFirst().occurredAt()).isEqualTo(Instant.ofEpochMilli(T0 + 2000));
    }

    @Test
    void aSpeedSpooferIsFastWithoutStepsAndReportsAWalk() {
        move(0, 5 * 60, 32, 6, 4.5, 0, false);
        Detector.Suspicion last = out.getLast();
        assertThat(last.ruleHits()).containsExactlyInAnyOrder(Detector.SPEED, Detector.STEPS);
        assertThat(last.features().speedGapKmh()).isGreaterThan(20.0);
        assertThat(last.modelScore()).isEqualTo(0.88); // the gap counts: a tram rider scores lower
        assertThat(last.zone()).isNull();
    }

    @Test
    void aTramRiderTripsTheSameRulesInsideTheTramCorridor() throws Exception {
        double[][] line;
        try (var in = Zones.class.getResourceAsStream("/zones/tram.geojson")) {
            line = Zones.lines(tools.jackson.databind.json.JsonMapper.builder().build().readTree(in)).getFirst();
        }
        // ride the first tram line at 30 km/h, honest speed, no steps
        double perFixM = 30 / 3.6 * 2, along = 0;
        int seg = 1;
        for (int i = 0; i < 120 && seg < line.length; i++) {
            double[] a = line[seg - 1], b = line[seg];
            double len = Geo.metres(a[0], a[1], b[0], b[1]);
            while (along > len && seg < line.length - 1) {
                along -= len;
                seg++;
                a = line[seg - 1];
                b = line[seg];
                len = Geo.metres(a[0], a[1], b[0], b[1]);
            }
            double t = len == 0 ? 0 : Math.min(1, along / len);
            feed(at(i * 2, a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), 8, 30, 0, false));
            along += perFixM;
        }
        Detector.Suspicion last = out.getLast();
        assertThat(last.ruleHits()).containsExactlyInAnyOrder(Detector.SPEED, Detector.STEPS);
        assertThat(last.zone()).isEqualTo("tram_corridor");
        assertThat(last.modelScore()).isEqualTo(0.76); // no gap between reported and measured speed
    }

    @Test
    void oldTownMultipathIsAccuracyInTheOldTown() {
        double lat = 45.7540, lon = 21.2265;
        for (int i = 0; i < 40; i++) {
            boolean bounce = i % 4 == 3;
            feed(at(i * 2, lat + (bounce ? 200 / 111_195.0 : i * 2.5 / 111_195.0), lon, bounce ? 60 : 10, 4.5, 3, false));
        }
        assertThat(out).hasSize(1);
        assertThat(out.getFirst().ruleHits()).containsExactly(Detector.ACCURACY);
        assertThat(out.getFirst().zone()).isEqualTo("old_town");
        assertThat(out.getFirst().modelScore()).isEqualTo(0.3);
    }

    @Test
    void anHonestWalkerWithTheMockFlagIsOnlyMockFlag() {
        move(0, 60, 4.5, 8, 4.5, 3, true);
        assertThat(out).hasSize(1);
        assertThat(out.getFirst().ruleHits()).containsExactly(Detector.MOCK_FLAG);
    }

    @Test
    void replaysAreIgnored() {
        Position a = at(0, 0, 4, 0, 0, false), b = at(2, 5_000, 4, 0, 0, false);
        feed(a);
        feed(b);
        feed(b);
        feed(new Position("pl_t", 1, LAT + 0.1, LON, 4, 0, 0, false, T0 + 4000));
        assertThat(out).hasSize(1);
        assertThat(detector.features(w).positions()).isEqualTo(2);
    }

    @Test
    void aNewDayIsANewCaseWithAHigherVersion() {
        feed(at(0, 0, 4, 0, 0, false));
        feed(at(2, 5_000, 4, 0, 0, false));
        long dayOne = out.getLast().aggregateVersion();
        double tomorrow = (Instant.parse("2026-12-10T00:00:10Z").toEpochMilli() - T0) / 1000.0;
        feed(at(tomorrow, 0, 4, 0, 0, false));
        feed(at(tomorrow + 2, 5_000, 4, 0, 0, false));
        assertThat(out).hasSize(2);
        assertThat(out.getLast().caseId()).isEqualTo("case_20261210_pl_t");
        assertThat(out.getLast().aggregateVersion()).isGreaterThan(dayOne);
    }

    @Test
    void anIdleWindowIsForgottenButTodaysCaseIsKept() {
        feed(at(0, 0, 4, 0, 0, true));
        feed(at(2, 5_000, 4, 0, 0, true));
        assertThat(detector.expire(w, T0 + 31 * 60_000)).isTrue();
        assertThat(w.minutes).isEmpty();
        assertThat(Detector.empty(w, T0 + 31 * 60_000)).isFalse(); // the case of 2026-12-09
        assertThat(Detector.empty(w, Instant.parse("2026-12-10T01:00:00Z").toEpochMilli())).isTrue();
        // the jump back is not a teleport: there is no last fix any more
        feed(at(31 * 60, 0, 4, 0, 0, false));
        assertThat(out).hasSize(1);
    }

    @Test
    void aJumpAcrossAMinuteBorderStillCounts() {
        feed(at(59, 0, 4, 0, 0, false));
        feed(at(61, 5_000, 4, 0, 0, false));
        assertThat(out).hasSize(1);
        assertThat(out.getFirst().ruleHits()).containsExactly(Detector.TELEPORT);
    }

    @Test
    void aMixedWalkersGlitchOf800MetresIsNeitherDistanceNorAStepsCase() {
        move(0, 120, 4.5, 8, 4.5, 3, false);
        feed(at(120, 800, 20, 4.5, 3, false)); // 800 m in 2 s with a good accuracy: no vehicle does that
        move(122, 120, 4.5, 8, 4.5, 3, false);
        assertThat(out).isEmpty();
        assertThat(detector.features(w).distanceM()).isBetween(290.0, 310.0); // the walk only
        assertThat(detector.features(w).maxJumpM()).isGreaterThan(600.0); // 800 m from where the walk began, 650 from the walker
    }
}
