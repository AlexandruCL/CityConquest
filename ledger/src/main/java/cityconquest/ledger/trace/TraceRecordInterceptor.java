package cityconquest.ledger.trace;

import java.nio.charset.StandardCharsets;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.kafka.config.AbstractKafkaListenerContainerFactory;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.stereotype.Component;

/**
 * Sets the MDC from the record's traceparent header before the listener and clears it after the listener returns or
 * throws, on every delivery (a retry sets it again). The error handler's own lines (backoff, dead-letter publish) run
 * after that clear; the dead letter keeps the original headers, so the traceparent travels on it.
 * Registered by post-processing the ledger's container factory, so KafkaConfig stays as it is.
 */
@Component
class TraceRecordInterceptor implements RecordInterceptor<String, String>, BeanPostProcessor {
    @Override
    public ConsumerRecord<String, String> intercept(ConsumerRecord<String, String> record, Consumer<String, String> consumer) {
        Header h = record.headers().lastHeader(Traceparent.KEY);
        Traceparent.set(h == null || h.value() == null ? null : new String(h.value(), StandardCharsets.UTF_8));
        return record;
    }

    @Override
    public void afterRecord(ConsumerRecord<String, String> record, Consumer<String, String> consumer) {
        Traceparent.clear();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof AbstractKafkaListenerContainerFactory<?, ?, ?> factory) {
            ((AbstractKafkaListenerContainerFactory<?, String, String>) factory).setRecordInterceptor(this);
        }
        return bean;
    }
}
