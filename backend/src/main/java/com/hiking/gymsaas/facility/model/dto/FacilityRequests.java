package com.hiking.gymsaas.facility.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §13.3 灯控模式、§13.4 人工灯控命令。 */
public final class FacilityRequests {
    private FacilityRequests() { }

    public record ModeSwitch(
            @NotBlank @Pattern(regexp = "^(AUTO|MANUAL)$") String mode,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record LightCommand(
            @NotBlank @Size(max = 19) String deviceId,
            @NotBlank @Pattern(regexp = "^(LIGHT_ON|LIGHT_OFF)$") String action,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}
