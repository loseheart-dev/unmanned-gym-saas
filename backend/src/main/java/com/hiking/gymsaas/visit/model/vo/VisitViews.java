package com.hiking.gymsaas.visit.model.vo;

import java.time.OffsetDateTime;
import java.util.List;

/** §8.4–§8.9、§8.12 到店与结算视图。 */
public final class VisitViews {
    private VisitViews() { }

    public record Visit(String id, String visitNo, String merchantId, String storeId, String userId, String status,
                        OffsetDateTime entryAt, OffsetDateTime exitAt, String entrySource, String exitSource,
                        OffsetDateTime authorizedEndAt, String lastOrderId, List<String> usedOrderIds,
                        boolean reviewRequired) {
        public Visit {
            usedOrderIds = List.copyOf(usedOrderIds);
        }
    }

    public record Settlement(String id, String visitId, long version, String status, boolean isEstimate,
                             OffsetDateTime entryAt, OffsetDateTime exitAt, OffsetDateTime authorizedEndAt,
                             long overtimeMinutes, long overtimePriceCent, long overtimeCapCent,
                             long overtimeAmountCent, long adjustmentCent, long totalDueCent, long paidCent,
                             long remainingCent, long refundDueCent, long basePaidCent, boolean reviewRequired) { }

    public record FinishResult(Visit visit, Settlement settlement) { }

    public record CurrentVisit(Visit visit) { }

    public record Revision(String id, String settlementId, long version, long totalDueCent,
                             String reason, String adminId, OffsetDateTime createdAt) { }
}