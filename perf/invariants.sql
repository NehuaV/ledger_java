-- Accounting invariants. Prints one row per check; every value must be 0.
SELECT 'entries_sum_nonzero' AS check, COALESCE(SUM(amount), 0) AS violations FROM entries
UNION ALL
SELECT 'unbalanced_transactions', count(*) FROM (
    SELECT transaction_id FROM entries GROUP BY transaction_id HAVING SUM(amount) <> 0) t
UNION ALL
SELECT 'transactions_without_entries', count(*) FROM transactions t
    WHERE NOT EXISTS (SELECT 1 FROM entries e WHERE e.transaction_id = t.id)
UNION ALL
SELECT 'balance_differs_from_entries', count(*) FROM accounts a
    WHERE NOT a.allow_negative
      AND a.balance <> COALESCE((SELECT SUM(e.amount) FROM entries e WHERE e.account_id = a.id), 0)
UNION ALL
SELECT 'negative_non_settlement_balance', count(*) FROM accounts WHERE NOT allow_negative AND balance < 0;
