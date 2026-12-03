package com.hiking.gymsaas.media.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import com.hiking.gymsaas.media.model.vo.MediaViews;

/**
 * 媒体/人脸规则（Q085–Q089 Q104）：
 * 录像查询单次不超过 24 小时；Mock 视频明确标识且 coverageKnown=false；
 * 短期授权仅 5 分钟、明确标识 Mock 测试资源，不伪造真实播放凭据；
 * 人脸能力未验收时 available=false，且不得强制人脸作为唯一通行方式。
 */
public final class MediaRules {
    public static final Duration MAX_VIDEO_RANGE = Duration.ofHours(24);
    public static final Duration AUTHORIZATION_TTL = Duration.ofMinutes(5);
    public static final String CONSENT_VERSION = "v1";
    public static final String PURPOSE = "门店门禁人脸识别通行";
    public static final String DELETION_FLOW = "先撤销设备端人脸权限并确认，再删除私有存储对象，最后标记 DELETED";
    public static final String ALTERNATIVE = "可使用扫码/临时密码通行；人脸不是唯一通行方式";

    private MediaRules() { }

    public static boolean validRange(LocalDateTime start, LocalDateTime end) {
        return start != null && end != null && end.isAfter(start)
                && !Duration.between(start, end).minus(MAX_VIDEO_RANGE).isPositive();
    }

    public static List<MediaViews.Segment> mockSegments(LocalDateTime start, LocalDateTime end) {
        List<MediaViews.Segment> segments = new ArrayList<>();
        LocalDateTime cursor = start;
        while (cursor.isBefore(end)) {
            LocalDateTime next = cursor.plusHours(1).isBefore(end) ? cursor.plusHours(1) : end;
            segments.add(new MediaViews.Segment(at(cursor), at(next), "MOCK"));
            cursor = next;
        }
        return segments;
    }

    public static String authorizationId() {
        return "VA-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
    }

    public static OffsetDateTime at(LocalDateTime utc) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC);
    }
}
