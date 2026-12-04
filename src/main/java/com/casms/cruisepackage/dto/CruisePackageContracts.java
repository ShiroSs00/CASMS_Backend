package com.casms.cruisepackage.dto;

import com.casms.cruisepackage.entity.*;
import com.casms.ship.enums.CabinType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.casms.cruisepackage.service.CruisePackageCabinMappingService;

public final class CruisePackageContracts {
    private CruisePackageContracts() {}
    public record CreateTemplate(@NotBlank @Size(max=50) String code) {}
    public record CreateTemplateWithVersion(@NotBlank @Size(max=50) String code,
            @NotNull @Valid CreateVersion version) {}
    public record ShipOption(UUID id, String name, String code, Integer totalCapacity) {
        public ShipOption(UUID id, String name) {
            this(id, name, null, null);
        }
    }
    public record ShipCabinItem(String cabinNumber, String deckName, int capacity) {}
    public record ShipCabinType(CabinType type, long count, long totalCapacity, List<ShipCabinItem> cabins) {
        public ShipCabinType(CabinType type, long count) {
            this(type, count, 0L, List.of());
        }
    }
    public record PublishedShipTemplate(UUID templateId, UUID templateVersionId, String name, List<CabinType> cabinTypes) {}
    public enum Inclusion { INCLUDED, LIMITED_INCLUDED, OPTIONAL, NOT_INCLUDED }
    public enum ResourceType { ACTIVITY, EXCURSION, SERVICE }
    public record BenefitInput(@NotNull ResourceType resourceType, @NotNull UUID resourceId,
            @NotNull Inclusion inclusion, @Positive Integer quantityLimit,
            @NotBlank @Size(max=4000) String eligibility,
            @Size(max=30) String usageUnit,@NotNull Boolean requiresReservation,
            @Size(max=20) String usagePolicy,@Size(max=30) String serviceUnitCode,
            Instant usageStartsAt,Instant usageEndsAt) {}
    public record CreateVersion(@NotNull @PositiveOrZero Long expectedTemplateRevision,
            @NotBlank @Size(max=200) String name, @Size(max=10000) String description,
            @NotNull UUID sourceShipId,
            @NotEmpty @Size(max=4) List<@NotNull CabinType> cabinTypes,
            @NotNull @Size(max=200) List<@NotNull @Valid BenefitInput> benefits) {}
    public record Revision(@NotNull @PositiveOrZero Long expectedRevision) {}
    public record OfferInput(@NotNull UUID templateVersionId,
            @NotBlank @Size(max=100) String logicalCategory, @NotNull UUID logicalCategoryId, @NotNull CabinType proposedCabinType,
            @NotNull Instant salesStart, @NotNull Instant salesEnd) {}
    public record UpgradeOffer(@NotNull @PositiveOrZero Long expectedRevision, @NotNull @Valid OfferInput offer) {}
    public record UpdateSalesWindow(@NotNull @PositiveOrZero Long expectedRevision, @NotNull Instant salesStart, @NotNull Instant salesEnd) {}
    public record BindBenefit(@NotNull @PositiveOrZero Long expectedOfferRevision,
            @NotNull UUID benefitId, @NotNull UUID occurrenceId) {}
    public record AutoBindRequest(@NotNull @PositiveOrZero Long expectedOfferRevision) {}
    public record AmbiguousBinding(UUID benefitId, ResourceType resourceType, String code,
            List<UUID> candidateOccurrenceIds) {}
    public record AutoBindResult(OfferView offer, List<UUID> boundBenefitIds, List<UUID> missingBenefitIds,
            List<AmbiguousBinding> ambiguousBindings) {}
    public record ProgramTarget(UUID offerId, long offerRevision, UUID benefitId, String offerName) {}
    public record ProgramTargetRevision(@NotNull UUID offerId, @NotNull @PositiveOrZero Long offerRevision,
            @NotNull UUID benefitId) {}
    public record ProgramItem(ResourceType resourceType, UUID resourceId, String resourceName,
            boolean requiresSchedule, List<ProgramTarget> targets, boolean required) {
        public ProgramItem(ResourceType resourceType, UUID resourceId, String resourceName,
                boolean requiresSchedule, List<ProgramTarget> targets) {
            this(resourceType, resourceId, resourceName, requiresSchedule, targets, true);
        }
    }
    public record ProgramCheck(long cruiseRevision, boolean canUpdate, List<ProgramItem> items) {}
    public record ProgramActivitySchedule(@NotNull Instant startTime, @NotNull Instant endTime,
            @NotBlank @Size(max=250) String location, UUID deckId, UUID cabinId, @Positive Integer capacity,
            @Size(max=255) String meetingPoint, @Positive Integer requiredStaffCount, UUID areaId) {}
    public record ProgramServiceSchedule(@NotNull Instant startsAt, @NotNull Instant endsAt,
            @NotBlank @Size(max=250) String location, @NotNull @Positive Integer capacity,
            @Positive Integer requiredStaffCount, UUID supplierId) {}
    public record ProgramUpdateItem(@NotNull ResourceType resourceType, @NotNull UUID resourceId,
            @NotEmpty @Size(max=200) List<@NotNull @Valid ProgramTargetRevision> targets,
            @Valid ProgramActivitySchedule activitySchedule,
            @Valid ProgramServiceSchedule serviceSchedule, UUID serviceDeckId,
            @Size(max=500) String serviceLocationNote) {}
    public record ProgramUpdate(@NotNull @PositiveOrZero Long expectedCruiseRevision,
            @NotEmpty @Size(max=200) List<@NotNull @Valid ProgramUpdateItem> items) {}
    public record SaleCaps(@NotNull @PositiveOrZero Long expectedOfferRevision,
            @NotNull @Positive Integer maxSaleQuantity, @NotNull @Positive Integer maxCabins) {}
    public record CreatePrice(@NotNull @PositiveOrZero Long expectedOfferRevision,
            @NotNull @DecimalMin("0") @Digits(integer=15,fraction=4) BigDecimal amount) {}
    public record ReviewPrice(@NotNull @PositiveOrZero Long expectedRevision, @Size(max=4000) String reason) {}
    public record Blocker(String code, String message, UUID dependencyId) {}
    public record ResourceOption(UUID id, String name,String unitCode) {
        public ResourceOption(UUID id,String name){this(id,name,null);}
    }
    public record AvailableCruisePackage(UUID cruiseId,CruisePackagePurchaseSelection selection,String currencyCode,String priceUnit) {}
    public record CruisePackageCatalog(UUID cruiseId,boolean fareManaged,List<AvailableCruisePackage> offers) {}
    public record Eligibility(boolean eligible, List<Blocker> blockers) {}
    public record VersionView(CruisePackageTemplateVersion version, List<CruisePackageBenefit> benefits, Map<UUID,String> resourceNames,
            List<CruisePackageCabinMappingService.Category> logicalCategoryReferences,
            String sourceShipName) {}
    public record CruisePackageContext(UUID cruiseId, UUID shipId, String planStatus, boolean canConfigure, boolean canCreatePrice, boolean canReviewPrice, boolean unifiedPackageReview,
            Instant departureDatetime, Instant returnDatetime, Instant bookingOpensAt, Instant bookingClosesAt, String currency) {}
    public record OfferView(DepartureCruisePackage offer, VersionView template, List<DepartureCruisePackageBenefit> bindings, Map<UUID,String> bindingNames, List<DepartureCruisePackagePrice> prices,
            UUID currentApprovedPriceRevisionId, Eligibility eligibility,
            CruisePackageCabinMappingService.Assessment cabinMapping,
            Eligibility preparationEligibility, UUID currentPreparationPriceRevisionId) {
        public OfferView(DepartureCruisePackage offer, VersionView template, List<DepartureCruisePackageBenefit> bindings,
                Map<UUID,String> bindingNames, List<DepartureCruisePackagePrice> prices, UUID currentApprovedPriceRevisionId,
                Eligibility eligibility, CruisePackageCabinMappingService.Assessment cabinMapping,
                Eligibility preparationEligibility) {
            this(offer, template, bindings, bindingNames, prices, currentApprovedPriceRevisionId, eligibility, cabinMapping,
                    preparationEligibility, currentApprovedPriceRevisionId);
        }
        public OfferView(DepartureCruisePackage offer, VersionView template, List<DepartureCruisePackageBenefit> bindings, Map<UUID,String> bindingNames, List<DepartureCruisePackagePrice> prices,
                UUID currentApprovedPriceRevisionId, Eligibility eligibility,
                CruisePackageCabinMappingService.Assessment cabinMapping) {
            this(offer, template, bindings, bindingNames, prices, currentApprovedPriceRevisionId, eligibility, cabinMapping, null);
        }
    }
}
