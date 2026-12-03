package com.hiking.gymsaas.booking.model.vo;

/** §6.10 退款结果：退款流水 + 扣除成功及在途退款后的剩余可退。 */
public final class CancelViews {
    private CancelViews() { }

    public record AdminRefundResult(OrderViews.Payment payment, long remainingRefundableCent) { }
}
