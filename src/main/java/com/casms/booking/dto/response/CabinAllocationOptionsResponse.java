package com.casms.booking.dto.response;

import com.casms.booking.enums.BookingStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseStatus;
import java.util.List;
import java.util.UUID;

public record CabinAllocationOptionsResponse(
        UUID bookingId,
        String bookingReference,
        BookingStatus bookingStatus,
        UUID cruiseId,
        CruiseStatus cruiseStatus,
        UUID shipId,
        String shipName,
        boolean canAllocate,
        String blockerCode,
        String blockerMessage,
        List<GroupOption> groups) {

    public record GroupOption(
            String cabinGroupKey,
            CabinType cabinType,
            String logicalCategory,
            boolean allocated,
            UUID assignedCabinId,
            String assignedCabinNumber,
            Integer assignedDeckNumber,
            String blockerCode,
            String blockerMessage,
            List<GroupMember> members,
            List<AvailableCabinResponse> eligibleCabins) {}

    public record GroupMember(
            UUID bookingPassengerId,
            String fullName,
            String participationStatus,
            UUID assignedCabinId,
            String assignedCabinNumber) {}
}
