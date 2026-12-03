package com.hiking.gymsaas.card.service;

import com.hiking.gymsaas.card.model.dto.CardRequests;
import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;

/** §7.1–§7.11 卡产品、购卡、支付、取消、退卡与权益流水（顾客侧）。 */
public interface CardService {
    PageResult<CardViews.Product> products(String merchantId, PageQuery query);

    CardViews.Product product(String merchantId, String productId);

    IdempotencyService.Outcome<CardViews.MemberCard> purchase(CardRequests.Purchase input, String key);

    PageResult<CardViews.MemberCard> listMine(PageQuery query, String merchantId, String status);

    CardViews.MemberCard detail(String cardId);

    IdempotencyService.Outcome<CardViews.PaymentResult> mockPayment(String cardId, String key);

    IdempotencyService.Outcome<CardViews.MemberCard> cancelUnpaid(String cardId, CardRequests.Cancellation input,
                                                                 String key);

    CardViews.RefundEligibility refundEligibility(String cardId);

    IdempotencyService.Outcome<CardViews.RefundResult> refundRequest(String cardId, CardRequests.Refund input,
                                                                    String key);

    CardViews.RefundResult refundProgress(String cardId);

    PageResult<CardViews.Ledger> ledger(String cardId, PageQuery query);
}
