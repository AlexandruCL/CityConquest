package cityconquest.engine.hex;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import cityconquest.engine.Team;

/**
 * Tug-of-war v1 for one hex, without threads or clocks: time is counted in ticks, so a test drives it directly.
 * Design §3.1, §3.4 and H1 of §3.6: "players capture a hex by physically standing in it longer and in greater
 * numbers than their rivals"; progress per team is computed in one tick; deterministic tie-break.
 *
 * <p>Each tick:
 * <ol>
 *   <li>Players not seen for {@code presenceTtlTicks} stop counting.</li>
 *   <li>A masked hex never counts (§3.12): nothing moves and the progress is cleared.</li>
 *   <li>While a capture waits for the ledger nothing moves; after {@code pendingTimeoutTicks} the same command is sent again.</li>
 *   <li>After the ledger rejected the pending capture as stale, nothing moves until hex.owners.v1 brings the owner
 *       record the ledger has (§3.4 step 3: "the engine re-syncs that hex from hex.owners.v1").</li>
 *   <li>Empty hex: every team's progress decays by {@code decayStep}.</li>
 *   <li>One team leads: the one with the most present players. Tie-break (H1): higher progress, then earlier arrival
 *       (the team whose longest-present player came first).</li>
 *   <li>The leader moves by {@code min(max(1, advantage) * stepPerPlayer, maxStep)}, where advantage is its presence
 *       minus the next team's. It first pulls every other team's progress down; only when no other team has progress
 *       does its own rise. The owner never gains progress: leading its own hex only defends it.</li>
 *   <li>A non-owner team reaching 100 captures. The contributors are its present players, sorted by player ID.</li>
 * </ol>
 * Only one team moves per tick, so two teams can never complete in the same tick. The same sequence of positions and
 * ticks always gives the same output.
 */
public final class HexState {
    public static final int FULL = 100;

    private record Present(Team team, long sanctionVersion, long lastTick, long arrival) {}

    private final String h3;
    private final String region;
    private final Rules rules;
    private final EnumMap<Team, Integer> progress = new EnumMap<>(Team.class);
    private final Map<String, Present> players = new HashMap<>();
    private Team owner;
    private long ownerVersion;
    private boolean masked;
    private long tick;
    private long arrivals;
    private Capture pending;
    private long pendingSince;
    /** Set by a CaptureRejected: the ledger's owner version, which the hex waits for before anything moves again. */
    private Long resyncTo;

    public HexState(String h3, String region, Team owner, long ownerVersion, boolean masked, Rules rules) {
        this.h3 = h3;
        this.region = region;
        this.owner = owner;
        this.ownerVersion = ownerVersion;
        this.masked = masked;
        this.rules = rules;
        for (Team t : Team.values()) progress.put(t, 0);
    }

    public HexState(String h3, String region, Team owner, long ownerVersion, Rules rules) {
        this(h3, region, owner, ownerVersion, false, rules);
    }

    /** A player is in this hex. Their newest team and sanction version win; their arrival is kept while they stay. */
    public void position(String playerId, Team team, long sanctionVersion) {
        Present before = players.get(playerId);
        long arrival = before != null && before.team() == team ? before.arrival() : ++arrivals;
        players.put(playerId, new Present(team, sanctionVersion, tick, arrival));
    }

    /** A player moved to another hex, is moving too fast to count, or was sanctioned. */
    public void leave(String playerId) {
        players.remove(playerId);
    }

    /**
     * The ledger's owner record (hex.owners.v1). Only a newer version counts; it ends a pending capture and resets
     * the progress, since the rope starts again for the new owner.
     *
     * @return whether the state changed
     */
    public boolean owner(Team newOwner, long newVersion, boolean newMasked) {
        if (newVersion < ownerVersion || (newVersion == ownerVersion && newMasked == masked)) return false;
        boolean flipped = newVersion > ownerVersion;
        owner = newOwner;
        ownerVersion = newVersion;
        masked = newMasked;
        if (flipped || masked) {
            pending = null;
            clearProgress();
        }
        if (resyncTo != null && newVersion >= resyncTo) resyncTo = null;
        return true;
    }

    public boolean owner(Team newOwner, long newVersion) {
        return owner(newOwner, newVersion, masked);
    }

    /**
     * CaptureRejected from the ledger (§3.4 step 3). It counts only for the capture this hex is waiting for: that
     * capture is dropped, the progress is cleared, and the hex waits for an owner record of at least
     * {@code currentOwnerVersion} (the ledger's version), which comes on hex.owners.v1. Sending the same command again
     * would not help: the ledger has its {@code commandId} and ignores it.
     *
     * @return whether the rejection was for the pending capture
     */
    public boolean rejected(String captureId, long currentOwnerVersion) {
        if (pending == null || !pending.commandId().equals(captureId)) return false;
        pending = null;
        clearProgress();
        resyncTo = currentOwnerVersion;
        return true;
    }

