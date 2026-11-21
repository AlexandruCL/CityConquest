package cityconquest.bots;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Command-line options. {@code --help} prints them. */
public record SwarmOptions(int bots, Scenario scenario, Sink sink, URI wsUrl, String kafka, String hex, double lat,
                           double lon, List<String> teams, Duration interval, Duration duration, String prefix,
                           long seed, boolean join, URI ledgerUrl) {

    public enum Scenario { HEX, WALK }

    public enum Sink { WS, KAFKA }

    static final String USAGE = """
            bot-swarm [options]
              --bots N             number of bots (default 50)
              --scenario hex|walk  hex: every bot stays in one cell; walk: bots walk OSM streets (default hex)
              --sink ws|kafka      ws: /play WebSocket; kafka: presence.pings.v1 directly (default ws)
              --ws-url URL         default $BOTS_WS_URL or ws://127.0.0.1:8082/play
              --kafka HOST:PORT    default $KAFKA_BOOTSTRAP or 127.0.0.1:19092
              --hex H3             target cell for --scenario hex (default: the cell at --lat/--lon)
              --lat, --lon         default 45.75372 21.22571 (Piața Victoriei, the design's hot hex)
              --team T[,T...]      teams handed out in turn: RED, BLUE, GREEN or all (default BLUE)
              --interval-ms MS     time between two positions of one bot (default 2000, as the app)
              --duration-s S       run time, 0 = until stopped (default 60)
              --prefix P           player IDs are P_0001, P_0002, ... (default bot)
              --seed N             random seed (default 42)
              --join true|false    first join each bot to its team with POST /v1/players (default true)
              --ledger-url URL     default $LEDGER_URL or http://127.0.0.1:8081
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
        String prefix = "bot";
        long seed = 42;
        boolean join = true;
        URI ledgerUrl = URI.create(env.getOrDefault("LEDGER_URL", "http://127.0.0.1:8081"));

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
                default -> throw new IllegalArgumentException("unknown option " + flag + "\n" + USAGE);
            }
        }
        return new SwarmOptions(bots, scenario, sink, wsUrl, kafka, hex, lat, lon, teams, interval, duration, prefix, seed,
                join, ledgerUrl);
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

    public String playerId(int index) {
        return "%s_%04d".formatted(prefix, index);
    }

    public String team(int index) {
        return teams.get((index - 1) % teams.size());
    }
}
