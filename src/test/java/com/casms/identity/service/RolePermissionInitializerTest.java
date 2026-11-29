package com.casms.identity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.identity.entity.RolePermission;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.RolePermissionRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.EnumSet;
import java.util.Optional;

@ExtendWith(MockitoExtension.class)
class RolePermissionInitializerTest {

    @Mock private RolePermissionRepository rolePermissionRepository;

    @InjectMocks private RolePermissionInitializer initializer;

    private Map<Role, Set<Permission>> rolePermissionsMap;

    @BeforeEach
    void setUp() {
        ArgumentCaptor<RolePermission> captor = ArgumentCaptor.forClass(RolePermission.class);
        initializer.initializeRolePermissions();

        verify(rolePermissionRepository, atLeastOnce()).save(captor.capture());

        rolePermissionsMap = new HashMap<>();
        for (RolePermission rp : captor.getAllValues()) {
            rolePermissionsMap.put(rp.getRole(), rp.getPermissions());
        }
    }

    @Test
    void admin_hasSystemPermissionsButNotFinancialTransactionPermissions() {
        Set<Permission> adminPerms = rolePermissionsMap.get(Role.ADMIN);
        assertNotNull(adminPerms);
        assertTrue(adminPerms.contains(Permission.USER_ROLE_ASSIGN));
        assertTrue(adminPerms.contains(Permission.SHIP_MODEL_UPDATE));
        assertTrue(adminPerms.contains(Permission.SHIP_CREATE));
        assertTrue(adminPerms.contains(Permission.SHIP_READ));
        assertTrue(adminPerms.contains(Permission.SHIP_UPDATE));
        assertTrue(adminPerms.contains(Permission.BLE_ANCHOR_READ));
        assertFalse(adminPerms.contains(Permission.BLE_ANCHOR_UPDATE));
        assertFalse(adminPerms.contains(Permission.CRUISE_CREATE));
        assertFalse(adminPerms.contains(Permission.ITINERARY_CREATE));
        assertFalse(adminPerms.contains(Permission.ITINERARY_CHANGE_READ));
        assertFalse(adminPerms.contains(Permission.PORT_CREATE));
        assertFalse(adminPerms.contains(Permission.ACTIVITY_CREATE));
        assertFalse(adminPerms.contains(Permission.BOOKING_CREATE));
        assertFalse(adminPerms.contains(Permission.BOOKING_READ));
        assertFalse(adminPerms.contains(Permission.PAYMENT_PROCESS));
        assertFalse(adminPerms.contains(Permission.PAYMENT_READ));
        assertFalse(adminPerms.contains(Permission.PAYMENT_REFUND));
        assertFalse(adminPerms.contains(Permission.PAYMENT_REPORT));
        assertFalse(adminPerms.contains(Permission.INVOICE_GENERATE));
        assertFalse(adminPerms.contains(Permission.SETTLEMENT_PROCESS));
    }

