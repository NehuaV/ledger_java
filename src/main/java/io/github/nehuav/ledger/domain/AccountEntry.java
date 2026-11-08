package io.github.nehuav.ledger.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

public record AccountEntry(long id, UUID transactionId, UUID accountId, long amount, OffsetDateTime createdAt) {

    public AccountEntry {
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
