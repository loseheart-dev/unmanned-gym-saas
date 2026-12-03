package com.hiking.gymsaas.customer;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.account.model.entity.CreditEvent;
import com.hiking.gymsaas.customer.service.CustomerRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 信用规则：冲正等额反向、只能用一次、keyword 不含手机号检索。 */
class CustomerRulesTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 25, 12, 0);

    @Test
    void reversalIsEqualAndOppositeDeduction() {
        CreditEvent deduction = new CreditEvent();
        deduction.setScoreDelta(-10);
        deduction.setOccurredAt(NOW.minusDays(1));
        assertTrue(CustomerRules.canReverse(deduction, NOW));
        assertEquals(10, CustomerRules.reversalDelta(deduction));
        CreditEvent bonus = new CreditEvent();
        bonus.setScoreDelta(5);
        bonus.setOccurredAt(NOW.minusDays(1));
        assertFalse(CustomerRules.canReverse(bonus, NOW));
        assertEquals(0, CustomerRules.reversalDelta(null));
    }

    @Test
    void futureOccurrenceCannotBeReversed() {
        CreditEvent event = new CreditEvent();
        event.setScoreDelta(-5);
        event.setOccurredAt(NOW.plusMinutes(1));
        assertFalse(CustomerRules.canReverse(event, NOW));
    }

    @Test
    void keywordOnlyAcceptsUserIdOrNickname() {
        assertTrue(CustomerRules.isUserIdKeyword("1024"));
        // 纯数字一律按用户 ID 精确匹配，不进入昵称/手机号模糊检索
        assertTrue(CustomerRules.isUserIdKeyword("13800138000"));
        assertFalse(CustomerRules.isUserIdKeyword("nick"));
        assertFalse(CustomerRules.isUserIdKeyword("0"));
    }

    @Test
    void outstandingNeverNegative() {
        assertEquals(300, CustomerRules.outstanding(300, 0, 0));
        assertEquals(200, CustomerRules.outstanding(300, 0, 100));
        assertEquals(0, CustomerRules.outstanding(300, 0, 500));
        assertNull(CustomerRules.maskedPhone(true));
    }

    @Test
    void reversalRecomputesRestrictionByRecentNoShows() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 3, 12, 0);
        // 不足 3 次：冲正后解除限制
        assertNull(CustomerRules.restrictionAfterReversal(2, now, now.plusDays(7)));
        // 仍达 3 次：按政策保留 7 天；已有更晚截止时间不提前解除
        assertEquals(now.plusDays(7), CustomerRules.restrictionAfterReversal(3, now, null));
        assertEquals(now.plusDays(9), CustomerRules.restrictionAfterReversal(3, now, now.plusDays(9)));
    }
}
