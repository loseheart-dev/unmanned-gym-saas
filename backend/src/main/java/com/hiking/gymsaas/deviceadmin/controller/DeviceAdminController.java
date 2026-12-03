package com.hiking.gymsaas.deviceadmin.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.deviceadmin.model.dto.DeviceAdminRequests;
import com.hiking.gymsaas.deviceadmin.model.vo.DeviceAdminViews;
import com.hiking.gymsaas.deviceadmin.service.DeviceAdminService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §10.1–§10.8 设备登记与命令发起。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin")
public class DeviceAdminController {
    private final DeviceAdminService devices;

    public DeviceAdminController(DeviceAdminService devices) { this.devices = devices; }

    @GetMapping("/devices")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<PageResult<DeviceAdminViews.Device>> list(@Valid PageQuery page,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String deviceType,
            @RequestParam(required = false) String onlineStatus) {
        return ApiResponse.ok(devices.devices(page, storeId, deviceType, onlineStatus));
    }

    @GetMapping("/devices/{deviceId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Device>> detail(@PathVariable String deviceId) {
        var device = devices.device(deviceId);
        return ResponseEntity.ok().eTag(device.etag()).body(ApiResponse.ok(device));
    }

    @PostMapping("/devices")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Device>> create(
            @Valid @RequestBody DeviceAdminRequests.Create input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = devices.create(input, key);
        return ResponseEntity.status(result.status()).eTag(result.data().etag())
                .body(ApiResponse.ok(result.data()));
    }

    @PatchMapping("/devices/{deviceId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Device>> update(@PathVariable String deviceId,
            @Valid @RequestBody DeviceAdminRequests.Update input,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var device = devices.update(deviceId, input, ifMatch, key).data();
        return ResponseEntity.ok().eTag(device.etag()).body(ApiResponse.ok(device));
    }

    @PutMapping("/devices/{deviceId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Device>> status(@PathVariable String deviceId,
            @Valid @RequestBody DeviceAdminRequests.Status input,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var device = devices.status(deviceId, input, ifMatch, key).data();
        return ResponseEntity.ok().eTag(device.etag()).body(ApiResponse.ok(device));
    }

    @PostMapping("/devices/{deviceId}/status-refresh")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_CONTROL')")
    public ApiResponse<DeviceAdminViews.Device> refresh(@PathVariable String deviceId,
            @Valid @RequestBody DeviceAdminRequests.Reason input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(devices.refresh(deviceId, input, key).data());
    }

    @PostMapping("/devices/{deviceId}/scan-code-rotation")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<DeviceAdminViews.ScanCodeRotation> rotate(@PathVariable String deviceId,
            @Valid @RequestBody DeviceAdminRequests.Reason input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(devices.rotate(deviceId, input, key).data());
    }

    @PostMapping("/devices/{deviceId}/open-requests")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_CONTROL')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Operation>> open(@PathVariable String deviceId,
            @Valid @RequestBody DeviceAdminRequests.Open input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = devices.open(deviceId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
