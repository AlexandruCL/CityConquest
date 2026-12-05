package cityconquest.gateway;

import java.net.URI;
import java.time.Clock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.uber.h3core.H3Core;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Vertx;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** presence-gateway: phones and bots on WS /play, positions out on presence.pings.v1 (design §3.2, §3.12). */
public final class GatewayMain {
    private static final Logger log = LoggerFactory.getLogger(GatewayMain.class);

    /** A running gateway. */
    public record Gateway(Vertx vertx, PingPublisher publisher, FanOut fanOut, GatewayMetrics metrics) implements AutoCloseable {
        public boolean ready() {
            return fanOut.ready();
        }

        @Override
        public void close() {
            fanOut.close();
            try {
                vertx.close().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.warn("vertx close: {}", e.toString());
            }
            publisher.close();
        }
    }

    private GatewayMain() {}

    public static void main(String[] args) throws Exception {
        GatewaySettings settings = GatewaySettings.fromEnv(System.getenv());
        Gateway gateway = start(settings);
        CountDownLatch done = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            gateway.close();
            done.countDown();
        }));
        done.await();
    }

    public static Gateway start(GatewaySettings settings) throws Exception {
        TokenVerifier tokens = settings.auth().oidc()
                ? TokenVerifier.oidc(settings.auth().issuer(), settings.auth().jwkSetUri())
                : token -> { throw new IllegalStateException("AUTH=dev checks no token"); };
        return start(settings, settings.ledgerUrl().isBlank() ? Membership.Lookup.NONE
                : Membership.ledger(URI.create(settings.ledgerUrl())), tokens);
    }

    public static Gateway start(GatewaySettings settings, Membership.Lookup lookup, TokenVerifier tokens) throws Exception {
        Geo geo = new Geo(H3Core.newInstance());
        GatewayMetrics metrics = new GatewayMetrics();
        PingPublisher publisher = new PingPublisher(settings.kafkaBootstrap(), metrics);
        var shared = new PlayConnection.Shared(settings, new PlayFrames(), geo, new Players(settings.hysteresis(), geo),
                new Subscriptions<>(geo, settings.fanoutRing()), publisher, lookup, tokens, metrics, Clock.systemUTC());
        FanOut fanOut = new FanOut(settings.kafkaBootstrap(), shared);
        fanOut.start();
        Vertx vertx = Vertx.vertx();
        try {
            // one bucket for all event loops: 200 connects a second for the whole gateway, two seconds' worth at once
            TokenBucket admission = TokenBucket.shared(settings.admissionPerSecond(), Math.max(1, 2 * settings.admissionPerSecond()));
            vertx.deployVerticle(() -> new PlayVerticle(shared, fanOut::ready, admission),
                            new DeploymentOptions().setInstances(settings.instances()))
                    .toCompletionStage().toCompletableFuture().get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            vertx.close();
            fanOut.close();
            publisher.close();
            throw e;
        }
        log.info("presence-gateway on {} ({} event loops), Kafka {}, ledger {}, AUTH={}, stub echo {}", settings.port(),
                settings.instances(), settings.kafkaBootstrap(),
                settings.ledgerUrl().isBlank() ? "none" : settings.ledgerUrl(), settings.auth().mode(), settings.stubEcho());
        return new Gateway(vertx, publisher, fanOut, metrics);
    }
}
