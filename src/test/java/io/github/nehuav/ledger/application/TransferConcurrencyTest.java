package io.github.nehuav.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nehuav.ledger.domain.InsufficientFundsException;
import io.github.nehuav.ledger.domain.Money;
import io.github.nehuav.ledger.support.Concurrent;
import io.github.nehuav.ledger.support.IntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TransferConcurrencyTest extends IntegrationTest {

    @Autowired
    LedgerService ledger;

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private long balance(UUID id) {
        return ledger.getAccount(id).balance();
    }

    @Test
    void hundredConcurrentTransfersOutOfOneAccountNeverOverdraw() throws Exception {
        UUID source = ledger.createAccount("CHF").id();
        UUID target = ledger.createAccount("CHF").id();
        ledger.deposit(source, Money.of(10_000, "CHF"), key());

        // 100 transfers of 300 against 10_000: exactly 33 are affordable (33 * 300 = 9_900), leaving 100
        var results = Concurrent.run(100, i -> () -> ledger.transfer(source, target, Money.of(300, "CHF"), key()));

        long succeeded = results.stream().filter(Concurrent.Outcome::ok).count();
        long insufficient = results.stream()
                .filter(r -> r.error() instanceof InsufficientFundsException)
                .count();
        List<Throwable> unexpected = results.stream()
                .filter(r -> !r.ok() && !(r.error() instanceof InsufficientFundsException))
                .map(Concurrent.Outcome::error)
                .toList();

        assertThat(unexpected).as("no deadlocks or other errors").isEmpty();
        assertThat(results.stream().anyMatch(r -> r.error() != null && Concurrent.isDeadlock(r.error())))
                .isFalse();
        assertThat(succeeded).isEqualTo(33);
        assertThat(insufficient).isEqualTo(67);
        assertThat(balance(source)).isEqualTo(100);
        assertThat(balance(target)).isEqualTo(9_900);
    }

    @Test
    void opposingTransfersCompleteWithoutDeadlock() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        UUID b = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(100_000, "CHF"), key());
        ledger.deposit(b, Money.of(100_000, "CHF"), key());

        var results = Concurrent.run(
                200,
                i -> i % 2 == 0
                        ? () -> ledger.transfer(a, b, Money.of(10, "CHF"), key())
                        : () -> ledger.transfer(b, a, Money.of(10, "CHF"), key()));

        assertThat(results).allMatch(Concurrent.Outcome::ok);
        assertThat(balance(a)).isEqualTo(100_000);
        assertThat(balance(b)).isEqualTo(100_000);
        assertThat(jdbc.sql("SELECT count(*) FROM entries WHERE account_id IN (:ids)")
                        .param("ids", List.of(a, b))
                        .query(Long.class)
                        .single())
                .isEqualTo(2L + 400L);
    }
}
