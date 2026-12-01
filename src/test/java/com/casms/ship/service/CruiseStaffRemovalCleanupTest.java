package com.casms.ship.service;

import com.casms.audit.AuditRepository;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.UserRepository;
import com.casms.notification.repository.NotificationRepository;
import com.casms.notification.service.StaffAssignmentEmailService;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStaff;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseStaffRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CruiseStaffRemovalCleanupTest {
    @Test
    void removeStaffDisablesDownstreamPosAreaDutyAndOpenStaffingAssignments() {
        var staffRepo = mock(CruiseStaffRepository.class);
        var cruiseRepo = mock(CruiseRepository.class);
        var userRepo = mock(UserRepository.class);
        var prep = mock(CruisePreparationService.class);
        var email = mock(StaffAssignmentEmailService.class);
        var notif = mock(NotificationRepository.class);
        var audit = mock(AuditRepository.class);
        var jdbc = mock(JdbcTemplate.class);

        var service = new CruiseStaffService(staffRepo, cruiseRepo, userRepo, prep, email, notif, audit);
        ReflectionTestUtils.setField(service, "jdbc", jdbc);

        UUID cruiseId = UUID.randomUUID(), userId = UUID.randomUUID(), staffId = UUID.randomUUID(), actorId = UUID.randomUUID();
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-HR05");
        cruise.setStatus(CruiseStatus.DRAFT);

        var worker = new User();
        worker.setUserId(userId);
        worker.setUsername("staff_1");
        worker.setRoles(Set.of(Role.ONBOARD_STAFF));

        var hr = new User();
        hr.setUserId(actorId);
        hr.setUsername("hr_1");
        hr.setRoles(Set.of(Role.HR_MANAGER));

        var assignment = new CruiseStaff();
        assignment.setCruiseStaffId(staffId);
        assignment.setCruise(cruise);
        assignment.setUser(worker);
        assignment.setRoleInCruise("ONBOARD_STAFF");
        assignment.setStatus("ACTIVE");

        when(cruiseRepo.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(staffRepo.findById(staffId)).thenReturn(Optional.of(assignment));
        when(userRepo.findById(actorId)).thenReturn(Optional.of(hr));
        when(staffRepo.existsActiveOnboardStaff(cruiseId)).thenReturn(true);

        service.removeStaff(cruiseId, userId, staffId, "Đổi ca", actorId);

        assertEquals("REMOVED", assignment.getStatus());
        verify(jdbc).update(contains("UPDATE \"PosSession\""), eq(staffId));
        verify(jdbc).update(contains("UPDATE \"StaffServiceAssignment\""), eq(staffId));
        verify(jdbc).update(contains("UPDATE \"AreaStaffAssignment\""), eq(staffId));
        verify(jdbc).update(contains("UPDATE \"CruiseStaffDuty\""), eq(staffId));
        verify(jdbc).update(contains("DELETE FROM \"StaffingNeedAssignment\""), eq(staffId));
        verify(jdbc).update(contains("DELETE FROM \"StaffingServiceAssignment\""), eq(staffId));
    }
}
