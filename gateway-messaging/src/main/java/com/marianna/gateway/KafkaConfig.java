package com.marianna.gateway;

import com.marianna.gateway.messaging.KafkaTopicProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka topics.
 *
 * <p>The producer itself is Spring Boot's auto-configured {@code ProducerFactory}/{@code KafkaTemplate}, so
 * {@code spring.kafka.producer.*} in application.yml is the only producer configuration. Don't declare a
 * {@code ProducerFactory} bean here: it would silently replace the auto-configured one and the yml settings would be
 * ignored again.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KafkaTopicProperties.class)
public class KafkaConfig {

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
