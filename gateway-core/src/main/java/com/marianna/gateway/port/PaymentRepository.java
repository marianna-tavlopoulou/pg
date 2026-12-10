package com.marianna.gateway.port;

import com.marianna.gateway.domain.PaymentOrder;
import com.marianna.gateway.domain.PaymentStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository {
    PaymentOrder save(PaymentOrder order);

    /**
     * Inserts or updates the order and flushes immediately, so constraint violations surface here.
     *
     * @throws DuplicateIdempotencyKeyException if another payment already uses the order's idempotency key
     */
    PaymentOrder saveAndFlush(PaymentOrder order);

    Optional<PaymentOrder> findById(UUID id);

    Optional<PaymentOrder> findByIdempotencyKey(String idempotencyKey);

    List<PaymentOrder> findByMerchantIdAndStatus(UUID merchantId, PaymentStatus status);
}
