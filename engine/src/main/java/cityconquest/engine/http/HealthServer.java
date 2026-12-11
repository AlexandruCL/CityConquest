package cityconquest.engine.http;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.hex.HexActor;
import cityconquest.engine.kafka.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * The engine's HTTP API on the JDK HTTP server (design §3.8, contracts/openapi/engine.yaml): {@code /health},
 * {@code GET /v1/stats}, {@code GET /v1/hexes/{h3}/live} and {@code GET /metrics} (Prometheus text format, design
 * §3.13 profile {@code obs}).
 */
public final class HealthServer implements AutoCloseable {
    private static final Pattern LIVE = Pattern.compile("^/v1/hexes/([0-9a-f]{15})/live$");

    private final HttpServer server;

    public HealthServer(int port, BooleanSupplier ready, EngineMetrics metrics, Json json,
                        Function<String, Optional<HexActor.Live>> live) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/health", ex -> {
            if (!ex.getRequestURI().getPath().equals("/health")) {
                send(ex, 404, error(json, "not found"));
                return;
            }
            boolean up = ready.getAsBoolean();
            send(ex, up ? 200 : 503, json.write(Map.of("status", up ? "UP" : "DOWN")));
        });
        server.createContext("/v1/stats", ex -> send(ex, 200, json.write(metrics.snapshot())));
        server.createContext("/metrics", ex -> {
            if (!ex.getRequestURI().getPath().equals("/metrics")) send(ex, 404, error(json, "not found"));
            else send(ex, 200, metrics.prometheus(), "text/plain; version=0.0.4; charset=utf-8");
        });
        server.createContext("/v1/hexes/", ex -> {
            Matcher m = LIVE.matcher(ex.getRequestURI().getPath());
            if (!m.matches()) {
                send(ex, 404, error(json, "not found"));
                return;
            }
            Optional<HexActor.Live> hex = live.apply(m.group(1));
            if (hex.isPresent()) send(ex, 200, json.live(hex.get()));
            else send(ex, 404, error(json, "hex " + m.group(1) + " is not active"));
        });
        server.createContext("/", ex -> send(ex, 404, error(json, "not found")));
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void start() {
        server.start();
    }

    private static String error(Json json, String message) {
        return json.write(Map.of("error", message));
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, body, "application/json");
    }

    private static void send(HttpExchange ex, int status, String body, String contentType) throws IOException {
        if (!"GET".equals(ex.getRequestMethod())) {
            status = 405;
            body = "{\"error\":\"method not allowed\"}";
            contentType = "application/json";
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
