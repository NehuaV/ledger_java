package io.github.nehuav.ledger.domain;

import java.util.UUID;

public final class InsufficientFundsException extends LedgerException {

    public InsufficientFundsException(UUID accountId) {
        super("insufficient funds in account " + accountId);
    }
}
