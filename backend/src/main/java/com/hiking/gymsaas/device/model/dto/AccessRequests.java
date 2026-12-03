package com.hiking.gymsaas.device.model.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §8.1/§8.2 与 §16.2 请求体。 */
public final class AccessRequests {
    private AccessRequests() { }

    /** 8.2 申请扫码开门：scanCode 只定位入口设备，不构成授权。 */
    public record OpenRequest(@NotBlank @Size(min = 8, max = 64) String scanCode) { }

    /** 16.2 设置 Mock 设备场景：只影响后续命令。 */
    public record DevScenario(
            @NotBlank @Pattern(regexp = "^(SUCCESS|FAILURE|EXECUTED_TIMEOUT|DUPLICATE_EVENT|DELAYED_EVENT|OFFLINE_RECOVERY)$")
            String scenario) { }
    /** 16.3 注入 Mock 设备事件：与真实事件共用收件箱；字段随事件类型校验。 */
    public record DevEvent(
            @NotBlank @Size(min = 8, max = 191) String eventKey,
            @NotBlank @Pattern(regexp = "^(ENTRY|EXIT|OPEN_RESULT|ONLINE|OFFLINE|HUMAN_ALARM|CREDENTIAL_RESULT|LIGHT_RESULT|DOOR_LEFT_OPEN|LOW_BATTERY)$")
            String eventType,
            @NotNull java.time.OffsetDateTime occurredAt,
            String userId,
            String orderId,
            String operationId,
            @Pattern(regexp = "^(SUCCEEDED|FAILED)$") String result,
            @Min(1) Long generation,
            @Min(0) @Max(100) Integer batteryPercent) { }
}