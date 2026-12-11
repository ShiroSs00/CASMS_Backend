package com.casms.staffing.service;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Sweep-line concurrent staffing demand calculator using half-open intervals [start, end).
 * At identical timestamps, END events (-staff) are processed strictly before START events (+staff),
 * so adjacent intervals [09:00, 11:00) and [11:00, 13:00) do not artificially stack headcount.
 */
@Component
public class StaffingDemandCalculator {

    public enum WorkforceDemandCategory {
        INTERNAL_STAFF,
        OUTSOURCED_SERVICE_PACKAGE
    }

    public record DemandInterval(Instant startsAt, Instant endsAt, int requiredStaffCount) {}

    public record CategorizedDemandInterval(
            WorkforceDemandCategory category,
            Instant startsAt,
            Instant endsAt,
            int requiredCount) {}

    public record DemandSegment(Instant startsAt, Instant endsAt, int concurrentStaff) {}

    public record ConcurrentDemandResult(
            int peakStaff,
            Instant peakStartsAt,
            Instant peakEndsAt,
            List<DemandSegment> segments) {}

    public record SeparatedDemandResult(
            ConcurrentDemandResult internalStaffDemand,
            ConcurrentDemandResult outsourcedServicePackageDemand) {}

    /**
     * BR-02 / BR-04: Strictly separates internal CASMS employee staffing demand from outsourced
     * supplier workforce service package demand so outsourced headcount is never mixed into internal Employee counts.
     */
    public SeparatedDemandResult calculateSeparated(List<CategorizedDemandInterval> intervals) {
        if (intervals == null || intervals.isEmpty()) {
            var empty = new ConcurrentDemandResult(0, null, null, List.of());
            return new SeparatedDemandResult(empty, empty);
        }
        List<DemandInterval> internal = new ArrayList<>();
        List<DemandInterval> outsourced = new ArrayList<>();
        for (var item : intervals) {
            if (item == null || item.category() == null) continue;
            var di = new DemandInterval(item.startsAt(), item.endsAt(), item.requiredCount());
            if (item.category() == WorkforceDemandCategory.INTERNAL_STAFF) {
                internal.add(di);
            } else {
                outsourced.add(di);
            }
        }
        return new SeparatedDemandResult(calculate(internal), calculate(outsourced));
    }

    private record SweepEvent(Instant timestamp, int kindOrder, int delta) {}

    private static final int END_ORDER = 0;
    private static final int START_ORDER = 1;

    private static final Comparator<SweepEvent> EVENT_ORDER =
            Comparator.comparing(SweepEvent::timestamp).thenComparingInt(SweepEvent::kindOrder);

    public ConcurrentDemandResult calculate(List<DemandInterval> intervals) {
        if (intervals == null || intervals.isEmpty()) {
            return new ConcurrentDemandResult(0, null, null, List.of());
        }

        List<SweepEvent> events = new ArrayList<>(intervals.size() * 2);
        for (DemandInterval interval : intervals) {
            if (interval == null
                    || interval.startsAt() == null
                    || interval.endsAt() == null
                    || !interval.endsAt().isAfter(interval.startsAt())
                    || interval.requiredStaffCount() < 0) {
                throw new IllegalArgumentException(
                        "Invalid demand interval: endsAt must be strictly after startsAt and requiredStaffCount must be >= 0");
            }
            if (interval.requiredStaffCount() == 0) {
                continue;
            }
            events.add(new SweepEvent(interval.startsAt(), START_ORDER, interval.requiredStaffCount()));
            events.add(new SweepEvent(interval.endsAt(), END_ORDER, -interval.requiredStaffCount()));
        }

        if (events.isEmpty()) {
            return new ConcurrentDemandResult(0, null, null, List.of());
        }

        events.sort(EVENT_ORDER);

        int current = 0;
        int peak = 0;
        Instant peakStart = null;
        Instant peakEnd = null;
        List<DemandSegment> segments = new ArrayList<>();

        int i = 0;
        while (i < events.size()) {
            Instant ts = events.get(i).timestamp();
            while (i < events.size() && events.get(i).timestamp().equals(ts)) {
                current += events.get(i).delta();
                i++;
            }
            if (i < events.size()) {
                Instant nextTs = events.get(i).timestamp();
                if (current > 0 && nextTs.isAfter(ts)) {
                    segments.add(new DemandSegment(ts, nextTs, current));
                    if (current > peak) {
                        peak = current;
                        peakStart = ts;
                        peakEnd = nextTs;
                    }
                }
            }
        }

        return new ConcurrentDemandResult(peak, peakStart, peakEnd, List.copyOf(segments));
    }
}
