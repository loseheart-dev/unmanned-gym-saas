package com.hiking.gymsaas.device.service;

import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 门禁规则纯函数（Q049–Q059）：
 * 入场宽限按下单快照，离场宽限只影响计费，不延长入场资格；
 * 本人确认入场必须"可靠执行成功 + 订单仍有效 + 门店允许入场 + 成功结果 5 分钟内"；
 * UNKNOWN 不等于失败，不允许自动重试；FAILED 在窗口内可安全重试。
 */
public final class DeviceRules {
    public static final int EARLY_OPEN_MINUTES = 5;
    public static final int CONFIRM_WINDOW_MINUTES = 5;
    private static final DateTimeFormatter OPERATION_STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();

    private DeviceRules() { }

    public static boolean supportsRemoteOpen(com.fasterxml.jackson.databind.JsonNode capabilities) {
        return capabilities != null && capabilities.path("remoteOpen").isBoolean()
                && capabilities.path("remoteOpen").booleanValue();
    }

    public static LocalDateTime accessStart(BookingOrder order) {
        var rule = order.getRuleSnapshot();
        int grace = rule == null || "v1.0".equals(rule.path("version").asText()) ? EARLY_OPEN_MINUTES
                : rule.path("entryGraceMinutes").asInt(EARLY_OPEN_MINUTES);
        return order.getStartAt().minusMinutes(grace);
    }

    public static boolean openWindow(LocalDateTime nowUtc, BookingOrder order) {
        return nowUtc != null && nowUtc.isBefore(order.getEndAt()) && !nowUtc.isBefore(accessStart(order));
    }

    public static boolean openWindow(LocalDateTime nowUtc, LocalDateTime startAt, LocalDateTime endAt) {
        if (startAt == null || endAt == null) return false;
        return nowUtc.isBefore(endAt) && !nowUtc.isBefore(startAt.minusMinutes(EARLY_OPEN_MINUTES));
    }

    public static LocalDateTime confirmEntryExpiresAt(LocalDateTime executedAt) {
        return executedAt == null ? null : executedAt.plusMinutes(CONFIRM_WINDOW_MINUTES);
    }

    public static boolean canConfirmEntry(String operationStatus, BookingOrder order, LocalDateTime executedAt,
                                          boolean admissionAllowed, LocalDateTime nowUtc) {
        return "SUCCEEDED".equals(operationStatus) && "RESERVED".equals(order.getStatus()) && admissionAllowed
                && openWindow(executedAt, order) && openWindow(nowUtc, order) && !nowUtc.isBefore(executedAt)
                && nowUtc.isBefore(confirmEntryExpiresAt(executedAt));
    }

    public static boolean canConfirmEntry(String operationStatus, String orderStatus, LocalDateTime executedAt,
                                          LocalDateTime orderStartAt, LocalDateTime orderEndAt,
                                          boolean admissionAllowed, LocalDateTime nowUtc) {
        if (!"SUCCEEDED".equals(operationStatus) || executedAt == null) return false;
        if (!"RESERVED".equals(orderStatus) || !admissionAllowed) return false;
        if (nowUtc.isBefore(executedAt) || !openWindow(executedAt,orderStartAt,orderEndAt)
                || !openWindow(nowUtc,orderStartAt,orderEndAt)) {
            return false;
        }
        return nowUtc.isBefore(executedAt.plusMinutes(CONFIRM_WINDOW_MINUTES));
    }

    public static boolean retryAllowed(String operationStatus, LocalDateTime orderEndAt, LocalDateTime nowUtc) {
        return "FAILED".equals(operationStatus) && orderEndAt != null && nowUtc.isBefore(orderEndAt);
    }

    public static String operationNo(LocalDateTime nowUtc) {
        var random = ThreadLocalRandom.current();
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) suffix.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        return "OP" + nowUtc.format(OPERATION_STAMP) + suffix;
    }
}
