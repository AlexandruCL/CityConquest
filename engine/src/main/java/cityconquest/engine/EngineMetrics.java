package cityconquest.engine;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

import cityconquest.engine.hex.HexActor;
import cityconquest.engine.hex.LatestPositionMailbox;

/**
 * The engine's numbers: {@code GET /v1/stats} (design §3.8: active hexes, tick p99) and {@code GET /metrics} for
 * Prometheus (§3.15 dashboards: positions/s, lag, captures accepted / rejected / reverted, tick duration, JVM; §3.6
 * headline test: tick p99 of the hot hex, {@code double_capture_total}).
 */
public final class EngineMetrics implements HexActor.Listener {
    private static final int TICK_WINDOW = 8192;
    private static final int HEX_TICK_WINDOW = 512;
    private static final int LAG_WINDOW = 8192;
    /** Upper bounds of the ping lag histogram, in milliseconds (§3.15: "consumer lag < 3 s at p95"). */
    private static final long[] LAG_BUCKETS_MS = {50, 100, 250, 500, 1000, 2000, 3000, 5000, 10_000, 30_000};

    public final AtomicLong pingsConsumed = new AtomicLong();
    public final AtomicLong pingsDeadLettered = new AtomicLong();
    public final AtomicLong pingsStale = new AtomicLong();
    public final AtomicLong pingsWithoutTeam = new AtomicLong();
    public final AtomicLong pingsTooFast = new AtomicLong();
    /** Positions of suspended, held or deleted players. */
    public final AtomicLong pingsBarred = new AtomicLong();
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
    /** HexCaptured, CaptureRejected and CaptureReverted on game.events.v1 (each capture counted once). */
    public final AtomicLong capturesAccepted = new AtomicLong();
    public final AtomicLong capturesRejected = new AtomicLong();
    public final AtomicLong capturesReverted = new AtomicLong();
    /** HexCaptured events that repeat an owner version or a capture (see CaptureAudit); must stay 0. */
    public final AtomicLong doubleCaptures = new AtomicLong();
    public final AtomicInteger activeHexes = new AtomicInteger();
    public final AtomicInteger trackedPlayers = new AtomicInteger();
    /** Milliseconds the start-up read of hex.owners.v1 and game.events.v1 took; -1 until it is done. */
    public final AtomicLong bootstrapMs = new AtomicLong(-1);

    private final AtomicLong ticks = new AtomicLong();
    private final AtomicLongArray tickNanos = new AtomicLongArray(TICK_WINDOW);
    private final Map<String, HexTicks> hexTicks = new ConcurrentHashMap<>();
    private final AtomicLongArray lagBuckets = new AtomicLongArray(LAG_BUCKETS_MS.length);
    private final AtomicLong lagCount = new AtomicLong();
    private final AtomicLong lagSumMs = new AtomicLong();
    private final AtomicLongArray lagWindow = new AtomicLongArray(LAG_WINDOW);

    /** One hex's recent ticks; written by its actor, read by the HTTP threads. */
    private static final class HexTicks {
        final AtomicLongArray nanos = new AtomicLongArray(HEX_TICK_WINDOW);
        final AtomicLong count = new AtomicLong();
        volatile int present;
    }

    /** The hex with the most players present now: its cell, players and tick p99 (H6's "hot hex"). */
    public record HotHex(String h3, int present, double tickP99Ms) {}

    /** One hex tick took this long. The last 8,192 ticks across all hexes make the p99. */
    @Override
    public void onTick(long nanos) {
        long n = ticks.getAndIncrement();
        tickNanos.set((int) (n % TICK_WINDOW), nanos);
    }

    @Override
    public void onTick(String h3, int present, long nanos) {
        onTick(nanos);
        HexTicks t = hexTicks.computeIfAbsent(h3, k -> new HexTicks());
        t.nanos.set((int) (t.count.getAndIncrement() % HEX_TICK_WINDOW), nanos);
        t.present = present;
    }

    /** The hex's actor stopped (passivated or crashed). */
    public void forgetHex(String h3) {
        hexTicks.remove(h3);
    }

    @Override
    public void onResync() {
        capturesResynced.incrementAndGet();
    }

    @Override
    public void onReset() {
        progressResets.incrementAndGet();
    }

    /**
     * A position was consumed {@code millis} after presence-gateway (or the bot) wrote it to presence.pings.v1: the
     * consumer lag in time, which §3.15 bounds ("consumer lag < 3 s at p95").
     */
    public void pingLag(long millis) {
        long ms = Math.max(0, millis);
        long n = lagCount.getAndIncrement();
        lagSumMs.addAndGet(ms);
        lagWindow.set((int) (n % LAG_WINDOW), ms);
        for (int i = 0; i < LAG_BUCKETS_MS.length; i++) {
            if (ms <= LAG_BUCKETS_MS[i]) {
                lagBuckets.incrementAndGet(i);
                break;
            }
        }
    }

