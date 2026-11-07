CREATE TABLE accounts (
    id             UUID PRIMARY KEY,
    currency       TEXT NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    balance        BIGINT NOT NULL DEFAULT 0,
    allow_negative BOOLEAN NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK ((NOT allow_negative AND balance >= 0) OR (allow_negative AND balance = 0))
);

CREATE UNIQUE INDEX accounts_one_settlement_per_currency
    ON accounts (currency)
    WHERE allow_negative;

CREATE TABLE transactions (
    id              UUID PRIMARY KEY,
    type            TEXT NOT NULL CHECK (type IN ('DEPOSIT', 'WITHDRAWAL', 'TRANSFER')),
    client_id       TEXT NOT NULL DEFAULT 'default' CHECK (length(btrim(client_id)) BETWEEN 1 AND 128),
    idempotency_key TEXT NOT NULL CHECK (length(btrim(idempotency_key)) BETWEEN 1 AND 255),
    request_hash    TEXT NOT NULL CHECK (length(request_hash) > 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (client_id, idempotency_key)
);

CREATE TABLE entries (
    id             BIGSERIAL PRIMARY KEY,
    transaction_id UUID NOT NULL REFERENCES transactions (id) ON DELETE RESTRICT,
    account_id     UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    amount         BIGINT NOT NULL CHECK (amount <> 0),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX entries_account_id_id_idx ON entries (account_id, id);
CREATE INDEX entries_transaction_id_idx ON entries (transaction_id) INCLUDE (account_id, amount);
