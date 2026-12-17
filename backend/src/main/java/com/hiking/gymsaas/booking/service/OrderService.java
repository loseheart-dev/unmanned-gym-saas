package com.hiking.gymsaas.booking.service;

import com.hiking.gymsaas.booking.model.dto.CancelRequests;
import com.hiking.gymsaas.booking.model.dto.OrderRequests;
import com.hiking.gymsaas.booking.model.vo.CancelViews;
import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;

/** §6 订单：创建/支付/查询（首闭环）与取消/退款（Q067–Q074）。 */
public interface OrderService {
    IdempotencyService.Outcome<OrderViews.Order> create(OrderRequests.Create input, String key);

    PageResult<OrderViews.Order> listMine(PageQuery query, String status);

    OrderViews.Order getMine(String orderId);

    IdempotencyService.Outcome<OrderViews.OrderConfirmation> mockPayment(String orderId, String key, String channel);

    IdempotencyService.Outcome<OrderViews.Order> cancelMine(String orderId, CancelRequests.CustomerCancel input,
                                                           String key);

    IdempotencyService.Outcome<OrderViews.Order> adminCancel(String orderId, CancelRequests.AdminCancel input,
                                                             String key);

    IdempotencyService.Outcome<CancelViews.AdminRefundResult> adminRefund(String orderId,
            CancelRequests.AdminRefund input, String key);

    /** 6.8 确认卡预约权益：仅 COUNT_CARD/MONTH_CARD，扣次/月卡覆盖后转 RESERVED。 */
    IdempotencyService.Outcome<OrderViews.OrderConfirmation> benefitConfirmation(String orderId, String key);

    PageResult<OrderViews.Order> adminList(PageQuery query, String storeId, String status);

    OrderViews.Order adminGet(String orderId);

    IdempotencyService.Outcome<OrderViews.Batch> batch(OrderRequests.Batch input, String key);
}
