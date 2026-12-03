package com.hiking.gymsaas.visit;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.visit.service.SettlementRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 结算规则：在场实时预估、补缴前置条件、版本级业务键。 */
class SettlementRulesTest {
    private static final LocalDateTime END = LocalDateTime.of(2026, 11, 25, 11, 0);

    @Test
    void liveEstimateOnlyAfterAuthorizedWindowEnd() {
        assertEquals(0, SettlementRules.liveEstimate(END, END, 100, 3000).amountCent());
        assertEquals(1, SettlementRules.liveEstimate(END, END.plusSeconds(1), 100, 3000).minutes());
        var three = SettlementRules.liveEstimate(END, END.plusMinutes(3), 100, 3000);
        assertEquals(3, three.minutes());
        assertEquals(300, three.amountCent());
        // 封顶生效
        assertEquals(3000, SettlementRules.liveEstimate(END, END.plusMinutes(100), 100, 3000).amountCent());
    }

    @Test
    void mockPayRequiresLeftAndDueAndNoReview() {
        assertTrue(SettlementRules.canMockPay("LEFT", "PAYMENT_DUE", false, 300));
        assertFalse(SettlementRules.canMockPay("IN_STORE", "PAYMENT_DUE", false, 300));
        assertFalse(SettlementRules.canMockPay("LEFT", "SETTLED", false, 300));
        assertFalse(SettlementRules.canMockPay("LEFT", "REVIEW_REQUIRED", true, 300));
        assertFalse(SettlementRules.canMockPay("LEFT", "PAYMENT_DUE", false, 0));
    }

    @Test
    void overtimeBusinessKeyIsVersionScoped() {
        assertEquals("OT_FEE:7:1", SettlementRules.overtimeBusinessKey(7, 1));
        assertNotEquals(SettlementRules.overtimeBusinessKey(7, 1), SettlementRules.overtimeBusinessKey(7, 2));
        assertEquals(2, SettlementRules.nextVersion(1));
        assertTrue(SettlementRules.overtimePaymentNo(LocalDateTime.of(2026, 11, 25, 10, 0, 3))
                .matches("^P20261125100003[A-Z0-9]{8}$"));
    }
    @Test
    void refundDueAndSinglePaymentRefundable() {
        assertEquals(0, SettlementRules.refundDue(300, 300));
        assertEquals(200, SettlementRules.refundDue(300, 500));
        // 可退上限取 min(原款未退, 当前多付待退)
        assertEquals(200, SettlementRules.refundable(300, 0, 200));
        assertEquals(100, SettlementRules.refundable(300, 200, 200));
        assertEquals(0, SettlementRules.refundable(300, 300, 200));
        assertEquals(0, SettlementRules.refundable(300, 0, 0));
    }
}