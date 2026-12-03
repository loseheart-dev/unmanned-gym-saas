package com.hiking.gymsaas.media.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** §11.3 回放授权请求。 */
public final class MediaRequests {
    private MediaRequests() { }

    public record Playback(
            @NotBlank @Size(max = 19) String visitId,
            @NotBlank String startAt,
            @NotBlank String endAt,
            @NotBlank @Size(min = 1, max = 500) String reason) { }

    public record Reason(@NotBlank @Size(min = 1, max = 500) String reason) { }
}
