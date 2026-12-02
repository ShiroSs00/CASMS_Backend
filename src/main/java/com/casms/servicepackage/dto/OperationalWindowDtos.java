package com.casms.servicepackage.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class OperationalWindowDtos {
    private OperationalWindowDtos() {}

    public record OperationalWindowInput(
            @NotNull UUID serviceId,
            UUID cruiseStopId,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            @Positive Integer requiredStaffCount,
            @Size(max = 500) String notes) {}

    public record OperationalWindowView(
            UUID id,
            UUID cruiseId,
            String cruiseName,
            UUID serviceId,
            String serviceName,
            boolean requiresSchedule,
            UUID cruiseStopId,
            String portName,
            String timeZoneId,
            Instant startsAt,
            Instant endsAt,
            int requiredStaffCount,
            String status,
            String notes) {}
}
