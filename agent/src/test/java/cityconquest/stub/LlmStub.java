package cityconquest.stub;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;

/** An OpenAI-compatible chat completions endpoint on the JDK HttpServer; every request gets the current status, delay and reply. */
public class LlmStub implements AutoCloseable {

    public static final String DIAGNOSIS = """
            {"pattern":"TELEPORT_MOCK","verdict":"UNCLEAR","action":"NONE","level":null,"evidenceIds":[],"needMovementFor":[],"rationale":"stub"}""";

    public final AtomicInteger hits = new AtomicInteger();
    public final List<String> bodies = new CopyOnWriteArrayList<>();
    public volatile int status = 200;
    public volatile long delayMs = 0;
    /** The assistant message content of a 200 reply. */
    public volatile String content = DIAGNOSIS;

    private final HttpServer server;

    public LlmStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", ex -> {
            hits.incrementAndGet();
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                if (delayMs > 0) Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String body = status == 200 ? completion(content) : "{\"error\":{\"message\":\"stub " + status + "\"}}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            try {
                ex.sendResponseHeaders(status, bytes.length);
                ex.getResponseBody().write(bytes);
            } catch (IOException ignored) {
                // the client gave up (timeout)
            } finally {
                ex.close();
            }
        });
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String completion(String content) {
        String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
        return "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"stub\",\"choices\":[{\"index\":0,"
                + "\"message\":{\"role\":\"assistant\",\"content\":\"" + escaped + "\"},\"finish_reason\":\"stop\"}],"
                + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
