package io.github.nehuav.ledger.api.dto;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record HistoryResponse(
        List<HistoryEntry> entries, @Nullable Long nextBeforeId) {}
