package io.github.nehuav.ledger.domain;

import java.util.Objects;
import java.util.UUID;

public record AccountState(UUID id, String currency, long balance, boolean allowNegative) {

    public AccountState {
        Objects.requireNonNull(id, "id");
        Money.requireIsoCurrency(currency);
        if (!allowNegative && balance < 0) {
            throw new DomainValidationException("customer account balance must not be negative: " + balance);
        }
    }

    public AccountState apply(Entry entry) {
        if (!entry.accountId().equals(id)) {
            throw new DomainValidationException("entry belongs to another account");
        }
        if (!entry.amount().currency().equals(currency)) {
            throw new CurrencyMismatchException(currency, entry.amount().currency());
        }
        final long next;
        try {
            next = Math.addExact(balance, entry.amount().minorUnits());
        } catch (ArithmeticException e) {
            throw new DomainValidationException("account balance overflows 64-bit minor units");
        }
        if (next < 0 && !allowNegative) {
            throw new InsufficientFundsException(id);
        }
        return new AccountState(id, currency, next, allowNegative);
    }
}
