package com.marianna.gateway.domain;

/** Thrown when a payment is asked to move to a status its current status doesn't allow. */
public class InvalidStateTransitionException extends RuntimeException {

    public InvalidStateTransitionException(String message) {
        super(message);
    }
}
