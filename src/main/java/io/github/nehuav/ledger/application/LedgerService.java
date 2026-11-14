package io.github.nehuav.ledger.application;

import io.github.nehuav.ledger.domain.AccountEntry;
import io.github.nehuav.ledger.domain.AccountState;
import io.github.nehuav.ledger.domain.Entry;
import io.github.nehuav.ledger.domain.LedgerException;
import io.github.nehuav.ledger.domain.LedgerTransaction;
import io.github.nehuav.ledger.domain.Money;
import io.github.nehuav.ledger.persistence.AccountRepository;
import io.github.nehuav.ledger.persistence.EntryRepository;
import io.github.nehuav.ledger.persistence.TransactionRepository;
import io.github.nehuav.ledger.persistence.TransactionRepository.StoredTransaction;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class LedgerService {

    private record PostingCommand(
            LedgerTransaction tx,
            Set<UUID> customerIds,
            @Nullable AccountState knownSettlement,
            IdempotencyContext idempotency,
            String requestHash) {}

    private final AccountRepository accounts;
    private final EntryRepository entries;
    private final TransactionRepository transactions;
    private final MeterRegistry meters;

    public LedgerService(
            AccountRepository accounts,
            TransactionRepository transactions,
            EntryRepository entries,
            MeterRegistry meters) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.meters = meters;
    }

    @Transactional
    public AccountState createAccount(String currency) {
        settlementFor(currency);
        UUID id = UUID.randomUUID();
        accounts.insert(id, currency);
        return new AccountState(id, currency, 0L, false);
    }

    @Transactional(readOnly = true)
    public AccountState getAccount(UUID id) {
        return accounts.findCustomer(id).orElseThrow(() -> new AccountNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public long getSettlementBalance(String currency) {
        return accounts.deriveSettlementBalance(currency).orElseThrow(() -> new UnsupportedCurrencyException(currency));
    }

    @Transactional(readOnly = true)
    public List<AccountEntry> history(UUID accountId, @Nullable Long beforeId, int limit) {
        if (beforeId != null && beforeId <= 0) {
            throw new IllegalArgumentException("beforeId must be positive");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }

        getAccount(accountId);

        return entries.findByAccount(accountId, beforeId == null ? Long.MAX_VALUE : beforeId, limit);
    }

    @Transactional
    public PostedTransaction deposit(UUID accountId, Money amount, String idempotencyKey) {
        return deposit(accountId, amount, IdempotencyContext.ofDefaultClient(idempotencyKey));
    }

    @Transactional
    public PostedTransaction deposit(UUID accountId, Money amount, IdempotencyContext idempotency) {
        AccountState settlement = settlementFor(amount.currency());

        var tx = LedgerTransaction.deposit(UUID.randomUUID(), settlement.id(), accountId, amount);
        String hash = RequestHash.of("DEPOSIT", accountId, amount.minorUnits(), amount.currency());

        return post(new PostingCommand(tx, Set.of(accountId), settlement, idempotency, hash));
    }

    @Transactional
    public PostedTransaction withdraw(UUID accountId, Money amount, String idempotencyKey) {
        return withdraw(accountId, amount, IdempotencyContext.ofDefaultClient(idempotencyKey));
    }

    @Transactional
    public PostedTransaction withdraw(UUID accountId, Money amount, IdempotencyContext idempotency) {
        AccountState settlement = settlementFor(amount.currency());

        var tx = LedgerTransaction.withdrawal(UUID.randomUUID(), settlement.id(), accountId, amount);
        String hash = RequestHash.of("WITHDRAWAL", accountId, amount.minorUnits(), amount.currency());

        return post(new PostingCommand(tx, Set.of(accountId), settlement, idempotency, hash));
    }

    @Transactional
    public PostedTransaction transfer(UUID from, UUID to, Money amount, String idempotencyKey) {
        return transfer(from, to, amount, IdempotencyContext.ofDefaultClient(idempotencyKey));
    }

    @Transactional
    public PostedTransaction transfer(UUID from, UUID to, Money amount, IdempotencyContext idempotency) {
        var tx = LedgerTransaction.transfer(UUID.randomUUID(), from, to, amount);
        String hash = RequestHash.of("TRANSFER", from, to, amount.minorUnits(), amount.currency());

        return post(new PostingCommand(tx, Set.of(from, to), null, idempotency, hash));
    }

    private AccountState settlementFor(String currency) {
        return accounts.findSettlement(currency).orElseThrow(() -> new UnsupportedCurrencyException(currency));
    }

    private PostedTransaction post(PostingCommand cmd) {
        LedgerTransaction tx = cmd.tx();
        IdempotencyContext idem = cmd.idempotency();

        try {
            Optional<OffsetDateTime> claimed =
                    transactions.insertIfAbsent(tx, idem.clientId(), idem.key(), cmd.requestHash());

            if (claimed.isEmpty()) {
                PostedTransaction replayed = replay(idem, cmd.requestHash());
                recordAfterCommit(tx.type().name(), "replayed");
                return replayed;
            }

            Map<UUID, AccountState> states = new HashMap<>();
            if (cmd.knownSettlement() != null) {
                states.put(cmd.knownSettlement().id(), cmd.knownSettlement());
            }
            for (AccountState locked : accounts.lockCustomerAccountsForUpdate(cmd.customerIds())) {
                states.put(locked.id(), locked);
            }
            for (UUID requiredId : cmd.customerIds()) {
                if (!states.containsKey(requiredId)) {
                    if (accounts.isSettlementAccount(requiredId)) {
                        throw new SettlementAccountAccessException(requiredId);
                    }
                    throw new AccountNotFoundException(requiredId);
                }
            }

            for (Entry entry : tx.entries()) {
                AccountState current = Objects.requireNonNull(
                        states.get(entry.accountId()), () -> "missing locked state for " + entry.accountId());
                states.put(entry.accountId(), current.apply(entry));
            }

            // Balances update via the entries_sync_balance trigger when entries are inserted.
            entries.insertAll(tx.id(), tx.entries());

            recordAfterCommit(tx.type().name(), "committed");
            return new PostedTransaction(tx, claimed.get(), false);
        } catch (LedgerException | ApplicationException | IllegalArgumentException e) {
            recordMetric(tx.type().name(), "rejected");
            throw e;
        } catch (RuntimeException e) {
            recordMetric(tx.type().name(), "error");
            throw e;
        }
    }

    private PostedTransaction replay(IdempotencyContext idem, String requestHash) {
        StoredTransaction stored = transactions
                .findByKey(idem.clientId(), idem.key())
                .orElseThrow(() -> new IllegalStateException("idempotency key vanished: " + idem.key()));

        if (!stored.requestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(idem.key());
        }
        var tx = new LedgerTransaction(stored.id(), stored.type(), entries.findByTransaction(stored.id()));
        return new PostedTransaction(tx, stored.createdAt(), true);
    }

    private void recordAfterCommit(String type, String outcome) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    recordMetric(type, outcome);
                }
            });
        } else {
            recordMetric(type, outcome);
        }
    }

    private void recordMetric(String type, String outcome) {
        meters.counter("ledger.transactions", "type", type, "outcome", outcome).increment();
    }
}
