package com.casms.booking.service;

import com.casms.booking.dto.response.QuoteLineItem;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.cruisepackage.service.CruisePackagePurchaseSnapshotService;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CabinType;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
class FareHoldInventory {
    private final BookingPassengerRepository passengers;
    private final CruisePackagePurchaseSnapshotService snapshots;
    private final JdbcTemplate jdbc;

    /** Caller locks the Cruise. Simulate private-cabin placements only, leaving actual cabin assignment unchanged. */
    void verify(Cruise cruise, List<QuoteLineItem> incoming) {
        verifyFareCaps(cruise.getCruiseId(), incoming);
        Map<String, Group> groups = new TreeMap<>();
        for (var hold : passengers.findActiveUnassignedFareHolds(cruise.getCruiseId())) {
            add(groups, hold.getBooking().getBookingId() + ":" + hold.getCabinGroupKey(), snapshots.intent(hold));
        }
        for (var line : incoming) {
            if (line.getCabinSelectionMode() == CabinSelectionMode.CATEGORY_HOLD)
                add(groups, "incoming:" + line.getCabinGroupKey(), line.getFareSelection());
        }
        if (groups.isEmpty()) return;

        AvailableCabinPool pool = loadUnoccupiedAvailableCabins(cruise);
        for (var line : incoming) {
            if (line.getCabinId() != null) {
                // An incoming physical-cabin booking consumes the entire cabin for private-cabin feasibility.
                pool.capacityByCabin().remove(line.getCabinId());
            }
        }
        groups.values().forEach(group ->
                group.cabins.removeIf(id -> pool.typeByCabin().get(id) != group.type || !pool.capacityByCabin().containsKey(id)));
        fitGroups(groups.values(), pool.capacityByCabin());
    }

    private record CapUsage(Integer maxPeople, Integer maxCabins, long usedPeople, long usedCabins) {}

    private void verifyFareCaps(UUID cruiseId,List<QuoteLineItem> incoming) {
        Map<UUID,List<QuoteLineItem>> lines=new TreeMap<>();
        for (var line:incoming) {
            if (line.getFareSelection()!=null) {
                lines.computeIfAbsent(line.getFareSelection().offerId(),ignored->new ArrayList<>()).add(line);
            }
        }
        for (var entry:lines.entrySet()) {
            UUID offerId=entry.getKey();
            var usage=jdbc.queryForObject("""
                    SELECT f.max_sale_quantity,f.max_cabins,
                           count(DISTINCT p.booking_passenger_id) used_people,
                           count(DISTINCT CASE WHEN a.cabin_id IS NOT NULL THEN 'cabin:'||a.cabin_id
                               ELSE b.booking_id||':'||p.cabin_group_key END) used_cabins
                    FROM "DepartureFarePackage" f
                    LEFT JOIN "Booking" b ON b.cruise_id=f.cruise_id AND (b.booking_status='Confirmed'
                         OR (b.booking_status='Draft' AND (b.hold_expires_at IS NULL OR b.hold_expires_at>now())))
                    LEFT JOIN "BookingPassenger" p ON p.booking_id=b.booking_id AND p.fare_offer_id=f.offer_id
                        AND p.participation_status='Active'
                    LEFT JOIN "CabinAssignment" a ON a.booking_passenger_id=p.booking_passenger_id AND a.valid_to IS NULL
                    WHERE f.cruise_id=? AND f.offer_id=?
                    GROUP BY f.max_sale_quantity,f.max_cabins
                    """,(r,n)->new CapUsage(r.getObject(1,Integer.class),r.getObject(2,Integer.class),
                    r.getLong(3),r.getLong(4)),cruiseId,offerId);
            if (usage.maxPeople()==null || usage.maxCabins()==null) continue;
            long rooms=entry.getValue().stream().map(line->line.getCabinId()!=null
                    ? "cabin:"+line.getCabinId() : "group:"+line.getCabinGroupKey()).distinct().count();
            if (usage.usedPeople()+entry.getValue().size()>usage.maxPeople()
                    || usage.usedCabins()+rooms>usage.maxCabins()) {
                throw new BusinessException(HttpStatus.CONFLICT,"FARE_SALE_CAP_EXHAUSTED",
                        "Gói đã vượt số khách hoặc số cabin có thể bán.",
                        Map.of("offerId",offerId,"maxSaleQuantity",usage.maxPeople(),"maxCabins",usage.maxCabins()));
            }
        }
    }

