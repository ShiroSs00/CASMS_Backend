package com.casms.ship.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DefenseSnapshotCompatibilityTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void completeCrewPackageDoesNotBecomeAnIndependentCaptainFromLegacyPosition() {
        assertFalse(CruiseSupplierWorkforceService.isStandaloneCaptainPackage("CAPTAIN","SHIP_CREW",3,
                java.util.Map.of("CAPTAIN",1,"DECK_OFFICER",1,"ENGINEER",1)));
    }

    @Test void standaloneCaptainAndIncompleteCompositionStillStayBlocked() {
        assertTrue(CruiseSupplierWorkforceService.isStandaloneCaptainPackage("CAPTAIN","SHIP_CREW",1,java.util.Map.of("CAPTAIN",1)));
        assertTrue(CruiseSupplierWorkforceService.isStandaloneCaptainPackage("CAPTAIN","SHIP_CREW",3,java.util.Map.of("CAPTAIN",1)));
        assertTrue(CruiseSupplierWorkforceService.isStandaloneCaptainPackage("CAPTAIN",null,3,java.util.Map.of("CAPTAIN",1,"DECK_OFFICER",2)));
        assertTrue(CruiseSupplierWorkforceService.isStandaloneCaptainPackage("CAPTAIN","SHIP_CREW",3,java.util.Map.of("CAPTAIN",2,"ENGINEER",1)));
    }

    @Test void unchangedMigratedManualBudgetKeepsHistoricalSnapshotAndFingerprint() throws Exception {
        var historical = mapper.readTree("{\"operating_budget_vnd\":\"500000000\",\"expected_passenger_count\":200}");
        var current = ((ObjectNode) historical).deepCopy();
        current.put("operating_budget_mode", "MANUAL");
        current.put("operating_budget_contingency_pct", 0.00);
        assertEquals(historical, CruiseMainflowService.preserveLegacyBudgetSnapshotShape(current, historical));
        assertTrue(current.has("operating_budget_mode"), "Compatibility must not mutate current source data");
    }

    @Test void realModeChangeOrContingencyStillInvalidatesOldEvidence() throws Exception {
        var historical = mapper.readTree("{\"operating_budget_vnd\":\"500000000\"}");
        var modeChanged = ((ObjectNode) historical).deepCopy().put("operating_budget_mode", "AUTO")
                .put("operating_budget_contingency_pct", 0);
        assertNotEquals(historical, CruiseMainflowService.preserveLegacyBudgetSnapshotShape(modeChanged, historical));
        var contingencyChanged = ((ObjectNode) historical).deepCopy().put("operating_budget_mode", "MANUAL")
                .put("operating_budget_contingency_pct", 5);
        assertNotEquals(historical, CruiseMainflowService.preserveLegacyBudgetSnapshotShape(contingencyChanged, historical));
    }

    @Test void amountAndOtherBusinessChangesRemainVisible() throws Exception {
        var historical = mapper.readTree("{\"operating_budget_vnd\":\"500000000\",\"expected_passenger_count\":200}");
        var changed = ((ObjectNode) historical).deepCopy().put("operating_budget_vnd", "510000000")
                .put("expected_passenger_count", 250).put("operating_budget_mode", "MANUAL")
                .put("operating_budget_contingency_pct", 0);
        var normalized = CruiseMainflowService.preserveLegacyBudgetSnapshotShape(changed, historical);
        assertNotEquals(historical, normalized);
        assertEquals("510000000", normalized.path("operating_budget_vnd").asText());
        assertEquals(250, normalized.path("expected_passenger_count").asInt());
    }

    @Test void existingModeFieldsAreNeverStrippedFromModernEvidence() throws Exception {
        var historical = mapper.readTree("{\"operating_budget_vnd\":\"500000000\",\"operating_budget_mode\":\"MANUAL\",\"operating_budget_contingency_pct\":0}");
        var changed = ((ObjectNode) historical).deepCopy().put("operating_budget_mode", "AUTO");
        assertEquals(changed, CruiseMainflowService.preserveLegacyBudgetSnapshotShape(changed, historical));
        assertNotEquals(historical, changed);
    }

    @Test void noLegacyBudgetOnlyAcceptsTheActualMigrationDefaultAuto() throws Exception {
        var historical = mapper.readTree("{\"operating_budget_vnd\":null}");
        var current = ((ObjectNode) historical).deepCopy().put("operating_budget_mode", "AUTO")
                .put("operating_budget_contingency_pct", 0);
        assertEquals(historical, CruiseMainflowService.preserveLegacyBudgetSnapshotShape(current, historical));
        current.put("operating_budget_mode", "MANUAL");
        assertNotEquals(historical, CruiseMainflowService.preserveLegacyBudgetSnapshotShape(current, historical));
    }
}
