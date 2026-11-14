package io.github.nehuav.ledger.api.dto;

import io.github.nehuav.ledger.application.PostedTransaction;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record TransactionResponse(UUID id, String type, OffsetDateTime createdAt, List<EntryResponse> entries) {

    public static TransactionResponse of(PostedTransaction posted) {
        var tx = posted.transaction();
        return new TransactionResponse(
                tx.id(),
                tx.type().name(),
                posted.createdAt(),
                tx.entries().stream()
                        .map(e -> new EntryResponse(
                                e.accountId(),
                                e.amount().minorUnits(),
                                e.amount().currency()))
                        .toList());
    }
}
