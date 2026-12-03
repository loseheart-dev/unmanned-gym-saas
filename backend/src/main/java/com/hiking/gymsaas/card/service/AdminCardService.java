package com.hiking.gymsaas.card.service;

import com.hiking.gymsaas.card.model.dto.CardRequests;
import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;

/** §7.12–§7.23 后台卡产品、持有卡、冻结、退卡复核与补偿。 */
public interface AdminCardService {
    PageResult<CardViews.Product> products(PageQuery query);

    CardViews.Product product(String productId);

    IdempotencyService.Outcome<CardViews.Product> createProduct(CardRequests.ProductUpsert input, String key);

    IdempotencyService.Outcome<CardViews.Product> updateProduct(String productId, CardRequests.ProductUpsert input,
                                                               String ifMatch, String key);

    IdempotencyService.Outcome<CardViews.Product> updateStatus(String productId, CardRequests.ProductStatus input,
                                                              String ifMatch, String key);

    PageResult<CardViews.MemberCard> cards(PageQuery query, String userId, String status);

    CardViews.MemberCard card(String cardId);

    PageResult<CardViews.Ledger> ledger(String cardId, PageQuery query);

    IdempotencyService.Outcome<CardViews.MemberCard> freeze(String cardId, CardRequests.Freeze input, String key);

    IdempotencyService.Outcome<CardViews.MemberCard> unfreeze(String cardId, CardRequests.Freeze input, String key);

    IdempotencyService.Outcome<CardViews.RefundResult> refundDecision(String cardId,
            CardRequests.RefundDecision input, String key);

    IdempotencyService.Outcome<CardViews.Ledger> countCompensation(String cardId,
            CardRequests.CountCompensation input, String key);
}
