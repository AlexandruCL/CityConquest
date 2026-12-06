package cityconquest.gateway;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.vertx.core.Context;
import io.vertx.core.http.ServerWebSocket;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import tools.jackson.databind.node.ObjectNode;

/**
 * One socket on WS /play, always on its own event loop. Under {@code AUTH=oidc} the handshake's token is checked
 * first. The first frame must be {@code hello}; the gateway looks the player up in the ledger, answers {@code welcome}
 * with the resume point, then takes positions: rate limit, replay guard on deviceSeq, H3 cell with hysteresis,
 * presence.pings.v1. A frame it cannot read goes to presence.pings.dlt and the socket stays open, except before hello,
 * where the socket is closed.
 * <p>
 * Out: the fan-out {@link #push}es frames into a {@link WriteQueue} that keeps the latest per hex; the event loop
 * drains it while Vert.x's write queue has room, and waits for its drain handler when it has none (design H8).
 */
final class PlayConnection {
    /** What every connection shares. */
    record Shared(GatewaySettings settings, PlayFrames frames, Geo geo, Players players, Subscriptions<PlayConnection> subscriptions,
                  PingPublisher publisher, Membership.Lookup lookup, TokenVerifier tokens, GatewayMetrics metrics,
                  Clock clock) {}

    static final short POLICY_VIOLATION = 1008;
    static final short REPLACED = 4000; // the player opened a newer socket

    private enum Phase { AUTHENTICATING, AWAIT_HELLO, WELCOMING, OPEN }

    private static final Logger log = LoggerFactory.getLogger(PlayConnection.class);

    private final ServerWebSocket ws;
    private final Context context;
    private final Shared shared;
    private final TokenBucket bucket;
    private final WriteQueue out = new WriteQueue();
    private final AtomicBoolean drainScheduled = new AtomicBoolean();
    private Phase phase = Phase.AWAIT_HELLO;
    private String token;   // the bearer the ledger accepts for this player
    private String subject; // AUTH=oidc: the player the token names
    private String playerId;
    private String sessionId;
    private PlayerState player;
    private volatile String cell; // read by the fan-out threads for CAPTURE_REVERTED
    private volatile boolean closed;
    // the socket's trace (design §3.13): the handshake's traceparent if the client sent one, else a new one
    private final String trace;

    PlayConnection(ServerWebSocket ws, Context context, Shared shared) {
        this.ws = ws;
        this.context = context;
        this.shared = shared;
        this.bucket = new TokenBucket(shared.settings().ratePerSecond(), shared.settings().rateBurst(), System::nanoTime);
        this.trace = Trace.child(ws.headers().get(Trace.HEADER));
        shared.metrics().connections.incrementAndGet();
        ws.setWriteQueueMaxSize(shared.settings().writeQueueBytes());
        ws.textMessageHandler(this::onText);
        ws.binaryMessageHandler(b -> refuse(b.toString(), "binary frame"));
        ws.closeHandler(v -> onClose());
        if (shared.settings().auth().oidc()) authenticate();
    }

