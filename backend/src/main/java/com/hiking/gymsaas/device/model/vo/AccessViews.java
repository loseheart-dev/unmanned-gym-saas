package com.hiking.gymsaas.device.model.vo;

import java.time.OffsetDateTime;
import java.util.List;

/** §8.1–§8.3、§8.10、§16.2 视图。 */
public final class AccessViews {
    private AccessViews() { }

    public record AccessPoint(String deviceId, String storeId, String merchantId, String name, String direction,
                              String provider, String onlineStatus, boolean supportsRemoteOpen,
                              String storeName, String orderId) { }

    public record Operation(String id, String operationNo, String deviceId, String orderId, String action,
                            String status, String provider, OffsetDateTime acceptedAt,
                            OffsetDateTime executedAt, OffsetDateTime receivedAt, String errorCode, String message,
                            boolean canConfirmEntry, OffsetDateTime confirmEntryExpiresAt, boolean retryAllowed,
                            String visitId, OffsetDateTime visitStartedAt, String autoEntryState) { }

    public record OrderAccess(String orderId, OffsetDateTime authorizedEndAt, List<Credential> credentials,
                              boolean canRequestOpen, String unavailableReason, boolean studioPasswordAvailable,
                              OffsetDateTime accessStartsAt, String servicePhone, String pauseReason) { }

    public record Credential(String id, String deviceId, String userId, String credentialType, long generation,
                             Long observedGeneration, String observedStatus, List<Window> windows,
                             String lastError, String provider) { }

    public record Window(String id, long generation, OffsetDateTime validFrom, OffsetDateTime validTo,
                         List<String> basisOrderIds) { }

    public record DevScenarioResult(String deviceId, String scenario) { }

    public record EventResult(String eventId, boolean duplicate, String processingStatus) { }
}
