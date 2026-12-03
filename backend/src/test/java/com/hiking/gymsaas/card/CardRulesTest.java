package com.hiking.gymsaas.card;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.card.model.entity.CardProduct;
import com.hiking.gymsaas.card.model.entity.MemberCard;
import com.hiking.gymsaas.card.service.CardRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 卡规则：类型有效天数、到期计算、配置摘要、退卡阻挡原因。 */
class CardRulesTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 25, 12, 0);

    @Test
    void fixedValidDaysByCardType() {
        assertEquals(180, CardRules.validDays("COUNT_CARD"));
        assertEquals(30, CardRules.validDays("MONTH_CARD"));
        assertTrue(CardRules.isCardType("COUNT_CARD"));
        assertFalse(CardRules.isCardType("TIME_FEE"));
    }

    @Test
    void expiryIsComputedFromHalfOpenValidTo() {
        MemberCard card = new MemberCard();
        card.setValidTo(NOW);
        assertTrue(CardRules.isExpired(card, NOW));
        card.setValidTo(NOW.plusSeconds(1));
        assertFalse(CardRules.isExpired(card, NOW));
        assertFalse(CardRules.isExpired(new MemberCard(), NOW));
    }

    @Test
    void productEtagChangesWithConfiguration() {
        CardProduct product = new CardProduct();
        product.setId(1L);
        product.setMerchantId(2L);
        product.setName("次卡");
        product.setCardType("COUNT_CARD");
        product.setTotalCount(10);
        product.setPriceCent(10000L);
        product.setStatus("ON_SALE");
        String etag = CardRules.etag(product);
        assertTrue(etag.startsWith("\"") && etag.endsWith("\""), etag);
        product.setPriceCent(12000L);
        assertNotEquals(etag, CardRules.etag(product));
    }

    @Test
    void refundBlockedReasonPriority() {
        MemberCard card = new MemberCard();
        card.setStatus("ACTIVE");
        card.setTotalCount(10);
        card.setRemainingCount(10);
        assertNull(CardRules.refundReasonCode(card, false, false));
        card.setRemainingCount(9);
        assertEquals("CARD_USED", CardRules.refundReasonCode(card, false, false));
        assertEquals("PENDING_ORDERS", CardRules.refundReasonCode(card, false, true));
        card.setStatus("FROZEN");
        assertEquals("CARD_FROZEN", CardRules.refundReasonCode(card, false, false));
        card.setStatus("ACTIVE");
        assertEquals("CARD_EXPIRED", CardRules.refundReasonCode(card, true, false));
        card.setStatus("REFUNDED");
        assertEquals("CARD_NOT_REFUNDABLE", CardRules.refundReasonCode(card, false, false));
    }
    @Test
    void productCountRules() {
        assertTrue(CardRules.validProduct("COUNT_CARD", 10));
        assertFalse(CardRules.validProduct("COUNT_CARD", null));
        assertFalse(CardRules.validProduct("COUNT_CARD", 0));
        assertTrue(CardRules.validProduct("MONTH_CARD", null));
        assertFalse(CardRules.validProduct("MONTH_CARD", 1));
        assertFalse(CardRules.validProduct("TIME_FEE", null));
    }

    @Test
    void compensationCannotExceedTotalCount() {
        MemberCard card = new MemberCard();
        card.setCardType("COUNT_CARD");
        card.setTotalCount(10);
        card.setRemainingCount(8);
        assertTrue(CardRules.canCompensate(card, 2));
        assertFalse(CardRules.canCompensate(card, 3));
        assertFalse(CardRules.canCompensate(card, 0));
        card.setCardType("MONTH_CARD");
        card.setTotalCount(null);
        card.setRemainingCount(null);
        assertFalse(CardRules.canCompensate(card, 1));
    }

    @Test
    void refundReviewKeyChangesPerRound() {
        assertEquals("CARD_REFUND_REVIEW:9:1", CardRules.refundReviewKey(9L, 1));
        assertNotEquals(CardRules.refundReviewKey(9L, 1), CardRules.refundReviewKey(9L, 2));
        assertEquals("CARD_REFUND_REVIEW:9:3", CardRules.refundReviewKey(9L, 3));
    }
}