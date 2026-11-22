package cityconquest.gateway;

import java.time.Clock;
import java.util.UUID;

import io.vertx.core.Context;
import io.vertx.core.http.ServerWebSocket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * One socket on WS /play, always on its own event loop. The first frame must be {@code hello}; the gateway looks the
 * player up in the ledger, answers {@code welcome} with the resume point, then takes positions: rate limit, replay
 * guard on deviceSeq, H3 cell with hysteresis, presence.pings.v1. A frame it cannot read goes to presence.pings.dlt
 * and the socket stays open, except before hello, where the socket is closed.
 */
final class PlayConnection {
    /** What every connection shares. */
    record Shared(GatewaySettings settings, PlayFrames frames, Players players, PingPublisher publisher,
                  Membership.Lookup lookup, GatewayMetrics metrics, Clock clock) {}

    static final short POLICY_VIOLATION = 1008;
    static final short REPLACED = 4000; // the player opened a newer socket

    private enum Phase { AWAIT_HELLO, WELCOMING, OPEN }

    private static final Logger log = LoggerFactory.getLogger(PlayConnection.class);

    private final ServerWebSocket ws;
    private final Context context;
    private final Shared shared;
    private final TokenBucket bucket;
    private Phase phase = Phase.AWAIT_HELLO;
    private String playerId;
    private String sessionId;
    private PlayerState player;
    private String lastCell;

    PlayConnection(ServerWebSocket ws, Context context, Shared shared) {
        this.ws = ws;
        this.context = context;
        this.shared = shared;
        this.bucket = new TokenBucket(shared.settings().ratePerSecond(), shared.settings().rateBurst(), System::nanoTime);
        shared.metrics().connections.incrementAndGet();
        ws.textMessageHandler(this::onText);
        ws.binaryMessageHandler(b -> refuse(b.toString(), "binary frame"));
        ws.closeHandler(v -> onClose());
    }

    private void onText(String text) {
        shared.metrics().frames.incrementAndGet();
        if (!bucket.tryTake()) {
            shared.metrics().rateLimited.incrementAndGet();
            return;
        }
        ObjectNode frame;
        try {
            frame = shared.frames().parse(text);
        } catch (PlayFrames.Malformed e) {
            refuse(text, e.getMessage());
            return;
        }
        String type = PlayFrames.type(frame);
        switch (phase) {
            case AWAIT_HELLO -> {
                if (type.equals("hello")) hello(text, frame);
                else refuse(text, "first frame must be hello, got " + type);
            }
            case WELCOMING -> shared.metrics().beforeWelcome.incrementAndGet();
            case OPEN -> {
                if (type.equals("position")) position(text, frame);
                else refuse(text, "unexpected frame type " + type);
            }
        }
    }

    private void hello(String text, ObjectNode frame) {
        PlayFrames.Hello hello;
        try {
            hello = shared.frames().hello(frame);
        } catch (PlayFrames.Malformed e) {
            refuse(text, e.getMessage());
            return;
        }
        phase = Phase.WELCOMING;
        playerId = hello.playerId();
        sessionId = playerId + "-" + UUID.randomUUID().toString().substring(0, 8);
        player = shared.players().of(playerId);
        shared.metrics().hellos.incrementAndGet();
        if (player.claim(this, hello.lastDeviceSeq()) instanceof PlayConnection previous) {
            shared.metrics().replaced.incrementAndGet();
            previous.replaced();
        }
        if (player.membership() != null) {
            welcome();
            return;
        }
        shared.lookup().find(playerId).whenComplete((m, e) -> context.runOnContext(v -> {
            player.membership(m);
            if (m == null) log.debug("no team for {} in the ledger", playerId);
            welcome();
        }));
    }

    private void welcome() {
        if (ws.isClosed()) return;
        phase = Phase.OPEN;
        ws.writeTextMessage(shared.frames().welcome(playerId, player.lastDeviceSeq(), sessionId));
    }

    private void position(String text, ObjectNode frame) {
        PlayFrames.Position p;
        try {
            p = shared.frames().position(frame);
        } catch (PlayFrames.Malformed e) {
            refuse(text, e.getMessage());
            return;
        }
        if (!player.holds(this)) return; // replaced, closing
        PlayerState.Accepted a = player.accept(p);
        if (a == null) {
            shared.metrics().replayed.incrementAndGet();
            return;
        }
        if (lastCell != null && !lastCell.equals(a.h3())) shared.metrics().cellChanges.incrementAndGet();
        lastCell = a.h3();
        shared.publisher().ping(playerId, shared.frames().ping(new PlayFrames.Ping(playerId, sessionId, a.h3(),
                a.rawH3(), a.distanceM(), a.team(), a.sanctionVersion(), shared.clock().instant(), p)));
        if (shared.settings().stubEcho() && !ws.writeQueueFull()) {
            ws.writeTextMessage(shared.frames().stubHexProgress(a.h3(), a.team()));
        }
    }

    private void refuse(String text, String reason) {
        shared.publisher().deadLetter(playerId, text.length() > 8192 ? text.substring(0, 8192) : text, reason);
        if (phase == Phase.AWAIT_HELLO && !ws.isClosed()) ws.close(POLICY_VIOLATION, reason);
    }

    /** A newer socket of the same player said hello; called from that socket's event loop. */
    private void replaced() {
        context.runOnContext(v -> {
            if (!ws.isClosed()) ws.close(REPLACED, "replaced by a newer connection");
        });
    }

    private void onClose() {
        shared.metrics().connections.decrementAndGet();
        if (player != null) player.release(this);
    }
}
