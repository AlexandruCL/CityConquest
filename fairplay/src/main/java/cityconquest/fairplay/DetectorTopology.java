package cityconquest.fairplay;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.AutoOffsetReset;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.processor.PunctuationType;
import org.apache.kafka.streams.processor.TimestampExtractor;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.Stores;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * presence.pings.v1 (key playerId, so one player's positions reach one task in order) → {@link Detector} with the
 * player's {@link PlayerWindow} in the {@code player-windows} store → SuspicionRaised on fairplay.signals.v1, key
 * playerId. A record the detector cannot read goes to {@code presence.pings.v1.cc-fairplay.dlt} with Spring Kafka's
 * DLT headers, which arena-query's dead-letter view reads. Event time is {@code serverTs}.
 */
public final class DetectorTopology {
    public static final String PINGS_TOPIC = "presence.pings.v1";
    public static final String SIGNALS_TOPIC = "fairplay.signals.v1";
    public static final String APPLICATION_ID = "cc-fairplay";
    public static final String DLT_TOPIC = PINGS_TOPIC + "." + APPLICATION_ID + ".dlt";
    public static final String STORE = "player-windows";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private DetectorTopology() {}

    /** serverTs, the gateway's receive time (design §3.4); the record's own timestamp when it has none. */
    public static final TimestampExtractor SERVER_TS = (record, partitionTime) -> {
        long ts = record.value() instanceof String s ? Position.serverTs(s) : -1;
        return ts >= 0 ? ts : Math.max(record.timestamp(), 0);
    };

    public static Topology build(Detector detector) {
        Topology t = new Topology();
        // a new deployment starts at the oldest position kept (6 h), so it catches up on the cheaters of the evening
        t.addSource(AutoOffsetReset.earliest(), "pings", SERVER_TS, Serdes.String().deserializer(),
                Serdes.String().deserializer(), PINGS_TOPIC);
        t.addProcessor("detector", () -> new DetectorProcessor(detector), "pings");
        t.addStateStore(Stores.keyValueStoreBuilder(Stores.persistentKeyValueStore(STORE), Serdes.String(),
                new JsonSerde<>(PlayerWindow.class)), "detector");
        t.addSink("signals", SIGNALS_TOPIC, Serdes.String().serializer(), Serdes.String().serializer(), "detector");
        t.addSink("dlt", DLT_TOPIC, Serdes.String().serializer(), Serdes.String().serializer(), "detector");
        return t;
    }

    /** SuspicionRaised as W4 reads it (IMPLEMENTATION_PLAN.md §8, contracts/fixtures/fairplay.signals.v1). */
    public static String json(Detector.Suspicion s) {
        ObjectNode n = JSON.createObjectNode();
        n.put("type", "SuspicionRaised");
        n.put("caseId", s.caseId());
        n.put("playerId", s.playerId());
        s.ruleHits().forEach(n.putArray("ruleHits")::add);
        s.evidenceIds().forEach(n.putArray("evidenceIds")::add);
        n.put("modelScore", s.modelScore());
        n.put("occurredAt", s.occurredAt().toString());
        n.put("day", s.day());
        n.put("featureSummary", s.featureSummary());
        n.set("features", JSON.valueToTree(s.features()));
        n.put("aggregateVersion", s.aggregateVersion());
        if (s.zone() != null) n.put("zone", s.zone());
        return JSON.writeValueAsString(n);
    }

    static final class DetectorProcessor implements Processor<String, String, String, String> {
        private final Detector detector;
        private ProcessorContext<String, String> context;
        private KeyValueStore<String, PlayerWindow> store;

        DetectorProcessor(Detector detector) {
            this.detector = detector;
        }

        @Override
        public void init(ProcessorContext<String, String> context) {
            this.context = context;
            this.store = context.getStateStore(STORE);
            // stream time, so a replay of old positions expires as it would have live
            context.schedule(Duration.ofMinutes(5), PunctuationType.STREAM_TIME, this::expire);
        }

        @Override
        public void process(Record<String, String> record) {
            Position p;
            try {
                p = Position.parse(record.key(), record.value());
            } catch (Position.Malformed e) {
                deadLetter(record, e.getMessage());
                return;
            }
            PlayerWindow w = store.get(p.playerId());
            if (w == null) w = new PlayerWindow();
            Detector.Suspicion s = detector.accept(w, p);
            store.put(p.playerId(), w);
            if (s != null) context.forward(new Record<>(p.playerId(), json(s), p.atMs()), "signals");
        }

        private void deadLetter(Record<String, String> record, String reason) {
            var headers = new RecordHeaders();
            context.recordMetadata().ifPresent(m -> {
                headers.add("kafka_dlt-original-topic", m.topic().getBytes(StandardCharsets.UTF_8));
                headers.add("kafka_dlt-original-partition", ByteBuffer.allocate(4).putInt(m.partition()).array());
                headers.add("kafka_dlt-original-offset", ByteBuffer.allocate(8).putLong(m.offset()).array());
            });
            headers.add("kafka_dlt-exception-message", reason.getBytes(StandardCharsets.UTF_8));
            context.forward(new Record<>(record.key(), record.value(), record.timestamp(), headers), "dlt");
        }

        private void expire(long streamTimeMs) {
            List<String> gone = new ArrayList<>();
            List<KeyValue<String, PlayerWindow>> idle = new ArrayList<>();
            try (var it = store.all()) {
                while (it.hasNext()) {
                    var kv = it.next();
                    boolean cleared = detector.expire(kv.value, streamTimeMs);
                    if (Detector.empty(kv.value, streamTimeMs)) gone.add(kv.key);
                    else if (cleared) idle.add(kv);
                }
            }
            gone.forEach(store::delete);
            idle.forEach(kv -> store.put(kv.key, kv.value));
        }
    }
}
