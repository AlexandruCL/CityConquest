package cityconquest.gateway;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.testcontainers.redpanda.RedpandaContainer;

/** One Redpanda for every integration test in the JVM, with the gateway's topics as init-topics.sh makes them. */
final class TestKafka {
    private static RedpandaContainer redpanda;
    private static KafkaProducer<String, String> producer;

    private TestKafka() {}

    static synchronized String bootstrap() throws Exception {
        if (redpanda == null) {
            redpanda = new RedpandaContainer("redpandadata/redpanda:v26.2.7");
            redpanda.start();
            try (AdminClient admin = AdminClient.create(Map.<String, Object>of("bootstrap.servers", redpanda.getBootstrapServers()))) {
                admin.createTopics(List.of(
                        new NewTopic(PingPublisher.PINGS_TOPIC, 24, (short) 1),
                        new NewTopic(PingPublisher.DLT_TOPIC, 3, (short) 1),
                        new NewTopic(FanOut.PROGRESS_TOPIC, 12, (short) 1),
                        new NewTopic(FanOut.EVENTS_TOPIC, 12, (short) 1),
                        new NewTopic(FanOut.PROGRESS_TOPIC + "." + FanOut.PROGRESS_GROUP + ".dlt", 3, (short) 1),
                        new NewTopic(FanOut.EVENTS_TOPIC + "." + FanOut.EVENTS_GROUP + ".dlt", 3, (short) 1))).all().get();
            }
            producer = new KafkaProducer<>(Map.<String, Object>of(
                    ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, redpanda.getBootstrapServers(),
                    ProducerConfig.LINGER_MS_CONFIG, 5),
                    new StringSerializer(), new StringSerializer());
        }
        return redpanda.getBootstrapServers();
    }

    static KafkaProducer<String, String> producer() throws Exception {
        bootstrap();
        return producer;
    }

    static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    /** Every record that matches, waiting until at least {@code atLeast} came or 15 s passed. */
    static List<ConsumerRecord<String, String>> records(String topic, Predicate<ConsumerRecord<String, String>> match,
                                                        int atLeast) throws Exception {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            List<ConsumerRecord<String, String>> out = new ArrayList<>();
            long end = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < end) {
                for (var r : consumer.poll(Duration.ofMillis(250))) if (match.test(r)) out.add(r);
                if (out.size() >= atLeast) {
                    // one more short poll so a record too many would show
                    for (var r : consumer.poll(Duration.ofMillis(500))) if (match.test(r)) out.add(r);
                    break;
                }
            }
            return out;
        }
    }

    static void await(String what, java.util.function.BooleanSupplier done) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(50);
        }
    }
}
