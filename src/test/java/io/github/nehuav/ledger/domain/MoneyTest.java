package io.github.nehuav.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void addsSameCurrency() {
        assertThat(Money.of(5, "CHF").plus(Money.of(7, "CHF"))).isEqualTo(Money.of(12, "CHF"));
    }

    @Test
    void rejectsDifferentCurrency() {
        assertThatThrownBy(() -> Money.of(5, "CHF").plus(Money.of(7, "EUR")))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void rejectsMalformedOrUnknownIsoCurrency() {
        assertThatThrownBy(() -> Money.of(1, "chf")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.of(1, "CHFX")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.of(1, "ZZZ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.of(1, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exposesIso4217FractionDigits() {
        assertThat(Money.of(100, "CHF").fractionDigits()).isEqualTo(2);
        assertThat(Money.of(100, "JPY").fractionDigits()).isEqualTo(0);
        assertThat(Money.of(1000, "KWD").fractionDigits()).isEqualTo(3);
    }

    @Test
    void overflowIsNotSilent() {
        assertThatThrownBy(() -> Money.of(Long.MAX_VALUE, "CHF").plus(Money.of(1, "CHF")))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> Money.of(Long.MIN_VALUE, "CHF").negate()).isInstanceOf(LedgerException.class);
    }
}