    /** Read-only feasibility check used by initial cabin allocation options to avoid double counting. */
    boolean canFitWithAllocation(
            Cruise cruise, UUID bookingId, String groupKey, UUID candidateCabinId, int groupSize) {
        if (cruise.getShip() == null || candidateCabinId == null || groupSize <= 0) return false;
        String targetKey = bookingId + ":" + groupKey;
        Map<String, Group> groups = new TreeMap<>();
        for (var hold : passengers.findActiveUnassignedFareHolds(cruise.getCruiseId())) {
            String key = hold.getBooking().getBookingId() + ":" + hold.getCabinGroupKey();
            if (targetKey.equals(key)) continue;
            add(groups, key, snapshots.intent(hold));
        }
        AvailableCabinPool pool = loadUnoccupiedAvailableCabins(cruise);
        Integer candidateCapacity = pool.capacityByCabin().get(candidateCabinId);
        if (candidateCapacity == null || candidateCapacity < groupSize) return false;
        // Private-cabin policy: allocating candidateCabinId consumes the entire cabin.
        pool.capacityByCabin().remove(candidateCabinId);
        if (groups.isEmpty()) return true;
        groups.values().forEach(group ->
                group.cabins.removeIf(id -> pool.typeByCabin().get(id) != group.type || !pool.capacityByCabin().containsKey(id)));
        try {
            fitGroups(groups.values(), pool.capacityByCabin());
            return true;
        } catch (BusinessException ignored) {
            return false;
        }
    }

    /** Checks whether at least one unoccupied AVAILABLE cabin in candidateCabinIds remains free after active CATEGORY_HOLD groups. */
    boolean hasAvailableCabinInPool(Cruise cruise, Set<UUID> candidateCabinIds) {
        if (cruise == null || cruise.getShip() == null || candidateCabinIds == null || candidateCabinIds.isEmpty()) {
            return false;
        }
        AvailableCabinPool pool = loadUnoccupiedAvailableCabins(cruise);
        Set<UUID> freeCandidates = new HashSet<>();
        CabinType poolType = null;
        for (UUID id : candidateCabinIds) {
            if (pool.capacityByCabin().containsKey(id)) {
                freeCandidates.add(id);
                if (poolType == null) {
                    poolType = pool.typeByCabin().get(id);
                }
            }
        }
        if (freeCandidates.isEmpty() || poolType == null) {
            return false;
        }
        Map<String, Group> groups = new TreeMap<>();
        for (var hold : passengers.findActiveUnassignedFareHolds(cruise.getCruiseId())) {
            add(groups, hold.getBooking().getBookingId() + ":" + hold.getCabinGroupKey(), snapshots.intent(hold));
        }
        if (groups.isEmpty()) {
            return true;
        }
        Group probe = new Group(poolType, freeCandidates);
        probe.size = 1;
        groups.put("probe:new", probe);
        groups.values().forEach(group ->
                group.cabins.removeIf(id -> pool.typeByCabin().get(id) != group.type || !pool.capacityByCabin().containsKey(id)));
        try {
            fitGroups(groups.values(), pool.capacityByCabin());
            return true;
        } catch (BusinessException ignored) {
            return false;
        }
    }

