package com.casms.common.controller;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.common.dto.BusinessCodeRuleUpdateRequest;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;

/**
 * Phase 9 (ADMIN) regression tests:
 * - CASMS-RBAC-001: BusinessCodeRuleController uses hasRole('ADMIN'), never hasAuthority('ADMIN'),
 *   and updateRule() does not grant over-permissive TRIP_UPDATE access.
 */
class Phase9AdminRbacTest {

    @Test
    void businessCodeRuleControllerUsesHasRoleAdminAndRestrictsUpdateToAdmin() throws Exception {
        Method getAll = BusinessCodeRuleController.class.getMethod("getAllRules");
        Method getOne = BusinessCodeRuleController.class.getMethod("getRuleByEntityType", String.class);
        Method update =
                BusinessCodeRuleController.class.getMethod(
                        "updateRule", String.class, BusinessCodeRuleUpdateRequest.class);

        for (Method m : new Method[] {getAll, getOne, update}) {
            PreAuthorize auth = m.getAnnotation(PreAuthorize.class);
            assertNotNull(auth, "Missing @PreAuthorize on " + m.getName());
            assertTrue(auth.value().contains("hasRole('ADMIN')"), "Expected hasRole('ADMIN') on " + m.getName());
            assertFalse(auth.value().contains("hasAuthority('ADMIN')"), "Found typo hasAuthority('ADMIN') on " + m.getName());
        }

        PreAuthorize updateAuth = update.getAnnotation(PreAuthorize.class);
        assertFalse(updateAuth.value().contains("TRIP_UPDATE"));
    }
}