    @Test
    void cruiseManager_hasCrossModuleReads_butNoUnrelatedWrites() {
        Set<Permission> perms = rolePermissionsMap.get(Role.CRUISE_MANAGER);
        assertNotNull(perms);

        // Positive checks: minimal cross-module reads & cruise management
        assertTrue(perms.contains(Permission.CRUISE_READ));
        assertTrue(
                perms.contains(Permission.CRUISE_ASSIGN_SHIP), "Cruise Manager must assign ship");
        assertTrue(
                perms.contains(Permission.CRUISE_CHANGE_SHIP),
                "Cruise Manager must change assigned ship");
        assertTrue(
                perms.contains(Permission.CRUISE_UNASSIGN_SHIP),
                "Cruise Manager must unassign ship");
        assertFalse(perms.contains(Permission.CRUISE_MANIFEST_READ));
        assertTrue(
                perms.contains(Permission.SHIP_READ),
                "Cruise Manager must have SHIP_READ for assignment");
        assertTrue(
                perms.contains(Permission.OPERATIONAL_ISSUE_READ),
                "Cruise Manager must have OPERATIONAL_ISSUE_READ");
        assertTrue(
                perms.contains(Permission.SUPPLIER_READ), "Cruise Manager must have SUPPLIER_READ");
        assertTrue(
                perms.contains(Permission.EXCURSION_READ),
                "Cruise Manager must have EXCURSION_READ");
        assertTrue(
                perms.contains(Permission.TOUR_GROUP_READ),
                "Cruise Manager must have TOUR_GROUP_READ");
        assertTrue(perms.contains(Permission.ITINERARY_CREATE));
        assertFalse(perms.contains(Permission.ITINERARY_APPROVE));
        assertTrue(perms.contains(Permission.PORT_READ));
        assertFalse(perms.contains(Permission.PORT_CREATE));
        assertFalse(perms.contains(Permission.CRUISE_STAFF_ASSIGN));

        // Negative checks: no unauthorized writes or sale permissions
        assertFalse(
                perms.contains(Permission.CRUISE_OPEN_SALE),
                "Cruise Manager must not have CRUISE_OPEN_SALE");
        assertFalse(
                perms.contains(Permission.CRUISE_STOP_SALE),
                "Cruise Manager must not have CRUISE_STOP_SALE");
        assertFalse(
                perms.contains(Permission.CRUISE_RESUME_SALE),
                "Cruise Manager must not have CRUISE_RESUME_SALE");
        assertFalse(
                perms.contains(Permission.SUPPLIER_CREATE),
                "Cruise Manager must not create suppliers");
        assertFalse(
                perms.contains(Permission.EXCURSION_CREATE),
                "Cruise Manager must not create excursions");
        assertFalse(
                perms.contains(Permission.TOUR_GROUP_CREATE),
                "Cruise Manager must not create tour groups");
        assertFalse(
                perms.contains(Permission.OPERATIONAL_ISSUE_UPDATE),
                "Cruise Manager must not update issues");
        assertFalse(perms.contains(Permission.SHIP_CREATE), "Cruise Manager must not create ships");
    }

    @Test
    void shipManager_hasReadinessAndCurrentCruise_butNoActivityWrites() {
        Set<Permission> perms = rolePermissionsMap.get(Role.SHIP_MANAGER);
        assertNotNull(perms);

        // Positive checks
        assertTrue(perms.contains(Permission.SHIP_READ));
        assertTrue(perms.contains(Permission.SHIP_MODEL_DELETE));
        assertTrue(perms.contains(Permission.BLE_ANCHOR_UPDATE));
        assertTrue(perms.contains(Permission.BLE_ANCHOR_INSTALL));
        assertTrue(
                perms.contains(Permission.SHIP_READINESS), "Ship Manager must have SHIP_READINESS");
        assertTrue(
                perms.contains(Permission.SHIP_CURRENT_CRUISE),
                "Ship Manager must have SHIP_CURRENT_CRUISE");
        assertTrue(
                perms.contains(Permission.SHIP_AFFECTED_CRUISES),
                "Ship Manager must have SHIP_AFFECTED_CRUISES");
        assertFalse(perms.contains(Permission.DECK_CREATE));
        assertFalse(perms.contains(Permission.CABIN_CREATE));

        // Negative checks
        assertFalse(
                perms.contains(Permission.CRUISE_ASSIGN_SHIP),
                "Ship Manager must not assign ships");
        assertFalse(
                perms.contains(Permission.CRUISE_CHANGE_SHIP),
                "Ship Manager must not change assigned ship");
        assertFalse(
                perms.contains(Permission.CRUISE_UNASSIGN_SHIP),
                "Ship Manager must not unassign ship");
        assertFalse(perms.contains(Permission.CRUISE_OPEN_SALE), "Ship Manager must not open sale");
        assertFalse(perms.contains(Permission.SUPPLIER_CREATE));
        assertFalse(perms.contains(Permission.CRUISE_CREATE));
        assertFalse(perms.contains(Permission.ITINERARY_CREATE));
    }

