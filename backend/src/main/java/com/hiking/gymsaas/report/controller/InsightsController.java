package com.hiking.gymsaas.report.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.report.service.impl.InsightsService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin")
@Profile("!bootstrap")
@RequiredArgsConstructor
public class InsightsController {
    private final InsightsService service;

    @GetMapping("/merchant/credit")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> credit() { return ApiResponse.ok(service.credit()); }

    @GetMapping("/merchant/credit-events")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> events(@Valid PageQuery page,@RequestParam(required=false) String type) {
        return ApiResponse.ok(service.events(page,type));
    }

    @GetMapping("/reports/insights")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_READ')")
    public ApiResponse<?> insights(@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(required=false) Long storeId) {
        return ApiResponse.ok(service.insights(from,to,storeId,false));
    }

    @GetMapping("/reconciliation")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('FINANCE_READ')")
    public ApiResponse<?> reconciliation(@RequestParam LocalDate from,@RequestParam LocalDate to,@RequestParam(required=false) Long storeId) {
        return ApiResponse.ok(service.insights(from,to,storeId,true));
    }
}
