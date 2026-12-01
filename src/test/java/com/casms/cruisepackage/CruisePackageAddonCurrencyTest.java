package com.casms.cruisepackage;

import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts;
import com.casms.cruisepackage.entity.CruisePackageAddonOffer;
import com.casms.cruisepackage.repository.CruisePackageRepository;
import com.casms.cruisepackage.service.CruisePackageAddonService;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseMainflowService;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CruisePackageAddonCurrencyTest {
    private final CruisePackageRepository repository = mock(CruisePackageRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CruiseMainflowService plans = mock(CruiseMainflowService.class);
    private final CruisePackageAddonService service = new CruisePackageAddonService(repository, mock(EntityManager.class), jdbc, plans);
    private final UUID cruise = UUID.randomUUID(), ship = UUID.randomUUID(), resource = UUID.randomUUID();
    private final Instant start = Instant.parse("2029-07-01T00:00:00Z"), end = start.plusSeconds(3600);

    @BeforeEach void actor() {
        var principal = mock(CasmsPrincipal.class);
        when(principal.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(true);
        when(principal.hasAuthority("TOUR_PACKAGE_MANAGE")).thenReturn(true);
        when(principal.getUserId()).thenReturn(UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private CruisePackageAddonService.Input input(String currency) {
        return new CruisePackageAddonService.Input(CruisePackageContracts.ResourceType.ACTIVITY, resource,
                new BigDecimal("999999999999999.1234"), currency,
                List.of(new CruisePackageAddonService.Window(CruisePackageAddonService.Stage.BOOKING, start, end, end)), "Điều kiện QA");
    }
    @Test void createsVndWithoutConvertingOrRoundingAmount() {
        when(jdbc.queryForObject(anyString(), eq(UUID.class), eq(cruise))).thenReturn(ship);
        when(jdbc.queryForList(anyString(), eq(resource), eq(cruise)))
                .thenReturn(List.of(Map.of("name", "Hoạt động QA", "cutoff_limit", Timestamp.from(end))));
        when(jdbc.queryForMap(anyString(), eq(cruise))).thenReturn(Map.of(
                "departure_datetime", Timestamp.from(end.plusSeconds(3600)), "return_datetime", Timestamp.from(end.plusSeconds(7200)),
                "booking_opens_at", Timestamp.from(start), "booking_closes_at", Timestamp.from(end)));
        var saved = service.create(cruise, input("VND"));
        assertEquals("VND", saved.getCurrencyCode());
        assertEquals(new BigDecimal("999999999999999.1234"), saved.getAmount());
        assertEquals("PERSON", saved.getPricingUnit());
        verify(repository).insert(saved);
    }
    @Test void rejectsUsdAndOldClientsWithoutCurrencyBeforeWriting() {
        for (String currency : new String[]{"USD", null, "EUR"}) {
            assertEquals("ADDON_CURRENCY_INVALID", assertThrows(BusinessException.class, () -> service.create(cruise, input(currency))).getCode());
        }
        verifyNoInteractions(repository, jdbc, plans);
    }
    @Test void configurationAdvertisesVndEvenWhenShipIsMissing() {
        when(jdbc.queryForList(anyString(), eq(cruise))).thenReturn(List.of(Map.of("status", "DRAFT")));
        var config = service.configuration(cruise);
        assertEquals("VND", config.currencyCode());
        assertFalse(config.canCreate());
    }
    @Test void httpInputRequiresExplicitVndCurrency() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(input("VND")).isEmpty());
            for (String currency : new String[]{"USD", null, "EUR"}) {
                assertTrue(validator.validate(input(currency)).stream().anyMatch(v -> v.getPropertyPath().toString().equals("currencyCode")));
            }
        }
    }
    @Test void legacyUsdDraftCannotBeNewlyPublishedOrRelabeled() {
        var offer = new CruisePackageAddonOffer();
        UUID id = UUID.randomUUID();
        offer.setId(id); offer.setCruiseId(cruise); offer.setCurrencyCode("USD"); offer.setAmount(new BigDecimal("12.50"));
        when(repository.find(CruisePackageAddonOffer.class, id, true)).thenReturn(offer);
        assertEquals("ADDON_CURRENCY_INVALID", assertThrows(BusinessException.class, () -> service.publish(cruise, id, offer.getRevision())).getCode());
        assertNull(offer.getPublishedAt());
        assertEquals("USD", offer.getCurrencyCode());
        assertEquals(new BigDecimal("12.50"), offer.getAmount());
        verify(repository, never()).flush();
    }
}
