package com.casms.cruisepackage.service;

import com.casms.activity.controller.ActivityController.ActivityScheduleRequest;
import com.casms.activity.service.ActivityService;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackageContracts.*;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.cruisepackage.entity.*;
import com.casms.cruisepackage.repository.CruisePackageRepository;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.ship.enums.CabinType;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruiseService;
import com.casms.ship.service.CruiseServiceLocationService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.ItineraryProgramPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.stream.Collectors;

@Service("cruisePackageCommercialService") @RequiredArgsConstructor @Transactional(readOnly=true)
public class CruisePackageService {
    private final CruisePackageRepository repository;
    private final JdbcTemplate jdbc;
    private final CruiseMainflowService plans;
    private final CruisePackageBenefitUsagePolicy benefitUsage;
    private final CruisePackageCabinMappingService cabinMappings;
    private final ObjectProvider<CruiseService> cruiseServices;
    private final ActivityService activities;
    private final CruiseServiceLocationService serviceLocations;
    private final CruiseWorkHandoffService handoffs;
    private final ServiceScheduleManagementService schedules;
    private final ItineraryProgramPolicy programPolicy;
    private final CruisePackageProgramPresence programPresence;
    private final PackageCoverageService packageCoverage;

    public List<CruisePackageTemplate> templates() { requireRead(); return repository.templates(); }
    public List<VersionView> versions(UUID templateId) {
        requireRead(); require(CruisePackageTemplate.class,templateId,false);
        return repository.versions(templateId).stream().map(this::versionView).toList();
    }
    public List<OfferView> offers(UUID cruiseId) {
        requireRead(); cruise(cruiseId);
        return repository.offers(cruiseId).stream().map(this::offerView).toList();
    }

    @Transactional(readOnly = true)
    public ProgramCheck programCheck(UUID cruiseId) {
        maker();
        Map<String, Object> departure = cruise(cruiseId);
        if (!handoffs.mayReadPrograms(cruiseId, currentPrincipal())) {
            throw new AccessDeniedException("Bạn chưa có quyền xem chương trình của chuyến này.");
        }
        boolean canUpdate = context(cruiseId).canConfigure()
                && handoffs.mayConfigurePrograms(cruiseId, currentPrincipal());
        return new ProgramCheck(((Number) departure.get("revision")).longValue(), canUpdate,
                programItems(cruiseId));
    }

    @Transactional
    public ProgramCheck programUpdate(UUID cruiseId, ProgramUpdate input) {
        UUID actorId = maker();
        lockEditableCruise(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, currentPrincipal())) {
            throw new AccessDeniedException("Bạn chưa có quyền chỉnh sửa chương trình của chuyến này.");
        }
        var current = programCheck(cruiseId);
        revision(current.cruiseRevision(), input.expectedCruiseRevision());
        if (!current.canUpdate()) {
            throw programConflict("FARE_PROGRAM_NOT_EDITABLE", "Chương trình chuyến chưa thể cập nhật.");
        }

