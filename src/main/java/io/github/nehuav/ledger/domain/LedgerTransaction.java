package io.github.nehuav.ledger.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record LedgerTransaction(UUID id, TransactionType type, List<Entry> entries) {

    public LedgerTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");

        entries = List.copyOf(entries);
        if (entries.size() < 2) {
            throw new DomainValidationException("a transaction needs at least two entries");
        }

        Money sum = new Money(0, entries.getFirst().amount().currency());
        for (Entry entry : entries) {
            sum = sum.plus(entry.amount());
        }
        if (!sum.isZero()) {
            throw new DomainValidationException("entries must sum to zero but sum to " + sum.minorUnits());
        }
    }

    public static LedgerTransaction deposit(UUID id, UUID settlementId, UUID accountId, Money amount) {
        requirePositive(amount);
        requireDistinct(settlementId, accountId);
        return new LedgerTransaction(
                id,
                TransactionType.DEPOSIT,
                List.of(new Entry(settlementId, amount.negate()), new Entry(accountId, amount)));
    }

    public static LedgerTransaction withdrawal(UUID id, UUID settlementId, UUID accountId, Money amount) {
        requirePositive(amount);
        requireDistinct(settlementId, accountId);
        return new LedgerTransaction(
                id,
                TransactionType.WITHDRAWAL,
                List.of(new Entry(accountId, amount.negate()), new Entry(settlementId, amount)));
    }

    public static LedgerTransaction transfer(UUID id, UUID fromId, UUID toId, Money amount) {
        requirePositive(amount);
        requireDistinct(fromId, toId);
        return new LedgerTransaction(
                id, TransactionType.TRANSFER, List.of(new Entry(fromId, amount.negate()), new Entry(toId, amount)));
    }

    public String currency() {
        return entries.getFirst().amount().currency();
    }

    private static void requirePositive(Money amount) {
        if (!amount.isPositive()) {
            throw new DomainValidationException("amount must be positive");
        }
    }

    private static void requireDistinct(UUID a, UUID b) {
        if (a.equals(b)) {
            throw new DomainValidationException("source and destination accounts must differ");
        }
    }
}
