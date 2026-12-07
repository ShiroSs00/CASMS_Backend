package com.casms.activity.dto.response;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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
        Instant updatedAt,
        Integer returnBufferMinutes,
        boolean planningReady,
        boolean operationalReady,
        String dataOrigin,
        List<String> operationalBlockers) {

    public ShoreExcursionDefinitionResponse(
            UUID definitionId, String excursionCode, String excursionName, String description,
            UUID destinationId, String destinationName, UUID supplierId, String supplierName,
            Integer estimatedDurationMinutes, Integer defaultMinimumParticipants, Integer defaultMaximumCapacity,
            Integer defaultRequiredStaffCount, BigDecimal defaultPrice, String currencyCode,
            String defaultMeetingPoint, String notes, ShoreExcursionDefinitionStatus status,
            Instant createdAt, Instant updatedAt) {
        this(definitionId, excursionCode, excursionName, description, destinationId, destinationName,
                supplierId, supplierName, estimatedDurationMinutes, defaultMinimumParticipants,
                defaultMaximumCapacity, defaultRequiredStaffCount, defaultPrice, currencyCode,
                defaultMeetingPoint, notes, status, createdAt, updatedAt,
                null, status == ShoreExcursionDefinitionStatus.ACTIVE,
                status == ShoreExcursionDefinitionStatus.ACTIVE,
                status == ShoreExcursionDefinitionStatus.ACTIVE ? "VERIFIED" : "UNVERIFIED",
                status == ShoreExcursionDefinitionStatus.ACTIVE ? List.of() : List.of("DEFINITION_NOT_ACTIVE"));
    }

    /** Legacy response aliases kept for the original POST/PATCH definition contract. */
    @JsonProperty("id")
    public UUID id() { return definitionId; }

    @JsonProperty("name")
    public String name() { return excursionName; }

    @JsonProperty("unitCode")
    public String unitCode() { return null; }

    public static ShoreExcursionDefinitionResponse from(ShoreExcursion row) {
        return from(row, null, row.getDefinitionStatus() == ShoreExcursionDefinitionStatus.ACTIVE,
                row.getDefinitionStatus() == ShoreExcursionDefinitionStatus.ACTIVE,
                row.getDefinitionStatus() == ShoreExcursionDefinitionStatus.ACTIVE ? "VERIFIED" : "UNVERIFIED",
                row.getDefinitionStatus() == ShoreExcursionDefinitionStatus.ACTIVE
                        ? List.of() : List.of("DEFINITION_NOT_ACTIVE"));
    }

    public static ShoreExcursionDefinitionResponse from(
            ShoreExcursion row, Integer returnBufferMinutes,
            boolean planningReady, boolean operationalReady, String dataOrigin,
            List<String> operationalBlockers) {
        return new ShoreExcursionDefinitionResponse(
                row.getShoreExcursionId(), row.getExcursionCode(), row.getExcursionName(),
                row.getDescription(), row.getDestination() == null ? null : row.getDestination().getDestinationId(),
                row.getDestination() == null ? null : row.getDestination().getDestinationName(),
                row.getSupplier().getSupplierId(), row.getSupplier().getSupplierName(),
                row.getEstimatedDurationMinutes(), row.getMinimumParticipants(), row.getMaximumCapacity(),
                row.getRequiredStaffCount(), row.getPrice(), row.getCurrencyCode() == null ? null : row.getCurrencyCode().trim(),
                row.getMeetingPoint(), row.getNotes(), row.getDefinitionStatus(), row.getCreatedAt(), row.getUpdatedAt(),
                returnBufferMinutes, planningReady, operationalReady, dataOrigin,
                operationalBlockers == null ? List.of() : List.copyOf(operationalBlockers));
    }
}
