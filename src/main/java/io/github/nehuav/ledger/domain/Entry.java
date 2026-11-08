package io.github.nehuav.ledger.domain;

import java.util.Objects;
import java.util.UUID;

public record Entry(UUID accountId, Money amount) {

    public Entry {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(amount, "amount");
        if (amount.isZero()) {
            throw new DomainValidationException("entry amount must not be zero");
        }
    }
}
