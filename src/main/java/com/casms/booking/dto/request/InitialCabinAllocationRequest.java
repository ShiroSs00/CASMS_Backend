package com.casms.booking.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record InitialCabinAllocationRequest(
        @NotNull(message = "cabinId là bắt buộc") UUID cabinId,
        @Size(max = 500, message = "Lý do không vượt quá 500 ký tự") String reason) {}
