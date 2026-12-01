package com.casms.trip.service;

import com.casms.trip.dto.response.PlanViolation;
import com.casms.trip.entity.Trip;
import com.casms.trip.entity.TripPlanDay;
import com.casms.trip.entity.TripPlanEntry;
import com.casms.trip.entity.TripPlanStop;
import com.casms.trip.enums.TripPlanEntryKind;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TemplateScheduleTimingPolicyTest {

    private Trip tripWithWindow(LocalTime earliest, LocalTime latest, int days) {
        Trip t = new Trip();
        t.setEarliestDeparture(earliest);
        t.setLatestDeparture(latest);
        t.setDurationDays(days);
        return t;
    }

    private TripPlanDay day(int num, LocalTime dep) {
        TripPlanDay d = new TripPlanDay();
        d.setDayNumber(num);
        d.setPlannedDepartureTime(dep);
        return d;
    }

    private TripPlanStop stop(String key, int arrDay, LocalTime arr, int depDay, LocalTime dep,
                              Integer aaDay, LocalTime aa, boolean disembark) {
        TripPlanStop s = new TripPlanStop();
        s.setClientKey(key);
        s.setArrivalDayNumber(arrDay);
        s.setPlannedArrivalTime(arr);
        s.setDepartureDayNumber(depDay);
        s.setPlannedDepartureTime(dep);
        s.setAllAboardDayNumber(aaDay);
        s.setAllAboardTime(aa);
        s.setIsDisembarkation(disembark);
        return s;
    }

    private TripPlanEntry entry(String key, TripPlanEntryKind kind, TripPlanStop stop, String title,
                                int startDay, LocalTime start, int endDay, LocalTime end) {
        TripPlanEntry e = new TripPlanEntry();
        e.setClientKey(key);
        e.setKind(kind);
        e.setStop(stop);
        e.setTitle(title);
        e.setStartDayNumber(startDay);
        e.setPlannedStartTime(start);
        e.setEndDayNumber(endDay);
        e.setPlannedEndTime(end);
        return e;
    }

    @Test
    void intermediatePortExcursion_TR1005_cutoff1700_end1650_exceeds50Minutes() {
        Trip trip = tripWithWindow(LocalTime.of(8, 0), LocalTime.of(10, 0), 2);
        TripPlanStop mid = stop("mid", 1, LocalTime.of(10, 0), 1, LocalTime.of(18, 0), 1, LocalTime.of(17, 0), false);
        TripPlanStop end = stop("end", 2, LocalTime.of(8, 0), 2, LocalTime.of(16, 0), 2, LocalTime.of(15, 0), true);
        TripPlanEntry tour = entry("e1", TripPlanEntryKind.SHORE_EXCURSION, mid, "Tour TR-1005",
                1, LocalTime.of(14, 0), 1, LocalTime.of(16, 50));

        List<PlanViolation> violations = new ArrayList<>();
        TemplateScheduleTimingPolicy.validate(trip, List.of(day(1, LocalTime.of(8, 0)), day(2, null)),
                List.of(mid, end), List.of(tour), violations);

        assertTrue(violations.stream().anyMatch(v ->
                "ACTIVITY_TIME_WINDOW_TOO_SHORT".equals(v.getCode())
                        && v.getMessage().contains("16:00")
                        && v.getMessage().contains("50 phút")));
    }

    @Test
    void intermediatePortExcursion_duration60MinutesExact_rejectedAsTooShort() {
        Trip trip = tripWithWindow(LocalTime.of(8, 0), LocalTime.of(10, 0), 2);
        TripPlanStop mid = stop("mid", 1, LocalTime.of(10, 0), 1, LocalTime.of(18, 0), 1, LocalTime.of(17, 0), false);
        TripPlanEntry tour = entry("e1", TripPlanEntryKind.SHORE_EXCURSION, mid, "Tour 60m",
                1, LocalTime.of(12, 0), 1, LocalTime.of(13, 0));

        List<PlanViolation> violations = new ArrayList<>();
        TemplateScheduleTimingPolicy.validate(trip, List.of(day(1, LocalTime.of(8, 0)), day(2, null)),
                List.of(mid), List.of(tour), violations);

        assertTrue(violations.stream().anyMatch(v -> "ACTIVITY_DURATION_TOO_SHORT".equals(v.getCode())));
    }

    @Test
    void latestDepartureShift_crossesMidnightIntoNewDay_reportsRolloverViolation() {
        Trip trip = tripWithWindow(LocalTime.of(8, 0), LocalTime.of(11, 0), 2);
        TripPlanStop end = stop("end", 2, LocalTime.of(18, 0), 2, LocalTime.of(22, 30), null, null, true);

        List<PlanViolation> violations = new ArrayList<>();
        TemplateScheduleTimingPolicy.validate(trip, List.of(day(1, LocalTime.of(8, 0)), day(2, null)),
                List.of(end), List.of(), violations);

        assertTrue(violations.stream().anyMatch(v -> "LATEST_DEPARTURE_DAY_ROLLOVER".equals(v.getCode())));
    }

    @Test
    void validTemplateWithinWindow_producesNoViolations() {
        Trip trip = tripWithWindow(LocalTime.of(8, 0), LocalTime.of(10, 0), 2);
        TripPlanStop mid = stop("mid", 1, LocalTime.of(10, 0), 1, LocalTime.of(18, 0), 1, LocalTime.of(17, 0), false);
        TripPlanStop end = stop("end", 2, LocalTime.of(8, 0), 2, LocalTime.of(16, 0), 2, LocalTime.of(15, 0), true);
        TripPlanEntry tour = entry("e1", TripPlanEntryKind.SHORE_EXCURSION, mid, "Tour hợp lệ",
                1, LocalTime.of(13, 0), 1, LocalTime.of(16, 0));

        List<PlanViolation> violations = new ArrayList<>();
        TemplateScheduleTimingPolicy.validate(trip, List.of(day(1, LocalTime.of(8, 0)), day(2, null)),
                List.of(mid, end), List.of(tour), violations);

        assertTrue(violations.isEmpty(), () -> "Expected no violations, got: " + violations);
    }
}
