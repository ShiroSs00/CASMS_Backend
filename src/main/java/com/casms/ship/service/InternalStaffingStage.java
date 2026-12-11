package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.UUID;

/** Shared V3 gate for options and mutations; legacy HR-before-ship remains readable. */
public final class InternalStaffingStage {
    private InternalStaffingStage() {}

    public static boolean isV3(JdbcTemplate jdbc, UUID cruiseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=?
                    AND workflow_version='V3' AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId));
    }

    public static boolean editable(JdbcTemplate jdbc, UUID cruiseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" r JOIN "Cruise" c USING(cruise_id)
                    LEFT JOIN "CruisePlanReview" p USING(cruise_id)
                    WHERE r.cruise_id=? AND r.workflow_version='V3' AND r.status='SHIP_REVIEWED'
                      AND c.status='DRAFT' AND COALESCE(p.status,'DRAFT') IN ('DRAFT','WITHDRAWN','REVISION_REQUESTED'))
                """, Boolean.class, cruiseId));
    }

    public static boolean hasUncoveredWork(JdbcTemplate jdbc, UUID cruiseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "CruiseInternalStaffWorkWindow" w
                    LEFT JOIN "CruiseServiceOperationalWindow" ow ON w.kind='SERVICE' AND ow.operational_window_id=w.window_id
                    LEFT JOIN "ServiceSchedule" ss ON w.kind='SERVICE' AND ss.service_schedule_id=w.window_id
                    LEFT JOIN "OnboardActivity" oa ON w.kind='ONBOARD' AND oa.onboard_activity_id=w.window_id
                    WHERE w.cruise_id=? AND (SELECT count(DISTINCT c.user_id) FROM "CruiseInternalStaffCoverage" c
                        WHERE c.cruise_id=w.cruise_id AND c.window_id=w.window_id
                          AND NOT EXISTS (
                              SELECT 1 FROM (
                                  SELECT user_id,cruise_id,window_id,starts_at,ends_at FROM "CruiseStaffDutyWindow"
                                  UNION SELECT user_id,cruise_id,window_id,starts_at,ends_at FROM "CruiseInternalStaffDutyWindow"
                              ) other
                              WHERE other.user_id=c.user_id AND (other.cruise_id<>w.cruise_id OR other.window_id<>w.window_id)
                                AND other.starts_at<w.ends_at AND w.starts_at<other.ends_at))
                        < COALESCE(ow.required_staff_count,ss.required_staff_count,oa.required_staff_count,0))
                """, Boolean.class, cruiseId));
    }

    public static void requireEditable(JdbcTemplate jdbc, UUID cruiseId) {
        if (isV3(jdbc, cruiseId) && !editable(jdbc, cruiseId)) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_STAFFING_NOT_WITH_HR",
                    "Chỉ phân công sau khi rà soát tàu và trước khi trình hồ sơ chuyến.");
        }
    }
}
