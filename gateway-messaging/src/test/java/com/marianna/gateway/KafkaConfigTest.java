package com.marianna.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.marianna.gateway.domain.PaymentEvent;
import com.marianna.gateway.domain.PaymentEventType;
import com.marianna.gateway.messaging.KafkaEventPublisher;
import com.marianna.gateway.messaging.KafkaTopicProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.mock.MockProducerFactory;

class KafkaConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
            .withUserConfiguration(KafkaConfig.class, KafkaEventPublisher.class, JsonConfig.class)
            .withPropertyValues(
                    "gateway.messaging.payment-events-topic=orders-x",
                    "gateway.messaging.send-timeout-ms=15000",
                    "spring.kafka.admin.auto-create=false", // no broker: don't try to create the NewTopics
                    "spring.kafka.producer.properties.delivery.timeout.ms=10000",
                    "spring.kafka.producer.properties.request.timeout.ms=5000");

    @Test
    void topicNamesComeFromConfigWithDerivedDlt() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(NewTopic.class).values())
                    .extracting(NewTopic::name)
                    .containsExactlyInAnyOrder("orders-x", "orders-x-dlt");
            assertThat(context.getBean("paymentEventsTopic", NewTopic.class).numPartitions())
                    .isEqualTo(3);
        });
    }

    @Test
    void dltTopicCanBeOverridden() {
        contextRunner
                .withPropertyValues("gateway.messaging.dlt-topic=orders-x.DLT")
                .run(context -> assertThat(
                                context.getBeansOfType(NewTopic.class).values())
                        .extracting(NewTopic::name)
                        .containsExactlyInAnyOrder("orders-x", "orders-x.DLT"));
    }

    @Test
    void publisherSendsToConfiguredTopicAndDeadLettersToDerivedDlt() {
        // KafkaTemplate closes a non-transactional mock producer after each send, so hand out a fresh one each time.
        List<MockProducer<String, String>> producers = new ArrayList<>();
        Supplier<MockProducer<String, String>> newProducer = () -> {
            MockProducer<String, String> producer =
                    new MockProducer<>(true, new StringSerializer(), new StringSerializer());
            producers.add(producer);
            return producer;
        };
        contextRunner
                .withBean(ProducerFactory.class, () -> new MockProducerFactory<>(newProducer))
                .run(context -> {
                    KafkaEventPublisher publisher = context.getBean(KafkaEventPublisher.class);

                    publisher.publish(event());
                    publisher.publishToDeadLetter(event(), "boom");

                    assertThat(producers)
                            .flatMap(MockProducer::history)
                            .extracting(ProducerRecord::topic)
                            .containsExactly("orders-x", "orders-x-dlt");
                });
    }

    @Test
    void topicsAreNotCreatedWhenKafkaIsDisabled() {
        contextRunner
                .withPropertyValues("gateway.messaging.kafka.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(NewTopic.class);
                    assertThat(context).hasSingleBean(KafkaTopicProperties.class);
                });
    }

    @Test
    void producerIsConfiguredOnlyFromSpringKafkaProperties() {
        contextRunner
                .withPropertyValues(
                        "spring.kafka.producer.acks=all", "spring.kafka.producer.properties.max.block.ms=15000")
                .run(context -> {
                    assertThat(context).hasSingleBean(ProducerFactory.class);
                    DefaultKafkaProducerFactory<?, ?> producerFactory =
                            context.getBean(DefaultKafkaProducerFactory.class);
                    assertThat(producerFactory.getConfigurationProperties())
                            .containsEntry(ProducerConfig.ACKS_CONFIG, "all")
                            .containsEntry(ProducerConfig.MAX_BLOCK_MS_CONFIG, "15000");
                });
    }

    @Test
    void startupFailsWhenSendTimeoutDoesNotOutlastDeliveryTimeout() {
        contextRunner
                .withPropertyValues("gateway.messaging.send-timeout-ms=10000")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("delivery.timeout.ms (10000)"));
    }

    @Test
    void kafkaDefaultDeliveryTimeoutIsUsedWhenNotSet() {
        // Kafka's default delivery.timeout.ms is 120 s, longer than any sensible poller wait.
        assertThatIllegalStateException()
                .isThrownBy(() -> KafkaConfig.checkSendTimeoutCoversDeliveryTimeout(Map.of(), 15_000))
                .withMessageContaining("delivery.timeout.ms (120000)");
        assertThatNoException()
                .isThrownBy(() -> KafkaConfig.checkSendTimeoutCoversDeliveryTimeout(
                        Map.of(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10_000), 15_000));
    }

    private static PaymentEvent event() {
        return new PaymentEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                PaymentEventType.PAYMENT_COMPLETED,
                "{}",
                Instant.now());
    }

    @Configuration(proxyBeanMethods = false)
    static class JsonConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().registerModule(new JavaTimeModule());
        }
    }
}
