package com.hiking.gymsaas.device.model.vo;

import java.time.OffsetDateTime;
import java.util.List;

public final class QuickTestViews {
    private QuickTestViews() {}

    public record Member(String userId, String name) {}
    public record Test(String orderId, String userId, String name, String scenario,
                       OffsetDateTime startAt, OffsetDateTime endAt, String visitStatus,
                       OffsetDateTime authorizedEndAt, int exitGraceMinutes) {}
    public record Overview(List<Member> members, List<Test> tests) {}
}
