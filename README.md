# Payment Ledger

A small double-entry payment API written with Java 25, Spring Boot 4.2, and PostgreSQL 17.

I built this in my free time to actually understand how payment backends avoid overdrafts, deadlocks, and duplicate transfers when lots of requests hit the same account at once. Everything uses plain SQL through Spring's `JdbcClient` plus a few Postgres triggers instead of JPA/Hibernate, so it is easy to see what queries and locks run on every request.

## Running it

### Run the tests

Needs Docker (Testcontainers starts Postgres 17 automatically; Gradle handles JDK 25):

```bash
./gradlew check
```

If Spotless complains about formatting:

```bash
./gradlew spotlessApply
```

### Run locally

```bash
docker compose up -d postgres
./gradlew bootRun
```

Quick walkthrough with `curl` (create two CHF accounts, deposit 100.00 CHF, transfer 25.00 CHF):

```bash
A=$(curl -s -X POST http://localhost:8080/accounts \
  -H 'Content-Type: application/json' \
  -d '{"currency":"CHF"}' | sed -E 's/.*"id":"([^"]+)".*/\1/')

B=$(curl -s -X POST http://localhost:8080/accounts \
  -H 'Content-Type: application/json' \
  -d '{"currency":"CHF"}' | sed -E 's/.*"id":"([^"]+)".*/\1/')

curl -s -X POST "http://localhost:8080/accounts/$A/deposits" \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: dep-1' \
  -d '{"amount":10000,"currency":"CHF"}'

curl -i -X POST http://localhost:8080/transfers \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: tx-1' \
  -d "{\"fromAccountId\":\"$A\",\"toAccountId\":\"$B\",\"amount\":2500,\"currency\":\"CHF\"}"
```

Amounts are in integer minor units (so `10000` is `100.00 CHF` / 10000 rappen). If you send the same transfer again with `Idempotency-Key: tx-1`, you get back the original transaction with `Idempotent-Replayed: true`. If you reuse `tx-1` with a different body or on another endpoint, it returns `422`.

## Endpoints

| Endpoint | Required header | Status | What it does |
|---|---|---|---|
| `POST /accounts` | - | `201` | Create a customer account (`{"currency": "CHF"}`) |
| `GET /accounts/{id}` | - | `200` | Get account currency and current balance |
| `GET /accounts/{id}/entries` | - | `200` | Entry history with cursor pagination (`beforeId`, `limit` 1..200) |
| `POST /accounts/{id}/deposits` | `Idempotency-Key` | `200` | Deposit into an account (offset by the currency settlement account) |
| `POST /accounts/{id}/withdrawals` | `Idempotency-Key` | `200` | Withdraw from an account (offset by the currency settlement account) |
| `POST /transfers` | `Idempotency-Key` | `200` | Move funds between two accounts of the same currency |

Supported currencies right now: `CHF`, `EUR`, `USD`, `GBP`.

Optional headers: `X-Client-Id` (scopes idempotency keys per caller, defaults to `default`) and `X-Request-Id` (echoed back and added to log lines).

## How the code is laid out

- `domain`: plain Java records (`Money`, `Entry`, `AccountEntry`, `AccountState`, `LedgerTransaction`) and sealed exceptions. No Spring or DB imports (`ArchitectureTest` checks the compiled `.class` files with Java 25's classfile API).
- `persistence`: SQL repositories using `JdbcClient` and `NamedParameterJdbcTemplate` batch inserts.
- `application`: `LedgerService` (the only `@Transactional` boundary), request hashing, idempotency context, and a `ledger.transactions` Micrometer counter incremented after commit.
- `api` and `api.dto`: REST controllers, validation DTOs, request-id filter, and `ProblemDetail` error mapping.
- `src/main/resources/db/migration`: Flyway migrations for tables, indexes, seeded settlement accounts, and triggers.

I wrote down the main design choices and trade-offs in [`docs/notes.md`](docs/notes.md).

## Load test (k6)

There is a small Docker Compose + k6 setup to hammer the API and run `perf/invariants.sql` after every scenario:

```bash
./perf/run.sh                           # transfers_uniform, transfers_hot, mixed, retries, max_rps
./perf/run.sh max_rps                   # bracket + binary search for max transfer RPS
MAX_RPS_EXEC=deposits ./perf/run.sh max_rps
./perf/run.sh smoke                     # quick 30s CI check
```

Local run on my laptop with Docker Desktop given **10 CPUs and ~23.4 GiB RAM**, sharing resources across `postgres:17`, the app container (`DB_POOL_SIZE=20`, `VIRTUAL_THREADS=true`), and `grafana/k6`. Every run passed `perf/invariants.sql` with `0` violations and `0` dropped iterations on the fixed-rate scenarios.

Fixed rate (`200 req/s`, `60s`, `1,000` CHF accounts):

| Scenario | Operation | RPS | Med (ms) | p95 (ms) | p99 (ms) |
|---|---|---:|---:|---:|---:|
| `transfers_uniform` | `transfer` | 196.7 | 1.4 | 2.5 | 4.5 |
| `transfers_hot` | `transfer` | 198.5 | 1.5 | 2.6 | 4.9 |
| `mixed` | `transfer` | 117.4 | 1.4 | 2.5 | 5.4 |
|  | `deposit` | 31.5 | 1.5 | 2.7 | 5.0 |
|  | `withdraw` | 30.6 | 1.5 | 2.8 | 4.6 |
|  | `read` | 19.1 | 0.6 | 1.1 | 2.4 |
| `retries` | `transfer` | 198.7 | 1.4 | 2.3 | 3.9 |
|  | `transfer_retry` | 39.9 | 0.8 | 1.3 | 2.1 |

Max sustainable rate (`8s` isolated probes, `>= 95%` achieved, `p99 <= 200 ms`, `100/s` step):

| Workload | Max offered | Achieved RPS | Med (ms) | p95 (ms) | p99 (ms) |
|---|---:|---:|---:|---:|---:|
| Uniform transfers | 7,750/s | 7,744.0 | 1.6 | 97.0 | 146.8 |
| Deposits | 7,850/s | 7,846.1 | 2.3 | 81.5 | 121.2 |

## What I left out

No auth, no FX conversion, no two-phase holds/authorizations, no value-date vs booking-date split, and no TTL/partitioning on idempotency keys. It is meant to be a clean, readable single-node ledger rather than a full banking core.

## License

[MIT](LICENSE)
