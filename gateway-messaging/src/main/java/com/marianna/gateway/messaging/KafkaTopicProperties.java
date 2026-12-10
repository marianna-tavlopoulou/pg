package com.marianna.gateway.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The Kafka topic names, the single source of truth for both topic creation ({@code KafkaConfig}) and publishing
 * ({@link KafkaEventPublisher}).
 *
 * @param paymentEventsTopic {@code gateway.messaging.payment-events-topic}, required
 * @param dltTopic {@code gateway.messaging.dlt-topic}, optional: defaults to {@code <payment-events-topic>-dlt}
 */
@ConfigurationProperties(prefix = "gateway.messaging")
public record KafkaTopicProperties(String paymentEventsTopic, String dltTopic) {

    static final String DLT_SUFFIX = "-dlt";

    public KafkaTopicProperties {
        if (paymentEventsTopic == null || paymentEventsTopic.isBlank()) {
            throw new IllegalArgumentException("gateway.messaging.payment-events-topic must be set");
        }
        if (dltTopic == null || dltTopic.isBlank()) {
            dltTopic = paymentEventsTopic + DLT_SUFFIX;
        }
    }
}
