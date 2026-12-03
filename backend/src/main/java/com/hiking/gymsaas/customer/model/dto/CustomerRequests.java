package com.hiking.gymsaas.customer.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** §5.8 黑名单、§5.10 信用冲正、§5.11 提前解除预约限制。 */
public final class CustomerRequests {
    private CustomerRequests() { }

    public record Blacklist(
            @NotNull Boolean blocked,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Reversal(
            @NotBlank @Size(max = 19) String reviewTaskId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Release(@NotBlank @Size(min = 1, max = 500) String reason) { }
}
