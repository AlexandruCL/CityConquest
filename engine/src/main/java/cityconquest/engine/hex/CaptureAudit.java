package cityconquest.engine.hex;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The ledger's answers to captures, read from game.events.v1, and the double-capture count of the design's headline
 * test (§3.6: "captures accepted / rejected / reverted, double_capture_total = 0").
 *
 * <p>A double capture is a {@code HexCaptured} that gives a hex an owner version another capture already gave it, or
 * a capture ID the ledger already accepted for another owner version: one completion counted twice, or two owner
 * changes for one version. The same event delivered again (same capture, same version) counts once. The engine reads
 * game.events.v1 from the start on every boot, so the counts cover the topic's retention (30 days) and are the same
 * after a restart. Not thread-safe: the {@link HexManager} owns it.
 */
public final class CaptureAudit {
    public enum Kind { ACCEPTED, DOUBLE, REDELIVERED }

    /** {@code h3:ownerVersion} → the capture that gave it. */
    private final Map<String, String> byVersion = new HashMap<>();
    /** capture ID → {@code h3:ownerVersion}. */
    private final Map<String, String> byCapture = new HashMap<>();
    private final Set<String> rejected = new HashSet<>();
    private final Set<String> reverted = new HashSet<>();
    private long accepted;
    private long doubles;

    public Kind captured(String h3, long ownerVersion, String captureId) {
        String version = h3 + ":" + ownerVersion;
        String seenCapture = byVersion.get(version);
        String seenVersion = byCapture.get(captureId);
        if (captureId.equals(seenCapture) && version.equals(seenVersion)) return Kind.REDELIVERED;
        byVersion.putIfAbsent(version, captureId);
        byCapture.putIfAbsent(captureId, version);
        accepted++;
        if (seenCapture != null || seenVersion != null) {
            doubles++;
            return Kind.DOUBLE;
        }
        return Kind.ACCEPTED;
    }

    /** Returns false for a rejection of this capture seen before. */
    public boolean rejected(String captureId) {
        return rejected.add(captureId);
    }

    /** Returns false for a revert of this capture seen before; a revert without a capture ID always counts. */
    public boolean reverted(String captureId) {
        return captureId == null || reverted.add(captureId);
    }

    public long accepted() {
        return accepted;
    }

    public long rejectedCount() {
        return rejected.size();
    }

    public long doubles() {
        return doubles;
    }
}
