package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.activity.dto.request.SupplierRequest;
import com.casms.activity.dto.response.ShoreExcursionResponse;
import com.casms.ship.entity.Destination;
import com.casms.activity.entity.Registration;
import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.RegistrationStatus;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.RegistrationRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.service.ServiceRequestService;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.entity.Port;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 5 (ACTIVITY_SERVICE_MANAGER) regression tests:
 * - CASMS-SRVREQ-001: accept before assign no longer deadlocks at ACCEPTED
 * - CASMS-EXCURSION-001: CLOSED excursion can start/reopen & cancel cascades to registrations
 * - CASMS-SUPPLIER-001 (RG-09): routine notes keep VERIFIED; critical edit resets to PENDING
 */
class Phase5AsmWorkflowTest {

    @Test
    void serviceRequestCanBeAssignedAfterAcceptWithoutDeadlock() {
        ServiceRequestService service = mock(ServiceRequestService.class, CALLS_REAL_METHODS);
        ServiceRequestRepository reqRepo = mock(ServiceRequestRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        ReflectionTestUtils.setField(service, "requests", reqRepo);
        ReflectionTestUtils.setField(service, "users", userRepo);

        UUID reqId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();

        User staff = new User();
        staff.setUserId(staffId);

        ServiceRequest req = new ServiceRequest();
        req.setServiceRequestId(reqId);
        req.setStatus(ServiceRequestStatus.REQUESTED);

        when(reqRepo.lockById(reqId)).thenReturn(Optional.of(req));
        when(userRepo.findById(staffId)).thenReturn(Optional.of(staff));

        // Accept before assign
        service.transition(reqId, staffId, "accept");
        assertEquals(ServiceRequestStatus.ACCEPTED, req.getStatus());
        assertNull(req.getAssignedUser());

        // Assign while ACCEPTED (previously deadlocked!)
        service.transition(reqId, staffId, "assign");
        assertEquals(staff, req.getAssignedUser());

        // Start succeeds cleanly
        service.transition(reqId, staffId, "start");
        assertEquals(ServiceRequestStatus.IN_PROGRESS, req.getStatus());
    }

    @Test
    void closedExcursionCanReopenStartAndCancelCascadesRegistrations() {
        ShoreExcursionService service = mock(ShoreExcursionService.class, CALLS_REAL_METHODS);
        ShoreExcursionRepository excRepo = mock(ShoreExcursionRepository.class);
        RegistrationRepository regRepo = mock(RegistrationRepository.class);
        ReflectionTestUtils.setField(service, "excursionRepository", excRepo);
        ReflectionTestUtils.setField(service, "registrationRepository", regRepo);

        UUID excId = UUID.randomUUID();
        ShoreExcursion exc = new ShoreExcursion();
        exc.setShoreExcursionId(excId);
        exc.setExcursionCode("EX-001");
        exc.setExcursionName("Ha Long Kayak");
        exc.setStatus(ShoreExcursionStatus.CLOSED);
        exc.setStartTime(Instant.now().minusSeconds(300));
        exc.setPlannedReturnTime(Instant.now().plusSeconds(3600));
        exc.setMaximumCapacity(20);
        exc.setMinimumParticipants(1);
        exc.setPrice(BigDecimal.valueOf(500000));
        exc.setCurrencyCode("VND");
        CruiseStop stop = new CruiseStop();
        stop.setCruiseStopId(UUID.randomUUID());
        Port port = new Port();
        port.setPortId(UUID.randomUUID());
        Destination dest = new Destination();
        dest.setDestinationId(UUID.randomUUID());
        Supplier sup = new Supplier();
        sup.setSupplierId(UUID.randomUUID());
        exc.setCruiseStop(stop);
        exc.setPort(port);
        exc.setDestination(dest);
        exc.setSupplier(sup);

        when(excRepo.findById(excId)).thenReturn(Optional.of(exc));
        when(excRepo.save(any(ShoreExcursion.class))).thenAnswer(inv -> inv.getArgument(0));
        when(regRepo.sumParticipants(eq(excId), any())).thenReturn(2L);

        // Reopen CLOSED -> OPEN
        ShoreExcursionResponse reopened = service.reopen(excId);
        assertEquals(ShoreExcursionStatus.OPEN, reopened.status());

        // Start from CLOSED -> IN_PROGRESS
        exc.setStatus(ShoreExcursionStatus.CLOSED);
        ShoreExcursionResponse started = service.start(excId);
        assertEquals(ShoreExcursionStatus.IN_PROGRESS, started.status());

        // Cancel cascades to active registrations
        Registration pending = new Registration();
        pending.setStatus(RegistrationStatus.PENDING);
        Registration confirmed = new Registration();
        confirmed.setStatus(RegistrationStatus.CONFIRMED);
        when(regRepo.findByShoreExcursion_ShoreExcursionId(excId))
                .thenReturn(List.of(pending, confirmed));

        ShoreExcursionResponse cancelled = service.cancel(excId, "Thời tiết xấu");
        assertEquals(ShoreExcursionStatus.CANCELLED, cancelled.status());
        assertEquals(RegistrationStatus.CANCELLED, pending.getStatus());
        assertEquals(RegistrationStatus.CANCELLED, confirmed.getStatus());
        verify(regRepo, times(2)).save(any(Registration.class));
    }

    @Test
    void supplierUpdateResetsVerificationOnlyOnCriticalIdentityChange() {
        SupplierRepository supRepo = mock(SupplierRepository.class);
        ShoreExcursionRepository excRepo = mock(ShoreExcursionRepository.class);
        SupplierService service = new SupplierService(supRepo, excRepo);

        UUID id = UUID.randomUUID();
        Supplier supplier = new Supplier();
        supplier.setSupplierId(id);
        supplier.setSupplierName("OceVie Partner Co.");
        supplier.setSupplierType("EXCURSION");
        supplier.setContactName("Nguyen Van A");
        supplier.setStatus(SupplierStatus.ACTIVE);
        supplier.setVerificationStatus(SupplierVerificationStatus.VERIFIED);

        when(supRepo.findById(id)).thenReturn(Optional.of(supplier));
        when(supRepo.existsBySupplierNameIgnoreCaseAndSupplierIdNot(any(), eq(id)))
                .thenReturn(false);
        when(supRepo.save(any(Supplier.class))).thenAnswer(inv -> inv.getArgument(0));

        // Routine note update preserves VERIFIED & ACTIVE
        Supplier afterNote =
                service.update(
                        id,
                        new SupplierRequest(
                                "OceVie Partner Co.",
                                "EXCURSION",
                                "Nguyen Van A",
                                "0901234567",
                                "a@partner.vn",
                                "Internal note updated"));
        assertEquals(SupplierVerificationStatus.VERIFIED, afterNote.getVerificationStatus());
        assertEquals(SupplierStatus.ACTIVE, afterNote.getStatus());

        // Critical identity (supplierName) change resets VERIFIED -> PENDING & ACTIVE -> INACTIVE
        Supplier afterRename =
                service.update(
                        id,
                        new SupplierRequest(
                                "Renamed Legal Entity Ltd.",
                                "EXCURSION",
                                "Nguyen Van A",
                                "0901234567",
                                "a@partner.vn",
                                "Internal note updated"));
        assertEquals(SupplierVerificationStatus.PENDING, afterRename.getVerificationStatus());
        assertEquals(SupplierStatus.INACTIVE, afterRename.getStatus());
    }
}
