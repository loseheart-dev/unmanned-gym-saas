package com.hiking.gymsaas.maintenance.model.dto;

import java.time.LocalDate;
import java.util.UUID;
import jakarta.validation.constraints.*;

public record Generate(@NotNull LocalDate startDate, @NotNull LocalDate endDate,
                       @Positive long storeId, @Min(1) @Max(500) int dailyOrders, @NotNull Long seed) {
    public record Apply(@NotNull UUID batchId) {}
}
