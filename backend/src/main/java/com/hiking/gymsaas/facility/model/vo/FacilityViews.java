package com.hiking.gymsaas.facility.model.vo;

import java.time.OffsetDateTime;

/** §13 门店在场/灯控与 §16.4 企业接入就绪视图。 */
public final class FacilityViews {
    private FacilityViews() { }

    public record Occupancy(String storeId, long confirmedInStoreCount, boolean estimateReliable,
                            boolean admissionPaused, String pauseReason, long overdueVisitCount,
                            long openReviewCount, OffsetDateTime asOf) { }

    public record Lighting(String storeId, String mode, int generation, String observedState, String messageHealth,
                           OffsetDateTime pendingOffAt, OffsetDateTime lastHumanAlarmAt, String etag) { }

    public record Operation(String id, String operationNo, String storeId, String deviceId, String userId,
                            String orderId, String visitId, String credentialId, String action, String status,
                            Long generation, String provider, OffsetDateTime acceptedAt,
                            OffsetDateTime executedAt, OffsetDateTime receivedAt, String errorCode,
                            String errorMessage, boolean retryAllowed) { }

    /** 幂等快照：不含 credentialId（敏感字段），对外的 Operation 再补 null。 */
    public record OperationSnapshot(String id, String operationNo, String storeId, String deviceId, String userId,
                                    String orderId, String visitId, String action, String status, Long generation,
                                    String provider, OffsetDateTime acceptedAt, OffsetDateTime executedAt,
                                    OffsetDateTime receivedAt, String errorCode, String errorMessage,
                                    boolean retryAllowed) { }

    public record IntegrationStatus(String accountRef, String provider, boolean enabled,
                                    boolean callbackProtocolVerified, boolean videoAuthorizationVerified,
                                    OffsetDateTime lastReceivedAt, String messageHealth) { }
}
