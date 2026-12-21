package com.marianna.gateway.service;

/**
 * The database rejected an idempotency key as already used, but the payment that uses it can't be read. The client did
 * nothing wrong and a retry would fail the same way, so this is a server error.
 */
public class IdempotencyInvariantViolationException extends RuntimeException {

    public IdempotencyInvariantViolationException(String message, Throwable cause) {
        super(message, cause);
    }
}
