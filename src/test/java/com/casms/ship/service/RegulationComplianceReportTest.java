package com.casms.ship.service;

import static com.casms.ship.enums.RegulationUnit.*;
import static com.casms.ship.enums.RegulationScope.*;
import static com.casms.ship.enums.RegulationStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.ship.entity.OperationalRegulation;
import com.casms.ship.enums.RegulationScope;
import com.casms.ship.enums.RegulationStatus;
import com.casms.ship.repository.OperationalRegulationRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegulationComplianceReportTest {
    @Test
    void comparesDistancesAcrossUnitsAndDoesNotEquateDifferentDimensions() {
        assertTrue(OperationalRegulationService.equivalentValue("1.5", KM, "1500", METER));
        assertTrue(OperationalRegulationService.equivalentValue("25.0", KNOT, "25", KNOT));
        assertFalse(OperationalRegulationService.equivalentValue("25", KNOT, "25", PERSON));
        assertFalse(OperationalRegulationService.equivalentValue("unknown", KM, "unknown", METER));
    }

    @Test
    void groupsOperationalStatusAtTheEffectiveWindowBoundaryByScope() {
        var repository = mock(OperationalRegulationRepository.class);
        var audit = mock(AuditRepository.class);
        var service = new OperationalRegulationService(repository, null, null, null, audit);
        var at = Instant.parse("2026-11-18T00:00:00Z");
        when(repository.findAll()).thenReturn(List.of(
                regulation(GLOBAL, ACTIVE, at.minusSeconds(60), at),
                regulation(SHIP, DRAFT, at.plusSeconds(60), null),
                regulation(CRUISE, ACTIVE, at.minusSeconds(60), at.minusSeconds(1)),
                regulation(CRUISE, DRAFT, at.minusSeconds(60), null)));
        assertEquals(List.of(
                new OperationalRegulationService.ComplianceSummary(GLOBAL, 1, 0, 0),
                new OperationalRegulationService.ComplianceSummary(SHIP, 0, 1, 0),
                new OperationalRegulationService.ComplianceSummary(CRUISE, 0, 0, 1)), service.complianceSummary(at, null));
        assertEquals(List.of(new OperationalRegulationService.ComplianceSummary(CRUISE, 0, 0, 1)),
                service.complianceSummary(at, CRUISE));
        UUID actor = UUID.randomUUID();
        assertEquals("scope,active,upcoming,expired\r\nCRUISE,0,0,1\r\n",
                service.exportComplianceSummary(at, CRUISE, actor));
        verify(audit).saveAndFlush(argThat((AuditLog entry) -> actor.equals(entry.getActorUserId())
                && "REGULATION_COMPLIANCE_EXPORT".equals(entry.getAction()) && entry.getDetail().contains("CRUISE")));
    }

    private static OperationalRegulation regulation(
            RegulationScope scope, RegulationStatus status, Instant from, Instant until) {
        var record = new OperationalRegulation();
        record.setScope(scope);
        record.setStatus(status);
        record.setEffectiveFrom(from);
        record.setEffectiveTo(until);
        return record;
    }
}