    @Test
    void onboardStaff_hasAssignedServiceAndAttendancePermissions_noCatalogOrFinanceMutations() {
        Set<Permission> perms = rolePermissionsMap.get(Role.ONBOARD_STAFF);
        assertNotNull(perms);
        assertTrue(perms.contains(Permission.POS_ACCESS));
        assertFalse(perms.contains(Permission.POS_MANAGE));
        assertFalse(
                perms.contains(Permission.SERVICE_SALE),
                "Terminal capabilities must not become global employee rights");

        // Positive checks: Service execution, POS sales, Attendance, Read activities & excursions
        assertTrue(perms.contains(Permission.SERVICE_READ));
        // RG-10 grants entry-point authority; ServiceRequestService enforces assignment scope.
        assertTrue(perms.contains(Permission.SERVICE_REQUEST_READ));
        assertTrue(perms.contains(Permission.SERVICE_REQUEST_EXECUTE));
        assertFalse(perms.contains(Permission.SERVICE_REQUEST_ASSIGN));
        assertFalse(perms.contains(Permission.PRODUCT_SALE));
        assertFalse(perms.contains(Permission.PAYMENT_PROCESS));
        assertTrue(perms.contains(Permission.ACTIVITY_READ));
        assertTrue(perms.contains(Permission.ACTIVITY_ATTENDANCE));
        assertTrue(perms.contains(Permission.PARTICIPATION_ATTENDANCE));
        assertTrue(perms.contains(Permission.EXCURSION_READ));
        assertTrue(perms.contains(Permission.TOUR_GROUP_READ));
        assertTrue(perms.contains(Permission.TOUR_GROUP_PASSENGER_ATTENDANCE));

        // Negative checks: Onboard staff must NOT modify catalog or activities
        assertFalse(perms.contains(Permission.ACTIVITY_CREATE));
        assertFalse(perms.contains(Permission.ACTIVITY_UPDATE));
        assertFalse(perms.contains(Permission.EXCURSION_CREATE));
        assertFalse(perms.contains(Permission.EXCURSION_UPDATE));
        assertFalse(perms.contains(Permission.TOUR_GROUP_CREATE));
        assertFalse(perms.contains(Permission.TOUR_GROUP_UPDATE));
        assertFalse(perms.contains(Permission.SERVICE_CREATE));
        assertFalse(perms.contains(Permission.SERVICE_UPDATE));
        assertFalse(perms.contains(Permission.SUPPLIER_CREATE));
        assertFalse(perms.contains(Permission.SHIP_CREATE));
        assertFalse(perms.contains(Permission.CRUISE_CREATE));
        assertFalse(perms.contains(Permission.ITINERARY_APPROVE));
    }

    @Test
    void activityServiceManager_hasOnboardAndShorePermissionsWithoutFinanceOrPos() {
        Set<Permission> perms = rolePermissionsMap.get(Role.ACTIVITY_SERVICE_MANAGER);
        assertNotNull(perms);

        // Positive checks: Activities, services, tour packages
        assertTrue(perms.contains(Permission.ACTIVITY_CREATE));
        assertTrue(perms.contains(Permission.ACTIVITY_UPDATE));
        assertTrue(perms.contains(Permission.ACTIVITY_LIFECYCLE));
        assertTrue(perms.contains(Permission.SERVICE_CREATE));
        assertTrue(perms.contains(Permission.SERVICE_UPDATE));
        assertTrue(perms.contains(Permission.TOUR_PACKAGE_MANAGE));
        assertTrue(perms.contains(Permission.PACKAGE_COMPONENT_MANAGE));
        assertTrue(perms.contains(Permission.SERVICE_REQUEST_EXECUTE));
        assertTrue(perms.contains(Permission.EXCURSION_CREATE));
        assertTrue(perms.contains(Permission.SUPPLIER_CREATE));
        assertTrue(perms.contains(Permission.TOUR_GROUP_CREATE));
        assertTrue(perms.contains(Permission.TOUR_GROUP_PASSENGER_ASSIGN));

        // Negative checks: Not managing shore excursions, suppliers or ship fleet
        assertFalse(perms.contains(Permission.PRODUCT_SALE));
        assertFalse(perms.contains(Permission.PAYMENT_PROCESS));
        assertFalse(perms.contains(Permission.PAYMENT_REFUND));
        assertFalse(perms.contains(Permission.SETTLEMENT_PROCESS));
        assertFalse(perms.contains(Permission.USER_ROLE_ASSIGN));
        assertFalse(perms.contains(Permission.SHIP_CREATE));
    }

