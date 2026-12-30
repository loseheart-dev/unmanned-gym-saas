package com.hiking.gymsaas.customer.model.vo;

import java.time.OffsetDateTime;

/** §5 顾客关系、信用与黑名单视图。 */
public final class CustomerViews {
    private CustomerViews() { }

    public record Relation(String merchantId, String merchantName, boolean blocked, int creditScore,
                           OffsetDateTime bookingRestrictedUntil, long outstandingCent) { }

    public record Customer(String userId, String nickname, String phoneMasked, boolean blocked,
                           String blockReason, int creditScore, OffsetDateTime bookingRestrictedUntil,
                           long outstandingCent, long totalSpendCent, String inStoreVisitId) { }

    public record CreditEvent(String id, String orderId, int scoreDelta, String reversalOfId, String reason,
                              OffsetDateTime occurredAt) { }

    public record BlacklistResult(boolean accepted, String reviewTaskId) { }
}
