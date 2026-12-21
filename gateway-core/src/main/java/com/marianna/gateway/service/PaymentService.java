package com.marianna.gateway.service;

import com.marianna.gateway.domain.PaymentOrder;
import com.marianna.gateway.port.DuplicateIdempotencyKeyException;
import com.marianna.gateway.port.FraudEvaluator;
import com.marianna.gateway.port.PaymentRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final PaymentFinalizationService paymentFinalizationService;
    private final FraudEvaluator fraudEvaluator;

    public PaymentService(
            PaymentRepository paymentRepository,
            FraudEvaluator fraudEvaluator,
            PaymentFinalizationService paymentFinalizationService) {
        this.paymentRepository = paymentRepository;
        this.paymentFinalizationService = paymentFinalizationService;
        this.fraudEvaluator = fraudEvaluator;
    }

    public PaymentOrder submit(PaymentOrder order) {
        // Idempotency: return existing result if key seen before

        PaymentOrder saved;
        try {
            saved = saveNewOrder(order);
        } catch (DuplicateIdempotencyKeyException e) {
            // Only a clash on the idempotency key means "seen before". Any other integrity violation propagates.
            return findExistingOrder(order, e);
        }

        try {
            return paymentFinalizationService.finalizePaymentStatus(saved, fraudEvaluator.evaluate(saved));
        } catch (Exception e) {
            // Finalization failed (outbox insertion, serialization, etc.)
            // The PENDING row is already committed.
            // The outbox poller will retry any partially-written rows.
            // Client should poll GET /payments/{id} for resolution.
            log.error(
                    "Finalization failed for payment id={}, returning PENDING. " + "OutboxPoller will retry.",
                    saved.id(),
                    e);
            return saved;
        }
    }

    public Optional<PaymentOrder> findPaymentByIdForMerchant(UUID id, UUID merchantId) {
        Optional<PaymentOrder> orderOptional = paymentRepository.findById(id);
        if (orderOptional.isPresent() && orderOptional.get().merchantId().equals(merchantId)) {
            return orderOptional;
        }
        return Optional.empty();
    }

    private PaymentOrder findExistingOrder(PaymentOrder order, DuplicateIdempotencyKeyException duplicate) {
        return paymentRepository
                .findByIdempotencyKey(order.idempotencyKey())
                .orElseThrow(() -> new IdempotencyInvariantViolationException(
                        "Idempotency key is already used, but the original payment could not be read", duplicate));
    }

    private PaymentOrder saveNewOrder(PaymentOrder order) {
        PaymentOrder newPaymentOrder = paymentRepository.saveAndFlush(order);
        return newPaymentOrder;
    }
}
