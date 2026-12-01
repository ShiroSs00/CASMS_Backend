package com.casms.activity.controller;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Phase 6 (ONBOARD_STAFF & POS) regression tests:
 * - CASMS-RBAC-004: Zero phantom roles ('CRUISE_STAFF', 'SHIP_OPERATOR') on OnboardOperationController
 * - POS isolation: management endpoints explicitly exclude POS role
 */
class Phase6OnboardStaffAndPosTest {

    @Test
    void onboardOperationControllerHasZeroPhantomRolesAndBlocksPos() throws Exception {
        Method reschedule =
                OnboardOperationController.class.getMethod(
                        "rescheduleActivity",
                        UUID.class,
                        OnboardOperationController.WeatherRescheduleRequest.class);
        PreAuthorize rescheduleAuth = reschedule.getAnnotation(PreAuthorize.class);
        assertNotNull(rescheduleAuth);
        assertFalse(rescheduleAuth.value().contains("CRUISE_STAFF"));
        assertFalse(rescheduleAuth.value().contains("SHIP_OPERATOR"));
        assertTrue(rescheduleAuth.value().contains("ONBOARD_STAFF"));
        assertTrue(rescheduleAuth.value().contains("OPERATIONS_MANAGER"));
        assertTrue(rescheduleAuth.value().contains("SHIP_MANAGER"));
        assertTrue(rescheduleAuth.value().contains("!hasRole('POS')"));

        Method sync = OnboardOperationController.class.getMethod("triggerSync", int.class);
        PreAuthorize syncAuth = sync.getAnnotation(PreAuthorize.class);
        assertNotNull(syncAuth);
        assertFalse(syncAuth.value().contains("SHIP_OPERATOR"));
        assertTrue(syncAuth.value().contains("OPERATIONS_MANAGER"));
        assertTrue(syncAuth.value().contains("SHIP_MANAGER"));
        assertTrue(syncAuth.value().contains("ADMIN"));
        assertTrue(syncAuth.value().contains("!hasRole('POS')"));
    }
}
