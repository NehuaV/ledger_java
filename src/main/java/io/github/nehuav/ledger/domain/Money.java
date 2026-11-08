package io.github.nehuav.ledger.domain;

import java.util.Currency;
import java.util.regex.Pattern;

/** Minor-unit amount for an ISO-4217 currency (e.g. rappen for CHF, yen for JPY). */
public record Money(long minorUnits, String currency) {

    private static final Pattern CODE_FORMAT = Pattern.compile("[A-Z]{3}");

    public Money {
        requireIsoCurrency(currency);
    }

    static String requireIsoCurrency(String currency) {
        if (currency == null || !CODE_FORMAT.matcher(currency).matches()) {
            throw new IllegalArgumentException("currency must be a 3-letter uppercase ISO-4217 code: " + currency);
        }
        try {
            Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown ISO-4217 currency code: " + currency, e);
        }
        return currency;
    }

    public static Money of(long minorUnits, String currency) {
        return new Money(minorUnits, currency);
    }

    public int fractionDigits() {
        return Currency.getInstance(currency).getDefaultFractionDigits();
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        try {
            return new Money(Math.addExact(minorUnits, other.minorUnits), currency);
        } catch (ArithmeticException e) {
            throw new DomainValidationException("monetary amount overflows 64-bit minor units");
        }
    }

    public Money negate() {
        try {
            return new Money(Math.negateExact(minorUnits), currency);
        } catch (ArithmeticException e) {
            throw new DomainValidationException("monetary amount overflows 64-bit minor units");
        }
    }

    public boolean isZero() {
        return minorUnits == 0;
    }

    public boolean isPositive() {
        return minorUnits > 0;
    }

    public void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new CurrencyMismatchException(currency, other.currency);
        }
    }
}
