package com.casms.servicepackage.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FixedServiceSlotServiceTest {
    private final ZoneId shipZone = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void fourteenHoursProduceFourteenSixtyMinuteSlots() {
        var start = Instant.parse("2026-12-03T01:00:00Z");
        var end = Instant.parse("2026-12-03T15:00:00Z");
        var slots = FixedServiceSlotService.split(start, end, Duration.ofMinutes(60), shipZone);
        assertEquals(14, slots.size());
        assertEquals(start, slots.getFirst().startsAt());
        assertEquals(end, slots.getLast().endsAt());
    }

    @Test
    void ninetyMinuteSlotsDiscardTheRemainder() {
        var start = Instant.parse("2026-12-03T01:00:00Z");
        var end = Instant.parse("2026-12-03T15:00:00Z");
        var slots = FixedServiceSlotService.split(start, end, Duration.ofMinutes(90), shipZone);
        assertEquals(9, slots.size());
        assertEquals(end.minus(Duration.ofMinutes(30)), slots.getLast().endsAt());
    }

    @Test
    void crossMidnightWindowRestartsAtBusinessMidnight() {
        var start = Instant.parse("2026-12-03T15:30:00Z");
        var end = Instant.parse("2026-12-03T19:30:00Z");
        var slots = FixedServiceSlotService.split(start, end, Duration.ofMinutes(90), shipZone);
        assertEquals(2, slots.size());
        assertEquals(Instant.parse("2026-12-03T17:00:00Z"), slots.get(1).startsAt());
        assertEquals(Instant.parse("2026-12-03T18:30:00Z"), slots.getLast().endsAt());
    }

    @Test
    void poolPeakUsesSimultaneousLoadsAndHalfOpenBoundaries() {
        var start = Instant.parse("2026-12-03T01:00:00Z");
        var end = start.plus(Duration.ofHours(3));
        var adjacent = start.plus(Duration.ofMinutes(60));
        var demands = java.util.List.of(
                new FixedServiceSlotService.PoolDemand(start.minusSeconds(60), adjacent, true, 2),
                new FixedServiceSlotService.PoolDemand(adjacent, end, true, 3),
                new FixedServiceSlotService.PoolDemand(start.plus(Duration.ofMinutes(30)),
                        start.plus(Duration.ofMinutes(90)), true, 1));
        assertEquals(4, FixedServiceSlotService.peakDemand(start, end, demands));
    }
}
