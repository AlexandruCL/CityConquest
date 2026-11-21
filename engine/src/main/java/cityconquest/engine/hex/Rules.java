package cityconquest.engine.hex;

import com.typesafe.config.Config;

/**
 * Tug-of-war v1 parameters. The design fixes the 1 s tick and the 20 km/h speed lock; the capture speed is not in
 * the design and is set here.
 *
 * @param stepPerPlayer       progress points per tick for each player of presence advantage
 * @param maxStep             cap on the points one tick can move
 * @param decayStep           points every non-owner team loses per tick while the hex is empty
 * @param presenceTtlTicks    ticks after a player's last position before they stop counting
 * @param pendingTimeoutTicks ticks to wait for the ledger's answer before the same command is sent again
 * @param speedLockKmh        a position faster than this does not count ("no captures while moving faster than 20 km/h")
 */
public record Rules(int stepPerPlayer, int maxStep, int decayStep, int presenceTtlTicks, int pendingTimeoutTicks,
                    double speedLockKmh) {

    public static final double DESIGN_SPEED_LOCK_KMH = 20;

    public Rules {
        if (stepPerPlayer < 1 || maxStep < stepPerPlayer || decayStep < 0 || presenceTtlTicks < 1 || pendingTimeoutTicks < 1
                || speedLockKmh <= 0) {
            throw new IllegalArgumentException("invalid rules " + this);
        }
    }

    public Rules(int stepPerPlayer, int maxStep, int decayStep, int presenceTtlTicks, int pendingTimeoutTicks) {
        this(stepPerPlayer, maxStep, decayStep, presenceTtlTicks, pendingTimeoutTicks, DESIGN_SPEED_LOCK_KMH);
    }

    public static Rules from(Config c) {
        return new Rules(c.getInt("step-per-player"), c.getInt("max-step"), c.getInt("decay-step"),
                c.getInt("presence-ttl-ticks"), c.getInt("pending-timeout-ticks"), c.getDouble("speed-lock-kmh"));
    }
}