    /** The token from {@code Authorization: Bearer} or, for clients that cannot set headers, {@code ?access_token=}. */
    private void authenticate() {
        String header = ws.headers().get("Authorization");
        String query = ws.query() == null ? null : queryParam(ws.query(), "access_token");
        String t = header != null && header.regionMatches(true, 0, "Bearer ", 0, 7) ? header.substring(7).trim() : query;
        if (t == null || t.isBlank()) {
            ws.close(POLICY_VIOLATION, "missing access token");
            return;
        }
        phase = Phase.AUTHENTICATING;
        context.owner().executeBlocking(() -> shared.tokens().subject(t)).onComplete(r -> {
            if (r.failed()) {
                withTrace(() -> log.debug("token refused: {}", r.cause().toString()));
                if (!ws.isClosed()) ws.close(POLICY_VIOLATION, "invalid access token");
                return;
            }
            token = t;
            subject = r.result();
            phase = Phase.AWAIT_HELLO;
        });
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
            case AUTHENTICATING, WELCOMING -> shared.metrics().beforeWelcome.incrementAndGet();
            case AWAIT_HELLO -> {
                if (type.equals("hello")) hello(text, frame);
                else refuse(text, "first frame must be hello, got " + type);
            }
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
        if (subject != null && !subject.equals(hello.playerId())) {
            refuse(text, "hello: playerId does not match the access token");
            return;
        }
        phase = Phase.WELCOMING;
        playerId = hello.playerId();
        if (token == null) token = "dev-" + playerId;
        sessionId = playerId + "-" + UUID.randomUUID().toString().substring(0, 8);
        player = shared.players().of(playerId);
        shared.metrics().hellos.incrementAndGet();
        if (player.claim(this, hello.lastDeviceSeq()) instanceof PlayConnection previous) {
            shared.metrics().replaced.incrementAndGet();
            previous.replaced();
        }
        Membership known = player.membership();
        if (known != null && known.team() != null) {
            welcome();
            return;
        }
        shared.lookup().find(playerId, token).whenComplete((m, e) -> context.runOnContext(v -> {
            player.membership(m);
            if (m == null) withTrace(() -> log.debug("no team for {} in the ledger", playerId));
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
        if (!a.h3().equals(cell)) {
            if (cell != null) shared.metrics().cellChanges.incrementAndGet();
            shared.subscriptions().move(this, cell, a.h3());
            cell = a.h3();
        }
        shared.publisher().ping(playerId, shared.frames().ping(new PlayFrames.Ping(playerId, sessionId, a.h3(),
                a.rawH3(), a.distanceM(), a.team(), a.sanctionVersion(), shared.clock().instant(), p)), Trace.child(trace));
        if (shared.settings().stubEcho()) push("stub:" + a.h3(), shared.frames().stubHexProgress(a.h3(), a.team()));
    }

    /** From any thread: queue a frame under {@code key}, replacing a waiting one with the same key. */
    void push(String key, String frame) {
        if (closed) return;
        if (out.offer(key, frame)) shared.metrics().conflated.incrementAndGet();
        if (drainScheduled.compareAndSet(false, true)) context.runOnContext(v -> drain());
    }

    /** On the event loop: write while Vert.x's queue has room, then wait for its drain handler. */
    private void drain() {
        drainScheduled.set(false);
        if (ws.isClosed()) {
            out.clear();
            return;
        }
        shared.metrics().pending(out.size());
        while (!ws.writeQueueFull()) {
            String frame = out.poll();
            if (frame == null) return;
            ws.writeTextMessage(frame);
            shared.metrics().framesOut.incrementAndGet();
        }
        if (out.size() > 0 && drainScheduled.compareAndSet(false, true)) {
            shared.metrics().slowWaits.incrementAndGet();
            ws.drainHandler(v -> {
                ws.drainHandler(null);
                drain();
            });
        }
    }

    private void refuse(String text, String reason) {
        shared.publisher().deadLetter(playerId, text.length() > 8192 ? text.substring(0, 8192) : text, reason);
        if ((phase == Phase.AWAIT_HELLO || phase == Phase.AUTHENTICATING) && !ws.isClosed()) {
            ws.close(POLICY_VIOLATION, reason);
        }
    }

    /** A newer socket of the same player said hello; called from that socket's event loop. */
    private void replaced() {
        context.runOnContext(v -> {
            if (!ws.isClosed()) ws.close(REPLACED, "replaced by a newer connection");
        });
    }

    private void onClose() {
        closed = true;
        out.clear();
        shared.metrics().connections.decrementAndGet();
        shared.subscriptions().leave(this, cell);
        if (player != null) player.release(this);
    }

    /** Logs with the socket's traceparent and player in the MDC, so the JSON log lines carry them. */
    private void withTrace(Runnable logging) {
        MDC.put(Trace.HEADER, trace);
        if (playerId != null) MDC.put("playerId", playerId);
        try {
            logging.run();
        } finally {
            MDC.remove(Trace.HEADER);
            MDC.remove("playerId");
        }
    }

    private static String queryParam(String query, String name) {
        for (String kv : query.split("&")) {
            int eq = kv.indexOf('=');
            if (eq > 0 && kv.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(kv.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    /** The socket's cell after hysteresis, or null before its first position. */
    String cell() {
        return cell;
    }
}
