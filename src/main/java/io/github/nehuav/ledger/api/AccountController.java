package io.github.nehuav.ledger.api;

import io.github.nehuav.ledger.api.dto.AccountResponse;
import io.github.nehuav.ledger.api.dto.AmountRequest;
import io.github.nehuav.ledger.api.dto.CreateAccountRequest;
import io.github.nehuav.ledger.api.dto.HistoryEntry;
import io.github.nehuav.ledger.api.dto.HistoryResponse;
import io.github.nehuav.ledger.api.dto.TransactionResponse;
import io.github.nehuav.ledger.application.IdempotencyContext;
import io.github.nehuav.ledger.application.LedgerService;
import io.github.nehuav.ledger.domain.AccountEntry;
import io.github.nehuav.ledger.domain.AccountState;
import io.github.nehuav.ledger.domain.Money;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/accounts")
class AccountController {

    private final LedgerService ledger;

    AccountController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @PostMapping
    ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest request) {
        AccountState created = ledger.createAccount(request.currency());

        return ResponseEntity.created(URI.create("/accounts/" + created.id())).body(AccountResponse.of(created));
    }

    @GetMapping("/{id}")
    AccountResponse get(@PathVariable("id") UUID id) {
        return AccountResponse.of(ledger.getAccount(id));
    }

    @GetMapping("/{id}/entries")
    HistoryResponse entries(
            @PathVariable("id") UUID id,
            @RequestParam(name = "beforeId", required = false) @Nullable Long beforeId,
            @RequestParam(name = "limit", defaultValue = "50") int limit) {

        int bounded = Math.max(1, Math.min(limit, 200));
        List<AccountEntry> fetched = ledger.history(id, beforeId, bounded + 1);
        boolean hasMore = fetched.size() > bounded;

        List<HistoryEntry> page = (hasMore ? fetched.subList(0, bounded) : fetched)
                .stream().map(HistoryEntry::of).toList();
        Long next = hasMore ? page.getLast().id() : null;

        return new HistoryResponse(page, next);
    }

    @PostMapping("/{id}/deposits")
    ResponseEntity<TransactionResponse> deposit(
            @PathVariable("id") UUID id,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = "X-Client-Id", defaultValue = IdempotencyContext.DEFAULT_CLIENT_ID) String clientId,
            @Valid @RequestBody AmountRequest request) {

        var idem = new IdempotencyContext(clientId, key);

        return TransactionResponses.toResponseEntity(
                ledger.deposit(id, Money.of(request.amount(), request.currency()), idem));
    }

    @PostMapping("/{id}/withdrawals")
    ResponseEntity<TransactionResponse> withdraw(
            @PathVariable("id") UUID id,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = "X-Client-Id", defaultValue = IdempotencyContext.DEFAULT_CLIENT_ID) String clientId,
            @Valid @RequestBody AmountRequest request) {

        var idem = new IdempotencyContext(clientId, key);

        return TransactionResponses.toResponseEntity(
                ledger.withdraw(id, Money.of(request.amount(), request.currency()), idem));
    }
}
