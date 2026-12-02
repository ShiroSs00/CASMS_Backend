package com.casms.trip.service;

import com.casms.trip.dto.response.PlanViolation;
import com.casms.trip.entity.Trip;
import com.casms.trip.entity.TripPlanDay;
import com.casms.trip.entity.TripPlanEntry;
import com.casms.trip.entity.TripPlanStop;
import com.casms.trip.enums.TripPlanEntryKind;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;

/**
 * Validates template-level timing invariants when a Trip configures a departure window
 * (earliestDeparture .. latestDeparture):
 * 1. Onboard activities and shore excursions must exceed 60 minutes, start at/after the check
 *    point, have at least 2 hours from check point to cutoff, and end no later than cutoff - 60m.
 * 2. Intermediate-port shore excursions use min(allAboardTime, plannedDepartureTime) as cutoff.
 * 3. Shifting the schedule to latestDeparture must not roll the final return time into a new day.
 */
public final class TemplateScheduleTimingPolicy {
    private static final long MIN_DURATION_SEC = 60 * 60L;
    private static final long MIN_WINDOW_REMAINING_SEC = 120 * 60L;
    private static final long BUFFER_BEFORE_CUTOFF_SEC = 60 * 60L;
    private static final long DAY_SEC = 86400L;
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private TemplateScheduleTimingPolicy() {}

