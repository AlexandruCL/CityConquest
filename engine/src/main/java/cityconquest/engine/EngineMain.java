package cityconquest.engine;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import cityconquest.engine.hex.HexManager;
import cityconquest.engine.hex.HexSnapshot;
import cityconquest.engine.http.HealthServer;
import cityconquest.engine.kafka.Json;
import cityconquest.engine.kafka.KafkaIngest;
import cityconquest.engine.kafka.KafkaOutbound;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import org.apache.pekko.Done;
import org.apache.pekko.actor.CoordinatedShutdown;
import org.apache.pekko.actor.typed.ActorSystem;
import org.apache.pekko.actor.typed.javadsl.AskPattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** zone-engine: presence.pings.v1, hex.owners.v1 and game.events.v1 in; hex.progress.v1 and game.commands.v1 out. */
public final class EngineMain {
    private static final Logger log = LoggerFactory.getLogger(EngineMain.class);

    private EngineMain() {}

    public static void main(String[] args) throws Exception {
        Config config = ConfigFactory.load();
        EngineSettings settings = EngineSettings.from(config);
        Engine engine = start(settings, config);
        log.info("zone-engine up: kafka {}, http {}, tick {}, passivate after {}, rules {}", settings.kafkaBootstrap(),
                engine.http().port(), settings.tickInterval(), settings.passivateAfter(), settings.rules());
    }

    /**
     * A running engine; {@link #stop()} is for tests, the service stops on SIGTERM through CoordinatedShutdown.
     * {@code ready} completes when positions are being read, after the start-up read of owners and events.
     */
    public record Engine(ActorSystem<HexManager.Command> system, HealthServer http, EngineMetrics metrics,
                         CompletableFuture<Void> ready) {
        public void stop() {
            system.terminate();
            system.getWhenTerminated().toCompletableFuture().join();
        }
    }

    public static Engine start(EngineSettings settings, Config config) throws Exception {
        EngineMetrics metrics = new EngineMetrics();
        Json json = new Json();
        KafkaOutbound out = new KafkaOutbound(settings.kafkaBootstrap(), json, metrics);
        ActorSystem<HexManager.Command> system = ActorSystem.create(
                HexManager.create(settings.rules(), settings.tickInterval(), settings.passivateAfter(), out,
                        Clock.systemUTC(), metrics),
                "zone-engine", config);
        AtomicBoolean ready = new AtomicBoolean();
        HealthServer http = new HealthServer(settings.httpPort(), ready::get, metrics, json, h3 -> {
            try {
                return AskPattern.<HexManager.Command, Optional<HexSnapshot>>ask(system,
                                replyTo -> new HexManager.GetLive(h3, replyTo), Duration.ofSeconds(2), system.scheduler())
                        .toCompletableFuture().get();
            } catch (Exception e) {
                return Optional.empty();
            }
        });

        KafkaIngest ingest = KafkaIngest.start(system, system, settings, json, out, metrics);
        CoordinatedShutdown shutdown = CoordinatedShutdown.get(system);
        shutdown.addTask(CoordinatedShutdown.PhaseBeforeServiceUnbind(), "not-ready", () -> {
            ready.set(false);
            return CompletableFuture.completedFuture(Done.getInstance());
        });
        shutdown.addTask(CoordinatedShutdown.PhaseBeforeActorSystemTerminate(), "close-io", () -> {
            ingest.close();
            out.close();
            http.close();
            return CompletableFuture.completedFuture(Done.getInstance());
        });

        http.start();
        // /health says UP once positions are read: until then every hex would start from an unknown owner
        CompletableFuture<Void> running = ingest.pingsStarted().thenRun(() -> ready.set(true));
        return new Engine(system, http, metrics, running);
    }
}
