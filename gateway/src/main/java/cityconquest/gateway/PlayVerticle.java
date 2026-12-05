package cityconquest.gateway;

import java.util.function.BooleanSupplier;

import io.vertx.core.Future;
import io.vertx.core.VerticleBase;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.HttpServerOptions;
import io.vertx.core.http.HttpServerRequest;

/**
 * One HTTP server on the gateway port; Vert.x spreads connections over the instances, one event loop each.
 * WS /play, {@code GET /health} and {@code GET /v1/connections/stats} (design §3.8).
 */
final class PlayVerticle extends VerticleBase {
    static final int MAX_FRAME_BYTES = 4096; // a position frame is about 200 bytes

    private final PlayConnection.Shared shared;
    private final BooleanSupplier ready;
    private final TokenBucket admission;
    private HttpServer server;

    PlayVerticle(PlayConnection.Shared shared, BooleanSupplier ready, TokenBucket admission) {
        this.shared = shared;
        this.ready = ready;
        this.admission = admission;
    }

    @Override
    public Future<?> start() {
        server = vertx.createHttpServer(new HttpServerOptions()
                        // a small kernel buffer too, so a stalled phone fills it soon and its WriteQueue conflates
                        .setSendBufferSize(shared.settings().writeQueueBytes())
                        .setMaxWebSocketFrameSize(MAX_FRAME_BYTES)
                        .setMaxWebSocketMessageSize(MAX_FRAME_BYTES))
                .webSocketHandshakeHandler(h -> {
                    if (!"/play".equals(h.path())) {
                        h.reject(404);
                    } else if (!admission.tryTake()) {
                        // admission control (H7): over 200 new sockets a second, the client backs off and retries
                        shared.metrics().admissionRejected.incrementAndGet();
                        h.reject(503);
                    } else {
                        h.accept();
                    }
                })
                .webSocketHandler(ws -> new PlayConnection(ws, vertx.getOrCreateContext(), shared))
                .requestHandler(this::http);
        return server.listen(shared.settings().port());
    }

    private void http(HttpServerRequest req) {
        if (req.path().equals("/health") && !ready.getAsBoolean()) {
            // the fan-out has not reached the end of its topics yet: phones would miss hex updates
            req.response().setStatusCode(503).putHeader("content-type", "application/json").end("{\"status\":\"STARTING\"}");
            return;
        }
        String body = switch (req.path()) {
            case "/health" -> "{\"status\":\"UP\"}";
            case "/v1/connections/stats" -> shared.metrics().json();
            default -> null;
        };
        if (body == null) {
            req.response().setStatusCode(404).putHeader("content-type", "application/json").end("{\"error\":\"not found\"}");
        } else {
            req.response().putHeader("content-type", "application/json").end(body);
        }
    }

    @Override
    public Future<?> stop() {
        return server == null ? Future.succeededFuture() : server.close();
    }
}
