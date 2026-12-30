package com.hiking.gymsaas.visit.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 到店/结算规则纯函数（Q042 Q046 Q052–Q064）：
 * 超时只针对连续窗口末端之后的部分，分钟向上取整，单价与封顶取**末单规则快照**；
 * 结束锻炼用服务端时间确认离场，一次计算。
 */
public final class VisitRules {
    private static final DateTimeFormatter VISIT_STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();

    private VisitRules() { }

    public record Overtime(long minutes, long amountCent) { }

    public static com.hiking.gymsaas.visit.model.vo.VisitViews.BaseCharge baseCharge(
            com.hiking.gymsaas.booking.model.entity.BookingOrder order, LocalDateTime entry, LocalDateTime end, String mode) {
        var from = entry.isAfter(order.getStartAt()) ? entry : order.getStartAt();
        var to = end.isBefore(order.getEndAt()) ? end : order.getEndAt();
        long elapsed = Math.max(0,Duration.between(from,to).toMillis());
        long slot = Duration.between(order.getStartAt(),order.getEndAt()).toMinutes();
        long prepaid = order.getBaseAmountCent();
        long minutes = 0;
        long usage = prepaid;
        if ("ACTUAL_MINUTE_V1".equals(mode)) {
            minutes = Math.min(slot,(elapsed+59999)/60000);
            usage = java.math.BigInteger.valueOf(prepaid).multiply(java.math.BigInteger.valueOf(minutes))
                    .add(java.math.BigInteger.valueOf(slot/2)).divide(java.math.BigInteger.valueOf(slot)).longValueExact();
        }
        return new com.hiking.gymsaas.visit.model.vo.VisitViews.BaseCharge(order.getId(),elapsed,minutes,prepaid,usage,prepaid-usage);
    }

    public static LocalDateTime billingEnd(LocalDateTime end, com.fasterxml.jackson.databind.JsonNode rule) {
        return end.plusMinutes(rule == null ? 0 : rule.path("exitGraceMinutes").asInt(0));
    }

    /** 超时分钟：仅计算 authorizedEndAt 之后的部分，向上取整分钟。 */
    public static long overtimeMinutes(LocalDateTime authorizedEndAt, LocalDateTime exitAt) {
        if (authorizedEndAt == null || exitAt == null || !exitAt.isAfter(authorizedEndAt)) return 0;
        Duration elapsed = Duration.between(authorizedEndAt, exitAt);
        return elapsed.toMinutes() + (elapsed.toSecondsPart() != 0 || elapsed.getNano() != 0 ? 1 : 0);
    }

    public static Overtime overtime(long overtimeMinutes, long overtimePriceCent, long overtimeCapCent) {
        if (overtimeMinutes <= 0) return new Overtime(0, 0);
        long amount = Math.min(overtimeMinutes * overtimePriceCent, overtimeCapCent);
        return new Overtime(overtimeMinutes, Math.max(0, amount));
    }

    public static long remaining(long totalDueCent, long paidCent) {
        return Math.max(0, totalDueCent - paidCent);
    }

    /** 无争议且已付清 → SETTLED；仍需补缴 → PAYMENT_DUE；有争议 → REVIEW_REQUIRED。 */
    public static String settlementStatus(boolean reviewRequired, long remainingCent) {
        if (reviewRequired) return "REVIEW_REQUIRED";
        return remainingCent > 0 ? "PAYMENT_DUE" : "SETTLED";
    }

    public static String visitNo(LocalDateTime nowUtc) {
        var random = ThreadLocalRandom.current();
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) suffix.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        return "V" + nowUtc.format(VISIT_STAMP) + suffix;
    }
}
