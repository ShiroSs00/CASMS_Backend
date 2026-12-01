package com.casms.booking.dto.response;

import com.casms.booking.enums.BookingStatus;
import com.casms.ship.enums.CabinType;
import java.util.List;
import java.util.UUID;

public record CabinAllocationOptionsResponse(
        UUID bookingId,
        String bookingReference,
        BookingStatus bookingStatus,
        UUID cruiseId,
        UUID shipId,
        String shipName,
        boolean canAllocate,
        List<GroupOption> groups) {

    public record GroupOption(
            String cabinGroupKey,
            CabinType cabinType,
            String logicalCategory,
            boolean allocated,
            UUID assignedCabinId,
            String assignedCabinNumber,
            Integer assignedDeckNumber,
            List<GroupMember> members,
            List<AvailableCabinResponse> eligibleCabins) {}

    public record GroupMember(
            UUID bookingPassengerId,
            String fullName,
            String participationStatus) {}
}
