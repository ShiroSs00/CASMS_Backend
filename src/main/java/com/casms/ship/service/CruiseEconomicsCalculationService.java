package com.casms.ship.service;

import com.casms.servicepackage.service.CruiseServiceBundleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Single canonical automatic economics calculation engine for CASMS (ECO-01..ECO-10).
 * Server-derived results for:
 * - Service package revenue, voucher discounts, fulfillment cost, and contribution
 * - Automatic ancillary revenue (menu + configured standalone items, zero double-counting)
 * - Unified VND cost reconciliation (fixed + variable)
 * - Automatic break-even and minimumOperationalPassengers
 * - Deterministic calculationEvidence and SHA-256 calculationFingerprint
 */
@Service
@Transactional(readOnly = true)
public class CruiseEconomicsCalculationService {

    public static final String CALCULATION_MODE_AUTOMATIC = "AUTOMATIC";
    public static final String FORMULA_VERSION = "ECO-AUTO-V1";
    public static final String TARGET_BASIS_BREAK_EVEN = "BREAK_EVEN";
    public static final String CALCULATION_METHOD_LINEAR = "LINEAR_CONTRIBUTION_V1";
    public static final String BREAK_EVEN_NOTE =
            "Điểm hòa vốn được tính tự động từ cơ cấu phòng, gói dịch vụ, doanh thu phụ trợ và chi phí cố định/biến đổi hiện hành.";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ApprovedProgramPriceService approvedPrices;

