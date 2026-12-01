package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.casms.ship.dto.response.CruisePreparationResponse;
import com.casms.ship.dto.response.CruiseReadinessResponse;
import com.casms.ship.enums.ReadinessStatus;
import com.casms.ship.repository.CruiseStaffRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class DepartureGuidanceReadinessTest {
    @Mock JdbcTemplate jdbc;
    @Mock CruisePreparationService preparation;
    @Mock CruiseStaffRepository staff;
    @InjectMocks CruiseService service;
    UUID cruiseId = UUID.randomUUID();
    CruiseReadinessResponse operational;

    @BeforeEach
    void setup() {
        service = spy(service);
        operational = new CruiseReadinessResponse();
        operational.setReady(true);
        operational.setStatus(ReadinessStatus.READY);
        doReturn(operational).when(service).validateOperationalReadiness(cruiseId);
        when(preparation.getPreparationDashboard(cruiseId)).thenReturn(
                CruisePreparationResponse.builder().allConfirmed(true).sections(List.of()).build());
        when(staff.existsActiveOnboardStaff(cruiseId)).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(cruiseId))).thenReturn(true);
    }

    @Test
    void publishedGuidanceDoesNotAllowDepartureWhenPassengersAreMissingAttendance() {
        when(jdbc.queryForObject(CruiseService.MISSING_GUIDANCE_ATTENDANCE_SQL, Long.class, cruiseId))
                .thenReturn(2L);
        var result = service.validateDepartureReadiness(cruiseId);
        assertFalse(result.isReady());
        assertEquals(ReadinessStatus.NOT_READY, result.getStatus());
        assertTrue(result.getBlockers().contains("GUIDANCE_ATTENDANCE_REQUIRED"));
        assertFalse(result.getBlockers().contains("GUIDANCE_PUBLICATION_REQUIRED"));
        assertTrue(result.getDetails().getFirst().getMessage().contains("2 hành khách"));
        assertEquals("CHECKIN_UPDATE", result.getDetails().getFirst().getRequiredPermission());
    }

    @Test
    void coveredPassengersAllowDepartureWhenAllOtherRequirementsPass() {
        when(jdbc.queryForObject(CruiseService.MISSING_GUIDANCE_ATTENDANCE_SQL, Long.class, cruiseId))
                .thenReturn(0L);
        var result = service.validateDepartureReadiness(cruiseId);
        assertTrue(result.isReady());
        assertTrue(result.getBlockers().isEmpty());
    }

    @Test
    void unknownAttendanceNeverPassesTheGate() {
        var result = service.validateDepartureReadiness(cruiseId);
        assertFalse(result.isReady());
        assertTrue(result.getBlockers().contains("GUIDANCE_ATTENDANCE_REQUIRED"));
    }

    @Test
    void attendanceDoesNotRemoveAnotherDepartureBlocker() {
        operational.setReady(false);
        operational.setStatus(ReadinessStatus.NOT_READY);
        operational.getBlockers().add("MISSING_CAPTAIN");
        when(jdbc.queryForObject(CruiseService.MISSING_GUIDANCE_ATTENDANCE_SQL, Long.class, cruiseId))
                .thenReturn(0L);
        var result = service.validateDepartureReadiness(cruiseId);
        assertFalse(result.isReady());
        assertTrue(result.getBlockers().contains("MISSING_CAPTAIN"));
    }
}
