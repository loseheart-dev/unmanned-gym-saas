package com.hiking.gymsaas.deviceadmin.service;

import com.hiking.gymsaas.device.model.entity.Device;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 设备管理规则（Q085–Q089）：
 * 扫码码只是入口定位、不是授权；可写配置变化必须改变 ETag；未知在线状态不可当在线；
 * 重试只允许"确定未执行"的失败命令，且必须生成新命令并保留旧命令历史。
 */
public final class DeviceAdminRules {
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();

    private DeviceAdminRules() { }

    public static String scanCode() {
        var random = ThreadLocalRandom.current();
        StringBuilder code = new StringBuilder(20);
        code.append("S");
        for (int i = 0; i < 19; i++) code.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        return code.toString();
    }

    public static boolean needsScanCode(String deviceType, String direction) {
        return ("ACCESS".equals(deviceType) || "LOCK".equals(deviceType)) && "ENTRY".equals(direction);
    }

    public static String etag(Device device) {
        String raw = device.getId() + "|" + device.getName() + "|" + device.getModel() + "|"
                + device.getDeviceType() + "|" + device.getDirection() + "|" + device.getStatus() + "|"
                + device.getScanCode();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return "\"" + HexFormat.of().formatHex(digest, 0, 12) + "\"";
        } catch (Exception ex) {
            return "\"" + Integer.toHexString(raw.hashCode()) + "\"";
        }
    }

    public static boolean retryable(String status, boolean hasOrderEnd) {
        return "FAILED".equals(status);
    }

    public static String reconciliedStatusMock(String scenario) {
        if ("SUCCESS".equals(scenario)) return "SUCCEEDED";
        if ("FAILURE".equals(scenario)) return "FAILED";
        return "UNKNOWN";
    }
}
