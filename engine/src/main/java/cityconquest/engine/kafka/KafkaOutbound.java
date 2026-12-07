package cityconquest.engine.kafka;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import cityconquest.engine.EngineMetrics;
import cityconquest.engine.Trace;
import cityconquest.engine.hex.HexOutbound;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The engine's one producer: hex.progress.v1 and game.commands.v1, both keyed by region, and the engine's dead-letter
 * topics. Idempotent with acks=all. A capture lost to a send failure is sent again by its hex after the pending
 * timeout, with the same commandId. A CaptureCompleted carries a {@code traceparent} header, which the ledger
 * continues, and its log line carries the same {@code traceparent}.
 */
public final class KafkaOutbound implements HexOutbound, AutoCloseable {
    public static final String PROGRESS_TOPIC = "hex.progress.v1";
    public static final String COMMANDS_TOPIC = "game.commands.v1";

    // Spring Kafka's header names, which arena-query's dead-letter view reads
    static final String DLT_ORIGINAL_TOPIC = "kafka_dlt-original-topic";
    static final String DLT_ORIGINAL_PARTITION = "kafka_dlt-original-partition";
    static final String DLT_ORIGINAL_OFFSET = "kafka_dlt-original-offset";
    static final String DLT_EXCEPTION_MESSAGE = "kafka_dlt-exception-message";

    private static final Logger log = LoggerFactory.getLogger(KafkaOutbound.class);

    private final KafkaProducer<String, String> producer;
    private final Json json;
    private final EngineMetrics metrics;

    public KafkaOutbound(String bootstrap, Json json, EngineMetrics metrics) {
        this.producer = new KafkaProducer<>(Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ProducerConfig.CLIENT_ID_CONFIG, "zone-engine",
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.LINGER_MS_CONFIG, 5),
                new StringSerializer(), new StringSerializer());
        this.json = json;
        this.metrics = metrics;
        // The first send to a topic blocks on its metadata. Fetch it now, off the actor threads, so no hex tick waits
        // (that wait showed up as a 57 ms tick p99). Kafka may still be starting: ignore failures, sends retry.
        Thread.ofVirtual().name("producer-warmup").start(() -> {
            for (String topic : new String[] {PROGRESS_TOPIC, COMMANDS_TOPIC}) {
                try {
                    producer.partitionsFor(topic);
                } catch (RuntimeException e) {
                    log.debug("metadata for {} not ready: {}", topic, e.toString());
                }
            }
        });
    }

    @Override
    public void progress(HexProgress progress) {
        producer.send(new ProducerRecord<>(PROGRESS_TOPIC, progress.hex().region(), json.progress(progress)), (md, e) -> {
            if (e == null) metrics.progressPublished.incrementAndGet();
            else failed(PROGRESS_TOPIC, e);
        });
    }

    @Override
    public void capture(CaptureCompleted capture) {
        String value = json.capture(capture);
        var record = new ProducerRecord<>(COMMANDS_TOPIC, capture.capture().region(), value);
        String trace = capture.traceparent();
        if (trace != null) record.headers().add(Trace.HEADER, trace.getBytes(StandardCharsets.UTF_8));
        producer.send(record, (md, e) -> {
            if (trace != null) MDC.put(Trace.HEADER, trace);
            try {
                if (e == null) {
                    metrics.capturesPublished.incrementAndGet();
                    log.info("CaptureCompleted {} {} -> {} with {} contributors", capture.capture().commandId(),
                            capture.capture().fromTeam(), capture.capture().toTeam(), capture.capture().contributors().size());
                } else {
                    failed(COMMANDS_TOPIC, e);
                }
            } finally {
                MDC.remove(Trace.HEADER);
            }
        });
    }

    /** The last value of a record header as UTF-8, or null. */
    public static String header(ConsumerRecord<?, ?> record, String name) {
        Header h = record.headers().lastHeader(name);
        return h == null || h.value() == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    /** Sends a consumed record to {@code <topic>.<group>.dlt} with the original position and the reason. */
    public void deadLetter(ConsumerRecord<String, String> record, String dltTopic, String reason) {
        var out = new ProducerRecord<>(dltTopic, record.key(), record.value());
        out.headers().add(DLT_ORIGINAL_TOPIC, record.topic().getBytes(StandardCharsets.UTF_8));
        out.headers().add(DLT_ORIGINAL_PARTITION, ByteBuffer.allocate(4).putInt(record.partition()).array());
        out.headers().add(DLT_ORIGINAL_OFFSET, ByteBuffer.allocate(8).putLong(record.offset()).array());
        out.headers().add(DLT_EXCEPTION_MESSAGE, reason.getBytes(StandardCharsets.UTF_8));
        producer.send(out, (md, e) -> {
            if (e != null) failed(dltTopic, e);
        });
    }

    private void failed(String topic, Exception e) {
        metrics.publishFailures.incrementAndGet();
        log.warn("send to {} failed: {}", topic, e.toString());
    }

    @Override
    public void close() {
        producer.close(Duration.ofSeconds(5));
    }
}
