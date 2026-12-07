package com.hiking.gymsaas.billing.controller;

import com.hiking.gymsaas.billing.model.dto.BillingRequests;
import com.hiking.gymsaas.billing.model.vo.BillingViews;
import com.hiking.gymsaas.billing.service.BillingService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §20.6/20.7 结算与修订查询、§20.8 复核结算、§20.11 人工取消。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin")
public class AdminBillingController {
    private final BillingService billing;

    public AdminBillingController(BillingService billing) { this.billing = billing; }

    @GetMapping("/settlements")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('FINANCE_READ')")
    public ResponseEntity<ApiResponse<BillingViews.Settlements>> settlements(
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String fromAt,
            @RequestParam(required = false) String toAt,
            @Valid PageQuery page) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(ApiResponse.ok(billing.settlements(storeId, fromAt, toAt, page)));
    }

    @GetMapping("/settlement-revisions")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('FINANCE_READ')")
    public ResponseEntity<ApiResponse<BillingViews.Revisions>> revisions(
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String visitNo,
            @RequestParam(required = false) String fromAt,
            @RequestParam(required = false) String toAt,
            @Valid PageQuery page) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(ApiResponse.ok(billing.revisions(storeId, visitNo, fromAt, toAt, page)));
    }

    @PostMapping("/orders/{orderId}/manual-cancellation")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<BillingViews.ManualCancellation>> manualCancellation(
            @PathVariable String orderId,
            @Valid @RequestBody BillingRequests.ManualCancellation input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = billing.manualCancellation(orderId, input, key);
        return ResponseEntity.status(202).body(ApiResponse.ok(result.data()));
    }

    @PostMapping("/review-tasks/{taskId}/settlement-decision")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<BillingViews.SettlementDecision>> settlementDecision(
            @PathVariable String taskId,
            @Valid @RequestBody BillingRequests.SettlementDecision input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = billing.settlementDecision(taskId, input, key);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(ApiResponse.ok(result.data()));
    }
}
