package cityconquest.bots;

import java.util.ArrayList;
import java.util.List;

/**
 * Who each bot is: player ID, team and {@link Kind}. It depends only on the options, so the labels of a run can be
 * written before, during or after it, and a rerun with the same options has the same cheaters.
 *
 * <ul>
 *   <li>hex and walk: bot {@code i} is a cheater when {@code floor(i * p / 100) > floor((i - 1) * p / 100)} for
 *       {@code --cheaters-pct p}: exactly {@code floor(n * p / 100)} of {@code n}, spread evenly (every 20th for 5%).
 *       The cheaters take {@link Kind#TELEPORT_MOCK}, {@link Kind#SPEED_SPOOF} and {@link Kind#MOCK_FLAG} in turn.</li>
 *   <li>night (design §3.10, the counts of the sample run): bots 1–7 teleport with the mock flag, 8–30 ride trams,
 *       31–48 walk the old town with multipath, 49–61 show mixed signals, 62–85 hold 8 hexes near the student dorms
 *       for BLUE (3 per hex), the rest walk. Only the 7 teleporters cheat.</li>
 * </ul>
 * Teams come from {@code --team} in turn, except the dorm bots, who are BLUE.
 */
public final class Roster {
    public static final int NIGHT_TELEPORT = 7;
    public static final int NIGHT_TRANSIT = 23;
    public static final int NIGHT_MULTIPATH = 18;
    public static final int NIGHT_MIXED = 13;
    public static final int NIGHT_DOMINANCE_HEXES = 8;
    public static final int NIGHT_PER_DOMINANCE_HEX = 3;
    public static final int NIGHT_MINIMUM =
            NIGHT_TELEPORT + NIGHT_TRANSIT + NIGHT_MULTIPATH + NIGHT_MIXED + NIGHT_DOMINANCE_HEXES * NIGHT_PER_DOMINANCE_HEX;

    private static final Kind[] CHEATS = {Kind.TELEPORT_MOCK, Kind.SPEED_SPOOF, Kind.MOCK_FLAG};

    /**
     * One bot. {@code slot} numbers the bots of the same kind from 0; the dorm bots use {@code slot / 3} as their hex.
     */
    public record Member(int index, String playerId, String team, Kind kind, int slot) {}

    private Roster() {}

    public static List<Member> of(SwarmOptions o) {
        List<Member> out = new ArrayList<>(o.bots());
        int[] slots = new int[Kind.values().length];
        for (int i = 1; i <= o.bots(); i++) {
            Kind kind = o.scenario() == SwarmOptions.Scenario.NIGHT ? night(i) : cheat(i, o.cheatersPct(), slots);
            String team = kind == Kind.DOMINANCE ? "BLUE" : o.team(i);
            out.add(new Member(i, o.playerId(i), team, kind, slots[kind.ordinal()]++));
        }
        return List.copyOf(out);
    }

    private static Kind cheat(int i, int pct, int[] slots) {
        if ((long) i * pct / 100 <= (long) (i - 1) * pct / 100) return Kind.HONEST;
        int cheaters = slots[Kind.TELEPORT_MOCK.ordinal()] + slots[Kind.SPEED_SPOOF.ordinal()] + slots[Kind.MOCK_FLAG.ordinal()];
        return CHEATS[cheaters % CHEATS.length];
    }

    private static Kind night(int i) {
        int end = NIGHT_TELEPORT;
        if (i <= end) return Kind.TELEPORT_MOCK;
        if (i <= (end += NIGHT_TRANSIT)) return Kind.TRANSIT_PASSENGER;
        if (i <= (end += NIGHT_MULTIPATH)) return Kind.OLD_TOWN_MULTIPATH;
        if (i <= (end += NIGHT_MIXED)) return Kind.MIXED;
        if (i <= end + NIGHT_DOMINANCE_HEXES * NIGHT_PER_DOMINANCE_HEX) return Kind.DOMINANCE;
        return Kind.HONEST;
    }
}
