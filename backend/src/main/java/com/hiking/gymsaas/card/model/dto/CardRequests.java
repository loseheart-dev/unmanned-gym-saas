package com.hiking.gymsaas.card.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §7.3 购卡、§7.7 取消未付款、§7.9 提交退卡申请。 */
public final class CardRequests {
    private CardRequests() { }

    public record Purchase(@NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String productId) { }

    public record Cancellation(@NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Refund(@NotBlank @Size(min = 1, max = 500) String reason) { }

    public record ProductUpsert(
            @NotBlank @Size(min = 1, max = 100) String name,
            @NotBlank @Pattern(regexp = "^(COUNT_CARD|MONTH_CARD)$") String cardType,
            @Min(1) Long totalCount,
            @NotNull @Min(0) Long priceCent,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record ProductStatus(
            @NotBlank @Pattern(regexp = "^(ON_SALE|OFF_SALE)$") String status,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Freeze(@NotBlank @Size(min = 1, max = 500) String reason) { }

    public record RefundDecision(
            @NotBlank @Size(max = 19) String reviewTaskId,
            @NotBlank @Pattern(regexp = "^(APPROVE|REJECT)$") String decision,
            @Min(0) Long refundAmountCent,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record CountCompensation(
            @NotNull @Min(1) Long countDelta,
            @NotBlank @Size(max = 19) String reviewTaskId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}