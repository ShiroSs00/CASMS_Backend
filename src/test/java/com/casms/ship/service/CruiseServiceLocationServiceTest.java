package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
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
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CruiseWorkHandoffService handoffs = mock(CruiseWorkHandoffService.class);
    private final CruiseServiceLocationService subject = new CruiseServiceLocationService(
            cruises, mock(DeckServiceAssignmentService.class), jdbc, handoffs);
    private final UUID cruiseId = UUID.randomUUID();

    private CasmsPrincipal asm() {
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("TOUR_PACKAGE_MANAGE")).thenReturn(true);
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
}
