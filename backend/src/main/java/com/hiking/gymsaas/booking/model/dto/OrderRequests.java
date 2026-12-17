package com.hiking.gymsaas.booking.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 6.1 创建预约；支持时段付费与卡预约；身份/金额/时间/状态全部由服务端推导。 */
public final class OrderRequests {
    private OrderRequests() { }

    public record Create(
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String slotId,
            @NotBlank @Pattern(regexp = "^(TIME_FEE|COUNT_CARD|MONTH_CARD)$") String benefitType,
            @Pattern(regexp = "^[1-9][0-9]{0,18}$") String memberCardId) { }

    public record Batch(
        @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(min=2,max=24)
        java.util.List<@NotBlank @Pattern(regexp="^[1-9][0-9]{0,18}$") String> slotIds,
        @NotBlank @Pattern(regexp="TIME_FEE|COUNT_CARD|MONTH_CARD") String benefitType,
        @Pattern(regexp="^[1-9][0-9]{0,18}$") String memberCardId,
        @NotBlank @Pattern(regexp="MOCK|WALLET|CARD") String channel,
        @jakarta.validation.constraints.PositiveOrZero Long expectedAmountCent) {}
}
