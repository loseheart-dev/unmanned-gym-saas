package com.hiking.gymsaas.billing.controller;

import com.hiking.gymsaas.billing.model.vo.BillingViews;
import com.hiking.gymsaas.billing.service.BillingService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** §20.5 本人混合账单（响应不可缓存）。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/me")
public class CustomerBillingController {
    private final BillingService billing;

    public CustomerBillingController(BillingService billing) { this.billing = billing; }

    @GetMapping("/billing-history")
    public ResponseEntity<ApiResponse<BillingViews.BillingHistory>> history(
            @RequestParam String month,
            @RequestParam(required = false) String merchantId,
            @Valid PageQuery page) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(ApiResponse.ok(billing.billingHistory(month, merchantId, page)));
    }
}
