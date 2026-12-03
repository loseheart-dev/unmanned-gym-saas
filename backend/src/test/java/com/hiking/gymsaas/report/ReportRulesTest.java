package com.hiking.gymsaas.report;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.report.service.ReportRules;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 报表规则：北京时间自然日边界、区间上限、平均四舍五入、未来日期。 */
class ReportRulesTest {
    @Test
    void dayBoundsAreBeijingMidnightInUtc() {
        // 北京时间 2026-11-25 00:00 = UTC 2026-11-24 16:00
        assertEquals(LocalDateTime.of(2026, 11, 24, 16, 0), ReportRules.dayStartUtc(LocalDate.of(2026, 11, 25)));
        assertEquals(LocalDateTime.of(2026, 11, 25, 16, 0), ReportRules.dayEndUtc(LocalDate.of(2026, 11, 25)));
    }

    @Test
    void trendRangeAtMost31Days() {
        LocalDate start = LocalDate.of(2026, 11, 1);
        assertEquals(1, ReportRules.trendDays(start, start));
        assertEquals(31, ReportRules.trendDays(start, start.plusDays(30)));
        assertThrows(IllegalArgumentException.class, () -> ReportRules.trendDays(start, start.plusDays(31)));
        assertThrows(IllegalArgumentException.class, () -> ReportRules.trendDays(start, start.minusDays(1)));
    }

    @Test
    void averageReceiptRoundsAndNullWhenNoPayer() {
        assertNull(ReportRules.averageReceipt(1000, 0));
        assertEquals(333, ReportRules.averageReceipt(1000, 3));
        assertEquals(334, ReportRules.averageReceipt(1001, 3));
        assertEquals(0, ReportRules.averageReceipt(0, 2));
    }

    @Test
    void invalidOrFutureDatesRejected() {
        assertThrows(IllegalArgumentException.class, () -> ReportRules.parseDate("2026-13-01"));
        assertThrows(IllegalArgumentException.class, () -> ReportRules.parseDate("20261125"));
        assertTrue(ReportRules.notFuture(ReportRules.today()));
        assertFalse(ReportRules.notFuture(ReportRules.today().plusDays(1)));
    }
}
