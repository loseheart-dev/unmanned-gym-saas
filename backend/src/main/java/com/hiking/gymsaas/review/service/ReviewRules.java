package com.hiking.gymsaas.review.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 复核规则纯函数（Q057 Q072 Q093–Q099 Q104）：
 * 人工确认的时间不得是未来、离场必须晚于入场；补记入场必须落在原合法窗口内；
 * 证据摘要只输出白名单字段并截断，避免泄露完整原始报文。
 */
public final class ReviewRules {
    private static final List<String> ALLOWED_EVIDENCE_KEYS =
            List.of("timeReliability", "source", "note", "observedAt", "category", "confidence", "mock");

    private ReviewRules() { }

    public static boolean validPastTime(LocalDateTime confirmedAt, LocalDateTime nowUtc) {
        return confirmedAt != null && !confirmedAt.isAfter(nowUtc);
    }

    public static boolean validExitRange(LocalDateTime entryAt, LocalDateTime exitAt, LocalDateTime nowUtc) {
        return entryAt != null && exitAt != null && exitAt.isAfter(entryAt) && !exitAt.isAfter(nowUtc);
    }

    /** 补记入场必须落在原订单合法入场窗口（开始前 30 分钟至时段结束）。 */
    public static boolean withinOriginalWindow(LocalDateTime entryAt, LocalDateTime slotStart,
                                               LocalDateTime slotEnd, LocalDateTime nowUtc) {
        return entryAt != null && slotStart != null && slotEnd != null
                && !entryAt.isBefore(slotStart.minusMinutes(30)) && entryAt.isBefore(slotEnd)
                && !entryAt.isAfter(nowUtc);
    }

    public static String summarizeEvidence(JsonNode evidence, int maxLength) {
        if (evidence == null || evidence.isNull() || evidence.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        evidence.fieldNames().forEachRemaining(key -> {
            if (ALLOWED_EVIDENCE_KEYS.contains(key)) {
                JsonNode value = evidence.get(key);
                String text = value == null || value.isNull() ? "null"
                        : value.isValueNode() ? value.asText() : value.getNodeType().name();
                // Database events use UTC timestamps without a suffix. Preserve explicit offsets from devices.
                if ("observedAt".equals(key) && text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+")) {
                    text += "Z";
                }
                parts.add(key + "=" + text);
            }
        });
        String summary = String.join("; ", parts);
        if (summary.isEmpty()) summary = "evidence:" + evidence.getNodeType().name();
        return summary.length() > maxLength ? summary.substring(0, maxLength) : summary;
    }

    /** 影响在场核验的待办：未核实在场前关闭会与到店事实冲突（Q104）。 */
    public static boolean presenceCategory(String category) {
        return category != null && java.util.Set.of("SUSPECTED_EXIT", "MISSING_ENTRY",
                "SUSPECTED_INTRUSION", "DOOR_LEFT_OPEN", "HUMAN_ALARM").contains(category);
    }

    public static String summary(String category, Long visitId, Long orderId) {
        StringBuilder text = new StringBuilder(category == null ? "UNKNOWN" : category);
        if (visitId != null) text.append(" / visit=").append(visitId);
        if (orderId != null) text.append(" / order=").append(orderId);
        return text.length() > 200 ? text.substring(0, 200) : text.toString();
    }

    static String durationText(Duration ignored) { return ignored == null ? "" : ignored.toString(); }
}
