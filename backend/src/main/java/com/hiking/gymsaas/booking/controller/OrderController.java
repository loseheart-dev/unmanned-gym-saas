package com.hiking.gymsaas.booking.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.hiking.gymsaas.booking.model.dto.CancelRequests;
import com.hiking.gymsaas.booking.model.dto.OrderRequests;
import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.booking.service.OrderService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 顾客订单（§6.1–§6.5）：身份来自 JWT，金额/时间/状态全由服务端推导。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/orders")
public class OrderController {
    private final OrderService orders;

    public OrderController(OrderService orders) { this.orders = orders; }

    @PostMapping
    public ResponseEntity<ApiResponse<OrderViews.Order>> create(@Valid @RequestBody OrderRequests.Create input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = orders.create(input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping
    public ApiResponse<PageResult<OrderViews.Order>> list(@Valid PageQuery page,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(orders.listMine(page, status));
    }

    @PostMapping("/{orderId}/benefit-confirmation")
    public ApiResponse<OrderViews.OrderConfirmation> benefitConfirmation(@PathVariable String orderId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(orders.benefitConfirmation(orderId, key).data());
    }
    @GetMapping("/{orderId}")
    public ApiResponse<OrderViews.Order> detail(@PathVariable String orderId) {
        return ApiResponse.ok(orders.getMine(orderId));
    }

    @PostMapping("/{orderId}/mock-payment")
    public ApiResponse<OrderViews.OrderConfirmation> mockPayment(@PathVariable String orderId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) JsonNode body) {
        if (body != null && (!body.isObject() || body.size() > (body.has("channel") ? 1 : 0))) {
            throw new com.hiking.gymsaas.common.exception.BusinessException(com.hiking.gymsaas.common.exception.ErrorCode.VALIDATION_ERROR);
        }
        String channel = body == null || !body.has("channel") ? "MOCK" : body.get("channel").asText();
        return ApiResponse.ok(orders.mockPayment(orderId, key, channel).data());
    }
    /** 6.5 申请取消：未支付立即取消；已支付未开始全额退款取消；已完成取消仍 202 返回当前订单。 */
    @PostMapping("/{orderId}/cancellation")
    public ResponseEntity<ApiResponse<OrderViews.Order>> cancel(@PathVariable String orderId,
            @Valid @RequestBody CancelRequests.CustomerCancel input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = orders.cancelMine(orderId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @PostMapping("/batch")
    public ResponseEntity<ApiResponse<OrderViews.Batch>> batch(@Valid @RequestBody OrderRequests.Batch input,
            @RequestHeader(value="Idempotency-Key",required=false) String key) {
        return ResponseEntity.status(201).body(ApiResponse.ok(orders.batch(input,key).data()));
    }
}