    @Test
    void operationsManager_hasSupplierManagementAndOim() {
        Set<Permission> perms = rolePermissionsMap.get(Role.OPERATIONS_MANAGER);
        assertNotNull(perms);
        assertTrue(perms.contains(Permission.POS_ACCESS));
        assertTrue(perms.contains(Permission.POS_MANAGE));

        assertTrue(perms.contains(Permission.SUPPLIER_CREATE));
        assertTrue(perms.contains(Permission.SUPPLIER_READ));
        assertTrue(perms.contains(Permission.SUPPLIER_UPDATE));
        assertTrue(perms.contains(Permission.SUPPLIER_VERIFY));
        assertTrue(perms.contains(Permission.OPERATIONAL_ISSUE_READ));
        assertTrue(perms.contains(Permission.OPERATIONAL_ISSUE_UPDATE));
        assertTrue(perms.contains(Permission.BOOKING_READ));
        assertTrue(perms.contains(Permission.CABIN_READ));
        assertTrue(perms.contains(Permission.CRUISE_MANIFEST_READ));
        assertTrue(perms.contains(Permission.PORT_CREATE));
        assertTrue(perms.contains(Permission.DESTINATION_UPDATE));
        assertTrue(perms.contains(Permission.CRUISE_STAFF_ASSIGN));
        assertTrue(perms.contains(Permission.ITINERARY_APPROVE));
        assertTrue(
                perms.contains(Permission.CRUISE_OPEN_SALE),
                "Operations Manager must have CRUISE_OPEN_SALE");
        assertTrue(
                perms.contains(Permission.CRUISE_STOP_SALE),
                "Operations Manager must have CRUISE_STOP_SALE");
        assertTrue(
                perms.contains(Permission.CRUISE_RESUME_SALE),
                "Operations Manager must have CRUISE_RESUME_SALE");
        assertFalse(
                perms.contains(Permission.CRUISE_ASSIGN_SHIP),
                "Operations Manager does not assign ship directly");
        assertFalse(perms.contains(Permission.USER_ROLE_ASSIGN));
    }

    @Test
    void shipManagerAndBookingAgent_canReadManifest_butPassengerCannot() {
        assertTrue(
                rolePermissionsMap
                        .get(Role.SHIP_MANAGER)
                        .contains(Permission.CRUISE_MANIFEST_READ));
        assertTrue(
                rolePermissionsMap
                        .get(Role.BOOKING_AGENT)
                        .contains(Permission.CRUISE_MANIFEST_READ));
        assertFalse(
                rolePermissionsMap.get(Role.PASSENGER).contains(Permission.CRUISE_MANIFEST_READ));
    }

    @Test
    void bookingAgent_hasMinimalReadAccess() {
        Set<Permission> bookingPerms = rolePermissionsMap.get(Role.BOOKING_AGENT);
        assertNotNull(bookingPerms);
        assertTrue(bookingPerms.contains(Permission.SHIP_READ));
        assertTrue(bookingPerms.contains(Permission.DECK_READ));
        assertTrue(bookingPerms.contains(Permission.CABIN_READ));
        assertTrue(bookingPerms.contains(Permission.CABIN_BLOCK));
        assertTrue(bookingPerms.contains(Permission.CABIN_RELEASE));
        assertFalse(bookingPerms.contains(Permission.SHIP_CREATE));
        assertFalse(bookingPerms.contains(Permission.CABIN_CREATE));
    }

    @Test
    void posIsADeviceAndPhysicalConfigurationBelongsToAdmin() {
        assertTrue(rolePermissionsMap.get(Role.POS).isEmpty());
        assertEquals(Set.of(Role.values()), rolePermissionsMap.keySet());
        assertThrows(IllegalArgumentException.class, () -> Role.valueOf("CHECKIN_STAFF"));
        assertThrows(IllegalArgumentException.class, () -> Role.valueOf("CUSTOMER_SERVICE"));
        for (Permission p :
                Set.of(
                        Permission.SHIP_CREATE,
                        Permission.SHIP_UPDATE,
                        Permission.SHIP_MODEL_CREATE,
                        Permission.SHIP_MODEL_UPDATE,
                        Permission.SHIP_MODEL_PUBLISH,
                        Permission.DECK_CREATE,
                        Permission.CABIN_UPDATE)) {
            assertTrue(rolePermissionsMap.get(Role.ADMIN).contains(p));
            assertFalse(rolePermissionsMap.get(Role.SHIP_MANAGER).contains(p));
        }
        assertFalse(rolePermissionsMap.get(Role.ADMIN).contains(Permission.SHIP_STATUS_CHANGE));
        assertTrue(
                rolePermissionsMap.get(Role.SHIP_MANAGER).contains(Permission.SHIP_STATUS_CHANGE));
        assertTrue(rolePermissionsMap.get(Role.PASSENGER).contains(Permission.CHECKIN_UPDATE));
        assertTrue(
                rolePermissionsMap
                        .get(Role.OPERATIONS_MANAGER)
                        .contains(Permission.PASSENGER_BLE_ASSIGN));
    }

