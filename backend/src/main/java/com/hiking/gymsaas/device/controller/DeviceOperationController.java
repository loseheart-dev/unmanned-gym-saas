package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 8.2 申请扫码开门（202）、8.3 查询本人开门结果。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app")
public class DeviceOperationController {
    private final DeviceAccessService access;

    public DeviceOperationController(DeviceAccessService access) { this.access = access; }

    @PostMapping("/orders/{orderId}/open-requests")
    public ResponseEntity<ApiResponse<AccessViews.Operation>> requestOpen(@PathVariable String orderId,
            @Valid @RequestBody AccessRequests.OpenRequest input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = access.requestOpen(orderId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping("/device-operations/{operationId}")
    public ApiResponse<AccessViews.Operation> operation(@PathVariable String operationId) {
        return ApiResponse.ok(access.operation(operationId));
    }
}
