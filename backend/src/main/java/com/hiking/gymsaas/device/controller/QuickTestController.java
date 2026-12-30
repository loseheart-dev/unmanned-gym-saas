package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.dto.QuickTestRequest;
import com.hiking.gymsaas.device.model.vo.QuickTestViews;
import com.hiking.gymsaas.device.service.impl.QuickTestService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/studio/{store}/quick-tests")
@Profile("!bootstrap")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class QuickTestController {
    private final QuickTestService tests;

    @GetMapping
    public ApiResponse<QuickTestViews.Overview> list(@PathVariable String store) {
        return ApiResponse.ok(tests.list(store));
    }

    @PostMapping
    public ApiResponse<QuickTestViews.Test> create(@PathVariable String store,
                                                  @Valid @RequestBody QuickTestRequest request) {
        return ApiResponse.ok(tests.create(store, request));
    }

    @PostMapping("/{orderId}/clear")
    public ApiResponse<Boolean> clear(@PathVariable String store, @PathVariable String orderId) {
        tests.clear(store, orderId);
        return ApiResponse.ok(true);
    }
}
