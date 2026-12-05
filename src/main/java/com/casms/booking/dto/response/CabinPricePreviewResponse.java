package com.casms.booking.dto.response;

import com.casms.ship.enums.CabinType;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record CabinPricePreviewResponse(
        UUID cruiseId, String currency, long approvedRevision, List<Room> rooms, BigDecimal roomSubtotalVnd) {
    public record Room(UUID cabinId, CabinType cabinType, int passengerCount, BigDecimal roomAmountVnd) {}
}