    /** p95 of the last 8,192 positions' lag in milliseconds; 0 before the first. */
    public long pingLagP95Ms() {
        return (long) percentile(lagWindow, (int) Math.min(lagCount.get(), LAG_WINDOW), 0.95);
    }

    /** p99 of the recent tick durations in milliseconds; 0 before the first tick. */
    public double tickP99Ms() {
        return percentile(tickNanos, (int) Math.min(ticks.get(), TICK_WINDOW), 0.99) / 1_000_000.0;
    }

    /** The active hex with the most players present (ties: the slower tick p99); null with no ticked hex. */
    public HotHex hotHex() {
        HotHex hot = null;
        for (Map.Entry<String, HexTicks> e : hexTicks.entrySet()) {
            HexTicks t = e.getValue();
            if (hot != null && t.present < hot.present()) continue;
            double p99 = percentile(t.nanos, (int) Math.min(t.count.get(), HEX_TICK_WINDOW), 0.99) / 1_000_000.0;
            if (hot == null || t.present > hot.present() || p99 > hot.tickP99Ms()) {
                hot = new HotHex(e.getKey(), t.present, p99);
            }
        }
        return hot;
    }

    private static double percentile(AtomicLongArray values, int size, double q) {
        if (size == 0) return 0;
        long[] copy = new long[size];
        for (int i = 0; i < size; i++) copy[i] = values.get(i);
        Arrays.sort(copy);
        return copy[Math.max(0, (int) Math.ceil(size * q) - 1)];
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
        m.put("pingsBarred", pingsBarred.get());
        m.put("pingLagP95Ms", pingLagP95Ms());
        m.put("ownersConsumed", ownersConsumed.get());
        m.put("eventsConsumed", eventsConsumed.get());
        m.put("stateDeadLettered", stateDeadLettered.get());
        m.put("progressPublished", progressPublished.get());
        m.put("capturesPublished", capturesPublished.get());
        m.put("publishFailures", publishFailures.get());
        m.put("capturesAccepted", capturesAccepted.get());
        m.put("capturesRejected", capturesRejected.get());
        m.put("capturesReverted", capturesReverted.get());
        m.put("doubleCaptures", doubleCaptures.get());
        m.put("mailboxDropped", LatestPositionMailbox.DROPPED.get());
        return m;
    }

    /** The Prometheus text exposition format, version 0.0.4. */
    public String prometheus() {
        Text t = new Text();
        t.counter("zone_engine_pings_consumed_total", "Positions read from presence.pings.v1", pingsConsumed.get());
        t.counter("zone_engine_pings_stale_total", "Positions dropped: deviceSeq not newer than the player's last", pingsStale.get());
        t.counter("zone_engine_pings_dead_lettered_total", "Positions sent to presence.pings.v1.cc-zone-engine.dlt", pingsDeadLettered.get());
        t.counter("zone_engine_pings_without_team_total", "Positions dropped: no PlayerJoined and no team", pingsWithoutTeam.get());
        t.counter("zone_engine_pings_too_fast_total", "Positions above the speed lock", pingsTooFast.get());
        t.counter("zone_engine_pings_barred_total", "Positions of suspended, held or deleted players", pingsBarred.get());
        t.histogramMs("zone_engine_ping_lag_seconds", "Time from the write to presence.pings.v1 to the engine reading it",
                LAG_BUCKETS_MS, lagBuckets, lagCount.get(), lagSumMs.get());
        t.gauge("zone_engine_ping_lag_p95_seconds", "p95 of the last 8192 positions' lag", pingLagP95Ms() / 1000.0);
        t.counter("zone_engine_owners_consumed_total", "Records read from hex.owners.v1 since start", ownersConsumed.get());
        t.counter("zone_engine_events_consumed_total", "Records read from game.events.v1 since start", eventsConsumed.get());
        t.counter("zone_engine_state_dead_lettered_total", "hex.owners.v1 and game.events.v1 records dead-lettered", stateDeadLettered.get());
        t.counter("zone_engine_progress_published_total", "Records written to hex.progress.v1", progressPublished.get());
        t.counter("zone_engine_captures_sent_total", "CaptureCompleted written to game.commands.v1", capturesPublished.get());
        t.counter("zone_engine_publish_failures_total", "Records Kafka did not take", publishFailures.get());
        t.header("zone_engine_captures_total", "counter", "The ledger's answers on game.events.v1, each capture once");
        t.sample("zone_engine_captures_total{outcome=\"accepted\"}", capturesAccepted.get());
        t.sample("zone_engine_captures_total{outcome=\"rejected\"}", capturesRejected.get());
        t.sample("zone_engine_captures_total{outcome=\"reverted\"}", capturesReverted.get());
        t.counter("double_capture_total", "HexCaptured giving a hex an owner version twice, or a capture twice (must be 0)", doubleCaptures.get());
        t.counter("zone_engine_captures_resynced_total", "Rejected captures after which the hex waited for the ledger's owner", capturesResynced.get());
        t.counter("zone_engine_progress_resets_total", "Reverted captures that cleared a hex's progress", progressResets.get());
        t.gauge("zone_engine_active_hexes", "Hex actors running", activeHexes.get());
        t.gauge("zone_engine_tracked_players", "Players the engine knows", trackedPlayers.get());
        t.counter("zone_engine_hexes_passivated_total", "Hex actors stopped after 5 idle minutes", hexesPassivated.get());
        t.counter("zone_engine_hexes_stopped_unexpectedly_total", "Hex actors that stopped without passivation", hexesStoppedUnexpectedly.get());
        t.counter("zone_engine_mailbox_dropped_total", "Queued positions replaced by a newer one of the same player or dropped", LatestPositionMailbox.DROPPED.get());
        t.gauge("zone_engine_bootstrap_seconds", "Start-up read of hex.owners.v1 and game.events.v1; -1 until done",
                bootstrapMs.get() < 0 ? -1 : bootstrapMs.get() / 1000.0);
        t.counter("zone_engine_ticks_total", "Hex ticks", ticks.get());
        t.gauge("zone_engine_tick_p99_seconds", "p99 of the last 8192 hex ticks, all hexes", tickP99Ms() / 1000.0);
        HotHex hot = hotHex();
        if (hot != null) {
            String label = "{h3=\"" + hot.h3() + "\"}";
            t.header("zone_engine_hot_hex_present", "gauge", "Players present in the hex with the most of them");
            t.sample("zone_engine_hot_hex_present" + label, hot.present());
            t.header("zone_engine_hot_hex_tick_p99_seconds", "gauge", "p99 of that hex's last 512 ticks (H6: under 20 ms)");
            t.sample("zone_engine_hot_hex_tick_p99_seconds" + label, hot.tickP99Ms() / 1000.0);
        }
        jvm(t);
        return t.toString();
    }

