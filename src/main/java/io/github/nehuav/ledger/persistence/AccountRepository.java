package io.github.nehuav.ledger.persistence;

import io.github.nehuav.ledger.domain.AccountState;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {

    private final JdbcClient jdbc;

    public AccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, String currency) {
        jdbc.sql("INSERT INTO accounts (id, currency) VALUES (:id, :currency)")
                .param("id", id)
                .param("currency", currency)
                .update();
    }

    public Optional<AccountState> findCustomer(UUID id) {
        return jdbc.sql("""
                SELECT id, currency, balance, allow_negative
                FROM accounts
                WHERE id = :id AND NOT allow_negative
                """).param("id", id).query(AccountRepository::map).optional();
    }

    public boolean isSettlementAccount(UUID id) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT EXISTS (SELECT 1 FROM accounts WHERE id = :id AND allow_negative)")
                .param("id", id)
                .query(Boolean.class)
                .single());
    }

    public Optional<AccountState> findSettlement(String currency) {
        return jdbc.sql("""
                SELECT id, currency, 0 AS balance, allow_negative
                FROM accounts
                WHERE currency = :currency AND allow_negative
                """)
                .param("currency", currency)
                .query(AccountRepository::map)
                .optional();
    }

    public Optional<Long> deriveSettlementBalance(String currency) {
        return jdbc.sql("""
                SELECT COALESCE((SELECT SUM(e.amount) FROM entries e WHERE e.account_id = a.id), 0)
                FROM accounts a
                WHERE a.currency = :currency AND a.allow_negative
                """).param("currency", currency).query(Long.class).optional();
    }

    /** Lock customer accounts in UUID order so opposite transfers (A->B and B->A) don't deadlock. */
    public List<AccountState> lockCustomerAccountsForUpdate(Collection<UUID> ids) {
        return jdbc.sql("""
                SELECT id, currency, balance, allow_negative
                FROM accounts
                WHERE id IN (:ids) AND NOT allow_negative
                ORDER BY id
                FOR UPDATE
                """).param("ids", ids).query(AccountRepository::map).list();
    }

    private static AccountState map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new AccountState(
                rs.getObject("id", UUID.class),
                rs.getString("currency"),
                rs.getLong("balance"),
                rs.getBoolean("allow_negative"));
    }
}
