package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DevEventService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 16.3 注入 Mock 设备事件：受理 202；与真实事件共用收件箱与业务处理。 */
@RestController
@Profile("(local | mock-demo) & !prod & !production & !real & !bootstrap")
@ConditionalOnProperty(prefix = "app.security.dev", name = "enabled", havingValue = "true")
@RequestMapping("/dev/mock/devices")
public class DevEventController {
    private final DevEventService events;
    private final DevAccess dev;

    public DevEventController(DevEventService events, DevAccess dev) {
        this.events = events;
        this.dev = dev;
    }

    @PostMapping("/{deviceId}/events")
    public ResponseEntity<ApiResponse<AccessViews.EventResult>> inject(@PathVariable String deviceId,
            @Valid @RequestBody AccessRequests.DevEvent input,
            @RequestHeader(value = "X-Dev-Key", required = false) String key,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        dev.verify(key);
        var result = events.inject(deviceId, input, idempotencyKey);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
