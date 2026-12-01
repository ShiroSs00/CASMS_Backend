package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;

import com.casms.booking.dto.response.QuoteLineItem;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.ship.enums.CabinType;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * MF3-A02 unit tests for group <-> cabin bijection & quote-line integrity.
 */
class BookingGroupIntegrityTest {

    private static QuoteLineItem physicalLine(UUID cabinId, String groupKey, UUID offerId, UUID priceId) {
        CruisePackagePurchaseSelection fare = new CruisePackagePurchaseSelection(
                offerId, UUID.randomUUID(), priceId, UUID.randomUUID(),
                "BALCONY", CabinType.BALCONY, new BigDecimal("5000000"),
                "Balcony", "Desc", 1, 1, 1L, List.of(),
                UUID.randomUUID(), UUID.randomUUID(), List.of(cabinId), "VND");
        return QuoteLineItem.builder()
                .cabinId(cabinId)
                .cabinType(CabinType.BALCONY)
                .cabinSelectionMode(CabinSelectionMode.PHYSICAL_CABIN)
                .cabinGroupKey(groupKey)
                .fareSelection(fare)
                .itemTotal(new BigDecimal("5000000"))
                .build();
    }

    @Test
    void twoDifferentGroupKeysSelectingSamePhysicalCabinMustFail() {
        UUID cabinId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceId = UUID.randomUUID();
        List<QuoteLineItem> lines = List.of(
                physicalLine(cabinId, "grp-A", offerId, priceId),
                physicalLine(cabinId, "grp-B", offerId, priceId));

        BusinessException ex = assertThrows(
                BusinessException.class, () -> BookingService.verifyFareGroupIntegrity(lines));
        assertEquals("QUOTE_SELECTION_MISMATCH", ex.getCode());
    }

    @Test
    void sameGroupKeySelectingTwoDifferentCabinsMustFail() {
        UUID cabinA = UUID.randomUUID();
        UUID cabinB = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceId = UUID.randomUUID();
        List<QuoteLineItem> lines = List.of(
                physicalLine(cabinA, "grp-A", offerId, priceId),
                physicalLine(cabinB, "grp-A", offerId, priceId));

        BusinessException ex = assertThrows(
                BusinessException.class, () -> BookingService.verifyFareGroupIntegrity(lines));
        assertEquals("QUOTE_SELECTION_MISMATCH", ex.getCode());
    }

    @Test
    void sameGroupKeySharingOnePhysicalCabinSucceeds() {
        UUID cabinA = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID priceId = UUID.randomUUID();
        List<QuoteLineItem> lines = List.of(
                physicalLine(cabinA, "grp-A", offerId, priceId),
                physicalLine(cabinA, "grp-A", offerId, priceId));

        assertDoesNotThrow(() -> BookingService.verifyFareGroupIntegrity(lines));
    }
}
