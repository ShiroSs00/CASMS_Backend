package com.casms.trip.service;

import com.casms.common.exception.BusinessException;
import com.casms.trip.entity.TripPlanStop;
import org.springframework.http.HttpStatus;
import java.time.LocalTime;

/** Relative port-local times; actual DST and timezone validation happens during preview. */
public final class TemplateDisembarkationPolicy {
    private TemplateDisembarkationPolicy() {}

    public static void validate(TripPlanStop stop, boolean required) {
        boolean any = stop.getDisembarkationDayNumber() != null || stop.getDisembarkationStartTime() != null
                || stop.getDisembarkationMinutes() != null;
        if (!Boolean.TRUE.equals(stop.getIsDisembarkation())) {
            if (any) fail("DISEMBARKATION_FINAL_PORT_REQUIRED", "Chỉ cấu hình trả khách tại cảng cuối.");
            return;
        }
        if (!any && !required) return;
        if (stop.getDisembarkationDayNumber() == null || stop.getDisembarkationStartTime() == null
                || stop.getDisembarkationMinutes() == null)
            fail("DISEMBARKATION_PLAN_REQUIRED", "Nhập ngày, giờ bắt đầu và thời lượng trả khách tại cảng cuối.");
        if (stop.getDisembarkationDayNumber() < 1 || stop.getDisembarkationMinutes() <= 0)
            fail("DISEMBARKATION_DURATION_INVALID", "Thời lượng trả khách phải là số phút nguyên dương.");
        long start = seconds(stop.getDisembarkationDayNumber(), stop.getDisembarkationStartTime());
        if (stop.getPlannedArrivalTime() == null || stop.getPlannedDepartureTime() == null
                || stop.getArrivalDayNumber() == null || stop.getDepartureDayNumber() == null
                || start < seconds(stop.getArrivalDayNumber(), stop.getPlannedArrivalTime())
                || start + stop.getDisembarkationMinutes() * 60L > seconds(stop.getDepartureDayNumber(), stop.getPlannedDepartureTime()))
            fail("DISEMBARKATION_OUTSIDE_WINDOW", "Khung trả khách phải nằm từ giờ cập cảng đến giờ kết thúc chuyến dự kiến.");
    }

    public static void requireTour(TripPlanStop stop, Integer endDay, LocalTime endTime) {
        if (!Boolean.TRUE.equals(stop.getIsDisembarkation())) return;
        validate(stop, true);
        long start = seconds(stop.getDisembarkationDayNumber(), stop.getDisembarkationStartTime());
        if (start - seconds(stop.getArrivalDayNumber(), stop.getPlannedArrivalTime()) < 120 * 60L)
            fail("SHORE_EXCURSION_FINAL_PORT_WINDOW_TOO_SHORT", "Không đủ 2 giờ trước khi trả khách.");
        if (endDay == null || endTime == null || seconds(endDay, endTime) > start)
            fail("EXCURSION_DISEMBARKATION_OVERLAP", "Tour trên bờ phải kết thúc trước hoặc đúng giờ bắt đầu trả khách.");
    }

    private static long seconds(int day, LocalTime time) { return (day - 1L) * 86400 + time.toSecondOfDay(); }
    private static void fail(String code, String message) { throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, message); }
}
