package com.casms.coreiam;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetDtos.AvailabilityMode;
import static com.casms.coreiam.FleetDtos.DailyAvailabilityWindow;
import static com.casms.coreiam.ItineraryFeasibilityEngine.FeasibilityIssue;
import static com.casms.coreiam.ItineraryFeasibilityEngine.IssueSeverity;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

/**
 * SC-01 (SC-BE01 & SC-BE02): Canonical validator, normalizer, and formatter for
 * structured onboard service placement availability.
 */
final class PlacementAvailabilityValidator {
    static final String DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh";
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final ObjectMapper JSON = new ObjectMapper();

    private PlacementAvailabilityValidator() {}

    record ValidatedAvailability(
            AvailabilityMode mode,
            String timezone,
            List<DailyAvailabilityWindow> windows,
            String windowsJson,
            String summary) {}

    static ValidatedAvailability validateAndNormalize(
            AvailabilityMode mode,
            String timezoneRaw,
            List<DailyAvailabilityWindow> windowsRaw) {
        AvailabilityMode effectiveMode = mode == null ? AvailabilityMode.UNCONFIGURED : mode;
        String tz = (timezoneRaw == null || timezoneRaw.isBlank()) ? DEFAULT_TIMEZONE : timezoneRaw.trim();
        try {
            ZoneId.of(tz);
        } catch (Exception ex) {
            throw error(BAD_REQUEST);
        }

        if (effectiveMode != AvailabilityMode.FIXED_DAILY_WINDOWS) {
            if (windowsRaw != null && !windowsRaw.isEmpty()) {
                throw error(BAD_REQUEST);
            }
            return new ValidatedAvailability(effectiveMode, tz, List.of(), null, summarize(effectiveMode, tz, List.of()));
        }

        if (windowsRaw == null || windowsRaw.isEmpty()) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        List<DailyAvailabilityWindow> normalized = new ArrayList<>();
        for (DailyAvailabilityWindow w : windowsRaw) {
            if (w == null || w.startTime() == null || w.endTime() == null) {
                throw error(BAD_REQUEST);
            }
            LocalTime start = parseLocalTime(w.startTime());
            LocalTime end = parseLocalTime(w.endTime());
            boolean overnight = Boolean.TRUE.equals(w.overnight());
            if (!overnight && !end.isAfter(start)) {
                throw error(UNPROCESSABLE_ENTITY);
            }
            if (overnight && !end.isBefore(start) && !end.equals(start)) {
                // Overnight window must wrap past midnight (endTime <= startTime); e.g. 22:00 -> 02:00
                throw error(UNPROCESSABLE_ENTITY);
            }
            if (overnight && end.equals(start)) {
                throw error(UNPROCESSABLE_ENTITY);
            }
            List<String> normDays = normalizeDays(w.daysOfWeek());
            normalized.add(new DailyAvailabilityWindow(
                    start.format(HH_MM), end.format(HH_MM), overnight, normDays));
        }

        // Check for overlapping intervals across all 7 weekdays (including overnight spillover into next day)
        validateNoOverlaps(normalized);

        // Sort deterministically by startTime, endTime
        normalized.sort(Comparator.comparing(DailyAvailabilityWindow::startTime)
                .thenComparing(DailyAvailabilityWindow::endTime));

        String jsonStr;
        try {
            jsonStr = JSON.writeValueAsString(normalized);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize availability windows", ex);
        }
        return new ValidatedAvailability(effectiveMode, tz, List.copyOf(normalized), jsonStr,
                summarize(effectiveMode, tz, normalized));
    }

    private static void validateNoOverlaps(List<DailyAvailabilityWindow> windows) {
        // Represent each weekday's active minute ranges over a 7-day cyclic week [0, 10080)
        record MinuteSpan(int startMin, int endMin) {}
        List<MinuteSpan> spans = new ArrayList<>();
        for (DailyAvailabilityWindow w : windows) {
            LocalTime s = LocalTime.parse(w.startTime(), HH_MM);
            LocalTime e = LocalTime.parse(w.endTime(), HH_MM);
            int sMin = s.getHour() * 60 + s.getMinute();
            int eMin = e.getHour() * 60 + e.getMinute();
            Set<DayOfWeek> days = effectiveDays(w.daysOfWeek());
            for (DayOfWeek dow : days) {
                int dayOffset = (dow.getValue() - 1) * 1440; // MONDAY=0 .. SUNDAY=6
                if (!Boolean.TRUE.equals(w.overnight())) {
                    spans.add(new MinuteSpan(dayOffset + sMin, dayOffset + eMin));
                } else {
                    int endAbs = dayOffset + 1440 + eMin;
                    if (endAbs <= 10080) {
                        spans.add(new MinuteSpan(dayOffset + sMin, endAbs));
                    } else {
                        // Wraps Sunday night into Monday morning
                        spans.add(new MinuteSpan(dayOffset + sMin, 10080));
                        spans.add(new MinuteSpan(0, endAbs - 10080));
                    }
                }
            }
        }
        spans.sort(Comparator.comparingInt(MinuteSpan::startMin).thenComparingInt(MinuteSpan::endMin));
        for (int i = 1; i < spans.size(); i++) {
            if (spans.get(i).startMin() < spans.get(i - 1).endMin()) {
                throw error(UNPROCESSABLE_ENTITY); // Overlapping windows rejected
            }
        }
    }

