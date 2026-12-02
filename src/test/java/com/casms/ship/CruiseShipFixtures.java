package com.casms.ship;

import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.entity.Ship;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class CruiseShipFixtures {
    private static final AtomicInteger IMO_SEQ = new AtomicInteger(100000);

    private CruiseShipFixtures() {}

    public static String nextValidImo() {
        int base = 900000 + (IMO_SEQ.getAndIncrement() % 90000);
        String digits = String.valueOf(base);
        int sum = 0;
        for (int i = 0; i < 6; i++) {
            sum += (digits.charAt(i) - '0') * (7 - i);
        }
        return digits + (sum % 10);
    }

    public static void setClassificationExpiry(Ship ship) {
        ship.setOperationalProfile(new ShipOperationalProfile(
                null, nextValidImo(), null, null, null, LocalDate.of(2020, 1, 1), "VN", "TEST-" + UUID.randomUUID(),
                "Registry", LocalDate.of(2020, 2, 1), LocalDate.of(2100, 1, 1), null, null, null));
    }
}
