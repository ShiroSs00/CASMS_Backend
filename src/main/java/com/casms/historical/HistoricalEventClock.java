package com.casms.historical;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/**
 * ThreadLocal-scoped event clock for deterministic historical replay.
 * Outside the import thread, always falls back to Clock.systemUTC() without affecting production behavior.
 */
public final class HistoricalEventClock {

    private static final ThreadLocal<Clock> SCOPED_CLOCK = new ThreadLocal<>();

    private HistoricalEventClock() {}

    public static Clock current() {
        Clock clock = SCOPED_CLOCK.get();
        return clock != null ? clock : Clock.systemUTC();
    }

    public static Instant now() {
        return current().instant();
    }

    public static <T> T runAt(Instant eventInstant, Supplier<T> action) {
        return runAt(eventInstant, ZoneOffset.UTC, action);
    }

    public static <T> T runAt(Instant eventInstant, ZoneId zone, Supplier<T> action) {
        Clock previous = SCOPED_CLOCK.get();
        SCOPED_CLOCK.set(Clock.fixed(eventInstant, zone != null ? zone : ZoneOffset.UTC));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                SCOPED_CLOCK.remove();
            } else {
                SCOPED_CLOCK.set(previous);
            }
        }
    }
}
