package com.hiking.gymsaas.report.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** §15.3 手动刷新指定日报。 */
public final class ReportRequests {
    private ReportRequests() { }

    public record Refresh(
            @NotBlank @Pattern(regexp = "^[0-9]{4}-[0-9]{2}-[0-9]{2}$") String date,
            @Size(max = 19) String storeId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}
