package io.github.nehuav.ledger.api.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

public record AmountRequest(
        @Positive long amount,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {}
