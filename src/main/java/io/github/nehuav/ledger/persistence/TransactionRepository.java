package io.github.nehuav.ledger.persistence;

import io.github.nehuav.ledger.domain.LedgerTransaction;
import io.github.nehuav.ledger.domain.TransactionType;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TransactionRepository {

    public record StoredTransaction(UUID id, TransactionType type, String requestHash, OffsetDateTime createdAt) {}

    private final JdbcClient jdbc;

    public TransactionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Claim (client_id, idempotency_key) without triggering a unique violation that would abort the
     * Postgres transaction. Under READ COMMITTED, a concurrent duplicate waits for the first writer
     * to commit or roll back.
     */
    public Optional<OffsetDateTime> insertIfAbsent(
            LedgerTransaction tx, String clientId, String idempotencyKey, String requestHash) {
        return jdbc.sql("""
                INSERT INTO transactions (id, type, client_id, idempotency_key, request_hash)
                VALUES (:id, :type, :clientId, :key, :hash)
                ON CONFLICT (client_id, idempotency_key) DO NOTHING
                RETURNING created_at
                """)
                .param("id", tx.id())
                .param("type", tx.type().name())
                .param("clientId", clientId)
                .param("key", idempotencyKey)
                .param("hash", requestHash)
                .query(OffsetDateTime.class)
                .optional();
    }

    public Optional<StoredTransaction> findByKey(String clientId, String idempotencyKey) {
        return jdbc.sql("""
                SELECT id, type, request_hash, created_at
                FROM transactions
                WHERE client_id = :clientId AND idempotency_key = :key
                """)
                .param("clientId", clientId)
                .param("key", idempotencyKey)
                .query((rs, i) -> new StoredTransaction(
                        rs.getObject("id", UUID.class),
                        TransactionType.valueOf(rs.getString("type")),
                        rs.getString("request_hash"),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .optional();
    }
}
