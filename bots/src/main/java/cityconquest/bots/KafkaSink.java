package cityconquest.bots;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Writes presence.pings.v1 directly, key = playerId, as presence-gateway does (plan section 2: "Engine receives
 * positions: fixtures in presence.pings.v1, then bots"). Like the gateway, it puts a {@code traceparent} header on
 * each record: one trace per bot connection, a new span per position.
 */
public final class KafkaSink implements PositionSink {
    public static final String TOPIC = "presence.pings.v1";

    private final KafkaProducer<String, String> producer;
    private final H3Core h3;
    private final String run = UUID.randomUUID().toString().substring(0, 8);

    public KafkaSink(String bootstrap, H3Core h3) {
        this.h3 = h3;
        producer = new KafkaProducer<>(Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ProducerConfig.CLIENT_ID_CONFIG, "bot-swarm",
                ProducerConfig.LINGER_MS_CONFIG, 20),
                new StringSerializer(), new StringSerializer());
    }

    @Override
    public Link open(String playerId, String team) {
        String session = playerId + "-" + run;
        String trace = Trace.start();
        return new Link() {
            @Override
            public void send(Frames.Fix fix) throws Exception {
                String cell = h3.latLngToCellAddress(fix.at().lat(), fix.at().lon(), 9);
                write(Frames.ping(playerId, team, session, cell, fix));
            }

            @Override
            public void sendRaw(String text) throws Exception {
                write(text);
            }

            private void write(String value) throws Exception {
                var record = new ProducerRecord<>(TOPIC, playerId, value);
                record.headers().add(Trace.HEADER, Trace.child(trace).getBytes(StandardCharsets.UTF_8));
                producer.send(record).get();
            }

            @Override
            public void close() {}
        };
    }

    @Override
    public void close() {
        producer.close();
    }
}
