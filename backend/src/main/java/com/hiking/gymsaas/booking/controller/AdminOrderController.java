package com.hiking.gymsaas.booking.controller;

import com.hiking.gymsaas.booking.model.dto.CancelRequests;
import com.hiking.gymsaas.booking.model.vo.CancelViews;
import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.booking.service.OrderService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 后台订单（§6.6–§6.7 查询、§6.9 故障取消、§6.10 退还预约费）；商家隔离来自 JWT。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/orders")
public class AdminOrderController {
    private final OrderService orders;

    public AdminOrderController(OrderService orders) { this.orders = orders; }

    @GetMapping
    public ApiResponse<PageResult<OrderViews.Order>> list(@Valid PageQuery page,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(orders.adminList(page, storeId, status));
    }

    @GetMapping("/{orderId}")
    public ApiResponse<OrderViews.Order> detail(@PathVariable String orderId) {
        return ApiResponse.ok(orders.adminGet(orderId));
    }
    /** 6.9 商家处理故障取消：必须引用本商家复核待办；已实际使用 409 ORDER_ALREADY_USED。 */
    @PostMapping("/{orderId}/cancellation")
    public ResponseEntity<ApiResponse<OrderViews.Order>> cancel(@PathVariable String orderId,
            @Valid @RequestBody CancelRequests.AdminCancel input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = orders.adminCancel(orderId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    /** 6.10 商家退还预约费：金额为正且不超过剩余可退，关联原成功收款。 */
    @PostMapping("/{orderId}/refunds")
    public ResponseEntity<ApiResponse<CancelViews.AdminRefundResult>> refund(@PathVariable String orderId,
            @Valid @RequestBody CancelRequests.AdminRefund input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = orders.adminRefund(orderId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
