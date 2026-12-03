package com.casms.cruisepackage.service;

import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.service.ActivityService;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts.*;
import com.casms.cruisepackage.entity.CruisePackageBenefit;
import com.casms.cruisepackage.entity.CruisePackageTemplateVersion;
import com.casms.cruisepackage.entity.DepartureCruisePackage;
import com.casms.cruisepackage.entity.DepartureCruisePackageBenefit;
import com.casms.cruisepackage.repository.CruisePackageRepository;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.ship.enums.CabinType;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruiseServiceLocationService;
import com.casms.ship.service.CruiseWorkHandoffService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CruisePackageProgramTest {
    @Mock private JdbcTemplate jdbc;
    @Mock private CruisePackageRepository repository;
    @Mock private CruiseMainflowService plans;
    @Mock private CruiseWorkHandoffService handoffs;
    @Mock private CruisePackageProgramPresence presence;
    @Mock private PackageCoverageService packageCoverage;
    @Mock private CruisePackageCabinMappingService cabinMappings;
    @Mock private CruiseServiceLocationService serviceLocations;
    @Mock private ServiceScheduleManagementService schedules;
    @Mock private ActivityService activities;
    @Mock private CasmsPrincipal actor;
    @Spy @InjectMocks private CruisePackageService service;

    private final UUID cruiseId = UUID.randomUUID();
    private final UUID shipId = UUID.randomUUID();

    @BeforeEach
    void authenticate() {
        when(actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(true);
        when(actor.getUserId()).thenReturn(UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null,
                        List.of(new SimpleGrantedAuthority("TOUR_PACKAGE_MANAGE"))));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void showsEachMissingSourceOnceWithAllPackageNames() {
        stubRead();
        UUID wifi = UUID.randomUUID();
        UUID bingo = UUID.randomUUID();
        when(presence.missing(cruiseId, false)).thenReturn(List.of(
                missing(ResourceType.SERVICE, wifi, "Wi-Fi", false, "Standard"),
                missing(ResourceType.SERVICE, wifi, "Wi-Fi", false, "Premium"),
                missing(ResourceType.ACTIVITY, bingo, "Bingo", true, "Premium")));

        var check = service.programCheck(cruiseId);

        assertEquals(5L, check.cruiseRevision());
        assertTrue(check.canUpdate());
        assertEquals(2, check.items().size());
        var item = check.items().getFirst();
        assertEquals(wifi, item.resourceId());
        assertFalse(item.requiresSchedule());
        assertEquals(List.of("Standard", "Premium"), item.targets().stream().map(ProgramTarget::offerName).toList());
    }

    @Test
    void returnsEmptyWhenEverythingIsPresent() {
        stubRead();
        assertEquals(List.of(), service.programCheck(cruiseId).items());
    }

    @Test
    void missingShoreToursRejectsApplicationBeforeWriting() {
        stubEditable();
        var template = new CruisePackageTemplateVersion();
        template.setId(UUID.randomUUID());
        template.setStatus("PUBLISHED");
        template.setName("Luxury");
        template.setLogicalCategories(List.of("Premium"));
        UUID categoryId = UUID.randomUUID();
        when(repository.find(CruisePackageTemplateVersion.class, template.getId(), false)).thenReturn(template);
        when(cabinMappings.requireCategory(categoryId, template.getId())).thenReturn(
                new CruisePackageCabinMappingService.Category(categoryId, template.getId(), "Premium",
                        template.getName(), shipId, CabinType.INTERIOR));
        when(jdbc.queryForList(contains("SELECT ship_id"), eq(cruiseId))).thenReturn(List.of(Map.of("ship_id", shipId)));
        var missingTour = new CruisePackageProgramPresence.ShoreTour(UUID.randomUUID(), "Đảo Cát Bà");
        when(presence.missingShoreTours(cruiseId, template.getId())).thenReturn(List.of(missingTour));
        var input = new OfferInput(template.getId(), "Premium", categoryId, CabinType.INTERIOR,
                Instant.parse("2031-04-01T00:00:00Z"), Instant.parse("2031-04-02T00:00:00Z"));

        var error = assertThrows(BusinessException.class, () -> service.createOffer(cruiseId, input));

        assertEquals("FARE_PACKAGE_SHORE_TOURS_MISSING", error.getCode());
        assertEquals(List.of(missingTour), error.getDetails().get("missingTours"));
        verify(repository, never()).insert(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void appliesPackageWithNoShoreToursOrAllPresent(boolean hasShoreTour) {
        stubEditable();
        var template = new CruisePackageTemplateVersion();
        template.setId(UUID.randomUUID());
        template.setStatus("PUBLISHED");
        template.setName("Premium");
        template.setTemplateId(UUID.randomUUID());
        template.setSourceShipId(shipId);
        template.setLogicalCategories(List.of("Premium"));
        UUID categoryId = UUID.randomUUID();
        when(repository.find(CruisePackageTemplateVersion.class, template.getId(), false)).thenReturn(template);
        when(cabinMappings.requireCategory(categoryId, template.getId())).thenReturn(
                new CruisePackageCabinMappingService.Category(categoryId, template.getId(), "Premium",
                        template.getName(), shipId, CabinType.INTERIOR));
        when(cabinMappings.structuralCabinTypes(shipId)).thenReturn(List.of(new ShipCabinType(CabinType.INTERIOR, 1)));
        when(jdbc.queryForList(contains("SELECT ship_id"), eq(cruiseId))).thenReturn(List.of(Map.of("ship_id", shipId)));
        when(jdbc.queryForMap(contains("booking_opens_at"), eq(cruiseId))).thenReturn(Map.of(
                "booking_opens_at", Instant.parse("2031-03-01T00:00:00Z"),
                "booking_closes_at", Instant.parse("2031-04-03T00:00:00Z")));
        when(jdbc.queryForObject(contains("SELECT sale_currency"), eq(String.class), eq(cruiseId))).thenReturn("VND");
        when(jdbc.queryForObject(contains("SELECT ship_name"), eq(String.class), eq(shipId))).thenReturn("CenLaVi");
        when(jdbc.queryForObject(contains("v.template_id=?"), eq(Boolean.class), eq(cruiseId),
                eq(template.getTemplateId()), isNull())).thenReturn(false);
        doReturn(new Eligibility(false, List.of())).when(service).eligibility(any(DepartureCruisePackage.class));
        if (hasShoreTour) {
            var benefit = new CruisePackageBenefit();
            benefit.setId(UUID.randomUUID());
            benefit.setTemplateVersionId(template.getId());
            benefit.setInclusion("INCLUDED");
            benefit.setShoreExcursionId(UUID.randomUUID());
            UUID occurrenceId = UUID.randomUUID();
            when(repository.benefits(template.getId())).thenReturn(List.of(benefit));
            when(repository.find(CruisePackageBenefit.class, benefit.getId(), false)).thenReturn(benefit);
            when(jdbc.queryForList(contains("FOR SHARE OF e,s"), eq(UUID.class), eq(cruiseId),
                    eq(benefit.getShoreExcursionId()))).thenReturn(List.of(occurrenceId));
            when(jdbc.queryForObject(contains("SELECT EXISTS"), eq(Boolean.class), eq(occurrenceId))).thenReturn(true);
            when(jdbc.queryForObject(contains("SELECT EXISTS"), eq(Boolean.class), eq(occurrenceId), eq(cruiseId))).thenReturn(true);
            when(jdbc.queryForObject(contains("e.source_excursion_id"), eq(Boolean.class), eq(cruiseId),
                    eq(benefit.getShoreExcursionId()), eq(occurrenceId))).thenReturn(true);
            when(jdbc.queryForObject(contains("SELECT excursion_name"), eq(String.class), eq(benefit.getShoreExcursionId())))
                    .thenReturn("Hang Sửng Sốt");
        }
        var input = new OfferInput(template.getId(), "Premium", categoryId, CabinType.INTERIOR,
                Instant.parse("2031-04-01T00:00:00Z"), Instant.parse("2031-04-02T00:00:00Z"));

        var result = service.createOffer(cruiseId, input);

        assertEquals(template.getId(), result.offer().getTemplateVersionId());
        verify(repository).insert(isA(DepartureCruisePackage.class));
        verify(repository, times(hasShoreTour ? 1 : 0)).insert(isA(DepartureCruisePackageBenefit.class));
    }

    @Test
    void supplementsActivityAndUnscheduledServiceInOneUpdate() {
        stubEditable();
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_READ")).thenReturn(true);
        var activity = group(ResourceType.ACTIVITY, true);
        var wifi = group(ResourceType.SERVICE, false);
        var finishedCheck = new ProgramCheck(6L, true, List.of());
        doReturn(new ProgramCheck(5L, true, List.of(activity, wifi)), finishedCheck).when(service).programCheck(cruiseId);
        UUID activityOccurrenceId = UUID.randomUUID();
        var scheduled = new OnboardActivity();
        scheduled.setOnboardActivityId(activityOccurrenceId);
        when(activities.scheduleCatalog(eq(cruiseId), any())).thenReturn(scheduled);
        stubBinding(activity, activityOccurrenceId);
        stubBinding(wifi, wifi.resourceId());
        UUID deckId = UUID.randomUUID();

        var updated = service.programUpdate(cruiseId, new ProgramUpdate(5L, List.of(
                item(activity, schedule(), null, null),
                item(wifi, null, deckId, " Lắp ở sảnh "))));

        assertEquals(finishedCheck, updated);
        verify(activities).scheduleCatalog(eq(cruiseId), any());
        verify(serviceLocations).propose(cruiseId, wifi.resourceId(), deckId, "Lắp ở sảnh", actor);
        verify(packageCoverage).registerProgramSupplements(eq(cruiseId), eq(List.of(wifi.resourceId())), any(UUID.class));
        verify(repository, times(2)).insert(isA(DepartureCruisePackageBenefit.class));
        verify(jdbc).update(contains("SET revision=revision+1"), eq(cruiseId));
    }

    @Test
    void stagesWindowWithServicePlacementProposalInOneUpdate() {
        stubEditable();
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_READ")).thenReturn(true);
        var massage = group(ResourceType.SERVICE, true);
        doReturn(new ProgramCheck(5L, true, List.of(massage)), new ProgramCheck(6L, true, List.of()))
                .when(service).programCheck(cruiseId);
        stubBinding(massage, massage.resourceId());
        UUID deck = UUID.randomUUID();
        var target = massage.targets().getFirst();
        var window = new ProgramServiceSchedule(Instant.parse("2031-04-01T00:00:00Z"),
                Instant.parse("2031-04-01T01:00:00Z"), "Spa", 10, 2, null);
        var update = new ProgramUpdateItem(massage.resourceType(), massage.resourceId(),
                List.of(new ProgramTargetRevision(target.offerId(), target.offerRevision(), target.benefitId())),
                null, window, deck, "Dùng khu spa");

        service.programUpdate(cruiseId, new ProgramUpdate(5L, List.of(update)));

        var order = inOrder(serviceLocations, schedules);
        order.verify(serviceLocations).propose(cruiseId, massage.resourceId(), deck, "Dùng khu spa", actor);
        order.verify(schedules).create(massage.resourceId(), cruiseId, null, null, window.startsAt(), window.endsAt(),
                "Spa", 10, 2, true);
    }

    @Test
    void reportsMissingFieldBeforeApplyingAnyOfTheBatch() {
        stubEditable();
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        when(actor.hasAuthority("CRUISE_READ")).thenReturn(true);
        var activity = group(ResourceType.ACTIVITY, true);
        var massage = group(ResourceType.SERVICE, true);
        doReturn(new ProgramCheck(5L, true, List.of(activity, massage))).when(service).programCheck(cruiseId);

        var error = assertThrows(BusinessException.class, () -> service.programUpdate(cruiseId, new ProgramUpdate(5L,
                List.of(item(activity, schedule(), null, null), item(massage, null, UUID.randomUUID(), "Bố trí")))));

        assertEquals("FARE_PROGRAM_ACTION_INVALID", error.getCode());
        assertEquals("serviceSchedule", error.getDetails().get("field"));
        assertEquals(massage.resourceId(), error.getDetails().get("resourceId"));
        verifyNoInteractions(activities, serviceLocations, repository);
    }

    @Test
    void resubmissionWithOldCruiseRevisionDoesNotCreateDuplicates() {
        stubEditable();
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
        doReturn(new ProgramCheck(6L, true, List.of())).when(service).programCheck(cruiseId);
        var activity = group(ResourceType.ACTIVITY, true);

        var error = assertThrows(BusinessException.class, () -> service.programUpdate(cruiseId,
                new ProgramUpdate(5L, List.of(item(activity, schedule(), null, null)))));

        assertEquals("STALE_REVISION", error.getCode());
        verifyNoInteractions(activities, serviceLocations, repository);
    }

    private void stubRead() {
        when(jdbc.queryForList(contains("SELECT ship_id"), eq(cruiseId))).thenReturn(List.of(Map.of("revision", 5L)));
        when(handoffs.mayReadPrograms(cruiseId, actor)).thenReturn(true);
        doReturn(new CruisePackageContext(cruiseId, shipId, "DRAFT", true, true, false,
                true, null, null, null, null, "VND")).when(service).context(cruiseId);
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
    }

    private void stubEditable() {
        when(jdbc.queryForObject(contains("status IN"), eq(Boolean.class), eq(cruiseId))).thenReturn(true);
        when(handoffs.mayConfigurePrograms(cruiseId, actor)).thenReturn(true);
    }

    @Test
    void retiresPublishedPackageWithoutDeletingItsChildrenWhenNotInUse() {
        stubEditable();
        UUID id = UUID.randomUUID();
        var offer = new DepartureCruisePackage();
        offer.setCruiseId(cruiseId);
        offer.setStatus("PUBLISHED");
        offer.setSaleRequested(true);
        when(repository.find(DepartureCruisePackage.class, id, true)).thenReturn(offer);
        when(jdbc.queryForObject(contains("BookingFareSnapshot"), eq(Boolean.class), eq(id), eq(id), eq(id)))
                .thenReturn(false);

        service.removeOffer(cruiseId, id, 0L);

        assertEquals("RETIRED", offer.getStatus());
        assertFalse(offer.isSaleEnabled());
        assertFalse(offer.isSaleRequested());
        verify(repository).flush();
        verify(repository, never()).insert(any());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void refusesAnotherVersionOfAnAlreadyAppliedTemplate() {
        stubEditable();
        var version = new CruisePackageTemplateVersion();
        version.setId(UUID.randomUUID());
        version.setTemplateId(UUID.randomUUID());
        version.setName("Premium");
        version.setStatus("PUBLISHED");
        version.setSourceShipId(shipId);
        version.setLogicalCategories(List.of("Premium"));
        UUID categoryId = UUID.randomUUID();
        when(repository.find(CruisePackageTemplateVersion.class, version.getId(), false)).thenReturn(version);
        when(cabinMappings.requireCategory(categoryId, version.getId())).thenReturn(
                new CruisePackageCabinMappingService.Category(categoryId, version.getId(), "Premium",
                        version.getName(), shipId, CabinType.INTERIOR));
        when(jdbc.queryForList(contains("SELECT ship_id"), eq(cruiseId))).thenReturn(List.of(Map.of("ship_id", shipId)));
        when(jdbc.queryForObject(contains("v.template_id=?"), eq(Boolean.class), eq(cruiseId),
                eq(version.getTemplateId()), isNull())).thenReturn(true);
        var input = new OfferInput(version.getId(), "Premium", categoryId, CabinType.INTERIOR,
                Instant.parse("2031-04-01T00:00:00Z"), Instant.parse("2031-04-02T00:00:00Z"));

        var error = assertThrows(BusinessException.class, () -> service.createOffer(cruiseId, input));

        assertEquals("FARE_TEMPLATE_ALREADY_APPLIED", error.getCode());
        verify(repository, never()).insert(any());
        verifyNoInteractions(presence);
    }

    @Test
    void rejectsRemovalWhilePackageIsReferencedByBookingOrPlanSelection() {
        stubEditable();
        UUID id = UUID.randomUUID();
        var offer = new DepartureCruisePackage();
        offer.setCruiseId(cruiseId);
        offer.setStatus("PUBLISHED");
        when(repository.find(DepartureCruisePackage.class, id, true)).thenReturn(offer);
        when(jdbc.queryForObject(contains("CruisePlanPackageSelectionItem"), eq(Boolean.class), eq(id), eq(id), eq(id)))
                .thenReturn(true);

        var error = assertThrows(BusinessException.class, () -> service.removeOffer(cruiseId, id, 0L));

        assertEquals("FARE_OFFER_IN_USE", error.getCode());
        assertEquals("PUBLISHED", offer.getStatus());
        verify(repository, never()).flush();
    }

    private void stubBinding(ProgramItem item, UUID occurrenceId) {
        var target = item.targets().getFirst();
        var benefit = new CruisePackageBenefit();
        var offer = new DepartureCruisePackage();
        offer.setId(target.offerId());
        offer.setStatus("DRAFT");
        offer.setCruiseId(cruiseId);
        offer.setTemplateVersionId(UUID.randomUUID());
        benefit.setId(target.benefitId());
        benefit.setTemplateVersionId(offer.getTemplateVersionId());
        if (item.resourceType() == ResourceType.ACTIVITY) {
            benefit.setOnboardActivityId(item.resourceId());
            when(jdbc.queryForObject(contains("OnboardActivity"), eq(Boolean.class), eq(occurrenceId), eq(cruiseId)))
                    .thenReturn(true);
        } else {
            benefit.setServiceId(item.resourceId());
        }
        when(jdbc.queryForObject(contains("SELECT EXISTS"), eq(Boolean.class), eq(occurrenceId))).thenReturn(true);
        when(repository.find(DepartureCruisePackage.class, target.offerId(), true)).thenReturn(offer);
        when(repository.find(CruisePackageBenefit.class, target.benefitId(), false)).thenReturn(benefit);
        when(repository.benefits(offer.getTemplateVersionId())).thenReturn(List.of(benefit));
    }

    private CruisePackageProgramPresence.MissingBenefit missing(ResourceType type, UUID id,
            String name, boolean scheduled, String offerName) {
        return new CruisePackageProgramPresence.MissingBenefit(type, id, name, scheduled,
                UUID.randomUUID(), 2L, offerName, UUID.randomUUID());
    }

    private ProgramItem group(ResourceType type, boolean scheduled) {
        return new ProgramItem(type, UUID.randomUUID(), "Nguồn", scheduled,
                List.of(new ProgramTarget(UUID.randomUUID(), 2L, UUID.randomUUID(), "Premium")));
    }

    private ProgramUpdateItem item(ProgramItem group, ProgramActivitySchedule schedule, UUID deckId, String note) {
        var targets = group.targets().stream().map(target -> new ProgramTargetRevision(target.offerId(),
                target.offerRevision(), target.benefitId())).toList();
        return new ProgramUpdateItem(group.resourceType(), group.resourceId(), targets, schedule, null, deckId, note);
    }

    private ProgramActivitySchedule schedule() {
        return new ProgramActivitySchedule(Instant.parse("2031-04-01T00:00:00Z"), Instant.parse("2031-04-01T01:00:00Z"),
                "Phòng sinh hoạt", null, null, 10, null, 1, null);
    }
}
