package com.hiking.gymsaas.card.service;

import com.hiking.gymsaas.card.mapper.CardLedgerMapper;
import com.hiking.gymsaas.card.mapper.CardMapper;
import com.hiking.gymsaas.card.model.entity.CardLedger;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
public class CardBenefitReturn {
    private final CardMapper cards;
    private final CardLedgerMapper ledger;

    public CardBenefitReturn(CardMapper cards, CardLedgerMapper ledger) {
        this.cards = cards;
        this.ledger = ledger;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restore(long merchant, long user, long cardId, long orderId) {
        var card = cards.lockCard(cardId, user);
        if (card == null || card.getMerchantId() != merchant || "REFUNDED".equals(card.getStatus())) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        // 按实际扣次或覆盖流水冲正，不能用取消时的卡余额推断原交易。
        boolean count = "COUNT_CARD".equals(card.getCardType());
        Long original = ledger.originalBenefit(merchant, user, cardId, orderId, count ? "DEBIT" : "COVER");
        if (original == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        if (count) {
            if (card.getRemainingCount() >= card.getTotalCount()) throw new BusinessException(ErrorCode.STATE_CONFLICT);
            card.setRemainingCount(card.getRemainingCount() + 1);
            if (cards.updateById(card) != 1) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        var entry = new CardLedger();
        entry.setMerchantId(merchant);
        entry.setUserId(user);
        entry.setMemberCardId(cardId);
        entry.setOrderId(orderId);
        entry.setReversalOfId(original);
        entry.setBusinessKey("ORDER_CANCEL:" + orderId);
        entry.setKind(count ? "RETURN" : "RELEASE");
        entry.setCountDelta(count ? 1 : 0);
        entry.setReason(count ? "取消预约返次" : "取消预约解除月卡覆盖");
        ledger.insert(entry);
    }
}
