package cityconquest.ledger.housekeeping;

import java.time.Instant;

import cityconquest.ledger.hex.HexService;
import cityconquest.ledger.trace.Traceparent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The minute job: expire old proposals, reset expired hex weights. No leader lock; each step takes its rows with
 * FOR UPDATE SKIP LOCKED. The schedule is in {@link HousekeepingSchedule}; tests call the steps or {@link #tick} directly.
 */
@Component
public class HousekeepingJob {
    private static final Logger log = LoggerFactory.getLogger(HousekeepingJob.class);

    private final ProposalExpiry expiry;
    private final HexService hexes;

    HousekeepingJob(ProposalExpiry expiry, HexService hexes) {
        this.expiry = expiry;
        this.hexes = hexes;
    }

    /** Runs both steps under one new traceparent. A step that fails is logged and does not stop the other. */
    public void tick(Instant now) {
        Traceparent.set(null);
        try {
            try {
                expiry.expire(now);
            } catch (RuntimeException e) {
                log.warn("proposal expiry failed", e);
            }
            try {
                hexes.resetExpiredWeights(now);
            } catch (RuntimeException e) {
                log.warn("weight reset failed", e);
            }
        } finally {
            Traceparent.clear();
        }
    }
}
