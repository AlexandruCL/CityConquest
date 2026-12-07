package cityconquest.bots;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Command-line options. {@code --help} prints them. */
public record SwarmOptions(int bots, Scenario scenario, Sink sink, URI wsUrl, String kafka, String hex, double lat,
                           double lon, List<String> teams, Duration interval, Duration duration, String prefix,
                           long seed, boolean join, URI ledgerUrl, int cheatersPct, Path labelsFile,
                           int chaosDupPct, Duration chaosReplay, Duration chaosReplayEvery, int chaosPoisonPerMin,
                           Duration ramp) {

    public enum Scenario { HEX, WALK, NIGHT }

    public enum Sink { WS, KAFKA }

    static final String USAGE = """
            bot-swarm [options]
              --bots N                 number of bots (default 50)
              --scenario hex|walk|night
                                       hex: every bot stays in one cell; walk: bots walk OSM streets;
                                       night: the design's seeded night (3.10), at least 85 bots (default hex)
              --sink ws|kafka          ws: /play WebSocket; kafka: presence.pings.v1 directly (default ws)
              --ws-url URL             default $BOTS_WS_URL or ws://127.0.0.1:8082/play
              --kafka HOST:PORT        default $KAFKA_BOOTSTRAP or 127.0.0.1:19092
              --hex H3                 target cell for --scenario hex (default: the cell at --lat/--lon)
              --lat, --lon             default 45.75372 21.22571 (Piața Victoriei, the design's hot hex)
              --team T[,T...]          teams handed out in turn: RED, BLUE, GREEN or all (default BLUE)
              --interval-ms MS         time between two positions of one bot (default 2000, as the app)
              --duration-s S           run time, 0 = until stopped (default 60)
              --ramp-s S               bots arrive (join, then connect) evenly over the first S seconds
                                       instead of all at once (default 0); 2,000 at once overload the ledger
              --prefix P               player IDs are P_0001, P_0002, ... (default bot; night for the night)
              --seed N                 random seed (default 42)
              --join true|false        first join each bot to its team with POST /v1/players (default true)
              --ledger-url URL         default $LEDGER_URL or http://127.0.0.1:8081
              --cheaters-pct P         labelled cheaters, 0-100: teleport + mock flag, spoofed speed, mock flag
                                       in turn (default 5 for walk, 0 for hex; the night has exactly 7)
              --labels-file PATH       write the ground-truth labels there, CSV day,player_id,cheating,pattern
                                       (default $BOTS_LABELS_FILE, else none)
              --chaos v2               chaos mode v2, the design's chaos scenario (3.15): the same as
                                       --chaos-dup-pct 10 --chaos-replay-s 60 --chaos-poison-per-min 1;
                                       options after it override
              --chaos-dup-pct P        send P% of positions twice (default 0)
              --chaos-replay-s S       now and then send a bot's last S seconds of positions again, after a
                                       reconnect on ws; also after every reconnect forced by a failure
                                       (default 0 = off)
              --chaos-replay-every-s S how often each bot replays (default 120)
              --chaos-poison-per-min N send N malformed positions a minute, from one extra player
                                       (<prefix>_chaos), for the dead-letter path (default 0)
            On ws, a bot whose connection fails or is refused reconnects after uniform(1, min(30, 2 + n/2)) s,
            n = failures in a row (the gateway's client policy).
            """;

    public static SwarmOptions parse(String[] args, Map<String, String> env) {
        int bots = 50;
        Scenario scenario = Scenario.HEX;
        Sink sink = Sink.WS;
        URI wsUrl = URI.create(env.getOrDefault("BOTS_WS_URL", "ws://127.0.0.1:8082/play"));
        String kafka = env.getOrDefault("KAFKA_BOOTSTRAP", "127.0.0.1:19092");
        String hex = null;
        double lat = 45.75372, lon = 21.22571;
        List<String> teams = List.of("BLUE");
        Duration interval = Duration.ofMillis(2000), duration = Duration.ofSeconds(60);
        String prefix = null;
        long seed = 42;
        boolean join = true;
        URI ledgerUrl = URI.create(env.getOrDefault("LEDGER_URL", "http://127.0.0.1:8081"));
        Integer cheatersPct = null;
        String labels = env.get("BOTS_LABELS_FILE");
        int chaosDupPct = 0;
        Duration chaosReplay = Duration.ZERO, chaosReplayEvery = Duration.ofSeconds(120);
        int chaosPoisonPerMin = 0;
        Duration ramp = Duration.ZERO;

        for (int i = 0; i < args.length; i++) {
            String flag = args[i];
            if (flag.equals("--help") || flag.equals("-h")) throw new IllegalArgumentException(USAGE);
            if (i + 1 >= args.length) throw new IllegalArgumentException("missing value for " + flag + "\n" + USAGE);
            String v = args[++i];
            switch (flag) {
                case "--bots" -> bots = positive(flag, Integer.parseInt(v));
                case "--scenario" -> scenario = Scenario.valueOf(v.toUpperCase());
                case "--sink" -> sink = Sink.valueOf(v.toUpperCase());
                case "--ws-url" -> wsUrl = URI.create(v);
                case "--kafka" -> kafka = v;
                case "--hex" -> hex = v;
                case "--lat" -> lat = Double.parseDouble(v);
                case "--lon" -> lon = Double.parseDouble(v);
                case "--team" -> teams = teams(v);
                case "--interval-ms" -> interval = Duration.ofMillis(positive(flag, Integer.parseInt(v)));
                case "--duration-s" -> duration = Duration.ofSeconds(Integer.parseInt(v));
                case "--prefix" -> prefix = v;
                case "--seed" -> seed = Long.parseLong(v);
                case "--join" -> join = Boolean.parseBoolean(v);
                case "--ledger-url" -> ledgerUrl = URI.create(v);
                case "--cheaters-pct" -> cheatersPct = percent(flag, Integer.parseInt(v));
                case "--labels-file" -> labels = v;
                case "--chaos" -> {
                    if (!v.equalsIgnoreCase("v2")) throw new IllegalArgumentException("--chaos takes v2\n" + USAGE);
                    chaosDupPct = 10;
                    chaosReplay = Duration.ofSeconds(60);
                    chaosPoisonPerMin = 1;
                }
                case "--ramp-s" -> ramp = Duration.ofSeconds(atLeastZero(flag, Integer.parseInt(v)));
                case "--chaos-poison-per-min" -> chaosPoisonPerMin = atLeastZero(flag, Integer.parseInt(v));
                case "--chaos-dup-pct" -> chaosDupPct = percent(flag, Integer.parseInt(v));
                case "--chaos-replay-s" -> chaosReplay = Duration.ofSeconds(atLeastZero(flag, Integer.parseInt(v)));
                case "--chaos-replay-every-s" -> chaosReplayEvery = Duration.ofSeconds(positive(flag, Integer.parseInt(v)));
                default -> throw new IllegalArgumentException("unknown option " + flag + "\n" + USAGE);
            }
        }
        if (scenario == Scenario.NIGHT && bots < Roster.NIGHT_MINIMUM) {
            throw new IllegalArgumentException("--scenario night needs at least " + Roster.NIGHT_MINIMUM + " bots");
        }
        if (prefix == null) prefix = scenario == Scenario.NIGHT ? "night" : "bot";
        if (cheatersPct == null) cheatersPct = scenario == Scenario.WALK ? 5 : 0;
        Path labelsFile = labels == null || labels.isBlank() ? null : Path.of(labels);
        return new SwarmOptions(bots, scenario, sink, wsUrl, kafka, hex, lat, lon, teams, interval, duration, prefix, seed,
                join, ledgerUrl, cheatersPct, labelsFile, chaosDupPct, chaosReplay, chaosReplayEvery, chaosPoisonPerMin, ramp);
    }

    private static List<String> teams(String v) {
        if (v.equalsIgnoreCase("all")) return List.of("RED", "BLUE", "GREEN");
        List<String> out = new ArrayList<>();
        for (String t : v.split(",")) {
            String team = t.trim().toUpperCase();
            if (!List.of("RED", "BLUE", "GREEN").contains(team)) throw new IllegalArgumentException("unknown team " + t);
            out.add(team);
        }
        return List.copyOf(out);
    }

    private static int positive(String flag, int v) {
        if (v < 1) throw new IllegalArgumentException(flag + " must be at least 1");
        return v;
    }

    private static int atLeastZero(String flag, int v) {
        if (v < 0) throw new IllegalArgumentException(flag + " must be at least 0");
        return v;
    }

    private static int percent(String flag, int v) {
        if (v < 0 || v > 100) throw new IllegalArgumentException(flag + " must be between 0 and 100");
        return v;
    }

    public String playerId(int index) {
        return "%s_%04d".formatted(prefix, index);
    }

    public String team(int index) {
        return teams.get((index - 1) % teams.size());
    }
}
