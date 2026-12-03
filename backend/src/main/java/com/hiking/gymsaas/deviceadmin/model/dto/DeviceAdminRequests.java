package com.hiking.gymsaas.deviceadmin.model.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §10.3 登记设备、§10.4 修改配置、§10.5 启停、§10.8 商家开门。 */
public final class DeviceAdminRequests {
    private DeviceAdminRequests() { }

    public record Create(
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String storeId,
            @NotBlank @Size(min = 1, max = 100) String name,
            @NotBlank @Pattern(regexp = "^(ACCESS|LOCK|CAMERA|LIGHT)$") String deviceType,
            @NotBlank @Pattern(regexp = "^(ENTRY|EXIT|INDOOR|ENVIRONMENT)$") String direction,
            @NotBlank @Pattern(regexp = "^(MOCK|EZVIZ)$") String provider,
            @NotBlank @Size(max = 64) String providerAccountRef,
            @NotBlank @Size(max = 128) String providerDeviceId,
            @Size(max = 128) String model,
            @Min(1) Long channelNo,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Update(
            @NotBlank @Size(min = 1, max = 100) String name,
            @Size(max = 128) String model,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Status(
            @NotBlank @Pattern(regexp = "^(ACTIVE|DISABLED)$") String status,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Reason(@NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Open(
            @NotBlank @Pattern(regexp = "^[1-9][0-9]{0,18}$") String orderId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}
