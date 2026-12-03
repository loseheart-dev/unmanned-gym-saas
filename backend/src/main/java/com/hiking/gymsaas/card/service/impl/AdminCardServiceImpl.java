package com.hiking.gymsaas.card.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.card.mapper.CardLedgerMapper;
import com.hiking.gymsaas.card.mapper.CardMapper;
import com.hiking.gymsaas.card.mapper.CardProductMapper;
import com.hiking.gymsaas.card.model.dto.CardRequests;
import com.hiking.gymsaas.card.model.entity.CardLedger;
import com.hiking.gymsaas.card.model.entity.CardProduct;
import com.hiking.gymsaas.card.model.entity.MemberCard;
import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.card.service.AdminCardService;
import com.hiking.gymsaas.card.service.CardRules;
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
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 后台卡管理（Q079–Q084）：
 * 卡产品修改/上下架必须带 If-Match（缺失 428、变化 412）；冻结只影响新预约权益；
 * 退卡复核只能处理本商家本卡的 CARD_REFUND 待办；次卡补偿必须引用已核实待办且不超原次数上限。
 */
@Service
@Profile("!bootstrap")
public class AdminCardServiceImpl implements AdminCardService {
    private final CardProductMapper products;
    private final CardMapper cards;
    private final CardLedgerMapper ledger;
    private final PaymentMapper payments;
    private final ReviewTaskMapper reviewTasks;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public AdminCardServiceImpl(CardProductMapper products, CardMapper cards, CardLedgerMapper ledger,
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

    @Override
    public PageResult<CardViews.Product> products(PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        var page = products.selectPage(query.toPage(), new LambdaQueryWrapper<CardProduct>()
                .eq(CardProduct::getMerchantId, merchantId).orderByDesc(CardProduct::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::productView).toList());
    }

    @Override
    public CardViews.Product product(String productId) {
        return productView(loadProduct(productId));
    }

    @Override
    public IdempotencyService.Outcome<CardViews.Product> createProduct(CardRequests.ProductUpsert input,
                                                                      String key) {
        long merchantId = CurrentIdentity.merchantId();
        return idempotency.execute("createCardProduct", "POST", "/api/v1/admin/card-products", key, input,
                CardViews.Product.class, () -> {
                    validateProduct(input);
                    var product = new CardProduct();
                    product.setMerchantId(merchantId);
                    product.setName(input.name());
                    product.setCardType(input.cardType());
                    product.setTotalCount("COUNT_CARD".equals(input.cardType()) ? input.totalCount().intValue() : null);
                    product.setPriceCent(input.priceCent());
                    product.setStatus("ON_SALE");
                    products.insert(product);
                    return new IdempotencyService.Outcome<>(201, productView(product));
                });
    }

    @Override
    public IdempotencyService.Outcome<CardViews.Product> updateProduct(String productId,
            CardRequests.ProductUpsert input, String ifMatch, String key) {
        long id = Ids.parse(productId);
        return idempotency.execute("updateCardProduct", "PUT", "/api/v1/admin/card-products/" + id, key, input,
                CardViews.Product.class, () -> {
                    requireIfMatch(ifMatch);
                    var product = loadLockedProduct(id);
                    if (!CardRules.etag(product).equals(ifMatch)) {
                        throw new BusinessException(ErrorCode.ETAG_MISMATCH);
                    }
                    validateProduct(input);
                    product.setName(input.name());
                    product.setCardType(input.cardType());
                    product.setTotalCount("COUNT_CARD".equals(input.cardType()) ? input.totalCount().intValue() : null);
                    product.setPriceCent(input.priceCent());
                    products.updateById(product);
                    return new IdempotencyService.Outcome<>(200, productView(products.selectById(id)));
                });
    }

    @Override
    public IdempotencyService.Outcome<CardViews.Product> updateStatus(String productId,
            CardRequests.ProductStatus input, String ifMatch, String key) {
        long id = Ids.parse(productId);
        return idempotency.execute("updateCardProductStatus", "PUT",
                "/api/v1/admin/card-products/" + id + "/status", key, input, CardViews.Product.class, () -> {
                    requireIfMatch(ifMatch);
                    var product = loadLockedProduct(id);
                    if (!CardRules.etag(product).equals(ifMatch)) {
                        throw new BusinessException(ErrorCode.ETAG_MISMATCH);
                    }
                    product.setStatus(input.status());
                    products.updateById(product);
                    return new IdempotencyService.Outcome<>(200, productView(products.selectById(id)));
                });
    }

    @Override
    public PageResult<CardViews.MemberCard> cards(PageQuery query, String userId, String status) {
        long merchantId = CurrentIdentity.merchantId();
        var page = cards.selectPage(query.toPage(), new LambdaQueryWrapper<MemberCard>()
                .eq(MemberCard::getMerchantId, merchantId)
                .eq(userId != null && !userId.isBlank(), MemberCard::getUserId,
                        userId == null || userId.isBlank() ? null : Ids.parse(userId))
                .eq(status != null && !status.isBlank(), MemberCard::getStatus, status)
                .orderByDesc(MemberCard::getCreatedAt, MemberCard::getId));
        LocalDateTime now = cards.lockedNow();
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(card -> view(card, now)).toList());
    }

