package cityconquest.fairplay;

import java.lang.reflect.RecordComponent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Rule parameters changed for one zone or everywhere (design §3.10: "require accuracy < 30 m for the teleport rule in
 * that zone"). They come from {@code FAIRPLAY_RULE_OVERRIDES} and from approved {@code propose_detector_rule}
 * proposals on proposal.events.v1. A position in a zone is checked with the defaults, then the overrides for
 * everywhere ({@code *}), then those of each zone it is in.
 */
public final class RuleOverrides {
    public static final String EVERYWHERE = "*";

    /** Which parameters each rule may change; the names are {@link Detector.Rules}' components. */
    public static final Map<String, Set<String>> PARAMETERS = Map.of(
            Detector.TELEPORT, Set.of("teleportM", "teleportWithinMs", "accuracyGateM"),
            Detector.SPEED, Set.of("speedKmh", "speedForMs"),
            Detector.MOCK_FLAG, Set.of("mockPositions"),
            Detector.ACCURACY, Set.of("accuracyGateM", "accuracyJumps", "accuracyJumpM"),
            Detector.STEPS, Set.of("stepsMinDistanceM", "stepLengthM", "stepsShare"));

    // copied on every change and swapped whole, so a stream thread never sees half of an update
    private volatile Map<String, Map<String, Double>> byZone = Map.of();

    /** Sets one parameter; throws IllegalArgumentException for an unknown rule or a parameter the rule does not have. */
    public void set(String rule, String parameter, String zone, double value) {
        Set<String> allowed = PARAMETERS.get(rule);
        if (allowed == null) throw new IllegalArgumentException("unknown rule " + rule);
        if (!allowed.contains(parameter)) throw new IllegalArgumentException(rule + " has no parameter " + parameter);
        if (!(value > 0) || !Double.isFinite(value)) throw new IllegalArgumentException("value must be > 0");
        String z = zone == null || zone.isBlank() ? EVERYWHERE : zone;
        synchronized (this) {
            Map<String, Map<String, Double>> next = new TreeMap<>(byZone);
            Map<String, Double> params = new TreeMap<>(next.getOrDefault(z, Map.of()));
            params.put(parameter, value);
            next.put(z, Map.copyOf(params));
            byZone = Map.copyOf(next);
        }
    }

    /** Takes all of {@code other}'s values at once. */
    public synchronized void replaceWith(RuleOverrides other) {
        byZone = other.byZone;
    }

    public boolean isEmpty() {
        return byZone.isEmpty();
    }

    /** zone → parameter → value, for {@code GET /v1/rules}. */
    public Map<String, Map<String, Double>> snapshot() {
        return new TreeMap<>(byZone);
    }

    /** The rules for a position in {@code zones}. */
    public Detector.Rules apply(Detector.Rules base, List<String> zones) {
        Map<String, Double> merged = new LinkedHashMap<>(byZone.getOrDefault(EVERYWHERE, Map.of()));
        for (String z : zones) merged.putAll(byZone.getOrDefault(z, Map.of()));
        return merged.isEmpty() ? base : with(base, merged);
    }

    /**
     * {@code FAIRPLAY_RULE_OVERRIDES}: {@code zone:RULE.parameter=value} separated by {@code ;}, zone {@code *} for
     * everywhere, e.g. {@code old_town:ACCURACY.accuracyGateM=30}.
     */
    public static RuleOverrides parse(String text) {
        RuleOverrides o = new RuleOverrides();
        if (text == null || text.isBlank()) return o;
        for (String item : text.split(";")) {
            if (item.isBlank()) continue;
            int colon = item.indexOf(':'), dot = item.indexOf('.', colon), eq = item.indexOf('=', dot);
            if (colon < 1 || dot < 0 || eq < 0) throw new IllegalArgumentException("expected zone:RULE.parameter=value, got " + item);
            o.set(item.substring(colon + 1, dot).trim(), item.substring(dot + 1, eq).trim(), item.substring(0, colon).trim(),
                    Double.parseDouble(item.substring(eq + 1).trim()));
        }
        return o;
    }

    private static Detector.Rules with(Detector.Rules base, Map<String, Double> values) {
        RecordComponent[] parts = Detector.Rules.class.getRecordComponents();
        Object[] args = new Object[parts.length];
        Class<?>[] types = new Class<?>[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                types[i] = parts[i].getType();
                Double v = values.get(parts[i].getName());
                Object current = parts[i].getAccessor().invoke(base);
                args[i] = v == null ? current
                        : types[i] == long.class ? (Object) Math.round(v)
                        : types[i] == int.class ? (Object) (int) Math.round(v)
                        : (Object) v;
            }
            return Detector.Rules.class.getDeclaredConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
