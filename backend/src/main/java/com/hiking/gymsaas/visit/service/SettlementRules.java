package com.hiking.gymsaas.visit.service;

import com.hiking.gymsaas.booking.service.OrderRules;
import java.time.LocalDateTime;

/**
 * 结算规则纯函数（Q061–Q067）：
 * 在场查询只返回实时预估（isEstimate=true，不最终扣款）；已离场返回确认版本；
 * 只有 LEFT + PAYMENT_DUE + 无未决复核才允许补缴；超时费按末单快照分钟单价与封顶计算。
 */
public final class SettlementRules {
    private SettlementRules() { }

    public record Estimate(long minutes, long amountCent) { }

    public static Estimate liveEstimate(LocalDateTime authorizedEndAt, LocalDateTime nowUtc,
                                        long overtimePriceCent, long overtimeCapCent) {
        long minutes = VisitRules.overtimeMinutes(authorizedEndAt, nowUtc);
        return new Estimate(minutes, VisitRules.overtime(minutes, overtimePriceCent, overtimeCapCent).amountCent());
    }

    public static boolean canMockPay(String visitStatus, String settlementStatus, boolean reviewRequired,
                                     long remainingCent) {
        return "LEFT".equals(visitStatus) && "PAYMENT_DUE".equals(settlementStatus)
                && !reviewRequired && remainingCent > 0;
    }

    /** 结算修订原因/版本+1（append-only）。 */
    public static long nextVersion(long currentVersion) {
        return currentVersion + 1;
    }

    /** 超时补缴业务键：结算版本级唯一，换 HTTP 幂等键也不会重复收费（Q067）。 */
    public static String overtimeBusinessKey(long visitId, long settlementVersion) {
        return "OT_FEE:" + visitId + ":" + settlementVersion;
    }

    public static String overtimePaymentNo(LocalDateTime nowUtc) {
        return OrderRules.paymentNo(nowUtc);
    }
    /** 多付待退：已付超过本版应收的部分（Q066）。 */
    public static long refundDue(long totalDueCent, long paidCent) {
        return Math.max(0, paidCent - totalDueCent);
    }

    /** 单笔原流水可退上限 = min(原款未退金额, 当前多付待退)。 */
    public static long refundable(long originalAmountCent, long refundedCent, long refundDueCent) {
        return Math.max(0, Math.min(originalAmountCent - refundedCent, refundDueCent));
    }
}