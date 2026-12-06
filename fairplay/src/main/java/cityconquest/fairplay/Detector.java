package cityconquest.fairplay;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The rules over one player's 30-minute window (design §3.6, H12). Pure: a position and the player's window in, maybe a
 * SuspicionRaised out. Positions above the accuracy gate move no fix and add no distance; they only count for
 * ACCURACY. Every rule hit is kept in the player's case of the UTC day; a SuspicionRaised goes out when a rule hits
 * that the case did not have yet, with a higher {@code aggregateVersion}, so W4 keeps the latest.
 */
public final class Detector {
    public static final String TELEPORT = "TELEPORT", SPEED = "SPEED", MOCK_FLAG = "MOCK_FLAG", ACCURACY = "ACCURACY",
            STEPS = "STEPS";

    /** Thresholds; {@link #DEFAULT} are the values in fairplay/README.md. */
    public record Rules(long windowMs, double accuracyGateM, double teleportM, long teleportWithinMs, double speedKmh,
                        long speedForMs, int mockPositions, int accuracyJumps, double accuracyJumpM, long stepsWindowMs,
                        double stepsMinDistanceM, double stepLengthM, double stepsShare, double speedGapKmh,
                        double glitchKmh, Map<String, Double> weights) {
        public static final Rules DEFAULT = new Rules(30 * 60_000, 40, 1000, 30_000, 20, 60_000, 3, 3, 100, 5 * 60_000,
                300, 0.75, 0.25, 15, 250, defaultWeights());

        private static Map<String, Double> defaultWeights() {
            Map<String, Double> w = new LinkedHashMap<>();
            w.put(TELEPORT, 0.8);
            w.put(MOCK_FLAG, 0.7);
            w.put(SPEED, 0.6);
            w.put(STEPS, 0.4);
            w.put(ACCURACY, 0.3);
            return Map.copyOf(w);
        }
    }

    /** One SuspicionRaised; {@link SuspicionJson} writes it. */
    public record Suspicion(String caseId, String playerId, List<String> ruleHits, List<String> evidenceIds,
                            double modelScore, Instant occurredAt, String day, String featureSummary,
                            Features features, long aggregateVersion, String zone, List<String> hexes) {}

    /** The window's features, as W4 shows them next to the case. */
    public record Features(int positions, double distanceM, double maxSpeedKmh, double maxAccelMs2, double maxJumpM,
                           double meanAccuracyM, int lowAccuracy, int mockPositions, long steps,
                           Double stepsPerMetre, Double speedGapKmh, int teleports) {}

    static final int MAX_EVIDENCE = 200;
    static final int MAX_HEXES = 30;

    private final Rules rules;
    private final Zones zones;
    private final RuleOverrides overrides;

    public Detector(Rules rules, Zones zones) {
        this(rules, zones, new RuleOverrides());
    }

    public Detector(Rules rules, Zones zones, RuleOverrides overrides) {
        this.rules = rules;
        this.zones = zones;
        this.overrides = overrides;
    }

    public RuleOverrides overrides() {
        return overrides;
    }

    /** The rules for a position: the defaults, with the overrides of everywhere and of the zones it is in. */
    Rules rulesAt(Position p) {
        return overrides.isEmpty() ? rules : overrides.apply(rules, zones.all(p.lat(), p.lon()));
    }

    public Rules rules() {
        return rules;
    }

    /** Takes one position into the window; returns the SuspicionRaised it causes, or null. */
    public Suspicion accept(PlayerWindow w, Position p) {
        if (w.seen && p.deviceSeq() <= w.lastSeq) return null; // a replay (H5)
        w.playerId = p.playerId();
        w.seen = true;
        w.lastSeq = p.deviceSeq();
        w.lastSeenMs = Math.max(w.lastSeenMs, p.atMs());
        PlayerWindow.Minute m = minute(w, p.atMs());
        m.positions++;
        m.accuracySum += p.accuracyM();
        m.steps += p.steps();
        if (p.mockFlag()) m.mock++;

        Rules r = rulesAt(p);
        PlayerWindow.Fix before = w.last; // a teleport's first evidence is this fix
        Map<String, List<String>> hits = new LinkedHashMap<>();
        if (p.accuracyM() > r.accuracyGateM()) {
            m.lowAccuracy++;
            if (w.last != null && Geo.metres(w.last.lat, w.last.lon, p.lat(), p.lon()) >= r.accuracyJumpM()) {
                m.lowAccuracyJumps++;
                if (sum(w, x -> x.lowAccuracyJumps) >= r.accuracyJumps()) hits.put(ACCURACY, List.of(p.evidenceId()));
            }
        } else if (step(r, w, m, p, hits)) {
            w.last = new PlayerWindow.Fix(p);
        }
        if (p.mockFlag() && sum(w, x -> x.mock) >= r.mockPositions()) hits.put(MOCK_FLAG, List.of(p.evidenceId()));
        long since = p.atMs() - r.stepsWindowMs();
        double recentM = 0;
        long recentSteps = 0;
        for (PlayerWindow.Minute x : w.minutes) {
            if ((x.minute + 1) * 60_000 > since) {
                recentM += x.distanceM;
                recentSteps += x.steps;
            }
        }
        if (recentM >= r.stepsMinDistanceM() && recentSteps * r.stepLengthM() < r.stepsShare() * recentM) {
            hits.put(STEPS, List.of(p.evidenceId()));
        }
        return hits.isEmpty() ? null : record(w, p, hits, before);
    }

