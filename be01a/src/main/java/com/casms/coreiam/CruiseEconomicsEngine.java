package com.casms.coreiam;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static com.casms.coreiam.CruiseDtos.*;

/**
 * Pure deterministic BE04-C + Multi-Cabin-Type Pricing Economics & Break-Even Engine.
 * All VND currency arithmetic uses BigDecimal scale 0 with HALF_UP rounding on per-offering commission.
 * Never uses average room prices for official revenue, never double-subtracts supplier payables,
 * never fabricates actual revenue/cost/profit (always null in BE04), and never linear-divides
 * total cost by a guessed average revenue per passenger for break-even.
 */
final class CruiseEconomicsEngine {

    record CabinTypeInput(UUID cabinTypeId, String code, int availableRooms,
                          int minOccupancy, int maxOccupancy, BigDecimal roomPriceVnd) {}

    record OfferingRateInput(UUID offeringId, String sourceKind, BigDecimal pricePerPassengerVnd,
                             BigDecimal commissionRate) {}

    record PackageInput(UUID packageId, String code, List<OfferingRateInput> offerings) {}

    record PackageUnitEconomics(UUID packageId, String code, BigDecimal unitPriceVnd,
                                BigDecimal commissionUnitVnd, BigDecimal supplierPayableUnitVnd,
                                List<UUID> commercialOfferingIds) {}

    record EconomicsInput(UUID cruiseId, int cruiseMaxPassengers, int shipOperatingCapacity,
                          List<CabinTypeInput> cabinTypes,
                          List<PackageInput> packages,
                          BigDecimal managementCostVnd,
                          BigDecimal operationCostVnd,
                          BigDecimal targetProfitVnd,
                          Map<UUID, Integer> scenarioRoomsByCabinType,
                          Map<UUID, Integer> scenarioPassengersByPackage,
                          Map<UUID, Integer> offeringVoyageCapacity) {
        EconomicsInput(UUID cruiseId, int cruiseMaxPassengers, int shipOperatingCapacity,
                       List<CabinTypeInput> cabinTypes,
                       List<PackageInput> packages,
                       BigDecimal managementCostVnd,
                       BigDecimal operationCostVnd,
                       BigDecimal targetProfitVnd,
                       Map<UUID, Integer> scenarioRoomsByCabinType,
                       Map<UUID, Integer> scenarioPassengersByPackage) {
            this(cruiseId, cruiseMaxPassengers, shipOperatingCapacity, cabinTypes, packages,
                    managementCostVnd, operationCostVnd, targetProfitVnd,
                    scenarioRoomsByCabinType, scenarioPassengersByPackage, Map.of());
        }
    }

    static PackageUnitEconomics computePackageUnit(PackageInput pkg) {
        if (pkg == null) {
            throw new IllegalArgumentException("Package is required");
        }
        Set<UUID> seen = new LinkedHashSet<>();
        List<UUID> commIds = new ArrayList<>();
        BigDecimal unitPrice = BigDecimal.ZERO;
        BigDecimal commissionUnit = BigDecimal.ZERO;
        for (OfferingRateInput off : pkg.offerings()) {
            if (off == null || off.offeringId() == null || !seen.add(off.offeringId())) {
                throw new IllegalArgumentException("Duplicate or null offering in package");
            }
            if ("SHIP_INCLUDED".equals(off.sourceKind())) {
                continue; // SHIP_INCLUDED stays outside commercial package price
            }
            BigDecimal price = requireVndInteger(off.pricePerPassengerVnd(), "offeringPrice");
            BigDecimal rate = requireCommissionRate(off.commissionRate());
            BigDecimal comm = price.multiply(rate).setScale(0, RoundingMode.HALF_UP);
            unitPrice = unitPrice.add(price);
            commissionUnit = commissionUnit.add(comm);
            commIds.add(off.offeringId());
        }
        BigDecimal payable = unitPrice.subtract(commissionUnit);
        return new PackageUnitEconomics(pkg.packageId(), pkg.code(), unitPrice, commissionUnit, payable, List.copyOf(commIds));
    }

