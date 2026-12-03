package com.hiking.gymsaas.payment.model.vo;

import java.time.OffsetDateTime;

/** 收退款流水视图（§9.4–§9.7）。 */
public final class PaymentViews {
    private PaymentViews() { }

    public record Payment(String id, String paymentNo, String kind, String channel, long amountCent,
                          String status, OffsetDateTime completedAt, String orderId, String visitId,
                          String memberCardId, String refundOfId) { }
}
