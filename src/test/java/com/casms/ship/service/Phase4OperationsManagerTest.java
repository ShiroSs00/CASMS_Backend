package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.checkin.controller.GuidanceSessionController;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.ship.dto.request.OperationalRegulationRequest;
import com.casms.ship.dto.response.OperationalIssueResponse;
import com.casms.ship.dto.response.OperationalRegulationResponse;
import com.casms.ship.entity.OperationalIssue;
import com.casms.ship.entity.OperationalRegulation;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.OperationalIssueSeverity;
import com.casms.ship.enums.OperationalIssueStatus;
import com.casms.ship.enums.OperationalIssueType;
import com.casms.ship.enums.RegulationScope;
import com.casms.ship.enums.RegulationStatus;
import com.casms.ship.enums.RegulationType;
import com.casms.ship.enums.RegulationUnit;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRegulationRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.OperationalIssueRepository;
import com.casms.ship.repository.OperationalRegulationRepository;
import com.casms.ship.repository.ShipRegulationRepository;
import com.casms.ship.repository.ShipRepository;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 4 (OPERATIONS_MANAGER) regression tests:
 * - CASMS-REG-001 (RG-07): ACTIVE regulation immutability & createNewVersion()
 * - CASMS-ISSUE-001: 4-eyes verifyResolution() & history preservation on reopen()
 * - CASMS-RBAC-002 (RG-10): GuidanceSessionController read/write permission separation
 */
class Phase4OperationsManagerTest {

    @Test
    void activeRegulationCannotBeEditedOrDeletedAndCreatesDraftVersion() {
        OperationalRegulationRepository regRepo = mock(OperationalRegulationRepository.class);
        ShipRegulationRepository shipRegRepo = mock(ShipRegulationRepository.class);
        CruiseRegulationRepository cruiseRegRepo = mock(CruiseRegulationRepository.class);
        BusinessCodeGenerator codeGen = mock(BusinessCodeGenerator.class);
        AuditRepository auditRepo = mock(AuditRepository.class);

        OperationalRegulationService service =
                new OperationalRegulationService(
                        regRepo, shipRegRepo, cruiseRegRepo, codeGen, auditRepo);

        UUID id = UUID.randomUUID();
        OperationalRegulation active = new OperationalRegulation();
        active.setRegulationId(id);
        active.setRegulationCode("RG-0001");
        active.setName("Max Speed");
        active.setRegulationType(RegulationType.SPEED);
        active.setScope(RegulationScope.GLOBAL);
        active.setValue("20");
        active.setUnit(RegulationUnit.KNOT);
        active.setEffectiveFrom(Instant.now().minusSeconds(3600));
        active.setStatus(RegulationStatus.ACTIVE);

        when(regRepo.findById(id)).thenReturn(Optional.of(active));
        when(codeGen.next("RG")).thenReturn("RG-0002");
        when(regRepo.save(any(OperationalRegulation.class)))
                .thenAnswer(
                        inv -> {
                            OperationalRegulation saved = inv.getArgument(0);
                            if (saved.getRegulationId() == null) {
                                saved.setRegulationId(UUID.randomUUID());
                            }
                            return saved;
                        });

        BusinessException editEx =
                assertThrows(
                        BusinessException.class,
                        () -> service.updateRegulation(id, new OperationalRegulationRequest()));
        assertEquals("ACTIVE_REGULATION_IMMUTABLE", editEx.getCode());

        BusinessException deleteEx =
                assertThrows(
                        BusinessException.class, () -> service.deleteUnusedRegulation(id));
        assertEquals("ACTIVE_REGULATION_DELETE_FORBIDDEN", deleteEx.getCode());

        OperationalRegulationResponse cloned = service.createNewVersion(id);
        assertEquals("RG-0002", cloned.getRegulationCode());
        assertEquals(RegulationStatus.DRAFT, cloned.getStatus());
        assertEquals("Max Speed", cloned.getName());
        verify(auditRepo).save(any(AuditLog.class));
    }

    @Test
    void operationalIssueEnforcesFourEyesVerifyAndPreservesHistoryOnReopen() {
        OperationalIssueRepository issueRepo = mock(OperationalIssueRepository.class);
        ShipRepository shipRepo = mock(ShipRepository.class);
        CruiseRepository cruiseRepo = mock(CruiseRepository.class);
        CabinRepository cabinRepo = mock(CabinRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        BusinessCodeGenerator codeGen = mock(BusinessCodeGenerator.class);

        OperationalIssueService service =
                new OperationalIssueService(
                        issueRepo, shipRepo, cruiseRepo, cabinRepo, userRepo, codeGen);

        UUID issueId = UUID.randomUUID();
        UUID resolverId = UUID.randomUUID();
        UUID verifierId = UUID.randomUUID();

        User resolver = new User();
        resolver.setUserId(resolverId);
        resolver.setUsername("ops_resolver");

        User verifier = new User();
        verifier.setUserId(verifierId);
        verifier.setUsername("ops_verifier");

        Ship ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        ship.setShipName("OceVie Star");

        OperationalIssue issue = new OperationalIssue();
        issue.setIssueId(issueId);
        issue.setIssueCode("OI-0001");
        issue.setShip(ship);
        issue.setIssueType(OperationalIssueType.SAFETY);
        issue.setSeverity(OperationalIssueSeverity.HIGH);
        issue.setDescription("Sensor check");
        issue.setReportedBy(resolver);
        issue.setReportedAt(Instant.now().minusSeconds(600));
        issue.setStatus(OperationalIssueStatus.IN_PROGRESS);
        issue.setResolution("Replaced sensor");
        issue.setResolvedBy(resolver);
        issue.setResolvedAt(Instant.now().minusSeconds(60));

        when(issueRepo.findById(issueId)).thenReturn(Optional.of(issue));
        when(userRepo.findById(verifierId)).thenReturn(Optional.of(verifier));
        when(issueRepo.save(any(OperationalIssue.class))).thenAnswer(inv -> inv.getArgument(0));

        BusinessException selfVerifyEx =
                assertThrows(
                        BusinessException.class,
                        () -> service.verifyResolution(issueId, resolverId));
        assertEquals("SELF_VERIFICATION_NOT_ALLOWED", selfVerifyEx.getCode());

        OperationalIssueResponse verified = service.verifyResolution(issueId, verifierId);
        assertEquals(OperationalIssueStatus.RESOLVED, verified.getStatus());

        OperationalIssueResponse reopened = service.reopen(issueId);
        assertEquals(OperationalIssueStatus.OPEN, reopened.getStatus());
        assertEquals("Replaced sensor", reopened.getResolution());
        assertEquals(resolverId, reopened.getResolvedById());
        assertNotNull(reopened.getResolvedAt());
        assertNull(reopened.getVerifiedById());
        assertNull(reopened.getVerifiedAt());
    }

    @Test
    void guidanceSessionControllerSeparatesReadAndWritePermissions() throws Exception {
        Method listParticipants =
                GuidanceSessionController.class.getMethod("listParticipants", UUID.class);
        PreAuthorize readAuth = listParticipants.getAnnotation(PreAuthorize.class);
        assertNotNull(readAuth);
        assertTrue(readAuth.value().contains("CHECKIN_READ"));
        assertFalse(readAuth.value().contains("CHECKIN_UPDATE"));
        assertTrue(readAuth.value().contains("OPERATIONS_MANAGER"));
        assertTrue(readAuth.value().contains("ONBOARD_STAFF"));
        assertTrue(readAuth.value().contains("ADMIN"));
        assertTrue(readAuth.value().contains("!hasRole('POS')"));
    }
}
