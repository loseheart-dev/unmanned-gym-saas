package com.hiking.gymsaas.visit.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.visit.model.vo.SettlementViews;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import com.hiking.gymsaas.visit.service.SettlementService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** §9.1 查询预估/最终账单、§9.2 模拟补缴超时欠费（顾客）。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/visits")
public class SettlementController {
    private final SettlementService settlements;

    public SettlementController(SettlementService settlements) { this.settlements = settlements; }

    @GetMapping("/{visitId}/settlement")
    public ApiResponse<VisitViews.Settlement> settlement(@PathVariable String visitId) {
        return ApiResponse.ok(settlements.mine(visitId));
    }

    @GetMapping("/{visitId}/settlement/revisions")
    public ApiResponse<PageResult<VisitViews.Revision>> revisions(@PathVariable String visitId,
            @Valid PageQuery page) {
        return ApiResponse.ok(settlements.revisionsMine(visitId, page));
    }

    @PostMapping("/{visitId}/mock-overtime-payment")
    public ApiResponse<SettlementViews.SettlementPaymentResult> mockOvertimePayment(
            @PathVariable String visitId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody(required = false) JsonNode body) {
        return ApiResponse.ok(settlements.mockOvertimePayment(visitId, key).data());
    }
}
