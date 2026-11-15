package cityconquest.ledger.kafka;

import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Week 1 stub: answers every CaptureCompleted with a HexCaptured, no database, no checks. */
@Component
public class CommandListener {
    private static final Logger log = LoggerFactory.getLogger(CommandListener.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    CommandListener(KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    @KafkaListener(topics = "game.commands.v1")
    void onCommand(String payload) {
        JsonNode cmd = json.readTree(payload);
        String type = cmd.path("type").asString("");
        log.debug("command type={} virtualThread={}", type, Thread.currentThread().isVirtual());
        if (!"CaptureCompleted".equals(type)) {
            log.warn("skipping command of type {}", type);
            return;
        }
        ArrayNode contributors = json.createArrayNode();
        cmd.path("contributors").forEach(c -> contributors.add(c.path("playerId").asString()));
        long version = cmd.path("seenOwnerVersion").asLong() + 1;
        String region = cmd.path("region").asString();
        ObjectNode ev = json.createObjectNode();
        ev.put("type", "HexCaptured");
        ev.put("eventId", UUID.randomUUID().toString());
        ev.put("aggregateId", cmd.path("h3").asString());
        ev.put("aggregateVersion", version);
        ev.put("captureId", cmd.path("commandId").asString());
        ev.put("h3", cmd.path("h3").asString());
        ev.put("region", region);
        ev.set("fromTeam", cmd.path("fromTeam"));
        ev.put("toTeam", cmd.path("toTeam").asString());
        ev.put("ownerVersion", version);
        ev.set("contributors", contributors);
        ev.put("engineTs", cmd.path("engineTs").asString());
        ev.put("ledgerTs", Instant.now().toString());
        kafka.send("game.events.v1", region, json.writeValueAsString(ev));
    }

    /**
     * Boot gives its own container factory virtual listener threads when spring.threads.virtual.enabled=true
     * (kafkaListenerContainerFactoryConfigurerVirtualThreads), and a ContainerCustomizer bean is not applied to it,
     * so the ledger defines the factory: 12 consumers on platform threads. Boot's spring.kafka.listener.* no longer applies.
     */
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(ConsumerFactory<String, String> consumers) {
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(consumers);
        factory.setConcurrency(12);
        factory.getContainerProperties().setListenerTaskExecutor(new SimpleAsyncTaskExecutor("cc-ledger-"));
        return factory;
    }
}
