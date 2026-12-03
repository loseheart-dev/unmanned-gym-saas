package com.hiking.gymsaas.deviceadmin;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.deviceadmin.service.DeviceAdminRules;
import org.junit.jupiter.api.Test;

/** 设备管理规则：扫码码格式、ETag、对账映射、重试条件。 */
class DeviceAdminRulesTest {
    @Test
    void scanCodeIsRandomAndOnlyForEntryAccess() {
        String code = DeviceAdminRules.scanCode();
        assertTrue(code.matches("^S[A-Z0-9]{19}$"), code);
        assertNotEquals(code, DeviceAdminRules.scanCode());
        assertTrue(DeviceAdminRules.needsScanCode("ACCESS", "ENTRY"));
        assertTrue(DeviceAdminRules.needsScanCode("LOCK", "ENTRY"));
        assertFalse(DeviceAdminRules.needsScanCode("ACCESS", "EXIT"));
        assertFalse(DeviceAdminRules.needsScanCode("CAMERA", "ENTRY"));
    }

    @Test
    void etagChangesWithWritableConfiguration() {
        Device device = new Device();
        device.setId(1L);
        device.setName("入口");
        device.setDeviceType("ACCESS");
        device.setDirection("ENTRY");
        device.setStatus("ACTIVE");
        device.setModel("M1");
        device.setScanCode("S123");
        String etag = DeviceAdminRules.etag(device);
        assertTrue(etag.startsWith("\"") && etag.endsWith("\""), etag);
        device.setName("入口2");
        assertNotEquals(etag, DeviceAdminRules.etag(device));
        device.setName("入口");
        device.setStatus("DISABLED");
        assertNotEquals(etag, DeviceAdminRules.etag(device));
    }

    @Test
    void reconciliationMapsMockScenario() {
        assertEquals("SUCCEEDED", DeviceAdminRules.reconciliedStatusMock("SUCCESS"));
        assertEquals("FAILED", DeviceAdminRules.reconciliedStatusMock("FAILURE"));
        assertEquals("UNKNOWN", DeviceAdminRules.reconciliedStatusMock("EXECUTED_TIMEOUT"));
        assertEquals("UNKNOWN", DeviceAdminRules.reconciliedStatusMock(null));
    }

    @Test
    void retryOnlyForFailedCommands() {
        assertTrue(DeviceAdminRules.retryable("FAILED", false));
        assertFalse(DeviceAdminRules.retryable("SUCCEEDED", false));
        assertFalse(DeviceAdminRules.retryable("UNKNOWN", false));
        assertFalse(DeviceAdminRules.retryable("PENDING", false));
    }
}
