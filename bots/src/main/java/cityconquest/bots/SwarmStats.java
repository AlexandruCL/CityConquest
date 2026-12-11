package cityconquest.bots;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Counters shared by all bots, printed as one JSON line at the end of a run. */
public final class SwarmStats {
    public final AtomicLong joined = new AtomicLong();
    public final AtomicLong alreadyJoined = new AtomicLong();
    public final AtomicLong joinFailures = new AtomicLong();
    public final AtomicLong joinRetries = new AtomicLong();
    public final AtomicLong connected = new AtomicLong();
    public final AtomicLong connectFailures = new AtomicLong();
    public final AtomicLong positionsSent = new AtomicLong();
    public final AtomicLong sendFailures = new AtomicLong();
    public final AtomicLong framesReceived = new AtomicLong();
    public final AtomicLong hexProgressReceived = new AtomicLong();
    public final AtomicLong duplicatesSent = new AtomicLong();
    public final AtomicLong replayedSent = new AtomicLong();
    public final AtomicLong reconnects = new AtomicLong();
    public final AtomicLong poisonSent = new AtomicLong();
    public final AtomicLong cheaters = new AtomicLong();
    public final Set<String> cells = ConcurrentHashMap.newKeySet();

    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("joined", joined.get());
        m.put("alreadyJoined", alreadyJoined.get());
        m.put("joinFailures", joinFailures.get());
        m.put("joinRetries", joinRetries.get());
        m.put("connected", connected.get());
        m.put("connectFailures", connectFailures.get());
        m.put("positionsSent", positionsSent.get());
        m.put("sendFailures", sendFailures.get());
        m.put("framesReceived", framesReceived.get());
        m.put("hexProgressReceived", hexProgressReceived.get());
        m.put("duplicatesSent", duplicatesSent.get());
        m.put("replayedSent", replayedSent.get());
        m.put("reconnects", reconnects.get());
        m.put("poisonSent", poisonSent.get());
        m.put("cheaters", cheaters.get());
        m.put("distinctCells", cells.size());
        return m;
    }
}
