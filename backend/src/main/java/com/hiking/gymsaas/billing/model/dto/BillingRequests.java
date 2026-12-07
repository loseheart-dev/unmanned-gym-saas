package com.hiking.gymsaas.billing.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §20.8 结算证据复核 / §20.11 后台人工取消。 */
public final class BillingRequests {
    private BillingRequests() { }

    public record SettlementDecision(
            @NotBlank String expectedUpdatedAt,
            @NotNull Long expectedSettlementVersion,
            @NotBlank @Pattern(regexp = "^[a-f0-9]{64}$") String snapshotId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record ManualCancellation(@NotBlank @Size(min = 1, max = 255) String reason) { }
}
