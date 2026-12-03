package com.hiking.gymsaas.facility;

import static org.junit.jupiter.api.Assertions.*;

import com.hiking.gymsaas.facility.service.FacilityRules;
import org.junit.jupiter.api.Test;

/** 灯控规则：generation 递增、Mock 执行映射、观察态与 ETag。 */
class FacilityRulesTest {
    @Test
    void generationAlwaysIncreases() {
        assertEquals(1, FacilityRules.nextGeneration(0));
        assertEquals(2, FacilityRules.nextGeneration(1));
        assertEquals(1, FacilityRules.nextGeneration(-1));
    }

    @Test
    void mockScenarioMapsToDeterministicStatus() {
        assertEquals("SUCCEEDED", FacilityRules.mockStatus("SUCCESS"));
        assertEquals("FAILED", FacilityRules.mockStatus("FAILURE"));
        assertEquals("PENDING", FacilityRules.mockStatus("EXECUTED_TIMEOUT"));
        assertEquals("PENDING", FacilityRules.mockStatus(null));
    }

    @Test
    void observedStateOnlyFromReliableLightResult() {
        assertEquals("ON", FacilityRules.observedState("LIGHT_ON"));
        assertEquals("OFF", FacilityRules.observedState("LIGHT_OFF"));
        assertEquals("UNKNOWN", FacilityRules.observedState(null));
        assertEquals("UNKNOWN", FacilityRules.observedState("OPEN"));
    }

    @Test
    void etagChangesWithConfiguration() {
        String etag = FacilityRules.etag("AUTO", 0, "HEALTHY", "OFF");
        assertTrue(etag.startsWith("\"") && etag.endsWith("\""), etag);
        assertNotEquals(etag, FacilityRules.etag("MANUAL", 0, "HEALTHY", "OFF"));
        assertNotEquals(etag, FacilityRules.etag("AUTO", 1, "HEALTHY", "OFF"));
        assertNotEquals(etag, FacilityRules.etag("AUTO", 0, "UNHEALTHY", "OFF"));
        assertTrue(FacilityRules.validMode("MANUAL"));
        assertFalse(FacilityRules.validMode("OFF"));
    }
}