    @Autowired
    public CruiseEconomicsCalculationService(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            ApprovedProgramPriceService approvedPrices) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.approvedPrices = approvedPrices != null ? approvedPrices : new ApprovedProgramPriceService(jdbc);
    }

    public CruiseEconomicsCalculationService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this(jdbc, mapper, new ApprovedProgramPriceService(jdbc));
    }

    // --- Canonical Economics Records ---

    public record PackageComponentBreakdown(
            String kind,
            UUID resourceId,
            UUID occurrenceId,
            String resourceName,
            int entitlementQuantity,
            String unitCode,
            BigDecimal unitSalePriceVnd,
            BigDecimal lineGrossPriceVnd,
            BigDecimal unitFulfillmentCostVnd,
            BigDecimal lineFulfillmentCostVnd,
            String priceBasis,
            String costBasis,
            List<String> blockers) {}

    public record PackageEconomicsItem(
            UUID packageId,
            String packageCode,
            String packageName,
            String status,
            long commercialRevision,
            String currency,
            BigDecimal grossPriceVnd,
            String voucherType,
            BigDecimal voucherValue,
            boolean requiresVoucherCode,
            BigDecimal standardVoucherDiscountVnd,
            BigDecimal discountedVoucherDiscountVnd,
            BigDecimal voucherDiscountVnd,
            BigDecimal netRevenueVnd,
            BigDecimal discountedNetRevenueVnd,
            BigDecimal fulfillmentCostVnd,
            BigDecimal contributionVnd,
            BigDecimal contributionMarginPercent,
            Integer maxSaleQuantity,
            int allocatedScenarioCount,
            String priceBasis,
            String costBasis,
            String calculationStatus,
            List<PackageComponentBreakdown> componentBreakdown,
            List<String> blockers) {}

    public record PackageScenarioSummary(
            int eligiblePackageCount,
            int scenarioPackageCount,
            int feasiblePackageCount,
            BigDecimal averagePackageNetRevenueVnd,
            BigDecimal averagePackageFulfillmentCostVnd,
            BigDecimal averagePackageContributionVnd,
            BigDecimal packageRevenueVnd,
            BigDecimal packageCostVnd,
            BigDecimal packageContributionVnd,
            String packagePriceBasis,
            String calculationStatus,
            List<PackageEconomicsItem> packageBreakdown,
            List<String> blockers) {}

    public record AncillaryEconomicsItem(
            UUID resourceId,
            String resourceType,
            String resourceName,
            String quantityBasis,
            int projectedQuantity,
            Long priceRevision,
            BigDecimal unitSalePriceVnd,
            BigDecimal netRevenueVnd,
            BigDecimal costVnd,
            List<String> blockers) {}

    public record AncillaryScenarioSummary(
            BigDecimal ancillaryRevenueVnd,
            BigDecimal ancillaryRevenuePerPassengerVnd,
            BigDecimal menuRevenueVnd,
            BigDecimal nonMenuAncillaryRevenueVnd,
            List<AncillaryEconomicsItem> ancillaryBreakdown,
            List<String> blockers) {}

    public record UnifiedCostAggregation(
            boolean incomplete,
            long missingBasisCount,
            BigDecimal totalFixedVnd,
            BigDecimal totalVariableVnd,
            BigDecimal totalCostVnd,
            BigDecimal projectedMenuRevenueVnd,
            List<CruisePreparationService.CostGroupTotal> groups,
            List<AncillaryEconomicsItem> menuAncillaryItems,
            List<String> costLineRevisions) {}

    public record BreakEvenSummary(
            String status,
            Integer expectedPassengerCount,
            Integer breakEvenPassengers,
            Integer minimumOperationalPassengers,
            BigDecimal targetProfitVnd,
            String targetBasis,
            BigDecimal minimumRequiredRevenueVnd,
            BigDecimal projectedProfitVnd,
            Integer passengerGap,
            BigDecimal minimumPassengerRatio,
            String calculationMethod,
            List<String> blockers) {}

    public record CalculationEvidence(
            String formulaVersion,
            Long cruiseRevision,
            String cruiseStatus,
            Integer expectedPassengerCount,
            Map<String, Integer> forecastRoomsByType,
            Integer plannedRoomsTotal,
            Integer plannedRoomMaxCapacity,
            Integer shipAvailableCapacity,
            BigDecimal derivedAvgOccupancy,
            int eligiblePackageCount,
            int scenarioPackageCount,
            int feasiblePackageCount,
            List<String> packageRevisions,
            List<String> costLineRevisions,
            String taxTreatment,
            List<String> ancillaryQuantitySources,
            List<String> missingSourceFields) {}

    public record CanonicalEconomicsResult(
            String calculationMode,
            String calculationStatus,
            String cruiseStatus,
            Long cruiseRevision,
            Integer expectedPassengerCount,
            Integer shipAvailableCapacity,
            CruisePreparationService.RoomMixEvaluation roomMix,
            BigDecimal roomRevenueVnd,
            PackageScenarioSummary packages,
            AncillaryScenarioSummary ancillary,
            UnifiedCostAggregation costs,
            BigDecimal totalRevenueVnd,
            BigDecimal variablePerPassengerVnd,
            BigDecimal contributionPerPassengerVnd,
            BigDecimal requiredAverageNetVnd,
            BigDecimal projectedProfitVnd,
            BigDecimal profitMarginPercent,
            BreakEvenSummary breakEven,
            CalculationEvidence calculationEvidence,
            String calculationFingerprint,
            List<String> blockers) {}

    // --- Core Entry Point ---

    public CanonicalEconomicsResult calculate(
            UUID cruiseId,
            Map<String, Integer> plannedRoomsByType,
            Map<String, CruisePreparationService.CabinTypeForecastLimit> cabinLimits) {

        var metaRows = jdbc.queryForList("""
                SELECT c.expected_passenger_count, c.sale_currency, c.planned_scope,
                       c.status::text AS cruise_status, c.revision,
                       c.departure_datetime, c.return_datetime
                FROM "Cruise" c
                WHERE c.cruise_id = ?
                """, cruiseId);

        if (metaRows.isEmpty()) {
            return emptyIncompleteResult(null, null, null, List.of("CRUISE_NOT_FOUND"));
        }

        var meta = metaRows.getFirst();
        Integer passengers = meta.get("expected_passenger_count") == null
                ? null : ((Number) meta.get("expected_passenger_count")).intValue();
        String saleCurrency = meta.get("sale_currency") == null ? "" : String.valueOf(meta.get("sale_currency")).trim();
        String plannedScope = meta.get("planned_scope") == null ? "" : String.valueOf(meta.get("planned_scope")).trim();
        String cruiseStatus = meta.get("cruise_status") == null ? "DRAFT" : String.valueOf(meta.get("cruise_status")).trim();
        Long cruiseRevision = meta.get("revision") == null ? 0L : ((Number) meta.get("revision")).longValue();
        Instant referenceInstant = toInstant(meta.get("departure_datetime"));
        if (referenceInstant == null) {
            referenceInstant = Instant.now();
        }

        int shipAvailableCapacity = cabinLimits == null ? 0 : cabinLimits.values().stream()
                .mapToInt(limit -> limit.maxCapacityFor(limit.availableRooms()))
                .sum();

        List<String> blockers = new ArrayList<>();
        List<String> missingSourceFields = new ArrayList<>();

        // 1. Unified cost aggregation (fixed + variable + menu items)
        UnifiedCostAggregation costs = aggregateCruiseCostsVnd(cruiseId, passengers);
        if (costs.incomplete()) {
            blockers.add("ECONOMICS_COST_BASIS_INCOMPLETE");
            missingSourceFields.add("COST_BASIS(" + costs.missingBasisCount() + ")");
        }

        // 2. Room mix & room revenue
        var mixEval = CruisePreparationService.evaluateRoomMix(plannedRoomsByType, cabinLimits, passengers);
        blockers.addAll(mixEval.blockers());

        BigDecimal roomRevenue = null;
        boolean roomRevenueIncomplete = !mixEval.valid();
        if (mixEval.valid() && mixEval.normalizedRooms() != null) {
            roomRevenue = BigDecimal.ZERO;
            for (var entry : mixEval.normalizedRooms().entrySet()) {
                String cType = entry.getKey();
                int rooms = entry.getValue();
                if (rooms == 0) continue;
                BigDecimal roomRate = resolveCabinRoomRateVnd(cruiseId, cType);
                if (roomRate == null || roomRate.signum() <= 0) {
                    roomRevenueIncomplete = true;
                    blockers.add("CABIN_RATE_MISSING_OR_STALE:" + cType);
                    missingSourceFields.add("CABIN_RATE:" + cType);
                    break;
                }
                roomRevenue = roomRevenue.add(roomRate.multiply(BigDecimal.valueOf(rooms)));
            }
            if (roomRevenue != null) {
                roomRevenue = roundVnd(roomRevenue);
            }
        }

        // 3. Automatic Service Package Economics (ECO-02 & ECO-03)
        PackageScenarioSummary packages = evaluatePackages(cruiseId, passengers, referenceInstant);
        blockers.addAll(packages.blockers());
        for (var pkg : packages.packageBreakdown()) {
            if (!"COMPLETE".equals(pkg.calculationStatus())) {
                missingSourceFields.add("PACKAGE:" + pkg.packageCode());
            }
        }

        // 4. Automatic Ancillary Revenue (ECO-04) — includes menu revenue with zero double-counting
        AncillaryScenarioSummary ancillary = evaluateAncillary(cruiseId, passengers, costs.menuAncillaryItems());
        blockers.addAll(ancillary.blockers());

        // 5. Currency / Scope / Cost completeness checks
        if (!"VND".equals(saleCurrency)) {
            blockers.add("ECONOMICS_CURRENCY_UNSUPPORTED");
        }
        if (!"DOMESTIC".equals(plannedScope)) {
            blockers.add("ECONOMICS_SCOPE_UNSUPPORTED");
        }
        BigDecimal totalFixed = costs.groups().isEmpty() ? null : roundVnd(costs.totalFixedVnd());
        BigDecimal totalVariable = roundVnd(costs.totalVariableVnd());
        BigDecimal totalCost = costs.groups().isEmpty() ? null : roundVnd(costs.totalCostVnd());
        if (totalFixed == null) {
            blockers.add("ECONOMICS_FIXED_COST_REQUIRED");
            missingSourceFields.add("FIXED_COST");
        }

        // 6. Total Revenue (room + package + ancillary; menu is already inside ancillary -> ZERO double-counting)
        boolean packageIncomplete = !"COMPLETE".equals(packages.calculationStatus())
                && !"NO_PACKAGES".equals(packages.calculationStatus());
        BigDecimal totalRevenue = null;
        if (!roomRevenueIncomplete && !packageIncomplete && roomRevenue != null && packages.packageRevenueVnd() != null) {
            totalRevenue = roundVnd(roomRevenue
                    .add(packages.packageRevenueVnd())
                    .add(ancillary.ancillaryRevenueVnd()));
        }

        // 7. Break-even & minimumOperationalPassengers (ECO-06)
        boolean canComputeBreakEven = !costs.incomplete()
                && !roomRevenueIncomplete
                && !packageIncomplete
                && totalRevenue != null
                && totalFixed != null
                && totalCost != null
                && "VND".equals(saleCurrency)
                && "DOMESTIC".equals(plannedScope)
                && passengers != null && passengers > 0;

        BigDecimal variablePerPax = null;
        BigDecimal contributionPerPax = null;
        BigDecimal requiredAvgNet = null;
        BigDecimal projectedProfit = null;
        BigDecimal profitMarginPct = null;
        BreakEvenSummary breakEven;
        String finalStatus;

        if (!canComputeBreakEven) {
            breakEven = new BreakEvenSummary(
                    "INCOMPLETE", passengers, null, null,
                    BigDecimal.ZERO, TARGET_BASIS_BREAK_EVEN,
                    null, null, null, null,
                    CALCULATION_METHOD_LINEAR, List.of());
            finalStatus = "INCOMPLETE";
        } else {
            BigDecimal count = BigDecimal.valueOf(passengers);
            variablePerPax = totalVariable.divide(count, 8, RoundingMode.HALF_UP);
            BigDecimal contributionTotal = totalRevenue.subtract(totalVariable);
            contributionPerPax = contributionTotal.divide(count, 8, RoundingMode.HALF_UP);
            requiredAvgNet = totalCost.divide(count, 8, RoundingMode.HALF_UP);
            // Canonical profit = totalNetRevenue - totalEffectiveOperatingCost (NEVER double-deduct package fulfillment cost)
            projectedProfit = roundVnd(totalRevenue.subtract(totalCost));
            profitMarginPct = totalRevenue.signum() > 0
                    ? projectedProfit.multiply(BigDecimal.valueOf(100)).divide(totalRevenue, 2, RoundingMode.HALF_UP)
                    : null;

            List<String> beBlockers = new ArrayList<>();
            if (contributionTotal.signum() <= 0) {
                beBlockers.add("NO_FINITE_BREAK_EVEN");
                blockers.add("NO_FINITE_BREAK_EVEN");
                breakEven = new BreakEvenSummary(
                        "NO_FINITE_BREAK_EVEN", passengers, null, null,
                        BigDecimal.ZERO, TARGET_BASIS_BREAK_EVEN,
                        null, projectedProfit, null, null,
                        CALCULATION_METHOD_LINEAR, List.copyOf(beBlockers));
                finalStatus = "NO_FINITE_BREAK_EVEN";
            } else {
                BigDecimal targetProfit = BigDecimal.ZERO;
                BigDecimal numerator = totalFixed.add(targetProfit).multiply(count);
                int bePax = Math.max(1, numerator.divide(contributionTotal, 0, RoundingMode.CEILING).intValue());
                Integer minOpPax = bePax;
                BigDecimal minRequiredRev = roundVnd(
                        totalRevenue.multiply(BigDecimal.valueOf(bePax)).divide(count, 0, RoundingMode.CEILING));
                int paxGap = passengers - minOpPax;
                BigDecimal minRatio = BigDecimal.valueOf(minOpPax).divide(count, 4, RoundingMode.HALF_UP);

                boolean exceedsShipCap = shipAvailableCapacity > 0 && bePax > shipAvailableCapacity;
                boolean exceedsPlannedCap = mixEval.totalMaxCapacity() > 0 && bePax > mixEval.totalMaxCapacity();
                String beStatus;
                if (exceedsShipCap || exceedsPlannedCap) {
                    beStatus = "CAPACITY_INFEASIBLE";
                    beBlockers.add("BREAK_EVEN_EXCEEDS_CAPACITY");
                    blockers.add("BREAK_EVEN_EXCEEDS_CAPACITY");
                } else {
                    beStatus = "COMPLETE";
                }
                breakEven = new BreakEvenSummary(
                        beStatus, passengers, bePax, minOpPax,
                        targetProfit, TARGET_BASIS_BREAK_EVEN,
                        minRequiredRev, projectedProfit, paxGap, minRatio,
                        CALCULATION_METHOD_LINEAR, List.copyOf(beBlockers));
                finalStatus = beStatus;
            }
        }

        // 8. Automatic Calculation Evidence & Deterministic Fingerprint (ECO-07)
        List<String> pkgRevisions = packages.packageBreakdown().stream()
                .map(p -> p.packageCode() + ":r" + p.commercialRevision() + ":" + p.status())
                .toList();
        List<String> ancSources = ancillary.ancillaryBreakdown().stream()
                .map(a -> a.resourceType() + ":" + a.quantityBasis())
                .distinct()
                .sorted()
                .toList();
        Map<String, Integer> sortedRooms = mixEval.normalizedRooms() == null
                ? Map.of() : new TreeMap<>(mixEval.normalizedRooms());

        CalculationEvidence evidence = new CalculationEvidence(
                FORMULA_VERSION,
                cruiseRevision,
                cruiseStatus,
                passengers,
                sortedRooms,
                mixEval.totalPlannedRooms(),
                mixEval.totalMaxCapacity(),
                shipAvailableCapacity,
                mixEval.derivedAvgOccupancy(),
                packages.eligiblePackageCount(),
                packages.scenarioPackageCount(),
                packages.feasiblePackageCount(),
                pkgRevisions,
                costs.costLineRevisions(),
                "NET_OF_VAT_VN_TAX_CATALOG",
                ancSources,
                List.copyOf(new LinkedHashSet<>(missingSourceFields)));

        String fingerprint = computeFingerprint(evidence);
        List<String> distinctBlockers = List.copyOf(new LinkedHashSet<>(blockers));

        return new CanonicalEconomicsResult(
                CALCULATION_MODE_AUTOMATIC,
                finalStatus,
                cruiseStatus,
                cruiseRevision,
                passengers,
                shipAvailableCapacity,
                mixEval,
                roomRevenue,
                packages,
                ancillary,
                costs,
                totalRevenue,
                variablePerPax,
                contributionPerPax,
                requiredAvgNet,
                projectedProfit,
                profitMarginPct,
                breakEven,
                evidence,
                fingerprint,
                distinctBlockers);
    }

    // --- ECO-02 & ECO-03: Automatic Service Package Economics ---

    public PackageScenarioSummary evaluatePackages(UUID cruiseId, Integer expectedPassengers, Instant referenceInstant) {
        var pkgRows = jdbc.queryForList("""
                SELECT tp.tour_package_id, tp.package_code, tp.package_name, tp.status::text AS status,
                       COALESCE(tp.commercial_revision, 1) AS commercial_revision,
                       COALESCE(NULLIF(btrim(tp.currency), ''), 'VND') AS currency,
                       tp.price AS stored_price,
                       tp.voucher_type, tp.voucher_value, tp.voucher_code, tp.voucher_max_discount,
                       tp.voucher_valid_from, tp.voucher_valid_to, tp.max_sale_quantity
                FROM "TourPackage" tp
                WHERE tp.owner_cruise_id = ?
                  AND tp.commercial_model = 'SERVICE_BUNDLE'
                  AND tp.status::text IN ('ACTIVE', 'DRAFT')
                ORDER BY tp.package_code ASC, tp.tour_package_id ASC
                """, cruiseId);

        if (pkgRows.isEmpty()) {
            return new PackageScenarioSummary(
                    0, 0, 0,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    "NO_PACKAGES", "NO_PACKAGES", List.of(), List.of());
        }

        boolean hasApprovedPrices = approvedPrices.hasApprovedV3ProgramPrices(cruiseId);
        List<PackageEconomicsItem> rawItems = new ArrayList<>();
        List<String> scenarioBlockers = new ArrayList<>();

        for (var row : pkgRows) {
            UUID pkgId = (UUID) row.get("tour_package_id");
            String pkgCode = String.valueOf(row.get("package_code"));
            String pkgName = String.valueOf(row.get("package_name"));
            String status = String.valueOf(row.get("status"));
            long rev = row.get("commercial_revision") == null ? 1L : ((Number) row.get("commercial_revision")).longValue();
            String currency = String.valueOf(row.get("currency")).trim().toUpperCase(Locale.ROOT);
            BigDecimal storedPrice = (BigDecimal) row.get("stored_price");
            String vTypeStr = row.get("voucher_type") == null ? "NONE" : String.valueOf(row.get("voucher_type")).trim().toUpperCase(Locale.ROOT);
            BigDecimal vVal = (BigDecimal) row.get("voucher_value");
            String vCode = row.get("voucher_code") == null ? null : String.valueOf(row.get("voucher_code")).trim();
            BigDecimal vMax = (BigDecimal) row.get("voucher_max_discount");
            Instant vFrom = toInstant(row.get("voucher_valid_from"));
            Instant vTo = toInstant(row.get("voucher_valid_to"));
            Integer maxSaleQty = row.get("max_sale_quantity") == null ? null : ((Number) row.get("max_sale_quantity")).intValue();

            List<String> pkgBlockers = new ArrayList<>();
            if (!"VND".equals(currency)) {
                pkgBlockers.add("PACKAGE_CURRENCY_UNSUPPORTED:" + pkgCode);
            }

            List<PackageComponentBreakdown> components = loadPackageComponentsWithCost(cruiseId, pkgId, hasApprovedPrices);
            BigDecimal grossPrice;
            BigDecimal fulfillmentCost = BigDecimal.ZERO;
            String priceBasis;
            String costBasis = "COMPONENT_DERIVED";
            boolean incomplete = false;

            if (components.isEmpty()) {
                if (storedPrice != null && storedPrice.signum() > 0) {
                    grossPrice = roundVnd(storedPrice);
                    priceBasis = "STORED_PACKAGE_PRICE";
                    costBasis = "NO_COMPONENTS";
                } else {
                    grossPrice = null;
                    priceBasis = "MISSING";
                    costBasis = "MISSING";
                    incomplete = true;
                    pkgBlockers.add("PACKAGE_COMPONENTS_MISSING:" + pkgCode);
                }
            } else {
                BigDecimal sumGross = BigDecimal.ZERO;
                boolean allApproved = true;
                boolean anyUnassignedCost = false;
                for (var comp : components) {
                    if (!comp.blockers().isEmpty() || comp.lineGrossPriceVnd() == null) {
                        incomplete = true;
                        pkgBlockers.addAll(comp.blockers());
                    } else {
                        sumGross = sumGross.add(comp.lineGrossPriceVnd());
                    }
                    if (!"APPROVED_PROGRAM_PRICE".equals(comp.priceBasis())) {
                        allApproved = false;
                    }
                    if (comp.lineFulfillmentCostVnd() != null) {
                        fulfillmentCost = fulfillmentCost.add(comp.lineFulfillmentCostVnd());
                    }
                    if ("UNASSIGNED".equals(comp.costBasis())) {
                        anyUnassignedCost = true;
                    }
                }
                grossPrice = incomplete ? null : roundVnd(sumGross);
                fulfillmentCost = roundVnd(fulfillmentCost);
                priceBasis = incomplete ? "MISSING" : (allApproved ? "APPROVED_PROGRAM_PRICE" : "PROPOSED_PROGRAM_PRICE");
                costBasis = anyUnassignedCost ? "PARTIAL_CONTRACT_COST" : "CONTRACT_DERIVED";
            }

            boolean requiresCode = vCode != null && !vCode.isBlank();
            CruiseServiceBundleService.VoucherType vType;
            try {
                vType = CruiseServiceBundleService.VoucherType.valueOf(vTypeStr);
            } catch (IllegalArgumentException ex) {
                vType = CruiseServiceBundleService.VoucherType.NONE;
            }

            BigDecimal discountedVoucherDisc = BigDecimal.ZERO;
            BigDecimal standardVoucherDisc = BigDecimal.ZERO;
            BigDecimal netRevenue = null;
            BigDecimal discountedNetRevenue = null;
            BigDecimal contribution = null;
            BigDecimal contributionMarginPct = null;

            if (!incomplete && grossPrice != null) {
                BigDecimal computedDisc = computeVoucherDiscount(grossPrice, vType, vVal, vMax, vFrom, vTo, referenceInstant);
                discountedVoucherDisc = computedDisc;
                // Code-required voucher: standard scenario does NOT assume 100% redemption
                standardVoucherDisc = requiresCode ? BigDecimal.ZERO : computedDisc;
                netRevenue = roundVnd(grossPrice.subtract(standardVoucherDisc).max(BigDecimal.ZERO));
                discountedNetRevenue = roundVnd(grossPrice.subtract(discountedVoucherDisc).max(BigDecimal.ZERO));
                // Allow negative contribution (NEVER clamp to zero!)
                contribution = roundVnd(netRevenue.subtract(fulfillmentCost));
                if (netRevenue.signum() > 0) {
                    contributionMarginPct = contribution.multiply(BigDecimal.valueOf(100))
                            .divide(netRevenue, 2, RoundingMode.HALF_UP);
                }
            }

            String calcStatus = incomplete || !pkgBlockers.isEmpty() ? "INCOMPLETE" : "COMPLETE";
            scenarioBlockers.addAll(pkgBlockers);
            rawItems.add(new PackageEconomicsItem(
                    pkgId, pkgCode, pkgName, status, rev, currency,
                    grossPrice, vType.name(), vVal, requiresCode,
                    standardVoucherDisc, discountedVoucherDisc, standardVoucherDisc,
                    netRevenue, discountedNetRevenue, fulfillmentCost, contribution, contributionMarginPct,
                    maxSaleQty, 0, priceBasis, costBasis, calcStatus, components, List.copyOf(pkgBlockers)));
        }

        int eligibleCount = rawItems.size();
        // ECO-03: scenarioPackageCount = expectedPassengerCount when eligible packages exist (NEVER pax * N, NEVER rooms)
        int scenarioPackageCount = (eligibleCount > 0 && expectedPassengers != null && expectedPassengers > 0)
                ? expectedPassengers : 0;

        // Deterministic equal integer distribution respecting max_sale_quantity
        int[] allocated = distributeEqually(scenarioPackageCount, rawItems);
        int feasiblePackageCount = 0;
        List<PackageEconomicsItem> finalItems = new ArrayList<>(eligibleCount);
        for (int i = 0; i < eligibleCount; i++) {
            feasiblePackageCount += allocated[i];
            var it = rawItems.get(i);
            finalItems.add(new PackageEconomicsItem(
                    it.packageId(), it.packageCode(), it.packageName(), it.status(), it.commercialRevision(),
                    it.currency(), it.grossPriceVnd(), it.voucherType(), it.voucherValue(), it.requiresVoucherCode(),
                    it.standardVoucherDiscountVnd(), it.discountedVoucherDiscountVnd(), it.voucherDiscountVnd(),
                    it.netRevenueVnd(), it.discountedNetRevenueVnd(), it.fulfillmentCostVnd(),
                    it.contributionVnd(), it.contributionMarginPercent(), it.maxSaleQuantity(),
                    allocated[i], it.priceBasis(), it.costBasis(), it.calculationStatus(),
                    it.componentBreakdown(), it.blockers()));
        }

        if (scenarioPackageCount > 0 && feasiblePackageCount < scenarioPackageCount) {
            scenarioBlockers.add("PACKAGE_CAPACITY_INFEASIBLE");
        }

        boolean anyIncomplete = finalItems.stream().anyMatch(i -> !"COMPLETE".equals(i.calculationStatus()));
        if (anyIncomplete) {
            return new PackageScenarioSummary(
                    eligibleCount, scenarioPackageCount, feasiblePackageCount,
                    null, null, null,
                    null, null, null,
                    "INCOMPLETE", "INCOMPLETE", finalItems, List.copyOf(new LinkedHashSet<>(scenarioBlockers)));
        }

        BigDecimal n = BigDecimal.valueOf(eligibleCount);
        BigDecimal sumUnitNet = BigDecimal.ZERO;
        BigDecimal sumUnitCost = BigDecimal.ZERO;
        BigDecimal sumUnitContrib = BigDecimal.ZERO;
        BigDecimal totalPkgRev = BigDecimal.ZERO;
        BigDecimal totalPkgCost = BigDecimal.ZERO;

        for (var it : finalItems) {
            sumUnitNet = sumUnitNet.add(it.netRevenueVnd());
            sumUnitCost = sumUnitCost.add(it.fulfillmentCostVnd());
            sumUnitContrib = sumUnitContrib.add(it.contributionVnd());
            BigDecimal qty = BigDecimal.valueOf(it.allocatedScenarioCount());
            totalPkgRev = totalPkgRev.add(it.netRevenueVnd().multiply(qty));
            totalPkgCost = totalPkgCost.add(it.fulfillmentCostVnd().multiply(qty));
        }

        BigDecimal avgNet = sumUnitNet.divide(n, 0, RoundingMode.HALF_UP);
        BigDecimal avgCost = sumUnitCost.divide(n, 0, RoundingMode.HALF_UP);
        BigDecimal avgContrib = sumUnitContrib.divide(n, 0, RoundingMode.HALF_UP);
        totalPkgRev = roundVnd(totalPkgRev);
        totalPkgCost = roundVnd(totalPkgCost);
        BigDecimal totalPkgContrib = roundVnd(totalPkgRev.subtract(totalPkgCost));

        String basis = eligibleCount == 1 ? "SINGLE_ELIGIBLE_BUNDLE" : "EQUAL_SPLIT_ELIGIBLE_BUNDLES";
        String status = (scenarioPackageCount > 0 && feasiblePackageCount < scenarioPackageCount)
                ? "CAPACITY_INFEASIBLE" : "COMPLETE";

        return new PackageScenarioSummary(
                eligibleCount, scenarioPackageCount, feasiblePackageCount,
                avgNet, avgCost, avgContrib,
                totalPkgRev, totalPkgCost, totalPkgContrib,
                basis, status, finalItems, List.copyOf(new LinkedHashSet<>(scenarioBlockers)));
    }

    private List<PackageComponentBreakdown> loadPackageComponentsWithCost(
            UUID cruiseId, UUID packageId, boolean hasApprovedPrices) {
        List<PackageComponentBreakdown> out = new ArrayList<>();

        // 1. Service components
        var svcRows = jdbc.queryForList("""
                SELECT tps.service_id, tps.source_schedule_id, tps.quantity_limit, tps.unit_code,
                       s.service_name, s.price AS catalog_price, COALESCE(s.currency_code, 'VND') AS catalog_currency,
                       w.proposed_sale_amount, w.proposed_sale_currency
                FROM "TourPackageService" tps
                JOIN "Service" s USING (service_id)
                LEFT JOIN "ServiceSchedule" w ON w.service_schedule_id = tps.source_schedule_id
                WHERE tps.tour_package_id = ?
                ORDER BY s.service_name, tps.service_id
                """, packageId);
        for (var r : svcRows) {
            UUID svcId = (UUID) r.get("service_id");
            UUID schId = (UUID) r.get("source_schedule_id");
            String name = String.valueOf(r.get("service_name"));
            int qty = r.get("quantity_limit") == null ? 1 : Math.max(1, ((Number) r.get("quantity_limit")).intValue());
            String unit = r.get("unit_code") == null ? "UNIT" : String.valueOf(r.get("unit_code"));
            List<String> cBlockers = new ArrayList<>();

            BigDecimal unitPrice = null;
            String currency = null;
            String priceBasis = "MISSING";

            var approved = schId != null
                    ? approvedPrices.resolveServiceSchedulePrice(cruiseId, schId)
                    : approvedPrices.resolveSingleServicePrice(cruiseId, svcId);
            if (approved.isPresent()) {
                unitPrice = approved.get().amount();
                currency = approved.get().currency();
                unit = approved.get().unitCode();
                priceBasis = "APPROVED_PROGRAM_PRICE";
            } else if (!hasApprovedPrices) {
                BigDecimal prop = (BigDecimal) r.get("proposed_sale_amount");
                if (prop != null && prop.signum() >= 0) {
                    unitPrice = prop;
                    currency = r.get("proposed_sale_currency") == null ? "VND" : String.valueOf(r.get("proposed_sale_currency")).trim();
                    priceBasis = "PROPOSED_PROGRAM_PRICE";
                } else {
                    unitPrice = (BigDecimal) r.get("catalog_price");
                    currency = String.valueOf(r.get("catalog_currency")).trim();
                    priceBasis = "CATALOG_REFERENCE_PRICE";
                }
            }

            if (unitPrice == null || unitPrice.signum() < 0 || currency == null || !"VND".equalsIgnoreCase(currency)) {
                cBlockers.add("PACKAGE_COMPONENT_PRICE_MISSING:SERVICE:" + svcId);
            }
            BigDecimal lineGross = cBlockers.isEmpty() ? roundVnd(unitPrice.multiply(BigDecimal.valueOf(qty))) : null;

            // Resolve variable per-unit fulfillment cost from CruiseSupplyAssignment
            var costRes = resolveComponentUnitFulfillmentCost(cruiseId, "SERVICE", svcId, schId);
            BigDecimal lineCost = costRes.unitCost() != null ? roundVnd(costRes.unitCost().multiply(BigDecimal.valueOf(qty))) : BigDecimal.ZERO;

            out.add(new PackageComponentBreakdown(
                    "SERVICE", svcId, schId, name, qty, unit,
                    unitPrice, lineGross, costRes.unitCost(), lineCost,
                    priceBasis, costRes.costBasis(), List.copyOf(cBlockers)));
        }

        // 2. Activity components
        var actRows = jdbc.queryForList("""
                SELECT tpa.onboard_activity_id, tpa.quantity_limit, tpa.unit_code,
                       a.activity_name, a.price, COALESCE(a.currency_code, 'VND') AS currency_code,
                       COALESCE(a.internal_guidance_source, false) AS internal_guidance
                FROM "TourPackageActivity" tpa
                JOIN "OnboardActivity" a USING (onboard_activity_id)
                WHERE tpa.tour_package_id = ?
                ORDER BY a.activity_name, tpa.onboard_activity_id
                """, packageId);
        for (var r : actRows) {
            UUID actId = (UUID) r.get("onboard_activity_id");
            String name = String.valueOf(r.get("activity_name"));
            int qty = r.get("quantity_limit") == null ? 1 : Math.max(1, ((Number) r.get("quantity_limit")).intValue());
            String unit = r.get("unit_code") == null ? "PERSON" : String.valueOf(r.get("unit_code"));
            boolean internalGuidance = Boolean.TRUE.equals(r.get("internal_guidance"));
            List<String> cBlockers = new ArrayList<>();

            BigDecimal unitPrice = null;
            String currency = null;
            String priceBasis = "MISSING";

            var approved = approvedPrices.findByOccurrence(cruiseId, "ACTIVITY", actId);
            if (approved.isPresent()) {
                unitPrice = approved.get().amount();
                currency = approved.get().currency();
                priceBasis = "APPROVED_PROGRAM_PRICE";
            } else if (!hasApprovedPrices) {
                unitPrice = (BigDecimal) r.get("price");
                currency = String.valueOf(r.get("currency_code")).trim();
                priceBasis = "PROPOSED_PROGRAM_PRICE";
            }

            if (unitPrice == null || unitPrice.signum() < 0 || currency == null || !"VND".equalsIgnoreCase(currency)) {
                cBlockers.add("PACKAGE_COMPONENT_PRICE_MISSING:ACTIVITY:" + actId);
            }
            BigDecimal lineGross = cBlockers.isEmpty() ? roundVnd(unitPrice.multiply(BigDecimal.valueOf(qty))) : null;

            ComponentCostResolution costRes = internalGuidance
                    ? new ComponentCostResolution(BigDecimal.ZERO, "INTERNAL_GUIDANCE")
                    : resolveComponentUnitFulfillmentCost(cruiseId, "ACTIVITY", actId, actId);
            BigDecimal lineCost = costRes.unitCost() != null ? roundVnd(costRes.unitCost().multiply(BigDecimal.valueOf(qty))) : BigDecimal.ZERO;

            out.add(new PackageComponentBreakdown(
                    "ACTIVITY", actId, actId, name, qty, unit,
                    unitPrice, lineGross, costRes.unitCost(), lineCost,
                    priceBasis, costRes.costBasis(), List.copyOf(cBlockers)));
        }
        return out;
    }

    private record ComponentCostResolution(BigDecimal unitCost, String costBasis) {}

    private ComponentCostResolution resolveComponentUnitFulfillmentCost(
            UUID cruiseId, String kind, UUID resourceId, UUID occurrenceId) {
        List<Map<String, Object>> rows;
        if ("SERVICE".equals(kind)) {
            rows = jdbc.queryForList("""
                    SELECT a.unit_cost_snapshot, a.currency,
                           COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS unit_snapshot
                    FROM "CruiseSupplyAssignment" a
                    WHERE a.cruise_id = ? AND a.status IN ('DRAFT', 'CONFIRMED')
                      AND ((?::uuid IS NOT NULL AND a.service_schedule_id = ?::uuid) OR a.service_id = ?)
                    ORDER BY (a.service_schedule_id = ?::uuid) DESC NULLS LAST, a.created_at DESC
                    LIMIT 1
                    """, cruiseId, occurrenceId, occurrenceId, resourceId, occurrenceId);
        } else {
            rows = jdbc.queryForList("""
                    SELECT a.unit_cost_snapshot, a.currency,
                           COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS unit_snapshot
                    FROM "CruiseSupplyAssignment" a
                    WHERE a.cruise_id = ? AND a.status IN ('DRAFT', 'CONFIRMED')
                      AND a.activity_id = ?
                    ORDER BY a.created_at DESC
                    LIMIT 1
                    """, cruiseId, occurrenceId);
        }
        if (rows.isEmpty()) {
            return new ComponentCostResolution(BigDecimal.ZERO, "UNASSIGNED");
        }
        var r = rows.getFirst();
        BigDecimal uc = (BigDecimal) r.get("unit_cost_snapshot");
        String cur = r.get("currency") == null ? "" : String.valueOf(r.get("currency")).trim();
        String unit = r.get("unit_snapshot") == null ? "" : String.valueOf(r.get("unit_snapshot")).trim().toUpperCase(Locale.ROOT);
        if (uc == null || !"VND".equalsIgnoreCase(cur)) {
            return new ComponentCostResolution(BigDecimal.ZERO, "UNASSIGNED");
        }
        boolean isPerPersonUnit = "PERSON".equals(unit) || "PAX".equals(unit) || "PERSON_TRIP".equals(unit) || "UNIT".equals(unit);
        if (isPerPersonUnit) {
            return new ComponentCostResolution(roundVnd(uc), "CONTRACT_PER_UNIT");
        }
        // Fixed trip/session supply cost is already accounted in fixed operating costs
        return new ComponentCostResolution(BigDecimal.ZERO, "INCLUDED_IN_FIXED_SUPPLY");
    }

    public static BigDecimal computeVoucherDiscount(
            BigDecimal gross,
            CruiseServiceBundleService.VoucherType type,
            BigDecimal value,
            BigDecimal maxDiscount,
            Instant validFrom,
            Instant validTo,
            Instant referenceInstant) {
        if (gross == null || gross.signum() <= 0 || type == null
                || type == CruiseServiceBundleService.VoucherType.NONE
                || value == null || value.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        Instant ref = referenceInstant != null ? referenceInstant : Instant.now();
        if ((validFrom != null && ref.isBefore(validFrom)) || (validTo != null && ref.isAfter(validTo))) {
            return BigDecimal.ZERO;
        }
        BigDecimal raw;
        if (type == CruiseServiceBundleService.VoucherType.PERCENT) {
            raw = gross.multiply(value).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
        } else {
            raw = value.setScale(0, RoundingMode.HALF_UP);
        }
        if (maxDiscount != null && maxDiscount.signum() > 0 && raw.compareTo(maxDiscount) > 0) {
            raw = maxDiscount.setScale(0, RoundingMode.HALF_UP);
        }
        if (raw.compareTo(gross) > 0) {
            return gross.setScale(0, RoundingMode.HALF_UP);
        }
        return raw.max(BigDecimal.ZERO);
    }

    private static int[] distributeEqually(int totalToAllocate, List<PackageEconomicsItem> items) {
        int n = items.size();
        int[] alloc = new int[n];
        if (n == 0 || totalToAllocate <= 0) {
            return alloc;
        }
        int[] cap = new int[n];
        for (int i = 0; i < n; i++) {
            Integer maxQ = items.get(i).maxSaleQuantity();
            cap[i] = (maxQ != null && maxQ > 0) ? maxQ : Integer.MAX_VALUE;
        }
        int remaining = totalToAllocate;
        while (remaining > 0) {
            int openCount = 0;
            for (int i = 0; i < n; i++) {
                if (alloc[i] < cap[i]) openCount++;
            }
            if (openCount == 0) break;
            int share = remaining / openCount;
            int extra = remaining % openCount;
            int allocatedThisRound = 0;
            for (int i = 0; i < n && remaining > 0; i++) {
                int avail = cap[i] - alloc[i];
                if (avail <= 0) continue;
                int want = share + (extra > 0 ? 1 : 0);
                if (extra > 0) extra--;
                if (want == 0) want = 1;
                int give = Math.min(avail, Math.min(want, remaining));
                alloc[i] += give;
                remaining -= give;
                allocatedThisRound += give;
            }
            if (allocatedThisRound == 0) break;
        }
        return alloc;
    }

    // --- ECO-04: Automatic Ancillary Revenue ---

    private AncillaryScenarioSummary evaluateAncillary(
            UUID cruiseId,
            Integer expectedPassengers,
            List<AncillaryEconomicsItem> menuAncillaryItems) {

        List<AncillaryEconomicsItem> items = new ArrayList<>();
        List<String> blockers = new ArrayList<>();

        BigDecimal menuRev = BigDecimal.ZERO;
        if (menuAncillaryItems != null) {
            for (var m : menuAncillaryItems) {
                items.add(m);
                if (m.netRevenueVnd() != null) {
                    menuRev = menuRev.add(m.netRevenueVnd());
                }
                blockers.addAll(m.blockers());
            }
        }
        menuRev = roundVnd(menuRev);

        // Optional paid shore excursions with explicit planned/contracted PAX quantity (NEVER fabricate utilization %)
        BigDecimal nonMenuRev = BigDecimal.ZERO;
        boolean hasApproved = approvedPrices.hasApprovedV3ProgramPrices(cruiseId);
        var excursionRows = jdbc.queryForList("""
                SELECT se.shore_excursion_id, se.excursion_name, se.price,
                       COALESCE(se.currency_code, 'VND') AS currency_code,
                       a.quantity, a.unit_cost_snapshot,
                       COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS unit_snapshot
                FROM "ShoreExcursion" se
                JOIN "CruiseSupplyAssignment" a
                  ON a.cruise_id = se.cruise_id
                 AND a.excursion_id = se.shore_excursion_id
                 AND a.status IN ('DRAFT', 'CONFIRMED')
                WHERE se.cruise_id = ?
                  AND se.status <> 'CANCELLED'
                  AND a.quantity IS NOT NULL AND a.quantity > 0
                ORDER BY se.excursion_name, se.shore_excursion_id
                """, cruiseId);
        for (var er : excursionRows) {
            String unit = er.get("unit_snapshot") == null ? "" : String.valueOf(er.get("unit_snapshot")).trim().toUpperCase(Locale.ROOT);
            if (!"PERSON".equals(unit) && !"PAX".equals(unit) && !"PERSON_TRIP".equals(unit)) {
                continue; // Fixed charter/vehicle quantity is not a passenger ticket count
            }
            UUID excId = (UUID) er.get("shore_excursion_id");
            String name = String.valueOf(er.get("excursion_name"));
            int qty = ((Number) er.get("quantity")).intValue();
            BigDecimal salePrice = (BigDecimal) er.get("price");
            String cur = String.valueOf(er.get("currency_code")).trim();
            Long priceRev = null;
            if (hasApproved) {
                var ap = approvedPrices.findByOccurrence(cruiseId, "SHORE_EXCURSION", excId);
                if (ap.isPresent()) {
                    salePrice = ap.get().amount();
                    cur = ap.get().currency();
                    priceRev = ap.get().approvalRevision();
                }
            }
            if (salePrice == null || salePrice.signum() <= 0 || !"VND".equalsIgnoreCase(cur)) {
                continue; // Complimentary or unpriced excursion does not generate fabricated revenue
            }
            BigDecimal lineNet = roundVnd(salePrice.multiply(BigDecimal.valueOf(qty)));
            BigDecimal unitCost = (BigDecimal) er.get("unit_cost_snapshot");
            BigDecimal lineCost = unitCost != null ? roundVnd(unitCost.multiply(BigDecimal.valueOf(qty))) : BigDecimal.ZERO;
            nonMenuRev = nonMenuRev.add(lineNet);
            items.add(new AncillaryEconomicsItem(
                    excId, "SHORE_EXCURSION", name, "SUPPLY_CONTRACT_PAX_QUANTITY",
                    qty, priceRev, roundVnd(salePrice), lineNet, lineCost, List.of()));
        }

        nonMenuRev = roundVnd(nonMenuRev);
        BigDecimal totalAncillary = roundVnd(menuRev.add(nonMenuRev));
        BigDecimal perPax = (expectedPassengers != null && expectedPassengers > 0)
                ? totalAncillary.divide(BigDecimal.valueOf(expectedPassengers), 0, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        return new AncillaryScenarioSummary(
                totalAncillary, perPax, menuRev, nonMenuRev, items, List.copyOf(new LinkedHashSet<>(blockers)));
    }

    // --- ECO-05: Unified VND Cost Aggregation ---

    /**
     * Single unified VND cost aggregation shared by supplyCosts() and economicsForecast().
     * Guarantees sum(groups) == totalCostVnd == totalFixedVnd + totalVariableVnd on the same assumptions.
     */
    public UnifiedCostAggregation aggregateCruiseCostsVnd(UUID cruiseId, Integer passengers) {
        Map<String, BigDecimal> fixedByGroup = new LinkedHashMap<>();
        Map<String, BigDecimal> varByGroup = new LinkedHashMap<>();
        Map<String, Long> countByGroup = new LinkedHashMap<>();
        Set<UUID> activeSupplyIds = new java.util.HashSet<>();
        Set<String> allInWorkforceGroups = new java.util.HashSet<>();
        List<AncillaryEconomicsItem> menuAncillaryItems = new ArrayList<>();
        List<String> costLineRevisions = new ArrayList<>();
        long missingBasis = 0;
        BigDecimal projectedMenuNetRevenue = BigDecimal.ZERO;

        // 1. Supply assignments (workforce teams, individual workforce, services, activities, shore tours)
        var supplyRows = jdbc.queryForList("""
                SELECT a.assignment_id, a.currency,
                       COALESCE(a.workforce_cost_component_snapshot, a.cost_component_snapshot) AS cost_component_snapshot,
                       COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS unit_snapshot,
                       a.workforce_position, a.workforce_team_id,
                       COALESCE(a.workforce_group_snapshot, t.team_type) AS team_type,
                       a.service_schedule_id, a.activity_id, a.excursion_id,
                       a.quantity, a.unit_cost_snapshot,
                       (a.quantity * a.unit_cost_snapshot) AS amt
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "SupplierWorkforceTeam" t ON t.team_id=a.workforce_team_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                """, cruiseId);
        for (var r : supplyRows) {
            UUID aId = (UUID) r.get("assignment_id");
            if (aId != null) activeSupplyIds.add(aId);
            String cur = r.get("currency") == null ? "" : String.valueOf(r.get("currency")).trim();
            if (r.get("unit_cost_snapshot") == null || r.get("cost_component_snapshot") == null
                    || r.get("quantity") == null || !"VND".equals(cur)) {
                missingBasis++;
                continue;
            }
            BigDecimal amt = (BigDecimal) r.get("amt");
            if (amt == null) {
                missingBasis++;
                continue;
            }

            String comp = String.valueOf(r.get("cost_component_snapshot"));
            String unit = r.get("unit_snapshot") == null ? "" : String.valueOf(r.get("unit_snapshot")).toUpperCase(Locale.ROOT);
            String teamType = r.get("team_type") == null ? null : String.valueOf(r.get("team_type")).toUpperCase(Locale.ROOT);
            String wfPos = r.get("workforce_position") == null ? null : String.valueOf(r.get("workforce_position")).trim().toUpperCase(Locale.ROOT);
            boolean isWorkforce = teamType != null || wfPos != null || r.get("workforce_team_id") != null;

            String group;
            if ("HOUSEKEEPING".equals(teamType)
                    || (wfPos != null && (wfPos.contains("HOUSEKEEP") || "LAUNDRY".equals(wfPos)))) {
                group = "HOUSEKEEPING";
            } else if (isWorkforce) {
                group = "SHIP_CREW";
            } else if (r.get("service_schedule_id") != null) {
                group = "SERVICE";
            } else if (r.get("activity_id") != null) {
                group = "ACTIVITY";
            } else if (r.get("excursion_id") != null) {
                group = "SHORE_TOUR";
            } else {
                group = "OTHER";
            }
            if (isWorkforce && "ALL_IN".equalsIgnoreCase(comp)) {
                allInWorkforceGroups.add(group);
            }
            boolean isVariable = !isWorkforce && ("PERSON".equals(unit) || "PAX".equals(unit) || "PERSON_TRIP".equals(unit));
            if (isVariable) {
                varByGroup.merge(group, amt, BigDecimal::add);
            } else {
                fixedByGroup.merge(group, amt, BigDecimal::add);
            }
            countByGroup.merge(group, 1L, Long::sum);
        }

        // 2. Menu goods COGS & projected net menu revenue — COGS excluded ONLY when offering sets menu_goods_included_in_contract = true.
        var menuRows = jdbc.queryForList("""
                SELECT mi.selection_id, mi.planned_quantity, mi.stock_limit,
                       mi.unit_cost_snapshot_vnd, mi.proposed_sale_amount_vnd,
                       mi.revision AS selection_revision,
                       smi.display_name, smi.tax_code, smi.tax_included,
                       COALESCE(o.menu_goods_included_in_contract, false) AS included_in_contract,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date
                FROM "CruiseSupplierMenuItem" mi
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id=mi.supply_assignment_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierMenuItem" smi ON smi.menu_item_id=mi.menu_item_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                  AND mi.status IN ('DRAFT','CONFIRMED')
                ORDER BY smi.display_name, mi.selection_id
                """, cruiseId);
        for (var mr : menuRows) {
            UUID selectionId = (UUID) mr.get("selection_id");
            String displayName = mr.get("display_name") == null ? "Menu Item" : String.valueOf(mr.get("display_name"));
            Long selRev = mr.get("selection_revision") == null ? 1L : ((Number) mr.get("selection_revision")).longValue();
            Integer plannedQty = mr.get("planned_quantity") == null ? null : ((Number) mr.get("planned_quantity")).intValue();
            Integer stockLimit = mr.get("stock_limit") == null ? null : ((Number) mr.get("stock_limit")).intValue();
            BigDecimal unitCost = (BigDecimal) mr.get("unit_cost_snapshot_vnd");
            BigDecimal salePrice = (BigDecimal) mr.get("proposed_sale_amount_vnd");
            boolean includedInContract = Boolean.TRUE.equals(mr.get("included_in_contract"));
            if (plannedQty == null || plannedQty < 0 || (!includedInContract && unitCost == null)
                    || salePrice == null || salePrice.signum() < 0) {
                missingBasis++;
                continue;
            }
            if (stockLimit != null && plannedQty > stockLimit) {
                missingBasis++;
                continue;
            }
            if (plannedQty > 0) {
                BigDecimal lineCost = BigDecimal.ZERO;
                if (!includedInContract) {
                    lineCost = unitCost.multiply(BigDecimal.valueOf(plannedQty));
                    varByGroup.merge("MENU_GOODS", lineCost, BigDecimal::add);
                    countByGroup.merge("MENU_GOODS", 1L, Long::sum);
                }
                BigDecimal netUnitSale = salePrice;
                if (Boolean.TRUE.equals(mr.get("tax_included"))) {
                    String tc = mr.get("tax_code") == null || String.valueOf(mr.get("tax_code")).isBlank()
                            ? "VAT_STANDARD" : String.valueOf(mr.get("tax_code")).trim();
                    Object depObj = mr.get("dep_date");
                    java.sql.Date effDate = depObj instanceof java.sql.Date d
                            ? d : java.sql.Date.valueOf(java.time.LocalDate.now());
                    BigDecimal rate = jdbc.queryForList("""
                            SELECT rate FROM "TaxRateCatalog"
                            WHERE active AND country_code='VN' AND tax_code=?
                              AND effective_from <= ? AND (effective_to IS NULL OR ? < effective_to)
                            ORDER BY effective_from DESC LIMIT 1
                            """, BigDecimal.class, tc, effDate, effDate).stream().findFirst().orElse(null);
                    if (rate == null) {
                        missingBasis++;
                        continue;
                    }
                    netUnitSale = salePrice.divide(BigDecimal.ONE.add(rate), 4, RoundingMode.HALF_UP);
                }
                BigDecimal lineNetRev = roundVnd(netUnitSale.multiply(BigDecimal.valueOf(plannedQty)));
                projectedMenuNetRevenue = projectedMenuNetRevenue.add(lineNetRev);
                menuAncillaryItems.add(new AncillaryEconomicsItem(
                        selectionId, "MENU_ITEM", displayName, "MENU_PLANNED_QUANTITY",
                        plannedQty, selRev, roundVnd(netUnitSale), lineNetRev, roundVnd(lineCost), List.of()));
            }
        }

        // 3. Manual CruiseCostLine rows — latest revision per line_key, excluding CANCELLED/SUPERSEDED and pass-through
        boolean hasManualInsurance = false;
        var manualLines = jdbc.queryForList("""
                WITH latest AS (
                    SELECT DISTINCT ON (line_key) line_key, revision, status, basis, category, supply_assignment_id, estimated_vnd
                    FROM "CruiseCostLine" WHERE cruise_id=? ORDER BY line_key, revision DESC
                )
                SELECT line_key, revision, basis, upper(COALESCE(category,'OTHER')) AS cat, supply_assignment_id, estimated_vnd
                FROM latest WHERE status IN ('DRAFT','APPROVED')
                ORDER BY line_key
                """, cruiseId);
        for (var ml : manualLines) {
            String cat = String.valueOf(ml.get("cat"));
            if (cat.contains("PASS_THROUGH") || cat.contains("PASSENGER_FEE")) continue;
            BigDecimal est = (BigDecimal) ml.get("estimated_vnd");
            if (est == null) {
                missingBasis++;
                continue;
            }
            UUID linkedSupply = (UUID) ml.get("supply_assignment_id");
            if (linkedSupply != null && activeSupplyIds.contains(linkedSupply)) {
                continue; // Exact supply_assignment_id deduplication
            }
            String group = switch (cat) {
                case "VESSEL" -> "VESSEL";
                case "FUEL", "MOVEMENT" -> "FUEL_MOVEMENT";
                case "PORT", "BERTH", "AGENCY" -> "PORT_BERTH_AGENCY";
                case "COMPANY_STAFF", "INTERNAL_STAFF" -> "COMPANY_STAFF";
                case "INSURANCE" -> "INSURANCE";
                case "HOUSEKEEPING" -> "HOUSEKEEPING";
                case "CREW", "CAPTAIN", "SHIP_CREW" -> "SHIP_CREW";
                case "SERVICE" -> "SERVICE";
                case "ACTIVITY" -> "ACTIVITY";
                case "SHORE", "SHORE_TOUR" -> "SHORE_TOUR";
                case "MENU_GOODS" -> "MENU_GOODS";
                default -> "OTHER";
            };
            if ("INSURANCE".equals(group)) hasManualInsurance = true;
            if (allInWorkforceGroups.contains(group)) {
                continue; // Avoid double-counting manual workforce line already covered by ALL_IN contract
            }
            costLineRevisions.add(ml.get("line_key") + ":r" + ml.get("revision"));
            String basis = String.valueOf(ml.get("basis"));
            if ("VARIABLE".equalsIgnoreCase(basis)) {
                varByGroup.merge(group, est, BigDecimal::add);
            } else {
                fixedByGroup.merge(group, est, BigDecimal::add);
            }
            countByGroup.merge(group, 1L, Long::sum);
        }

        // 4. Confirmed baseline insurance automatically aggregated into INSURANCE group if not already entered manually
        if (!hasManualInsurance && passengers != null && passengers > 0) {
            var insRows = jdbc.queryForList("""
                    SELECT i.premium_per_person_day_vnd, c.departure_datetime, c.return_datetime
                    FROM "CruiseInsuranceSelection" i
                    JOIN "Cruise" c ON c.cruise_id=i.cruise_id
                    WHERE i.cruise_id=? AND i.coverage_kind='BASELINE' AND i.status='CONFIRMED'
                    ORDER BY i.revision DESC LIMIT 1
                    """, cruiseId);
            if (!insRows.isEmpty()) {
                BigDecimal prem = (BigDecimal) insRows.getFirst().get("premium_per_person_day_vnd");
                if (prem != null && prem.signum() > 0) {
                    int days = CruiseSupplierWorkforceService.computeChargeableDays(
                            toOffsetDateTime(insRows.getFirst().get("departure_datetime")),
                            toOffsetDateTime(insRows.getFirst().get("return_datetime")));
                    BigDecimal insCost = prem.multiply(BigDecimal.valueOf(days)).multiply(BigDecimal.valueOf(passengers));
                    varByGroup.merge("INSURANCE", insCost, BigDecimal::add);
                    countByGroup.merge("INSURANCE", 1L, Long::sum);
                }
            }
        }

        // 5. Draft-only EconomicsReferenceRate budget fallback for unassigned services & external activities
        var cruiseMeta = jdbc.queryForList("""
                SELECT status::text AS status, COALESCE(planned_scope, 'DOMESTIC') AS planned_scope,
                       COALESCE(expected_passenger_count, 0) AS expected_pax,
                       departure_datetime, return_datetime,
                       (departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date
                FROM "Cruise" WHERE cruise_id=?
                """, cruiseId);
        if (!cruiseMeta.isEmpty() && "DRAFT".equals(String.valueOf(cruiseMeta.getFirst().get("status")))) {
            var cm = cruiseMeta.getFirst();
            String scope = String.valueOf(cm.get("planned_scope"));
            java.sql.Date depDate = cm.get("dep_date") instanceof java.sql.Date d
                    ? d : java.sql.Date.valueOf(java.time.LocalDate.now());
            java.sql.Date retDate = cm.get("ret_date") instanceof java.sql.Date d ? d : depDate;
            int tripDays = CruiseSupplierWorkforceService.computeChargeableDays(
                    toOffsetDateTime(cm.get("departure_datetime")),
                    toOffsetDateTime(cm.get("return_datetime")));
            int expectedPax = cm.get("expected_pax") == null ? 0 : ((Number) cm.get("expected_pax")).intValue();
            int paxBasis = (passengers != null && passengers > 0) ? passengers : (expectedPax > 0 ? expectedPax : 1);

            var unassignedServices = jdbc.queryForList("""
                    SELECT ss.service_schedule_id, ss.service_id
                    FROM "ServiceSchedule" ss
                    WHERE ss.cruise_id=? AND ss.cruise_stop_id IS NULL AND ss.operational_window_id IS NULL
                      AND ss.status<>'CANCELLED'
                      AND NOT EXISTS (
                          SELECT 1 FROM "CruiseSupplyAssignment" a
                          WHERE a.cruise_id=ss.cruise_id AND a.service_schedule_id=ss.service_schedule_id
                            AND a.status IN ('DRAFT','CONFIRMED')
                      )
                    """, cruiseId);
            for (var us : unassignedServices) {
                UUID sid = (UUID) us.get("service_id");
                var rateRows = jdbc.queryForList("""
                        SELECT unit, unit_cost, basis FROM "EconomicsReferenceRate"
                        WHERE service_id=? AND status IN ('APPROVED','ESTIMATE')
                          AND scope IN (?, 'ALL')
                          AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                        ORDER BY (status='APPROVED') DESC, (scope=?) DESC, effective_from DESC
                        LIMIT 1
                        """, sid, scope, depDate, retDate, scope);
                if (rateRows.isEmpty()) continue;
                var rr = rateRows.getFirst();
                BigDecimal unitCost = (BigDecimal) rr.get("unit_cost");
                String unit = String.valueOf(rr.get("unit"));
                String basis = String.valueOf(rr.get("basis"));
                if (unitCost == null) continue;
                BigDecimal qty = "PERSON_DAY".equalsIgnoreCase(unit)
                        ? BigDecimal.valueOf((long) paxBasis * tripDays)
                        : ("VARIABLE".equalsIgnoreCase(basis) ? BigDecimal.valueOf(paxBasis) : BigDecimal.ONE);
                BigDecimal amt = unitCost.multiply(qty);
                if ("VARIABLE".equalsIgnoreCase(basis)) {
                    varByGroup.merge("SERVICE", amt, BigDecimal::add);
                } else {
                    fixedByGroup.merge("SERVICE", amt, BigDecimal::add);
                }
                countByGroup.merge("SERVICE", 1L, Long::sum);
            }

            var unassignedActivities = jdbc.queryForList("""
                    SELECT a.onboard_activity_id, a.source_activity_id,
                           COALESCE(a.internal_guidance_source, false) AS internal_guidance
                    FROM "OnboardActivity" a
                    WHERE a.cruise_id=? AND NOT a.catalog_entry AND a.status<>'CANCELLED'
                      AND NOT EXISTS (
                          SELECT 1 FROM "CruiseSupplyAssignment" sa
                          WHERE sa.cruise_id=a.cruise_id AND sa.activity_id=a.onboard_activity_id
                            AND sa.status IN ('DRAFT','CONFIRMED')
                      )
                    """, cruiseId);
            for (var ua : unassignedActivities) {
                if (Boolean.TRUE.equals(ua.get("internal_guidance"))) continue;
                UUID defId = (UUID) ua.get("source_activity_id");
                if (defId == null) continue;
                var rateRows = jdbc.queryForList("""
                        SELECT unit, unit_cost, basis FROM "EconomicsReferenceRate"
                        WHERE activity_id=? AND status IN ('APPROVED','ESTIMATE')
                          AND scope IN (?, 'ALL')
                          AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                        ORDER BY (status='APPROVED') DESC, (scope=?) DESC, effective_from DESC
                        LIMIT 1
                        """, defId, scope, depDate, retDate, scope);
                if (rateRows.isEmpty()) continue;
                var rr = rateRows.getFirst();
                BigDecimal unitCost = (BigDecimal) rr.get("unit_cost");
                String basis = String.valueOf(rr.get("basis"));
                if (unitCost == null) continue;
                if ("VARIABLE".equalsIgnoreCase(basis)) {
                    varByGroup.merge("ACTIVITY", unitCost.multiply(BigDecimal.valueOf(paxBasis)), BigDecimal::add);
                } else {
                    fixedByGroup.merge("ACTIVITY", unitCost, BigDecimal::add);
                }
                countByGroup.merge("ACTIVITY", 1L, Long::sum);
            }
        }

        // Build unified groups + totals
        Set<String> allGroups = new LinkedHashSet<>();
        allGroups.addAll(fixedByGroup.keySet());
        allGroups.addAll(varByGroup.keySet());
        BigDecimal totalFixed = BigDecimal.ZERO;
        BigDecimal totalVar = BigDecimal.ZERO;
        List<CruisePreparationService.CostGroupTotal> groups = new ArrayList<>();
        for (String g : allGroups) {
            BigDecimal f = roundVnd(fixedByGroup.getOrDefault(g, BigDecimal.ZERO));
            BigDecimal v = roundVnd(varByGroup.getOrDefault(g, BigDecimal.ZERO));
            BigDecimal sum = f.add(v);
            totalFixed = totalFixed.add(f);
            totalVar = totalVar.add(v);
            groups.add(new CruisePreparationService.CostGroupTotal(g, sum, countByGroup.getOrDefault(g, 0L), f, v));
        }
        return new UnifiedCostAggregation(
                missingBasis > 0, missingBasis,
                roundVnd(totalFixed), roundVnd(totalVar), roundVnd(totalFixed.add(totalVar)),
                roundVnd(projectedMenuNetRevenue), groups, menuAncillaryItems, List.copyOf(costLineRevisions));
    }

    // --- Helpers ---

    private BigDecimal resolveCabinRoomRateVnd(UUID cruiseId, String cabinType) {
        return jdbc.queryForList("""
                WITH calc AS (
                    SELECT
                        CASE
                            WHEN i.start_date IS NOT NULL AND i.end_date IS NOT NULL AND i.end_date > i.start_date
                                THEN (i.end_date - i.start_date)::int
                            WHEN c.departure_datetime IS NOT NULL AND c.return_datetime IS NOT NULL
                                 AND (c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                     > (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                THEN ((c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                      - (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::int
                            ELSE NULL
                        END AS nights,
                        r.amount_vnd,
                        p.proposed_vnd,
                        p.revision IS NOT NULL AS has_prop,
                        p.ship_id AS prop_ship_id,
                        c.ship_id AS cur_ship_id,
                        p.nights AS prop_nights,
                        p.nightly_reference_vnd AS prop_ref_vnd
                    FROM "Cruise" c
                    LEFT JOIN "Itinerary" i ON i.cruise_id = c.cruise_id
                    LEFT JOIN "CruiseRoomPriceProposal" p ON p.cruise_id = c.cruise_id AND p.cabin_type::text = ?
                    LEFT JOIN "CabinNightlyBaseRate" r ON r.cabin_type::text = ?
                    WHERE c.cruise_id = ?
                )
                SELECT CASE
                    WHEN nights IS NULL OR nights <= 0 OR amount_vnd IS NULL OR amount_vnd <= 0 THEN NULL
                    WHEN has_prop AND (prop_ship_id IS DISTINCT FROM cur_ship_id
                                       OR prop_nights IS DISTINCT FROM nights
                                       OR prop_ref_vnd IS DISTINCT FROM amount_vnd) THEN NULL
                    ELSE COALESCE(proposed_vnd, amount_vnd * nights)
                END
                FROM calc
                """, BigDecimal.class, cabinType, cabinType, cruiseId).stream().findFirst().orElse(null);
    }

    private String computeFingerprint(CalculationEvidence evidence) {
        try {
            String canonicalJson = mapper.writeValueAsString(evidence);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute economics calculation fingerprint", ex);
        }
    }

    private CanonicalEconomicsResult emptyIncompleteResult(
            Long cruiseRevision, String cruiseStatus, Integer passengers, List<String> blockers) {
        var emptyMix = new CruisePreparationService.RoomMixEvaluation(Map.of(), 0, 0, 0, null, null, blockers);
        var emptyPkg = new PackageScenarioSummary(0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "NO_PACKAGES", "NO_PACKAGES", List.of(), List.of());
        var emptyAnc = new AncillaryScenarioSummary(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of());
        var emptyCosts = new UnifiedCostAggregation(true, 1, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of(), List.of());
        var emptyBe = new BreakEvenSummary("INCOMPLETE", passengers, null, null, BigDecimal.ZERO,
                TARGET_BASIS_BREAK_EVEN, null, null, null, null, CALCULATION_METHOD_LINEAR, blockers);
        var evidence = new CalculationEvidence(FORMULA_VERSION, cruiseRevision, cruiseStatus, passengers, Map.of(),
                0, 0, 0, null, 0, 0, 0, List.of(), List.of(), "NET_OF_VAT_VN_TAX_CATALOG", List.of(), blockers);
        return new CanonicalEconomicsResult(CALCULATION_MODE_AUTOMATIC, "INCOMPLETE", cruiseStatus, cruiseRevision,
                passengers, 0, emptyMix, null, emptyPkg, emptyAnc, emptyCosts, null, null, null, null, null, null,
                emptyBe, evidence, computeFingerprint(evidence), blockers);
    }

    public static BigDecimal roundVnd(BigDecimal value) {
        if (value == null) return null;
        return value.setScale(0, RoundingMode.HALF_UP);
    }

    private static OffsetDateTime toOffsetDateTime(Object value) {
        if (value == null) return null;
        if (value instanceof OffsetDateTime odt) return odt;
        if (value instanceof java.sql.Timestamp ts) return ts.toInstant().atOffset(ZoneOffset.UTC);
        if (value instanceof Instant inst) return inst.atOffset(ZoneOffset.UTC);
        return OffsetDateTime.parse(value.toString());
    }

    private static Instant toInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant inst) return inst;
        if (value instanceof OffsetDateTime odt) return odt.toInstant();
        if (value instanceof java.sql.Timestamp ts) return ts.toInstant();
        return Instant.parse(value.toString());
    }
}
