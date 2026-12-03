package com.hiking.gymsaas.visit;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.visit.service.VisitRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 到店/结算规则：超时只在连续窗口末端之后计算、分钟向上取整、封顶取末单快照。 */
class VisitRulesTest {
    private static final LocalDateTime END = LocalDateTime.of(2026, 11, 25, 11, 0);

    @Test
    void overtimeOnlyAfterAuthorizedWindowEndAndRoundedUp() {
        assertEquals(0, VisitRules.overtimeMinutes(END, END));
        assertEquals(0, VisitRules.overtimeMinutes(END, END.minusMinutes(5)));
        assertEquals(1, VisitRules.overtimeMinutes(END, END.plusSeconds(1)));
        assertEquals(1, VisitRules.overtimeMinutes(END, END.plusSeconds(59)));
        // 恰好整分钟仍算 1 分钟，超过 1 秒进入第 2 分钟
        assertEquals(1, VisitRules.overtimeMinutes(END, END.plusSeconds(60)));
        assertEquals(2, VisitRules.overtimeMinutes(END, END.plusSeconds(61)));
        assertEquals(3, VisitRules.overtimeMinutes(END, END.plusMinutes(3)));
        assertEquals(0, VisitRules.overtimeMinutes(null, END));
    }

    @Test
    void overtimeAmountUsesMinutePriceAndCap() {
        var small = VisitRules.overtime(3, 100, 3000);
        assertEquals(3, small.minutes());
        assertEquals(300, small.amountCent());
        var capped = VisitRules.overtime(100, 100, 3000);
        assertEquals(3000, capped.amountCent());
        assertEquals(0, VisitRules.overtime(0, 100, 3000).amountCent());
        // 负分钟（异常数据）按 0 处理
        assertEquals(0, VisitRules.overtime(-5, 100, 3000).amountCent());
    }

    @Test
    void settlementStatusFollowsRemainingAndReview() {
        assertEquals("SETTLED", VisitRules.settlementStatus(false, 0));
        assertEquals("PAYMENT_DUE", VisitRules.settlementStatus(false, 1));
        assertEquals("REVIEW_REQUIRED", VisitRules.settlementStatus(true, 0));
        assertEquals("REVIEW_REQUIRED", VisitRules.settlementStatus(true, 500));
        assertEquals(0, VisitRules.remaining(300, 500));
        assertEquals(200, VisitRules.remaining(500, 300));
    }

    @Test
    void visitNumbersAreServerGenerated() {
        String no = VisitRules.visitNo(LocalDateTime.of(2026, 11, 25, 10, 0, 3));
        assertTrue(no.matches("^V20261125100003[A-Z0-9]{6}$"), no);
        assertNotEquals(no, VisitRules.visitNo(LocalDateTime.of(2026, 11, 25, 10, 0, 3)));
    }
}
