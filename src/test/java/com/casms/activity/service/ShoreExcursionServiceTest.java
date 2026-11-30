package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
import com.casms.activity.dto.request.ShoreExcursionDefinitionRequest;
import com.casms.activity.repository.RegistrationRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;
import com.casms.ship.repository.CruiseStopRepository;
import com.casms.ship.repository.DestinationRepository;
import com.casms.ship.repository.PortRepository;

import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.ship.entity.Destination;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.enums.DestinationStatus;

import jakarta.persistence.EntityNotFoundException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.math.BigDecimal;

@ExtendWith(MockitoExtension.class)
class ShoreExcursionServiceTest {

    @Mock private ShoreExcursionRepository excursionRepository;

    @Mock private RegistrationRepository registrationRepository;

    @Mock private SupplierRepository supplierRepository;

    @Mock private CruiseStopRepository cruiseStopRepository;

    @Mock private DestinationRepository destinationRepository;

    @Mock private PortRepository portRepository;

    @Mock private BusinessCodeGenerator businessCodeGenerator;

    @InjectMocks private ShoreExcursionService service;

    @Test
    void catalogDefinitionCanBeCreatedWithoutOperationalMeetingPointOrVerifiedSupplier() {
        UUID supplierId = UUID.randomUUID();
        UUID destinationId = UUID.randomUUID();
        Supplier supplier = new Supplier();
        supplier.setSupplierId(supplierId);
        supplier.setSupplierName("Pending supplier");
        supplier.setStatus(SupplierStatus.INACTIVE);
        supplier.setVerificationStatus(SupplierVerificationStatus.PENDING);
        Destination destination = new Destination();
        destination.setDestinationId(destinationId);
        destination.setDestinationName("Hoi An");
        destination.setStatus(DestinationStatus.ACTIVE);
        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));
        when(destinationRepository.findById(destinationId)).thenReturn(Optional.of(destination));
        when(businessCodeGenerator.next("EX")).thenReturn("EX-CATALOG-001");
        when(excursionRepository.save(any(ShoreExcursion.class))).thenAnswer(call -> call.getArgument(0));

        var request = new ShoreExcursionDefinitionRequest(
                "Hoi An walk", "Heritage walk", destinationId, supplierId, 300,
                5, 30, 2, new BigDecimal("1200000"), "VND", null,
                "Indicative, supplier not verified", ShoreExcursionDefinitionStatus.DRAFT);
        var response = service.createDefinition(request);

        assertEquals("EX-CATALOG-001", response.excursionCode());
        assertEquals(destinationId, response.destinationId());
        assertNull(response.defaultMeetingPoint());
        assertEquals(300, response.estimatedDurationMinutes());
        assertEquals(ShoreExcursionDefinitionStatus.DRAFT, response.status());
        verify(cruiseStopRepository, never()).findById(any());
    }

    @Test
    void definitionCannotEnterScheduledAvailabilityLifecycle() {
        UUID id = UUID.randomUUID();
        ShoreExcursion definition = new ShoreExcursion();
        definition.setShoreExcursionId(id);
        definition.setStatus(ShoreExcursionStatus.PLANNED);
        when(excursionRepository.findById(id)).thenReturn(Optional.of(definition));

        assertThrows(EntityNotFoundException.class, () -> service.checkAvailability(id, 1));
        verify(registrationRepository, never()).sumParticipants(any(), any());
    }

    @Test
    void inactiveDefinitionCannotBeScheduled() {
        UUID definitionId = UUID.randomUUID();
        ShoreExcursion definition = new ShoreExcursion();
        definition.setDefinitionStatus(ShoreExcursionDefinitionStatus.INACTIVE);
        when(excursionRepository.findDefinitionById(definitionId)).thenReturn(Optional.of(definition));
        var request = new com.casms.activity.dto.request.ScheduleShoreExcursionRequest(
                definitionId, UUID.randomUUID(), java.time.Instant.now().plusSeconds(3600),
                java.time.Instant.now().plusSeconds(7200), "Sảnh đón", null, null, null, null, null);

        var error = assertThrows(BusinessException.class, () -> service.createFromDefinition(request));

        assertEquals("EXCURSION_DEFINITION_INACTIVE", error.getCode());
        verify(excursionRepository, never()).save(any());
    }

    @Test
    void legacyDefinitionCanBeLinkedButCannotBeMovedToAnotherDestination() {
        UUID definitionId = UUID.randomUUID();
        UUID destinationId = UUID.randomUUID();
        ShoreExcursion definition = new ShoreExcursion();
        definition.setStatus(ShoreExcursionStatus.PLANNED);
        Destination destination = new Destination();
        destination.setDestinationId(destinationId);
        destination.setStatus(DestinationStatus.ACTIVE);
        when(excursionRepository.lockById(definitionId)).thenReturn(Optional.of(definition));
        when(destinationRepository.findById(destinationId)).thenReturn(Optional.of(destination));
        when(excursionRepository.save(definition)).thenReturn(definition);

        assertSame(destination, service.linkDefinitionDestination(definitionId, destinationId).getDestination());
        assertSame(definition, service.linkDefinitionDestination(definitionId, destinationId));
        var error = assertThrows(BusinessException.class,
                () -> service.linkDefinitionDestination(definitionId, UUID.randomUUID()));
        assertEquals("EXCURSION_DEFINITION_DESTINATION_ALREADY_SET", error.getCode());
        verify(excursionRepository, times(1)).save(definition);
    }

    @Test
    void list_withoutFilters_excludesUnscheduledDefinitions() {
        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setStatus(ShoreExcursionStatus.PLANNED);

        when(excursionRepository.findAll()).thenReturn(List.of(excursion));

        // Cần supplier và cruise stop hợp lệ để map response.
        // Nếu entity chưa có quan hệ, hãy bổ sung fixture theo entity thực tế.
        assertTrue(service.list(null, null, null).isEmpty());
    }

    @Test
    void detail_missingExcursion_throwsException() {
        UUID id = UUID.randomUUID();

        when(excursionRepository.findById(id)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> service.detail(id));
    }

    @Test
    void deleteDraft_nonDraftExcursion_throwsException() {
        UUID id = UUID.randomUUID();

        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setStatus(ShoreExcursionStatus.OPEN);
        excursion.setCruiseStop(new CruiseStop());

        when(excursionRepository.findById(id)).thenReturn(Optional.of(excursion));

        assertThrows(IllegalStateException.class, () -> service.deleteDraft(id));

        verify(excursionRepository, never()).delete(any());
    }

    @Test
    void deleteDraft_excursionWithRegistrations_throwsException() {
        UUID id = UUID.randomUUID();

        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setStatus(ShoreExcursionStatus.PLANNED);
        excursion.setCruiseStop(new CruiseStop());

        when(excursionRepository.findById(id)).thenReturn(Optional.of(excursion));
        when(registrationRepository.existsByShoreExcursion_ShoreExcursionId(id)).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> service.deleteDraft(id));

        verify(excursionRepository, never()).delete(any());
    }

    @Test
    void deleteDraft_unusedDraft_deletesExcursion() {
        UUID id = UUID.randomUUID();

        ShoreExcursion excursion = mock(ShoreExcursion.class);
        when(excursion.getStatus()).thenReturn(ShoreExcursionStatus.PLANNED);
        when(excursion.getCruiseStop()).thenReturn(new CruiseStop());
        when(excursionRepository.findById(id)).thenReturn(Optional.of(excursion));
        when(registrationRepository.existsByShoreExcursion_ShoreExcursionId(id)).thenReturn(false);

        service.deleteDraft(id);

        verify(excursionRepository).delete(excursion);
    }

    @Test
    void checkAvailability_nonPositiveRequestedParticipants_throwsException() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.checkAvailability(UUID.randomUUID(), 0));
    }

    @Test
    void checkAvailability_incompleteDraftIsUnavailableWithoutNullPointer() {
        UUID id = UUID.randomUUID();
        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setStatus(ShoreExcursionStatus.PLANNED);
        excursion.setCruiseStop(new CruiseStop());
        when(excursionRepository.findById(id)).thenReturn(Optional.of(excursion));
        assertThrows(IllegalStateException.class, () -> service.checkAvailability(id, 1));
    }

    @Test
    void cancel_blankReason_throwsException() {
        UUID id = UUID.randomUUID();

        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setStatus(ShoreExcursionStatus.OPEN);
        excursion.setCruiseStop(new CruiseStop());

        when(excursionRepository.findById(id)).thenReturn(Optional.of(excursion));

        assertThrows(IllegalArgumentException.class, () -> service.cancel(id, " "));
    }

    @Test
    void complete_nonInProgressExcursion_throwsException() {
        UUID id = UUID.randomUUID();

        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setStatus(ShoreExcursionStatus.PLANNED);
        excursion.setCruiseStop(new CruiseStop());

        when(excursionRepository.findById(id)).thenReturn(Optional.of(excursion));

        assertThrows(IllegalStateException.class, () -> service.complete(id));
    }
}
