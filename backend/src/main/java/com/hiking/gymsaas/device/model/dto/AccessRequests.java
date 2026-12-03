package com.hiking.gymsaas.device.model.dto;

import jakarta.validation.constraints.NotBlank;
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
}
