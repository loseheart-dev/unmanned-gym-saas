package com.hiking.gymsaas.card.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.card.mapper.CardLedgerMapper;
import com.hiking.gymsaas.card.mapper.CardMapper;
import com.hiking.gymsaas.card.mapper.CardProductMapper;
import com.hiking.gymsaas.card.model.dto.CardRequests;
import com.hiking.gymsaas.card.model.entity.CardProduct;
import com.hiking.gymsaas.card.model.entity.MemberCard;
import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.card.service.CardRules;
import com.hiking.gymsaas.card.service.CardService;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.payment.mapper.PaymentMapper;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;
import com.hiking.gymsaas.review.mapper.ReviewTaskMapper;
import com.hiking.gymsaas.review.model.entity.ReviewTaskEntity;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 卡实现（Q079–Q084）：购卡先落 PENDING_PAYMENT，Mock 支付后立即生效；
 * 退卡区分"未使用无依赖"自助退款与"已使用/冻结"复核退款；权益流水 append-only。
 */
@Service
@Profile("!bootstrap")
public class CardServiceImpl implements CardService {
    private final CardProductMapper products;
    private final CardMapper cards;
    private final CardLedgerMapper ledger;
    private final PaymentMapper payments;
    private final ReviewTaskMapper reviewTasks;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public CardServiceImpl(CardProductMapper products, CardMapper cards, CardLedgerMapper ledger,
                           PaymentMapper payments, ReviewTaskMapper reviewTasks,
                           IdempotencyService idempotency, ObjectMapper json) {
        this.products = products;
        this.cards = cards;
        this.ledger = ledger;
        this.payments = payments;
        this.reviewTasks = reviewTasks;
        this.idempotency = idempotency;
        this.json = json;
    }

    // ---------- 7.1/7.2 公开卡产品 ----------

