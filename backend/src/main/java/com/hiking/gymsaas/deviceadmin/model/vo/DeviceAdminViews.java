package com.hiking.gymsaas.deviceadmin.model.vo;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.List;

/** §10 设备管理视图。 */
public final class DeviceAdminViews {
    private DeviceAdminViews() { }

    public record Device(String id, String storeId, String name, String deviceType, String direction,
                         String provider, String model, String status, String onlineStatus, Integer batteryPercent,
                         OffsetDateTime observedAt, String scanCode, JsonNode capabilities, String etag, String providerAccountRef) { }

    public record Operation(String id, String operationNo, String storeId, String deviceId, String userId,
                            String orderId, String visitId, String credentialId, String action, String status,
                            Long generation, String provider, OffsetDateTime acceptedAt,
                            OffsetDateTime executedAt, OffsetDateTime receivedAt, String errorCode,
                            String errorMessage, boolean retryAllowed) { }

    /** 幂等快照：不含 credentialId（敏感字段），对外响应补 null。 */
    public record OperationSnapshot(String id, String operationNo, String storeId, String deviceId, String userId,
                                    String orderId, String visitId, String action, String status, Long generation,
                                    String provider, OffsetDateTime acceptedAt, OffsetDateTime executedAt,
                                    OffsetDateTime receivedAt, String errorCode, String errorMessage,
                                    boolean retryAllowed) { }

    public record Event(String id, String deviceId, String eventType, OffsetDateTime occurredAt,
                        OffsetDateTime receivedAt, boolean identityReliable, String matchedUserId,
                        String matchedOrderId, String operationId, String processingStatus, String summary,
                        String provider) { }

    public record Person(String id, String deviceId, String userId, String providerPersonId,
                         OffsetDateTime createdAt) { }

    public record CredentialWindow(OffsetDateTime validFrom, OffsetDateTime validTo, List<String> basisOrderIds) {
        public CredentialWindow {
            basisOrderIds = basisOrderIds == null ? List.of() : List.copyOf(basisOrderIds);
        }
    }

    public record Credential(String id, String deviceId, String userId, String credentialType, long generation,
                             Long observedGeneration, String observedStatus, List<CredentialWindow> windows,
                             String lastError, String provider) {
        public Credential {
            windows = List.copyOf(windows);
        }
    }

    /** 幂等快照：字段名不含 credential（敏感词），对外再映射为 Credential。 */
    public record CredentialSnapshot(String id, String deviceId, String userId, String type, long generation,
                                     Long observedGeneration, String observedStatus,
                                     List<CredentialWindow> windows, String lastError, String provider) {
        public CredentialSnapshot {
            windows = List.copyOf(windows);
        }
    }

    public record ScanCodeRotation(String deviceId, String scanCode, String storeId) { }
}
