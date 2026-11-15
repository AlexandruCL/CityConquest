package cityconquest.ledger.kafka;

import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

@Configuration
class KafkaConfig {
    static final String DLT = "game.commands.v1.cc-ledger.dlt";

    /**
     * Boot gives its own container factory virtual listener threads when spring.threads.virtual.enabled=true
     * (kafkaListenerContainerFactoryConfigurerVirtualThreads), and a ContainerCustomizer bean is not applied to it,
     * so the ledger defines the factory: 12 consumers on platform threads. Boot's spring.kafka.listener.* no longer applies.
     */
    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> template) {
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(consumers);
        factory.setConcurrency(12);
        factory.getContainerProperties().setListenerTaskExecutor(new SimpleAsyncTaskExecutor("cc-ledger-"));
        // RECORD: the container commits the offset after the listener method returns, i.e. after the capture transaction committed.
        factory.getContainerProperties().setAckMode(AckMode.RECORD);

        // partition -1: the DLT has 3 partitions, the source 12, so let the producer partition by key
        var recoverer = new DeadLetterPublishingRecoverer(template, (rec, ex) -> new TopicPartition(DLT, -1));
        var backoff = new ExponentialBackOffWithMaxRetries(3); // waits 1 s, 2 s, 4 s, then the recoverer runs
        backoff.setInitialInterval(1000);
        backoff.setMultiplier(2);
        var errors = new DefaultErrorHandler(recoverer, backoff);
        errors.setCommitRecovered(true);
        factory.setCommonErrorHandler(errors);
        return factory;
    }
}
