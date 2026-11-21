package cityconquest.bots;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.uber.h3core.H3Core;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bot swarm v0: one virtual thread per bot, each sending a position every {@code --interval-ms}, through the /play
 * WebSocket or straight to presence.pings.v1. Prints one JSON line of counters when it ends.
 */
public final class BotSwarm {
    private final SwarmOptions options;
    private final H3Core h3;
    private final SwarmStats stats = new SwarmStats();
    private final LedgerJoin join;

    public BotSwarm(SwarmOptions options) throws IOException {
        this.options = options;
        this.h3 = H3Core.newInstance();
        this.join = options.join() ? new LedgerJoin(options.ledgerUrl()) : null;
    }

    public static void main(String[] args) throws Exception {
        SwarmOptions options;
        try {
            options = SwarmOptions.parse(args, System.getenv());
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(args.length > 0 && (args[0].equals("--help") || args[0].equals("-h")) ? 0 : 2);
            return;
        }
        SwarmStats stats = new BotSwarm(options).run();
        System.out.println(JsonMapper.builder().build().writeValueAsString(stats.snapshot()));
        System.exit(stats.connected.get() > 0 ? 0 : 1);
    }

    /** Runs all bots until the duration ends (or forever with 0) and returns the counters. */
    public SwarmStats run() throws Exception {
        String cell = options.hex() != null ? options.hex() : h3.latLngToCellAddress(options.lat(), options.lon(), 9);
        List<OsmPaths.Way> ways = options.scenario() == SwarmOptions.Scenario.WALK ? OsmPaths.bundled() : List.of();
        Random seeds = new Random(options.seed());
        Instant end = options.duration().isZero() ? Instant.MAX : Instant.now().plus(options.duration());
        System.err.printf("bot-swarm: %d bots, %s, sink %s, target %s, until %s%n", options.bots(),
                options.scenario(), options.sink(), options.scenario() == SwarmOptions.Scenario.HEX ? cell : ways.size() + " OSM ways",
                options.duration().isZero() ? "stopped" : end);

        try (PositionSink sink = options.sink() == SwarmOptions.Sink.KAFKA
                ? new KafkaSink(options.kafka(), h3)
                : new WebSocketSink(options.wsUrl(), stats);
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Runnable> bots = new ArrayList<>();
            for (int i = 1; i <= options.bots(); i++) {
                Random random = new Random(seeds.nextLong());
                Movement movement = options.scenario() == SwarmOptions.Scenario.HEX
                        ? new HexHover(h3, cell, random, 3)
                        : new PathWalk(ways.get((i - 1) % ways.size()).points(), 1.1 + random.nextDouble() * 0.6, random.nextDouble());
                bots.add(bot(options.playerId(i), options.team(i), movement, random, sink, end));
            }
            bots.forEach(threads::submit);
        }
        return stats;
    }

    private Runnable bot(String playerId, String team, Movement movement, Random random, PositionSink sink, Instant end) {
        long intervalMs = options.interval().toMillis();
        // deviceSeq keeps rising across runs: the gateway and engine drop anything not newer (design §3.4, H5)
        long firstSeq = System.currentTimeMillis();
        return () -> {
            if (join != null) {
                switch (join.join(playerId, team)) {
                    case JOINED -> stats.joined.incrementAndGet();
                    case ALREADY -> stats.alreadyJoined.incrementAndGet();
                    case FAILED -> stats.joinFailures.incrementAndGet();
                }
            }
            try (PositionSink.Link link = sink.open(playerId, team)) {
                stats.connected.incrementAndGet();
                Thread.sleep(random.nextLong(intervalMs)); // spread the bots over one interval
                double accuracy = 4 + random.nextDouble() * 6;
                for (long seq = firstSeq; Instant.now().isBefore(end); seq++) {
                    LatLon at = movement.next(intervalMs / 1000.0);
                    var fix = new Frames.Fix(seq, at, accuracy, movement.speedKmh(), Math.round(movement.walkedM() / 0.75),
                            false, Instant.now());
                    try {
                        link.send(fix);
                        stats.positionsSent.incrementAndGet();
                        stats.cells.add(h3.latLngToCellAddress(at.lat(), at.lon(), 9));
                    } catch (Exception e) {
                        stats.sendFailures.incrementAndGet();
                        System.err.printf("%s: send failed, stopping: %s%n", playerId, e);
                        return;
                    }
                    Thread.sleep(intervalMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                stats.connectFailures.incrementAndGet();
                System.err.printf("%s: connect failed: %s%n", playerId, e);
            }
        };
    }

    public SwarmStats stats() {
        return stats;
    }
}