    static List<DailyAvailabilityWindow> parseStoredWindows(String jsonStr) {
        if (jsonStr == null || jsonStr.isBlank()) return List.of();
        try {
            return JSON.readValue(jsonStr, new TypeReference<List<DailyAvailabilityWindow>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    static String summarize(AvailabilityMode mode, String timezone, List<DailyAvailabilityWindow> windows) {
        if (mode == null || mode == AvailabilityMode.UNCONFIGURED) {
            return "Chưa cấu hình lịch hoạt động";
        }
        if (mode == AvailabilityMode.UNRESTRICTED_DAILY) {
            return "Hoạt động hàng ngày không giới hạn khung giờ (" + timezone + ")";
        }
        if (mode == AvailabilityMode.PROGRAM_DETERMINED) {
            return "Lịch hoạt động theo chương trình chuyến đi (" + timezone + ")";
        }
        if (windows == null || windows.isEmpty()) {
            return "Chưa cấu hình khung giờ cố định (" + timezone + ")";
        }
        String joined = String.join(", ", windows.stream().map(w -> {
            String base = w.startTime() + "-" + w.endTime() + (Boolean.TRUE.equals(w.overnight()) ? " (+1d)" : "");
            if (w.daysOfWeek() != null && !w.daysOfWeek().isEmpty() && w.daysOfWeek().size() < 7) {
                return base + " [" + String.join(",", w.daysOfWeek()) + "]";
            }
            return base;
        }).toList());
        return joined + " (" + timezone + ")";
    }

    /**
     * Evaluates whether an actual offering window [startsAt, endsAt) fits completely inside
     * a single configured daily/overnight availability window (exact boundaries allowed;
     * disallowed breaks between separate windows are rejected).
     */
    static FeasibilityIssue validateWindowAgainstAvailability(
            UUID cruiseOfferingId,
            AvailabilityMode mode,
            String timezoneRaw,
            List<DailyAvailabilityWindow> windows,
            Instant startsAt,
            Instant endsAt) {
        if (mode == null || mode != AvailabilityMode.FIXED_DAILY_WINDOWS) {
            return null;
        }
        ZoneId zone = ZoneId.of((timezoneRaw == null || timezoneRaw.isBlank()) ? DEFAULT_TIMEZONE : timezoneRaw);
        ZonedDateTime zStart = startsAt.atZone(zone);
        ZonedDateTime zEnd = endsAt.atZone(zone);
        LocalDate startDate = zStart.toLocalDate();

        // Check windows anchored on startDate AND startDate.minusDays(1) (for overnight windows)
        for (LocalDate anchorDate : List.of(startDate, startDate.minusDays(1))) {
            DayOfWeek anchorDow = anchorDate.getDayOfWeek();
            for (DailyAvailabilityWindow w : windows) {
                if (!effectiveDays(w.daysOfWeek()).contains(anchorDow)) continue;
                LocalTime ws = LocalTime.parse(w.startTime(), HH_MM);
                LocalTime we = LocalTime.parse(w.endTime(), HH_MM);
                ZonedDateTime allowedStart = ZonedDateTime.of(anchorDate, ws, zone);
                LocalDate endDate = Boolean.TRUE.equals(w.overnight()) ? anchorDate.plusDays(1) : anchorDate;
                ZonedDateTime allowedEnd = ZonedDateTime.of(endDate, we, zone);

                if (!zStart.isBefore(allowedStart) && !zEnd.isAfter(allowedEnd)) {
                    return null; // Exact boundaries inclusive: valid!
                }
            }
        }

        String allowedDesc = summarize(mode, zone.getId(), windows);
        String actualDesc = zStart.toLocalDateTime() + ".." + zEnd.toLocalDateTime() + " (" + zone.getId() + ")";
        return new FeasibilityIssue(
                "PLACEMENT_AVAILABILITY_VIOLATION",
                IssueSeverity.BLOCKER,
                "SUBMIT",
                "OFFERING_WINDOW",
                cruiseOfferingId,
                "startsAt/endsAt",
                actualDesc,
                allowedDesc,
                "AVAILABILITY_WINDOW",
                null,
                List.of(cruiseOfferingId),
                "Khung giờ hoạt động nằm ngoài khung giờ phục vụ được cấu hình tại khu vực trên tàu hoặc cắt ngang khoảng nghỉ không cho phép. Cho phép: " + allowedDesc);
    }

    private static LocalTime parseLocalTime(String raw) {
        try {
            return LocalTime.parse(raw.trim(), HH_MM);
        } catch (Exception ex) {
            throw error(BAD_REQUEST);
        }
    }

    private static List<String> normalizeDays(List<String> raw) {
        if (raw == null || raw.isEmpty()) return null;
        EnumSet<DayOfWeek> set = EnumSet.noneOf(DayOfWeek.class);
        for (String d : raw) {
            if (d == null || d.isBlank()) throw error(BAD_REQUEST);
            try {
                set.add(DayOfWeek.valueOf(d.trim().toUpperCase(Locale.ROOT)));
            } catch (Exception ex) {
                throw error(BAD_REQUEST);
            }
        }
        return set.size() == 7 ? null : set.stream().map(DayOfWeek::name).toList();
    }

    private static Set<DayOfWeek> effectiveDays(List<String> days) {
        if (days == null || days.isEmpty()) return EnumSet.allOf(DayOfWeek.class);
        EnumSet<DayOfWeek> set = EnumSet.noneOf(DayOfWeek.class);
        for (String d : days) set.add(DayOfWeek.valueOf(d));
        return set;
    }
}
