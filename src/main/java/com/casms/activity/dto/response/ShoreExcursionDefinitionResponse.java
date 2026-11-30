package com.casms.activity.dto.response;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ShoreExcursionDefinitionResponse(
        UUID definitionId,
        String excursionCode,
        String excursionName,
        String description,
        UUID destinationId,
        String destinationName,
        UUID supplierId,
        String supplierName,
        Integer estimatedDurationMinutes,
        Integer defaultMinimumParticipants,
        Integer defaultMaximumCapacity,
        Integer defaultRequiredStaffCount,
        BigDecimal defaultPrice,
        String currencyCode,
        String defaultMeetingPoint,
        String notes,
        ShoreExcursionDefinitionStatus status,
        Instant createdAt,
        Instant updatedAt) {

    /** Legacy response aliases kept for the original POST/PATCH definition contract. */
    @JsonProperty("id")
    public UUID id() { return definitionId; }

    @JsonProperty("name")
    public String name() { return excursionName; }

    @JsonProperty("unitCode")
    public String unitCode() { return null; }

    public static ShoreExcursionDefinitionResponse from(ShoreExcursion row) {
        return new ShoreExcursionDefinitionResponse(
                row.getShoreExcursionId(), row.getExcursionCode(), row.getExcursionName(),
                row.getDescription(), row.getDestination() == null ? null : row.getDestination().getDestinationId(),
                row.getDestination() == null ? null : row.getDestination().getDestinationName(),
                row.getSupplier().getSupplierId(), row.getSupplier().getSupplierName(),
                row.getEstimatedDurationMinutes(), row.getMinimumParticipants(), row.getMaximumCapacity(),
                row.getRequiredStaffCount(), row.getPrice(), row.getCurrencyCode() == null ? null : row.getCurrencyCode().trim(),
                row.getMeetingPoint(), row.getNotes(), row.getDefinitionStatus(), row.getCreatedAt(), row.getUpdatedAt());
    }
}
