package cityconquest.gateway;

/**
 * What the gateway keeps per player across connections: the last deviceSeq it took (the resume point), the cell after
 * hysteresis, the last position for {@code distanceM}, the team from the ledger and the socket that holds the player.
 * Connections of one player can sit on different event loops, so every method locks.
 */
public final class PlayerState {
    /** The result of taking a position: the cells, the distance from the last position, the team. */
    public record Accepted(String h3, String rawH3, Double distanceM, String team, Long sanctionVersion) {}

    private final Hysteresis hysteresis;
    private final Geo geo;
    private long lastDeviceSeq;
    private boolean seen;
    private double lastLat, lastLon;
    private Membership membership;
    private Object holder;

    PlayerState(Hysteresis hysteresis, Geo geo) {
        this.hysteresis = hysteresis;
        this.geo = geo;
    }

    /**
     * Hello: the connection becomes the player's, and the resume point is the later of the gateway's and the client's
     * (a restarted gateway learns it from the client). Returns the connection it replaced, or null.
     */
    public synchronized Object claim(Object connection, long clientLastDeviceSeq) {
        Object previous = holder;
        holder = connection;
        lastDeviceSeq = Math.max(lastDeviceSeq, clientLastDeviceSeq);
        return previous == connection ? null : previous;
    }

    public synchronized void release(Object connection) {
        if (holder == connection) holder = null;
    }

    public synchronized boolean holds(Object connection) {
        return holder == connection;
    }

    /** The socket that holds the player now, or null. */
    public synchronized Object holder() {
        return holder;
    }

    /** PlayerJoined: the team, from the ledger's event rather than the lookup. */
    public synchronized void joined(String team) {
        if (team == null) return;
        membership = new Membership(team, membership == null ? 0 : membership.sanctionVersion());
    }

    /** PlayerSanctioned: a newer sanction version replaces the known one. */
    public synchronized void sanctioned(long sanctionVersion) {
        if (membership == null) membership = new Membership(null, sanctionVersion);
        else if (sanctionVersion > membership.sanctionVersion()) membership = new Membership(membership.team(), sanctionVersion);
    }

    public synchronized long lastDeviceSeq() {
        return lastDeviceSeq;
    }

    public synchronized Membership membership() {
        return membership;
    }

    /** The ledger lookup: fills what the events have not told yet, never lowers a sanction version. */
    public synchronized void membership(Membership m) {
        if (m == null) return;
        if (membership == null) membership = m;
        else membership = new Membership(membership.team() != null ? membership.team() : m.team(),
                Math.max(membership.sanctionVersion(), m.sanctionVersion()));
    }

    /** Takes a position, or returns null when its deviceSeq is not newer than the last one (a replay, H5). */
    public synchronized Accepted accept(PlayFrames.Position p) {
        // before the first position only a resume point above 0 counts, so a fresh player may start at deviceSeq 0
        if ((seen || lastDeviceSeq > 0) && p.deviceSeq() <= lastDeviceSeq) return null;
        String raw = geo.cell(p.lat(), p.lon());
        String cell = hysteresis.update(raw, p.lat(), p.lon());
        Double distance = seen ? Geo.metres(lastLat, lastLon, p.lat(), p.lon()) : null;
        seen = true;
        lastDeviceSeq = p.deviceSeq();
        lastLat = p.lat();
        lastLon = p.lon();
        Membership m = membership;
        return new Accepted(cell, raw, distance, m == null ? null : m.team(), m == null ? null : m.sanctionVersion());
    }
}
