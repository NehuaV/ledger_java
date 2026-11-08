package io.github.nehuav.ledger.domain;

public abstract sealed class LedgerException extends RuntimeException
        permits CurrencyMismatchException, InsufficientFundsException, DomainValidationException {

    protected LedgerException(String message) {
        super(message);
    }
}
