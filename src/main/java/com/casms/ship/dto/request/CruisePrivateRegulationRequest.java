package com.casms.ship.dto.request;

import com.casms.ship.enums.*;
import jakarta.validation.constraints.*;
import java.time.Instant;

public record CruisePrivateRegulationRequest(@NotBlank @Size(max=150) String name,
        String description, @NotNull RegulationType regulationType,
        @NotBlank @Size(max=100) String value, RegulationUnit unit,
        @NotNull Instant effectiveFrom, Instant effectiveTo) {
    public OperationalRegulationRequest toRequest() {
        var input=new OperationalRegulationRequest(); input.setName(name);input.setDescription(description);
        input.setRegulationType(regulationType);input.setScope(RegulationScope.CRUISE);input.setValue(value);
        input.setUnit(unit);input.setEffectiveFrom(effectiveFrom);input.setEffectiveTo(effectiveTo);return input;
    }
}
