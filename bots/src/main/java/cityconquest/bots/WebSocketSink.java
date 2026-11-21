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
 * gateway (the /play frames carry none). Counts the hexProgress frames the server sends back.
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
        WebSocket ws = http.newWebSocketBuilder().buildAsync(url, new Listener(welcome)).get(10, TimeUnit.SECONDS);
        ws.sendText(Frames.hello(playerId), true).get(5, TimeUnit.SECONDS);
        welcome.get(5, TimeUnit.SECONDS);
        return new Link() {
            @Override
            public void send(Frames.Fix fix) throws Exception {
                ws.sendText(Frames.position(fix), true).get(5, TimeUnit.SECONDS);
            }

            @Override
            public void close() {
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
        public void onError(WebSocket ws, Throwable error) {
            welcome.completeExceptionally(error);
        }
    }
}
