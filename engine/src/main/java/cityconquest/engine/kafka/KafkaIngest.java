package cityconquest.engine.kafka;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.EngineSettings;
import cityconquest.engine.Trace;
import cityconquest.engine.hex.HexManager;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.ActorSystem;
import org.apache.pekko.kafka.ConsumerSettings;
import org.apache.pekko.kafka.Subscriptions;
import org.apache.pekko.kafka.javadsl.Consumer;
import org.apache.pekko.stream.RestartSettings;
import org.apache.pekko.stream.javadsl.RestartSource;
import org.apache.pekko.stream.javadsl.Sink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Kafka into the {@link HexManager} (design §3.2, §3.5, §3.7), in two steps.
 *
 * <ol>
 *   <li>hex.owners.v1 and game.events.v1 ({@link StateReader}, group {@code cc-zone-engine-bootstrap}): owners,
 *       joins, sanctions, rejected and reverted captures, read from the start on every boot.</li>
 *   <li>Once that read reached the end the topics had at start, presence.pings.v1 (Pekko Connectors Kafka, group
 *       {@code cc-zone-engine}). A new group starts at the latest offset (a stale position has no game value,
 *       §3.12); offsets are auto-committed. If the start-up read takes longer than {@code bootstrapTimeout},
 *       positions start anyway: a hex that started from an old owner version is put right by CaptureRejected.</li>
 * </ol>
 * A ping's {@code traceparent} header (presence-gateway's, design §3.15) goes with it to its hex. A record that cannot
 * be used goes to {@code <topic>.cc-zone-engine.dlt}. A failed ping stream restarts with backoff.
 */
public final class KafkaIngest implements AutoCloseable {
    public static final String PINGS_TOPIC = "presence.pings.v1";
    public static final String OWNERS_TOPIC = "hex.owners.v1";
    public static final String EVENTS_TOPIC = "game.events.v1";
    public static final String PINGS_GROUP = "cc-zone-engine";
    public static final String STATE_GROUP = "cc-zone-engine-bootstrap";
    public static final String DLT_SUFFIX = ".cc-zone-engine.dlt";

    private static final Logger log = LoggerFactory.getLogger(KafkaIngest.class);

    private final StateReader state;
    private final CompletableFuture<Void> pingsStarted;

    private KafkaIngest(StateReader state, CompletableFuture<Void> pingsStarted) {
        this.state = state;
        this.pingsStarted = pingsStarted;
    }

    /** Starts the state reader now and the ping stream after it; {@link #pingsStarted()} completes then. */
    public static KafkaIngest start(ActorSystem<?> system, ActorRef<HexManager.Command> manager, EngineSettings settings,
                                    Json json, KafkaOutbound out, EngineMetrics metrics) {
        StateReader state = new StateReader(settings.kafkaBootstrap(), manager, json, out, metrics);
        state.start();
        CompletableFuture<Void> pingsStarted = afterBootstrap(state.caughtUp(), settings.bootstrapTimeout(),
                () -> startPings(system, manager, settings, json, out, metrics));
        return new KafkaIngest(state, pingsStarted);
    }

    /**
     * Runs {@code startPings} once {@code caughtUp} completes, or after {@code timeout} without it. The result completes
     * when {@code startPings} has run.
     */
    static CompletableFuture<Void> afterBootstrap(CompletableFuture<Void> caughtUp, Duration timeout, Runnable startPings) {
        return caughtUp.copy() // the reader still completes its own when it gets there
                .orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
                .handle((ok, e) -> {
                    if (e instanceof TimeoutException) {
                        log.warn("hex.owners.v1 and game.events.v1 not read to the end within {}: positions start anyway",
                                timeout);
                    }
                    startPings.run();
                    return null;
                });
    }

    private static void startPings(ActorSystem<?> system, ActorRef<HexManager.Command> manager, EngineSettings settings,
                                   Json json, KafkaOutbound out, EngineMetrics metrics) {
        ConsumerSettings<String, String> pings = ConsumerSettings
                .create(system, new StringDeserializer(), new StringDeserializer())
                .withBootstrapServers(settings.kafkaBootstrap())
                .withGroupId(PINGS_GROUP)
                .withProperty(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, settings.pingsOffsetReset())
                .withProperty(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "true");
        RestartSettings restart = RestartSettings.create(Duration.ofSeconds(1), Duration.ofSeconds(30), 0.2);

        RestartSource.onFailuresWithBackoff(restart, () -> Consumer.plainSource(pings, Subscriptions.topics(PINGS_TOPIC)))
                .runWith(Sink.foreach((ConsumerRecord<String, String> r) -> {
                    // the record's timestamp is the producer's write time: the lag of §3.15 in seconds, not offsets
                    if (r.timestamp() > 0) metrics.pingLag(System.currentTimeMillis() - r.timestamp());
                    try {
                        manager.tell(json.ping(r.value()).withTraceparent(KafkaOutbound.header(r, Trace.HEADER)));
                        metrics.pingsConsumed.incrementAndGet();
                    } catch (RuntimeException e) { // Json.InvalidRecord, or anything else this record causes
                        metrics.pingsDeadLettered.incrementAndGet();
                        String reason = e instanceof Json.InvalidRecord ? e.getMessage() : e.toString();
                        log.debug("ping {}:{} dead-lettered: {}", r.partition(), r.offset(), reason);
                        out.deadLetter(r, PINGS_TOPIC + DLT_SUFFIX, reason);
                    }
                }), system);
    }

    /** Completes when the ping stream has been started. */
    public CompletableFuture<Void> pingsStarted() {
        return pingsStarted;
    }

    @Override
    public void close() {
        state.close();
    }
}
