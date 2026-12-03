package com.hiking.gymsaas.facility.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.facility.model.vo.FacilityViews;
import com.hiking.gymsaas.facility.service.FacilityService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §16.4 企业账号接入就绪状态：只返回本商家已登记账号的健康摘要。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/integrations/ezviz")
public class IntegrationStatusController {
    private final FacilityService facilities;

    public IntegrationStatusController(FacilityService facilities) { this.facilities = facilities; }

    @GetMapping("/{accountRef}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<FacilityViews.IntegrationStatus> status(@PathVariable String accountRef) {
        return ApiResponse.ok(facilities.integrationStatus(accountRef));
    }
}
