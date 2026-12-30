package com.hiking.gymsaas.device.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record QuickTestRequest(@NotBlank String userId, @NotBlank String gateId, @NotNull Scenario scenario) {
    public enum Scenario { ENTRY, ENDING, OVERTIME }
}
