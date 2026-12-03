package com.hiking.gymsaas.facility.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.facility.model.dto.FacilityRequests;
import com.hiking.gymsaas.facility.model.vo.FacilityViews;
import com.hiking.gymsaas.facility.service.FacilityService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §13.1–§13.4 门店在场观察与灯控。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/stores/{storeId}")
public class StoreFacilityController {
    private final FacilityService facilities;

    public StoreFacilityController(FacilityService facilities) { this.facilities = facilities; }

    @GetMapping("/occupancy")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VISIT_READ')")
    public ApiResponse<FacilityViews.Occupancy> occupancy(@PathVariable String storeId) {
        return ApiResponse.ok(facilities.occupancy(storeId));
    }

    @GetMapping("/lighting")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('DEVICE_READ')")
    public ResponseEntity<ApiResponse<FacilityViews.Lighting>> lighting(@PathVariable String storeId) {
        var lighting = facilities.lighting(storeId);
        return ResponseEntity.ok().eTag(lighting.etag()).body(ApiResponse.ok(lighting));
    }

    @PutMapping("/lighting/mode")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('LIGHT_CONTROL')")
    public ResponseEntity<ApiResponse<FacilityViews.Lighting>> switchMode(@PathVariable String storeId,
            @Valid @RequestBody FacilityRequests.ModeSwitch input,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var lighting = facilities.switchMode(storeId, input, ifMatch, key).data();
        return ResponseEntity.ok().eTag(lighting.etag()).body(ApiResponse.ok(lighting));
    }

    @PostMapping("/lighting/commands")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('LIGHT_CONTROL')")
    public ResponseEntity<ApiResponse<FacilityViews.Operation>> command(@PathVariable String storeId,
            @Valid @RequestBody FacilityRequests.LightCommand input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = facilities.lightCommand(storeId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
