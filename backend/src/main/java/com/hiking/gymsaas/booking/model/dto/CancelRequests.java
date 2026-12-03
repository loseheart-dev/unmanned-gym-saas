package com.hiking.gymsaas.booking.model.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §6.5 / §6.9 / §6.10 请求体。 */
public final class CancelRequests {
    private CancelRequests() { }

    /** 6.5 顾客申请取消：未支付直接取消；已支付未开始转取消处理并原路退款。 */
    public record CustomerCancel(@NotBlank @Size(min = 1, max = 255) String reason) { }

    /** 6.9 商家故障取消：必须引用本商家的复核待办。 */
    public record AdminCancel(
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String reviewTaskId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    /** 6.10 商家退还预约费：金额为正且不超过剩余可退。 */
    public record AdminRefund(
            @NotNull @Min(1) Long amountCent,
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String reviewTaskId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}
