package com.hiking.gymsaas.payment.service;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;

/** §9.4–§9.7 本人/后台收退款流水查询。 */
public interface PaymentQueryService {
    PageResult<PaymentViews.Payment> listMine(PageQuery query, String kind);

    PaymentViews.Payment mine(String paymentId);

    PageResult<PaymentViews.Payment> adminList(PageQuery query, String storeId, String userId, String kind,
                                               String from, String to);

    PaymentViews.Payment adminDetail(String paymentId);
}
