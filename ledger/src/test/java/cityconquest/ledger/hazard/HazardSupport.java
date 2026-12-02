package cityconquest.ledger.hazard;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import cityconquest.ledger.hex.Region;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Shared bits of the hazard tests. */
final class HazardSupport {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private HazardSupport() {}

    /**
     * An H3-shaped resolution-9 index: "89" + 6 hex digits that survive in the region (res 6 parent) + "0" + 6 hex digits
     * that Region.of overwrites. Hexes with equal {@code regionDigits} share a region.
     */
    static String h3(String regionDigits, String cellDigits) {
        if (regionDigits.length() != 6 || cellDigits.length() != 6) {
            throw new IllegalArgumentException(regionDigits + "/" + cellDigits);
        }
        return "89" + regionDigits + "0" + cellDigits;
    }

    /** A CaptureCompleted as the engine sends it (contracts/schemas/CaptureCompleted.schema.json), one contributor. */
    static ObjectNode captureCompleted(String commandId, String h3, String toTeam, String fromTeam, long seen, String player,
            String engineTs) {
        ObjectNode c = JSON.createObjectNode();
        c.put("type", "CaptureCompleted").put("commandId", commandId).put("h3", h3).put("region", Region.of(h3));
        c.put("toTeam", toTeam);
        if (fromTeam == null) {
            c.putNull("fromTeam");
        } else {
            c.put("fromTeam", fromTeam);
        }
        c.put("seenOwnerVersion", seen);
        c.putArray("contributors").addObject().put("playerId", player).put("sanctionVersion", 0);
        c.put("engineTs", engineTs);
        return c;
    }

    /** Waits until the ledger's consumer group (cc-ledger) has committed the end of every partition of the topic. */
    static void awaitDrained(String bootstrap, String topic, Duration max) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "cc-ledger"); // read-only: assign() and no commit, so the group is not disturbed
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        long end = System.nanoTime() + max.toNanos();
        try (var consumer = new KafkaConsumer<String, String>(p)) {
            List<TopicPartition> parts = consumer.partitionsFor(topic).stream()
                    .map(i -> new TopicPartition(i.topic(), i.partition())).toList();
            consumer.assign(parts);
            while (true) {
                Map<TopicPartition, Long> ends = consumer.endOffsets(parts);
                var committed = consumer.committed(java.util.Set.copyOf(parts));
                Map<TopicPartition, Long> lag = new HashMap<>();
                for (TopicPartition tp : parts) {
                    long done = committed.get(tp) == null ? 0 : committed.get(tp).offset();
                    if (done < ends.get(tp)) {
                        lag.put(tp, ends.get(tp) - done);
                    }
                }
                if (lag.isEmpty()) {
                    return;
                }
                if (System.nanoTime() > end) {
                    throw new AssertionError("timed out waiting for the ledger to consume " + topic + ", lag " + lag);
                }
                Thread.sleep(100);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
