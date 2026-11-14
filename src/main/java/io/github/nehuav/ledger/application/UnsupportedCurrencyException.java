package io.github.nehuav.ledger.application;

public final class UnsupportedCurrencyException extends ApplicationException {

    public UnsupportedCurrencyException(String currency) {
        super("no settlement account for currency " + currency);
    }
}
