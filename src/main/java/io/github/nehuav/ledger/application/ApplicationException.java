package io.github.nehuav.ledger.application;

public abstract sealed class ApplicationException extends RuntimeException
        permits AccountNotFoundException,
                IdempotencyConflictException,
                UnsupportedCurrencyException,
                SettlementAccountAccessException {

    protected ApplicationException(String message) {
        super(message);
    }
}