    @Test
    void passenger_hasNoAdminMutations() {
        Set<Permission> perms = rolePermissionsMap.get(Role.PASSENGER);
        assertNotNull(perms);

        // Negative security checks: Passenger must not have write permissions to Admin entities
        assertFalse(perms.contains(Permission.SUPPLIER_CREATE));
        assertFalse(perms.contains(Permission.SUPPLIER_UPDATE));
        assertFalse(perms.contains(Permission.EXCURSION_CREATE));
        assertFalse(perms.contains(Permission.TOUR_GROUP_CREATE));
        assertFalse(perms.contains(Permission.TOUR_GROUP_PASSENGER_ASSIGN));
        assertFalse(perms.contains(Permission.OPERATIONAL_ISSUE_CREATE));
        assertFalse(perms.contains(Permission.SHIP_CREATE));
        assertFalse(perms.contains(Permission.CRUISE_CREATE));
        assertFalse(perms.contains(Permission.ITINERARY_CREATE));
        assertFalse(perms.contains(Permission.CHECKIN_BOARDING));
        assertFalse(perms.contains(Permission.BOOKING_CONFIRM));
        assertFalse(perms.contains(Permission.PAYMENT_PROCESS));
        assertFalse(perms.contains(Permission.PAYMENT_REFUND));
        assertFalse(perms.contains(Permission.SETTLEMENT_PROCESS));
        assertTrue(perms.contains(Permission.PAYMENT_READ));
    }

    @Test
    void financeOfficer_hasNoActivityMutations() {
        Set<Permission> perms = rolePermissionsMap.get(Role.FINANCE_OFFICER);
        assertNotNull(perms);

        assertFalse(perms.contains(Permission.SUPPLIER_CREATE));
        assertFalse(perms.contains(Permission.TOUR_GROUP_CREATE));
        assertFalse(perms.contains(Permission.TOUR_GROUP_PASSENGER_ASSIGN));
        assertFalse(perms.contains(Permission.ITINERARY_CREATE));
    }

    @Test
    void initializationReplacesStaleOpsGrantsAndPreservesPortWindowBoundaries() {
        var ops = new RolePermission();
        ops.setRole(Role.OPERATIONS_MANAGER);
        ops.setPermissions(EnumSet.of(Permission.USER_READ, Permission.TRIP_PUBLISH));
        when(rolePermissionRepository.findByRole(any(Role.class)))
                .thenAnswer(
                        call ->
                                call.getArgument(0) == Role.OPERATIONS_MANAGER
                                        ? Optional.of(ops)
                                        : Optional.empty());
        initializer.initializeRolePermissions();
        assertFalse(ops.getPermissions().contains(Permission.USER_READ));
        assertFalse(ops.getPermissions().contains(Permission.TRIP_PUBLISH));
        assertTrue(
                ops.getPermissions()
                        .containsAll(
                                Set.of(
                                        Permission.PORT_CALL_WINDOW_READ,
                                        Permission.PORT_CALL_WINDOW_CREATE,
                                        Permission.PORT_CALL_WINDOW_UPDATE,
                                        Permission.PORT_CALL_WINDOW_VERIFY)));
        var crm = rolePermissionsMap.get(Role.CRUISE_MANAGER);
        assertFalse(crm.contains(Permission.PORT_CALL_WINDOW_CREATE));
        assertFalse(crm.contains(Permission.PORT_CALL_WINDOW_UPDATE));
        assertFalse(crm.contains(Permission.PORT_CALL_WINDOW_VERIFY));
        assertTrue(rolePermissionsMap.get(Role.POS).isEmpty());
    }
}
