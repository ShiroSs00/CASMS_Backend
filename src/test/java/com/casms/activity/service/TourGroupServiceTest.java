package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.entity.TourGroup;
import com.casms.activity.enums.TourGroupStatus;
import com.casms.activity.repository.RegistrationRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.TourGroupPassengerRepository;
import com.casms.activity.repository.TourGroupRepository;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;

import jakarta.persistence.EntityNotFoundException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class TourGroupServiceTest {

    @Mock private TourGroupRepository tourGroupRepository;

    @Mock private TourGroupPassengerRepository passengerAssignmentRepository;

    @Mock private ShoreExcursionRepository shoreExcursionRepository;

    @Mock private RegistrationRepository registrationRepository;

    @Mock private PassengerRepository passengerRepository;

    @Mock private UserRepository userRepository;
    @Mock private com.casms.ship.service.ItineraryProgramPolicy programPolicy;

    @InjectMocks private TourGroupService service;

    @Test
    void list_withoutFilters_returnsGroups() {
        UUID groupId = UUID.randomUUID();
        UUID excursionId = UUID.randomUUID();

        ShoreExcursion excursion = mock(ShoreExcursion.class);
        when(excursion.getShoreExcursionId()).thenReturn(excursionId);

        TourGroup group = mock(TourGroup.class);
        when(group.getTourGroupId()).thenReturn(groupId);
        when(group.getShoreExcursion()).thenReturn(excursion);
        when(group.getStatus()).thenReturn(TourGroupStatus.PLANNED);
        when(group.getGuideId()).thenReturn(null);

        when(tourGroupRepository.findAll()).thenReturn(List.of(group));

        assertEquals(1, service.list(null, null, null).size());
    }

    @Test
    void detail_missingGroup_throwsException() {
        UUID id = UUID.randomUUID();

        when(tourGroupRepository.findById(id)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> service.detail(id));
    }

    @Test
    void update_nonDraftGroup_throwsException() {
        UUID id = UUID.randomUUID();

        TourGroup group = new TourGroup();
        group.setStatus(TourGroupStatus.ASSEMBLING);

        when(tourGroupRepository.findById(id)).thenReturn(Optional.of(group));

        assertThrows(IllegalStateException.class, () -> service.update(id, null));

        verify(tourGroupRepository, never()).save(any());
    }

    @Test
    void assignCoordinator_nullCoordinatorId_throwsException() {
        UUID id = UUID.randomUUID();

        TourGroup group = new TourGroup();
        group.setStatus(TourGroupStatus.PLANNED);

        when(tourGroupRepository.findById(id)).thenReturn(Optional.of(group));

        assertThrows(IllegalArgumentException.class, () -> service.assignCoordinator(id, null));
    }

    @Test
    void confirm_nonDraftGroup_throwsException() {
        UUID id = UUID.randomUUID();

        TourGroup group = new TourGroup();
        group.setStatus(TourGroupStatus.CANCELLED);

        when(tourGroupRepository.findById(id)).thenReturn(Optional.of(group));

        assertThrows(IllegalStateException.class, () -> service.confirm(id));
    }

    @Test
    void cancel_blankReason_throwsException() {
        UUID id = UUID.randomUUID();

        TourGroup group = new TourGroup();
        group.setStatus(TourGroupStatus.PLANNED);

        when(tourGroupRepository.findById(id)).thenReturn(Optional.of(group));

        assertThrows(IllegalArgumentException.class, () -> service.cancel(id, " "));
    }

    @Test
    void supplierIdentityAloneCannotConfirmButCanonicalCoverageCan() {
        UUID id = UUID.randomUUID(), excursionId = UUID.randomUUID();
        var excursion = new ShoreExcursion();
        excursion.setShoreExcursionId(excursionId);
        excursion.setCruiseStop(new com.casms.ship.entity.CruiseStop());
        excursion.setSupplier(new com.casms.activity.entity.Supplier());
        excursion.setMaximumCapacity(20);
        excursion.setStartTime(java.time.Instant.parse("2027-01-01T01:00:00Z"));
        excursion.setPlannedReturnTime(java.time.Instant.parse("2027-01-01T03:00:00Z"));
        var group = new TourGroup();
        group.setTourGroupId(id); group.setShoreExcursion(excursion); group.setGroupCode("TG-R01");
        group.setMaximumCapacity(10); group.setStatus(TourGroupStatus.PLANNED); group.setMeetingPoint("Port");
        group.setAssemblyTime(excursion.getStartTime()); group.setPlannedDepartureTime(excursion.getStartTime());
        group.setPlannedReturnTime(excursion.getPlannedReturnTime());
        when(tourGroupRepository.findById(id)).thenReturn(Optional.of(group));
        when(shoreExcursionRepository.findById(excursionId)).thenReturn(Optional.of(excursion));
        assertThrows(IllegalStateException.class, () -> service.confirm(id));
        verify(tourGroupRepository, never()).save(any());
        when(programPolicy.hasConfirmedExcursionSupply(excursionId)).thenReturn(true);
        when(tourGroupRepository.save(group)).thenReturn(group);
        var result = service.confirm(id);
        assertEquals(TourGroupStatus.ASSEMBLING, result.status());
        assertNull(result.internalCoordinatorUserId());
        assertTrue(result.supplierCoverageConfirmed());
    }

    @Test
    void internalCoordinatorAloneCannotConfirmWithoutConfirmedSupplierCoverage() {
        UUID id = UUID.randomUUID(), excursionId = UUID.randomUUID(), coordId = UUID.randomUUID();
        var excursion = new ShoreExcursion();
        excursion.setShoreExcursionId(excursionId);
        var stop = new com.casms.ship.entity.CruiseStop();
        stop.setCruiseStopId(UUID.randomUUID());
        excursion.setCruiseStop(stop);
        excursion.setSupplier(new com.casms.activity.entity.Supplier());
        excursion.setMaximumCapacity(20);
        excursion.setStartTime(java.time.Instant.parse("2027-01-01T01:00:00Z"));
        excursion.setPlannedReturnTime(java.time.Instant.parse("2027-01-01T03:00:00Z"));
        var group = new TourGroup();
        group.setTourGroupId(id);
        group.setShoreExcursion(excursion);
        group.setGroupCode("TG-COORD-ONLY");
        group.setMaximumCapacity(10);
        group.setStatus(TourGroupStatus.PLANNED);
        group.setMeetingPoint("Port");
        group.setInternalCoordinatorUserId(coordId);
        group.setAssemblyTime(excursion.getStartTime());
        group.setPlannedDepartureTime(excursion.getStartTime());
        group.setPlannedReturnTime(excursion.getPlannedReturnTime());

        var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "jdbc", jdbc);
        UUID cruiseId = UUID.randomUUID();
        when(tourGroupRepository.findById(id)).thenReturn(Optional.of(group));
        when(shoreExcursionRepository.findById(excursionId)).thenReturn(Optional.of(excursion));
        when(jdbc.queryForList(contains("FROM \"User\""), eq(UUID.class), eq(coordId))).thenReturn(List.of(coordId));
        when(jdbc.queryForObject(contains("SELECT i.cruise_id"), eq(UUID.class), eq(stop.getCruiseStopId()))).thenReturn(cruiseId);
        when(jdbc.queryForList(contains("FROM \"CruiseStaff\""), eq(UUID.class), eq(cruiseId), eq(coordId))).thenReturn(List.of(UUID.randomUUID()));
        when(jdbc.queryForObject(contains("FROM \"TourGroup\""), eq(Boolean.class), any(), any(), any(), any(), any())).thenReturn(false);
        when(programPolicy.hasConfirmedExcursionSupply(excursionId)).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> service.confirm(id));
        verify(tourGroupRepository, never()).save(any());
    }
}
