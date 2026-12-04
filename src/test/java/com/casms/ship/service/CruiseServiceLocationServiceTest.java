package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CruiseServiceLocationServiceTest {
    private final CruiseRepository cruises = mock(CruiseRepository.class);
    private final DeckServiceAssignmentService deckServices = mock(DeckServiceAssignmentService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CruiseWorkHandoffService handoffs = mock(CruiseWorkHandoffService.class);
    private final CruiseServiceLocationService subject = new CruiseServiceLocationService(
            cruises, deckServices, jdbc, handoffs, new com.fasterxml.jackson.databind.ObjectMapper());
    private final UUID cruiseId = UUID.randomUUID();

    private CasmsPrincipal asm() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("TOUR_PACKAGE_MANAGE")).thenReturn(true);
        return actor;
    }

    private CasmsPrincipal shipManager(UUID userId) {
        var actor = mock(CasmsPrincipal.class);
        when(actor.getUserId()).thenReturn(userId);
        when(actor.hasRole(Role.SHIP_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_PREPARATION_READ")).thenReturn(true);
        return actor;
    }

    @Test
    void completedAssigneeRetainsReadAccessWithoutProposalPermission() {
        var actor = asm();
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(cruises.findById(cruiseId)).thenReturn(Optional.of(cruise));
        when(handoffs.mayReadPrograms(cruiseId, actor)).thenReturn(true);

        var view = subject.view(cruiseId, actor);

        assertFalse(view.canPropose());
        assertFalse(view.canReview());
        assertEquals("SHIP_REQUIRED", view.deckBlocker());
        var error = assertThrows(BusinessException.class,
                () -> subject.serviceOptions(cruiseId, 0, 10, null, actor));
        assertEquals("SERVICE_LOCATION_FORBIDDEN", error.getCode());
    }

    @Test
    void optionsRejectAnotherAssigneesScopeBeforeCatalogRead() {
        var actor = asm();
        var error = assertThrows(BusinessException.class,
                () -> subject.serviceOptions(cruiseId, 0, 10, null, actor));
        assertEquals("SERVICE_LOCATION_FORBIDDEN", error.getCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    void validatesPaginationAndKeywordBeforeCatalogRead() {
        var actor = asm();
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        for (int[] invalid : List.of(new int[]{-1, 10}, new int[]{0, 0}, new int[]{0, 51}, new int[]{Integer.MAX_VALUE, 50})) {
            var error = assertThrows(BusinessException.class,
                    () -> subject.serviceOptions(cruiseId, invalid[0], invalid[1], null, actor));
            assertEquals("INVALID_PAGE", error.getCode());
        }
        assertEquals("INVALID_SEARCH", assertThrows(BusinessException.class,
                () -> subject.serviceOptions(cruiseId, 0, 10, "x".repeat(201), actor)).getCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void optionsRetainServerPaginationAndNullableConfiguration() throws Exception {
        var actor = asm();
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Long.class), eq("spa"), eq("spa"))).thenReturn(11L);
        var row = mock(ResultSet.class);
        UUID serviceId = UUID.randomUUID();
        Instant created = Instant.parse("2026-11-29T00:00:00Z");
        when(row.getObject(1, UUID.class)).thenReturn(serviceId);
        when(row.getString(2)).thenReturn("Spa");
        when(row.getString(3)).thenReturn("SPA");
        when(row.getTimestamp(6)).thenReturn(Timestamp.from(created));
        when(jdbc.query(anyString(), any(RowMapper.class), eq("spa"), eq("spa"), eq(10), eq(10)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(row, 0)));

        var options = subject.serviceOptions(cruiseId, 1, 10, " spa ", actor);

        assertEquals(11, options.totalElements());
        assertEquals(2, options.totalPages());
        assertEquals(1, options.page());
        assertEquals(serviceId, options.content().getFirst().id());
        assertEquals(created, options.content().getFirst().createdAt());
        assertNull(options.content().getFirst().capacity());
        assertNull(options.content().getFirst().requiredStaff());
    }

    @Test
    void reviewConfirmRejectsWithoutVerifiedActualPlacementAndNeverBindsProposalDeck() {
        UUID shipManagerId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        var actor = shipManager(shipManagerId);
        var ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(cruises.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(jdbc.queryForObject(contains("role_in_cruise='SHIP_MANAGER'"), eq(Boolean.class), eq(cruiseId), eq(shipManagerId), eq(shipManagerId)))
                .thenReturn(true);
        when(jdbc.queryForObject(contains("StaffingServicePlacement"), eq(Boolean.class), eq(cruiseId), eq(serviceId)))
                .thenReturn(false);
        when(handoffs.asmHandoffCompleted(cruiseId)).thenReturn(true);

        var error = assertThrows(BusinessException.class,
                () -> subject.review(cruiseId, serviceId, 1L, true, null, actor));

        assertEquals("SERVICE_LOCATION_ASSIGNMENT_REQUIRED", error.getCode());
        verifyNoInteractions(deckServices);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void reviewReturnRejectsWhenStaffingRequestAlreadyPastPendingAsm() throws Exception {
        UUID shipManagerId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        var actor = shipManager(shipManagerId);
        var ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(cruises.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(jdbc.queryForObject(contains("role_in_cruise='SHIP_MANAGER'"), eq(Boolean.class), eq(cruiseId), eq(shipManagerId), eq(shipManagerId)))
                .thenReturn(true);
        var row = mock(ResultSet.class);
        when(row.getObject(1, UUID.class)).thenReturn(requestId);
        when(row.getString(2)).thenReturn("PENDING_SHIP_REVIEW");
        when(row.getBoolean(3)).thenReturn(true);
        when(jdbc.query(contains("FROM \"StaffingRequest\""), any(RowMapper.class), eq(cruiseId)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(row, 0)));
        when(handoffs.asmHandoffCompleted(cruiseId)).thenReturn(true);

        var error = assertThrows(BusinessException.class,
                () -> subject.review(cruiseId, serviceId, 1L, false, "Cần bổ sung", actor));

        assertEquals("HANDOFF_MANAGED_BY_STAFFING", error.getCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void editsProposalInPreparationWithoutChangingActualPlacement() {
        var actor = asm();
        UUID actorId = UUID.randomUUID(), serviceId = UUID.randomUUID(), deckId = UUID.randomUUID();
        var ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(actor.getUserId()).thenReturn(actorId);
        when(cruises.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        when(jdbc.queryForObject(contains("service_id=? AND status='ACTIVE'"), eq(Boolean.class), eq(serviceId)))
                .thenReturn(true);
        when(jdbc.queryForObject(contains("deck_id=? AND ship_id=?"), eq(Boolean.class), eq(deckId), eq(ship.getShipId())))
                .thenReturn(true);
        when(jdbc.update(contains("status='PENDING'"), eq(deckId), eq("Bố trí lại"), eq(actorId),
                eq(cruiseId), eq(serviceId), eq(3L))).thenReturn(1);

        subject.edit(cruiseId, serviceId, 3L, deckId, "Bố trí lại", actor);

        verify(jdbc).update(contains("revision=revision+1"), eq(deckId), eq("Bố trí lại"), eq(actorId),
                eq(cruiseId), eq(serviceId), eq(3L));
        verifyNoInteractions(deckServices);
    }

    @Test
    void withdrawalRetainsTheProposalRevisionAndRejectsAnOldEdit() {
        var actor = asm();
        UUID actorId = UUID.randomUUID(), serviceId = UUID.randomUUID(), deckId = UUID.randomUUID();
        var ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(actor.getUserId()).thenReturn(actorId);
        when(cruises.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        when(jdbc.update(contains("SET status='WITHDRAWN',revision=revision+1"), eq(cruiseId),
                eq(serviceId), eq(3L))).thenReturn(1);
        when(jdbc.queryForObject(contains("service_id=? AND status='ACTIVE'"), eq(Boolean.class), eq(serviceId)))
                .thenReturn(true);
        when(jdbc.queryForObject(contains("deck_id=? AND ship_id=?"), eq(Boolean.class), eq(deckId), eq(ship.getShipId())))
                .thenReturn(true);

        subject.remove(cruiseId, serviceId, 3L, actor);
        var error = assertThrows(BusinessException.class,
                () -> subject.edit(cruiseId, serviceId, 3L, deckId, "Yêu cầu cũ", actor));

        assertEquals("SERVICE_LOCATION_CHANGED", error.getCode());
        verify(jdbc, never()).update(contains("DELETE FROM"), any(Object[].class));
        verifyNoInteractions(deckServices);
    }

    @Test
    void viewReportsStaffingRequestRequiredWithoutCreatingRequest() {
        UUID shipManagerId = UUID.randomUUID();
        var actor = shipManager(shipManagerId);
        var ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        var cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(cruises.findById(cruiseId)).thenReturn(Optional.of(cruise));
        when(jdbc.queryForObject(contains("role_in_cruise='SHIP_MANAGER'"), eq(Boolean.class), eq(cruiseId), eq(shipManagerId), eq(shipManagerId)))
                .thenReturn(true);

        var view = subject.view(cruiseId, actor);

        assertNull(view.assignmentRequestId());
        assertFalse(view.canAssign());
        assertEquals("STAFFING_REQUEST_REQUIRED", view.assignmentBlocker());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
