package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.casms.coreiam.CruiseEconomicsEngine.CabinTypeInput;
import com.casms.coreiam.CruiseEconomicsEngine.EconomicsInput;
import com.casms.coreiam.CruiseEconomicsEngine.OfferingRateInput;
import com.casms.coreiam.CruiseEconomicsEngine.PackageInput;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CruiseEconomicsEngineTest {

    @Test
    void goldenMultiCabinTypeRoomRevenueAndSamePaxDifferentMix() {
        UUID std = UUID.randomUUID();
        UUID dlx = UUID.randomUUID();
        UUID ste = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();

        var cabinTypes = List.of(
                new CabinTypeInput(std, "STD", 10, 1, 2, new BigDecimal("1900000")),
                new CabinTypeInput(dlx, "DLX", 5, 1, 2, new BigDecimal("2000000")),
                new CabinTypeInput(ste, "STE", 2, 1, 2, new BigDecimal("4200000")));

        var pkg = new PackageInput(pkgId, "STD-PKG", List.of(
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("300000"), new BigDecimal("0.20"))));

        // Golden 1: 6 STD + 1 DLX + 1 STE = 11,400,000 + 2,000,000 + 4,200,000 = 17,600,000 VND
        var reportA = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 34, 34, cabinTypes, List.of(pkg),
                new BigDecimal("4000000"), new BigDecimal("1600000"), BigDecimal.ZERO,
                Map.of(std, 6, dlx, 1, ste, 1),
                Map.of(pkgId, 16)));
        assertThat(reportA.statedScenario()).isNotNull();
        assertThat(reportA.statedScenario().feasible()).isTrue();
        assertThat(reportA.statedScenario().projectedRoomRevenueVnd()).isEqualByComparingTo("17600000");
        assertThat(reportA.statedScenario().projectedGrossPackageVnd()).isEqualByComparingTo("4800000");
        assertThat(reportA.statedScenario().projectedCommissionVnd()).isEqualByComparingTo("960000");
        assertThat(reportA.statedScenario().projectedSupplierPayableVnd()).isEqualByComparingTo("3840000");
        // Company revenue = 17,600,000 + 960,000 = 18,560,000 (supplier payable NOT subtracted again!)
        assertThat(reportA.statedScenario().projectedCompanyRevenueVnd()).isEqualByComparingTo("18560000");
        // Profit = 18,560,000 - 5,600,000 = 12,960,000
        assertThat(reportA.statedScenario().projectedProfitVnd()).isEqualByComparingTo("12960000");
        // Actuals are NEVER fabricated in BE04
        assertThat(reportA.actualRevenueVnd()).isNull();
        assertThat(reportA.actualCostVnd()).isNull();
        assertThat(reportA.actualProfitVnd()).isNull();

        // Same passenger count (4 pax) with different cabin mix -> different room revenue!
        var mixCheap = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 34, 34, cabinTypes, List.of(pkg),
                new BigDecimal("4000000"), new BigDecimal("1600000"), BigDecimal.ZERO,
                Map.of(std, 2), Map.of(pkgId, 4)));
        var mixSuite = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 34, 34, cabinTypes, List.of(pkg),
                new BigDecimal("4000000"), new BigDecimal("1600000"), BigDecimal.ZERO,
                Map.of(ste, 2), Map.of(pkgId, 4)));
        assertThat(mixCheap.statedScenario().projectedRoomRevenueVnd()).isEqualByComparingTo("3800000");
        assertThat(mixSuite.statedScenario().projectedRoomRevenueVnd()).isEqualByComparingTo("8400000");
    }

    @Test
    void goldenCommissionAndFixedCostNoDoubleSubtraction() {
        UUID std = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        var off = new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("300000"), new BigDecimal("0.20"));
        var shipFree = new OfferingRateInput(UUID.randomUUID(), "SHIP_INCLUDED", new BigDecimal("999999"), new BigDecimal("0.50"));

        // SHIP_INCLUDED must stay outside commercial package price & commission
        var unit = CruiseEconomicsEngine.computePackageUnit(new PackageInput(pkgId, "PKG1", List.of(off, shipFree)));
        assertThat(unit.unitPriceVnd()).isEqualByComparingTo("300000");
        assertThat(unit.commissionUnitVnd()).isEqualByComparingTo("60000");
        assertThat(unit.supplierPayableUnitVnd()).isEqualByComparingTo("240000");

        // 60 entitlements -> 18,000,000 gross, 3,600,000 commission, 14,400,000 payable
        // Fixed costs: teams 4,000,000 + fuel 1,000,000 + port 500,000 + other 100,000 = 5,600,000
        var report = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 60, 60,
                List.of(new CabinTypeInput(std, "STD", 30, 1, 2, new BigDecimal("1000000"))),
                List.of(new PackageInput(pkgId, "PKG1", List.of(off, shipFree))),
                new BigDecimal("4000000"), new BigDecimal("1600000"), BigDecimal.ZERO,
                Map.of(std, 30), Map.of(pkgId, 60)));

        var sc = report.statedScenario();
        assertThat(sc.projectedRoomRevenueVnd()).isEqualByComparingTo("30000000");
        assertThat(sc.projectedGrossPackageVnd()).isEqualByComparingTo("18000000");
        assertThat(sc.projectedCommissionVnd()).isEqualByComparingTo("3600000");
        assertThat(sc.projectedSupplierPayableVnd()).isEqualByComparingTo("14400000");
        assertThat(sc.projectedCompanyRevenueVnd()).isEqualByComparingTo("33600000");
        assertThat(sc.totalCostVnd()).isEqualByComparingTo("5600000");
        assertThat(sc.projectedProfitVnd()).isEqualByComparingTo("28000000");
    }

    @Test
    void roundingEdgeCasesAndInvalidInputsRejected() {
        UUID pkgId = UUID.randomUUID();
        // HALF_UP rounding: 333,333 * 0.15 = 49,999.95 -> 50,000
        var rounded = CruiseEconomicsEngine.computePackageUnit(new PackageInput(pkgId, "RND", List.of(
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("333333"), new BigDecimal("0.15")))));
        assertThat(rounded.commissionUnitVnd()).isEqualByComparingTo("50000");
        assertThat(rounded.supplierPayableUnitVnd()).isEqualByComparingTo("283333");

        // 0% and 100% commission rates
        var zeroAndFull = CruiseEconomicsEngine.computePackageUnit(new PackageInput(pkgId, "EXT", List.of(
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("500000"), BigDecimal.ZERO),
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("200000"), BigDecimal.ONE))));
        assertThat(zeroAndFull.unitPriceVnd()).isEqualByComparingTo("700000");
        assertThat(zeroAndFull.commissionUnitVnd()).isEqualByComparingTo("200000");
        assertThat(zeroAndFull.supplierPayableUnitVnd()).isEqualByComparingTo("500000");

        // Duplicate offering rejected
        UUID dup = UUID.randomUUID();
        assertThatThrownBy(() -> CruiseEconomicsEngine.computePackageUnit(new PackageInput(pkgId, "DUP", List.of(
                new OfferingRateInput(dup, "SUPPLIER", new BigDecimal("100000"), new BigDecimal("0.10")),
                new OfferingRateInput(dup, "SUPPLIER", new BigDecimal("100000"), new BigDecimal("0.10"))))))
                .isInstanceOf(IllegalArgumentException.class);

        // Non-integer VND rejected
        assertThatThrownBy(() -> CruiseEconomicsEngine.computePackageUnit(new PackageInput(pkgId, "DEC", List.of(
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("100.50"), new BigDecimal("0.10"))))))
                .isInstanceOf(IllegalArgumentException.class);

        // Negative or >1 commission rejected
        assertThatThrownBy(() -> CruiseEconomicsEngine.computePackageUnit(new PackageInput(pkgId, "BAD", List.of(
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("100000"), new BigDecimal("1.05"))))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void breakEvenSeparatesStatedMixFromOptimisticBoundAndFlagsUnreachableOrIncomplete() {
        UUID std = UUID.randomUUID();
        UUID ste = UUID.randomUUID();
        var cabinTypes = List.of(
                new CabinTypeInput(std, "STD", 5, 1, 2, new BigDecimal("1000000")),
                new CabinTypeInput(ste, "STE", 2, 1, 2, new BigDecimal("5000000")));

        // Cost = 5,000,000; Target profit = 0
        // Optimistic: 1 STE room carrying 1 pax -> 5,000,000 revenue -> profit = 0 at 1 pax!
        // Stated (conservative/cheapest-first): 5 STD rooms at 1,000,000 each -> needs 9 pax (5 rooms) to hit 5,000,000!
        var report = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 14, 14, cabinTypes, List.of(),
                new BigDecimal("3000000"), new BigDecimal("2000000"), BigDecimal.ZERO,
                null, null));

        assertThat(report.statedMixBreakEven().feasibilityStatus()).isEqualTo("FEASIBLE");
        assertThat(report.optimisticBreakEven().feasibilityStatus()).isEqualTo("FEASIBLE");
        assertThat(report.optimisticBreakEven().minimumPassengers()).isEqualTo(1);
        assertThat(report.statedMixBreakEven().minimumPassengers()).isGreaterThan(report.optimisticBreakEven().minimumPassengers());
        assertThat(report.occupancyScenarios()).hasSize(4);

        // Unreachable target profit -> UNREACHABLE
        var unreachable = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 14, 14, cabinTypes, List.of(),
                new BigDecimal("3000000"), new BigDecimal("2000000"), new BigDecimal("999000000"),
                null, null));
        assertThat(unreachable.statedMixBreakEven().feasibilityStatus()).isEqualTo("UNREACHABLE");
        assertThat(unreachable.optimisticBreakEven().feasibilityStatus()).isEqualTo("UNREACHABLE");

        // Missing cabin price -> blocker & INCOMPLETE
        var missingPrice = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 14, 14,
                List.of(
                        new CabinTypeInput(std, "STD", 5, 1, 2, new BigDecimal("1000000")),
                        new CabinTypeInput(ste, "STE", 2, 1, 2, null)),
                List.of(),
                new BigDecimal("3000000"), new BigDecimal("2000000"), BigDecimal.ZERO,
                null, null));
        assertThat(missingPrice.blockers()).contains("CABIN_TYPE_PRICE_MISSING:STE");
        assertThat(missingPrice.statedMixBreakEven().feasibilityStatus()).isEqualTo("INCOMPLETE");
    }

    @Test
    void explicitScenarioValidatesInventoryAndOccupancyBounds() {
        UUID std = UUID.randomUUID();
        var cabinTypes = List.of(new CabinTypeInput(std, "STD", 2, 2, 2, new BigDecimal("2000000")));
        UUID pkgId = UUID.randomUUID();
        var pkg = new PackageInput(pkgId, "P1", List.of(
                new OfferingRateInput(UUID.randomUUID(), "SUPPLIER", new BigDecimal("100000"), new BigDecimal("0.10"))));

        // Rooms exceed inventory
        var tooManyRooms = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 4, 4, cabinTypes, List.of(pkg),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                Map.of(std, 3), Map.of(pkgId, 4)));
        assertThat(tooManyRooms.statedScenario().feasible()).isFalse();
        assertThat(tooManyRooms.statedScenario().infeasibilityReason()).isEqualTo("ROOMS_EXCEED_INVENTORY:STD");

        // Passengers below min occupancy (2 rooms * min 2 = 4, supplied 2)
        var belowMin = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 4, 4, cabinTypes, List.of(pkg),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                Map.of(std, 2), Map.of(pkgId, 2)));
        assertThat(belowMin.statedScenario().feasible()).isFalse();
        assertThat(belowMin.statedScenario().infeasibilityReason()).isEqualTo("PASSENGERS_BELOW_MIN_OCCUPANCY");

        // Effective max capacity capped by min(cruiseMax, shipCap, physicalCabins)
        var capped = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 100, 3, cabinTypes, List.of(pkg),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                null, null));
        assertThat(capped.effectiveMaxPassengers()).isEqualTo(3);
    }

    @Test
    void sharedOfferingCapacityEnforcedAcrossPackagesAndMissingPackageAllocationRejected() {
        UUID std = UUID.randomUUID();
        UUID sharedOff = UUID.randomUUID();
        UUID pkgA = UUID.randomUUID();
        UUID pkgB = UUID.randomUUID();

        var cabinTypes = List.of(new CabinTypeInput(std, "STD", 10, 1, 2, new BigDecimal("1000000")));
        var packages = List.of(
                new PackageInput(pkgA, "PKGA", List.of(
                        new OfferingRateInput(sharedOff, "COMMERCIAL", new BigDecimal("500000"), new BigDecimal("0.20")))),
                new PackageInput(pkgB, "PKGB", List.of(
                        new OfferingRateInput(sharedOff, "COMMERCIAL", new BigDecimal("500000"), new BigDecimal("0.20")))));

        // Shared offering limit = 10 pax total across PKGA + PKGB
        // 6 in PKGA + 6 in PKGB = 12 > 10 -> INFEASIBLE!
        var exceeded = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 20, 20, cabinTypes, packages,
                new BigDecimal("2000000"), new BigDecimal("1000000"), BigDecimal.ZERO,
                Map.of(std, 6), Map.of(pkgA, 6, pkgB, 6), Map.of(sharedOff, 10)));
        assertThat(exceeded.statedScenario().feasible()).isFalse();
        assertThat(exceeded.statedScenario().infeasibilityReason()).isEqualTo("OFFERING_CAPACITY_EXCEEDED:" + sharedOff);

        // 5 in PKGA + 5 in PKGB = 10 <= 10 -> FEASIBLE!
        var within = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 20, 20, cabinTypes, packages,
                new BigDecimal("2000000"), new BigDecimal("1000000"), BigDecimal.ZERO,
                Map.of(std, 5), Map.of(pkgA, 5, pkgB, 5), Map.of(sharedOff, 10)));
        assertThat(within.statedScenario().feasible()).isTrue();

        // Missing package allocation when packages exist -> PACKAGE_ALLOCATION_REQUIRED (never silent 0 commission!)
        var missingPkg = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 20, 20, cabinTypes, packages,
                new BigDecimal("2000000"), new BigDecimal("1000000"), BigDecimal.ZERO,
                Map.of(std, 5), null, Map.of(sharedOff, 10)));
        assertThat(missingPkg.statedScenario().feasible()).isFalse();
        assertThat(missingPkg.statedScenario().infeasibilityReason()).isEqualTo("PACKAGE_ALLOCATION_REQUIRED");

        // Break-even cannot claim FEASIBLE beyond shared offering limit (max 2 pax -> max rev 2M + 200k < 10M cost)
        var cappedBe = CruiseEconomicsEngine.evaluate(new EconomicsInput(
                UUID.randomUUID(), 20, 20, cabinTypes, packages,
                new BigDecimal("8000000"), new BigDecimal("2000000"), BigDecimal.ZERO,
                null, null, Map.of(sharedOff, 2)));
        assertThat(cappedBe.statedMixBreakEven().feasibilityStatus()).isEqualTo("UNREACHABLE");
        assertThat(cappedBe.optimisticBreakEven().feasibilityStatus()).isEqualTo("UNREACHABLE");
    }
}
