package cityconquest.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * H7 (design §3.6): kill the gateway with 2,000 connected bots → all reconnected within 15 s, no CPU saturation.
 * The clients back off as the app should: a try after 1 to min(30, 2 + n/2) s, uniformly (the n-th failure in a row).
 * The new gateway admits 200 sockets a second (burst 400) and answers the rest 503 at the handshake.
 */
class ReconnectStormIT {
    static final int BOTS = 2_000;

    static GatewaySettings settings;
    static URI play;
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final ScheduledExecutorService TIMERS = Executors.newScheduledThreadPool(4);
    static final AtomicInteger welcomed = new AtomicInteger();
    static final AtomicInteger refused = new AtomicInteger();
    static volatile boolean stopping;

    @BeforeAll
    static void start() throws Exception {
        int port = TestKafka.freePort();
        settings = new GatewaySettings(port, TestKafka.bootstrap(), "", 1, 5, new Hysteresis.Settings(15, 2), false,
                2, 1, 32768, GatewaySettings.Auth.DEV, 200);
        play = URI.create("ws://127.0.0.1:" + port + "/play");
    }

    @AfterAll
    static void stop() {
        stopping = true;
        TIMERS.shutdownNow();
        HTTP.shutdownNow();
    }

    static GatewayMain.Gateway gateway() throws Exception {
        return GatewayMain.start(settings, (id, bearer) -> CompletableFuture.completedFuture(null),
                token -> { throw new IllegalStateException(); });
    }

    /** A bot that says hello, and reconnects with jittered backoff whenever its socket goes. */
    static final class Bot {
        final String id;
        int failures;

        Bot(String id) {
            this.id = id;
        }

        void connect() {
            if (stopping) return;
            Attempt a = new Attempt();
            HTTP.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).buildAsync(play, a).whenComplete((ws, e) -> {
                if (e != null) {
                    refused.incrementAndGet(); // gateway down, or 503 from admission control
                    a.end();
                } else {
                    ws.sendText("{\"type\":\"hello\",\"playerId\":\"" + id + "\",\"lastDeviceSeq\":0}", true);
                }
            });
        }

        synchronized void retry() {
            double capS = Math.min(30, 2 + (failures++) / 2.0);
            long delayMs = Math.round(1000 * ThreadLocalRandom.current().nextDouble(1, capS));
            TIMERS.schedule(this::connect, delayMs, TimeUnit.MILLISECONDS);
        }

        /** One socket: ends once, however it ends. */
        final class Attempt implements WebSocket.Listener {
            final AtomicBoolean ended = new AtomicBoolean();
            volatile boolean welcome;

            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                if (!welcome && data.toString().contains("\"welcome\"")) {
                    welcome = true;
                    synchronized (Bot.this) {
                        failures = 0;
                    }
                    welcomed.incrementAndGet();
                }
                ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket ws, int status, String reason) {
                end();
                return null;
            }

            @Override
            public void onError(WebSocket ws, Throwable error) {
                end();
            }

            void end() {
                if (!ended.compareAndSet(false, true)) return;
                if (welcome) welcomed.decrementAndGet();
                retry();
            }
        }
    }

    @Test
    void allBotsAreBackWithin15SecondsOfAGatewayRestart() throws Exception {
        GatewayMain.Gateway first = gateway();
        List<Bot> bots = new ArrayList<>();
        for (int i = 0; i < BOTS; i++) bots.add(new Bot("storm_" + i));
        // the first connect is a storm too: spread over a second, the rest wait for admission
        for (Bot b : bots) TIMERS.schedule(b::connect, ThreadLocalRandom.current().nextLong(1000), TimeUnit.MILLISECONDS);
        await("all bots on the first gateway", Duration.ofSeconds(40), () -> welcomed.get() == BOTS);
        assertThat(first.metrics().admissionRejected.get()).as("the first storm met admission control").isPositive();

        long killed = System.nanoTime();
        first.close();
        GatewayMain.Gateway second = gateway();
        try {
            // event-loop lag on the new gateway while the storm hits it: a 50 ms timer that fires late is a saturated loop
            AtomicLong worstLagMs = new AtomicLong();
            long[] expected = {System.nanoTime() + 50_000_000L};
            long timer = second.vertx().setPeriodic(50, t -> {
                long now = System.nanoTime();
                worstLagMs.accumulateAndGet((now - expected[0]) / 1_000_000, Math::max);
                expected[0] = now + 50_000_000L;
            });
            await("all bots on the second gateway", Duration.ofSeconds(30), () -> welcomed.get() == BOTS);
            Duration back = Duration.ofNanos(System.nanoTime() - killed);
            second.vertx().cancelTimer(timer);
            System.err.printf("H7: %d bots back in %d ms after the kill; %d refused; %d rejected by admission; worst event-loop lag %d ms%n",
                    BOTS, back.toMillis(), refused.get(), second.metrics().admissionRejected.get(), worstLagMs.get());

            assertThat(back).as("time from the kill until every bot had its welcome again").isLessThan(Duration.ofSeconds(15));
            assertThat(second.metrics().hellos.get()).isGreaterThanOrEqualTo(BOTS);
            assertThat(second.metrics().admissionRejected.get()).as("admission control held the storm back").isPositive();
            assertThat(worstLagMs.get()).as("worst event-loop lag in ms").isLessThan(500);
        } finally {
            stopping = true;
            second.close();
        }
    }

    static void await(String what, Duration within, java.util.function.BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + within.toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("timed out waiting for " + what + " (" + welcomed.get() + " of " + BOTS + ")");
            Thread.sleep(20);
        }
    }
}
