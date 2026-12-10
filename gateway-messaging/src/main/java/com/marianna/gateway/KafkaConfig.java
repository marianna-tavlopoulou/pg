package com.marianna.gateway;

import com.marianna.gateway.messaging.KafkaTopicProperties;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka topics and the startup check on producer timeouts.
 *
 * <p>The producer itself is Spring Boot's auto-configured {@code ProducerFactory}/{@code KafkaTemplate}, so
 * {@code spring.kafka.producer.*} in application.yml is the only producer configuration. Don't declare a
 * {@code ProducerFactory} bean here: it would silently replace the auto-configured one and the yml settings would be
 * ignored again.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KafkaTopicProperties.class)
public class KafkaConfig {

    public KafkaConfig(
            KafkaProperties kafkaProperties, @Value("${gateway.messaging.send-timeout-ms}") long sendTimeoutMs) {
        checkSendTimeoutCoversDeliveryTimeout(kafkaProperties.buildProducerProperties(null), sendTimeoutMs);
    }

    /**
     * {@code KafkaEventPublisher} waits {@code send-timeout-ms} for the broker ack, and the poller treats a timeout as
     * "not sent, retry next cycle". The producer keeps retrying a record for up to {@code delivery.timeout.ms} after
     * {@code send()} returns. If the wait ended first, the producer could still deliver the record after the poller
     * gave up, and the next cycle would send it again. So the wait must outlast {@code delivery.timeout.ms}: then the
     * future always completes (acked, or failed with Kafka's own TimeoutException) before the wait ends.
     *
     * <p>Kafka itself also requires {@code delivery.timeout.ms >= linger.ms + request.timeout.ms}.
     */
    static void checkSendTimeoutCoversDeliveryTimeout(Map<String, Object> producerProperties, long sendTimeoutMs) {
        long deliveryTimeoutMs = producerLong(producerProperties, ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG);
        if (sendTimeoutMs <= deliveryTimeoutMs) {
            throw new IllegalStateException(
                    "gateway.messaging.send-timeout-ms (" + sendTimeoutMs
                            + ") must be greater than the producer's delivery.timeout.ms (" + deliveryTimeoutMs
                            + "), otherwise a send the poller declared timed out can still be delivered and is then"
                            + " re-sent. Lower spring.kafka.producer.properties.delivery.timeout.ms or raise the send timeout.");
        }
    }

    private static long producerLong(Map<String, Object> producerProperties, String name) {
        Object value = producerProperties.get(name);
        if (value == null) {
            value = ProducerConfig.configDef().defaultValues().get(name);
        }
        return Long.parseLong(value.toString().trim());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "gateway.messaging.kafka.enabled", havingValue = "true", matchIfMissing = true)
    static class Topics {

        @Bean
        NewTopic paymentEventsTopic(KafkaTopicProperties topics) {
            return TopicBuilder.name(topics.paymentEventsTopic())
                    .partitions(3) // 3 partitions for scale. Messages sorted by customerId hash key.
                    .replicas(1) // 1 replica because our docker-compose is a single broker
                    .build();
        }

        @Bean
        NewTopic paymentFraudReviewTopic() {
            return TopicBuilder.name("payment-fraud-review")
                    .partitions(1)
                    .replicas(1)
                    .build();
        }

        @Bean
        NewTopic paymentEventsDltTopic(KafkaTopicProperties topics) {
            return TopicBuilder.name(topics.dltTopic())
                    .partitions(1)
                    .replicas(1)
                    .build();
        }
    }
}
