package com.casms.coreiam;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * Injectable clock for deterministic BE05 sale-window and hold-expiry testing.
 * Defaults to real system UTC time in production.
 */
@Component
class BookingClock {
    private final AtomicReference<Instant> fixed = new AtomicReference<>(null);

    Instant now() {
        Instant override = fixed.get();
        return override != null ? override : Instant.now();
    }

    void setFixed(Instant instant) {
        fixed.set(instant);
    }

    void reset() {
        fixed.set(null);
    }
}
