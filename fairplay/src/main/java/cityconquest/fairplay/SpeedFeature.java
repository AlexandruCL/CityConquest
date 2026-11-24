package cityconquest.fairplay;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.Grouped;
import org.apache.kafka.streams.kstream.Materialized;
import org.apache.kafka.streams.kstream.Produced;
import org.apache.kafka.streams.kstream.TimeWindows;
import org.apache.kafka.streams.processor.TimestampExtractor;
import org.apache.kafka.streams.state.WindowStore;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Week 1 spike (plan W2): one windowed feature in Kafka Streams. Per player and per tumbling window, the highest speed
 * implied by two consecutive positions: distance over the time between their {@code serverTs}, which is authoritative
 * (design §3.4). A teleport shows as an absurd speed. Week 2 builds the detector on this: 30-minute windows, the other
 * features, rule hits and SuspicionRaised.
 */
public final class SpeedFeature {
    public static final String PINGS_TOPIC = "presence.pings.v1";
    public static final String STORE = "speed-per-window";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final double EARTH_M = 6_371_008.8;

    /** The fields of a PlayerPosition the feature needs. */
    public record Fix(double lat, double lon, long atMs) {}

    /** The running state of one window: the last position and the highest speed so far. */
    public record SpeedWindow(long positions, double lastLat, double lastLon, long lastMs, double maxSpeedKmh) {
        static SpeedWindow empty() {
            return new SpeedWindow(0, 0, 0, Long.MIN_VALUE, 0);
        }

        SpeedWindow add(Fix f) {
            if (positions == 0) return new SpeedWindow(1, f.lat(), f.lon(), f.atMs(), 0);
            // a late position (inside the grace period) counts, but gives no speed and does not move the last one
            if (f.atMs() <= lastMs) return new SpeedWindow(positions + 1, lastLat, lastLon, lastMs, maxSpeedKmh);
            double kmh = metres(lastLat, lastLon, f.lat(), f.lon()) / ((f.atMs() - lastMs) / 1000.0) * 3.6;
            return new SpeedWindow(positions + 1, f.lat(), f.lon(), f.atMs(), Math.max(maxSpeedKmh, kmh));
        }
    }

    private SpeedFeature() {}

    /** presence.pings.v1 in, one record per window update out on {@code outputTopic}, key = playerId. */
    public static Topology build(String outputTopic, Duration window, Duration grace) {
        Serde<Fix> fixes = new JsonSerde<>(Fix.class);
        Serde<SpeedWindow> windows = new JsonSerde<>(SpeedWindow.class);
        StreamsBuilder b = new StreamsBuilder();
        b.stream(PINGS_TOPIC, Consumed.with(Serdes.String(), Serdes.String()).withTimestampExtractor(new ServerTs()))
                .flatMapValues(SpeedFeature::fix)
                .groupByKey(Grouped.with(Serdes.String(), fixes))
                .windowedBy(TimeWindows.ofSizeAndGrace(window, grace))
                .aggregate(SpeedWindow::empty, (player, fix, w) -> w.add(fix),
                        Materialized.<String, SpeedWindow, WindowStore<Bytes, byte[]>>as(STORE)
                                .withKeySerde(Serdes.String()).withValueSerde(windows))
                .toStream()
                .map((key, w) -> KeyValue.pair(key.key(), JSON.writeValueAsString(JSON.createObjectNode()
                        .put("playerId", key.key())
                        .put("windowStart", key.window().startTime().toString())
                        .put("windowEnd", key.window().endTime().toString())
                        .put("positions", w.positions())
                        .put("maxSpeedKmh", Math.round(w.maxSpeedKmh() * 10) / 10.0))))
                .to(outputTopic, Produced.with(Serdes.String(), Serdes.String()));
        return b.build();
    }

    /** A record that does not parse is skipped here; the gateway already dead-letters malformed frames. */
    static List<Fix> fix(String value) {
        try {
            JsonNode n = JSON.readTree(value);
            if (!n.path("lat").isNumber() || !n.path("lon").isNumber()) return List.of();
            Instant at = Instant.parse(n.path("serverTs").asString(""));
            return List.of(new Fix(n.get("lat").doubleValue(), n.get("lon").doubleValue(), at.toEpochMilli()));
        } catch (JacksonException | DateTimeParseException | NullPointerException e) {
            return List.of();
        }
    }

    static double metres(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double s = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(s)));
    }

    /** Event time is the gateway's {@code serverTs}; without one, the record's own timestamp. */
    static final class ServerTs implements TimestampExtractor {
        @Override
        public long extract(ConsumerRecord<Object, Object> record, long partitionTime) {
            if (record.value() instanceof String s) {
                List<Fix> f = fix(s);
                if (!f.isEmpty()) return f.getFirst().atMs();
            }
            return record.timestamp() >= 0 ? record.timestamp() : partitionTime;
        }
    }
}