    public static void validate(
            Trip trip,
            List<TripPlanDay> days,
            List<TripPlanStop> stops,
            List<TripPlanEntry> entries,
            List<PlanViolation> violations) {
        if (trip == null || trip.getEarliestDeparture() == null || trip.getLatestDeparture() == null) {
            return;
        }

        int totalDays = days != null && !days.isEmpty()
                ? days.size()
                : (trip.getDurationDays() != null ? trip.getDurationDays() : 1);

        TripPlanDay day1 = days == null ? null : days.stream()
                .filter(d -> Integer.valueOf(1).equals(d.getDayNumber()))
                .findFirst()
                .orElse(null);

        LocalTime baselineDeparture = day1 != null && day1.getPlannedDepartureTime() != null
                ? day1.getPlannedDepartureTime()
                : trip.getEarliestDeparture();

        TripPlanStop finalStop = stops == null ? null : stops.stream()
                .filter(s -> Boolean.TRUE.equals(s.getIsDisembarkation()))
                .findFirst()
                .orElseGet(() -> stops.stream()
                        .filter(s -> s.getDepartureDayNumber() != null && s.getPlannedDepartureTime() != null)
                        .max(Comparator.comparingInt(TripPlanStop::getDepartureDayNumber)
                                .thenComparing(TripPlanStop::getPlannedDepartureTime))
                        .orElse(null));

        Long cruiseEndSec = finalStop != null
                && finalStop.getDepartureDayNumber() != null
                && finalStop.getPlannedDepartureTime() != null
                ? toSeconds(finalStop.getDepartureDayNumber(), finalStop.getPlannedDepartureTime())
                : totalDays * DAY_SEC;

        long cruiseStartSec = toSeconds(1, baselineDeparture);

        // Rule 4: Check if shifting the template to latestDeparture crosses midnight into a new day
        long latestShiftSec = trip.getLatestDeparture().toSecondOfDay() - baselineDeparture.toSecondOfDay();
        if (latestShiftSec > 0
                && finalStop != null
                && finalStop.getDepartureDayNumber() != null
                && finalStop.getPlannedDepartureTime() != null) {
            long shiftedEndOfDay = finalStop.getPlannedDepartureTime().toSecondOfDay() + latestShiftSec;
            if (shiftedEndOfDay >= DAY_SEC) {
                long extraDays = shiftedEndOfDay / DAY_SEC;
                LocalTime shiftedClock = LocalTime.ofSecondOfDay(shiftedEndOfDay % DAY_SEC);
                violations.add(PlanViolation.builder()
                        .code("LATEST_DEPARTURE_DAY_ROLLOVER")
                        .severity("ERROR")
                        .entityType("STOP")
                        .clientKey(finalStop.getClientKey())
                        .dayNumber(finalStop.getDepartureDayNumber())
                        .field("plannedDepartureTime")
                        .fieldPath("stops[clientKey=" + finalStop.getClientKey() + "].plannedDepartureTime")
                        .actionHint("EDIT_FIELD")
                        .message("Nếu khởi hành theo giờ trễ nhất ("
                                + trip.getLatestDeparture().format(HH_MM)
                                + "), giờ kết thúc tại cảng cuối sẽ dời sang ngày mới ("
                                + shiftedClock.format(HH_MM)
                                + ", +" + extraDays + " ngày), làm lệch thời lượng mẫu ("
                                + totalDays + " ngày). Hãy điều chỉnh giờ kết thúc sớm hơn hoặc thu hẹp khung giờ khởi hành.")
                        .build());
            }
        }

        if (entries == null || entries.isEmpty()) {
            return;
        }

        // Rules 2 & 3: Validate ONBOARD_ACTIVITY and SHORE_EXCURSION timing windows
        for (TripPlanEntry entry : entries) {
            if (entry.getKind() != TripPlanEntryKind.ONBOARD_ACTIVITY
                    && entry.getKind() != TripPlanEntryKind.SHORE_EXCURSION) {
                continue;
            }
            if (entry.getStartDayNumber() == null
                    || entry.getEndDayNumber() == null
                    || entry.getPlannedStartTime() == null
                    || entry.getPlannedEndTime() == null) {
                continue;
            }
            long startSec = toSeconds(entry.getStartDayNumber(), entry.getPlannedStartTime());
            long endSec = toSeconds(entry.getEndDayNumber(), entry.getPlannedEndTime());
            if (endSec <= startSec) {
                continue; // already reported by INVALID_EXCURSION_TIME / INVALID_ONBOARD_TIME
            }

            if (endSec - startSec <= MIN_DURATION_SEC) {
                violations.add(PlanViolation.builder()
                        .code("ACTIVITY_DURATION_TOO_SHORT")
                        .severity("ERROR")
                        .entityType("ENTRY")
                        .clientKey(entry.getClientKey())
                        .dayNumber(entry.getStartDayNumber())
                        .field("plannedEndTime")
                        .fieldPath("entries[clientKey=" + entry.getClientKey() + "].plannedEndTime")
                        .actionHint("EDIT_FIELD")
                        .message("Hoạt động/tour bờ '" + entry.getTitle()
                                + "' trên mẫu có cấu hình khung khởi hành phải dài hơn 60 phút.")
                        .build());
            }

            Long checkPointSec;
            Long cutoffSec;
            if (entry.getKind() == TripPlanEntryKind.SHORE_EXCURSION) {
                TripPlanStop stop = entry.getStop();
                if (stop == null || stop.getArrivalDayNumber() == null || stop.getPlannedArrivalTime() == null) {
                    continue;
                }
                checkPointSec = toSeconds(stop.getArrivalDayNumber(), stop.getPlannedArrivalTime());
                Long depSec = stop.getDepartureDayNumber() != null && stop.getPlannedDepartureTime() != null
                        ? toSeconds(stop.getDepartureDayNumber(), stop.getPlannedDepartureTime())
                        : null;
                Long allAboardSec = stop.getAllAboardTime() != null
                        ? toSeconds(
                                stop.getAllAboardDayNumber() != null
                                        ? stop.getAllAboardDayNumber()
                                        : stop.getDepartureDayNumber(),
                                stop.getAllAboardTime())
                        : null;
                if (!Boolean.TRUE.equals(stop.getIsDisembarkation())) {
                    // Intermediate port: use the earlier of allAboardTime and plannedDepartureTime
                    cutoffSec = minNonNull(allAboardSec, depSec);
                } else {
                    Long disembarkSec = stop.getDisembarkationDayNumber() != null
                            && stop.getDisembarkationStartTime() != null
                            ? toSeconds(stop.getDisembarkationDayNumber(), stop.getDisembarkationStartTime())
                            : null;
                    cutoffSec = minNonNull(disembarkSec, minNonNull(allAboardSec, depSec));
                }
            } else {
                checkPointSec = cruiseStartSec;
                cutoffSec = cruiseEndSec;
            }

            if (checkPointSec == null || cutoffSec == null) {
                continue;
            }

            if (startSec < checkPointSec) {
                violations.add(PlanViolation.builder()
                        .code("ACTIVITY_TIME_WINDOW_TOO_SHORT")
                        .severity("ERROR")
                        .entityType("ENTRY")
                        .clientKey(entry.getClientKey())
                        .dayNumber(entry.getStartDayNumber())
                        .field("plannedStartTime")
                        .fieldPath("entries[clientKey=" + entry.getClientKey() + "].plannedStartTime")
                        .actionHint("EDIT_FIELD")
                        .message("Hoạt động/tour bờ '" + entry.getTitle()
                                + "' phải bắt đầu từ thời điểm kiểm tra ("
                                + formatClock(checkPointSec) + ") trở đi.")
                        .build());
            }

            if (cutoffSec - checkPointSec < MIN_WINDOW_REMAINING_SEC) {
                violations.add(PlanViolation.builder()
                        .code("ACTIVITY_TIME_WINDOW_TOO_SHORT")
                        .severity("ERROR")
                        .entityType("ENTRY")
                        .clientKey(entry.getClientKey())
                        .dayNumber(entry.getStartDayNumber())
                        .field("plannedEndTime")
                        .fieldPath("entries[clientKey=" + entry.getClientKey() + "].plannedEndTime")
                        .actionHint("EDIT_FIELD")
                        .message("Khoảng thời gian từ thời điểm kiểm tra ("
                                + formatClock(checkPointSec)
                                + ") đến hạn (" + formatClock(cutoffSec)
                                + ") phải còn ít nhất 2 giờ để tổ chức '" + entry.getTitle() + "'.")
                        .build());
            }

            long latestAllowedEndSec = cutoffSec - BUFFER_BEFORE_CUTOFF_SEC;
            if (endSec > latestAllowedEndSec) {
                long excessMinutes = (endSec - latestAllowedEndSec + 59L) / 60L;
                violations.add(PlanViolation.builder()
                        .code("ACTIVITY_TIME_WINDOW_TOO_SHORT")
                        .severity("ERROR")
                        .entityType("ENTRY")
                        .clientKey(entry.getClientKey())
                        .dayNumber(entry.getEndDayNumber())
                        .field("plannedEndTime")
                        .fieldPath("entries[clientKey=" + entry.getClientKey() + "].plannedEndTime")
                        .actionHint("EDIT_FIELD")
                        .message("Hoạt động/tour bờ '" + entry.getTitle()
                                + "' với hạn " + formatClock(cutoffSec)
                                + " chỉ được kết thúc chậm nhất " + formatClock(latestAllowedEndSec)
                                + " (trước hạn 60 phút); giờ kết thúc " + formatClock(endSec)
                                + " vượt " + excessMinutes + " phút.")
                        .build());
            }
        }
    }

    private static long toSeconds(int dayNumber, LocalTime time) {
        return (dayNumber - 1L) * DAY_SEC + time.toSecondOfDay();
    }

    private static Long minNonNull(Long a, Long b) {
        if (a == null) return b;
        if (b == null) return a;
        return Math.min(a, b);
    }

    private static String formatClock(long timelineSeconds) {
        long mod = Math.floorMod(timelineSeconds, DAY_SEC);
        return LocalTime.ofSecondOfDay(mod).format(HH_MM);
    }
}
