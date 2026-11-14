package io.github.nehuav.ledger.api;

import io.github.nehuav.ledger.api.dto.TransactionResponse;
import io.github.nehuav.ledger.api.dto.TransferRequest;
import io.github.nehuav.ledger.application.IdempotencyContext;
import io.github.nehuav.ledger.application.LedgerService;
import io.github.nehuav.ledger.domain.Money;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/transfers")
class TransferController {

    private final LedgerService ledger;

    TransferController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @PostMapping
    ResponseEntity<TransactionResponse> transfer(
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = "X-Client-Id", defaultValue = IdempotencyContext.DEFAULT_CLIENT_ID) String clientId,
            @Valid @RequestBody TransferRequest request) {
        var idem = new IdempotencyContext(clientId, key);

        return TransactionResponses.toResponseEntity(ledger.transfer(
                request.fromAccountId(), request.toAccountId(), Money.of(request.amount(), request.currency()), idem));
    }
}
