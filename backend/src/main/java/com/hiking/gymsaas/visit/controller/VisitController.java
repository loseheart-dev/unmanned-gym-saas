package com.hiking.gymsaas.visit.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.visit.model.dto.VisitRequests;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import com.hiking.gymsaas.visit.service.VisitService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 顾客到店（§8.4–§8.8）：本人确认入场、记录/详情/当前、结束锻炼结算。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/visits")
public class VisitController {
    private final VisitService visits;

    public VisitController(VisitService visits) { this.visits = visits; }

    @PostMapping
    public ResponseEntity<ApiResponse<VisitViews.Visit>> confirm(@Valid @RequestBody VisitRequests.ConfirmEntry input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = visits.confirmEntry(input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping
    public ApiResponse<PageResult<VisitViews.Visit>> list(@Valid PageQuery page) {
        return ApiResponse.ok(visits.listMine(page));
    }

    @GetMapping("/current")
    public ApiResponse<VisitViews.CurrentVisit> current(@RequestParam String storeId) {
        return ApiResponse.ok(visits.current(storeId));
    }

    @GetMapping("/{visitId}")
    public ApiResponse<VisitViews.Visit> detail(@PathVariable String visitId) {
        return ApiResponse.ok(visits.detail(visitId));
    }

    @PostMapping("/{visitId}/finish")
    public ApiResponse<VisitViews.FinishResult> finish(@PathVariable String visitId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(visits.finish(visitId, key).data());
    }
}
