# Design Notes

Short notes on the main choices I made while building this and why I picked them.

## 1. Accounting model and schema

- **Integer minor units (`long` / `BIGINT`)**: avoids floating-point bugs completely and skips `BigDecimal` scale/rounding boilerplate since this ledger never mixes currencies inside a single transaction. Additions and negations use `Math.addExact` / `Math.negateExact` so overflows throw instead of wrapping around. Currency codes are validated with `java.util.Currency.getInstance(...)` rather than only checking `[A-Z]{3}`.
- **Signed `entries.amount` column**: positive means credit (increases account balance), negative means debit. Every balance check in Java and SQL is just `SUM(amount) = 0`, and there is no way for a row to have both a debit and a credit value set at the same time.
- **Settlement accounts**: deposits and withdrawals still need to balance to zero, so `V2__invariants_and_settlement.sql` seeds one internal settlement account (`allow_negative = TRUE`) per currency (`CHF`, `EUR`, `USD`, `GBP`), with a partial unique index guaranteeing only one per currency.
  - Customer accounts cache `balance` (`balance >= 0`) so reads and overdraft checks are fast.
  - Settlement accounts stay at `balance = 0` on the `accounts` table and are never locked with `FOR UPDATE`. If every CHF deposit updated the same settlement row, deposits would serialize behind a single lock. Instead, `LedgerService.getSettlementBalance(currency)` computes it from `SUM(entries.amount)` when needed. Public endpoints treat settlement accounts as hidden/disallowed (`404` on `GET`, `400` on money ops).
- **Schema details**: `currency` is `TEXT` with a regex check instead of `CHAR(3)` (avoids blank-padding surprises). `entries` uses `BIGSERIAL` IDs for cursor pagination and has two indexes: `(account_id, id)` for account history and sums, and `(transaction_id) INCLUDE (account_id, amount)` so replay lookups and balance checks can run straight from the index.

## 2. Why `JdbcClient` instead of JPA

I wanted to see the exact SQL and locking behavior rather than fight Hibernate's entity lifecycle and first-level cache. Statements like `SELECT ... ORDER BY id FOR UPDATE` and `INSERT ... ON CONFLICT DO NOTHING RETURNING created_at` are simple in SQL, and because a Postgres trigger updates `accounts.balance`, an ORM cache would easily hold stale snapshots. `EntryRepository.insertAll` batches all entry legs with `NamedParameterJdbcTemplate.batchUpdate` and PgJDBC's `reWriteBatchedInserts=true`, so both legs go over in one round trip.

## 3. Postgres triggers (`V2__invariants_and_settlement.sql`)

Even if someone bypasses Java and runs raw SQL, the database enforces the main rules itself:

