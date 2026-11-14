package io.github.nehuav.ledger.api.dto;

import io.github.nehuav.ledger.domain.AccountEntry;
import java.time.OffsetDateTime;
import java.util.UUID;

public record HistoryEntry(long id, UUID transactionId, long amount, OffsetDateTime createdAt) {

    public static HistoryEntry of(AccountEntry entry) {
        return new HistoryEntry(entry.id(), entry.transactionId(), entry.amount(), entry.createdAt());
    }
}
