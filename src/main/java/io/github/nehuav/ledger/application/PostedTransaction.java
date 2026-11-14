package io.github.nehuav.ledger.application;

import io.github.nehuav.ledger.domain.LedgerTransaction;
import java.time.OffsetDateTime;

/** @param replayed true if this response came from an earlier request with the same Idempotency-Key */
public record PostedTransaction(LedgerTransaction transaction, OffsetDateTime createdAt, boolean replayed) {}
