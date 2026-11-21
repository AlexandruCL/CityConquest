package cityconquest.bots;

import java.util.Map;
import java.util.UUID;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Writes presence.pings.v1 directly, key = playerId, standing in for presence-gateway until W2's lands
 * (plan section 2: "Engine receives positions: fixtures in presence.pings.v1, then bots").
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
        return new Link() {
            @Override
            public void send(Frames.Fix fix) throws Exception {
                String cell = h3.latLngToCellAddress(fix.at().lat(), fix.at().lon(), 9);
                producer.send(new ProducerRecord<>(TOPIC, playerId, Frames.ping(playerId, team, session, cell, fix))).get();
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
