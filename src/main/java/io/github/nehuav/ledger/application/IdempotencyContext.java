package io.github.nehuav.ledger.application;

import org.jspecify.annotations.Nullable;

public record IdempotencyContext(String clientId, String key) {

    public static final String DEFAULT_CLIENT_ID = "default";

    public IdempotencyContext {
        validate(clientId, 128, "X-Client-Id");
        validate(key, 255, "Idempotency-Key");
    }

    public static IdempotencyContext ofDefaultClient(String key) {
        return new IdempotencyContext(DEFAULT_CLIENT_ID, key);
    }

    private static void validate(@Nullable String value, int maxLen, String headerName) {
        if (value == null || value.isBlank() || value.length() > maxLen) {
            throw new IllegalArgumentException(headerName + " must be 1 to " + maxLen + " non-blank characters");
        }
    }
}
