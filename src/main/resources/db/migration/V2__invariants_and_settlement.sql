INSERT INTO accounts (id, currency, balance, allow_negative) VALUES
    ('00000000-0000-0000-0000-0000000000c1', 'CHF', 0, TRUE),
    ('00000000-0000-0000-0000-0000000000e1', 'EUR', 0, TRUE),
    ('00000000-0000-0000-0000-0000000000d1', 'USD', 0, TRUE),
    ('00000000-0000-0000-0000-0000000000b1', 'GBP', 0, TRUE);

CREATE FUNCTION forbid_entry_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'ledger entries are immutable (% on entries)', TG_OP
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER entries_immutable
    BEFORE UPDATE OR DELETE ON entries
    FOR EACH ROW EXECUTE FUNCTION forbid_entry_mutation();

CREATE FUNCTION forbid_direct_balance_update() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'accounts.balance is maintained exclusively by entries trigger'
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER accounts_balance_protected
    BEFORE UPDATE OF balance ON accounts
    FOR EACH ROW
    WHEN (pg_trigger_depth() = 0)
    EXECUTE FUNCTION forbid_direct_balance_update();

CREATE FUNCTION sync_customer_account_balance() RETURNS trigger AS $$
BEGIN
    UPDATE accounts
       SET balance = balance + NEW.amount
     WHERE id = NEW.account_id
       AND NOT allow_negative;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER entries_sync_balance
    AFTER INSERT ON entries
    FOR EACH ROW EXECUTE FUNCTION sync_customer_account_balance();

CREATE FUNCTION assert_transaction_balanced(tx_id UUID) RETURNS void AS $$
DECLARE
    leg_count      INT;
    net_amount     BIGINT;
    multi_currency BOOLEAN;
BEGIN
    IF current_setting('ledger.last_checked_tx', true) = tx_id::text THEN
        RETURN;
    END IF;
    PERFORM set_config('ledger.last_checked_tx', tx_id::text, true);

    WITH tx_entries AS MATERIALIZED (
        SELECT account_id, amount
          FROM entries
         WHERE transaction_id = tx_id
    )
    SELECT count(*),
           COALESCE(SUM(te.amount), 0),
           COALESCE(MIN(a.currency) IS DISTINCT FROM MAX(a.currency), FALSE)
      INTO leg_count, net_amount, multi_currency
      FROM tx_entries te
      JOIN accounts a ON a.id = te.account_id;

    IF leg_count < 2 THEN
        RAISE EXCEPTION 'transaction % must have at least 2 entries, found %', tx_id, leg_count
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;

    IF multi_currency THEN
        RAISE EXCEPTION 'transaction % entries span multiple currencies', tx_id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;

    IF net_amount <> 0 THEN
        RAISE EXCEPTION 'transaction % entries do not sum to zero (net %)', tx_id, net_amount
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
END;
$$ LANGUAGE plpgsql;

CREATE FUNCTION check_transaction_has_balanced_entries() RETURNS trigger AS $$
BEGIN
    PERFORM assert_transaction_balanced(NEW.id);
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE FUNCTION check_entry_transaction_balanced() RETURNS trigger AS $$
BEGIN
    PERFORM assert_transaction_balanced(NEW.transaction_id);
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER transactions_must_balance
    AFTER INSERT ON transactions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_transaction_has_balanced_entries();

CREATE CONSTRAINT TRIGGER entries_must_balance
    AFTER INSERT ON entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_entry_transaction_balanced();
