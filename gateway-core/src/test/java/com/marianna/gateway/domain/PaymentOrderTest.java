package com.marianna.gateway.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PaymentOrderTest {

    @Test
    @DisplayName("Valid transition returns a copy with the new status")
    void validTransitionChangesOnlyTheStatus() {
        PaymentOrder pending = pendingOrder();

        PaymentOrder completed = pending.withStatus(PaymentStatus.COMPLETED);

        assertThat(completed.status()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(completed)
                .usingRecursiveComparison()
                .ignoringFields("status", "updatedAt")
                .isEqualTo(pending);
    }

    @Test
    @DisplayName("Invalid transition throws InvalidStateTransitionException")
    void invalidTransitionThrowsInvalidStateTransitionException() {
        PaymentOrder declined = pendingOrder().withStatus(PaymentStatus.DECLINED);

        assertThatThrownBy(() -> declined.withStatus(PaymentStatus.COMPLETED))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("DECLINED")
                .hasMessageContaining("COMPLETED");
    }

    private static PaymentOrder pendingOrder() {
        return PaymentOrder.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("100.00"),
                Currency.EUR,
                PaymentMethod.CARD,
                UUID.randomUUID().toString(),
                "Test");
    }
}
