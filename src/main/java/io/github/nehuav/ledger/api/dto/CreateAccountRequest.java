package io.github.nehuav.ledger.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record CreateAccountRequest(
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {}
