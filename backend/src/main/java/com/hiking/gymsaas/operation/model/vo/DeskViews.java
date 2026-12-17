package com.hiking.gymsaas.operation.model.vo;

import java.time.OffsetDateTime;

public final class DeskViews {
    private DeskViews() {}
    public record Result(long id) {}
    public record Removal(long staffId,String status,OffsetDateTime removedAt) {}
    public record Transfer(long taskId,String status,String assignmentTarget,Long assigneeId,
                          OffsetDateTime handedOffAt,OffsetDateTime updatedAt) {}
}
