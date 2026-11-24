package cityconquest.gateway;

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
    private HttpServer server;

    PlayVerticle(PlayConnection.Shared shared) {
        this.shared = shared;
    }

    @Override
    public Future<?> start() {
        server = vertx.createHttpServer(new HttpServerOptions()
                        .setMaxWebSocketFrameSize(MAX_FRAME_BYTES)
                        .setMaxWebSocketMessageSize(MAX_FRAME_BYTES))
                .webSocketHandshakeHandler(h -> {
                    if ("/play".equals(h.path())) h.accept();
                    else h.reject(404);
                })
                .webSocketHandler(ws -> new PlayConnection(ws, vertx.getOrCreateContext(), shared))
                .requestHandler(this::http);
        return server.listen(shared.settings().port());
    }

    private void http(HttpServerRequest req) {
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