    /** A good fix after another: distance, speed, acceleration, jumps. False when the fix is a glitch to skip. */
    private boolean step(Rules r, PlayerWindow w, PlayerWindow.Minute m, Position p, Map<String, List<String>> hits) {
        PlayerWindow.Fix last = w.last;
        if (last == null || p.atMs() <= last.atMs) return true;
        double d = Geo.metres(last.lat, last.lon, p.lat(), p.lon());
        long dtMs = p.atMs() - last.atMs;
        m.maxJumpM = Math.max(m.maxJumpM, d);
        if (d >= r.teleportM() && dtMs <= r.teleportWithinMs()) {
            // a jump is not a fast run: it would add SPEED to every teleport case
            m.teleports++;
            hits.put(TELEPORT, List.of("pos_" + p.playerId() + "_" + last.seq, p.evidenceId()));
            w.fastSinceMs = -1;
            w.lastStepKmh = -1;
            return true;
        }
        if (dtMs > r.speedForMs()) {
            // a gap (app in the background, no signal): the way between is unknown, so no speed and no distance
            w.fastSinceMs = -1;
            w.lastStepKmh = -1;
            return true;
        }
        double kmh = d / (dtMs / 1000.0) * 3.6;
        if (kmh > r.glitchKmh()) {
            // too short for a teleport, too fast for any vehicle: a GPS glitch; the fix stays where it was
            return false;
        }
        m.distanceM += d;
        m.maxKmh = Math.max(m.maxKmh, kmh);
        if (w.lastStepKmh >= 0) m.maxAccelMs2 = Math.max(m.maxAccelMs2, Math.abs(kmh - w.lastStepKmh) / 3.6 / (dtMs / 1000.0));
        w.lastStepKmh = kmh;
        if (kmh > r.speedKmh()) {
            m.fastSteps++;
            m.speedGapSum += Math.max(0, kmh - p.speedKmh());
            if (w.fastSinceMs < 0) w.fastSinceMs = last.atMs;
            if (p.atMs() - w.fastSinceMs >= r.speedForMs()) hits.put(SPEED, List.of(p.evidenceId()));
        } else {
            w.fastSinceMs = -1;
        }
        return true;
    }

    /** Adds the hits to today's case; a SuspicionRaised when one of them is new. */
    private Suspicion record(PlayerWindow w, Position p, Map<String, List<String>> hits, PlayerWindow.Fix before) {
        Instant at = Instant.ofEpochMilli(p.atMs());
        String day = at.atZone(ZoneOffset.UTC).toLocalDate().toString();
        if (w.kase == null || !w.kase.day.equals(day)) {
            long version = w.kase == null ? 0 : w.kase.version;
            w.kase = new PlayerWindow.Case();
            w.kase.day = day;
            w.kase.caseId = "case_" + day.replace("-", "") + "_" + p.playerId();
            w.kase.version = version;
        }
        PlayerWindow.Case c = w.kase;
        boolean news = false;
        for (var hit : hits.entrySet()) {
            if (!c.ruleHits.contains(hit.getKey())) {
                c.ruleHits.add(hit.getKey());
                news = true;
            }
            for (String id : hit.getValue()) {
                if (c.evidenceIds.size() < MAX_EVIDENCE && !c.evidenceIds.contains(id)) {
                    c.evidenceIds.add(id);
                    String cell = id.equals(p.evidenceId()) ? p.h3()
                            : before != null && id.equals("pos_" + p.playerId() + "_" + before.seq) ? before.h3 : null;
                    if (cell != null) {
                        c.hexes.remove(cell);
                        c.hexes.addFirst(cell);
                        if (c.hexes.size() > MAX_HEXES) c.hexes.removeLast();
                    }
                }
            }
        }
        if (!news) return null;
        // the time of the position, or one more: never lower, even after the window expired and came back
        c.version = Math.max(c.version + 1, p.atMs());
        // where the player is: the last good fix, not a bounced position 300 m off
        PlayerWindow.Fix at0 = w.last;
        boolean moving = c.ruleHits.contains(SPEED) || c.ruleHits.contains(STEPS);
        c.zone = at0 != null ? zones.of(at0.lat, at0.lon, moving) : zones.of(p.lat(), p.lon(), moving);
        Features f = features(w);
        return new Suspicion(c.caseId, p.playerId(), List.copyOf(c.ruleHits), List.copyOf(c.evidenceIds),
                score(c.ruleHits, f), at, day, summary(c.ruleHits, f), f, c.version, c.zone, List.copyOf(c.hexes));
    }

