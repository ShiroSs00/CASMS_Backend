package com.casms.activity.dto.response;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.ShoreExcursionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ShoreExcursionResponse(
        UUID shoreExcursionId,
        UUID definitionId,
        UUID cruiseStopId,
        UUID destinationId,
        String excursionCode,
        String excursionName,
        String description,
        Integer estimatedDurationMinutes,
        UUID supplierId,
        String supplierName,
        Instant startTime,
        Instant plannedReturnTime,
        String meetingPoint,
        Integer minimumParticipants,
        Integer maximumCapacity,
        Integer requiredStaffCount,
        long registeredParticipants,
        Long availableCapacity,
        BigDecimal price,
        String currencyCode,
        ShoreExcursionStatus status,
        String cancellationReason,
        Instant createdAt,
        Instant updatedAt,
        String cruiseStatus,
        Boolean canManageLifecycle,
        String lifecycleBlocker) {
    public ShoreExcursionResponse(
            UUID shoreExcursionId,
            UUID definitionId,
            UUID cruiseStopId,
            UUID destinationId,
            String excursionCode,
            String excursionName,
            String description,
            Integer estimatedDurationMinutes,
            UUID supplierId,
            String supplierName,
            Instant startTime,
            Instant plannedReturnTime,
            String meetingPoint,
            Integer minimumParticipants,
            Integer maximumCapacity,
            Integer requiredStaffCount,
            long registeredParticipants,
            Long availableCapacity,
            BigDecimal price,
            String currencyCode,
            ShoreExcursionStatus status,
            String cancellationReason,
            Instant createdAt,
            Instant updatedAt) {
        this(
                shoreExcursionId, definitionId, cruiseStopId, destinationId,
                excursionCode, excursionName, description, estimatedDurationMinutes,
                supplierId, supplierName, startTime, plannedReturnTime, meetingPoint,
                minimumParticipants, maximumCapacity, requiredStaffCount,
                registeredParticipants, availableCapacity, price, currencyCode,
                status, cancellationReason, createdAt, updatedAt,
                null, null, null);
    }

    public static ShoreExcursionResponse from(
            ShoreExcursion excursion,
            long registeredParticipants
    ) {
        Long available = excursion.getMaximumCapacity() == null ? null
                : Math.max(0, excursion.getMaximumCapacity() - registeredParticipants);
        var stop = excursion.getCruiseStop();
        var itinerary = stop == null ? null : stop.getItinerary();
        var cruise = itinerary == null ? null : itinerary.getCruise();
        String cruiseStatus = cruise == null || cruise.getStatus() == null ? null : cruise.getStatus().name();
        boolean inPreparation = cruise != null && cruise.getStatus() == com.casms.ship.enums.CruiseStatus.DRAFT;
        boolean canManageLifecycle = stop != null && !inPreparation;
        String lifecycleBlocker = stop == null
                ? "CATALOG_ENTRY"
                : inPreparation ? "CRUISE_IN_PREPARATION" : null;

        return new ShoreExcursionResponse(
                excursion.getShoreExcursionId(),
                excursion.getSourceDefinition() == null ? null
                        : excursion.getSourceDefinition().getShoreExcursionId(),
                stop == null ? null : stop.getCruiseStopId(),
                excursion.getDestination() == null
                        ? null
                        : excursion.getDestination().getDestinationId(),
                excursion.getExcursionCode(),
                excursion.getExcursionName(),
                excursion.getDescription(),
                excursion.getEstimatedDurationMinutes(),
                excursion.getSupplier().getSupplierId(),
                excursion.getSupplier().getSupplierName(),
                excursion.getStartTime(),
                excursion.getPlannedReturnTime(),
                excursion.getMeetingPoint(),
                excursion.getMinimumParticipants(),
                excursion.getMaximumCapacity(),
                excursion.getRequiredStaffCount() == null ? 1 : excursion.getRequiredStaffCount(),
                registeredParticipants,
                available,
                excursion.getPrice(),
                excursion.getCurrencyCode() == null ? null : excursion.getCurrencyCode().trim(),
                excursion.getStatus(),
                excursion.getCancellationReason(),
                excursion.getCreatedAt(),
                excursion.getUpdatedAt(),
                cruiseStatus,
                canManageLifecycle,
                lifecycleBlocker);
    }
}