    static CruiseEconomicsReport evaluate(EconomicsInput input) {
        List<String> blockers = new ArrayList<>();
        BigDecimal mgmtCost = input.managementCostVnd() == null
                ? null : requireVndInteger(input.managementCostVnd(), "managementCost");
        BigDecimal opCost = input.operationCostVnd() == null
                ? null : requireVndInteger(input.operationCostVnd(), "operationCost");
        if (mgmtCost == null) blockers.add("MANAGEMENT_COST_MISSING");
        if (opCost == null) blockers.add("OPERATION_COST_MISSING");
        BigDecimal totalCost = (mgmtCost != null && opCost != null) ? mgmtCost.add(opCost) : null;
        BigDecimal targetProfit = input.targetProfitVnd() == null
                ? BigDecimal.ZERO : requireVndIntegerAllowNegative(input.targetProfitVnd(), "targetProfit");

        // Validate cabin types & compute total physical cabin capacity
        int totalAvailableCabinCap = 0;
        List<CabinTypeInput> validTypes = new ArrayList<>();
        Map<UUID, CabinTypeInput> typeById = new LinkedHashMap<>();
        for (CabinTypeInput ct : input.cabinTypes()) {
            if (ct.availableRooms() < 0 || ct.minOccupancy() < 1 || ct.maxOccupancy() < ct.minOccupancy()) {
                throw new IllegalArgumentException("Invalid cabin type capacity");
            }
            if (ct.availableRooms() == 0) continue;
            if (ct.roomPriceVnd() == null || ct.roomPriceVnd().signum() <= 0) {
                blockers.add("CABIN_TYPE_PRICE_MISSING:" + ct.code());
                continue;
            }
            requireVndInteger(ct.roomPriceVnd(), "roomPrice:" + ct.code());
            totalAvailableCabinCap += ct.availableRooms() * ct.maxOccupancy();
            validTypes.add(ct);
            typeById.put(ct.cabinTypeId(), ct);
        }
        if (validTypes.isEmpty()) {
            blockers.add("NO_PRICED_CABINS_AVAILABLE");
        }

        int effectiveMax = Math.max(0, Math.min(input.cruiseMaxPassengers(),
                Math.min(input.shipOperatingCapacity(), totalAvailableCabinCap)));
        if (effectiveMax <= 0) {
            blockers.add("EFFECTIVE_CAPACITY_ZERO");
        }

        // Compute deterministic unit economics for every package
        List<PackageUnitEconomics> pkgUnits = new ArrayList<>();
        Map<UUID, PackageUnitEconomics> pkgById = new LinkedHashMap<>();
        for (PackageInput p : input.packages()) {
            PackageUnitEconomics u = computePackageUnit(p);
            pkgUnits.add(u);
            pkgById.put(u.packageId(), u);
        }

        Map<UUID, Integer> offeringCap = input.offeringVoyageCapacity() == null ? Map.of() : input.offeringVoyageCapacity();

        // Explicit stated scenario (if rooms or packages supplied)
        OccupancyScenario statedScenario = null;
        if (input.scenarioRoomsByCabinType() != null && !input.scenarioRoomsByCabinType().isEmpty()) {
            statedScenario = evaluateExplicitScenario(
                    "STATED_SCENARIO", validTypes, typeById, pkgUnits, pkgById,
                    effectiveMax, totalCost,
                    input.scenarioRoomsByCabinType(), input.scenarioPassengersByPackage(), offeringCap);
        }

        // 40% / 60% / 80% / 100% occupancy scenarios using deterministic stated/cheapest-first room mix
        List<OccupancyScenario> occupancyScenarios = new ArrayList<>();
        PackageUnitEconomics defaultPkg = pkgUnits.isEmpty() ? null : pkgUnits.getFirst();
        PackageUnitEconomics bestCommPkg = pkgUnits.stream()
                .max(Comparator.comparing(PackageUnitEconomics::commissionUnitVnd)
                        .thenComparing(PackageUnitEconomics::code))
                .orElse(null);

        for (int pct : List.of(40, 60, 80, 100)) {
            int pax = effectiveMax <= 0 ? 0
                    : BigDecimal.valueOf(effectiveMax).multiply(BigDecimal.valueOf(pct))
                            .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).intValue();
            occupancyScenarios.add(evaluateOccupancyPoint(
                    pct + "%", pct, pax, validTypes, defaultPkg, totalCost, false, offeringCap));
        }

