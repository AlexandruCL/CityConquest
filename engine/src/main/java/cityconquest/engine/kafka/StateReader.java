package cityconquest.engine.kafka;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.Trace;
import cityconquest.engine.hex.HexManager;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.pekko.actor.typed.ActorRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Reads hex.owners.v1 and game.events.v1 from the start on every boot and then follows them, on one thread of its
 * own ("cc-zone-engine (bootstrap)", design §3.5). It commits nothing: the engine rebuilds its owner and player maps
 * each time (§3.4: "the engine re-syncs ... from hex.owners.v1").
 *
 * <p>{@link #caughtUp()} completes once the consumer's position has reached, on every partition, the end offset it
 * had at start. The position, not the last record's offset, so gaps left by compaction or transaction markers do not
 * matter. Positions start only after that (see {@link KafkaIngest}), so no hex starts from an owner version older than
 * the ledger's newest one at boot, and every player's team is known.
 *
 * <p>A record it cannot use goes to {@code <topic>.cc-zone-engine.dlt}. If the consumer fails, it is created again
 * after a pause and reads from the start again; every message it feeds the engine can be applied twice.
 */
final class StateReader implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(StateReader.class);
    private static final List<String> TOPICS = List.of(KafkaIngest.OWNERS_TOPIC, KafkaIngest.EVENTS_TOPIC);

    private final String bootstrap;
    private final ActorRef<HexManager.Command> manager;
    private final Json json;
    private final KafkaOutbound out;
    private final EngineMetrics metrics;
    private final CompletableFuture<Void> caughtUp = new CompletableFuture<>();
    private final Thread thread;
    private volatile boolean running = true;
    private volatile KafkaConsumer<String, String> consumer;

    StateReader(String bootstrap, ActorRef<HexManager.Command> manager, Json json, KafkaOutbound out,
                EngineMetrics metrics) {
        this.bootstrap = bootstrap;
        this.manager = manager;
        this.json = json;
        this.out = out;
        this.metrics = metrics;
        this.thread = Thread.ofPlatform().daemon().name("zone-engine-state").unstarted(this::run);
    }

    void start() {
        thread.start();
    }

    /** Completes when the start-up read has reached the end of both topics. */
    CompletableFuture<Void> caughtUp() {
        return caughtUp;
    }

    private void run() {
        long started = System.nanoTime();
        while (running) {
            try (KafkaConsumer<String, String> c = new KafkaConsumer<>(Map.<String, Object>of(
                    ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                    ConsumerConfig.GROUP_ID_CONFIG, KafkaIngest.STATE_GROUP,
                    ConsumerConfig.CLIENT_ID_CONFIG, "zone-engine-state",
                    ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                    ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                    new StringDeserializer(), new StringDeserializer())) {
                consumer = c;
                if (!running) return;
                List<TopicPartition> partitions = partitions(c);
                if (partitions == null) return;
                c.assign(partitions);
                c.seekToBeginning(partitions);
                Map<TopicPartition, Long> end = c.endOffsets(partitions);
                while (running) {
                    for (ConsumerRecord<String, String> r : c.poll(Duration.ofMillis(200))) handle(r);
                    if (!caughtUp.isDone() && reached(c, end)) {
                        metrics.bootstrapMs.set((System.nanoTime() - started) / 1_000_000);
                        log.info("read hex.owners.v1 and game.events.v1 up to their end at start ({} ms, {} owners, {} events)",
                                metrics.bootstrapMs.get(), metrics.ownersConsumed.get(), metrics.eventsConsumed.get());
                        caughtUp.complete(null);
                    }
                }
            } catch (WakeupException e) {
                if (!running) return;
            } catch (RuntimeException e) {
                if (!running) return;
                log.warn("state reader failed, reading hex.owners.v1 and game.events.v1 again from the start: {}", e.toString());
                pause(Duration.ofSeconds(2));
            }
        }
    }

    /** The partitions of both topics; waits while a topic does not exist yet. Null once closed. */
    private List<TopicPartition> partitions(KafkaConsumer<String, String> c) {
        while (running) {
            List<TopicPartition> all = new ArrayList<>();
            boolean missing = false;
            for (String topic : TOPICS) {
                List<PartitionInfo> infos = c.partitionsFor(topic);
                if (infos == null || infos.isEmpty()) missing = true;
                else infos.forEach(i -> all.add(new TopicPartition(i.topic(), i.partition())));
            }
            if (!missing) return all;
            log.info("waiting for topics {}", TOPICS);
            pause(Duration.ofSeconds(1));
        }
        return null;
    }

    private static boolean reached(KafkaConsumer<String, String> c, Map<TopicPartition, Long> end) {
        for (Map.Entry<TopicPartition, Long> e : end.entrySet()) {
            if (c.position(e.getKey()) < e.getValue()) return false;
        }
        return true;
    }

    private void handle(ConsumerRecord<String, String> r) {
        if (r.value() == null) return; // tombstone: the ledger never deletes an owner
        try {
            if (r.topic().equals(KafkaIngest.OWNERS_TOPIC)) {
                manager.tell(json.owner(r.value()));
                metrics.ownersConsumed.incrementAndGet();
            } else {
                json.event(r.value()).ifPresent(event -> {
                    manager.tell(event);
                    if (caughtUp.isDone()) logLedgerAnswer(event, r);
                });
                metrics.eventsConsumed.incrementAndGet();
            }
        } catch (RuntimeException e) { // Json.InvalidRecord, or anything else this record causes: never read it again
            metrics.stateDeadLettered.incrementAndGet();
            out.deadLetter(r, r.topic() + KafkaIngest.DLT_SUFFIX, e instanceof Json.InvalidRecord ? e.getMessage() : e.toString());
        }
    }

    /**
     * One line for a rejected or reverted capture read after the start-up read, with the ledger's
     * {@code traceparent}: the trace that started at the player's WebSocket frame (design §3.15).
     */
    private static void logLedgerAnswer(HexManager.Command event, ConsumerRecord<String, String> r) {
        if (!(event instanceof HexManager.CaptureRejected) && !(event instanceof HexManager.CaptureReverted)) return;
        String trace = KafkaOutbound.header(r, Trace.HEADER);
        if (trace != null) MDC.put(Trace.HEADER, trace);
        try {
            if (event instanceof HexManager.CaptureRejected c) {
                log.info("CaptureRejected {} for {}: the hex waits for owner version {}", c.captureId(), c.h3(),
                        c.currentOwnerVersion());
            } else if (event instanceof HexManager.CaptureReverted c) {
                log.info("CaptureReverted for {}: progress cleared", c.h3());
            }
        } finally {
            MDC.remove(Trace.HEADER);
        }
    }

    private void pause(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            running = false;
        }
    }

    @Override
    public void close() {
        running = false;
        KafkaConsumer<String, String> c = consumer;
        if (c != null) c.wakeup();
        thread.interrupt();
        try {
            thread.join(Duration.ofSeconds(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
