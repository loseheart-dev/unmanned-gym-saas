package com.hiking.gymsaas.report.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.report.model.dto.ReportRequests;
import com.hiking.gymsaas.report.model.vo.ReportViews;
import com.hiking.gymsaas.report.service.ReportService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §15.1–§15.6 运营看板与报表：REPORT_READ 读；REPORT_REFRESH 手动刷新。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin")
public class ReportController {
    private final ReportService reports;

    public ReportController(ReportService reports) { this.reports = reports; }

    @GetMapping("/dashboard")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_READ')")
    public ApiResponse<ReportViews.Dashboard> dashboard(@RequestParam(required = false) String storeId) {
        return ApiResponse.ok(reports.dashboard(storeId));
    }

    @GetMapping("/reports/daily")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_READ')")
    public ApiResponse<ReportViews.Daily> daily(@RequestParam String date,
            @RequestParam(required = false) String storeId) {
        return ApiResponse.ok(reports.daily(date, storeId));
    }

    @PostMapping("/reports/daily/refresh")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_REFRESH')")
    public ApiResponse<ReportViews.RefreshResult> refresh(@Valid @RequestBody ReportRequests.Refresh input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(reports.refresh(input, key).data());
    }

    @GetMapping("/reports/trends")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_READ')")
    public ApiResponse<ReportViews.Trends> trends(@RequestParam String startDate,
            @RequestParam String endDate,
            @RequestParam(required = false) String storeId) {
        return ApiResponse.ok(reports.trends(startDate, endDate, storeId));
    }

    @GetMapping("/reports/traffic")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_READ')")
    public ApiResponse<ReportViews.Traffic> traffic(@RequestParam String date,
            @RequestParam String storeId) {
        return ApiResponse.ok(reports.traffic(date, storeId));
    }

    @GetMapping("/reports/device-health")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REPORT_READ')")
    public ApiResponse<ReportViews.DeviceHealth> deviceHealth(@Valid @ModelAttribute PageQuery page,
            @RequestParam String date,
            @RequestParam(required = false) String storeId) {
        return ApiResponse.ok(reports.deviceHealth(page, date, storeId));
    }
}
