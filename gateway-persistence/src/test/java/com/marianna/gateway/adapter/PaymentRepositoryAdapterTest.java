package com.marianna.gateway.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.marianna.gateway.domain.Currency;
import com.marianna.gateway.domain.PaymentMethod;
import com.marianna.gateway.domain.PaymentOrder;
import com.marianna.gateway.port.DuplicateIdempotencyKeyException;
import com.marianna.gateway.repository.PaymentOrderJpaRepository;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class PaymentRepositoryAdapterTest {

    @Mock
    private PaymentOrderJpaRepository jpa;

    private PaymentRepositoryAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new PaymentRepositoryAdapter(jpa);
    }

    @Test
    void idempotencyKeyUniqueViolationBecomesDuplicateIdempotencyKeyException() {
        DataIntegrityViolationException violation =
                violation("23505", PaymentRepositoryAdapter.IDEMPOTENCY_KEY_CONSTRAINT);
        when(jpa.saveAndFlush(any())).thenThrow(violation);

        assertThatThrownBy(() -> adapter.saveAndFlush(order()))
                .isInstanceOf(DuplicateIdempotencyKeyException.class)
                .hasCause(violation);
    }

    @Test
    void primaryKeyUniqueViolationIsNotADuplicateIdempotencyKey() {
        DataIntegrityViolationException violation = violation("23505", "payment_orders_pkey");
        when(jpa.saveAndFlush(any())).thenThrow(violation);

        assertThatThrownBy(() -> adapter.saveAndFlush(order())).isSameAs(violation);
    }

    @Test
    void valueTooLongIsNotADuplicateIdempotencyKey() {
        DataIntegrityViolationException violation = new DataIntegrityViolationException(
                "could not execute statement",
                new org.hibernate.exception.DataException(
                        "value too long", new SQLException("value too long for type character varying(500)", "22001")));
        when(jpa.saveAndFlush(any())).thenThrow(violation);

        assertThatThrownBy(() -> adapter.saveAndFlush(order())).isSameAs(violation);
    }

    @Test
    void recognisesOnlyTheIdempotencyKeyConstraintWithUniqueViolationState() {
        assertThat(PaymentRepositoryAdapter.isIdempotencyKeyViolation(
                        violation("23505", "PAYMENT_ORDERS_IDEMPOTENCY_KEY_KEY")))
                .isTrue();
        assertThat(PaymentRepositoryAdapter.isIdempotencyKeyViolation(
                        violation("23502", PaymentRepositoryAdapter.IDEMPOTENCY_KEY_CONSTRAINT)))
                .isFalse();
        assertThat(PaymentRepositoryAdapter.isIdempotencyKeyViolation(violation("23505", null)))
                .isFalse();
        assertThat(PaymentRepositoryAdapter.isIdempotencyKeyViolation(new DataIntegrityViolationException("x")))
                .isFalse();
    }

    private static DataIntegrityViolationException violation(String sqlState, String constraintName) {
        return new DataIntegrityViolationException(
                "could not execute statement",
                new ConstraintViolationException(
                        "constraint violated", new SQLException("duplicate key value", sqlState), constraintName));
    }

    private static PaymentOrder order() {
        return PaymentOrder.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("10.00"),
                Currency.EUR,
                PaymentMethod.CARD,
                UUID.randomUUID().toString(),
                "Order #1");
    }
}