    private static void jvm(Text t) {
        var memory = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memory.getHeapMemoryUsage();
        MemoryUsage nonHeap = memory.getNonHeapMemoryUsage();
        t.header("jvm_memory_used_bytes", "gauge", "JVM memory in use");
        t.sample("jvm_memory_used_bytes{area=\"heap\"}", heap.getUsed());
        t.sample("jvm_memory_used_bytes{area=\"nonheap\"}", nonHeap.getUsed());
        t.header("jvm_memory_committed_bytes", "gauge", "JVM memory committed");
        t.sample("jvm_memory_committed_bytes{area=\"heap\"}", heap.getCommitted());
        t.sample("jvm_memory_committed_bytes{area=\"nonheap\"}", nonHeap.getCommitted());
        t.header("jvm_memory_max_bytes", "gauge", "JVM heap limit");
        t.sample("jvm_memory_max_bytes{area=\"heap\"}", heap.getMax());
        t.gauge("jvm_threads_live", "Live threads (platform)", ManagementFactory.getThreadMXBean().getThreadCount());
        t.header("jvm_gc_collection_seconds_total", "counter", "Time spent in garbage collection");
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            t.sample("jvm_gc_collection_seconds_total{gc=\"" + gc.getName() + "\"}", Math.max(0, gc.getCollectionTime()) / 1000.0);
        }
        t.header("jvm_gc_collections_total", "counter", "Garbage collections");
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            t.sample("jvm_gc_collections_total{gc=\"" + gc.getName() + "\"}", Math.max(0, gc.getCollectionCount()));
        }
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            t.counter("process_cpu_seconds_total", "CPU time of the engine's process", os.getProcessCpuTime() / 1e9);
        }
    }

    /** Builds the text format. */
    private static final class Text {
        private final StringBuilder b = new StringBuilder(8192);

        void header(String name, String type, String help) {
            b.append("# HELP ").append(name).append(' ').append(help).append('\n');
            b.append("# TYPE ").append(name).append(' ').append(type).append('\n');
        }

        void sample(String series, double value) {
            b.append(series).append(' ').append(format(value)).append('\n');
        }

        void counter(String name, String help, double value) {
            header(name, "counter", help);
            sample(name, value);
        }

        void gauge(String name, String help, double value) {
            header(name, "gauge", help);
            sample(name, value);
        }

        void histogramMs(String name, String help, long[] boundsMs, AtomicLongArray buckets, long count, long sumMs) {
            header(name, "histogram", help);
            long cumulative = 0;
            for (int i = 0; i < boundsMs.length; i++) {
                cumulative += buckets.get(i);
                sample(name + "_bucket{le=\"" + format(boundsMs[i] / 1000.0) + "\"}", cumulative);
            }
            sample(name + "_bucket{le=\"+Inf\"}", count);
            sample(name + "_sum", sumMs / 1000.0);
            sample(name + "_count", count);
        }

        /** The shortest decimal that reads back as {@code v}, without an exponent: 3, 0.05, 0.0012345. */
        private static String format(double v) {
            if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
            return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
        }

        @Override
        public String toString() {
            return b.toString();
        }
    }
}
