package cityconquest.engine.kafka;

import java.time.Duration;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.EngineSettings;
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
 * The Pekko Connectors Kafka streams into the {@link HexManager} (design §3.2, §3.5, §3.7).
 *
 * <ul>
 *   <li>presence.pings.v1, group {@code cc-zone-engine}: positions. A new group starts at the latest offset (a stale
 *       position has no game value, §3.12); offsets are auto-committed.</li>
 *   <li>hex.owners.v1 and game.events.v1, group {@code cc-zone-engine-bootstrap}: owners, joins and sanctions, read
 *       from the start on every boot and never committed, so the engine always rebuilds its owner and player maps
 *       ("cc-zone-engine (bootstrap)" in §3.5). Week 2 makes positions wait for it.</li>
 * </ul>
 * A record that does not parse goes to {@code <topic>.cc-zone-engine.dlt}. A failed stream restarts with backoff.
 */
public final class KafkaIngest {
    public static final String PINGS_TOPIC = "presence.pings.v1";
    public static final String OWNERS_TOPIC = "hex.owners.v1";
    public static final String EVENTS_TOPIC = "game.events.v1";
    public static final String DLT_SUFFIX = ".cc-zone-engine.dlt";

    private static final Logger log = LoggerFactory.getLogger(KafkaIngest.class);

    private KafkaIngest() {}

    public static void start(ActorSystem<?> system, ActorRef<HexManager.Command> manager, EngineSettings settings,
                             Json json, KafkaOutbound out, EngineMetrics metrics) {
        ConsumerSettings<String, String> base = ConsumerSettings
                .create(system, new StringDeserializer(), new StringDeserializer())
                .withBootstrapServers(settings.kafkaBootstrap());
        ConsumerSettings<String, String> pings = base
                .withGroupId("cc-zone-engine")
                .withProperty(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, settings.pingsOffsetReset())
                .withProperty(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "true");
        ConsumerSettings<String, String> state = base
                .withGroupId("cc-zone-engine-bootstrap")
                .withProperty(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
                .withProperty(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        RestartSettings restart = RestartSettings.create(Duration.ofSeconds(1), Duration.ofSeconds(30), 0.2);

        RestartSource.onFailuresWithBackoff(restart, () -> Consumer.plainSource(pings, Subscriptions.topics(PINGS_TOPIC)))
                .runWith(Sink.foreach((ConsumerRecord<String, String> r) -> {
                    try {
                        manager.tell(json.ping(r.value()));
                        metrics.pingsConsumed.incrementAndGet();
                    } catch (Json.InvalidRecord e) {
                        metrics.pingsDeadLettered.incrementAndGet();
                        log.debug("ping {}:{} dead-lettered: {}", r.partition(), r.offset(), e.getMessage());
                        out.deadLetter(r, PINGS_TOPIC + DLT_SUFFIX, e.getMessage());
                    }
                }), system);

        RestartSource.onFailuresWithBackoff(restart,
                        () -> Consumer.plainSource(state, Subscriptions.topics(OWNERS_TOPIC, EVENTS_TOPIC)))
                .runWith(Sink.foreach((ConsumerRecord<String, String> r) -> {
                    if (r.value() == null) return; // tombstone: the ledger never deletes an owner
                    try {
                        if (r.topic().equals(OWNERS_TOPIC)) {
                            manager.tell(json.owner(r.value()));
                            metrics.ownersConsumed.incrementAndGet();
                        } else {
                            json.event(r.value()).ifPresent(manager::tell);
                            metrics.eventsConsumed.incrementAndGet();
                        }
                    } catch (Json.InvalidRecord e) {
                        metrics.stateDeadLettered.incrementAndGet();
                        out.deadLetter(r, r.topic() + DLT_SUFFIX, e.getMessage());
                    }
                }), system);
    }
}