    @Override
    public PageResult<CardViews.Product> products(String merchantId, PageQuery query) {
        long merchant = Ids.parse(merchantId);
        var filter = new LambdaQueryWrapper<CardProduct>()
                .eq(CardProduct::getMerchantId, merchant)
                .eq(CardProduct::getStatus, "ON_SALE")
                .orderByDesc(CardProduct::getId);
        var page = products.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::productView).toList());
    }

    @Override
    public CardViews.Product product(String merchantId, String productId) {
        long merchant = Ids.parse(merchantId);
        var product = products.selectById(Ids.parse(productId));
        if (product == null || !"ON_SALE".equals(product.getStatus()) || !product.getMerchantId().equals(merchant)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return productView(product);
    }

    // ---------- 7.3 创建购卡单 ----------

    @Override
    public IdempotencyService.Outcome<CardViews.MemberCard> purchase(CardRequests.Purchase input, String key) {
        long userId = CurrentIdentity.customer().id();
        long productId = Ids.parse(input.productId());
        return idempotency.execute("purchaseCard", "POST", "/api/v1/app/member-cards", key, input,
                CardViews.MemberCard.class, () -> {
                    var product = products.selectById(productId);
                    if (product == null || !"ON_SALE".equals(product.getStatus())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    if (!"ACTIVE".equals(cards.merchantStatus(product.getMerchantId()))) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = cards.lockedNow();
                    // 购卡要求商家顾客关系存在（卡表 FK 到 merchant_customer）
                    cards.ensureMerchantCustomer(product.getMerchantId(), userId);
                    var card = new MemberCard();
                    card.setMerchantId(product.getMerchantId());
                    card.setUserId(userId);
                    card.setProductId(product.getId());
                    card.setPurchaseNo(CardRules.purchaseNo(now));
                    card.setCardType(product.getCardType());
                    card.setProductSnapshot(json.valueToTree(CardRules.productSnapshot(product)));
                    card.setPurchaseAmountCent(product.getPriceCent());
                    card.setTotalCount(product.getTotalCount());
                    card.setRemainingCount(product.getTotalCount());
                    card.setStatus("PENDING_PAYMENT");
                    cards.insert(card);
                    return new IdempotencyService.Outcome<>(201, view(card, now));
                });
    }

    // ---------- 7.4/7.5 本人持有卡 ----------

    @Override
    public PageResult<CardViews.MemberCard> listMine(PageQuery query, String merchantId, String status) {
        long userId = CurrentIdentity.customer().id();
        var filter = new LambdaQueryWrapper<MemberCard>()
                .eq(MemberCard::getUserId, userId)
                .eq(merchantId != null && !merchantId.isBlank(), MemberCard::getMerchantId,
                        merchantId == null || merchantId.isBlank() ? null : Ids.parse(merchantId))
                .eq(status != null && !status.isBlank(), MemberCard::getStatus, status)
                .orderByDesc(MemberCard::getCreatedAt, MemberCard::getId);
        var page = cards.selectPage(query.toPage(), filter);
        LocalDateTime now = cards.lockedNow();
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(card -> view(card, now)).toList());
    }

    @Override
    public CardViews.MemberCard detail(String cardId) {
        long userId = CurrentIdentity.customer().id();
        var card = cards.cardForOwner(Ids.parse(cardId), userId);
        if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return view(card, cards.lockedNow());
    }

    // ---------- 7.6 模拟购卡支付 ----------

    @Override
    public IdempotencyService.Outcome<CardViews.PaymentResult> mockPayment(String cardId, String key) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(cardId);
        return idempotency.execute("payCard", "POST", "/api/v1/app/member-cards/" + id + "/mock-payment", key,
                Map.of(), CardViews.PaymentResult.class, () -> {
                    var card = cards.lockCard(id, userId);
                    if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (!"PENDING_PAYMENT".equals(card.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = cards.lockedNow();
                    PaymentRecord payment = null;
                    boolean zeroAmount = card.getPurchaseAmountCent() == null || card.getPurchaseAmountCent() == 0;
                    if (!zeroAmount) {
                        String businessKey = "CARD_BUY:" + id;
                        if (payments.byBusinessKey(card.getMerchantId(), businessKey) == null) {
                            payments.insertCardReceipt(card.getMerchantId(), userId,
                                    "P" + card.getPurchaseNo(), id, businessKey,
                                    card.getPurchaseAmountCent(), now);
                        }
                        payment = payments.byBusinessKey(card.getMerchantId(), businessKey);
                    }
                    int validDays = CardRules.validDays(card.getCardType());
                    card.setValidFrom(now);
                    card.setValidTo(now.plusDays(validDays));
                    card.setStatus("ACTIVE");
                    cards.updateById(card);
                    return new IdempotencyService.Outcome<>(200, new CardViews.PaymentResult(
                            view(card, now), payment == null ? null : paymentView(payment), zeroAmount));
                });
    }

    // ---------- 7.7 取消未付款购卡单 ----------

    @Override
    public IdempotencyService.Outcome<CardViews.MemberCard> cancelUnpaid(String cardId,
            CardRequests.Cancellation input, String key) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(cardId);
        return idempotency.execute("cancelCard", "POST",
                "/api/v1/app/member-cards/" + id + "/cancellation", key, input, CardViews.MemberCard.class, () -> {
                    var card = cards.lockCard(id, userId);
                    if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (!"PENDING_PAYMENT".equals(card.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    card.setStatus("CANCELLED");
                    cards.updateById(card);
                    return new IdempotencyService.Outcome<>(200, view(card, cards.lockedNow()));
                });
    }

    // ---------- 7.8 退卡资格 ----------

    @Override
    public CardViews.RefundEligibility refundEligibility(String cardId) {
        long userId = CurrentIdentity.customer().id();
        var card = cards.cardForOwner(Ids.parse(cardId), userId);
        if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return eligibility(card, cards.lockedNow());
    }

    // ---------- 7.9/7.10 退卡申请与进度 ----------

    @Override
    public IdempotencyService.Outcome<CardViews.RefundResult> refundRequest(String cardId,
            CardRequests.Refund input, String key) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(cardId);
        return idempotency.execute("refundCard", "POST",
                "/api/v1/app/member-cards/" + id + "/refund-request", key, input, CardViews.RefundResult.class,
                () -> {
                    var card = cards.lockCard(id, userId);
                    if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (!"ACTIVE".equals(card.getStatus()) && !"FROZEN".equals(card.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = cards.lockedNow();
                    List<Long> blocking = cards.pendingOrderIds(id);
                    if (!blocking.isEmpty()) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    var eligibility = eligibility(card, now);
                    if (eligibility.selfServiceAllowed()) {
                        long refundAmount = eligibility.maxRefundCent();
                        if (refundAmount > 0) {
                            var original = payments.byBusinessKey(card.getMerchantId(), "CARD_BUY:" + id);
                            if (original == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                            String businessKey = "CARD_REFUND:" + id;
                            if (payments.byBusinessKey(card.getMerchantId(), businessKey) == null) {
                                payments.insertCardRefund(card.getMerchantId(), userId,
                                        "P" + CardRules.purchaseNo(now), id, original.getId(), businessKey,
                                        refundAmount, now);
                            }
                        }
                        card.setStatus("REFUNDED");
                        card.setRefundRequestedAt(now);
                        cards.updateById(card);
                        return new IdempotencyService.Outcome<>(202, new CardViews.RefundResult(
                                view(card, now), null,
                                cards.refundPayments(id).stream().map(this::paymentView).toList(), List.of()));
                    }
                    // 已使用/冻结/事实不确定 → 转人工复核，退款在复核后由后台建立。
                    // 业务键带轮次：被拒绝后可重新申请，同一轮仍由幂等键保证不重复建单。
                    long round = reviewTasks.selectCount(new LambdaQueryWrapper<ReviewTaskEntity>()
                            .eq(ReviewTaskEntity::getMerchantId, card.getMerchantId())
                            .eq(ReviewTaskEntity::getMemberCardId, card.getId())
                            .eq(ReviewTaskEntity::getCategory, "CARD_REFUND")) + 1;
                    card.setStatus("REFUND_PENDING");
                    card.setRefundRequestedAt(now);
                    cards.updateById(card);
                    var task = new ReviewTaskEntity();
                    task.setMerchantId(card.getMerchantId());
                    task.setUserId(card.getUserId());
                    task.setMemberCardId(card.getId());
                    task.setCategory("CARD_REFUND");
                    task.setBusinessKey(CardRules.refundReviewKey(card.getId(), round));
                    task.setStatus("OPEN");
                    task.setEvidence(json.valueToTree(Map.of(
                            "timeReliability", "UNRELIABLE", "note", input.reason(),
                            "cardId", card.getId(), "purchaseNo", card.getPurchaseNo(),
                            "refundRound", round,
                            "remainingCount", card.getRemainingCount() == null ? 0 : card.getRemainingCount())));
                    reviewTasks.insert(task);
                    return new IdempotencyService.Outcome<>(202, new CardViews.RefundResult(
                            view(card, now), task.getId().toString(), List.of(), List.of()));
                });
    }

    @Override
    public CardViews.RefundResult refundProgress(String cardId) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(cardId);
        var card = cards.cardForOwner(id, userId);
        if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        var task = reviewTasks.selectOne(new LambdaQueryWrapper<ReviewTaskEntity>()
                .eq(ReviewTaskEntity::getMerchantId, card.getMerchantId())
                .eq(ReviewTaskEntity::getMemberCardId, id)
                .eq(ReviewTaskEntity::getCategory, "CARD_REFUND")
                .orderByDesc(ReviewTaskEntity::getId)
                .last("LIMIT 1"));
        List<String> blocking = cards.pendingOrderIds(id).stream().map(String::valueOf).toList();
        return new CardViews.RefundResult(view(card, cards.lockedNow()),
                task == null ? null : task.getId().toString(),
                cards.refundPayments(id).stream().map(this::paymentView).toList(), blocking);
    }

    // ---------- 7.11 本人卡权益流水 ----------

    @Override
    public PageResult<CardViews.Ledger> ledger(String cardId, PageQuery query) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(cardId);
        var card = cards.cardForOwner(id, userId);
        if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        var filter = new LambdaQueryWrapper<com.hiking.gymsaas.card.model.entity.CardLedger>()
                .eq(com.hiking.gymsaas.card.model.entity.CardLedger::getMemberCardId, id)
                .orderByDesc(com.hiking.gymsaas.card.model.entity.CardLedger::getCreatedAt,
                        com.hiking.gymsaas.card.model.entity.CardLedger::getId);
        var page = ledger.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(record -> new CardViews.Ledger(record.getId().toString(),
                        id + "", record.getOrderId() == null ? null : record.getOrderId().toString(),
                        record.getKind(), record.getCountDelta() == null ? 0 : record.getCountDelta(),
                        record.getReversalOfId() == null ? null : record.getReversalOfId().toString(),
                        record.getReason(), at(record.getCreatedAt()))).toList());
    }

    // ---------- 内部 ----------

    private CardViews.RefundEligibility eligibility(MemberCard card, LocalDateTime now) {
        boolean expired = CardRules.isExpired(card, now);
        List<Long> blocking = cards.pendingOrderIds(card.getId());
        long netPaid = cards.cardNetPaid(card.getId());
        boolean used = card.getRemainingCount() != null && card.getTotalCount() != null
                && card.getRemainingCount() < card.getTotalCount();
        String reason = CardRules.refundReasonCode(card, expired, !blocking.isEmpty());
        boolean selfService = "ACTIVE".equals(card.getStatus()) && !expired && !used && blocking.isEmpty()
                && netPaid > 0;
        boolean requiresReview = used || "FROZEN".equals(card.getStatus());
        return new CardViews.RefundEligibility(card.getId().toString(), selfService, Math.max(0, netPaid),
                blocking.stream().map(String::valueOf).toList(), requiresReview, reason);
    }

    private CardViews.Product productView(CardProduct product) {
        return new CardViews.Product(product.getId().toString(), product.getMerchantId().toString(),
                product.getName(), product.getCardType(), product.getTotalCount(),
                product.getPriceCent() == null ? 0 : product.getPriceCent(),
                CardRules.validDays(product.getCardType()), product.getStatus(), CardRules.etag(product));
    }

    private CardViews.MemberCard view(MemberCard card, LocalDateTime now) {
        return new CardViews.MemberCard(card.getId().toString(), card.getMerchantId().toString(),
                card.getUserId().toString(), card.getProductId().toString(), card.getPurchaseNo(),
                card.getCardType(), card.getProductSnapshot(),
                card.getPurchaseAmountCent() == null ? 0 : card.getPurchaseAmountCent(),
                card.getTotalCount(), card.getRemainingCount(), at(card.getValidFrom()), at(card.getValidTo()),
                card.getStatus(), CardRules.isExpired(card, now), card.getFreezeReason(),
                at(card.getRefundRequestedAt()));
    }

    private PaymentViews.Payment paymentView(PaymentRecord record) {
        return new PaymentViews.Payment(record.getId().toString(), record.getPaymentNo(), record.getKind(),
                record.getChannel(), record.getAmountCent(), record.getStatus(), at(record.getCompletedAt()),
                null, null, record.getMemberCardId() == null ? null : record.getMemberCardId().toString(),
                record.getRefundOfId() == null ? null : record.getRefundOfId().toString());
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