        // Break-even 1: Stated / conservative mix (cheapest-first room fill + default package)
        BreakEvenResult statedBe = solveBreakEven(
                "STATED_MIX", validTypes, defaultPkg, effectiveMax, totalCost, targetProfit, false, blockers, offeringCap);

        // Break-even 2: Theoretical optimistic lower bound (highest-revenue feasible room allocation + highest-commission package)
        BreakEvenResult optimisticBe = solveBreakEven(
                "OPTIMISTIC_BOUND", validTypes, bestCommPkg, effectiveMax, totalCost, targetProfit, true, blockers, offeringCap);

        return new CruiseEconomicsReport(
                input.cruiseId(),
                effectiveMax,
                mgmtCost,
                opCost,
                totalCost,
                null, // actualRevenueVnd — never fabricated in BE04
                null, // actualCostVnd — never fabricated in BE04
                null, // actualProfitVnd — never fabricated in BE04
                statedScenario,
                List.copyOf(occupancyScenarios),
                statedBe,
                optimisticBe,
                List.copyOf(new LinkedHashSet<>(blockers)));
    }

    private static OccupancyScenario evaluateExplicitScenario(
            String label,
            List<CabinTypeInput> validTypes,
            Map<UUID, CabinTypeInput> typeById,
            List<PackageUnitEconomics> pkgUnits,
            Map<UUID, PackageUnitEconomics> pkgById,
            int effectiveMax,
            BigDecimal totalCost,
            Map<UUID, Integer> roomsByType,
            Map<UUID, Integer> paxByPkg,
            Map<UUID, Integer> offeringCap) {

        Map<String, Integer> allocByCode = new LinkedHashMap<>();
        BigDecimal roomRev = BigDecimal.ZERO;
        int minCap = 0;
        int maxCap = 0;
        for (var e : roomsByType.entrySet()) {
            int count = e.getValue() == null ? 0 : e.getValue();
            if (count < 0) {
                throw new IllegalArgumentException("Negative room count");
            }
            if (count == 0) continue;
            CabinTypeInput ct = typeById.get(e.getKey());
            if (ct == null) {
                return infeasibleScenario(label, 0, 0, totalCost, "CABIN_TYPE_NOT_FOUND_OR_UNPRICED");
            }
            if (count > ct.availableRooms()) {
                return infeasibleScenario(label, 0, 0, totalCost, "ROOMS_EXCEED_INVENTORY:" + ct.code());
            }
            allocByCode.put(ct.code(), count);
            roomRev = roomRev.add(ct.roomPriceVnd().multiply(BigDecimal.valueOf(count)));
            minCap += count * ct.minOccupancy();
            maxCap += count * ct.maxOccupancy();
        }

        int totalPax = 0;
        Map<String, Integer> pkgAlloc = new LinkedHashMap<>();
        Map<UUID, Integer> sharedOfferingUsage = new LinkedHashMap<>();
        BigDecimal grossPkg = BigDecimal.ZERO;
        BigDecimal comm = BigDecimal.ZERO;
        BigDecimal payable = BigDecimal.ZERO;
        if (paxByPkg != null && !paxByPkg.isEmpty()) {
            for (var e : paxByPkg.entrySet()) {
                int pCount = e.getValue() == null ? 0 : e.getValue();
                if (pCount < 0) throw new IllegalArgumentException("Negative package passenger count");
                if (pCount == 0) continue;
                PackageUnitEconomics u = pkgById.get(e.getKey());
                if (u == null) {
                    return infeasibleScenario(label, 0, 0, totalCost, "PACKAGE_NOT_FOUND");
                }
                totalPax += pCount;
                pkgAlloc.put(u.code(), pCount);
                for (UUID offId : u.commercialOfferingIds()) {
                    sharedOfferingUsage.merge(offId, pCount, Integer::sum);
                }
                BigDecimal n = BigDecimal.valueOf(pCount);
                grossPkg = grossPkg.add(u.unitPriceVnd().multiply(n));
                comm = comm.add(u.commissionUnitVnd().multiply(n));
                payable = payable.add(u.supplierPayableUnitVnd().multiply(n));
            }
            // H04-04: Shared offering capacity across ALL packages using the same offering
            for (var usage : sharedOfferingUsage.entrySet()) {
                Integer limit = offeringCap.get(usage.getKey());
                if (limit != null && usage.getValue() > limit) {
                    return infeasibleScenario(label, 0, totalPax, totalCost, "OFFERING_CAPACITY_EXCEEDED:" + usage.getKey());
                }
            }
        } else {
            if (!pkgUnits.isEmpty() && maxCap > 0) {
                return infeasibleScenario(label, 0, 0, totalCost, "PACKAGE_ALLOCATION_REQUIRED");
            }
            totalPax = Math.min(maxCap, effectiveMax);
        }

        if (totalPax > effectiveMax || totalPax > maxCap) {
            return infeasibleScenario(label, 0, totalPax, totalCost, "PASSENGERS_EXCEED_CAPACITY");
        }
        if (totalPax < minCap) {
            return infeasibleScenario(label, 0, totalPax, totalCost, "PASSENGERS_BELOW_MIN_OCCUPANCY");
        }

        BigDecimal companyRev = roomRev.add(comm);
        BigDecimal profit = totalCost == null ? null : companyRev.subtract(totalCost);
        int pct = effectiveMax > 0 ? Math.round((totalPax * 100f) / effectiveMax) : 0;
        return new OccupancyScenario(label, pct, totalPax, totalCost != null, allocByCode, pkgAlloc,
                roomRev, grossPkg, comm, payable, companyRev, totalCost, profit,
                totalCost == null ? "COST_INCOMPLETE" : null);
    }

    private static BreakEvenResult solveBreakEven(
            String basis,
            List<CabinTypeInput> validTypes,
            PackageUnitEconomics pkg,
            int effectiveMax,
            BigDecimal totalCost,
            BigDecimal targetProfit,
            boolean optimistic,
            List<String> globalBlockers,
            Map<UUID, Integer> offeringCap) {

        if (totalCost == null || validTypes.isEmpty() || effectiveMax <= 0 || !globalBlockers.isEmpty()) {
            return new BreakEvenResult(basis, targetProfit, "INCOMPLETE", null,
                    Map.of(), Map.of(), null, null, totalCost, null, "MISSING_REQUIRED_INPUTS");
        }

        int maxAllowed = effectiveMax;
        if (pkg != null) {
            for (UUID offId : pkg.commercialOfferingIds()) {
                Integer limit = offeringCap.get(offId);
                if (limit != null) {
                    maxAllowed = Math.min(maxAllowed, limit);
                }
            }
        }

        if (maxAllowed <= 0) {
            return new BreakEvenResult(basis, targetProfit, "UNREACHABLE", null,
                    Map.of(), Map.of(), null, null, totalCost, null,
                    "TARGET_PROFIT_UNREACHABLE_WITHIN_CAPACITY");
        }

        // BE-25: Compute DP table ONCE for 0..maxAllowed in O(maxAllowed * types * rooms) instead of O(maxAllowed^2 * ...)
        int nTypes = validTypes.size();
        BigDecimal[] dp = new BigDecimal[maxAllowed + 1];
        int[][] choice = new int[nTypes][maxAllowed + 1];
        int[][] prevP = new int[nTypes][maxAllowed + 1];
        dp[0] = BigDecimal.ZERO;

        for (int t = 0; t < nTypes; t++) {
            CabinTypeInput ct = validTypes.get(t);
            BigDecimal[] next = new BigDecimal[maxAllowed + 1];
            for (int p = 0; p <= maxAllowed; p++) {
                choice[t][p] = 0;
                prevP[t][p] = -1;
            }
            for (int p = 0; p <= maxAllowed; p++) {
                if (dp[p] == null) continue;
                if (isBetter(dp[p], next[p], optimistic)) {
                    next[p] = dp[p];
                    choice[t][p] = 0;
                    prevP[t][p] = p;
                }
                for (int k = 1; k <= ct.availableRooms(); k++) {
                    int gMin = k * ct.minOccupancy();
                    int gMax = Math.min(k * ct.maxOccupancy(), maxAllowed - p);
                    if (gMin > gMax) break;
                    BigDecimal rev = dp[p].add(ct.roomPriceVnd().multiply(BigDecimal.valueOf(k)));
                    for (int g = gMin; g <= gMax; g++) {
                        int np = p + g;
                        if (isBetter(rev, next[np], optimistic)) {
                            next[np] = rev;
                            choice[t][np] = k;
                            prevP[t][np] = p;
                        }
                    }
                }
            }
            dp = next;
        }

        for (int n = 1; n <= maxAllowed; n++) {
            if (dp[n] == null) continue;
            BigDecimal roomRev = dp[n];
            BigDecimal comm = pkg == null ? BigDecimal.ZERO : pkg.commissionUnitVnd().multiply(BigDecimal.valueOf(n));
            BigDecimal profit = roomRev.add(comm).subtract(totalCost);
            if (profit.compareTo(targetProfit) >= 0) {
                Map<String, Integer> roomAlloc = new LinkedHashMap<>();
                int[] counts = new int[nTypes];
                int cur = n;
                for (int t = nTypes - 1; t >= 0; t--) {
                    counts[t] = choice[t][cur];
                    cur = prevP[t][cur];
                }
                for (int t = 0; t < nTypes; t++) {
                    if (counts[t] > 0) {
                        roomAlloc.put(validTypes.get(t).code(), counts[t]);
                    }
                }
                Map<String, Integer> pkgAlloc = pkg == null ? Map.of() : Map.of(pkg.code(), n);
                return new BreakEvenResult(
                        basis, targetProfit, "FEASIBLE", n,
                        roomAlloc,
                        pkgAlloc,
                        roomRev,
                        comm,
                        totalCost,
                        profit,
                        null);
            }
        }
        return new BreakEvenResult(basis, targetProfit, "UNREACHABLE", null,
                Map.of(), Map.of(), null, null, totalCost, null,
                "TARGET_PROFIT_UNREACHABLE_WITHIN_CAPACITY");
    }

    /**
     * Exact integer DP over cabin types for a target passenger count n:
     * - When optimistic=false (conservative/stated mix): minimizes room revenue across feasible room allocations for n.
     * - When optimistic=true (theoretical lower bound): maximizes room revenue across feasible room allocations for n.
     */
    private static OccupancyScenario evaluateOccupancyPoint(
            String label, int pct, int passengers,
            List<CabinTypeInput> validTypes,
            PackageUnitEconomics pkg,
            BigDecimal totalCost,
            boolean optimistic,
            Map<UUID, Integer> offeringCap) {

        if (passengers <= 0 || validTypes.isEmpty()) {
            return infeasibleScenario(label, pct, passengers, totalCost, "NO_FEASIBLE_ALLOCATION");
        }
        if (pkg != null) {
            for (UUID offId : pkg.commercialOfferingIds()) {
                Integer limit = offeringCap.get(offId);
                if (limit != null && passengers > limit) {
                    return infeasibleScenario(label, pct, passengers, totalCost, "OFFERING_CAPACITY_EXCEEDED:" + offId);
                }
            }
        }

        // Exact DP: dp[p] = best room revenue achievable for exactly p passengers using integer room counts
        int nTypes = validTypes.size();
        BigDecimal[] dp = new BigDecimal[passengers + 1];
        int[][] choice = new int[nTypes][passengers + 1];
        int[][] prevP = new int[nTypes][passengers + 1];
        dp[0] = BigDecimal.ZERO;

        for (int t = 0; t < nTypes; t++) {
            CabinTypeInput ct = validTypes.get(t);
            BigDecimal[] next = new BigDecimal[passengers + 1];
            for (int p = 0; p <= passengers; p++) {
                choice[t][p] = 0;
                prevP[t][p] = -1;
            }
            for (int p = 0; p <= passengers; p++) {
                if (dp[p] == null) continue;
                // 0 rooms of type t
                if (isBetter(dp[p], next[p], optimistic)) {
                    next[p] = dp[p];
                    choice[t][p] = 0;
                    prevP[t][p] = p;
                }
                // k rooms of type t carrying g guests where k*minOcc <= g <= k*maxOcc
                for (int k = 1; k <= ct.availableRooms(); k++) {
                    int gMin = k * ct.minOccupancy();
                    int gMax = Math.min(k * ct.maxOccupancy(), passengers - p);
                    if (gMin > gMax) break;
                    BigDecimal rev = dp[p].add(ct.roomPriceVnd().multiply(BigDecimal.valueOf(k)));
                    for (int g = gMin; g <= gMax; g++) {
                        int np = p + g;
                        if (isBetter(rev, next[np], optimistic)) {
                            next[np] = rev;
                            choice[t][np] = k;
                            prevP[t][np] = p;
                        }
                    }
                }
            }
            dp = next;
        }

        if (dp[passengers] == null) {
            return infeasibleScenario(label, pct, passengers, totalCost, "OCCUPANCY_INFEASIBLE_FOR_CABIN_LIMITS");
        }

        // Reconstruct exact room allocation by cabin type
        Map<String, Integer> roomAlloc = new LinkedHashMap<>();
        int[] counts = new int[nTypes];
        int cur = passengers;
        for (int t = nTypes - 1; t >= 0; t--) {
            counts[t] = choice[t][cur];
            cur = prevP[t][cur];
        }
        for (int t = 0; t < nTypes; t++) {
            if (counts[t] > 0) {
                roomAlloc.put(validTypes.get(t).code(), counts[t]);
            }
        }

        BigDecimal roomRev = dp[passengers];
        Map<String, Integer> pkgAlloc = new LinkedHashMap<>();
        BigDecimal grossPkg = BigDecimal.ZERO;
        BigDecimal comm = BigDecimal.ZERO;
        BigDecimal payable = BigDecimal.ZERO;
        if (pkg != null) {
            BigDecimal n = BigDecimal.valueOf(passengers);
            pkgAlloc.put(pkg.code(), passengers);
            grossPkg = pkg.unitPriceVnd().multiply(n);
            comm = pkg.commissionUnitVnd().multiply(n);
            payable = pkg.supplierPayableUnitVnd().multiply(n);
        }
        BigDecimal companyRev = roomRev.add(comm);
        BigDecimal profit = totalCost == null ? null : companyRev.subtract(totalCost);
        return new OccupancyScenario(label, pct, passengers, totalCost != null, roomAlloc, pkgAlloc,
                roomRev, grossPkg, comm, payable, companyRev, totalCost, profit,
                totalCost == null ? "COST_INCOMPLETE" : null);
    }

    private static boolean isBetter(BigDecimal candidate, BigDecimal existing, boolean maximize) {
        if (existing == null) return true;
        int cmp = candidate.compareTo(existing);
        return maximize ? cmp > 0 : cmp < 0;
    }

    private static OccupancyScenario infeasibleScenario(
            String label, int pct, int passengers, BigDecimal totalCost, String reason) {
        return new OccupancyScenario(label, pct, passengers, false, Map.of(), Map.of(),
                null, null, null, null, null, totalCost, null, reason);
    }

    static BigDecimal requireVndInteger(BigDecimal value, String field) {
        if (value == null || value.signum() < 0 || value.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("Non-negative integer VND required for " + field);
        }
        return value.setScale(0, RoundingMode.UNNECESSARY);
    }

    static BigDecimal requireVndIntegerAllowNegative(BigDecimal value, String field) {
        if (value == null || value.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("Integer VND required for " + field);
        }
        return value.setScale(0, RoundingMode.UNNECESSARY);
    }

    static BigDecimal requireCommissionRate(BigDecimal rate) {
        if (rate == null || rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("Commission rate must be between 0 and 1");
        }
        return rate;
    }

    private CruiseEconomicsEngine() {}
}
