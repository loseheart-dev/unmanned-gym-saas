package com.hiking.gymsaas.media.model.vo;

import java.time.OffsetDateTime;
import java.util.List;

/** §11 视频预览/回放与 §12 人脸资料视图。 */
public final class MediaViews {
    private MediaViews() { }

    public record Segment(OffsetDateTime startAt, OffsetDateTime endAt, String storageType) { }

    public record RecordingSegments(String deviceId, List<Segment> segments, String provider,
                                    boolean coverageKnown) {
        public RecordingSegments {
            segments = List.copyOf(segments);
        }
    }

    public record VideoAuthorization(String deviceId, String mode, String provider, OffsetDateTime expiresAt,
                                     String authorizationId, String playbackUrl, String playbackToken,
                                     OffsetDateTime startAt, OffsetDateTime endAt) { }

    public record FaceConsent(String merchantId, boolean available, String consentVersion, String purpose,
                              Integer retentionDays, String deletionFlow, String alternative) { }

    public record FaceProfile(String id, String merchantId, String consentVersion, OffsetDateTime consentAt,
                              OffsetDateTime expiresAt, String status, OffsetDateTime deletedAt) { }
}
