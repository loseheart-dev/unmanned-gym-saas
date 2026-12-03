package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DevMockService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** 16.2 设置 Mock 设备场景：本商家 ADMIN + X-Dev-Key，仅 local/mock-demo 且 provider=MOCK。 */
@RestController
@Profile("(local | mock-demo) & !prod & !production & !real & !bootstrap")
@ConditionalOnProperty(prefix = "app.security.dev", name = "enabled", havingValue = "true")
@RequestMapping("/dev/mock/devices")
public class DevMockController {
    private final DevMockService mock;
    private final DevAccess dev;

    public DevMockController(DevMockService mock, DevAccess dev) {
        this.mock = mock;
        this.dev = dev;
    }

    @PutMapping("/{deviceId}/scenario")
    public ApiResponse<AccessViews.DevScenarioResult> scenario(@PathVariable String deviceId,
            @Valid @RequestBody AccessRequests.DevScenario input,
            @RequestHeader(value = "X-Dev-Key", required = false) String key,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        dev.verify(key);
        return ApiResponse.ok(mock.setScenario(deviceId, input, idempotencyKey).data());
    }
}
