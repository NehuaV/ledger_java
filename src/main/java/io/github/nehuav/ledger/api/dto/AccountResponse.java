package io.github.nehuav.ledger.api.dto;

import io.github.nehuav.ledger.domain.AccountState;
import java.util.UUID;

public record AccountResponse(UUID id, String currency, long balance) {

    public static AccountResponse of(AccountState state) {
        return new AccountResponse(state.id(), state.currency(), state.balance());
    }
}
