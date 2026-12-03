package com.hiking.gymsaas.visit.model.vo;

import com.hiking.gymsaas.payment.model.vo.PaymentViews;

/** §9.2 模拟补缴结果：更新后的账单 + 本次流水（无剩余时 payment 可为 null）。 */
public final class SettlementViews {
    private SettlementViews() { }

    public record SettlementPaymentResult(VisitViews.Settlement settlement, PaymentViews.Payment payment) { }

    public record RefundResult(PaymentViews.Payment payment, long remainingRefundableCent) { }
}
