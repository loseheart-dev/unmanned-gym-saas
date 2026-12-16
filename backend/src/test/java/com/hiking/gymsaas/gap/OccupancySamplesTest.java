package com.hiking.gymsaas.gap;

import com.hiking.gymsaas.gap.service.OccupancySamples;
import com.hiking.gymsaas.gap.service.OccupancySamples.Health;
import com.hiking.gymsaas.gap.service.OccupancySamples.Visit;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OccupancySamplesTest {
    private final LocalDateTime start = LocalDateTime.of(2026, 12, 15, 16, 0);
    private final Health healthy = new Health(start.minusMinutes(5), "HEALTHY", "REAL");

    @Test void samplesDistinctVisitorsWithExclusiveExitAndNoFutureSamples() {
        var series = OccupancySamples.hourly(start, 2, start.plusMinutes(7), List.of(healthy), List.of(
                new Visit(1, start.minusHours(1), start.plusMinutes(5), "DEVICE", false),
                new Visit(2, start, null, "SELF_CONFIRM", false),
                new Visit(2, start, null, "DEVICE", false),
                new Visit(3, start.plusMinutes(5), null, "MERCHANT_REVIEW", false)));
        assertEquals(2, series.get(0).peakOccupancy());
        assertEquals(2, series.get(0).observedSamples());
        assertEquals("PARTIAL", series.get(0).coverage());
        assertEquals("FUTURE", series.get(1).coverage());
        assertNull(series.get(1).peakOccupancy());
    }

    @Test void uncertainEvidenceDoesNotBecomeAnEmptyGym() {
        var events = List.of(healthy, new Health(start.plusMinutes(10), "UNHEALTHY", "REAL"));
        var result = OccupancySamples.hourly(start, 1, start.plusHours(1), events, List.of(
                new Visit(1, start, start.plusMinutes(5), "OPEN_CONFIRMED", false),
                new Visit(2, start.plusMinutes(5), null, "DEVICE", true))).getFirst();
        assertEquals("MISSING", result.coverage());
        assertNull(result.peakOccupancy());
        var empty = OccupancySamples.hourly(start, 1, start.plusHours(1), events, List.of()).getFirst();
        assertEquals(2, empty.observedSamples());
        assertEquals(0, empty.peakOccupancy());
    }
}
