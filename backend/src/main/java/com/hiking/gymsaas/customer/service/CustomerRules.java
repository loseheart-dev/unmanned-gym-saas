package com.hiking.gymsaas.customer.service;

import com.hiking.gymsaas.account.model.entity.CreditEvent;
import java.time.LocalDateTime;

/**
 * 顾客信用/黑名单纯规则（Q069–Q078）：
 * 爽约扣分为负、冲正必须与原事实等额反向；未验证手机号不得输出脱敏号码；
 * keyword 仅支持昵称或用户 ID，不做手机号明文检索。
 */
public final class CustomerRules {
    private CustomerRules() { }

    public static boolean canReverse(CreditEvent original, LocalDateTime nowUtc) {
        return original != null && original.getScoreDelta() != null && original.getScoreDelta() < 0
                && !nowUtc.isBefore(original.getOccurredAt());
    }

    public static int reversalDelta(CreditEvent original) {
        return original == null || original.getScoreDelta() == null ? 0 : -original.getScoreDelta();
    }

    public static boolean isUserIdKeyword(String keyword) {
        return keyword != null && keyword.matches("[1-9][0-9]{0,18}");
    }

    /** 只对已验证号码输出脱敏；当前不保存明文，返回 null。 */
    public static String maskedPhone(boolean verified) {
        return null;
    }

    public static long outstanding(int overtimeAmountCent, int adjustmentCent, int paidCent) {
        return Math.max(0, (long) overtimeAmountCent + adjustmentCent - paidCent);
    }
}
