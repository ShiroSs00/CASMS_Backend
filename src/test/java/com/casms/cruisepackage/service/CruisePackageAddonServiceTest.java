package com.casms.cruisepackage.service;

import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts.ResourceType;
import com.casms.cruisepackage.entity.CruisePackageAddonOffer;
import com.casms.cruisepackage.repository.CruisePackageRepository;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruiseWorkHandoffService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CruisePackageAddonServiceTest {
    @Mock CruisePackageRepository repository;
    @Mock EntityManager em;
    @Mock TypedQuery<UUID> existing;
    @Mock JdbcTemplate jdbc;
    @Mock CruiseMainflowService plans;
    @Mock CruiseWorkHandoffService handoffs;
    @Mock CasmsPrincipal actor;
    @InjectMocks CruisePackageAddonService service;

    UUID cruise = UUID.randomUUID();
    UUID ship = UUID.randomUUID();
    UUID activity = UUID.randomUUID();

    @BeforeEach void authenticate() {
        when(actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(true);
        when(actor.hasAuthority("TOUR_PACKAGE_MANAGE")).thenReturn(true);
        lenient().when(actor.getUserId()).thenReturn(UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, List.of()));
    }

    @AfterEach void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test void rejectsDuplicateDraftOrPublishedOfferBeforeInsert() {
        when(handoffs.mayConfigurePrograms(cruise, actor)).thenReturn(true);
        when(jdbc.queryForObject(contains("SELECT ship_id"), eq(UUID.class), eq(cruise))).thenReturn(ship);
        mockExisting("onboardActivityId=:resourceId");
        var input = new CruisePackageAddonService.Input(ResourceType.ACTIVITY, activity,
                BigDecimal.ONE, "VND", List.of(), "Điều kiện");

        var error = assertThrows(BusinessException.class, () -> service.create(cruise, input));
        assertEquals("ADDON_RESOURCE_ALREADY_CONFIGURED", error.getCode());
        var order = inOrder(plans, em);
        order.verify(plans).lockOperational(cruise);
        order.verify(em).createQuery(contains("onboardActivityId=:resourceId"), eq(UUID.class));
        verifyNoInteractions(repository);
    }

    @Test void removesPublishedAddonWhilePreparationIsOpen() {
        UUID id = UUID.randomUUID();
        var offer = new CruisePackageAddonOffer();
        offer.setCruiseId(cruise);
        offer.setPublishedAt(java.time.Instant.now());
        when(handoffs.mayConfigurePrograms(cruise, actor)).thenReturn(true);
        when(repository.find(CruisePackageAddonOffer.class, id, true)).thenReturn(offer);

        service.remove(cruise, id, 0L);

        verify(em).remove(offer);
        verify(repository).flush();
    }

    @Test void rejectsRemovalAfterPreparationClosed() {
        var error = assertThrows(BusinessException.class,
                () -> service.remove(cruise, UUID.randomUUID(), 0L));
        assertEquals("ASM_PREPARATION_CLOSED", error.getCode());
        verifyNoInteractions(repository, em);
    }

    @Test void rejectsPublishingLegacyDuplicateDraft() {
        UUID draftId = UUID.randomUUID();
        var draft = new CruisePackageAddonOffer();
        draft.setCruiseId(cruise);
        draft.setShipId(ship);
        draft.setOnboardActivityId(activity);
        draft.setCurrencyCode("VND");
        when(repository.find(CruisePackageAddonOffer.class, draftId, true)).thenReturn(draft);
        when(jdbc.queryForObject(contains("SELECT ship_id"), eq(UUID.class), eq(cruise))).thenReturn(ship);
        mockExisting("publishedAt is not null");
        doReturn(existing).when(existing).setParameter("currentOffer", draftId);

        var error = assertThrows(BusinessException.class, () -> service.publish(cruise, draftId, 0L));
        assertEquals("ADDON_RESOURCE_ALREADY_CONFIGURED", error.getCode());
        assertNull(draft.getPublishedAt());
        verify(repository, never()).flush();
    }

    private void mockExisting(String filter) {
        when(em.createQuery(contains(filter), eq(UUID.class))).thenReturn(existing);
        doReturn(existing).when(existing).setParameter("cruiseId", cruise);
        doReturn(existing).when(existing).setParameter("shipId", ship);
        doReturn(existing).when(existing).setParameter("resourceId", activity);
        when(existing.setMaxResults(1)).thenReturn(existing);
        when(existing.getResultList()).thenReturn(List.of(UUID.randomUUID()));
    }
}
