package cityconquest.gateway;

import java.util.function.LongSupplier;

/**
 * Frames per connection: {@code burst} at once, refilled at {@code perSecond}. A phone sends a position every 2 s
 * (design §3.12), so the default (1 per second, burst 5) only stops a client that floods. Not thread-safe: one per
 * connection, used on its event loop; {@link #shared} for one bucket that every event loop takes from.
 */
public class TokenBucket {
    private final double burst;
    private final double perNano;
    private final LongSupplier nanos;
    private double tokens;
    private long last;

    public TokenBucket(double perSecond, double burst, LongSupplier nanos) {
        if (perSecond <= 0 || burst < 1) throw new IllegalArgumentException("perSecond > 0 and burst >= 1");
        this.burst = burst;
        this.perNano = perSecond / 1e9;
        this.nanos = nanos;
        this.tokens = burst;
        this.last = nanos.getAsLong();
    }

    /** A bucket for many threads: admission control, one per gateway (design H7). */
    public static TokenBucket shared(double perSecond, double burst) {
        return new TokenBucket(perSecond, burst, System::nanoTime) {
            @Override
            public synchronized boolean tryTake() {
                return super.tryTake();
            }
        };
    }

    public boolean tryTake() {
        long now = nanos.getAsLong();
        tokens = Math.min(burst, tokens + (now - last) * perNano);
        last = now;
        if (tokens < 1) return false;
        tokens -= 1;
        return true;
    }
}
