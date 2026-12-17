package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.service.impl.StudioService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequiredArgsConstructor
public class StudioController {
    private final StudioService studio;
    private final com.hiking.gymsaas.common.security.DevAccess dev;

    @GetMapping("/admin/studio/enabled")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<Boolean> enabled() { return ApiResponse.ok(dev.studio()); }

    public record CameraInput(String gateId, Boolean person) {}

    @GetMapping("/admin/studio/{store}/gates")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> gates(@PathVariable String store) {
        return ApiResponse.ok(studio.gates(store));
    }

    @PostMapping("/admin/studio/{store}/observe")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> observe(@PathVariable String store, @RequestBody CameraInput input) {
        return ApiResponse.ok(studio.observe(store, input.gateId(), input.person()));
    }

    public record LightInput(String gateId, boolean on) {}

    @PostMapping("/admin/studio/{store}/light")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> light(@PathVariable String store, @RequestBody LightInput input) {
        studio.light(store, input.gateId(), input.on());
        return ApiResponse.ok(true);
    }
}
