package com.hiking.gymsaas.billing;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.billing.service.BillingRules;
import java.time.LocalDateTime;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

/** §20.5–20.8、20.11 账单/结算规则。 */
class BillingRulesTest {
    @Test
    void billingMonthUsesBeijingCalendarAndRejectsFuture() {
        assertEquals(YearMonth.of(2026, 11), BillingRules.parseMonth("2026-11"));
        assertThrows(IllegalArgumentException.class, () -> BillingRules.parseMonth("2026-13"));
        assertThrows(IllegalArgumentException.class, () -> BillingRules.parseMonth("2999-01"));
        assertThrows(IllegalArgumentException.class, () -> BillingRules.parseMonth("2026/11"));
    }

    @Test
    void settlementRangeAtMost93Days() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 12, 0);
        assertTrue(BillingRules.validSettlementRange(now.minusDays(93), now));
        assertFalse(BillingRules.validSettlementRange(now.minusDays(93).minusSeconds(1), now));
        assertFalse(BillingRules.validSettlementRange(now, now));
        assertFalse(BillingRules.validSettlementRange(null, now));
    }

    @Test
    void onlyUnpaidOrReservedCanBeManuallyCancelled() {
        assertTrue(BillingRules.cancellable("PENDING_PAYMENT"));
        assertTrue(BillingRules.cancellable("RESERVED"));
        assertFalse(BillingRules.cancellable("IN_USE"));
        assertFalse(BillingRules.cancellable("CANCELLED"));
        assertTrue(BillingRules.usedStatus("FINISHED"));
        assertFalse(BillingRules.usedStatus("RESERVED"));
    }

    @Test
    void settlementStatusAndSelectedSource() {
        assertEquals("SETTLED", BillingRules.settlementStatus(1000, 1000));
        assertEquals("SETTLED", BillingRules.settlementStatus(1200, 1000));
        assertEquals("PAYMENT_DUE", BillingRules.settlementStatus(0, 100));
        assertEquals("CUSTOMER_DECLARATION", BillingRules.selectedSource("CUSTOMER_DECLARATION"));
        assertEquals("DOOR_EVIDENCE", BillingRules.selectedSource("OTHER"));
        assertEquals("DOOR_EVIDENCE", BillingRules.selectedSource(null));
    }

    @Test
    void monthBoundariesConvertBeijingToUtc() {
        YearMonth month = YearMonth.of(2026, 12);
        assertEquals(LocalDateTime.of(2026, 11, 30, 16, 0), BillingRules.monthStartUtc(month));
        assertEquals(LocalDateTime.of(2026, 12, 31, 16, 0), BillingRules.monthEndUtc(month));
    }
}