    @Override
    public CardViews.MemberCard card(String cardId) {
        long merchantId = CurrentIdentity.merchantId();
        var card = cards.cardForMerchant(Ids.parse(cardId), merchantId);
        if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return view(card, cards.lockedNow());
    }

    @Override
    public PageResult<CardViews.Ledger> ledger(String cardId, PageQuery query) {
        long id = Ids.parse(cardId);
        requireOwnedCard(id);
        var page = ledger.selectPage(query.toPage(), new LambdaQueryWrapper<CardLedger>()
                .eq(CardLedger::getMemberCardId, id)
                .orderByDesc(CardLedger::getCreatedAt, CardLedger::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::ledgerView).toList());
    }

    @Override
    public IdempotencyService.Outcome<CardViews.MemberCard> freeze(String cardId, CardRequests.Freeze input,
                                                                   String key) {
        long id = Ids.parse(cardId);
        return idempotency.execute("freezeCard", "POST", "/api/v1/admin/member-cards/" + id + "/freeze", key,
                input, CardViews.MemberCard.class, () -> {
                    var card = loadLockedCard(id);
                    if (!"ACTIVE".equals(card.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    card.setStatus("FROZEN");
                    card.setFreezeReason(input.reason());
                    cards.updateById(card);
                    return new IdempotencyService.Outcome<>(200, view(card, cards.lockedNow()));
                });
    }

    @Override
    public IdempotencyService.Outcome<CardViews.MemberCard> unfreeze(String cardId, CardRequests.Freeze input,
                                                                     String key) {
        long id = Ids.parse(cardId);
        return idempotency.execute("unfreezeCard", "POST", "/api/v1/admin/member-cards/" + id + "/unfreeze", key,
                input, CardViews.MemberCard.class, () -> {
                    var card = loadLockedCard(id);
                    if (!"FROZEN".equals(card.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    card.setStatus("ACTIVE");
                    card.setFreezeReason(null);
                    cards.updateById(card);
                    return new IdempotencyService.Outcome<>(200, view(card, cards.lockedNow()));
                });
    }

    @Override
    public IdempotencyService.Outcome<CardViews.RefundResult> refundDecision(String cardId,
            CardRequests.RefundDecision input, String key) {
        long id = Ids.parse(cardId);
        return idempotency.execute("cardRefundDecision", "POST",
                "/api/v1/admin/member-cards/" + id + "/refund-decision", key, input,
                CardViews.RefundResult.class, () -> {
                    var card = loadLockedCard(id);
                    if (!"REFUND_PENDING".equals(card.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var task = reviewTask(Ids.parse(input.reviewTaskId()), id, "CARD_REFUND");
                    if ("RESOLVED".equals(task.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = cards.lockedNow();
                    long merchantId = card.getMerchantId();
                    if ("APPROVE".equals(input.decision())) {
                        if (input.refundAmountCent() == null) {
                            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                        }
                        long netPaid = cards.cardNetPaid(id);
                        if (input.refundAmountCent() > netPaid) {
                            throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        }
                        if (input.refundAmountCent() > 0) {
                            var original = payments.byBusinessKey(merchantId, "CARD_BUY:" + id);
                            if (original == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                            String businessKey = "CARD_REFUND:" + id;
                            if (payments.byBusinessKey(merchantId, businessKey) == null) {
                                payments.insertCardRefund(merchantId, card.getUserId(),
                                        "P" + CardRules.purchaseNo(now), id, original.getId(), businessKey,
                                        input.refundAmountCent(), now);
                            }
                        }
                        card.setStatus("REFUNDED");
                    } else {
                        if (input.refundAmountCent() != null) {
                            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                        }
                        card.setStatus("ACTIVE");
                    }
                    cards.updateById(card);
                    task.setStatus("RESOLVED");
                    task.setResolution(("APPROVE".equals(input.decision()) ? "退卡同意：" : "退卡拒绝：") + input.reason());
                    task.setResolvedBy(CurrentIdentity.admin().id());
                    task.setResolvedAt(now);
                    reviewTasks.updateById(task);
                    return new IdempotencyService.Outcome<>(202, new CardViews.RefundResult(
                            view(cards.card(id), now), input.reviewTaskId(),
                            cards.refundPayments(id).stream().map(this::paymentView).toList(), List.of()));
                });
    }

    @Override
    public IdempotencyService.Outcome<CardViews.Ledger> countCompensation(String cardId,
            CardRequests.CountCompensation input, String key) {
        long id = Ids.parse(cardId);
        return idempotency.execute("cardCountCompensation", "POST",
                "/api/v1/admin/member-cards/" + id + "/count-compensation", key, input,
                CardViews.Ledger.class, () -> {
                    var card = loadLockedCard(id);
                    if (!CardRules.canCompensate(card, input.countDelta().intValue())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var task = reviewTask(Ids.parse(input.reviewTaskId()), id, null);
                    if (!"RESOLVED".equals(task.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = cards.lockedNow();
                    var entry = new CardLedger();
                    entry.setMerchantId(card.getMerchantId());
                    entry.setUserId(card.getUserId());
                    entry.setMemberCardId(card.getId());
                    entry.setBusinessKey("CARD_ADJUST:" + id + ":" + task.getId());
                    entry.setKind("ADJUST");
                    entry.setCountDelta(input.countDelta().intValue());
                    entry.setReason(input.reason());
                    ledger.insert(entry);
                    card.setRemainingCount(card.getRemainingCount() + input.countDelta().intValue());
                    cards.updateById(card);
                    return new IdempotencyService.Outcome<>(200, ledgerView(entry));
                });
    }

    // ---------- 内部 ----------

    private void validateProduct(CardRequests.ProductUpsert input) {
        Integer totalCount = input.totalCount() == null ? null : input.totalCount().intValue();
        if (!CardRules.validProduct(input.cardType(), totalCount)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private void requireIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) throw new BusinessException(ErrorCode.PRECONDITION_REQUIRED);
    }

    private CardProduct loadProduct(String productId) {
        long merchantId = CurrentIdentity.merchantId();
        var product = products.selectById(Ids.parse(productId));
        if (product == null || !product.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return product;
    }

    private CardProduct loadLockedProduct(long id) {
        long merchantId = CurrentIdentity.merchantId();
        var product = products.lockProduct(id);
        if (product == null || !product.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return product;
    }

    private MemberCard loadLockedCard(long id) {
        long merchantId = CurrentIdentity.merchantId();
        var card = cards.lockCardById(id);
        if (card == null || !card.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return card;
    }

    private MemberCard requireOwnedCard(long id) {
        long merchantId = CurrentIdentity.merchantId();
        var card = cards.cardForMerchant(id, merchantId);
        if (card == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return card;
    }

    private ReviewTaskEntity reviewTask(long taskId, long cardId, String category) {
        long merchantId = CurrentIdentity.merchantId();
        var task = reviewTasks.selectById(taskId);
        if (task == null || !task.getMerchantId().equals(merchantId)
                || task.getMemberCardId() == null || task.getMemberCardId() != cardId
                || (category != null && !category.equals(task.getCategory()))) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return task;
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

    private CardViews.Ledger ledgerView(CardLedger record) {
        return new CardViews.Ledger(record.getId().toString(), record.getMemberCardId().toString(),
                record.getOrderId() == null ? null : record.getOrderId().toString(), record.getKind(),
                record.getCountDelta() == null ? 0 : record.getCountDelta(),
                record.getReversalOfId() == null ? null : record.getReversalOfId().toString(),
                record.getReason(), at(record.getCreatedAt()));
    }

    private PaymentViews.Payment paymentView(PaymentRecord record) {
        return new PaymentViews.Payment(record.getId().toString(), record.getPaymentNo(), record.getKind(),
                record.getChannel(), record.getAmountCent(), record.getStatus(), at(record.getCompletedAt()),
                null, null, record.getMemberCardId() == null ? null : record.getMemberCardId().toString(),
                record.getRefundOfId() == null ? null : record.getRefundOfId().toString());
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
