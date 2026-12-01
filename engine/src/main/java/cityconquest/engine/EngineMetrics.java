package cityconquest.engine;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

import cityconquest.engine.hex.HexActor;
import cityconquest.engine.hex.LatestPositionMailbox;

/** Counters for GET /v1/stats (design §3.8: active hexes, tick p99). Prometheus comes in Week 4. */
public final class EngineMetrics implements HexActor.Listener {
    private static final int TICK_WINDOW = 8192;

    public final AtomicLong pingsConsumed = new AtomicLong();
    public final AtomicLong pingsDeadLettered = new AtomicLong();
    public final AtomicLong pingsStale = new AtomicLong();
    public final AtomicLong pingsWithoutTeam = new AtomicLong();
    public final AtomicLong pingsTooFast = new AtomicLong();
    public final AtomicLong ownersConsumed = new AtomicLong();
    public final AtomicLong eventsConsumed = new AtomicLong();
    public final AtomicLong stateDeadLettered = new AtomicLong();
    public final AtomicLong progressPublished = new AtomicLong();
    public final AtomicLong capturesPublished = new AtomicLong();
    public final AtomicLong publishFailures = new AtomicLong();
    public final AtomicLong hexesPassivated = new AtomicLong();
    public final AtomicLong hexesStoppedUnexpectedly = new AtomicLong();
    public final AtomicLong capturesResynced = new AtomicLong();
    public final AtomicLong progressResets = new AtomicLong();
    public final AtomicInteger activeHexes = new AtomicInteger();
    public final AtomicInteger trackedPlayers = new AtomicInteger();
    /** Milliseconds the start-up read of hex.owners.v1 and game.events.v1 took; -1 until it is done. */
    public final AtomicLong bootstrapMs = new AtomicLong(-1);

    private final AtomicLong ticks = new AtomicLong();
    private final AtomicLongArray tickNanos = new AtomicLongArray(TICK_WINDOW);

    /** One hex tick took this long. The last 8,192 ticks across all hexes make the p99. */
    @Override
    public void onTick(long nanos) {
        long n = ticks.getAndIncrement();
        tickNanos.set((int) (n % TICK_WINDOW), nanos);
    }

    @Override
    public void onResync() {
        capturesResynced.incrementAndGet();
    }

    @Override
    public void onReset() {
        progressResets.incrementAndGet();
    }

    /** p99 of the recent tick durations in milliseconds; 0 before the first tick. */
    public double tickP99Ms() {
        int size = (int) Math.min(ticks.get(), TICK_WINDOW);
        if (size == 0) return 0;
        long[] copy = new long[size];
        for (int i = 0; i < size; i++) copy[i] = tickNanos.get(i);
        Arrays.sort(copy);
        int index = (int) Math.ceil(size * 0.99) - 1;
        return copy[Math.max(0, index)] / 1_000_000.0;
    }

    public Map<String, Number> snapshot() {
        Map<String, Number> m = new LinkedHashMap<>();
        m.put("activeHexes", activeHexes.get());
        m.put("tickP99Ms", tickP99Ms());
        m.put("ticks", ticks.get());
        m.put("trackedPlayers", trackedPlayers.get());
        m.put("bootstrapMs", bootstrapMs.get());
        m.put("hexesPassivated", hexesPassivated.get());
        m.put("hexesStoppedUnexpectedly", hexesStoppedUnexpectedly.get());
        m.put("capturesResynced", capturesResynced.get());
        m.put("progressResets", progressResets.get());
        m.put("pingsConsumed", pingsConsumed.get());
        m.put("pingsDeadLettered", pingsDeadLettered.get());
        m.put("pingsStale", pingsStale.get());
        m.put("pingsWithoutTeam", pingsWithoutTeam.get());
        m.put("pingsTooFast", pingsTooFast.get());
        m.put("ownersConsumed", ownersConsumed.get());
        m.put("eventsConsumed", eventsConsumed.get());
        m.put("stateDeadLettered", stateDeadLettered.get());
        m.put("progressPublished", progressPublished.get());
        m.put("capturesPublished", capturesPublished.get());
        m.put("publishFailures", publishFailures.get());
        m.put("mailboxDropped", LatestPositionMailbox.DROPPED.get());
        return m;
    }
}
