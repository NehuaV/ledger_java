package io.github.nehuav.ledger.domain;

public final class CurrencyMismatchException extends LedgerException {

    public CurrencyMismatchException(String expected, String actual) {
        super("currency mismatch: expected " + expected + " but got " + actual);
    }
}
