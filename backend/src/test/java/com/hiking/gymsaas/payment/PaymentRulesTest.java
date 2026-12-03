package com.hiking.gymsaas.payment;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.payment.service.PaymentRules;
import org.junit.jupiter.api.Test;

/** 退款金额规则：不超过原成功收款扣除已退（含在途）后的余额（Q074）。 */
class PaymentRulesTest {

    @Test
    void remainingIsReceiptMinusRefundedAndNeverNegative() {
        assertEquals(1000, PaymentRules.remainingRefundable(1000, 0));
        assertEquals(1000, PaymentRules.remainingRefundable(1000, 0));
        assertEquals(300, PaymentRules.remainingRefundable(1000, 700));
        assertEquals(0, PaymentRules.remainingRefundable(1000, 1000));
        // 历史脏数据/超退也按 0 处理，不允许为负
        assertEquals(0, PaymentRules.remainingRefundable(1000, 1500));
    }

    @Test
    void refundMustBePositiveAndWithinRemaining() {
        assertTrue(PaymentRules.validRefund(1, 1));
        assertTrue(PaymentRules.validRefund(300, 300));
        assertFalse(PaymentRules.validRefund(0, 300));
        assertFalse(PaymentRules.validRefund(-1, 300));
        assertFalse(PaymentRules.validRefund(301, 300));
        assertFalse(PaymentRules.validRefund(1, 0));
    }
}
