package io.github.nehuav.ledger.application;

import java.util.UUID;

public final class SettlementAccountAccessException extends ApplicationException {

    public SettlementAccountAccessException(UUID accountId) {
        super("settlement accounts cannot be targeted directly: " + accountId);
    }
}