    /** 1 − Π(1 − weight) over the hits, and a reported speed far below the measured one as one more weight of 0.5. */
    double score(List<String> ruleHits, Features f) {
        double keep = 1;
        for (String r : ruleHits) keep *= 1 - rules.weights().getOrDefault(r, 0.2);
        if (f.speedGapKmh() != null && f.speedGapKmh() >= rules.speedGapKmh()) keep *= 0.5;
        return Math.round(Math.min(0.99, 1 - keep) * 100) / 100.0;
    }

    public Features features(PlayerWindow w) {
        int positions = 0, lowAcc = 0, mock = 0, teleports = 0, fast = 0;
        long steps = 0;
        double dist = 0, maxKmh = 0, maxAccel = 0, maxJump = 0, accSum = 0, gap = 0;
        for (PlayerWindow.Minute m : w.minutes) {
            positions += m.positions;
            lowAcc += m.lowAccuracy;
            mock += m.mock;
            teleports += m.teleports;
            fast += m.fastSteps;
            steps += m.steps;
            dist += m.distanceM;
            accSum += m.accuracySum;
            gap += m.speedGapSum;
            maxKmh = Math.max(maxKmh, m.maxKmh);
            maxAccel = Math.max(maxAccel, m.maxAccelMs2);
            maxJump = Math.max(maxJump, m.maxJumpM);
        }
        return new Features(positions, round(dist), round(maxKmh), round(maxAccel), round(maxJump),
                positions == 0 ? 0 : round(accSum / positions), lowAcc, mock, steps,
                dist < 1 ? null : Math.round(steps / dist * 1000) / 1000.0, fast == 0 ? null : round(gap / fast), teleports);
    }

    /** One line for people, e.g. "jump 5.2 km, mock flag on 4 positions". */
    static String summary(List<String> ruleHits, Features f) {
        List<String> parts = new ArrayList<>();
        for (String r : ruleHits) {
            parts.add(switch (r) {
                case TELEPORT -> String.format(Locale.ROOT, "jump %.1f km", f.maxJumpM() / 1000);
                case SPEED -> String.format(Locale.ROOT, "%.0f km/h for over a minute", f.maxSpeedKmh())
                        + (f.speedGapKmh() == null ? "" : String.format(Locale.ROOT, ", %.0f km/h above the reported speed", f.speedGapKmh()));
                case MOCK_FLAG -> "mock flag on " + f.mockPositions() + " positions";
                case ACCURACY -> f.lowAccuracy() + " positions above 40 m accuracy far from the track";
                case STEPS -> String.format(Locale.ROOT, "%.0f m with %d steps", f.distanceM(), f.steps());
                default -> r;
            });
        }
        return String.join(", ", parts);
    }

    /** The bucket of {@code atMs}, after dropping those older than the window. */
    private PlayerWindow.Minute minute(PlayerWindow w, long atMs) {
        long minute = Math.floorDiv(atMs, 60_000);
        long oldest = Math.floorDiv(Math.max(atMs, w.lastSeenMs) - rules.windowMs(), 60_000);
        w.minutes.removeIf(x -> x.minute <= oldest);
        for (PlayerWindow.Minute x : w.minutes) if (x.minute == minute) return x;
        PlayerWindow.Minute m = new PlayerWindow.Minute(minute);
        w.minutes.add(m);
        w.minutes.sort((a, b) -> Long.compare(a.minute, b.minute));
        return m;
    }

    /**
     * Forgets the movement of a player who sent nothing for a window; keeps today's case so its hits are not lost.
     * True when it forgot something.
     */
    public boolean expire(PlayerWindow w, long nowMs) {
        if (nowMs - w.lastSeenMs < rules.windowMs() || (w.minutes.isEmpty() && w.last == null)) return false;
        w.minutes.clear();
        w.last = null;
        w.fastSinceMs = -1;
        w.lastStepKmh = -1;
        return true;
    }

    /** True when nothing worth keeping is left: no movement and no case of today. */
    public static boolean empty(PlayerWindow w, long nowMs) {
        String today = Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC).toLocalDate().toString();
        return w.minutes.isEmpty() && (w.kase == null || !w.kase.day.equals(today));
    }

    private static int sum(PlayerWindow w, java.util.function.ToIntFunction<PlayerWindow.Minute> f) {
        int s = 0;
        for (PlayerWindow.Minute m : w.minutes) s += f.applyAsInt(m);
        return s;
    }

    private static double round(double d) {
        return Math.round(d * 10) / 10.0;
    }
}
