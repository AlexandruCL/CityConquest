package cityconquest.bots;

import java.time.Duration;
import java.util.Random;

/**
 * The client reconnect policy presence-gateway asks for (W2, from design §3.6 H7: "client backoff with jitter
 * (1–30 s)"), the same as the app's: after the n-th failure in a row (n from 0), wait uniform(1, min(30, 2 + n/2))
 * seconds. A welcome resets n. It brings 2,000 clients back through the gateway's admission of 200 a second in
 * about 12 s.
 */
final class Reconnect {
    static final double MIN_S = 1, CAP_S = 30;

    private final Random random;
    private int failures;

    Reconnect(Random random) {
        this.random = random;
    }

    /** The wait after one more failure. */
    Duration next() {
        double window = Math.min(CAP_S, 2 + failures / 2.0);
        failures++;
        return Duration.ofMillis(Math.round(1000 * (MIN_S + random.nextDouble() * (window - MIN_S))));
    }

    /** Connected: the next failure starts again from n = 0. */
    void connected() {
        failures = 0;
    }
}
