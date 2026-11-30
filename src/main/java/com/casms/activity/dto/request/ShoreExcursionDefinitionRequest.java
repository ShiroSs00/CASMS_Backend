package com.casms.activity.dto.request;

import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.fasterxml.jackson.annotation.JsonAlias;
import java.math.BigDecimal;
import java.util.UUID;

public record ShoreExcursionDefinitionRequest(
        @JsonAlias("name") @NotBlank @Size(max = 250) String excursionName,
        @Size(max = 2000) String description,
        @NotNull UUID destinationId,
        @NotNull UUID supplierId,
        @NotNull @Min(1) Integer estimatedDurationMinutes,
        @Min(1) Integer defaultMinimumParticipants,
        @Min(1) Integer defaultMaximumCapacity,
        @NotNull @Min(1) Integer defaultRequiredStaffCount,
        @DecimalMin("0.0") @Digits(integer = 15, fraction = 4) BigDecimal defaultPrice,
        @Pattern(regexp = "^[A-Z]{3}$") String currencyCode,
        @JsonAlias("meetingPoint") @Size(max = 250) String defaultMeetingPoint,
        String notes,
        ShoreExcursionDefinitionStatus status) {}
