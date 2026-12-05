package cityconquest.fairplay;

import java.util.List;

/**
 * Poison messages (design §3.6 H14, §3.5): a record whose handling fails for a reason other than its content is tried
 * again after 1 s, 2 s and 4 s, then dead-lettered, and consumption goes on. A record that is plainly malformed goes
 * to the DLT at once; retrying cannot fix it.
 */
public final class Backoff {
    static final List<Long> DELAYS_MS = List.of(1_000L, 2_000L, 4_000L);

    public interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    private final Sleeper sleeper;

    public Backoff(Sleeper sleeper) {
        this.sleeper = sleeper;
    }

    /** Runs {@code work} up to 4 times; null when it succeeded, else the last failure. */
    public RuntimeException run(Runnable work) throws InterruptedException {
        RuntimeException last = null;
        for (int attempt = 0; attempt <= DELAYS_MS.size(); attempt++) {
            if (attempt > 0) sleeper.sleep(DELAYS_MS.get(attempt - 1));
            try {
                work.run();
                return null;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        return last;
    }
}