1. `entries_immutable` (`BEFORE UPDATE OR DELETE ON entries`): blocks edits and deletes so entries stay append-only (`TRUNCATE` still works in tests because row triggers don't run on it).
2. `entries_sync_balance` (`AFTER INSERT ON entries`): updates `accounts.balance` for customer accounts inside the same statement, saving a round trip and preventing balance drift.
3. `accounts_balance_protected` (`BEFORE UPDATE OF balance ON accounts WHEN (pg_trigger_depth() = 0)`): rejects direct manual updates to `balance`; only updates fired by `entries_sync_balance` (depth 1) are allowed.
4. `transactions_must_balance` and `entries_must_balance` (`DEFERRABLE INITIALLY DEFERRED`): checked at `COMMIT` because the `transactions` row is inserted before its `entries`. Verifies at least 2 legs, one currency across all legs (`MIN(currency) IS DISTINCT FROM MAX(currency)`), and `SUM(amount) = 0`.
   - The `tx_entries` CTE uses `MATERIALIZED` so PL/pgSQL doesn't accidentally cache a sequential-scan plan when the table is empty (like right after a `TRUNCATE`).
   - A transaction-local setting (`ledger.last_checked_tx`) skips duplicate checks, since inserting 1 transaction + 2 entries fires the deferred trigger 3 times for the same `tx_id`.

## 4. Concurrency and idempotency

- **Why `READ COMMITTED`**: under `REPEATABLE READ`, if two requests with the same `Idempotency-Key` arrive together, the second blocks on `ON CONFLICT DO NOTHING` until the first commits, and then its follow-up `SELECT` still uses its older snapshot and sees nothing. Under `READ COMMITTED`, the `SELECT` gets a fresh snapshot and reliably finds the committed row. If the first writer rolls back (for example, `InsufficientFundsException`), Postgres wakes up the second writer and lets it insert instead.
- **Deadlock avoidance**: `AccountRepository.lockCustomerAccountsForUpdate` locks all customer accounts in one query with `ORDER BY id FOR UPDATE`. So `A -> B` and `B -> A` always grab the smaller UUID first and never deadlock. Locking before inserting entries also means `entries_sync_balance` only updates rows we already hold locks on.
- **Pessimistic vs optimistic locking**: hot accounts get hit hard in payment workloads. With `@Version`, 20 concurrent debits on one account means 19 failures and retries; `FOR UPDATE` just queues them briefly and executes each once.
- **Idempotency keys**: unique on `(client_id, idempotency_key)` using `X-Client-Id` (default `"default"`). `RequestHash` prefixes every field with its length (`<len>:<value>;`) before hashing with SHA-256 so values with separators can't collide. Rejected requests roll back the whole transaction so failed attempts don't burn a key. Replays rebuild the response from the actual `entries` rows instead of storing a JSON blob.
- **Timeouts**: `application.properties` sets `lock_timeout = '2s'`, `statement_timeout = '5s'`, `idle_in_transaction_session_timeout = '10s'`, and Hikari `connection-timeout = 10000`. Lock/query/pool timeouts return `503` with `Retry-After: 1` so one stuck account doesn't clog the whole pool.

## 5. Runtime, API, and errors

- **Java 25 + virtual threads**: requests are short blocking JDBC calls, so `spring.threads.virtual.enabled=true` lets Tomcat park waiting callers cheaply while HikariCP (`DB_POOL_SIZE=20`) caps active Postgres connections.
- **Build & container**: `-Xlint:all,-serial` with `-Werror` and Spotless (`palantir-java-format`). The `Dockerfile` uses layered Spring Boot extraction and runs as non-root user `ledger` with a readiness `HEALTHCHECK` on `/actuator/health/readiness`.
- **Pagination**: `GET /accounts/{id}/entries` uses keyset pagination (`id < :beforeId`) instead of `OFFSET`, querying `limit + 1` rows so `nextBeforeId` is `null` on the exact last page.
- **Status codes** (RFC 9457 `ProblemDetail` via `ApiExceptionHandler`):
  - `400`: invalid JSON, missing `Idempotency-Key`, validation errors, unsupported or mismatched currency, self-transfer, overflow, or targeting a settlement account.
  - `404`: unknown customer account (or hidden settlement UUID).
  - `409`: insufficient funds (valid request, might succeed later once funded).
  - `422`: same `Idempotency-Key` reused with a different request payload.
  - `503`: lock/query/pool timeout, with `Retry-After: 1`.
- **Correlation IDs & metrics**: `CorrelationIdFilter` validates or generates `X-Request-Id` with `ThreadLocalRandom`, puts it in MDC (`[req:...]`), and echoes it on the response. `ledger.transactions` is tagged by `type` and `outcome` (`committed`, `replayed`, `rejected`, `error`); `committed` and `replayed` increment in `TransactionSynchronization.afterCommit()` so rolled-back commits aren't counted.

## 6. Testing and benchmarks

`./gradlew check` runs against a shared Postgres 17 Testcontainer:

- `ArchitectureTest`: parses compiled `.class` files with Java 25's `java.lang.classfile` API to make sure `domain` only imports `java.*`/`domain.*`, `api` skips `persistence`, etc.
- Pure unit tests (`MoneyTest`, `AccountStateTest`, `LedgerTransactionTest`).
- DB constraint/trigger tests (`SchemaConstraintsTest`, `EntryImmutabilityTest`) issuing raw SQL directly against Postgres.
- Concurrency tests using `Concurrent.run` (virtual threads released together on a `CountDownLatch`): 100-way overdraft race, 200-way opposing transfers, 50-way same-key replay race, and 20-way conflicting-payload race.
- `LedgerInvariantPropertyTest` (`jqwik`): runs 40 random sequences of up to 30 ops with a small pool of keys, then checks global zero-sum, per-transaction balance, non-negative customer balances, and `balance == SUM(entries)`.

For load testing, `perf/k6/ledger.js` uses `constant-arrival-rate` so slow responses show up as latency/dropped iterations rather than slowing the generator down. `409` counts as an expected business result; anything unexpected increments `wrong_result`. For `max_rps`, `perf/run.sh` seeds 1,000 accounts once, doubles the rate starting from 500/s until a probe fails (`wrong == 0`, `< 1%` errors, `p99 <= 200 ms`, `>= 95%` achieved), and then binary-searches down to 100/s precision. After each run, `perf/invariants.sql` checks that nothing broke.

GitHub Actions (`.github/workflows/ci.yml`) runs `./gradlew build --no-daemon` and a 30s k6 smoke test (`./perf/run.sh smoke`) on every push and PR; full benchmarks can be triggered manually with `full_perf: true`.
