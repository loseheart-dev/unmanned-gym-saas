package com.hiking.gymsaas.visit.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.visit.model.dto.SettlementRequests;
import com.hiking.gymsaas.visit.model.vo.SettlementViews;
import com.hiking.gymsaas.visit.model.vo.VisitViews;

/** §9.1–§9.3 账单查询与 §9.2 模拟补缴超时欠费。 */
public interface SettlementService {
    VisitViews.Settlement mine(String visitId);

    VisitViews.Settlement adminMine(String visitId);

    IdempotencyService.Outcome<SettlementViews.SettlementPaymentResult> mockOvertimePayment(String visitId,
                                                                                             String key);

    PageResult<VisitViews.Revision> revisionsMine(String visitId, PageQuery query);

    PageResult<VisitViews.Revision> revisionsAdmin(String visitId, PageQuery query);

    VisitViews.Settlement adjust(String visitId, SettlementRequests.Adjustment input);

    SettlementViews.RefundResult refund(String visitId, SettlementRequests.Refund input);
}
