package com.casms.activity.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public record TourGroupRequest(
        @NotNull UUID shoreExcursionId,
        @NotNull @Min(1) Integer maximumCapacity,
        UUID guideId,
        UUID internalCoordinatorUserId,
        @Size(max = 250) String supplierGuideReference,
        UUID vehicleId,
        @Size(max = 250) String meetingPoint,
        Instant assemblyTime,
        Instant plannedDepartureTime,
        Instant plannedReturnTime,
        @Size(max = 500) String notes) {
    public TourGroupRequest(
            UUID shoreExcursionId, Integer maximumCapacity, UUID guideId, UUID vehicleId,
            String meetingPoint, Instant assemblyTime, Instant plannedDepartureTime,
            Instant plannedReturnTime, String notes) {
        this(shoreExcursionId, maximumCapacity, guideId, null, null, vehicleId,
                meetingPoint, assemblyTime, plannedDepartureTime, plannedReturnTime, notes);
    }
}
