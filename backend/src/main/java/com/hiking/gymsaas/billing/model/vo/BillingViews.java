package com.hiking.gymsaas.billing.model.vo;

import java.time.OffsetDateTime;
import java.util.List;

/** §20.5 混合账单 / §20.6 已结算 / §20.7 结算修订 / §20.8 复核结算 / §20.11 人工取消。 */
public final class BillingViews {
    private BillingViews() { }

    public record BillingItem(String kind, String id, OffsetDateTime occurredAt, String merchantId,
                              String storeId, String storeName, OffsetDateTime entryAt,
                              OffsetDateTime exitAt, String status, List<String> benefitTypes,
                              List<String> channels, long netCent, long countDelta) { }

    public record BillingHistory(String month, String timezone, long page, long pageSize, long total,
                                 List<BillingItem> items) { }

    public record SettlementItem(String settlementId, String visitId, String visitNo, String storeId,
                                 String storeName, String userId, String customerName,
                                 OffsetDateTime entryAt, OffsetDateTime exitAt, OffsetDateTime settledAt,
                                 long version, String status, long baseUsageCent, long totalDueCent,
                                 long refundCent, long cashDueCent) { }

    public record Settlements(long page, long pageSize, long total, List<SettlementItem> items) { }

    public record RevisionItem(String revisionId, String settlementId, String visitId, String visitNo,
                               String storeId, String storeName, long version, Long previousVersion,
                               Long previousCashDueCent, Long cashDueCent, Long deltaCent, String reason,
                               String adminId, String operatorName, OffsetDateTime createdAt) { }

    public record Revisions(long page, long pageSize, long total, List<RevisionItem> items) { }

    public record ManualCancellation(String orderId, String orderNo, String status, String cancelStage,
                                     OffsetDateTime cancelRequestedAt, OffsetDateTime cancelledAt,
                                     long refundTargetCent, int countReturnTarget) { }

    public record SettlementDecision(String taskId, String taskStatus, String visitId, String settlementId,
                                     long settlementVersion, String settlementStatus, String selectedSource,
                                     long baseUsageCent, long overtimeDueCent, long refundCent,
                                     OffsetDateTime resolvedAt) { }
}
