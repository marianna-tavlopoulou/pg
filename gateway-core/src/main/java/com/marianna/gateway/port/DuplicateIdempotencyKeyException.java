package com.marianna.gateway.port;

/**
 * Thrown by {@link PaymentRepository} when a payment cannot be inserted because another payment already uses its
 * idempotency key. Only that unique constraint maps to this exception: other integrity violations (a value too long,
 * a primary-key clash, ...) are not duplicates and must not be answered as one.
 */
public class DuplicateIdempotencyKeyException extends RuntimeException {

    public DuplicateIdempotencyKeyException(String message, Throwable cause) {
        super(message, cause);
    }
}
