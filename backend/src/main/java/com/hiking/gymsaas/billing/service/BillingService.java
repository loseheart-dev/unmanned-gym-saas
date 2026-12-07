package com.hiking.gymsaas.billing.service;

import com.hiking.gymsaas.billing.model.dto.BillingRequests;
import com.hiking.gymsaas.billing.model.vo.BillingViews;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;

/** §20.5 混合账单 / §20.6 已结算 / §20.7 修订 / §20.8 复核结算 / §20.11 人工取消。 */
public interface BillingService {
    BillingViews.BillingHistory billingHistory(String month, String merchantId, PageQuery query);

    BillingViews.Settlements settlements(String storeId, String fromAt, String toAt, PageQuery query);

    BillingViews.Revisions revisions(String storeId, String visitNo, String fromAt, String toAt,
                                     PageQuery query);

    IdempotencyService.Outcome<BillingViews.ManualCancellation> manualCancellation(String orderId,
            BillingRequests.ManualCancellation input, String key);

    IdempotencyService.Outcome<BillingViews.SettlementDecision> settlementDecision(String taskId,
            BillingRequests.SettlementDecision input, String key);
}
