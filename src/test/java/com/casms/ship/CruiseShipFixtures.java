package com.casms.ship;

import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.entity.Ship;

import java.time.LocalDate;
import java.util.UUID;

public final class CruiseShipFixtures {
    private CruiseShipFixtures() {}

    public static void setClassificationExpiry(Ship ship) {
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, "9074729", null, null, null, LocalDate.of(2020, 1, 1), "VN", "TEST-" + UUID.randomUUID(),
                "Registry", LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1), null, null, null));
    }
}
