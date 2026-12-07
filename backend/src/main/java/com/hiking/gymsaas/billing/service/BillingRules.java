package com.hiking.gymsaas.billing.service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;

/** §20.5–20.8、20.11 账单/结算纯规则。 */
public final class BillingRules {
    public static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    public static final Duration MAX_SETTLEMENT_RANGE = Duration.ofDays(93);
    public static final Duration DEFAULT_SETTLEMENT_RANGE = Duration.ofDays(30);
    public static final Duration MAX_BILLING_MONTH = Duration.ofDays(31);
    public static final String TIMEZONE = "Asia/Shanghai";

    private BillingRules() { }

    /** YYYY-MM 北京时间自然月，不晚于当前月。 */
    public static YearMonth parseMonth(String value) {
        try {
            YearMonth month = YearMonth.parse(value);
            if (month.isAfter(YearMonth.now(BEIJING))) {
                throw new IllegalArgumentException("future month");
            }
            return month;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("invalid month");
        }
    }

    public static LocalDateTime monthStartUtc(YearMonth month) {
        return month.atDay(1).atStartOfDay(BEIJING).toInstant().atOffset(ZoneOffset.UTC).toLocalDateTime();
    }

    public static LocalDateTime monthEndUtc(YearMonth month) {
        return month.plusMonths(1).atDay(1).atStartOfDay(BEIJING).toInstant()
                .atOffset(ZoneOffset.UTC).toLocalDateTime();
    }

    public static boolean validSettlementRange(LocalDateTime from, LocalDateTime to) {
        return from != null && to != null && to.isAfter(from)
                && !Duration.between(from, to).minus(MAX_SETTLEMENT_RANGE).isPositive();
    }

    public static boolean cancellable(String status) {
        return "PENDING_PAYMENT".equals(status) || "RESERVED".equals(status);
    }

    public static boolean usedStatus(String status) {
        return "IN_USE".equals(status) || "FINISHED".equals(status) || "CANCELLED".equals(status)
                || "NO_SHOW".equals(status);
    }

    public static String settlementStatus(long paidCent, long dueCent) {
        return paidCent >= dueCent ? "SETTLED" : "PAYMENT_DUE";
    }

    public static String selectedSource(String declared) {
        return "CUSTOMER_DECLARATION".equals(declared) ? "CUSTOMER_DECLARATION" : "DOOR_EVIDENCE";
    }

    public static LocalDateTime parseUtc(String value) {
        try {
            return java.time.OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("invalid datetime");
        }
    }

    public static LocalDate parseDate(String value) {
        try {
            return LocalDate.parse(value);
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("invalid date");
        }
    }
}
