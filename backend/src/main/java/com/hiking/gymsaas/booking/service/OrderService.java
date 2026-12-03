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

    IdempotencyService.Outcome<OrderViews.OrderConfirmation> mockPayment(String orderId, String key);

    IdempotencyService.Outcome<OrderViews.Order> cancelMine(String orderId, CancelRequests.CustomerCancel input,
                                                           String key);

    IdempotencyService.Outcome<OrderViews.Order> adminCancel(String orderId, CancelRequests.AdminCancel input,
                                                             String key);

    IdempotencyService.Outcome<CancelViews.AdminRefundResult> adminRefund(String orderId,
            CancelRequests.AdminRefund input, String key);

    PageResult<OrderViews.Order> adminList(PageQuery query, String storeId, String status);

    OrderViews.Order adminGet(String orderId);
}
