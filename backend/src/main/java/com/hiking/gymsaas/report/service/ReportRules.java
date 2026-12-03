package com.hiking.gymsaas.report.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * 报表规则纯函数（Q089–Q104）：
 * 自然日按北京时间划分；趋势最多 31 天；平均单笔按分四舍五入、分母 0 返回 null；
 * 统计不把 Mock 现金当真实营收（paymentChannel=MOCK）。
 */
public final class ReportRules {
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    public static final int MAX_TREND_DAYS = 31;

    private ReportRules() { }

    public static LocalDate parseDate(String value) {
        if (value == null || !value.matches("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")) {
            throw new IllegalArgumentException("date");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("date");
        }
    }

    /** 北京时间自然日 [00:00, 次日 00:00) 对应的 UTC 时间。 */
    public static LocalDateTime dayStartUtc(LocalDate date) {
        return date.atStartOfDay(BUSINESS_ZONE).toLocalDateTime().minusHours(8);
    }

    public static LocalDateTime dayEndUtc(LocalDate date) {
        return date.plusDays(1).atStartOfDay(BUSINESS_ZONE).toLocalDateTime().minusHours(8);
    }

    public static long trendDays(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) throw new IllegalArgumentException("range");
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (days > MAX_TREND_DAYS) throw new IllegalArgumentException("range");
        return days;
    }

    public static Long averageReceipt(long receiptCent, long payingOrderCount) {
        if (payingOrderCount <= 0) return null;
        return Math.round((double) receiptCent / payingOrderCount);
    }

    public static LocalDate today() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    public static boolean notFuture(LocalDate date) {
        return date != null && !date.isAfter(today());
    }
}
