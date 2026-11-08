package io.github.nehuav.ledger.persistence;

import io.github.nehuav.ledger.domain.AccountEntry;
import io.github.nehuav.ledger.domain.Entry;
import io.github.nehuav.ledger.domain.Money;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EntryRepository {

    private static final String INSERT_SQL =
            "INSERT INTO entries (transaction_id, account_id, amount) VALUES (:tx, :account, :amount)";

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate batchJdbc;

    public EntryRepository(JdbcClient jdbc, NamedParameterJdbcTemplate batchJdbc) {
        this.jdbc = jdbc;
        this.batchJdbc = batchJdbc;
    }

    public void insertAll(UUID transactionId, List<Entry> entries) {
        SqlParameterSource[] batch = entries.stream()
                .map(entry -> new MapSqlParameterSource()
                        .addValue("tx", transactionId)
                        .addValue("account", entry.accountId())
                        .addValue("amount", entry.amount().minorUnits()))
                .toArray(SqlParameterSource[]::new);
        batchJdbc.batchUpdate(INSERT_SQL, batch);
    }

    public List<AccountEntry> findByAccount(UUID accountId, long beforeId, int limit) {
        return jdbc.sql("""
                SELECT id, transaction_id, account_id, amount, created_at
                FROM entries
                WHERE account_id = :account AND id < :before
                ORDER BY id DESC
                LIMIT :limit
                """)
                .param("account", accountId)
                .param("before", beforeId)
                .param("limit", limit)
                .query((rs, i) -> new AccountEntry(
                        rs.getLong("id"),
                        rs.getObject("transaction_id", UUID.class),
                        rs.getObject("account_id", UUID.class),
                        rs.getLong("amount"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
    }

    public List<Entry> findByTransaction(UUID transactionId) {
        return jdbc.sql("""
                SELECT e.account_id, e.amount, a.currency
                FROM entries e JOIN accounts a ON a.id = e.account_id
                WHERE e.transaction_id = :tx
                ORDER BY e.id
                """)
                .param("tx", transactionId)
                .query((rs, i) -> new Entry(
                        rs.getObject("account_id", UUID.class),
                        Money.of(rs.getLong("amount"), rs.getString("currency"))))
                .list();
    }
}
