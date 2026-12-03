package com.hiking.gymsaas.review.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.review.model.dto.ReviewRequests;
import com.hiking.gymsaas.review.model.vo.ReviewViews;
import com.hiking.gymsaas.review.service.ReviewTaskService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §14 异常待办与人工复核：商家隔离来自 JWT；时间修正仅 ADMIN。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/review-tasks")
public class AdminReviewTaskController {
    private final ReviewTaskService tasks;

    public AdminReviewTaskController(ReviewTaskService tasks) { this.tasks = tasks; }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REVIEW_READ')")
    public ApiResponse<PageResult<ReviewViews.Task>> list(@Valid PageQuery page,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(tasks.list(status, page));
    }

    @GetMapping("/{taskId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REVIEW_READ')")
    public ApiResponse<ReviewViews.Task> detail(@PathVariable String taskId) {
        return ApiResponse.ok(tasks.detail(taskId));
    }

    @PostMapping("/{taskId}/processing")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REVIEW_HANDLE')")
    public ApiResponse<ReviewViews.Task> processing(@PathVariable String taskId,
            @Valid @RequestBody ReviewRequests.Processing input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(tasks.startProcessing(taskId, input, key).data());
    }

    @PostMapping("/{taskId}/departure-confirmation")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<ReviewViews.DepartureResult> departure(@PathVariable String taskId,
            @Valid @RequestBody ReviewRequests.Departure input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(tasks.confirmDeparture(taskId, input, key).data());
    }

    @PostMapping("/{taskId}/entry-confirmation")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<ReviewViews.EntryResult> entry(@PathVariable String taskId,
            @Valid @RequestBody ReviewRequests.Entry input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(tasks.confirmEntry(taskId, input, key).data());
    }

    @PostMapping("/{taskId}/event-association")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REVIEW_HANDLE')")
    public ApiResponse<ReviewViews.Task> associate(@PathVariable String taskId,
            @Valid @RequestBody ReviewRequests.EventAssociation input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(tasks.associateEvent(taskId, input, key).data());
    }

    @PostMapping("/{taskId}/resolution")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('REVIEW_HANDLE')")
    public ApiResponse<ReviewViews.Task> resolve(@PathVariable String taskId,
            @Valid @RequestBody ReviewRequests.Resolution input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(tasks.resolve(taskId, input, key).data());
    }
}
