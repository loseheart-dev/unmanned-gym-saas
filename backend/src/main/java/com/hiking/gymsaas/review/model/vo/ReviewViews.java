package com.hiking.gymsaas.review.model.vo;

import java.time.OffsetDateTime;

/** §14.1–§14.7 异常待办视图。 */
public final class ReviewViews {
    private ReviewViews() { }

    public record Task(String id, String category, String storeId, String orderId, String visitId, String status,
                       OffsetDateTime createdAt, String summary, String userId, String memberCardId,
                       String resolution, String resolvedBy, OffsetDateTime resolvedAt, String evidenceSummary,
                       OffsetDateTime updatedAt, String snapshotId, Long assigneeId,
                       Long settlementVersion, OffsetDateTime suggestedExitAt) { }

    public record DepartureResult(Task reviewTask, String visitId, Long settlementVersion) { }

    public record EntryResult(Task reviewTask, String visitId, Long settlementVersion) { }
}
