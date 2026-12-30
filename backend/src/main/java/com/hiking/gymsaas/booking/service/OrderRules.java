package com.hiking.gymsaas.booking.service;

import com.hiking.gymsaas.store.model.entity.Store;
import com.hiking.gymsaas.store.service.StoreRules;
import com.hiking.gymsaas.common.util.UtcTimes;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 下单/支付规则纯函数（Q030–Q039）：
 * 支付截止取下单后 15 分钟与时段开始中较早者；截止必须是严格早于才开始支付；
 * 订单号服务端生成；规则快照字段固定（版本/分钟/宽限/超时单价与封顶/舍入/时区/商家名/门店名）。
 */
public final class OrderRules {
    private static final DateTimeFormatter ORDER_STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();

    private OrderRules() { }

    public static boolean slotInBookingWindow(LocalDateTime nowUtc, LocalDateTime startUtc) {
        var businessDate = nowUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(UtcTimes.BUSINESS_ZONE).toLocalDate();
        return startUtc != null && startUtc.isAfter(nowUtc)
                && startUtc.isBefore(StoreRules.businessDayStartUtc(businessDate.plusDays(StoreRules.BOOKING_DAYS)));
    }

    public static LocalDateTime payDeadline(LocalDateTime nowUtc, LocalDateTime startUtc) {
        LocalDateTime inFifteenMinutes = nowUtc.plusMinutes(15);
        return inFifteenMinutes.isBefore(startUtc) ? inFifteenMinutes : startUtc;
    }

    public static String orderNo(LocalDateTime nowUtc) {
        var random = ThreadLocalRandom.current();
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) suffix.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        return "O" + nowUtc.format(ORDER_STAMP) + suffix;
    }

    public static String paymentNo(LocalDateTime nowUtc) {
        var random = ThreadLocalRandom.current();
        StringBuilder suffix = new StringBuilder(8);
        for (int i = 0; i < 8; i++) suffix.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        return "P" + nowUtc.format(ORDER_STAMP) + suffix;
    }

    /** 订单规则快照：门店名称与计费口径在下单时固化，后续改价不影响既有订单。 */
    public static java.util.Map<String, Object> ruleSnapshot(Store store, String merchantName) {
        var policy = com.hiking.gymsaas.store.service.StorePolicy.of(store);
        var snapshot = new java.util.LinkedHashMap<String,Object>(java.util.Map.of(
                "version", "v1.1",
                "slotMinutes", policy.slotMinutes(),
                "entryGraceMinutes", policy.entryGraceMinutes(),
                "exitGraceMinutes", policy.exitGraceMinutes(),
                "overtimePriceCent", store.getOvertimePriceCent() == null ? 0 : store.getOvertimePriceCent(),
                "overtimeCapCent", store.getOvertimeCapCent() == null ? 0 : store.getOvertimeCapCent(),
                "rounding", "CEIL_MINUTE",
                "timezone", "Asia/Shanghai",
                "merchantName", merchantName,
                "storeName", store.getName()));
        snapshot.put("noShowPenalty", policy.noShowPenalty());
        snapshot.put("noShowLimit", policy.noShowLimit());
        snapshot.put("basePricingMode","ACTUAL_MINUTE_V1");
        return snapshot;
    }

    public static long baseAmount(Store store) {
        return store.getSlotPriceCent() == null ? 0 : store.getSlotPriceCent();
    }
    /** 只接受严格早于支付截止的确认（Q034：恰好截止时刻视为过期）。 */
    public static boolean paymentAllowed(LocalDateTime nowUtc, LocalDateTime payDeadline) {
        return payDeadline != null && nowUtc.isBefore(payDeadline);
    }

    /** 未支付过期判定：截止时刻及之后都算过期。 */
    public static boolean expired(LocalDateTime nowUtc, LocalDateTime payDeadline) {
        return payDeadline == null || !nowUtc.isBefore(payDeadline);
    }
    /** 取消资格（Q068–Q070）：由申请被接受时的状态和时间判断，后续处理耗时不改变资格。 */
    public enum CancelMode { UNPAID_CANCEL, PAID_CANCEL, ALREADY_CANCELLED, ALREADY_CANCEL_PENDING, NOT_CANCELLABLE }

    public static CancelMode cancelMode(String status, LocalDateTime startAt, LocalDateTime nowUtc) {
        if ("CANCELLED".equals(status)) return CancelMode.ALREADY_CANCELLED;
        if ("CANCEL_PENDING".equals(status)) return CancelMode.ALREADY_CANCEL_PENDING;
        if ("PENDING_PAYMENT".equals(status)) return CancelMode.UNPAID_CANCEL;
        if ("RESERVED".equals(status)) {
            return startAt != null && startAt.isAfter(nowUtc) ? CancelMode.PAID_CANCEL : CancelMode.NOT_CANCELLABLE;
        }
        return CancelMode.NOT_CANCELLABLE;
    }

    /** 已实际使用/已结束的订单不能按"未使用"取消（Q073），应走账单复核赔付。 */
    public static boolean alreadyUsed(String status) {
        return java.util.List.of("IN_USE", "FINISHED", "NO_SHOW", "NO_SHOW_PENDING").contains(status);
    }
}
