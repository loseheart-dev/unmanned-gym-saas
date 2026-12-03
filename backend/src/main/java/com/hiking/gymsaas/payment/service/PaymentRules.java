package com.hiking.gymsaas.payment.service;

/**
 * 退款金额规则（Q074）：退款不超过原成功收款扣除已退（含在途）后的余额；
 * 同一收费项不重复退，金额为正整数分。
 */
public final class PaymentRules {
    private PaymentRules() { }

    public static long remainingRefundable(long receiptAmountCent, long refundedCent) {
        return Math.max(0, receiptAmountCent - refundedCent);
    }

    public static boolean validRefund(long amountCent, long remainingRefundableCent) {
        return amountCent >= 1 && amountCent <= remainingRefundableCent;
    }
}
