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
    public record Gateway(Vertx vertx, PingPublisher publisher, GatewayMetrics metrics) implements AutoCloseable {
        @Override
        public void close() {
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
        return start(settings, settings.ledgerUrl().isBlank() ? Membership.Lookup.NONE
                : Membership.ledger(URI.create(settings.ledgerUrl())));
    }

    public static Gateway start(GatewaySettings settings, Membership.Lookup lookup) throws Exception {
        Geo geo = new Geo(H3Core.newInstance());
        GatewayMetrics metrics = new GatewayMetrics();
        PingPublisher publisher = new PingPublisher(settings.kafkaBootstrap(), metrics);
        var shared = new PlayConnection.Shared(settings, new PlayFrames(), new Players(settings.hysteresis(), geo),
                publisher, lookup, metrics, Clock.systemUTC());
        Vertx vertx = Vertx.vertx();
        try {
            vertx.deployVerticle(() -> new PlayVerticle(shared), new DeploymentOptions().setInstances(settings.instances()))
                    .toCompletionStage().toCompletableFuture().get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            vertx.close();
            publisher.close();
            throw e;
        }
        log.info("presence-gateway on {} ({} event loops), Kafka {}, ledger {}, stub echo {}", settings.port(),
                settings.instances(), settings.kafkaBootstrap(),
                settings.ledgerUrl().isBlank() ? "none" : settings.ledgerUrl(), settings.stubEcho());
        return new Gateway(vertx, publisher, metrics);
    }
}
