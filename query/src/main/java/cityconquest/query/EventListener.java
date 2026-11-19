package cityconquest.query;

import java.time.Duration;

import com.uber.h3core.H3Core;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.databind.json.JsonMapper;

@Component
class EventListener {
    private final ProjectionStore store;
    private final HexCache cache;
    private final ConsoleStream stream;
    private final JsonMapper json;
    private final H3Core h3;

    EventListener(ProjectionStore store, HexCache cache, ConsoleStream stream, JsonMapper json, H3Core h3) {
        this.store = store;
        this.cache = cache;
        this.stream = stream;
        this.json = json;
        this.h3 = h3;
    }

    @KafkaListener(groupId = "cc-query-tiles", topics = {"hex.owners.v1", "hex.progress.v1"})
    @KafkaListener(groupId = "cc-query-live", topics = "presence.pings.v1")
    @KafkaListener(groupId = "cc-query-game", topics = "game.events.v1")
    @KafkaListener(groupId = "cc-query-cases", topics = "fairplay.signals.v1")
    @KafkaListener(groupId = "cc-query-proposals", topics = "proposal.events.v1")
    @KafkaListener(groupId = "cc-query-dlq", topicPattern = ".*\\.dlt")
    void receive(ConsumerRecord<String, String> record) {
        ArenaEvent event = ArenaEvent.read(record, json, h3);
        if (event == null) return;

        // This is the Kafka listener thread. A return acknowledges the record after the transaction.
        boolean changed = Boolean.TRUE.equals(store.apply(event).block(Duration.ofSeconds(15)));
        if (event.latest() && event.hex() != null) cache.refresh(event.kind(), event.hex()).block(Duration.ofSeconds(3));
        if (changed) stream.publish(event);
    }
}

@Configuration
class QueryKafkaConfig {
    @Bean DefaultErrorHandler queryErrorHandler(KafkaTemplate<String, String> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, error) -> new TopicPartition(record.topic() + ".cc-query.dlt", -1));
        recoverer.setFailIfSendResultIsError(true);
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(2000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(ArenaEvent.InvalidEvent.class);
        return handler;
    }
}
