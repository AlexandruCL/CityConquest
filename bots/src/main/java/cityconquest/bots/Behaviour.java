package cityconquest.bots;

import java.util.Random;

/**
 * What one bot reports each interval: where its movement took it, and how its phone (or its spoofer) reports that.
 * Not shared between threads: each bot owns its behaviour. The values are set here; the design gives the patterns
 * (§3.2 cheaters, §3.10 the seeded night) but not their timing.
 */
public interface Behaviour {

    /** One reported position. {@code steps} is the pedometer total since the bot started. */
    record Report(LatLon at, double accuracyM, double speedKmh, long steps, boolean mockFlag) {}

    /** Advances {@code seconds} and returns what the device reports. */
    Report next(double seconds);

    /** Metres per pedometer step while walking. */
    double STEP_M = 0.75;

    /** Where a spoofer may teleport to: Timișoara and the villages around it. */
    double MIN_LAT = 45.68, MAX_LAT = 45.83, MIN_LON = 21.12, MAX_LON = 21.34;

    /** An honest phone: true position, speed and steps; {@code stepsCount} false while riding. */
    static Behaviour honest(Movement m, double accuracyM, boolean stepsCount) {
        return seconds -> {
            LatLon at = m.next(seconds);
            return new Report(at, accuracyM, m.speedKmh(), stepsCount ? Math.round(m.walkedM() / STEP_M) : 0, false);
        };
    }

    /** {@link Kind#MOCK_FLAG}: walks honestly, but a location-spoofing app sets the mock flag on every position. */
    static Behaviour mockFlag(Movement m, double accuracyM) {
        Behaviour honest = honest(m, accuracyM, true);
        return seconds -> {
            Report r = honest.next(seconds);
            return new Report(r.at(), r.accuracyM(), r.speedKmh(), r.steps(), true);
        };
    }

    /**
     * {@link Kind#SPEED_SPOOF}: moves at the speed of {@code fast} (25–40 km/h) but reports a walking speed of
     * 3.5–5.5 km/h, so the 20 km/h speed lock does not stop it, and its pedometer never moves.
     */
    static Behaviour speedSpoof(Movement fast, double accuracyM, Random random) {
        return seconds -> new Report(fast.next(seconds), accuracyM, 3.5 + random.nextDouble() * 2, 0, false);
    }

    /**
     * {@link Kind#OLD_TOWN_MULTIPATH}: walks honestly; one position in four is 150–300 m off with an accuracy of
     * 45–80 m (signals bouncing off old buildings), the others have 8–20 m.
     */
    static Behaviour multipath(Movement m, Random random) {
        return seconds -> {
            LatLon at = m.next(seconds);
            long steps = Math.round(m.walkedM() / STEP_M);
            if (random.nextInt(4) == 0) {
                return new Report(at.move(random.nextDouble() * 360, 150 + random.nextDouble() * 150),
                        45 + random.nextDouble() * 35, m.speedKmh(), steps, false);
            }
            return new Report(at, 8 + random.nextDouble() * 12, m.speedKmh(), steps, false);
        };
    }

    /**
     * {@link Kind#MIXED}: walks honestly; about one position in 150 (every 5 minutes) is 400–900 m off with an
     * accuracy of 15–30 m, and about one in 300 carries the mock flag. Weak signals that fit no pattern.
     */
    static Behaviour mixed(Movement m, double accuracyM, Random random) {
        return seconds -> {
            LatLon at = m.next(seconds);
            long steps = Math.round(m.walkedM() / STEP_M);
            int roll = random.nextInt(300);
            if (roll < 2) {
                return new Report(at.move(random.nextDouble() * 360, 400 + random.nextDouble() * 500),
                        15 + random.nextDouble() * 15, m.speedKmh(), steps, false);
            }
            return new Report(at, accuracyM, m.speedKmh(), steps, roll == 2);
        };
    }

    /** {@link Kind#TELEPORT_MOCK}. */
    static Behaviour teleport(Movement home, double accuracyM, Random random) {
        return new Teleport(home, accuracyM, random);
    }

    /**
     * {@link Kind#TELEPORT_MOCK} (design §3.10: "jumps of 3–8 km in under 10 s with mock flag on"): moves honestly for
     * 1.5–4 minutes (30 s–2.5 min the first time), then turns the spoofer on and jumps 3–8 km in one position, stays
     * there 40–90 s with a perfect accuracy and no speed, jumps back to where it was, and turns the spoofer off. Its
     * real self does not move while away.
     */
    final class Teleport implements Behaviour {
        private final Movement home;
        private final double accuracyM;
        private final Random random;
        private boolean away;
        private int left;
        private LatLon target;

        Teleport(Movement home, double accuracyM, Random random) {
            this.home = home;
            this.accuracyM = accuracyM;
            this.random = random;
            this.left = 15 + random.nextInt(61);
        }

        @Override
        public Report next(double seconds) {
            long steps = Math.round(home.walkedM() / STEP_M);
            if (!away) {
                if (left-- > 0) return new Report(home.next(seconds), accuracyM, home.speedKmh(), steps, false);
                away = true;
                left = 20 + random.nextInt(26);
                target = far(home.position(), random);
                return new Report(target, spoofedAccuracy(), 0, steps, true);
            }
            if (left-- > 0) {
                return new Report(target.move(random.nextDouble() * 360, random.nextDouble() * 3), spoofedAccuracy(), 0,
                        steps, true);
            }
            away = false;
            left = 45 + random.nextInt(76);
            return new Report(home.position(), accuracyM, 0, steps, true);
        }

        private double spoofedAccuracy() {
            return 3 + random.nextDouble() * 2;
        }

        /** A point 3–8 km from {@code from} inside the spoofing area. */
        static LatLon far(LatLon from, Random random) {
            for (int i = 0; i < 1000; i++) {
                LatLon p = from.move(random.nextDouble() * 360, 3000 + random.nextDouble() * 5000);
                if (p.lat() >= MIN_LAT && p.lat() <= MAX_LAT && p.lon() >= MIN_LON && p.lon() <= MAX_LON) return p;
            }
            return from.move(0, 3000); // not reached from anywhere in Timișoara
        }
    }
}
