package com.marianna.gateway.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class KafkaTopicPropertiesTest {

    @Test
    void derivesDltTopicFromMainTopicWhenNotSet() {
        assertThat(new KafkaTopicProperties("orders-x", null).dltTopic()).isEqualTo("orders-x-dlt");
        assertThat(new KafkaTopicProperties("orders-x", " ").dltTopic()).isEqualTo("orders-x-dlt");
    }

    @Test
    void keepsExplicitDltTopic() {
        assertThat(new KafkaTopicProperties("orders-x", "orders-x.DLT").dltTopic())
                .isEqualTo("orders-x.DLT");
    }

    @Test
    void rejectsMissingMainTopic() {
        assertThatIllegalArgumentException().isThrownBy(() -> new KafkaTopicProperties(null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new KafkaTopicProperties("", "x"));
    }
}
