package com.casms.ship.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record CruisePrivateRegulationUpdate(@NotNull @PositiveOrZero Long expectedRevision,
        @NotNull @Valid CruisePrivateRegulationRequest regulation) {}
