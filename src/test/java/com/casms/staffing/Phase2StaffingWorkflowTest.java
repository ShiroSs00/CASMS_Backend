package com.casms.staffing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.service.CruisePreparationService;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

class Phase2StaffingWorkflowTest {

    @Test
    void safetyCrewSubmissionBelongsToCruiseManagerCoordinatorNotOperationsManager() {
        CruisePreparationService service =
                new CruisePreparationService(null, null, null, null, null, null, null, null, null, null, null, null);

        UUID coordinatorId = UUID.randomUUID();
        User coordinator = new User();
        coordinator.setUserId(coordinatorId);
        Cruise cruise = new Cruise();
        cruise.setCruiseId(UUID.randomUUID());
        cruise.setPreparationCoordinator(coordinator);

        CasmsPrincipal crmActor = mock(CasmsPrincipal.class);
        when(crmActor.getUserId()).thenReturn(coordinatorId);
        when(crmActor.hasRole(Role.CRUISE_MANAGER)).thenReturn(true);
        when(crmActor.hasAuthority("CRUISE_PREPARATION_SUBMIT")).thenReturn(true);

        CasmsPrincipal opsActor = mock(CasmsPrincipal.class);
        when(opsActor.getUserId()).thenReturn(UUID.randomUUID());
        when(opsActor.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(true);
        when(opsActor.hasAuthority("CRUISE_PREPARATION_SUBMIT")).thenReturn(true);

        boolean crmCanSubmit =
                Boolean.TRUE.equals(
                        ReflectionTestUtils.invokeMethod(
                                service, "sectionSubmissionScope", cruise, "SAFETY_CREW", crmActor));
        boolean opsCanSubmit =
                Boolean.TRUE.equals(
                        ReflectionTestUtils.invokeMethod(
                                service, "sectionSubmissionScope", cruise, "SAFETY_CREW", opsActor));

        assertThat(crmCanSubmit).isTrue();
        assertThat(opsCanSubmit).isFalse();
    }
}
