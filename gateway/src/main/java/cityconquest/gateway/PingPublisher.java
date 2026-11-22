package cityconquest.gateway;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The gateway's one producer: presence.pings.v1 keyed by playerId, and refused frames to presence.pings.dlt. Idempotent
 * with acks=all, so a retried send keeps the player's order.
 */
public final class PingPublisher implements AutoCloseable {
    public static final String PINGS_TOPIC = "presence.pings.v1";
    public static final String DLT_TOPIC = "presence.pings.dlt";

    // Spring Kafka's header names, which arena-query's dead-letter view reads
    static final String DLT_ORIGINAL_TOPIC = "kafka_dlt-original-topic";
    static final String DLT_EXCEPTION_MESSAGE = "kafka_dlt-exception-message";

    private static final Logger log = LoggerFactory.getLogger(PingPublisher.class);

    private final KafkaProducer<String, String> producer;
    private final GatewayMetrics metrics;

    public PingPublisher(String bootstrap, GatewayMetrics metrics) {
        this.producer = new KafkaProducer<>(Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ProducerConfig.CLIENT_ID_CONFIG, "presence-gateway",
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.LINGER_MS_CONFIG, 5,
                // send() must not stall an event loop for long when Kafka is away
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 2000),
                new StringSerializer(), new StringSerializer());
        this.metrics = metrics;
        // The first send to a topic blocks on its metadata. Fetch it now, off the event loops.
        Thread.ofVirtual().name("producer-warmup").start(() -> {
            for (String topic : new String[] {PINGS_TOPIC, DLT_TOPIC}) {
                try {
                    producer.partitionsFor(topic);
                } catch (RuntimeException e) {
                    log.debug("metadata for {} not ready: {}", topic, e.toString());
                }
            }
        });
    }

    public void ping(String playerId, String value) {
        try {
            producer.send(new ProducerRecord<>(PINGS_TOPIC, playerId, value), (md, e) -> {
                if (e == null) metrics.published.incrementAndGet();
                else failed(PINGS_TOPIC, e);
            });
        } catch (RuntimeException e) {
            failed(PINGS_TOPIC, e);
        }
    }

    /** A refused frame, as it came, with the reason. The key is the player, or null before hello. */
    public void deadLetter(String playerId, String frame, String reason) {
        var out = new ProducerRecord<>(DLT_TOPIC, playerId, frame);
        out.headers().add(DLT_ORIGINAL_TOPIC, PINGS_TOPIC.getBytes(StandardCharsets.UTF_8));
        out.headers().add(DLT_EXCEPTION_MESSAGE, reason.getBytes(StandardCharsets.UTF_8));
        try {
            producer.send(out, (md, e) -> {
                if (e == null) metrics.deadLettered.incrementAndGet();
                else failed(DLT_TOPIC, e);
            });
        } catch (RuntimeException e) {
            failed(DLT_TOPIC, e);
        }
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
