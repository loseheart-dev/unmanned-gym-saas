package com.hiking.gymsaas.review;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.review.service.ReviewRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 复核规则：时间可信性、原窗口补记、证据摘要白名单。 */
class ReviewRulesTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 25, 12, 0);
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 25, 10, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 11, 25, 11, 0);

    @Test
    void confirmedTimesMustBePastAndExitAfterEntry() {
        assertTrue(ReviewRules.validPastTime(NOW.minusMinutes(1), NOW));
        assertFalse(ReviewRules.validPastTime(NOW.plusSeconds(1), NOW));
        assertTrue(ReviewRules.validExitRange(START, END, NOW));
        assertFalse(ReviewRules.validExitRange(END, START, NOW));
        assertFalse(ReviewRules.validExitRange(START, NOW.plusMinutes(1), NOW));
    }

    @Test
    void manualEntryMustStayInOriginalWindow() {
        assertTrue(ReviewRules.withinOriginalWindow(START.minusMinutes(30), START, END, NOW));
        assertTrue(ReviewRules.withinOriginalWindow(START.plusMinutes(10), START, END, NOW));
        assertFalse(ReviewRules.withinOriginalWindow(START.minusMinutes(31), START, END, NOW));
        assertFalse(ReviewRules.withinOriginalWindow(END, START, END, NOW));
        assertFalse(ReviewRules.withinOriginalWindow(NOW.plusMinutes(1), START, END, NOW));
    }

    @Test
    void evidenceTimesIdentifyUtcAndKeepExplicitOffsets() {
        var evidence = new ObjectMapper().createObjectNode();
        evidence.put("observedAt", "2026-12-29T07:36:45.48");
        assertEquals("observedAt=2026-12-29T07:36:45.48Z", ReviewRules.summarizeEvidence(evidence, 128));
        evidence.put("observedAt", "2026-12-29T15:36:45+08:00");
        assertEquals("observedAt=2026-12-29T15:36:45+08:00", ReviewRules.summarizeEvidence(evidence, 128));
    }

    @Test
    void evidenceSummaryKeepsOnlyWhitelistedKeys() throws Exception {
        var evidence = new ObjectMapper().readTree(
                "{\"timeReliability\":\"RELIABLE\",\"note\":\"录像核对\",\"rawPayload\":\"secret\",\"battery\":9}");
        String summary = ReviewRules.summarizeEvidence(evidence, 300);
        assertTrue(summary.contains("timeReliability=RELIABLE"), summary);
        assertTrue(summary.contains("note=录像核对"), summary);
        assertFalse(summary.contains("rawPayload"), summary);
        assertFalse(summary.contains("battery"), summary);
        assertEquals("", ReviewRules.summarizeEvidence(null, 10));
        assertEquals(20, ReviewRules.summarizeEvidence(evidence, 20).length());
    }

    @Test
    void taskSummaryContainsCategoryAndRefs() {
        assertEquals("SUSPECTED_EXIT / visit=7 / order=9", ReviewRules.summary("SUSPECTED_EXIT", 7L, 9L));
        assertEquals("UNKNOWN", ReviewRules.summary(null, null, null));
    }

    @Test
    void presenceCategoriesRequireVerifiedPresenceBeforeClose() {
        assertTrue(ReviewRules.presenceCategory("SUSPECTED_EXIT"));
        assertTrue(ReviewRules.presenceCategory("MISSING_ENTRY"));
        assertTrue(ReviewRules.presenceCategory("SUSPECTED_INTRUSION"));
        assertTrue(ReviewRules.presenceCategory("HUMAN_ALARM"));
        assertFalse(ReviewRules.presenceCategory("CARD_REFUND"));
        assertFalse(ReviewRules.presenceCategory(null));
    }
}
