package io.github.nehuav.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nehuav.ledger.LedgerApplication;
import io.github.nehuav.ledger.domain.LedgerException;
import io.github.nehuav.ledger.domain.Money;
import io.github.nehuav.ledger.support.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.lifecycle.BeforeTry;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

class LedgerInvariantPropertyTest {

    private static final class Holder {
        static final ConfigurableApplicationContext CONTEXT = SpringApplication.from(LedgerApplication::main)
                .with(TestcontainersConfiguration.class)
                .run("--server.port=0", "--spring.main.web-application-type=none")
                .getApplicationContext();
    }

    enum Kind {
        DEPOSIT,
        WITHDRAWAL,
        TRANSFER
    }

    record Op(Kind kind, int from, int to, long amount, int keyIndex) {}

    private final LedgerService ledger = Holder.CONTEXT.getBean(LedgerService.class);
    private final JdbcClient jdbc = Holder.CONTEXT.getBean(JdbcClient.class);
    private final List<UUID> accounts = new ArrayList<>();
    private final String runId = UUID.randomUUID().toString();

    @BeforeTry
    void reset() {
        jdbc.sql("TRUNCATE entries, transactions").update();
        jdbc.sql("DELETE FROM accounts WHERE NOT allow_negative").update();
        accounts.clear();
        for (String currency : List.of("CHF", "CHF", "EUR", "EUR")) {
            accounts.add(ledger.createAccount(currency).id());
        }
    }

    @Provide
    Arbitrary<Op> ops() {
        return Arbitraries.integers()
                .between(0, 2)
                .flatMap(k -> Arbitraries.integers()
                        .between(0, 3)
                        .flatMap(from -> Arbitraries.integers()
                                .between(0, 3)
                                .flatMap(to -> Arbitraries.longs()
                                        .between(1, 500)
                                        .flatMap(amount -> Arbitraries.integers()
                                                .between(0, 11)
                                                .map(key -> new Op(Kind.values()[k], from, to, amount, key))))));
    }

    @Property(tries = 40)
    void booksAlwaysBalance(@ForAll @Size(max = 30) List<@From("ops") Op> ops) {
        for (Op op : ops) {
            try {
                apply(op);
            } catch (LedgerException | ApplicationException | IllegalArgumentException expectedRejection) {
                // overdraft, self-transfer, currency mismatch, conflicting key reuse
            }
        }

        assertThat(scalar("SELECT COALESCE(SUM(amount), 0) FROM entries"))
                .as("all entries sum to zero")
                .isZero();
        assertThat(scalar("""
                SELECT count(*) FROM (
                    SELECT transaction_id FROM entries GROUP BY transaction_id HAVING SUM(amount) <> 0
                ) t""")).as("every transaction balances").isZero();
        assertThat(scalar("SELECT count(*) FROM accounts WHERE NOT allow_negative AND balance < 0"))
                .as("no ordinary account is negative")
                .isZero();
        assertThat(scalar("""
                SELECT count(*) FROM accounts a
                WHERE NOT a.allow_negative
                  AND a.balance <> COALESCE((SELECT SUM(e.amount) FROM entries e WHERE e.account_id = a.id), 0)""")).as("cached balance equals sum of entries").isZero();
    }

    private void apply(Op op) {
        String key = runId + "-" + op.keyIndex();
        UUID from = accounts.get(op.from());
        UUID to = accounts.get(op.to());
        String currency = op.from() < 2 ? "CHF" : "EUR";
        Money money = Money.of(op.amount(), currency);
        switch (op.kind()) {
            case DEPOSIT -> ledger.deposit(from, money, key);
            case WITHDRAWAL -> ledger.withdraw(from, money, key);
            case TRANSFER -> ledger.transfer(from, to, money, key);
        }
    }

    private long scalar(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }
}
