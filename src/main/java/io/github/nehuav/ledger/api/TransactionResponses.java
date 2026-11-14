package io.github.nehuav.ledger.api;

import io.github.nehuav.ledger.api.dto.TransactionResponse;
import io.github.nehuav.ledger.application.PostedTransaction;
import org.springframework.http.ResponseEntity;

final class TransactionResponses {

    private TransactionResponses() {}

    static ResponseEntity<TransactionResponse> toResponseEntity(PostedTransaction posted) {
        return ResponseEntity.ok()
                .header("Idempotent-Replayed", String.valueOf(posted.replayed()))
                .body(TransactionResponse.of(posted));
    }
}