    /**
     * CaptureReverted from the ledger (§3.4 step 4: "the engine resets the hex's progress"). The owner the ledger
     * restores comes separately, on hex.owners.v1. A capture still pending stays pending: the ledger answers it.
     *
     * @return whether any progress was cleared
     */
    public boolean reverted() {
        boolean any = progress.values().stream().anyMatch(p -> p > 0);
        clearProgress();
        return any;
    }

    /** True after a CaptureRejected, until the owner record the ledger has arrives. */
    public boolean awaitingOwner() {
        return resyncTo != null;
    }

    private void clearProgress() {
        for (Team t : Team.values()) progress.put(t, 0);
    }

    /** Advances one tick; returns the capture to send, if any (a new one or a re-send of the pending one). */
    public Optional<Capture> tick() {
        tick++;
        players.values().removeIf(p -> tick - p.lastTick() > rules.presenceTtlTicks());
        if (masked || resyncTo != null) return Optional.empty();

        if (pending != null) {
            if (tick - pendingSince < rules.pendingTimeoutTicks()) return Optional.empty();
            pendingSince = tick;
            return Optional.of(pending);
        }

        EnumMap<Team, Integer> counts = presence();
        if (players.isEmpty()) {
            progress.replaceAll((t, p) -> Math.max(0, p - rules.decayStep()));
            return Optional.empty();
        }
        Team lead = leader(counts);
        int second = 0;
        for (Team t : Team.values()) if (t != lead) second = Math.max(second, counts.get(t));
        int advantage = Math.max(1, counts.get(lead) - second);
        int step = Math.min(advantage * rules.stepPerPlayer(), rules.maxStep());

        boolean pulled = false;
        for (Team t : Team.values()) {
            if (t != lead && progress.get(t) > 0) {
                progress.put(t, Math.max(0, progress.get(t) - step));
                pulled = true;
            }
        }
        if (pulled || lead == owner) return Optional.empty();

        int next = Math.min(FULL, progress.get(lead) + step);
        progress.put(lead, next);
        if (next < FULL) return Optional.empty();

        List<Contributor> contributors = players.entrySet().stream()
                .filter(e -> e.getValue().team() == lead)
                .map(e -> new Contributor(e.getKey(), e.getValue().sanctionVersion()))
                .sorted(Comparator.comparing(Contributor::playerId))
                .toList();
        pending = new Capture(Capture.commandId(h3, ownerVersion, lead), h3, region, lead, owner, ownerVersion, contributors);
        pendingSince = tick;
        return Optional.of(pending);
    }

    /** Most present players; then higher progress; then the team whose first present player arrived earliest. */
    private Team leader(EnumMap<Team, Integer> counts) {
        EnumMap<Team, Long> firstArrival = new EnumMap<>(Team.class);
        for (Present p : players.values()) firstArrival.merge(p.team(), p.arrival(), Math::min);
        Comparator<Team> order = Comparator.<Team>comparingInt(counts::get).reversed()
                .thenComparing(Comparator.<Team>comparingInt(progress::get).reversed())
                .thenComparingLong(t -> firstArrival.getOrDefault(t, Long.MAX_VALUE));
        return firstArrival.keySet().stream().min(order).orElseThrow();
    }

    public HexSnapshot snapshot() {
        boolean contested = false;
        for (Team t : Team.values()) if (t != owner && progress.get(t) > 0) contested = true;
        return new HexSnapshot(h3, region, owner, ownerVersion, Map.copyOf(progress), Map.copyOf(presence()), contested);
    }

    /**
     * True when nobody is present and nothing is left to decay, confirm or re-sync: the hex can be passivated, since a
     * new actor started from the newest owner record would behave the same.
     */
    public boolean idle() {
        return players.isEmpty() && pending == null && resyncTo == null && progress.values().stream().allMatch(p -> p == 0);
    }

    public boolean pending() {
        return pending != null;
    }

    private EnumMap<Team, Integer> presence() {
        EnumMap<Team, Integer> counts = new EnumMap<>(Team.class);
        for (Team t : Team.values()) counts.put(t, 0);
        for (Present p : players.values()) counts.merge(p.team(), 1, Integer::sum);
        return counts;
    }

    /** Copy of the per-team progress, for tests. */
    Map<Team, Integer> progress() {
        return new HashMap<>(progress);
    }
}
