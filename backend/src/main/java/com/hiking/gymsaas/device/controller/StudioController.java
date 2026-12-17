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
    public record CameraInput(String gateId, Boolean person) {}
    public record Match(String gateId, String code) {}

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

    @PostMapping("/admin/studio/{store}/match")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> match(@PathVariable String store, @RequestBody Match input) {
        studio.match(store, input.gateId(), input.code());
        return ApiResponse.ok(true);
    }

    @PostMapping("/app/orders/{order}/studio-pair")
    public ApiResponse<?> issue(@PathVariable String order) {
        return ApiResponse.ok(studio.issue(order));
    }

    @PostMapping("/app/orders/{order}/studio-result")
    public ApiResponse<?> read(@PathVariable String order, @RequestBody Match input) {
        return ApiResponse.ok(studio.read(order, input.code()));
    }
}
