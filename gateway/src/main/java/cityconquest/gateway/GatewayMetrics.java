package cityconquest.gateway;

import java.util.concurrent.atomic.AtomicLong;

/** Counters for {@code GET /v1/connections/stats}. */
public final class GatewayMetrics {
    public final AtomicLong connections = new AtomicLong();
    public final AtomicLong hellos = new AtomicLong();
    public final AtomicLong replaced = new AtomicLong();
    public final AtomicLong frames = new AtomicLong();
    public final AtomicLong published = new AtomicLong();
    public final AtomicLong publishFailures = new AtomicLong();
    public final AtomicLong deadLettered = new AtomicLong();
    public final AtomicLong rateLimited = new AtomicLong();
    public final AtomicLong replayed = new AtomicLong();
    public final AtomicLong beforeWelcome = new AtomicLong();
    public final AtomicLong cellChanges = new AtomicLong();

    String json() {
        return "{\"connections\":" + connections.get() + ",\"hellos\":" + hellos.get() + ",\"replaced\":" + replaced.get()
                + ",\"frames\":" + frames.get() + ",\"published\":" + published.get()
                + ",\"publishFailures\":" + publishFailures.get() + ",\"deadLettered\":" + deadLettered.get()
                + ",\"rateLimited\":" + rateLimited.get() + ",\"replayed\":" + replayed.get()
                + ",\"beforeWelcome\":" + beforeWelcome.get() + ",\"cellChanges\":" + cellChanges.get() + "}";
    }
}
