package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** 8.10 查看订单的连续通行状态（只读，不触发下发）。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/orders")
public class OrderAccessController {
    private final DeviceAccessService access;

    public OrderAccessController(DeviceAccessService access) { this.access = access; }

    @GetMapping("/{orderId}/access")
    public ApiResponse<AccessViews.OrderAccess> access(@PathVariable String orderId) {
        return ApiResponse.ok(access.orderAccess(orderId));
    }
}
