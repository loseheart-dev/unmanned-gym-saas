package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** 8.1 解析入口二维码：只定位设备，不代表授权。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/access-points")
public class AccessPointController {
    private final DeviceAccessService access;

    public AccessPointController(DeviceAccessService access) { this.access = access; }

    @GetMapping("/{scanCode}")
    public ApiResponse<AccessViews.AccessPoint> resolve(@PathVariable String scanCode) {
        if (scanCode == null || scanCode.length() < 8 || scanCode.length() > 64) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return ApiResponse.ok(access.resolve(scanCode));
    }
}