        Map<ProgramResource, ProgramItem> items = new HashMap<>();
        for (var item : current.items()) {
            items.put(new ProgramResource(item.resourceType(), item.resourceId()), item);
        }
        Set<ProgramResource> selected = new HashSet<>();
        for (var change : input.items()) {
            var resource = new ProgramResource(change.resourceType(), change.resourceId());
            var item = items.get(resource);
            if (item == null || !selected.add(resource) || !matchesTargets(item, change.targets())) {
                throw programItemError(HttpStatus.CONFLICT, "FARE_PROGRAM_STALE",
                        "Quyền lợi hoặc phiên bản gói đã thay đổi. Kiểm tra lại chương trình.",
                        resource, item == null ? null : item.resourceName(), "targets", Map.of());
            }
            validateProgramChange(item, change);
        }
        for (var change : input.items()) {
            var resource = new ProgramResource(change.resourceType(), change.resourceId());
            applyProgramChange(cruiseId, resource, items.get(resource).resourceName(), change);
        }
        var serviceIds = input.items().stream().filter(item -> item.resourceType() == ResourceType.SERVICE)
                .map(ProgramUpdateItem::resourceId).toList();
        if (!serviceIds.isEmpty()) {
            packageCoverage.registerProgramSupplements(cruiseId, serviceIds, actorId);
        }
        repository.flush();
        jdbc.update("UPDATE \"Cruise\" SET revision=revision+1 WHERE cruise_id=?", cruiseId);
        return programCheck(cruiseId);
    }

    private boolean matchesTargets(ProgramItem item, List<ProgramTargetRevision> requested) {
        var expected = item.targets().stream()
                .map(target -> new ProgramTargetRevision(target.offerId(), target.offerRevision(), target.benefitId()))
                .collect(Collectors.toSet());
        return requested.size() == expected.size() && new HashSet<>(requested).equals(expected);
    }

    private void validateProgramChange(ProgramItem item, ProgramUpdateItem change) {
        if (item.resourceType() == ResourceType.ACTIVITY) {
            requireProgramField(change.activitySchedule() != null, item, "activitySchedule",
                    "Nhập lịch tổ chức hoạt động.");
            requireProgramField(change.serviceDeckId() == null && change.serviceLocationNote() == null
                    && change.serviceSchedule() == null, item, "activitySchedule", "Chỉ nhập thông tin tổ chức hoạt động.");
            return;
        }
        if (!currentPrincipal().hasAuthority("CRUISE_READ")) {
            throw new AccessDeniedException("Bạn chưa có quyền đề nghị bố trí dịch vụ của chuyến này.");
        }
        requireProgramField(change.activitySchedule() == null, item, "activitySchedule", "Chỉ nhập thông tin phục vụ dịch vụ.");
        requireProgramField(change.serviceDeckId() != null, item, "serviceDeckId", "Chọn boong phục vụ.");
        requireProgramField(change.serviceLocationNote() != null && !change.serviceLocationNote().isBlank(),
                item, "serviceLocationNote", "Nhập lý do đề nghị bố trí dịch vụ.");
        requireProgramField(item.requiresSchedule() == (change.serviceSchedule() != null), item, "serviceSchedule",
                item.requiresSchedule() ? "Nhập lịch phục vụ dịch vụ." : "Dịch vụ này không yêu cầu lịch phục vụ.");
    }

    private void requireProgramField(boolean valid, ProgramItem item, String field, String message) {
        if (!valid) {
            throw programItemError(HttpStatus.UNPROCESSABLE_ENTITY, "FARE_PROGRAM_ACTION_INVALID", message,
                    new ProgramResource(item.resourceType(), item.resourceId()), item.resourceName(), field, Map.of());
        }
    }

    private void applyProgramChange(UUID cruiseId, ProgramResource resource, String name, ProgramUpdateItem change) {
        boolean service = resource.type() == ResourceType.SERVICE;
        String field = service ? "serviceDeckId" : "activitySchedule";
        try {
            UUID occurrenceId = change.resourceId();
            if (service) {
                serviceLocations.propose(cruiseId, change.resourceId(), change.serviceDeckId(),
                        change.serviceLocationNote().strip(), currentPrincipal());
                if (change.serviceSchedule() != null) {
                    field = "serviceSchedule";
                    var window = change.serviceSchedule();
                    schedules.create(change.resourceId(), cruiseId, null, window.supplierId(), window.startsAt(),
                            window.endsAt(), window.location(), window.capacity(), window.requiredStaffCount(), true);
                }
            } else {
                occurrenceId = createProgramActivity(cruiseId, change.resourceId(), change.activitySchedule());
            }
            repository.flush();
            field = "targets";
            for (var target : change.targets()) {
                var packageOffer = offer(cruiseId, target.offerId(), true);
                if ("DRAFT".equals(packageOffer.getStatus()) && !hasProgramBinding(target, occurrenceId)) {
                    bindBenefitOccurrence(cruiseId, packageOffer, target.benefitId(), occurrenceId, service);
                }
            }
        } catch (BusinessException error) {
            throw programItemError(error.getStatus(), error.getCode(), error.getMessage(), resource, name, field, error.getDetails());
        } catch (IllegalArgumentException | IllegalStateException error) {
            throw programItemError(HttpStatus.UNPROCESSABLE_ENTITY, "FARE_PROGRAM_ACTION_INVALID",
                    error.getMessage(), resource, name, field, Map.of());
        }
    }

    private boolean hasProgramBinding(ProgramTargetRevision target, UUID occurrenceId) {
        return repository.bindings(target.offerId()).stream().anyMatch(binding -> binding.getBenefitId().equals(target.benefitId())
                && (occurrenceId.equals(binding.getOnboardActivityId()) || occurrenceId.equals(binding.getServiceId())));
    }

    private BusinessException programItemError(HttpStatus status, String code, String message,
            ProgramResource resource, String name, String field, Map<String, Object> extra) {
        Map<String, Object> details = new LinkedHashMap<>();
        if (extra != null) details.putAll(extra);
        details.put("resourceType", resource.type());
        details.put("resourceId", resource.id());
        if (name != null) details.put("resourceName", name);
        details.put("field", field);
        return new BusinessException(status, code, message, details);
    }

    private UUID createProgramActivity(UUID cruiseId, UUID resourceId, ProgramActivitySchedule schedule) {
        UUID deckId = schedule.deckId();
        if (schedule.areaId() != null) {
            UUID areaDeckId = programPolicy.prepareActivityArea(schedule.areaId(), cruiseId);
            if (deckId != null && !deckId.equals(areaDeckId)) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_DECK_MISMATCH",
                        "Khu vực hoạt động phải thuộc boong đã chọn.");
            }
            deckId = areaDeckId;
        }
        var activity = activities.scheduleCatalog(cruiseId, new ActivityScheduleRequest(resourceId,
                schedule.startTime(), schedule.endTime(), schedule.location(), deckId, schedule.cabinId(),
                schedule.capacity(), schedule.meetingPoint(), schedule.requiredStaffCount()));
        activity.setAreaObjectId(schedule.areaId());
        return activity.getOnboardActivityId();
    }

    private BusinessException programConflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }

    private record ProgramResource(ResourceType type, UUID id) {}

    private List<ProgramItem> programItems(UUID cruiseId) {
        return programPresence.missing(cruiseId, false).stream().collect(Collectors.groupingBy(
                row -> new ProgramResource(row.resourceType(), row.resourceId()), LinkedHashMap::new, Collectors.toList()))
                .values().stream().map(rows -> {
                    var first = rows.getFirst();
                    var targets = rows.stream().map(row -> new ProgramTarget(row.offerId(), row.offerRevision(),
                            row.benefitId(), row.offerName())).toList();
                    return new ProgramItem(first.resourceType(), first.resourceId(), first.resourceName(),
                            first.requiresSchedule(), targets);
                }).toList();
    }

    public CruisePackageContext context(UUID cruiseId) {
        requireRead();
        var cruiseData=cruise(cruiseId);
        UUID shipId=(UUID)cruiseData.get("ship_id");
        var rows=jdbc.queryForList("SELECT status FROM \"CruisePlanReview\" WHERE cruise_id=?",cruiseId);
        String status=rows.isEmpty()?"DRAFT":(String)rows.getFirst().get("status");
        boolean planning=Boolean.TRUE.equals(jdbc.queryForObject("SELECT status IN ('DRAFT','PUBLISHED') FROM \"Cruise\" WHERE cruise_id=?",Boolean.class,cruiseId));
        boolean maker=hasActor(Role.ACTIVITY_SERVICE_MANAGER,"TOUR_PACKAGE_MANAGE");
        boolean unified = plans.usesUnifiedPackages(cruiseId);
        boolean editable = !unified || Set.of("DRAFT","WITHDRAWN","REVISION_REQUESTED").contains(status);
        Instant dep = instant(cruiseData.get("departure_datetime"));
        Instant ret = instant(cruiseData.get("return_datetime"));
        Instant bOpen = instant(cruiseData.get("booking_opens_at"));
        Instant bClose = instant(cruiseData.get("booking_closes_at"));
        if ((bOpen == null || bClose == null) && dep != null) {
            long rev = ((Number) cruiseData.getOrDefault("revision", 0L)).longValue();
            Instant ref = instant(cruiseData.get("created_at"));
            var defaults = CruiseMainflowService.defaultWindowsForDeparture(rev, dep, ref);
            if (bOpen == null) bOpen = defaults.bookingOpensAt();
            if (bClose == null) bClose = defaults.bookingClosesAt();
        }
        return new CruisePackageContext(cruiseId,shipId,status,
                shipId!=null&&planning&&editable&&maker&&handoffs.mayConfigurePrograms(cruiseId,currentPrincipal()),
                planning&&editable&&maker,planning&&!unified&&hasActor(Role.OPERATIONS_MANAGER,"CRUISE_PRICING_APPROVE"),
                unified, dep, ret, bOpen, bClose, saleCurrency(cruiseId));
    }
    public List<ResourceOption> resources(ResourceType type,UUID cruiseId) {
        requireRead();
        return switch(type) {
            case ACTIVITY -> cruiseId==null
                    ? jdbc.query("SELECT onboard_activity_id,activity_name FROM \"OnboardActivity\" WHERE catalog_entry AND status<>'CANCELLED' AND cruise_id IS NULL ORDER BY activity_name,onboard_activity_id",(r,n)->new ResourceOption(r.getObject(1,UUID.class),r.getString(2)))
                    : jdbc.query("SELECT onboard_activity_id,activity_name FROM \"OnboardActivity\" WHERE cruise_id=? ORDER BY activity_name,onboard_activity_id",(r,n)->new ResourceOption(r.getObject(1,UUID.class),r.getString(2)),cruiseId);
            case EXCURSION -> cruiseId==null
                    ? jdbc.query("SELECT shore_excursion_id,excursion_name FROM \"ShoreExcursion\" WHERE cruise_stop_id IS NULL ORDER BY excursion_name,shore_excursion_id",(r,n)->new ResourceOption(r.getObject(1,UUID.class),r.getString(2)))
                    : jdbc.query("SELECT e.shore_excursion_id,e.excursion_name FROM \"ShoreExcursion\" e JOIN \"CruiseStop\" s USING(cruise_stop_id) JOIN \"Itinerary\" i USING(itinerary_id) WHERE i.cruise_id=? ORDER BY e.excursion_name,e.shore_excursion_id",(r,n)->new ResourceOption(r.getObject(1,UUID.class),r.getString(2)),cruiseId);
            case SERVICE -> cruiseId == null
                    ? jdbc.query("SELECT service_id,service_name,unit_code FROM \"Service\" ORDER BY service_name,service_id",
                            (r,n)->new ResourceOption(r.getObject(1,UUID.class),r.getString(2),r.getString(3)))
                    : jdbc.query("""
                            SELECT s.service_id,s.service_name,s.unit_code FROM "Service" s
                            JOIN "CruiseAvailablePackageService" available USING(service_id)
                            WHERE available.cruise_id=?
                            ORDER BY s.service_name,s.service_id
                            """, (r,n)->new ResourceOption(r.getObject(1,UUID.class),r.getString(2),r.getString(3)), cruiseId);
        };
    }
    public List<String> cabinOptions(UUID cruiseId) {
        requireRead(); currentShip(cruiseId);
        return jdbc.queryForList("SELECT DISTINCT c.cabin_type FROM \"Cabin\" c JOIN \"Cruise\" f USING(ship_id) WHERE f.cruise_id=? AND c.cabin_type IS NOT NULL ORDER BY c.cabin_type",String.class,cruiseId);
    }

    public List<ShipOption> templateShips() {
        return cabinMappings.templateShips(templateAuthor());
    }

    public List<ShipCabinType> templateCabinTypes(UUID shipId) {
        cabinMappings.requireVisibleShip(shipId, templateAuthor());
        return cabinMappings.structuralCabinTypes(shipId);
    }

    public List<PublishedShipTemplate> publishedShipTemplates(UUID shipId) {
        var principal = hasActor(Role.CRUISE_MANAGER,"CRUISE_CREATE") ? currentPrincipal() : templateAuthor();
        cabinMappings.requireVisibleShip(shipId, principal);
        var available = cabinMappings.structuralCabinTypes(shipId).stream().map(ShipCabinType::type).toList();
        return jdbc.query("""
                SELECT v.template_id, v.template_version_id, v.name,
                       array_agg(c.source_cabin_type ORDER BY c.source_cabin_type) AS cabin_types
                FROM "FarePackageTemplateVersion" v
                JOIN "CruisePackageVersionCategory" link USING(template_version_id)
                JOIN "CruisePackageLogicalCategory" c USING(logical_category_id)
                WHERE v.source_ship_id=? AND v.status='PUBLISHED' AND c.source_ship_id=v.source_ship_id
                GROUP BY v.template_version_id, v.template_id, v.name
                ORDER BY v.name, v.template_version_id
                """, (r,n) -> new PublishedShipTemplate(r.getObject("template_id", UUID.class),
                        r.getObject("template_version_id", UUID.class), r.getString("name"),
                        Arrays.stream((String[]) r.getArray("cabin_types").getArray()).map(CabinType::valueOf)
                                .filter(available::contains).toList()), shipId)
                .stream().filter(template -> !template.cabinTypes().isEmpty()).toList();
    }

    @Transactional
    public VersionView createWithVersion(CreateTemplateWithVersion input) {
        var template = createTemplate(new CreateTemplate(input.code()));
        return createVersion(template.getId(), input.version());
    }

    @Transactional
    public CruisePackageTemplate createTemplate(CreateTemplate input) {
        UUID actor=maker();
        var template=new CruisePackageTemplate();
        template.setId(UUID.randomUUID()); template.setCode(input.code().trim());
        template.setCreatedAt(Instant.now()); template.setCreatedBy(actor);
        repository.insert(template); repository.flush(); return template;
    }

    @Transactional
    public VersionView createVersion(UUID templateId, CreateVersion input) {
        var author = templateAuthor();
        var template=require(CruisePackageTemplate.class,templateId,true);
        revision(template.getRevision(),input.expectedTemplateRevision());
        requireSourceCabinTypes(input.sourceShipId(), input.cabinTypes(), author);
        var categories = input.cabinTypes().stream().map(CruisePackageService::cabinTypeName).toList();
        Set<String> references=new HashSet<>();
        for(var benefit:input.benefits()) {
            benefitUsage.validateDraft(benefit.inclusion().name(),benefit.quantityLimit(),benefit.usageUnit(),benefit.requiresReservation(),benefit.usageStartsAt(),benefit.usageEndsAt());
            reference(benefit.resourceType(),benefit.resourceId());
            requireSharedReference(benefit.resourceType(),benefit.resourceId());
            if(!references.add(benefit.resourceType()+":"+benefit.resourceId())) fail("FARE_BENEFIT_DUPLICATE","Quyền lợi bị trùng trong phiên bản.");
            if(benefit.inclusion()==Inclusion.LIMITED_INCLUDED&&benefit.quantityLimit()==null)
                fail("FARE_BENEFIT_LIMIT_REQUIRED","Quyền lợi có giới hạn phải khai báo số lượt.");
        }
        var version=new CruisePackageTemplateVersion();
        version.setId(UUID.randomUUID()); version.setTemplateId(templateId);
        version.setSourceShipId(input.sourceShipId());
        version.setVersionNumber(repository.versions(templateId).stream().mapToInt(CruisePackageTemplateVersion::getVersionNumber).max().orElse(0)+1);
        version.setName(input.name().trim()); version.setDescription(input.description());
        version.setLogicalCategories(categories); version.setStatus("DRAFT"); version.setCreatedAt(Instant.now());
        repository.insert(version);
        repository.flush();
        for (CabinType cabinType : input.cabinTypes())
            cabinMappings.attachSourceCategory(version.getId(), templateId, input.sourceShipId(), cabinType, cabinTypeName(cabinType));
        for(var inputBenefit:input.benefits()) {
            var benefit=new CruisePackageBenefit(); benefit.setId(UUID.randomUUID()); benefit.setTemplateVersionId(version.getId());
            benefit.setInclusion(inputBenefit.inclusion().name()); benefit.setQuantityLimit(inputBenefit.quantityLimit());
            benefit.setEligibility(inputBenefit.eligibility().trim());
            benefit.setUsageUnit(inputBenefit.usageUnit()==null?null:inputBenefit.usageUnit().trim());
            benefit.setUsagePolicy(inputBenefit.usagePolicy());benefit.setServiceUnitCode(inputBenefit.serviceUnitCode());
            benefit.setRequiresReservation(inputBenefit.requiresReservation());benefit.setUsageStartsAt(inputBenefit.usageStartsAt());benefit.setUsageEndsAt(inputBenefit.usageEndsAt());
            switch(inputBenefit.resourceType()) {
                case ACTIVITY -> benefit.setOnboardActivityId(inputBenefit.resourceId());
                case EXCURSION -> benefit.setShoreExcursionId(inputBenefit.resourceId());
                case SERVICE -> benefit.setServiceId(inputBenefit.resourceId());
            }
            repository.insert(benefit);
        }
        repository.increment(template); repository.flush(); return versionView(version);
    }

    @Transactional
    public VersionView publish(UUID versionId, Revision input) {
        var author = templateAuthor();
        UUID actor=author.getUserId();
        var found=require(CruisePackageTemplateVersion.class,versionId,false);
        var template=require(CruisePackageTemplate.class,found.getTemplateId(),true);
        var version=require(CruisePackageTemplateVersion.class,versionId,true);
        revision(version.getRevision(),input.expectedRevision());
        if(!"DRAFT".equals(version.getStatus())) fail("FARE_VERSION_IMMUTABLE","Phiên bản đã phát hành không được sửa hoặc phát hành lại.");
        requireSourceCabinTypes(version.getSourceShipId(), cabinMappings.categories(versionId).stream()
                .map(CruisePackageCabinMappingService.Category::cabinType).toList(), author);
        for(var existing:repository.versions(template.getId())) {
            if("PUBLISHED".equals(existing.getStatus())) {
                if(existing.getVersionNumber()>=version.getVersionNumber()) fail("FARE_VERSION_ORDER_INVALID","Phải phát hành phiên bản mới hơn phiên bản hiện hành.");
                existing.setStatus("SUPERSEDED");
            }
        }
        for(var benefit:repository.benefits(versionId)) {
            reference(resourceType(benefit),resourceId(benefit));
            var blockers=benefitUsage.blockers(benefit);
            if(!blockers.isEmpty())throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"BENEFIT_USAGE_CONFIGURATION_REQUIRED",
                    "Chưa đủ cấu hình sử dụng quyền lợi để phát hành mẫu.",Map.of("blockers",blockers));
        }
        repository.flush(); // Retire the previous publication before the partial unique index sees the new one.
        version.setStatus("PUBLISHED"); version.setPublishedBy(actor); version.setPublishedAt(Instant.now());
        repository.increment(template); repository.flush(); return versionView(version);
    }

    @Transactional
    public OfferView createOffer(UUID cruiseId, OfferInput input) {
        UUID actor=maker(); lockPreparationCruise(cruiseId);
        var version=offerVersion(input); UUID shipId=currentShip(cruiseId);
        requireUniqueTemplate(cruiseId, version.getTemplateId(), null);
        requireShoreTours(cruiseId, version);
        var offer=new DepartureCruisePackage(); offer.setId(UUID.randomUUID()); offer.setCruiseId(cruiseId);
        offer.setShipId(shipId); offer.setCreatedAt(Instant.now()); offer.setCreatedBy(actor);
        offer.setStatus("DRAFT");
        applyOffer(offer,input,version);
        repository.insert(offer);
        repository.flush();
        bindExistingProgram(cruiseId, offer);
        repository.flush();
        return offerView(offer);
    }

    @Transactional
    public OfferView upgradeOffer(UUID cruiseId, UUID offerId, UpgradeOffer input) {
        maker(); lockPreparationCruise(cruiseId);
        var offer=offer(cruiseId,offerId,true); revision(offer.getRevision(),input.expectedRevision());
        // A different product version is an explicit action. Old price approvals remain history only.
        if(offer.getTemplateVersionId().equals(input.offer().templateVersionId()))
            fail("FARE_NEW_VERSION_REQUIRED","Thao tác nâng phiên bản phải chọn phiên bản mẫu khác.");
        var version=offerVersion(input.offer());
        var old=require(CruisePackageTemplateVersion.class,offer.getTemplateVersionId(),false);
        if(!old.getTemplateId().equals(version.getTemplateId())) fail("FARE_TEMPLATE_MISMATCH","Chỉ nâng phiên bản trong cùng mẫu gói vé.");
        requireUniqueTemplate(cruiseId, version.getTemplateId(), offerId);
        requireShoreTours(cruiseId, version);
        offer.setShipId(currentShip(cruiseId)); applyOffer(offer,input.offer(),version);
        offer.setStatus("DRAFT"); offer.setPublishedAt(null); offer.setPublishedBy(null);
        offer.setSaleEnabled(false);
        offer.setCommercialRevision(offer.getCommercialRevision()+1);
        bindExistingProgram(cruiseId, offer);
        repository.flush(); return offerView(offer);
    }

    @Transactional
    public void removeOffer(UUID cruiseId, UUID offerId, long expectedRevision) {
        maker();
        lockPreparationCruise(cruiseId);
        var offer = offer(cruiseId, offerId, true);
        revision(offer.getRevision(), expectedRevision);
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "BookingFareSnapshot" WHERE offer_id=?
                    UNION ALL SELECT 1 FROM "BookingPassenger" WHERE fare_offer_id=?
                    UNION ALL SELECT 1 FROM "CruisePlanPackageSelectionItem" WHERE offer_id=?)
                """, Boolean.class, offerId, offerId, offerId))) {
            throw new BusinessException(HttpStatus.CONFLICT, "FARE_OFFER_IN_USE",
                    "Gói đang có dữ liệu đặt chỗ hoặc đang được chọn trong hồ sơ chuyến. Không thể gỡ gói.");
        }
        offer.setStatus("RETIRED");
        offer.setSaleEnabled(false);
        offer.setSaleRequested(false);
        repository.flush();
    }

    private void requireUniqueTemplate(UUID cruiseId, UUID templateId, UUID excludedOfferId) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "DepartureFarePackage" o
                    JOIN "FarePackageTemplateVersion" v USING(template_version_id)
                    WHERE o.cruise_id=? AND v.template_id=? AND o.status<>'RETIRED'
                      AND o.offer_id IS DISTINCT FROM CAST(? AS uuid))
                """, Boolean.class, cruiseId, templateId, excludedOfferId))) {
            throw new BusinessException(HttpStatus.CONFLICT, "FARE_TEMPLATE_ALREADY_APPLIED",
                    "Mẫu gói này đã được áp dụng cho chuyến. Hãy chỉnh sửa gói đang có.");
        }
    }

    private void requireShoreTours(UUID cruiseId, CruisePackageTemplateVersion version) {
        var tours = programPresence.missingShoreTours(cruiseId, version.getId());
        if (!tours.isEmpty()) {
            String names = tours.stream().map(CruisePackageProgramPresence.ShoreTour::name).collect(Collectors.joining(", "));
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FARE_PACKAGE_SHORE_TOURS_MISSING",
                    "Không thể áp dụng gói " + version.getName() + " vì chuyến chưa có tour " + names
                            + ". Vui lòng lựa chọn gói khác hoặc điều chỉnh thông tin gói du thuyền.",
                    Map.of("templateVersionId", version.getId(), "packageName", version.getName(), "missingTours", tours));
        }
    }

    private void bindExistingProgram(UUID cruiseId, DepartureCruisePackage offer) {
        Set<UUID> alreadyBound = repository.bindings(offer.getId()).stream()
                .map(DepartureCruisePackageBenefit::getBenefitId).collect(Collectors.toSet());
        for (var benefit : repository.benefits(offer.getTemplateVersionId())) {
            if ("NOT_INCLUDED".equals(benefit.getInclusion()) || alreadyBound.contains(benefit.getId())) continue;
            UUID resource = resourceId(benefit);
            ResourceType type = resourceType(benefit);
            List<UUID> occurrences = switch (type) {
                case ACTIVITY -> jdbc.queryForList("""
                        SELECT onboard_activity_id FROM "OnboardActivity"
                        WHERE cruise_id=? AND source_activity_id=? AND NOT catalog_entry AND status<>'CANCELLED'
                        ORDER BY onboard_activity_id LIMIT 2 FOR SHARE
                        """, UUID.class, cruiseId, resource);
                case EXCURSION -> jdbc.queryForList("""
                        SELECT e.shore_excursion_id FROM "ShoreExcursion" e
                        JOIN "CruiseStop" s USING (cruise_stop_id) JOIN "Itinerary" i USING (itinerary_id)
                        WHERE i.cruise_id=? AND e.source_excursion_id=?
                          AND e.status<>'CANCELLED' AND s.status NOT IN ('OMITTED','SUBSTITUTED')
                        ORDER BY e.shore_excursion_id LIMIT 2 FOR SHARE OF e,s
                        """, UUID.class, cruiseId, resource);
                case SERVICE -> programPresence.serviceAttached(cruiseId, resource) ? List.of(resource) : List.of();
            };
            if (occurrences.size() == 1) {
                bindBenefitOccurrence(cruiseId, offer, benefit.getId(), occurrences.getFirst(), type == ResourceType.SERVICE);
            }
        }
    }

    @Transactional
    public OfferView updateSalesWindow(UUID cruiseId, UUID offerId, UpdateSalesWindow input) {
        if (hasActor(Role.ACTIVITY_SERVICE_MANAGER, "TOUR_PACKAGE_MANAGE")) lockPreparationCruise(cruiseId);
        else lockEditableCruise(cruiseId);
        var offer = offer(cruiseId, offerId, true);
        revision(offer.getRevision(), input.expectedRevision());
        if (offer.isSaleEnabled()) {
            fail("FARE_OFFER_IMMUTABLE", "Không thể chỉnh sửa thời gian bán của gói đang mở bán.");
        }
        validateSalesWindow(cruiseId, input.salesStart(), input.salesEnd());
        offer.setSalesStart(input.salesStart());
        offer.setSalesEnd(input.salesEnd());
        repository.flush();
        return offerView(offer);
    }

    @Transactional
    public OfferView createPrice(UUID cruiseId, UUID offerId, CreatePrice input) {
        UUID actor=maker(); lockPricingCruise(cruiseId); var offer=offer(cruiseId,offerId,true);
        revision(offer.getRevision(),input.expectedOfferRevision());
        var price=new DepartureCruisePackagePrice(); price.setId(UUID.randomUUID()); price.setOfferId(offerId);
        price.setTemplateVersionId(offer.getTemplateVersionId());
        price.setOfferCommercialRevision(offer.getCommercialRevision());
        price.setRevisionNumber(repository.prices(offerId).stream().mapToInt(DepartureCruisePackagePrice::getRevisionNumber).max().orElse(0)+1);
        String currency = saleCurrency(cruiseId);
        if ("VND".equals(currency) && input.amount().stripTrailingZeros().scale() > 0)
            fail("VND_WHOLE_AMOUNT_REQUIRED", "Nhập giá theo số đồng nguyên.");
        price.setAmount(input.amount()); price.setCurrencyCode(currency); price.setPriceUnit("PERSON"); price.setStatus("DRAFT");
        price.setCreatedAt(Instant.now()); price.setCreatedBy(actor); repository.insert(price);
        repository.increment(offer); repository.flush(); return offerView(offer);
    }

    @Transactional
    public OfferView bindBenefit(UUID cruiseId, UUID offerId, BindBenefit input) {
        maker(); lockPreparationCruise(cruiseId); var offer=offer(cruiseId,offerId,true);
        revision(offer.getRevision(),input.expectedOfferRevision());
        bindBenefitOccurrence(cruiseId, offer, input.benefitId(), input.occurrenceId(), false);
        repository.flush(); return offerView(offer);
    }

    private void bindBenefitOccurrence(UUID cruiseId, DepartureCruisePackage offer, UUID benefitId, UUID occurrenceId,
            boolean stagedService) {
        UUID offerId = offer.getId();
        if(!"DRAFT".equals(offer.getStatus())) fail("FARE_OFFER_IMMUTABLE","Không sửa quyền lợi của gói vé đã phát hành; tạo cấu hình phiên bản mới.");
        var benefit=require(CruisePackageBenefit.class,benefitId,false);
        if(!benefit.getTemplateVersionId().equals(offer.getTemplateVersionId())) fail("FARE_BENEFIT_VERSION_MISMATCH","Quyền lợi không thuộc phiên bản mẫu của gói vé.");
        ResourceType type=resourceType(benefit); reference(type,occurrenceId);
        requireOccurrence(type,occurrenceId,cruiseId);
        if (type == ResourceType.EXCURSION && !matchingShoreOccurrence(cruiseId, benefit.getShoreExcursionId(), occurrenceId)) {
            fail("FARE_SHORE_TOUR_MISMATCH", "Lần phục vụ tour trên bờ phải thuộc đúng mẫu tour của quyền lợi và điểm dừng của chuyến.");
        }
        if(type==ResourceType.SERVICE&&!benefit.getServiceId().equals(occurrenceId))
            fail("FARE_SERVICE_MISMATCH","Phải giữ đúng dịch vụ trong định nghĩa quyền lợi.");
        if(type==ResourceType.SERVICE&&!stagedService&&!serviceAvailableOnCruise(cruiseId,occurrenceId))
            fail("SERVICE_NOT_AVAILABLE_ON_SHIP","Dịch vụ chưa khả dụng trên tàu hoặc còn chờ xác nhận bố trí.");
        var activeBenefitIds=repository.benefits(offer.getTemplateVersionId()).stream().map(CruisePackageBenefit::getId).collect(Collectors.toSet());
        if(repository.bindings(offerId).stream().anyMatch(b->activeBenefitIds.contains(b.getBenefitId())&&!b.getBenefitId().equals(benefit.getId())
                &&(occurrenceId.equals(b.getOnboardActivityId())||occurrenceId.equals(b.getShoreExcursionId())||occurrenceId.equals(b.getServiceId()))))
            fail("FARE_BINDING_RESOURCE_DUPLICATE","Lần phục vụ đã thuộc một quyền lợi khác của phiên bản này; không cấp quyền lợi trùng.");
        boolean duplicate=repository.bindings(offerId).stream().anyMatch(b -> b.getBenefitId().equals(benefit.getId())
                &&(occurrenceId.equals(b.getOnboardActivityId())||occurrenceId.equals(b.getShoreExcursionId())||occurrenceId.equals(b.getServiceId())));
        if(duplicate) fail("FARE_BINDING_DUPLICATE","Lần phục vụ đã được liên kết với quyền lợi này.");
        var binding=new DepartureCruisePackageBenefit(); binding.setId(UUID.randomUUID()); binding.setOfferId(offerId); binding.setBenefitId(benefit.getId());
        binding.setOnboardActivityId(type==ResourceType.ACTIVITY?occurrenceId:null);
        binding.setShoreExcursionId(type==ResourceType.EXCURSION?occurrenceId:null);
        binding.setServiceId(type==ResourceType.SERVICE?occurrenceId:null);
        repository.insert(binding);
        offer.setCommercialRevision(offer.getCommercialRevision()+1);
        repository.increment(offer);
    }

    /**
     * FLOW-01 (OQ-04 Option A, PKG-BR-06): Safe Automatic Binding.
     * - 0 matching occurrences -> missingBenefitIds (unresolved coverage issue, no binding).
     * - 1 matching occurrence -> automatically bind (preserving valid existing bindings & duplicate guards).
     * - >=2 matching occurrences -> BINDING_SELECTION_REQUIRED with candidateOccurrenceIds (never arbitrary pick).
     */
    @Transactional
    public AutoBindResult autoBindBenefits(UUID cruiseId, UUID offerId, AutoBindRequest input) {
        maker();
        lockPreparationCruise(cruiseId);
        var offer = offer(cruiseId, offerId, true);
        revision(offer.getRevision(), input.expectedOfferRevision());
        if (!"DRAFT".equals(offer.getStatus())) {
            fail("FARE_OFFER_IMMUTABLE", "Không sửa quyền lợi của gói vé đã phát hành; tạo cấu hình phiên bản mới.");
        }
        var benefits = repository.benefits(offer.getTemplateVersionId());
        var activeBenefitIds = benefits.stream().map(CruisePackageBenefit::getId).collect(Collectors.toSet());
        var existingBindings = repository.bindings(offerId);

        Set<UUID> boundBenefits = new HashSet<>();
        Set<UUID> usedOccurrences = new HashSet<>();
        for (var b : existingBindings) {
            if (!activeBenefitIds.contains(b.getBenefitId())) continue;
            boundBenefits.add(b.getBenefitId());
            if (b.getOnboardActivityId() != null) usedOccurrences.add(b.getOnboardActivityId());
            if (b.getShoreExcursionId() != null) usedOccurrences.add(b.getShoreExcursionId());
            if (b.getServiceId() != null) usedOccurrences.add(b.getServiceId());
        }

        List<UUID> boundBenefitIds = new ArrayList<>();
        List<UUID> missingBenefitIds = new ArrayList<>();
        List<AmbiguousBinding> ambiguousBindings = new ArrayList<>();

        for (var benefit : benefits) {
            if ("NOT_INCLUDED".equals(benefit.getInclusion())) continue;
            if (boundBenefits.contains(benefit.getId())) continue;

            ResourceType type = resourceType(benefit);
            List<UUID> candidates = matchingOccurrencesForAutoBind(cruiseId, benefit, type).stream()
                    .filter(occId -> !usedOccurrences.contains(occId))
                    .toList();

            if (candidates.isEmpty()) {
                missingBenefitIds.add(benefit.getId());
            } else if (candidates.size() == 1) {
                UUID occurrenceId = candidates.getFirst();
                var binding = new DepartureCruisePackageBenefit();
                binding.setId(UUID.randomUUID());
                binding.setOfferId(offerId);
                binding.setBenefitId(benefit.getId());
                binding.setOnboardActivityId(type == ResourceType.ACTIVITY ? occurrenceId : null);
                binding.setShoreExcursionId(type == ResourceType.EXCURSION ? occurrenceId : null);
                binding.setServiceId(type == ResourceType.SERVICE ? occurrenceId : null);
                repository.insert(binding);
                usedOccurrences.add(occurrenceId);
                boundBenefits.add(benefit.getId());
                boundBenefitIds.add(benefit.getId());
            } else {
                ambiguousBindings.add(new AmbiguousBinding(
                        benefit.getId(), type, "BINDING_SELECTION_REQUIRED", List.copyOf(candidates)));
            }
        }

        if (!boundBenefitIds.isEmpty()) {
            offer.setCommercialRevision(offer.getCommercialRevision() + 1);
            repository.increment(offer);
            repository.flush();
        }
        return new AutoBindResult(
                offerView(offer),
                List.copyOf(boundBenefitIds),
                List.copyOf(missingBenefitIds),
                List.copyOf(ambiguousBindings));
    }

    private List<UUID> matchingOccurrencesForAutoBind(UUID cruiseId, CruisePackageBenefit benefit, ResourceType type) {
        return switch (type) {
            case SERVICE -> benefit.getServiceId() != null && serviceAvailableOnCruise(cruiseId, benefit.getServiceId())
                    ? List.of(benefit.getServiceId())
                    : List.of();
            case ACTIVITY -> jdbc.queryForList("""
                    SELECT a.onboard_activity_id
                    FROM "OnboardActivity" a
                    WHERE a.cruise_id = ?
                      AND a.status <> 'CANCELLED'
                      AND (a.source_activity_id = ? OR a.onboard_activity_id = ?)
                    ORDER BY a.onboard_activity_id
                    """, UUID.class, cruiseId, benefit.getOnboardActivityId(), benefit.getOnboardActivityId());
            case EXCURSION -> jdbc.queryForList("""
                    SELECT e.shore_excursion_id
                    FROM "ShoreExcursion" e
                    JOIN "CruiseStop" s USING (cruise_stop_id)
                    JOIN "Itinerary" i USING (itinerary_id)
                    WHERE i.cruise_id = ?
                      AND e.status <> 'CANCELLED'
                      AND s.status NOT IN ('OMITTED','SUBSTITUTED')
                      AND e.source_excursion_id = ?
                    ORDER BY e.shore_excursion_id
                    FOR SHARE OF e,s
                    """, UUID.class, cruiseId, benefit.getShoreExcursionId());
        };
    }

    @Transactional
    public OfferView reviewPrice(UUID cruiseId, UUID offerId, UUID priceId, String action, ReviewPrice input) {
        UUID actor="submit".equals(action)?maker():checker();
        lockPricingCruise(cruiseId);
        if (!"submit".equals(action) && plans.usesUnifiedPackages(cruiseId))
            fail("FARE_PRICE_REVIEW_IN_PLAN", "Xét duyệt phiên bản giá cùng hồ sơ chuyến khởi hành.");
        if ("submit".equals(action) && plans.usesUnifiedPackages(cruiseId)) plans.assertEditable(cruiseId);
        var offer=offer(cruiseId,offerId,true);
        var price=require(DepartureCruisePackagePrice.class,priceId,true);
        if(!price.getOfferId().equals(offerId)) fail("FARE_PRICE_OFFER_MISMATCH","Revision giá không thuộc gói vé của chuyến.");
        revision(price.getRevision(),input.expectedRevision());
        if(!price.getTemplateVersionId().equals(offer.getTemplateVersionId())||price.getOfferCommercialRevision()!=offer.getCommercialRevision())
            fail("FARE_PRICE_VERSION_STALE","Nội dung thương mại đã đổi; cần tạo revision giá mới.");
        if("submit".equals(action)) {
            if(!"DRAFT".equals(price.getStatus())) fail("FARE_PRICE_STATE_INVALID","Chỉ gửi duyệt revision giá nháp.");
            if(repository.prices(offerId).stream().anyMatch(p -> "SUBMITTED".equals(p.getStatus())
                    &&p.getTemplateVersionId().equals(offer.getTemplateVersionId())&&p.getOfferCommercialRevision()==offer.getCommercialRevision()))
                fail("FARE_PRICE_REVIEW_PENDING","Gói vé đã có một revision giá chờ duyệt.");
            price.setStatus("SUBMITTED"); price.setSubmittedBy(actor); price.setSubmittedAt(Instant.now());
        } else {
            if(!List.of("approve","return").contains(action)) fail("FARE_REVIEW_ACTION_INVALID","Thao tác duyệt không hợp lệ.");
            if(!"SUBMITTED".equals(price.getStatus())) fail("FARE_PRICE_STATE_INVALID","Chỉ xét duyệt revision giá đã gửi.");
            if(actor.equals(price.getCreatedBy())||actor.equals(price.getSubmittedBy()))
                throw new BusinessException(HttpStatus.FORBIDDEN,"MAKER_CHECKER_VIOLATION","Người lập/gửi giá không được tự xét duyệt.");
            if("return".equals(action)&&(input.reason()==null||input.reason().isBlank()))
                fail("FARE_REVIEW_REASON_REQUIRED","Cần nêu lý do trả giá.");
            price.setStatus("approve".equals(action)?"APPROVED":"RETURNED");
            price.setReviewedBy(actor); price.setReviewedAt(Instant.now()); price.setReviewReason(input.reason());
        }
        repository.increment(offer); repository.flush(); return offerView(offer);
    }

    public Eligibility eligibility(DepartureCruisePackage offer) {
        return eligibility(offer,false);
    }

    @Transactional
    public OfferView publishOffer(UUID cruiseId,UUID offerId,Revision input) {
        UUID actor=maker(); lockEditableCruise(cruiseId); var offer=offer(cruiseId,offerId,true);
        revision(offer.getRevision(),input.expectedRevision());
        if(!"DRAFT".equals(offer.getStatus())) fail("FARE_OFFER_STATE_INVALID","Gói vé đã được phát hành.");
        var assessment=eligibility(offer,true);
        if(!assessment.eligible()) throw new BusinessException(HttpStatus.CONFLICT,"FARE_OFFER_INELIGIBLE","Gói vé chưa đủ điều kiện phát hành.",Map.of("farePackageEligibility",assessment));
        offer.setStatus("PUBLISHED"); offer.setPublishedBy(actor); offer.setPublishedAt(Instant.now());
        repository.flush(); return offerView(offer);
    }

    private Eligibility eligibility(DepartureCruisePackage offer,boolean publishing) {
        return eligibility(offer, publishing, true);
    }

    private Eligibility eligibility(DepartureCruisePackage offer,boolean publishing,boolean checkFreeCabinInventory) {
        return eligibility(offer, publishing, checkFreeCabinInventory, true);
    }

    private Eligibility eligibility(DepartureCruisePackage offer, boolean publishing,
            boolean checkFreeCabinInventory, boolean requireApprovedPrice) {
        return eligibility(offer, publishing, checkFreeCabinInventory, requireApprovedPrice, true);
    }

    private Eligibility eligibility(DepartureCruisePackage offer, boolean publishing,
            boolean checkFreeCabinInventory, boolean requireApprovedPrice,
            boolean requireOpenForRegistration) {
        var blockers=new ArrayList<Blocker>(); var version=require(CruisePackageTemplateVersion.class,offer.getTemplateVersionId(),false);
        if(!publishing&&!"PUBLISHED".equals(offer.getStatus())) blockers.add(new Blocker("OFFER_NOT_PUBLISHED","Gói vé của chuyến chưa được phát hành.",offer.getId()));
        if(!List.of("PUBLISHED","SUPERSEDED").contains(version.getStatus()))
            blockers.add(new Blocker("TEMPLATE_NOT_PUBLISHED","Phiên bản mẫu chưa được phát hành.",version.getId()));
        if(!Objects.equals(currentShip(offer.getCruiseId()),offer.getShipId()))
            blockers.add(new Blocker("SHIP_CHANGED","Tàu của chuyến không khớp cấu hình gói vé.",offer.getShipId()));
        var mapping=cabinMappings.assess(offer.getShipId(),offer.getLogicalCategoryId(),version.getId());
        blockers.addAll(mapping.blockers());
        if(checkFreeCabinInventory&&mapping.blockers().isEmpty()&&!cabinMappings.hasInventory(offer.getCruiseId(),mapping.cabinIds()))
            blockers.add(new Blocker("CABIN_MAPPING_INVENTORY_UNAVAILABLE","Mapping hợp lệ nhưng chưa chứng minh cabin vật lý còn khả dụng cho hạng thương mại này.",offer.getLogicalCategoryId()));
        if(requireApprovedPrice&&currentApprovedPrice(offer)==null) blockers.add(new Blocker("PRICE_NOT_APPROVED","Chưa có revision giá được duyệt cho phiên bản mẫu này.",offer.getId()));
        Instant now=Instant.now();
        if((!publishing&&now.isBefore(offer.getSalesStart()))||!now.isBefore(offer.getSalesEnd()))
            blockers.add(new Blocker("OUTSIDE_SALES_WINDOW","Gói vé nằm ngoài thời gian bán đã cấu hình.",offer.getId()));
        var bindings=repository.bindings(offer.getId());
        for(var benefit:repository.benefits(version.getId())) {
            blockers.addAll(benefitUsage.blockers(benefit));
            if("NOT_INCLUDED".equals(benefit.getInclusion())) continue;
            var slots=bindings.stream().filter(b -> b.getBenefitId().equals(benefit.getId())).toList();
            if(slots.isEmpty()) { blockers.add(new Blocker("BENEFIT_OCCURRENCE_UNBOUND","Quyền lợi chưa được liên kết tường minh với lần phục vụ trên chuyến.",benefit.getId())); continue; }
            for(var binding:slots) {
                if(binding.getServiceId()!=null&&!serviceAvailableOnCruise(offer.getCruiseId(),binding.getServiceId()))
                    blockers.add(new Blocker("SERVICE_NOT_AVAILABLE_ON_SHIP","Dịch vụ trong quyền lợi chưa được cấu hình trên tàu hoặc không hoạt động.",binding.getServiceId()));
                UUID occurrence=binding.getOnboardActivityId()!=null?binding.getOnboardActivityId():binding.getShoreExcursionId()!=null?binding.getShoreExcursionId():binding.getServiceId();
                if(!sameCruise(resourceType(benefit),occurrence,offer.getCruiseId()))
                    blockers.add(new Blocker("BENEFIT_OCCURRENCE_WRONG_CRUISE","Lần phục vụ không thuộc đúng chuyến khởi hành.",benefit.getId()));
            }
            if(List.of("INCLUDED","LIMITED_INCLUDED").contains(benefit.getInclusion())
                    &&slots.stream().noneMatch(b -> requireOpenForRegistration
                            ? available(b,offer.getCruiseId())
                            : configurationReady(b,offer.getCruiseId())))
                blockers.add(new Blocker("INCLUDED_BENEFIT_UNAVAILABLE",
                        requireOpenForRegistration
                                ? "Không còn lần phục vụ khả dụng cho quyền lợi đã bao gồm. Mua gói vé không tự giữ chỗ phục vụ."
                                : "Chưa có lần phục vụ được cấu hình hợp lệ cho quyền lợi đã bao gồm.",
                        benefit.getId()));
        }
        return new Eligibility(blockers.isEmpty(),List.copyOf(blockers));
    }

    public record PlanCandidate(OfferView product, UUID eligiblePriceRevisionId, Eligibility planEligibility) {}

    public List<PlanCandidate> planCandidates(UUID cruiseId) {
        return repository.offers(cruiseId).stream().map(offer -> {
            var price = planPrice(offer);
            var assessment = planEligibility(offer, price);
            return new PlanCandidate(offerView(offer), price == null ? null : price.getId(), assessment);
        }).toList();
    }

    private DepartureCruisePackagePrice planPrice(DepartureCruisePackage offer) {
        String currency = saleCurrency(offer.getCruiseId());
        return repository.prices(offer.getId()).stream()
                .filter(p -> "SUBMITTED".equals(p.getStatus()) && p.getSubmittedBy() != null
                        && offer.getTemplateVersionId().equals(p.getTemplateVersionId())
                        && offer.getCommercialRevision() == p.getOfferCommercialRevision()
                        && currency.equals(p.getCurrencyCode()) && "PERSON".equals(p.getPriceUnit()))
                .findFirst().orElseGet(() -> currentApprovedPrice(offer));
    }

    private Eligibility planEligibility(DepartureCruisePackage offer, DepartureCruisePackagePrice price) {
        var blockers = new ArrayList<>(eligibility(offer, true, false, false, false).blockers());
        if (price == null) blockers.add(new Blocker("FARE_PRICE_SUBMISSION_REQUIRED",
                "ASM cần gửi phiên bản giá cho gói.", offer.getId()));
        if (!Set.of("DRAFT", "PUBLISHED").contains(offer.getStatus()))
            blockers.add(new Blocker("FARE_OFFER_STATE_INVALID", "Gói không còn dùng được.", offer.getId()));
        return new Eligibility(blockers.isEmpty(), List.copyOf(blockers));
    }

    public boolean validPlanChoice(UUID cruiseId, UUID offerId, UUID priceId) {
        var offer = repository.find(DepartureCruisePackage.class, offerId, false);
        if (offer == null || !cruiseId.equals(offer.getCruiseId()) || "RETIRED".equals(offer.getStatus())) return false;
        var price = planPrice(offer);
        return price != null && priceId.equals(price.getId()) && planEligibility(offer, price).eligible();
    }

    @Transactional
    public void recallPriceForPlan(UUID cruiseId, UUID offerId, UUID priceId, UUID actor, String reason) {
        offer(cruiseId, offerId, true);
        var price = require(DepartureCruisePackagePrice.class, priceId, true);
        if (!offerId.equals(price.getOfferId())) fail("FARE_PRICE_OFFER_MISMATCH", "Giá không thuộc gói.");
        if ("SUBMITTED".equals(price.getStatus())) {
            price.setStatus("RETURNED");
            price.setReviewedBy(actor);
            price.setReviewedAt(Instant.now());
            price.setReviewReason(reason);
        }
        repository.flush();
    }

    /** Called by whole-plan review after the Cruise row is locked and the snapshot is checked. */
    @Transactional
    public void approveForPlan(UUID cruiseId, UUID offerId, UUID priceId, UUID reviewer) {
        if (!checker().equals(reviewer) || !validPlanChoice(cruiseId, offerId, priceId))
            fail("FARE_PLAN_SELECTION_STALE", "Gói hoặc phiên bản giá trong hồ sơ đã thay đổi.");
        var offer = offer(cruiseId, offerId, true);
        var price = require(DepartureCruisePackagePrice.class, priceId, true);
        if (reviewer.equals(price.getCreatedBy()) || reviewer.equals(price.getSubmittedBy()))
            throw new BusinessException(HttpStatus.FORBIDDEN, "MAKER_CHECKER_VIOLATION",
                    "Người lập hoặc gửi giá không được duyệt giá trong hồ sơ.");
        if ("SUBMITTED".equals(price.getStatus())) {
            price.setStatus("APPROVED");
            price.setReviewedBy(reviewer);
            price.setReviewedAt(Instant.now());
        }
        if ("DRAFT".equals(offer.getStatus())) {
            offer.setStatus("PUBLISHED");
            offer.setPublishedBy(reviewer);
            offer.setPublishedAt(Instant.now());
        }
        repository.flush();
    }

    public List<UUID> eligibleOfferIds(UUID cruiseId) {
        return repository.offers(cruiseId).stream()
                .filter(offer -> eligibility(offer).eligible() && isPlanApprovedPrice(offer))
                .map(DepartureCruisePackage::getId).sorted().toList();
    }
    public Set<UUID> sellableCabinIds(UUID cruiseId) {
        return repository.offers(cruiseId).stream().filter(o->o.isSaleEnabled()&&eligibility(o).eligible())
                .flatMap(o->cabinMappings.assess(o.getShipId(),o.getLogicalCategoryId(),o.getTemplateVersionId()).cabinIds().stream())
                .collect(Collectors.toUnmodifiableSet());
    }
    /** Sale configuration gate without free-inventory filtering, so zero stock remains SOLD_OUT. */
    public Set<UUID> saleScopeCabinIds(UUID cruiseId) {
        return repository.offers(cruiseId).stream().filter(o->o.isSaleEnabled()&&eligibility(o,false,false).eligible())
                .flatMap(o->cabinMappings.assess(o.getShipId(),o.getLogicalCategoryId(),o.getTemplateVersionId()).cabinIds().stream())
                .collect(Collectors.toUnmodifiableSet());
    }
    private boolean isPlanApprovedPrice(DepartureCruisePackage offer) {
        var price = currentApprovedPrice(offer);
        return price != null && plans.isApprovedFareRevision(offer.getCruiseId(), offer.getId(), price.getId());
    }
    public Set<CabinType> sellableCategories(UUID cruiseId) {
        Set<CabinType> result=new HashSet<>();
        for(UUID id:saleScopeCabinIds(cruiseId)){
            String type=jdbc.queryForObject("SELECT cabin_type::text FROM \"Cabin\" WHERE cabin_id=?",String.class,id);
            result.add(CabinType.valueOf(type));
        }
        return Set.copyOf(result);
    }
    public CruisePackageCatalog available(UUID cruiseId) {
        cruise(cruiseId); cruiseServices.getObject().requirePublicSaleVisible(cruiseId);
        var offers=repository.offers(cruiseId).stream().filter(o->o.isSaleRequested()&&o.isSaleEnabled()&&eligibility(o).eligible())
                .filter(this::isPlanApprovedPrice)
                .map(o->{var price=currentApprovedPrice(o);return new AvailableCruisePackage(cruiseId,preparePurchase(cruiseId,o.getId(),price.getId()),price.getCurrencyCode(),"PERSON");}).toList();
        return new CruisePackageCatalog(cruiseId,plans.usesUnifiedPackages(cruiseId),offers);
    }
    /** Booking/quote callers already serialize on Cruise. Never interpret TourPackage as a Fare Offer. */
    @Transactional(readOnly = true, noRollbackFor = BusinessException.class)
    public CruisePackagePurchaseSelection preparePurchase(UUID cruiseId,UUID offerId,UUID priceId) {
        var offer=offer(cruiseId,offerId,false);
        if(!offer.isSaleRequested()||!offer.isSaleEnabled()||!"PUBLISHED".equals(offer.getStatus()))
            throw new BusinessException(HttpStatus.NOT_FOUND,"FARE_OFFER_NOT_AVAILABLE","Gói vé không khả dụng để mua trên chuyến khởi hành này.");
        var assessment=eligibility(offer);
        if(!assessment.eligible())throw new BusinessException(HttpStatus.CONFLICT,"FARE_OFFER_INELIGIBLE",
                "Gói du thuyền chưa đủ điều kiện mua.",purchaseFailureDetails(cruiseId,offerId));
        var price=currentApprovedPrice(offer);
        if(price==null||priceId==null||!price.getId().equals(priceId)
                ||!plans.isApprovedFareRevision(cruiseId,offerId,priceId))
            throw new BusinessException(HttpStatus.CONFLICT,"FARE_QUOTED_PRICE_STALE","Phiên bản giá đã thay đổi; cần lấy báo giá mới.");
        var view=offerView(offer); var version=view.template().version();
        var benefits=view.template().benefits().stream().map(benefit -> {
            var occurrences=view.bindings().stream().filter(b->b.getBenefitId().equals(benefit.getId()))
                    .map(b->new CruisePackagePurchaseSelection.Occurrence(resourceType(benefit).name(),
                            b.getOnboardActivityId()!=null?b.getOnboardActivityId():b.getShoreExcursionId()!=null?b.getShoreExcursionId():b.getServiceId(),
                            view.bindingNames().get(b.getId()))).toList();
            return new CruisePackagePurchaseSelection.Benefit(benefit.getId(),benefit.getInclusion(),
                    benefit.getOnboardActivityId(),benefit.getShoreExcursionId(),benefit.getServiceId(),benefit.getQuantityLimit(),
                    benefit.getEligibility(),view.template().resourceNames().get(benefit.getId()),occurrences,
                    benefit.getUsageUnit(),benefit.getRequiresReservation(),benefit.getUsageStartsAt(),benefit.getUsageEndsAt(),benefit.getUsagePolicy(),benefit.getServiceUnitCode());
        }).toList();
        return new CruisePackagePurchaseSelection(offerId,version.getId(),priceId,offer.getShipId(),
                offer.getLogicalCategory(),CabinType.valueOf(offer.getProposedCabinType()),price.getAmount(),
                version.getName(),version.getDescription(),version.getVersionNumber(),price.getRevisionNumber(),offer.getCommercialRevision(),benefits,
                offer.getLogicalCategoryId(),view.cabinMapping().mappingId(),view.cabinMapping().cabinIds(),price.getCurrencyCode());
    }
    /** Caller holds the Cruise lock and validates this booking's existing allocation separately. */
    public void validateHeldPurchase(UUID cruiseId,CruisePackagePurchaseSelection selection) {
        var offer=offer(cruiseId,selection.offerId(),false);
        if(!offer.isSaleEnabled()||!"PUBLISHED".equals(offer.getStatus())
                ||!eligibility(offer,false,false).eligible())
            throw new BusinessException(HttpStatus.CONFLICT,"FARE_OFFER_INELIGIBLE",
                    "Gói du thuyền không còn đủ điều kiện xác nhận.",purchaseFailureDetails(cruiseId,offer.getId()));
        var price=currentApprovedPrice(offer);
        if(price==null||!price.getId().equals(selection.priceRevisionId())
                ||!offer.getTemplateVersionId().equals(selection.templateVersionId())
                ||offer.getCommercialRevision()!=selection.commercialRevision())
            throw new BusinessException(HttpStatus.CONFLICT,"FARE_QUOTED_PRICE_STALE",
                    "Cấu hình hoặc revision giá đã thay đổi; cần kiểm tra lại báo giá.",purchaseFailureDetails(cruiseId,offer.getId()));
        cabinMappings.requirePurchasedCabins(selection);
    }

    private Map<String,Object> purchaseFailureDetails(UUID cruiseId,UUID offerId) {
        // Public purchase errors must not expose internal readiness assessments or dependency IDs.
        return Map.of("scope","CRUISE_PACKAGE_OFFER","targetId",offerId,"cruiseId",cruiseId,
                "allowedActions",List.of("REFRESH_QUOTE"),"evaluatedAt",Instant.now());
    }

    public Set<UUID> requestedSaleOfferIds(UUID cruiseId) {
        var ids=new TreeSet<UUID>();
        repository.offers(cruiseId).stream().filter(DepartureCruisePackage::isSaleRequested).map(DepartureCruisePackage::getId).forEach(ids::add);
        return Set.copyOf(ids);
    }
    public String saleStateFingerprint(UUID cruiseId) {
        var state=new StringBuilder();
        for(var offer:repository.offers(cruiseId)) {
            state.append(offer.getId()).append(':').append(offer.getRevision()).append(':').append(offer.getTemplateVersionId());
            state.append(':').append(cabinMappings.evidence(offer.getShipId()));
            var price=currentApprovedPrice(offer);
            state.append(':').append(price==null?"NONE":price.getId());
            for(var blocker:eligibility(offer).blockers()) state.append(':').append(blocker.code()).append(':').append(blocker.dependencyId());
        }
        state.append(jdbc.queryForList("SELECT addon_offer_id,revision,published_at,sales_windows,amount FROM \"CruisePackageAddonOffer\" WHERE cruise_id=? ORDER BY addon_offer_id",cruiseId));
        return CruiseMainflowService.hash(state.toString());
    }
    /** Called only by the existing Open Sale transaction, after the existing Cruise lock. */
    @Transactional
    public void activateSaleScope(UUID cruiseId,List<UUID> requestedIds) {
        actor(Role.OPERATIONS_MANAGER,"CRUISE_OPEN_SALE");
        plans.lockOperational(cruiseId);
        if(requestedIds==null||requestedIds.isEmpty()||requestedIds.stream().anyMatch(Objects::isNull))
            fail("FARE_SALE_SCOPE_REQUIRED","Chọn ít nhất một gói vé Fare Package để mở bán.");
        var requested=new TreeSet<>(requestedIds);
        if(plans.usesUnifiedPackages(cruiseId)&&!plans.approvedOfferIds(cruiseId).containsAll(requested))
            fail("FARE_SALE_SCOPE_INELIGIBLE","Chỉ mở bán gói và phiên bản giá trong hồ sơ đã duyệt.");
        List<DepartureCruisePackage> eligible=new ArrayList<>();
        Map<UUID,Eligibility> assessments=new LinkedHashMap<>();
        for(UUID id:requested) {
            var offer=offer(cruiseId,id,true); var assessment=eligibility(offer); assessments.put(id,assessment);
            if(assessment.eligible() && isPlanApprovedPrice(offer)) eligible.add(offer);
        }
        if(eligible.size()!=requested.size()) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"FARE_SALE_SCOPE_INELIGIBLE",
                "Mọi gói du thuyền được chọn phải đủ điều kiện mở bán.",Map.of("farePackageEligibility",assessments));
        var approvedIds=eligible.stream().map(DepartureCruisePackage::getId).collect(Collectors.toSet());
        for(var offer:repository.offers(cruiseId)) {
            offer.setSaleRequested(requested.contains(offer.getId()));
            offer.setSaleEnabled(approvedIds.contains(offer.getId()));
        }
        repository.flush();
    }

    private OfferView offerView(DepartureCruisePackage offer) {
        var current=currentApprovedPrice(offer);
        var bindings=repository.bindings(offer.getId()); Map<UUID,String> names=new LinkedHashMap<>();
        for(var binding:bindings) {
            if(binding.getOnboardActivityId()!=null) names.put(binding.getId(),jdbc.queryForObject("SELECT activity_name FROM \"OnboardActivity\" WHERE onboard_activity_id=?",String.class,binding.getOnboardActivityId()));
            else if(binding.getShoreExcursionId()!=null) names.put(binding.getId(),jdbc.queryForObject("SELECT excursion_name FROM \"ShoreExcursion\" WHERE shore_excursion_id=?",String.class,binding.getShoreExcursionId()));
            else names.put(binding.getId(),jdbc.queryForObject("SELECT service_name FROM \"Service\" WHERE service_id=?",String.class,binding.getServiceId()));
        }
        return new OfferView(offer,versionView(require(CruisePackageTemplateVersion.class,offer.getTemplateVersionId(),false)),bindings,Map.copyOf(names),repository.prices(offer.getId()),current==null?null:current.getId(),eligibility(offer),cabinMappings.assess(offer.getShipId(),offer.getLogicalCategoryId(),offer.getTemplateVersionId()));
    }
    private DepartureCruisePackagePrice currentApprovedPrice(DepartureCruisePackage offer) {
        String currency = saleCurrency(offer.getCruiseId());
        return repository.prices(offer.getId()).stream().filter(p -> "APPROVED".equals(p.getStatus())
                &&currency.equals(p.getCurrencyCode())&&p.getTemplateVersionId().equals(offer.getTemplateVersionId())
                &&p.getOfferCommercialRevision()==offer.getCommercialRevision()).findFirst().orElse(null);
    }
    private String saleCurrency(UUID cruiseId) {
        return jdbc.queryForObject("SELECT sale_currency FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
    }
    private VersionView versionView(CruisePackageTemplateVersion version) {
        var benefits=repository.benefits(version.getId()); Map<UUID,String> names=new LinkedHashMap<>();
        for(var benefit:benefits) {
            names.put(benefit.getId(), resourceName(resourceType(benefit), resourceId(benefit)));
        }
        String shipName = version.getSourceShipId()==null ? null : jdbc.queryForObject(
                "SELECT ship_name FROM \"Ship\" WHERE ship_id=?", String.class, version.getSourceShipId());
        return new VersionView(version,benefits,Map.copyOf(names),cabinMappings.categories(version.getId()),shipName);
    }

    private String resourceName(ResourceType type, UUID id) {
        String sql = switch (type) {
            case ACTIVITY -> "SELECT activity_name FROM \"OnboardActivity\" WHERE onboard_activity_id=?";
            case EXCURSION -> "SELECT excursion_name FROM \"ShoreExcursion\" WHERE shore_excursion_id=?";
            case SERVICE -> "SELECT service_name FROM \"Service\" WHERE service_id=?";
        };
        return jdbc.queryForObject(sql, String.class, id);
    }
    private CruisePackageTemplateVersion offerVersion(OfferInput input) {
        var version=require(CruisePackageTemplateVersion.class,input.templateVersionId(),false);
        if(!"PUBLISHED".equals(version.getStatus())) fail("FARE_VERSION_NOT_CURRENT_PUBLISHED","Cấu hình mới phải chọn phiên bản đang phát hành.");
        if(!version.getLogicalCategories().contains(input.logicalCategory())) fail("FARE_CATEGORY_UNSUPPORTED","Phiên bản mẫu không hỗ trợ hạng phòng logic đã chọn.");
        if(!cabinMappings.requireCategory(input.logicalCategoryId(),version.getId()).name().equals(input.logicalCategory()))
            fail("CABIN_CATEGORY_REFERENCE_INVALID","Tên hiển thị không khớp ID hạng thương mại của phiên bản mẫu.");
        if(!input.salesStart().isBefore(input.salesEnd())) fail("FARE_SALES_WINDOW_INVALID","Thời điểm bắt đầu bán phải trước thời điểm kết thúc.");
        return version;
    }
    private void validateSalesWindow(UUID cruiseId, Instant salesStart, Instant salesEnd) {
        if (salesStart == null || salesEnd == null || !salesStart.isBefore(salesEnd)) {
            fail("FARE_SALES_WINDOW_INVALID", "Thời gian bắt đầu bán phải trước thời gian kết thúc bán.");
        }
        var cruise = jdbc.queryForMap(
                "SELECT departure_datetime, booking_opens_at, booking_closes_at, revision, created_at FROM \"Cruise\" WHERE cruise_id=?",
                cruiseId);
        Instant dep = instant(cruise.get("departure_datetime"));
        Instant bOpen = instant(cruise.get("booking_opens_at"));
        Instant bClose = instant(cruise.get("booking_closes_at"));
        if (bOpen == null || bClose == null) {
            long rev = ((Number) cruise.get("revision")).longValue();
            Instant created = instant(cruise.get("created_at"));
            var windows = CruiseMainflowService.defaultWindowsForDeparture(rev, dep, created);
            if (bOpen == null) bOpen = windows.bookingOpensAt();
            if (bClose == null) bClose = windows.bookingClosesAt();
        }
        if (bOpen != null && salesStart.isBefore(bOpen)) {
            fail("FARE_SALES_START_BEFORE_BOOKING_OPENS",
                    "Thời gian bắt đầu bán không được trước thời gian mở nhận đặt chỗ của chuyến (" + bOpen + ").");
        }
        if (bClose != null && salesEnd.isAfter(bClose)) {
            fail("FARE_SALES_END_AFTER_BOOKING_CLOSES",
                    "Thời gian kết thúc bán không được sau thời gian đóng nhận đặt chỗ của chuyến (" + bClose + ").");
        }
    }

    private void applyOffer(DepartureCruisePackage offer,OfferInput input,CruisePackageTemplateVersion version) {
        validateSalesWindow(offer.getCruiseId(), input.salesStart(), input.salesEnd());
        if(!offer.getShipId().equals(version.getSourceShipId()))
            fail("FARE_TEMPLATE_WRONG_SHIP","Chọn mẫu gói đã phát hành cho tàu của chuyến này.");
        var category = cabinMappings.requireCategory(input.logicalCategoryId(), version.getId());
        if(category.cabinType()!=input.proposedCabinType() || !offer.getShipId().equals(category.sourceShipId()))
            fail("FARE_CATEGORY_UNSUPPORTED","Hạng cabin đã chọn không thuộc mẫu gói và tàu của chuyến này.");
        if(cabinMappings.structuralCabinTypes(offer.getShipId()).stream().noneMatch(option -> option.type()==input.proposedCabinType()))
            fail("FARE_CABIN_TYPE_NOT_ON_SHIP","Hạng phòng dự kiến không có trong dữ liệu cabin của tàu đã phân công.");
        offer.setTemplateVersionId(version.getId()); offer.setLogicalCategory(input.logicalCategory());
        offer.setLogicalCategoryId(input.logicalCategoryId());
        offer.setProposedCabinType(input.proposedCabinType().name()); offer.setSalesStart(input.salesStart()); offer.setSalesEnd(input.salesEnd());
    }
    private DepartureCruisePackage offer(UUID cruiseId,UUID id,boolean lock) {
        var offer=require(DepartureCruisePackage.class,id,lock);
        if(!offer.getCruiseId().equals(cruiseId)) fail("FARE_OFFER_CRUISE_MISMATCH","Gói vé không thuộc chuyến khởi hành.");
        if ("RETIRED".equals(offer.getStatus())) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "FARE_OFFER_RETIRED", "Gói đã được gỡ khỏi chuyến.");
        }
        return offer;
    }
    private void lockPreparationCruise(UUID cruiseId) {
        lockEditableCruise(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, currentPrincipal())) {
            throw new BusinessException(HttpStatus.CONFLICT, "ASM_PREPARATION_CLOSED",
                    "Chuyến đã qua bước chuẩn bị chương trình hoặc chưa được giao cho bạn.");
        }
    }
    private void lockEditableCruise(UUID cruiseId) { lockPricingCruise(cruiseId); }
    private void lockPricingCruise(UUID cruiseId) {
        plans.lockOperational(cruiseId);
        if(plans.usesUnifiedPackages(cruiseId)) plans.assertEditable(cruiseId);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT status IN ('DRAFT','PUBLISHED') FROM \"Cruise\" WHERE cruise_id=?",Boolean.class,cruiseId)))
            fail("FARE_PRICING_CRUISE_STATE_INVALID","Trạng thái chuyến khởi hành không cho phép lập hoặc xét duyệt giá mới.");
    }
    private Map<String,Object> cruise(UUID id) {
        var rows=jdbc.queryForList("SELECT ship_id, departure_datetime, return_datetime, booking_opens_at, booking_closes_at, created_at, revision FROM \"Cruise\" WHERE cruise_id=?",id);
        if(rows.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND,"CRUISE_NOT_FOUND","Không tìm thấy chuyến khởi hành.");
        return rows.getFirst();
    }
    private Instant instant(Object value) {
        if (value instanceof Timestamp t) return t.toInstant();
        if (value instanceof OffsetDateTime o) return o.toInstant();
        if (value instanceof Instant i) return i;
        return null;
    }
    private UUID currentShip(UUID cruiseId) {
        UUID ship=(UUID)cruise(cruiseId).get("ship_id");
        if(ship==null) fail("FARE_SHIP_REQUIRED","Chuyến khởi hành chưa được phân công tàu.");
        return ship;
    }
    private <T> T require(Class<T> type,UUID id,boolean lock) {
        T value=repository.find(type,id,lock);
        if(value==null) throw new BusinessException(HttpStatus.NOT_FOUND,"FARE_RESOURCE_NOT_FOUND","Không tìm thấy dữ liệu gói vé.");
        return value;
    }
    private void revision(long actual,Long expected) {
        if(expected==null||actual!=expected) throw new BusinessException(HttpStatus.CONFLICT,"STALE_REVISION","Dữ liệu đã thay đổi. Đối chiếu phiên bản mới trước khi thao tác.",Map.of("currentRevision",actual));
    }
    private void reference(ResourceType type,UUID id) {
        String sql=switch(type) {
            case ACTIVITY -> "SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" WHERE onboard_activity_id=?)";
            case EXCURSION -> "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" WHERE shore_excursion_id=?)";
            case SERVICE -> "SELECT EXISTS(SELECT 1 FROM \"Service\" WHERE service_id=?)";
        };
        if(!Boolean.TRUE.equals(jdbc.queryForObject(sql,Boolean.class,id))) fail("FARE_BENEFIT_RESOURCE_NOT_FOUND","Quyền lợi phải tham chiếu danh mục hiện hữu.");
    }
    private void requireSharedReference(ResourceType type,UUID id) {
        boolean operational=switch(type) {
            case ACTIVITY -> Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" WHERE onboard_activity_id=? AND (NOT catalog_entry OR status='CANCELLED' OR cruise_id IS NOT NULL OR deck_id IS NOT NULL OR cabin_id IS NOT NULL))",Boolean.class,id));
            case EXCURSION -> Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" WHERE shore_excursion_id=? AND cruise_stop_id IS NOT NULL)",Boolean.class,id));
            case SERVICE -> false;
        };
        if(operational) fail("FARE_SHARED_RESOURCE_REQUIRED","Mẫu dùng chung không được trỏ trực tiếp vào hoạt động/địa điểm của một chuyến hoặc tàu cụ thể.");
    }
    private void requireOccurrence(ResourceType type,UUID id,UUID cruiseId) {
        if(!sameCruise(type,id,cruiseId)) fail("FARE_BENEFIT_CRUISE_MISMATCH","Lần phục vụ phải thuộc đúng chuyến khởi hành; không liên kết theo tên.");
    }

    private boolean matchingShoreOccurrence(UUID cruiseId, UUID shoreDefinitionId, UUID occurrenceId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "ShoreExcursion" e
                    JOIN "CruiseStop" s USING (cruise_stop_id) JOIN "Itinerary" i USING (itinerary_id)
                    WHERE i.cruise_id=? AND e.source_excursion_id=? AND e.shore_excursion_id=?
                      AND e.status<>'CANCELLED' AND s.status NOT IN ('OMITTED','SUBSTITUTED'))
                """, Boolean.class, cruiseId, shoreDefinitionId, occurrenceId));
    }
    private boolean serviceAvailableOnCruise(UUID cruiseId, UUID serviceId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "CruiseAvailablePackageService" WHERE cruise_id=? AND service_id=?)
                """, Boolean.class, cruiseId, serviceId));
    }
    private boolean sameCruise(ResourceType type,UUID id,UUID cruiseId) {
        return switch(type) {
            case ACTIVITY -> Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" WHERE onboard_activity_id=? AND cruise_id=?)",Boolean.class,id,cruiseId));
            case EXCURSION -> Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e JOIN \"CruiseStop\" s USING(cruise_stop_id) JOIN \"Itinerary\" i USING(itinerary_id) WHERE e.shore_excursion_id=? AND i.cruise_id=?)",Boolean.class,id,cruiseId));
            case SERVICE -> Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"Service\" WHERE service_id=?)",Boolean.class,id));
        };
    }
    private boolean configurationReady(DepartureCruisePackageBenefit binding, UUID cruiseId) {
        if (binding.getOnboardActivityId() != null) {
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" a WHERE a.onboard_activity_id=? AND a.cruise_id=? AND a.catalog_entry=false AND a.status IN ('PLANNED','OPEN') AND a.end_time>now() AND a.capacity>0)",
                    Boolean.class, binding.getOnboardActivityId(), cruiseId));
        }
        if (binding.getShoreExcursionId() != null) {
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e WHERE e.shore_excursion_id=? AND e.status IN ('PLANNED','OPEN') AND e.planned_return_time>now() AND e.maximum_capacity>0)",
                    Boolean.class, binding.getShoreExcursionId()));
        }
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "Service" s WHERE s.service_id=? AND s.status='ACTIVE'
                  AND (NOT s.requires_schedule OR EXISTS(SELECT 1 FROM "ServiceSchedule" w
                    LEFT JOIN "CruiseStop" p USING(cruise_stop_id) LEFT JOIN "Itinerary" i USING(itinerary_id)
                    WHERE w.service_id=s.service_id AND (w.cruise_id=? OR i.cruise_id=?) AND w.status IN ('PLANNED','OPEN') AND w.ends_at>now()
                      AND w.capacity>0)))
                """, Boolean.class, binding.getServiceId(), cruiseId, cruiseId));
    }

    private boolean available(DepartureCruisePackageBenefit binding,UUID cruiseId) {
        if(binding.getOnboardActivityId()!=null) return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" a WHERE a.onboard_activity_id=? AND a.cruise_id=? AND a.status='OPEN' AND a.end_time>now() AND a.capacity>COALESCE((SELECT sum(r.quantity) FROM \"Registration\" r WHERE r.onboard_activity_id=a.onboard_activity_id AND r.status IN ('PENDING','CONFIRMED')),0))",Boolean.class,binding.getOnboardActivityId(),cruiseId));
        if(binding.getShoreExcursionId()!=null) return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e WHERE e.shore_excursion_id=? AND e.status='OPEN' AND e.planned_return_time>now() AND e.maximum_capacity>COALESCE((SELECT sum(r.quantity) FROM \"Registration\" r WHERE r.shore_excursion_id=e.shore_excursion_id AND r.status IN ('PENDING','CONFIRMED')),0))",Boolean.class,binding.getShoreExcursionId()));
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "Service" s WHERE s.service_id=? AND s.status='ACTIVE'
                  AND (s.requires_schedule OR s.capacity IS NULL OR s.capacity>COALESCE((SELECT sum(r.quantity) FROM "ServiceRequest" r
                    WHERE r.service_id=s.service_id AND r.status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')),0))
                  AND (NOT s.requires_schedule OR EXISTS(SELECT 1 FROM "ServiceSchedule" w
                    LEFT JOIN "CruiseStop" p USING(cruise_stop_id) LEFT JOIN "Itinerary" i USING(itinerary_id)
                    WHERE w.service_id=s.service_id AND (w.cruise_id=? OR i.cruise_id=?) AND w.status='OPEN' AND w.ends_at>now()
                      AND w.capacity>COALESCE((SELECT sum(r.quantity) FROM "ServiceRequest" r WHERE r.service_schedule_id=w.service_schedule_id
                        AND r.status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')),0))))
                """,Boolean.class,binding.getServiceId(),cruiseId,cruiseId));
    }
    private ResourceType resourceType(CruisePackageBenefit b) { return b.getOnboardActivityId()!=null?ResourceType.ACTIVITY:b.getShoreExcursionId()!=null?ResourceType.EXCURSION:ResourceType.SERVICE; }
    private UUID resourceId(CruisePackageBenefit b) { return b.getOnboardActivityId()!=null?b.getOnboardActivityId():b.getShoreExcursionId()!=null?b.getShoreExcursionId():b.getServiceId(); }
    private UUID maker() { return actor(Role.ACTIVITY_SERVICE_MANAGER,"TOUR_PACKAGE_MANAGE"); }
    private CasmsPrincipal templateAuthor() {
        maker();
        var principal = currentPrincipal();
        if (!principal.hasAuthority("SHIP_READ"))
            throw new BusinessException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Không có quyền xem tàu để tạo mẫu gói.");
        return principal;
    }
    private CasmsPrincipal currentPrincipal() {
        return (CasmsPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
    private void requireSourceCabinTypes(UUID shipId, List<CabinType> types, CasmsPrincipal author) {
        if (shipId==null || types==null || types.isEmpty() || types.stream().anyMatch(Objects::isNull))
            fail("FARE_SOURCE_CABIN_REQUIRED","Chọn tàu và ít nhất một hạng cabin có sẵn trên tàu.");
        if (new HashSet<>(types).size()!=types.size())
            fail("FARE_CATEGORY_DUPLICATE","Hạng cabin bị chọn trùng.");
        cabinMappings.requireVisibleShip(shipId, author);
        cabinMappings.lockShip(shipId);
        var supported = cabinMappings.structuralCabinTypes(shipId).stream().map(ShipCabinType::type).toList();
        if (!supported.containsAll(types))
            fail("FARE_CABIN_TYPE_NOT_ON_SHIP","Một hạng cabin đã chọn không còn trên tàu. Tải lại danh sách và chọn lại.");
    }
    private static String cabinTypeName(CabinType type) {
        return switch (type) {
            case INTERIOR -> "Phòng trong";
            case OCEAN_VIEW -> "Phòng hướng biển";
            case BALCONY -> "Phòng có ban công";
            case SUITE -> "Phòng Suite";
        };
    }
    private UUID checker() { return actor(Role.OPERATIONS_MANAGER,"CRUISE_PRICING_APPROVE"); }
    private UUID actor(Role role,String permission) {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(!hasActor(role,permission))
            throw new BusinessException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Không có quyền thao tác gói vé.");
        return ((CasmsPrincipal)auth.getPrincipal()).getUserId();
    }
    private boolean hasActor(Role role,String permission) {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        return auth!=null&&auth.isAuthenticated()&&auth.getPrincipal() instanceof CasmsPrincipal principal
                &&principal.hasRole(role)&&auth.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
    }
    private void requireRead() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof CasmsPrincipal principal)
                ||List.of(Role.ACTIVITY_SERVICE_MANAGER,Role.OPERATIONS_MANAGER,Role.CRUISE_MANAGER,Role.BOOKING_AGENT).stream().noneMatch(principal::hasRole)
                ||auth.getAuthorities().stream().noneMatch(a -> Set.of("TOUR_PACKAGE_MANAGE","CRUISE_READ","CRUISE_PRICING_APPROVE","BOOKING_READ").contains(a.getAuthority())))
            throw new BusinessException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Không có quyền xem cấu hình gói vé.");
    }
    private void fail(String code,String message) { throw new BusinessException(code,message); }
}