    private AvailableCabinPool loadUnoccupiedAvailableCabins(Cruise cruise) {
        Map<UUID, Integer> capacityByCabin = new HashMap<>();
        Map<UUID, CabinType> typeByCabin = new HashMap<>();
        jdbc.query("""
                SELECT c.cabin_id, c.cabin_type::text, c.capacity
                FROM "Cabin" c
                LEFT JOIN (
                    SELECT ca.cabin_id, COUNT(*) AS slots
                    FROM "CabinAssignment" ca JOIN "BookingPassenger" p USING (booking_passenger_id)
                    JOIN "Booking" b USING (booking_id)
                    WHERE b.cruise_id = ? AND ca.valid_to IS NULL AND p.participation_status = 'Active'
                      AND (b.booking_status = 'Confirmed' OR (b.booking_status = 'Draft'
                        AND (b.hold_expires_at IS NULL OR b.hold_expires_at > CURRENT_TIMESTAMP)))
                    GROUP BY ca.cabin_id
                ) occupied USING (cabin_id)
                WHERE c.ship_id = ? AND c.status = 'AVAILABLE' AND COALESCE(occupied.slots, 0) = 0
                """, rs -> {
            UUID id = rs.getObject("cabin_id", UUID.class);
            capacityByCabin.put(id, rs.getInt("capacity"));
            typeByCabin.put(id, CabinType.valueOf(rs.getString("cabin_type")));
        }, cruise.getCruiseId(), cruise.getShip().getShipId());
        return new AvailableCabinPool(capacityByCabin, typeByCabin);
    }

    private record AvailableCabinPool(Map<UUID, Integer> capacityByCabin, Map<UUID, CabinType> typeByCabin) {}

    private static void add(Map<String, Group> groups, String key, CruisePackagePurchaseSelection fare) {
        if (fare == null) throw exhausted();
        Group group = groups.computeIfAbsent(key, ignored -> new Group(fare.cabinType(), fare.physicalCabinIds()));
        if (group.type != fare.cabinType()) throw exhausted();
        group.cabins.retainAll(fare.physicalCabinIds());
        group.size++;
    }

    /**
     * Exact private-cabin feasibility check via deterministic bipartite matching (augmenting paths).
     * Each independent group must match its own unoccupied cabin with capacity >= group.size.
     */
    static void fitGroups(Collection<Group> groups, Map<UUID, Integer> availableCabins) {
        if (groups.isEmpty()) return;
        record EligibleGroup(int size, List<UUID> candidates) {}

        List<EligibleGroup> ordered = new ArrayList<>(groups.size());
        for (Group group : groups) {
            List<UUID> candidates = group.cabins.stream()
                    .filter(id -> availableCabins.getOrDefault(id, 0) >= group.size)
                    .sorted(Comparator.comparingInt((UUID id) -> availableCabins.get(id))
                            .thenComparing(Comparator.naturalOrder()))
                    .toList();
            if (candidates.isEmpty()) throw exhausted();
            ordered.add(new EligibleGroup(group.size, candidates));
        }
        ordered.sort(Comparator.comparingInt((EligibleGroup g) -> g.candidates().size())
                .thenComparing(Comparator.comparingInt(EligibleGroup::size).reversed())
                .thenComparing(g -> g.candidates().getFirst()));

        Map<UUID, Integer> matchedGroupByCabin = new HashMap<>();
        for (int groupIndex = 0; groupIndex < ordered.size(); groupIndex++) {
            Set<UUID> visitedCabins = new HashSet<>();
            if (!tryAugment(groupIndex, ordered.stream().map(EligibleGroup::candidates).toList(),
                    matchedGroupByCabin, visitedCabins)) {
                throw exhausted();
            }
        }
    }

    private static boolean tryAugment(
            int groupIndex,
            List<List<UUID>> adjacency,
            Map<UUID, Integer> matchedGroupByCabin,
            Set<UUID> visitedCabins) {
        for (UUID cabinId : adjacency.get(groupIndex)) {
            if (!visitedCabins.add(cabinId)) continue;
            Integer currentOwner = matchedGroupByCabin.get(cabinId);
            if (currentOwner == null || tryAugment(currentOwner, adjacency, matchedGroupByCabin, visitedCabins)) {
                matchedGroupByCabin.put(cabinId, groupIndex);
                return true;
            }
        }
        return false;
    }

    static final class Group {
        final CabinType type;
        final Set<UUID> cabins;
        int size;

        Group(CabinType type, Collection<UUID> cabins) {
            this.type = type;
            this.cabins = new HashSet<>(cabins);
        }
    }

    private static BusinessException exhausted() {
        return new BusinessException(HttpStatus.CONFLICT, "FARE_CATEGORY_CAPACITY_UNAVAILABLE",
                "Không đủ chỗ theo hạng để giữ nguyên nhóm hành khách trong một cabin.");
    }
}
