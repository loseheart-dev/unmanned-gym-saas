package com.hiking.gymsaas.media;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.media.service.MediaRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 媒体/人脸规则：24 小时查询上限、Mock 片段、授权 ID、人脸政策。 */
class MediaRulesTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 25, 0, 0);

    @Test
    void videoRangeAtMost24Hours() {
        assertTrue(MediaRules.validRange(START, START.plusHours(1)));
        assertTrue(MediaRules.validRange(START, START.plusHours(24)));
        assertFalse(MediaRules.validRange(START, START.plusHours(24).plusSeconds(1)));
        assertFalse(MediaRules.validRange(START, START));
        assertFalse(MediaRules.validRange(START, START.minusHours(1)));
    }

    @Test
    void mockSegmentsCoverRangeInHourlyChunks() {
        var segments = MediaRules.mockSegments(START, START.plusMinutes(150));
        assertEquals(3, segments.size());
        assertEquals(MediaRules.at(START), segments.get(0).startAt());
        assertEquals("MOCK", segments.get(0).storageType());
        assertEquals(MediaRules.at(START.plusMinutes(150)), segments.get(2).endAt());
        assertTrue(MediaRules.mockSegments(START, START.plusMinutes(150)).stream()
                .allMatch(segment -> segment.endAt().isAfter(segment.startAt())));
    }

    @Test
    void authorizationIdIsOpaqueAndUnique() {
        String first = MediaRules.authorizationId();
        String second = MediaRules.authorizationId();
        assertTrue(first.matches("^VA-[A-Z0-9]{20}$"), first);
        assertNotEquals(first, second);
        assertEquals(MediaRules.AUTHORIZATION_TTL, java.time.Duration.ofMinutes(5));
    }

    @Test
    void facePolicyKeepsAlternativeAndDeletionFlow() {
        assertEquals("v1", MediaRules.CONSENT_VERSION);
        assertNotNull(MediaRules.DELETION_FLOW);
        assertTrue(MediaRules.ALTERNATIVE.contains("扫码"));
        assertNull(MediaRules.at(null));
    }
}
