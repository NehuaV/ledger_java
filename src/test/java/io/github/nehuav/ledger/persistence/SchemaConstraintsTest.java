package io.github.nehuav.ledger.persistence;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nehuav.ledger.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

class SchemaConstraintsTest extends IntegrationTest {

    @Autowired
    TransactionTemplate txTemplate;

    @Test
    void negativeBalanceRejectedOnOrdinaryAccount() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO accounts (id, currency, balance) VALUES (:id, 'CHF', -1)")
                        .param("id", id)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void nonZeroCachedBalanceRejectedOnSettlementAccount() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.sql(
                                "INSERT INTO accounts (id, currency, balance, allow_negative) VALUES (:id, 'JPY', 10, TRUE)")
                        .param("id", id)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void directBalanceUpdateWithoutEntriesRejected() {
        UUID account = insertAccount("CHF");
        assertThatThrownBy(() -> jdbc.sql("UPDATE accounts SET balance = 500 WHERE id = :id")
                        .param("id", account)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("entries trigger");
    }

    @Test
    void rawSqlOverdraftEntryRejectedAutomaticallyBySyncTrigger() {
        UUID unfunded = insertAccount("CHF");
        UUID recipient = insertAccount("CHF");
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                    UUID tx = insertRawTransaction("TRANSFER");
                    jdbc.sql(
                                    "INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :a, -100), (:tx, :b, 100)")
                            .param("tx", tx)
                            .param("a", unfunded)
                            .param("b", recipient)
                            .update();
                }))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void zeroAmountEntryRejected() {
        UUID account = insertAccount("CHF");
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                    UUID tx = insertRawTransaction("DEPOSIT");
                    jdbc.sql("INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :a, 0)")
                            .param("tx", tx)
                            .param("a", account)
                            .update();
                }))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void entryRequiresExistingAccount() {
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                    UUID tx = insertRawTransaction("DEPOSIT");
                    jdbc.sql("INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :a, 5)")
                            .param("tx", tx)
                            .param("a", UUID.randomUUID())
                            .update();
                }))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void secondSettlementAccountForCurrencyRejected() {
        assertThatThrownBy(
                        () -> jdbc.sql("INSERT INTO accounts (id, currency, allow_negative) VALUES (:id, 'CHF', TRUE)")
                                .param("id", UUID.randomUUID())
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void emptyTransactionWithoutEntriesRejectedAtCommit() {
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> insertRawTransaction("TRANSFER")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("at least 2 entries");
    }

    @Test
    void singleLegTransactionRejectedAtCommit() {
        UUID a = insertAccount("CHF");
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                    UUID tx = insertRawTransaction("TRANSFER");
                    jdbc.sql("INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :a, 100)")
                            .param("tx", tx)
                            .param("a", a)
                            .update();
                }))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("at least 2 entries");
    }

    @Test
    void unbalancedEntriesRejectedAtCommit() {
        UUID chfSettlement = settlementId("CHF");
        UUID customer = insertAccount("CHF");
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                    UUID tx = insertRawTransaction("DEPOSIT");
                    jdbc.sql(
                                    "INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :s, -100), (:tx, :c, 99)")
                            .param("tx", tx)
                            .param("s", chfSettlement)
                            .param("c", customer)
                            .update();
                }))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sum to zero");
    }

    @Test
    void crossCurrencyEntriesRejectedAtCommit() {
        UUID chfSettlement = settlementId("CHF");
        UUID eurCustomer = insertAccount("EUR");
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                    UUID tx = insertRawTransaction("DEPOSIT");
                    jdbc.sql(
                                    "INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :s, -100), (:tx, :c, 100)")
                            .param("tx", tx)
                            .param("s", chfSettlement)
                            .param("c", eurCustomer)
                            .update();
                }))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("currencies");
    }

    private UUID settlementId(String currency) {
        return jdbc.sql("SELECT id FROM accounts WHERE currency = :c AND allow_negative")
                .param("c", currency)
                .query(UUID.class)
                .single();
    }

    private UUID insertAccount(String currency) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO accounts (id, currency) VALUES (:id, :c)")
                .param("id", id)
                .param("c", currency)
                .update();
        return id;
    }

    private UUID insertRawTransaction(String type) {
        UUID tx = UUID.randomUUID();
        jdbc.sql("INSERT INTO transactions (id, type, idempotency_key, request_hash) VALUES (:id, :t, :id::text, 'h')")
                .param("id", tx)
                .param("t", type)
                .update();
        return tx;
    }
}
