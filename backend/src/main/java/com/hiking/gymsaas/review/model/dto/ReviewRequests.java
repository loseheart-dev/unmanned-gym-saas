package com.hiking.gymsaas.review.model.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** §14.3–§14.7 复核动作请求体。 */
public final class ReviewRequests {
    private ReviewRequests() { }

    public record Processing(
            @NotBlank String expectedUpdatedAt,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Departure(
            @NotBlank @Size(max = 19) String visitId,
            @NotBlank String confirmedExitAt,
            @NotNull @Min(1) @Max(9007199254740991L) Long expectedSettlementVersion,
            @Size(max = 19) String sourceEventId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Entry(
            @NotBlank @Size(max = 19) String orderId,
            @NotBlank String confirmedEntryAt,
            @Size(max = 19) String sourceEventId,
            @NotBlank @Size(min = 1, max = 500) String reason,
            String confirmedExitAt) { }

    public record EventAssociation(
            @NotBlank @Size(max = 19) String eventId,
            @NotBlank @Size(max = 19) String userId,
            @NotBlank @Size(max = 19) String orderId,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Resolution(
            @NotBlank String expectedUpdatedAt,
            @NotBlank @Size(min = 1, max = 500) String resolution,
            @NotBlank @Size(min = 1, max = 500) String reason) { }
}
