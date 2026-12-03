package com.hiking.gymsaas.visit.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** §8.4 本人确认入场：必须是本人有效订单 + 近 5 分钟成功开门记录。 */
public final class VisitRequests {
    private VisitRequests() { }

    public record ConfirmEntry(
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String orderId,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String operationId) { }
}
