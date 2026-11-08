package io.github.nehuav.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountStateTest {

    private final UUID id = UUID.randomUUID();

    @Test
    void debitWithinBalanceSucceeds() {
        var next = new AccountState(id, "CHF", 100, false).apply(new Entry(id, Money.of(-100, "CHF")));
        assertThat(next.balance()).isZero();
    }

    @Test
    void overdraftRejected() {
        assertThatThrownBy(() -> new AccountState(id, "CHF", 99, false).apply(new Entry(id, Money.of(-100, "CHF"))))
                .isInstanceOf(InsufficientFundsException.class);
    }

    @Test
    void settlementMayGoNegative() {
        var next = new AccountState(id, "CHF", 0, true).apply(new Entry(id, Money.of(-100, "CHF")));
        assertThat(next.balance()).isEqualTo(-100);
    }

    @Test
    void wrongCurrencyRejected() {
        assertThatThrownBy(() -> new AccountState(id, "CHF", 100, false).apply(new Entry(id, Money.of(1, "EUR"))))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void balanceOverflowRejected() {
        assertThatThrownBy(() ->
                        new AccountState(id, "CHF", Long.MAX_VALUE, false).apply(new Entry(id, Money.of(1, "CHF"))))
                .isInstanceOf(LedgerException.class);
    }

    @Test
    void rejectsInvalidInitialState() {
        assertThatThrownBy(() -> new AccountState(null, "CHF", 0, false)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new AccountState(id, "chf", 0, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountState(id, "ZZZ", 0, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountState(id, "CHF", -1, false)).isInstanceOf(DomainValidationException.class);
        assertThat(new AccountState(id, "CHF", -50, true).balance()).isEqualTo(-50);
    }
}
