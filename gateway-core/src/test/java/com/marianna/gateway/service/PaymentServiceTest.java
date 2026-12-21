package com.marianna.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marianna.gateway.domain.Currency;
import com.marianna.gateway.domain.FraudSignal;
import com.marianna.gateway.domain.PaymentMethod;
import com.marianna.gateway.domain.PaymentOrder;
import com.marianna.gateway.domain.PaymentStatus;
import com.marianna.gateway.port.DuplicateIdempotencyKeyException;
import com.marianna.gateway.port.FraudEvaluator;
import com.marianna.gateway.port.PaymentRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @Mock
    PaymentRepository paymentRepository;

    @Mock
    FraudEvaluator fraudEvaluator;

    @Mock
    PaymentFinalizationService paymentFinalizationService;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        paymentService = new PaymentService(paymentRepository, fraudEvaluator, paymentFinalizationService);
    }

    @Test
    @DisplayName("Clean payment via card should complete successfully")
    void shouldCompleteCleanPaymentByCard() {
        PaymentOrder order = buildOrder(new BigDecimal("100.00"), PaymentMethod.CARD);
        PaymentOrder finalizedOrder = finalizeOrder(order, PaymentStatus.COMPLETED);
        when(paymentRepository.saveAndFlush(any(PaymentOrder.class))).thenAnswer(i -> i.getArgument(0));
        when(fraudEvaluator.evaluate(any(PaymentOrder.class))).thenReturn(FraudSignal.clean(order.id()));
        when(paymentFinalizationService.finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class)))
                .thenReturn(finalizedOrder);

        PaymentOrder result = paymentService.submit(order);

        assertThat(result.status()).isEqualTo(PaymentStatus.COMPLETED);
        verify(paymentRepository, times(1)).saveAndFlush(any(PaymentOrder.class));
        verify(paymentFinalizationService, times(1))
                .finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class));
    }

    @Test
    @DisplayName("Clean payment via bank transfer should complete successfully")
    void shouldCompleteCleanPaymentByBankTransfer() {
        PaymentOrder order = buildOrder(new BigDecimal("100.00"), PaymentMethod.BANK_TRANSFER);
        PaymentOrder finalizedOrder = finalizeOrder(order, PaymentStatus.COMPLETED);
        when(paymentRepository.saveAndFlush(any(PaymentOrder.class))).thenAnswer(i -> i.getArgument(0));
        when(fraudEvaluator.evaluate(any(PaymentOrder.class))).thenReturn(FraudSignal.clean(order.id()));
        when(paymentFinalizationService.finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class)))
                .thenReturn(finalizedOrder);

        PaymentOrder result = paymentService.submit(order);

        assertThat(result.status()).isEqualTo(PaymentStatus.COMPLETED);
        verify(paymentFinalizationService, times(1))
                .finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class));
        verify(paymentRepository, never()).save(any(PaymentOrder.class));
        verify(paymentRepository, times(1)).saveAndFlush(any(PaymentOrder.class));
    }

    @Test
    @DisplayName("High-risk payment should be declined")
    void shouldDeclineHighRiskPayment() {
        PaymentOrder order = buildOrder(new BigDecimal("15000.00"), PaymentMethod.CARD);
        PaymentOrder finalizedOrder = finalizeOrder(order, PaymentStatus.DECLINED);
        when(paymentFinalizationService.finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class)))
                .thenReturn(finalizedOrder);
        FraudSignal risky = FraudSignal.risky(order.id(), 80, List.of("VERY_HIGH_AMOUNT"));
        when(paymentRepository.saveAndFlush(any(PaymentOrder.class))).thenAnswer(i -> i.getArgument(0));
        when(fraudEvaluator.evaluate(any(PaymentOrder.class))).thenReturn(risky);

        assertThat(paymentService.submit(order).status()).isEqualTo(PaymentStatus.DECLINED);
        verify(paymentFinalizationService, times(1))
                .finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class));
        verify(paymentRepository, times(1)).saveAndFlush(any(PaymentOrder.class));
        verify(paymentRepository, never()).save(any(PaymentOrder.class));
    }

    @Test
    @DisplayName("Other integrity violations are not treated as a duplicate idempotency key")
    void shouldPropagateNonDuplicateIntegrityViolation() {
        PaymentOrder incomingOrder = buildOrder(new BigDecimal("50.00"), PaymentMethod.CARD);
        DataIntegrityViolationException valueTooLong = new DataIntegrityViolationException("value too long");
        when(paymentRepository.saveAndFlush(incomingOrder)).thenThrow(valueTooLong);

        assertThatThrownBy(() -> paymentService.submit(incomingOrder)).isSameAs(valueTooLong);

        verify(paymentRepository, never()).findByIdempotencyKey(any());
        verify(fraudEvaluator, never()).evaluate(any());
    }

    @Test
    @DisplayName(
            "Duplicate idempotency key whose original payment cannot be read is an idempotency invariant violation")
    void shouldThrowInvariantViolationWhenExistingPaymentIsMissing() {
        PaymentOrder incomingOrder = buildOrder(new BigDecimal("50.00"), PaymentMethod.CARD);
        DuplicateIdempotencyKeyException duplicate = new DuplicateIdempotencyKeyException("already exists", null);
        when(paymentRepository.saveAndFlush(incomingOrder)).thenThrow(duplicate);
        when(paymentRepository.findByIdempotencyKey(incomingOrder.idempotencyKey()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> paymentService.submit(incomingOrder))
                .isInstanceOf(IdempotencyInvariantViolationException.class)
                .hasCause(duplicate);
    }

    @Test
    @DisplayName("Duplicate idempotency key returns existing payment without reprocessing")
    void shouldReturnExistingOnDuplicateKey() {

        PaymentOrder incomingOrder = buildOrder(new BigDecimal("50.00"), PaymentMethod.CARD);
        PaymentOrder existingOrder = new PaymentOrder(
                incomingOrder.id(),
                incomingOrder.customerId(),
                incomingOrder.merchantId(),
                incomingOrder.amount(),
                incomingOrder.currency(),
                incomingOrder.method(),
                PaymentStatus.COMPLETED,
                incomingOrder.idempotencyKey(),
                incomingOrder.description(),
                incomingOrder.createdAt(),
                incomingOrder.updatedAt(),
                0L);

        when(paymentRepository.findByIdempotencyKey(any())).thenReturn(Optional.of(existingOrder));
        when(paymentRepository.saveAndFlush(incomingOrder))
                .thenThrow(new DuplicateIdempotencyKeyException("already exists", null));

        PaymentOrder result = paymentService.submit(incomingOrder);

        assertThat(result.status()).isEqualTo(PaymentStatus.COMPLETED);

        verify(fraudEvaluator, never()).evaluate(any());
        verify(paymentFinalizationService, never()).finalizePaymentStatus(existingOrder, null);
    }

    @Test
    @DisplayName(
            "When payment finalization throws an exception, the payment order should remain in PENDING state and be retrievable.")
    void shouldReturnPendingPaymentWhenFinalizationThrowsException() {
        PaymentOrder order = buildOrder(new BigDecimal("100.00"), PaymentMethod.BANK_TRANSFER);
        when(paymentFinalizationService.finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class)))
                .thenThrow(new RuntimeException("Failed to finalize payment"));
        when(paymentRepository.saveAndFlush(any(PaymentOrder.class))).thenAnswer(i -> i.getArgument(0));
        when(fraudEvaluator.evaluate(any(PaymentOrder.class))).thenReturn(FraudSignal.clean(order.id()));

        PaymentOrder result = paymentService.submit(order);

        assertThat(result.status()).isEqualTo(PaymentStatus.PENDING);
        verify(paymentFinalizationService, times(1))
                .finalizePaymentStatus(any(PaymentOrder.class), any(FraudSignal.class));
        verify(paymentRepository, never()).save(any(PaymentOrder.class));
        verify(paymentRepository, times(1)).saveAndFlush(any(PaymentOrder.class));
        verify(fraudEvaluator, times(1)).evaluate(any(PaymentOrder.class));
    }

    private PaymentOrder buildOrder(BigDecimal amount, PaymentMethod paymentMethod) {
        return PaymentOrder.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                amount,
                Currency.EUR,
                paymentMethod,
                UUID.randomUUID().toString(),
                "Test");
    }

    private PaymentOrder finalizeOrder(PaymentOrder order, PaymentStatus status) {
        return new PaymentOrder(
                order.id(),
                order.customerId(),
                order.merchantId(),
                order.amount(),
                order.currency(),
                order.method(),
                status,
                order.idempotencyKey(),
                order.description(),
                order.createdAt(),
                Instant.now(),
                0L);
    }
}
