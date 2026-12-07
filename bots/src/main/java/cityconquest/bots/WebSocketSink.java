package cityconquest.bots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * One JDK WebSocket per bot on {@code /play}: hello, wait for welcome, then position frames. The team comes from the
 * gateway (the /play frames carry none). The handshake carries a {@code traceparent} (one trace per connection), which
 * the gateway continues on each ping. Counts the hexProgress frames the server sends back. A connection the server
 * refuses (the gateway's admission answers 503) or closes fails {@link #open} or the next send; the bot then
 * reconnects ({@link Reconnect}).
 */
public final class WebSocketSink implements PositionSink {
    private final URI url;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final SwarmStats stats;

    public WebSocketSink(URI url, SwarmStats stats) {
        this.url = url;
        this.stats = stats;
    }

    @Override
    public Link open(String playerId, String team) throws Exception {
        CompletableFuture<Void> welcome = new CompletableFuture<>();
        Listener listener = new Listener(welcome);
        WebSocket ws = http.newWebSocketBuilder().header(Trace.HEADER, Trace.start())
                .buildAsync(url, listener).get(10, TimeUnit.SECONDS);
        try {
            ws.sendText(Frames.hello(playerId), true).get(5, TimeUnit.SECONDS);
            welcome.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            ws.abort();
            throw e;
        }
        return new Link() {
            @Override
            public void send(Frames.Fix fix) throws Exception {
                sendRaw(Frames.position(fix));
            }

            @Override
            public void sendRaw(String text) throws Exception {
                if (listener.closed) throw new java.io.IOException("closed by the server");
                ws.sendText(text, true).get(5, TimeUnit.SECONDS);
            }

            @Override
            public void close() {
                if (listener.closed) {
                    ws.abort();
                    return;
                }
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye").orTimeout(2, TimeUnit.SECONDS).exceptionally(e -> null).join();
            }
        };
    }

    @Override
    public void close() {
        http.close();
    }

    private final class Listener implements WebSocket.Listener {
        private final CompletableFuture<Void> welcome;
        private final StringBuilder partial = new StringBuilder();
        volatile boolean closed;

        Listener(CompletableFuture<Void> welcome) {
            this.welcome = welcome;
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                String frame = partial.toString();
                partial.setLength(0);
                stats.framesReceived.incrementAndGet();
                String type = Frames.type(frame);
                if ("welcome".equals(type)) welcome.complete(null);
                else if ("hexProgress".equals(type)) stats.hexProgressReceived.incrementAndGet();
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            closed = true;
            welcome.completeExceptionally(new java.io.IOException("closed " + statusCode + " " + reason));
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            closed = true;
            welcome.completeExceptionally(error);
        }
    }
}
