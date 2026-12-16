package com.hiking.gymsaas.gap.service;

import com.hiking.gymsaas.gap.model.vo.GapViews;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** §20.10. Events are ordered by effective time, then by event id. */
public final class OccupancySamples {
    private OccupancySamples() {}

    public record Health(LocalDateTime at, String state, String provider) {}
    public record Visit(long userId, LocalDateTime entered, LocalDateTime leftAt, String source, boolean pending) {}

    public static List<GapViews.OccupancyBucket> hourly(LocalDateTime start, int hours, LocalDateTime asOf,
                                                       List<Health> events, List<Visit> visits) {
        var result = new ArrayList<GapViews.OccupancyBucket>(hours);
        int cursor = 0;
        Health health = null;
        for (int hour = 0; hour < hours; hour++) {
            var from = start.plusHours(hour);
            int observed = 0;
            Integer peak = null;
            String provider = null;
            for (int minute = 0; minute < 60; minute += 5) {
                var at = from.plusMinutes(minute);
                if (at.isAfter(asOf)) break;
                while (cursor < events.size() && !events.get(cursor).at().isAfter(at)) {
                    health = events.get(cursor++);
                }
                if (health == null || !"HEALTHY".equals(health.state())) continue;
                var users = new HashSet<Long>();
                boolean unresolved = false;
                for (var visit : visits) {
                    if (visit.entered().isAfter(at)) break;
                    if (visit.leftAt() != null && !at.isBefore(visit.leftAt())) continue;
                    if (visit.pending() || "OPEN_CONFIRMED".equals(visit.source())) {
                        unresolved = true;
                        break;
                    }
                    users.add(visit.userId());
                }
                if (unresolved) continue;
                observed++;
                peak = peak == null ? users.size() : Math.max(peak, users.size());
                String source = health.provider();
                if ("MOCK".equals(source) || "REAL".equals(source) || "MIXED".equals(source)) {
                    provider = provider == null || provider.equals(source) ? source : "MIXED";
                }
            }
            result.add(new GapViews.OccupancyBucket(GapRules.at(from), GapRules.at(from.plusHours(1)),
                    observed, 12, GapRules.coverage(observed, from, asOf), peak, provider));
        }
        return result;
    }
}
