package com.hiking.gymsaas.visit.model.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** §9.10 人工调整、§9.11 退还多付超时款。 */
public final class SettlementRequests {
    private SettlementRequests() { }

    public record Adjustment(
            @NotNull @Min(1) @Max(9007199254740991L) Long expectedVersion,
            @NotBlank @Size(max = 19) String reviewTaskId,
            @NotNull Long adjustmentCent,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Refund(
            @NotNull @Min(1) @Max(9007199254740991L) Long expectedVersion,
            @NotBlank @Size(max = 19) String originalPaymentId,
            @NotNull @Min(1) @Max(9007199254740991L) Long amountCent,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}
