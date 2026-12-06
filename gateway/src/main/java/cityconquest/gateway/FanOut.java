package cityconquest.gateway;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * The gateway's way back to the phones (design §3.2, §3.5): {@code hex.progress.v1} (group cc-gateway-fanout) goes to
 * every socket that follows the hex; from {@code game.events.v1} (group cc-gateway-notify) HexCaptured goes to the
 * hex's followers, PlayerSanctioned warns the player and raises the sanction version, PlayerJoined sets the team,
 * CaptureReverted alerts the sockets whose cell is the hex or one of its 6 neighbours.
 * <p>
 * Every gateway instance needs every hex, so each follower reads all partitions from the end (manual assignment, no
 * rebalancing); the group id only shows the lag in Redpanda Console. A record it cannot read goes to
 * {@code <topic>.<group>.dlt}.
 */
final class FanOut implements AutoCloseable {
    static final String PROGRESS_TOPIC = "hex.progress.v1";
    static final String EVENTS_TOPIC = "game.events.v1";
    static final String PROGRESS_GROUP = "cc-gateway-fanout";
    static final String EVENTS_GROUP = "cc-gateway-notify";

    private static final Logger log = LoggerFactory.getLogger(FanOut.class);

    private final PlayConnection.Shared shared;
    private final Follower progress;
    private final Follower events;

    FanOut(String bootstrap, PlayConnection.Shared shared) {
        this.shared = shared;
        this.progress = new Follower(bootstrap, PROGRESS_TOPIC, PROGRESS_GROUP, this::onProgress, shared.publisher());
        this.events = new Follower(bootstrap, EVENTS_TOPIC, EVENTS_GROUP, this::onEvent, shared.publisher());
    }

    void start() {
        progress.start();
        events.start();
    }

    /** True once both followers have their partitions and sit at the end of them. */
    boolean ready() {
        return progress.ready && events.ready;
    }

    private void onProgress(ConsumerRecord<String, String> r) {
        shared.metrics().fanoutIn.incrementAndGet();
        String frame;
        String h3;
        try {
            JsonNode n = shared.frames().read(r.value());
            frame = shared.frames().hexProgress(n, shared.geo());
            h3 = n.get("h3").stringValue();
        } catch (PlayFrames.Malformed | JacksonException e) {
            shared.publisher().deadLetter(r, dlt(PROGRESS_TOPIC, PROGRESS_GROUP), String.valueOf(e.getMessage()));
            return;
        }
        for (PlayConnection c : shared.subscriptions().of(h3)) c.push("p:" + h3, frame);
    }

    private void onEvent(ConsumerRecord<String, String> r) {
        JsonNode n;
        try {
            n = shared.frames().read(r.value());
        } catch (PlayFrames.Malformed | JacksonException e) {
            shared.publisher().deadLetter(r, dlt(EVENTS_TOPIC, EVENTS_GROUP), String.valueOf(e.getMessage()));
            return;
        }
        String type = n.path("type").asString("");
        try {
            switch (type) {
                case "HexCaptured" -> {
                    String h3 = n.path("h3").asString("");
                    String frame = shared.frames().hexCaptured(n);
                    for (PlayConnection c : shared.subscriptions().of(h3)) c.push("c:" + h3, frame);
                }
                case "PlayerSanctioned" -> {
                    String player = player(n);
                    PlayerState state = shared.players().of(player);
                    state.sanctioned(n.path("sanctionVersion").asLong(0));
                    if (state.holder() instanceof PlayConnection c) c.push("alert:sanction", shared.frames().sanctionAlert(n));
                }
                case "PlayerJoined" -> shared.players().of(player(n)).joined(n.path("teamId").asString(null));
                case "CaptureReverted" -> {
                    String h3 = n.path("h3").asString("");
                    String frame = shared.frames().captureRevertedAlert(n, shared.geo());
                    // followers of the hex, narrowed to the hex and its 6 neighbours when the fan-out ring is wider
                    java.util.Set<String> near = java.util.Set.copyOf(shared.geo().disk(h3, 1));
                    for (PlayConnection c : shared.subscriptions().of(h3)) {
                        if (near.contains(c.cell())) c.push("r:" + h3, frame);
                    }
                }
                default -> { } // the other game events are not for the phones yet
            }
        } catch (PlayFrames.Malformed | JacksonException e) {
            shared.publisher().deadLetter(r, dlt(EVENTS_TOPIC, EVENTS_GROUP), String.valueOf(e.getMessage()));
        }
    }

    static String dlt(String topic, String group) {
        return topic + "." + group + ".dlt";
    }

    private static String player(JsonNode n) {
        String id = n.path("playerId").asString(n.path("aggregateId").asString(""));
        if (id.isBlank()) throw new PlayFrames.Malformed(n.path("type").asString() + ": missing playerId");
        return id;
    }

    @Override
    public void close() {
        progress.close();
        events.close();
    }

    /** One consumer on its own thread, all partitions of one topic from the end. */
    private static final class Follower implements AutoCloseable {
        private final KafkaConsumer<String, String> consumer;
        private final String topic;
        private final Consumer<ConsumerRecord<String, String>> handler;
        private final PingPublisher publisher;
        private final String dlt;
        private final Backoff backoff = new Backoff(Thread::sleep);
        private final Thread thread;
        private volatile boolean running = true;
        volatile boolean ready;

        Follower(String bootstrap, String topic, String group, Consumer<ConsumerRecord<String, String>> handler,
                 PingPublisher publisher) {
            this.consumer = new KafkaConsumer<>(Map.<String, Object>of(
                    ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                    ConsumerConfig.GROUP_ID_CONFIG, group,
                    ConsumerConfig.CLIENT_ID_CONFIG, "presence-gateway-" + group,
                    ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, true,
                    ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 2000),
                    new StringDeserializer(), new StringDeserializer());
            this.topic = topic;
            this.handler = handler;
            this.publisher = publisher;
            this.dlt = dlt(topic, group);
            this.thread = Thread.ofPlatform().name("fanout-" + topic).daemon().unstarted(this::run);
        }

        void start() {
            thread.start();
        }

        private void run() {
            try {
                List<TopicPartition> parts = List.of();
                while (running && parts.isEmpty()) {
                    try {
                        parts = consumer.partitionsFor(topic, Duration.ofSeconds(5)).stream()
                                .map(p -> new TopicPartition(topic, p.partition())).toList();
                    } catch (RuntimeException e) {
                        if (e instanceof WakeupException) throw e;
                        log.debug("{} not ready: {}", topic, e.toString());
                    }
                }
                consumer.assign(parts);
                consumer.seekToEnd(parts);
                parts.forEach(consumer::position); // resolve the end now, so nothing sent after ready is missed
                ready = true;
                log.info("following {} ({} partitions)", topic, parts.size());
                while (running) {
                    for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(200))) {
                        // a failure the handler did not dead-letter itself: 1 s, 2 s, 4 s, then the DLT (H14)
                        RuntimeException failed = backoff.run(() -> handler.accept(r));
                        if (failed != null) {
                            log.warn("{} record {}:{} failed 4 times, to {}: {}", topic, r.partition(), r.offset(), dlt, failed.toString());
                            publisher.deadLetter(r, dlt, "failed after retries: " + failed);
                        }
                    }
                }
            } catch (WakeupException | InterruptedException e) {
                // closing
            } finally {
                consumer.close(Duration.ofSeconds(2));
            }
        }

        @Override
        public void close() {
            running = false;
            consumer.wakeup();
            try {
                thread.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
