package com.casms.booking.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record CabinPricePreviewRequest(
        @NotNull UUID cruiseId,
        @NotEmpty @Size(max = 50) List<@NotNull @Valid Room> rooms) {
    public record Room(@NotNull UUID cabinId, @Min(1) @Max(2) int passengerCount) {}
}
