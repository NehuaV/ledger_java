package io.github.nehuav.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerTransactionTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID settlement = UUID.randomUUID();

    @Test
    void transferEntriesSumToZero() {
        var tx = LedgerTransaction.transfer(UUID.randomUUID(), a, b, Money.of(100, "CHF"));
        assertThat(tx.entries()).extracting(e -> e.amount().minorUnits()).containsExactly(-100L, 100L);
    }

    @Test
    void depositDebitsSettlementAndCreditsAccount() {
        var tx = LedgerTransaction.deposit(UUID.randomUUID(), settlement, a, Money.of(50, "EUR"));
        assertThat(tx.entries())
                .containsExactly(new Entry(settlement, Money.of(-50, "EUR")), new Entry(a, Money.of(50, "EUR")));
    }

    @Test
    void withdrawalDebitsAccountAndCreditsSettlement() {
        var tx = LedgerTransaction.withdrawal(UUID.randomUUID(), settlement, a, Money.of(50, "EUR"));
        assertThat(tx.entries())
                .containsExactly(new Entry(a, Money.of(-50, "EUR")), new Entry(settlement, Money.of(50, "EUR")));
    }

    @Test
    void rejectsUnbalancedEntries() {
        assertThatThrownBy(() -> new LedgerTransaction(
                        UUID.randomUUID(),
                        TransactionType.TRANSFER,
                        List.of(new Entry(a, Money.of(-100, "CHF")), new Entry(b, Money.of(99, "CHF")))))
                .isInstanceOf(LedgerException.class)
                .hasMessageContaining("sum to zero");
    }

    @Test
    void rejectsMixedCurrencies() {
        assertThatThrownBy(() -> new LedgerTransaction(
                        UUID.randomUUID(),
                        TransactionType.TRANSFER,
                        List.of(new Entry(a, Money.of(-100, "CHF")), new Entry(b, Money.of(100, "EUR")))))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void rejectsSingleEntry() {
        assertThatThrownBy(() -> new LedgerTransaction(
                        UUID.randomUUID(), TransactionType.TRANSFER, List.of(new Entry(a, Money.of(0 + 1, "CHF")))))
                .isInstanceOf(LedgerException.class);
    }

    @Test
    void rejectsZeroEntry() {
        assertThatThrownBy(() -> new Entry(a, Money.of(0, "CHF"))).isInstanceOf(LedgerException.class);
    }

    @Test
    void rejectsSelfTransferAndNonPositiveAmounts() {
        assertThatThrownBy(() -> LedgerTransaction.transfer(UUID.randomUUID(), a, a, Money.of(1, "CHF")))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> LedgerTransaction.transfer(UUID.randomUUID(), a, b, Money.of(0, "CHF")))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> LedgerTransaction.transfer(UUID.randomUUID(), a, b, Money.of(-5, "CHF")))
                .isInstanceOf(LedgerException.class);
    }

    @Test
    void entriesListIsImmutable() {
        var tx = LedgerTransaction.transfer(UUID.randomUUID(), a, b, Money.of(1, "CHF"));
        assertThatThrownBy(() -> tx.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
