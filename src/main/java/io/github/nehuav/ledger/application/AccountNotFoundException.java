package io.github.nehuav.ledger.application;

import java.util.UUID;

public final class AccountNotFoundException extends ApplicationException {

    public AccountNotFoundException(UUID id) {
        super("account not found: " + id);
    }
}
