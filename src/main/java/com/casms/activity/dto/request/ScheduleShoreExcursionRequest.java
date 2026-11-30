package com.casms.activity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ScheduleShoreExcursionRequest(
        @NotNull UUID definitionId,
        @NotNull UUID cruiseStopId,
        @NotNull Instant startTime,
        @NotNull Instant plannedReturnTime,
        @NotBlank @Size(max = 250) String meetingPoint,
        @Min(1) Integer minimumParticipants,
        @Min(1) Integer maximumCapacity,
        @Min(1) Integer requiredStaffCount,
        @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal price,
        @Pattern(regexp = "^[A-Z]{3}$") String currencyCode) {}
