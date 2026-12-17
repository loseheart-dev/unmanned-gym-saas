package com.hiking.gymsaas.operation.model.dto;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class DeskRequests {
    private DeskRequests() {}
    public record Role(Long id, Long version, @NotBlank @Size(max=40) String name,
                       @NotNull List<String> permissions) {}
    public record Assignment(@NotNull Long version, Long roleId,
                             @Size(min=1,max=200) List<@NotNull @Positive Long> storeIds) {}
    public record Handoff(@NotNull OffsetDateTime expectedUpdatedAt, @NotBlank @Pattern(regexp="MANUAL_QUEUE|STAFF") String target,
                          Long staffId, @NotBlank @Size(max=500) String reason) {}
    public record Ticket(@NotNull @Positive Long storeId, Long orderId, Long paymentId, Long visitId,
                         @NotBlank @Pattern(regexp="FAULT|APPEAL|SOS") String category,
                         @NotBlank @Size(max=500) String description, @Size(max=4200000) String photo) {}
    public record Reply(@NotNull OffsetDateTime expectedUpdatedAt, @NotBlank @Size(max=500) String content,
                        boolean resolve) {}
    public record Message(@NotNull Long storeId, Long userId, @NotBlank @Size(max=60) String title,
                          @NotBlank @Size(max=500) String content) {}
    public record Contact(@NotNull @Pattern(regexp="([+]?[0-9][0-9 -]{4,22}[0-9])?") String phone) {}
}
