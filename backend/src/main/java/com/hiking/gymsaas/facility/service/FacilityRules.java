package com.hiking.gymsaas.facility.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * 灯控规则纯函数（Q085–Q089）：
 * 人工模式与自动模式互斥；generation 单调递增使旧关灯任务失效；
 * Mock 执行结果可确定映射（SUCCESS→SUCCEEDED、FAILURE→FAILED，其余保持 PENDING 等事件）。
 */
public final class FacilityRules {
    private FacilityRules() { }

    public static int nextGeneration(int current) {
        return current < 0 ? 1 : current + 1;
    }

    public static String mockStatus(String scenario) {
        if ("SUCCESS".equals(scenario)) return "SUCCEEDED";
        if ("FAILURE".equals(scenario)) return "FAILED";
        return "PENDING";
    }

    public static String observedState(String latestLightAction) {
        if ("LIGHT_ON".equals(latestLightAction)) return "ON";
        if ("LIGHT_OFF".equals(latestLightAction)) return "OFF";
        return "UNKNOWN";
    }

    public static String etag(String mode, int generation, String messageHealth, String observedState) {
        String raw = mode + "|" + generation + "|" + messageHealth + "|" + observedState;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return "\"" + HexFormat.of().formatHex(digest, 0, 12) + "\"";
        } catch (Exception ex) {
            return "\"" + Integer.toHexString(raw.hashCode()) + "\"";
        }
    }

    public static boolean validMode(String mode) {
        return "AUTO".equals(mode) || "MANUAL".equals(mode);
    }
}
