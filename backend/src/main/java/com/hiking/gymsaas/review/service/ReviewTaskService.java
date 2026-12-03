package com.hiking.gymsaas.review.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.review.model.dto.ReviewRequests;
import com.hiking.gymsaas.review.model.vo.ReviewViews;

/** §14.1–§14.7 异常待办与人工复核。 */
public interface ReviewTaskService {
    PageResult<ReviewViews.Task> list(String status, PageQuery query);

    ReviewViews.Task detail(String taskId);

    IdempotencyService.Outcome<ReviewViews.Task> startProcessing(String taskId, ReviewRequests.Processing input,
                                                                 String key);

    IdempotencyService.Outcome<ReviewViews.DepartureResult> confirmDeparture(String taskId,
            ReviewRequests.Departure input, String key);

    IdempotencyService.Outcome<ReviewViews.EntryResult> confirmEntry(String taskId, ReviewRequests.Entry input,
                                                                    String key);

    IdempotencyService.Outcome<ReviewViews.Task> associateEvent(String taskId,
            ReviewRequests.EventAssociation input, String key);

    IdempotencyService.Outcome<ReviewViews.Task> resolve(String taskId, ReviewRequests.Resolution input,
                                                         String key);
}
