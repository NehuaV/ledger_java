package io.github.nehuav.ledger.application;

public final class IdempotencyConflictException extends ApplicationException {

    public IdempotencyConflictException(String key) {
        super("Idempotency-Key '" + key + "' was already used with a different request payload");
    }
}
