package com.marianna.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.marianna.gateway.messaging.KafkaEventPublisher;
import com.marianna.gateway.messaging.KafkaTopicProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;

class KafkaConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
            .withUserConfiguration(KafkaConfig.class, KafkaEventPublisher.class, JsonConfig.class)
            .withPropertyValues(
                    "gateway.messaging.payment-events-topic=orders-x",
                    "gateway.messaging.send-timeout-ms=15000",
                    "spring.kafka.admin.auto-create=false"); // no broker: don't try to create the NewTopics

    @Test
    void shouldSetMaxBlockMsToMatchPublisherTimeout() {
        DefaultKafkaProducerFactory<String, String> producerFactory =
                (DefaultKafkaProducerFactory<String, String>) new KafkaConfig().producerFactory();

        assertThat(producerFactory.getConfigurationProperties())
                .containsEntry(ProducerConfig.MAX_BLOCK_MS_CONFIG, 15_000);
    }

    @Test
    void topicNamesComeFromConfigWithDerivedDlt() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(NewTopic.class).values())
                    .extracting(NewTopic::name)
                    .contains("orders-x", "orders-x-dlt");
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
                        .contains("orders-x", "orders-x.DLT"));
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

    @Configuration(proxyBeanMethods = false)
    static class JsonConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().registerModule(new JavaTimeModule());
        }
    }
}
