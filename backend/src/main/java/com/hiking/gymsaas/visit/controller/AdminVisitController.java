package com.hiking.gymsaas.visit.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import com.hiking.gymsaas.visit.service.VisitService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** 后台到店（§8.9、§8.12）：VISIT_READ 或 ADMIN，商家隔离来自 JWT。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/visits")
public class AdminVisitController {
    private final VisitService visits;

    public AdminVisitController(VisitService visits) { this.visits = visits; }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VISIT_READ')")
    public ApiResponse<PageResult<VisitViews.Visit>> list(@Valid PageQuery page,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(visits.adminList(page, storeId, status));
    }

    @GetMapping("/{visitId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VISIT_READ')")
    public ApiResponse<VisitViews.Visit> detail(@PathVariable String visitId) {
        return ApiResponse.ok(visits.adminDetail(visitId));
    }
}
