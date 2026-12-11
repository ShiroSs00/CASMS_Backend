package com.casms.activity.dto.response;

import com.casms.activity.entity.TourGroup;
import com.casms.activity.enums.TourGroupStatus;

import java.time.Instant;
import java.util.UUID;

public record TourGroupResponse(
        UUID tourGroupId,
        UUID shoreExcursionId,
        String excursionName,
        String groupCode,
        Integer maximumCapacity,
        long assignedPassengers,
        long availableCapacity,
        UUID guideId,
        UUID vehicleId,
        String meetingPoint,
        Instant assemblyTime,
        Instant plannedDepartureTime,
        Instant plannedReturnTime,
        Instant actualDepartureTime,
        Instant actualReturnTime,
        TourGroupStatus status,
        String notes,
        String guideName,
        UUID internalCoordinatorUserId,
        String internalCoordinatorName,
        String supplierGuideReference
) {
    public TourGroupResponse(UUID tourGroupId, UUID shoreExcursionId, String excursionName,
            String groupCode, Integer maximumCapacity, long assignedPassengers, long availableCapacity,
            UUID guideId, UUID vehicleId, String meetingPoint, Instant assemblyTime,
            Instant plannedDepartureTime, Instant plannedReturnTime, Instant actualDepartureTime,
            Instant actualReturnTime, TourGroupStatus status, String notes) {
        this(tourGroupId, shoreExcursionId, excursionName, groupCode, maximumCapacity,
                assignedPassengers, availableCapacity, guideId, vehicleId, meetingPoint,
                assemblyTime, plannedDepartureTime, plannedReturnTime, actualDepartureTime,
                actualReturnTime, status, notes, null, null, null, null);
    }
    public static TourGroupResponse from(
            TourGroup group,
            long assignedPassengers
    ) {
        return from(group, assignedPassengers, null, null);
    }

    public static TourGroupResponse from(TourGroup group, long assignedPassengers, String guideName) {
        return from(group, assignedPassengers, guideName, null);
    }

    public static TourGroupResponse from(TourGroup group, long assignedPassengers, String guideName, String coordinatorName) {
        return new TourGroupResponse(
                group.getTourGroupId(),
                group.getShoreExcursion().getShoreExcursionId(),
                group.getShoreExcursion().getExcursionName(),
                group.getGroupCode(),
                group.getMaximumCapacity(),
                assignedPassengers,
                Math.max(0, group.getMaximumCapacity() - assignedPassengers),
                group.getGuideId(),
                group.getVehicleId(),
                group.getMeetingPoint(),
                group.getAssemblyTime(),
                group.getPlannedDepartureTime(),
                group.getPlannedReturnTime(),
                group.getActualDepartureTime(),
                group.getActualReturnTime(),
                group.getStatus(),
                group.getNotes(),
                guideName,
                group.getInternalCoordinatorUserId(),
                coordinatorName,
                group.getSupplierGuideReference()
        );
    }
}
