package com.hiking.gymsaas.device;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.device.service.DeviceRules;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** 门禁规则纯函数：开门窗口、确认入场窗口、重试与命令号格式。 */
class DeviceRulesTest {
    private static final LocalDateTime START = LocalDateTime.of(2026, 11, 25, 10, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 11, 25, 11, 0);

    @Test
    void openWindowStartsThirtyMinutesEarlyAndEndsAtSlotEnd() {
        assertTrue(DeviceRules.openWindow(START.minusMinutes(30), START, END));
        assertFalse(DeviceRules.openWindow(START.minusMinutes(31), START, END));
        assertTrue(DeviceRules.openWindow(START.plusMinutes(30), START, END));
        assertFalse(DeviceRules.openWindow(END, START, END));
        assertFalse(DeviceRules.openWindow(START, null, END));
    }

    @Test
    void confirmEntryRequiresReliableSuccessWithinFiveMinutes() {
        LocalDateTime executed = START.plusMinutes(1);
        assertTrue(DeviceRules.canConfirmEntry("SUCCEEDED", "RESERVED", executed, START, END, true,
                executed.plusMinutes(4)));
        // 超过成功结果 5 分钟：必须重新开门
        assertFalse(DeviceRules.canConfirmEntry("SUCCEEDED", "RESERVED", executed, START, END, true,
                executed.plusMinutes(5)));
        // 失败/未知不能确认；订单非有效预约不能确认；门店禁止入场不能确认
        assertFalse(DeviceRules.canConfirmEntry("FAILED", "RESERVED", executed, START, END, true, START));
        assertFalse(DeviceRules.canConfirmEntry("UNKNOWN", "RESERVED", executed, START, END, true, START));
        assertFalse(DeviceRules.canConfirmEntry("SUCCEEDED", "CANCELLED", executed, START, END, true, START));
        assertFalse(DeviceRules.canConfirmEntry("SUCCEEDED", "RESERVED", executed, START, END, false, START));
        // 距开始超过 30 分钟前也不能确认（Q051 有效入场窗口）
        LocalDateTime early = START.minusMinutes(45);
        assertFalse(DeviceRules.canConfirmEntry("SUCCEEDED", "RESERVED", early, START, END, true, early));
    }

    @Test
    void unknownIsNotRetriedButFailedMayRetryWithinWindow() {
        LocalDateTime now = START.minusMinutes(5);
        assertTrue(DeviceRules.retryAllowed("FAILED", END, now));
        assertFalse(DeviceRules.retryAllowed("FAILED", END, END));
        assertFalse(DeviceRules.retryAllowed("UNKNOWN", END, now));
        assertFalse(DeviceRules.retryAllowed("SUCCEEDED", END, now));
    }

    @Test
    void operationNumbersAreServerGenerated() {
        String no = DeviceRules.operationNo(LocalDateTime.of(2026, 11, 25, 10, 0, 3));
        assertTrue(no.matches("^OP20261125100003[A-Z0-9]{6}$"), no);
        assertNotEquals(no, DeviceRules.operationNo(LocalDateTime.of(2026, 11, 25, 10, 0, 3)));
    }
}
