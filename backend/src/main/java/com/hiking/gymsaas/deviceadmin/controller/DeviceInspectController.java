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

/** §10.9–§10.18 命令、事件、人员映射与通行凭证。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin")
public class DeviceInspectController {
    private final DeviceAdminService devices;

    public DeviceInspectController(DeviceAdminService devices) { this.devices = devices; }

    @GetMapping("/device-operations")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<PageResult<DeviceAdminViews.Operation>> operations(@Valid PageQuery page,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String deviceId,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(devices.operations(page, storeId, deviceId, status));
    }

    @GetMapping("/device-operations/{operationId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<DeviceAdminViews.Operation> operation(@PathVariable String operationId) {
        return ApiResponse.ok(devices.operation(operationId));
    }

    @PostMapping("/device-operations/{operationId}/reconciliation")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_CONTROL')")
    public ApiResponse<DeviceAdminViews.Operation> reconcile(@PathVariable String operationId,
            @Valid @RequestBody DeviceAdminRequests.Reason input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(devices.reconcile(operationId, input, key).data());
    }

    @PostMapping("/device-operations/{operationId}/retry")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_CONTROL')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Operation>> retry(@PathVariable String operationId,
            @Valid @RequestBody DeviceAdminRequests.Reason input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = devices.retry(operationId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping("/device-events")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<PageResult<DeviceAdminViews.Event>> events(@Valid PageQuery page,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String deviceId,
            @RequestParam(required = false) String processingStatus,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ApiResponse.ok(devices.events(page, storeId, deviceId, processingStatus, from, to));
    }

    @GetMapping("/device-events/{eventId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<DeviceAdminViews.Event> event(@PathVariable String eventId) {
        return ApiResponse.ok(devices.event(eventId));
    }

    @GetMapping("/devices/{deviceId}/persons")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<PageResult<DeviceAdminViews.Person>> persons(@PathVariable String deviceId,
            @Valid PageQuery page) {
        return ApiResponse.ok(devices.persons(deviceId, page));
    }

    @GetMapping("/access-credentials")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<PageResult<DeviceAdminViews.Credential>> credentials(@Valid PageQuery page,
            @RequestParam(required = false) String deviceId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String observedStatus) {
        return ApiResponse.ok(devices.credentials(page, deviceId, userId, observedStatus));
    }

    @GetMapping("/access-credentials/{credentialId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ApiResponse<DeviceAdminViews.Credential> credential(@PathVariable String credentialId) {
        return ApiResponse.ok(devices.credential(credentialId));
    }

    @PostMapping("/access-credentials/{credentialId}/reconciliation")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_CONTROL')")
    public ResponseEntity<ApiResponse<DeviceAdminViews.Credential>> reconcileCredential(
            @PathVariable String credentialId,
            @Valid @RequestBody DeviceAdminRequests.Reason input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = devices.reconcileCredential(credentialId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
