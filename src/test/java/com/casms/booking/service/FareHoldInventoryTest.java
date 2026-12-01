package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.common.exception.BusinessException;
import com.casms.ship.enums.CabinType;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * MF3-A01 unit tests for FareHoldInventory private-cabin feasibility & deterministic bipartite matching.
 */
class FareHoldInventoryTest {

    private static FareHoldInventory.Group group(CabinType type, int size, UUID... cabins) {
        FareHoldInventory.Group g = new FareHoldInventory.Group(type, List.of(cabins));
        g.size = size;
        return g;
    }

    @Test
    void singleFourBedCabinCannotHoldTwoIndependentGroupsOfTwo() {
        UUID cabin4 = UUID.fromString("00000000-0000-4000-8000-000000000001");
        Map<UUID, Integer> available = new HashMap<>(Map.of(cabin4, 4));
        List<FareHoldInventory.Group> groups = List.of(
                group(CabinType.BALCONY, 2, cabin4),
                group(CabinType.BALCONY, 2, cabin4));

        BusinessException ex = assertThrows(
                BusinessException.class, () -> FareHoldInventory.fitGroups(groups, available));
        assertEquals("FARE_CATEGORY_CAPACITY_UNAVAILABLE", ex.getCode());
    }

    @Test
    void twoSuitableCabinsAllowTwoIndependentGroupsOfTwo() {
        UUID cabinA = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID cabinB = UUID.fromString("00000000-0000-4000-8000-000000000002");
        Map<UUID, Integer> available = new HashMap<>(Map.of(cabinA, 4, cabinB, 2));
        List<FareHoldInventory.Group> groups = List.of(
                group(CabinType.BALCONY, 2, cabinA, cabinB),
                group(CabinType.BALCONY, 2, cabinA, cabinB));

        assertDoesNotThrow(() -> FareHoldInventory.fitGroups(groups, available));
    }

    @Test
    void singleGroupOfFourFitsInSingleFourBedCabin() {
        UUID cabin4 = UUID.fromString("00000000-0000-4000-8000-000000000001");
        Map<UUID, Integer> available = new HashMap<>(Map.of(cabin4, 4));
        List<FareHoldInventory.Group> groups = List.of(group(CabinType.BALCONY, 4, cabin4));

        assertDoesNotThrow(() -> FareHoldInventory.fitGroups(groups, available));
    }

    @Test
    void overlappingMappingsFindValidMatchingWhereGreedyWouldFail() {
        // Classic greedy-trap graph:
        // Cabin A (cap 2), Cabin B (cap 2), Cabin C (cap 4)
        // Group 1 (size 2): allowed {A, B}  -> 2 cabins (smaller cap A or B)
        // Group 2 (size 2): allowed {A, C}  -> 2 cabins
        // Group 3 (size 4): allowed {A, C}  -> 2 cabins (only fits in C!)
        // If greedy picks C for Group 2 or A for Group 1 poorly, it can fail unless augmenting paths reassign!
        UUID cabinA = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID cabinB = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID cabinC = UUID.fromString("00000000-0000-4000-8000-000000000003");
        Map<UUID, Integer> available = new HashMap<>(Map.of(cabinA, 2, cabinB, 2, cabinC, 4));
        List<FareHoldInventory.Group> groups = List.of(
                group(CabinType.BALCONY, 2, cabinA, cabinC),
                group(CabinType.BALCONY, 2, cabinA, cabinB),
                group(CabinType.BALCONY, 4, cabinA, cabinC));

        // Valid private-cabin matching: G3 -> C (cap 4), G1 -> A (cap 2), G2 -> B (cap 2)
        assertDoesNotThrow(() -> FareHoldInventory.fitGroups(groups, available));
    }

    @Test
    void overlappingMappingsWithTwoSameSizeGroupsWhereAugmentingPathIsRequired() {
        // Cabin 1 (cap 2), Cabin 2 (cap 4)
        // Group 1 (size 2): {Cabin 1, Cabin 2}
        // Group 2 (size 2): {Cabin 1}
        // Even if Group 1 is considered first and matched to Cabin 1 (smallest cap),
        // augmenting path MUST shift Group 1 -> Cabin 2 so Group 2 -> Cabin 1 succeeds!
        UUID cabin1 = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID cabin2 = UUID.fromString("00000000-0000-4000-8000-000000000002");
        Map<UUID, Integer> available = new HashMap<>(Map.of(cabin1, 2, cabin2, 4));
        List<FareHoldInventory.Group> groups = List.of(
                group(CabinType.BALCONY, 2, cabin1, cabin2),
                group(CabinType.BALCONY, 2, cabin1));

        assertDoesNotThrow(() -> FareHoldInventory.fitGroups(groups, available));
    }
}
