-- WF-S02: separate immutable business lineage from optimistic revision.
-- No historical backfill, interval changes, evidence rewrites or enum changes.
ALTER TABLE public."ShipWorkforceRequirement"
    ADD COLUMN predecessor_id uuid REFERENCES public."ShipWorkforceRequirement"(requirement_id),
    ADD COLUMN business_version integer NOT NULL DEFAULT 1 CHECK (business_version > 0),
    ADD CONSTRAINT workforce_requirement_predecessor_not_self CHECK (predecessor_id IS DISTINCT FROM requirement_id);
CREATE INDEX workforce_requirement_predecessor_idx
    ON public."ShipWorkforceRequirement" (predecessor_id) WHERE predecessor_id IS NOT NULL;

-- Read-only projection for the current V3 ownership model. The historical views remain intact.
CREATE VIEW public."CruiseInternalStaffWorkWindow" AS
SELECT w.* FROM public."CruiseStaffWorkWindow" w
LEFT JOIN public."Service" s ON w.kind='SERVICE' AND s.service_id=w.resource_id
LEFT JOIN public."OnboardActivity" oa ON w.kind='ONBOARD' AND oa.onboard_activity_id=w.resource_id
WHERE (w.kind='SERVICE' AND s.requires_staff
    AND EXISTS (
        SELECT 1 FROM public."CruiseSupplyAssignment" a
        LEFT JOIN public."ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
        WHERE a.cruise_id=w.cruise_id AND a.status<>'CANCELLED' AND a.source_type='IN_HOUSE'
          AND (a.service_id=w.resource_id OR ss.service_id=w.resource_id)
          AND a.starts_at<=w.starts_at AND a.ends_at>=w.ends_at
    ) AND NOT EXISTS (
        SELECT 1 FROM public."CruiseSupplyAssignment" a
        LEFT JOIN public."ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
        WHERE a.cruise_id=w.cruise_id AND a.status<>'CANCELLED' AND a.source_type='OUTSOURCED'
          AND (a.service_id=w.resource_id OR ss.service_id=w.resource_id)
          AND a.starts_at<w.ends_at AND w.starts_at<a.ends_at
    ))
 OR (w.kind='ONBOARD' AND COALESCE(oa.internal_guidance_source,false) AND oa.required_staff_count>0);

CREATE VIEW public."CruiseInternalStaffCoverage" AS
SELECT DISTINCT w.cruise_id,w.window_id,d.user_id
FROM public."CruiseInternalStaffWorkWindow" w
JOIN public."CruiseStaffDutyWindow" d ON d.cruise_id=w.cruise_id AND d.kind=w.kind AND d.window_id=w.window_id
JOIN public."User" u ON u.user_id=d.user_id AND u.status='ACTIVE'
JOIN public."Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
WHERE EXISTS (SELECT 1 FROM public."UserRole" r WHERE r.user_id=u.user_id AND r.role='ONBOARD_STAFF')
 AND NOT EXISTS (SELECT 1 FROM public."UserRole" r WHERE r.user_id=u.user_id AND r.role='ADMIN')
 AND (w.kind='SERVICE' OR EXISTS (SELECT 1 FROM public."StaffActivityQualification" q
     WHERE q.user_id=u.user_id AND q.ended_at IS NULL AND q.onboard_activity_id=w.definition_id))
UNION
SELECT w.cruise_id,w.window_id,a.responsible_user_id
FROM public."CruiseInternalStaffWorkWindow" w
JOIN public."OnboardActivity" a ON w.kind='ONBOARD' AND a.onboard_activity_id=w.resource_id
JOIN public."CruiseStaff" cs ON cs.cruise_id=w.cruise_id AND cs.user_id=a.responsible_user_id AND cs.status='ACTIVE'
JOIN public."User" u ON u.user_id=cs.user_id AND u.status='ACTIVE'
JOIN public."Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
WHERE upper(cs.role_in_cruise) IN ('ONBOARD_STAFF','ACTIVITY_SERVICE_MANAGER','TOUR_COORDINATOR','PORT_COORDINATOR')
 AND NOT EXISTS (SELECT 1 FROM public."UserRole" r WHERE r.user_id=u.user_id AND r.role='ADMIN');

-- Include independently assigned internal guidance in time conflict checks without creating duplicate duties.
CREATE VIEW public."CruiseInternalStaffDutyWindow" AS
SELECT c.user_id,w.cruise_id,w.kind,w.resource_id,w.window_id,w.definition_id,w.name,w.starts_at,w.ends_at
FROM public."CruiseInternalStaffCoverage" c
JOIN public."CruiseInternalStaffWorkWindow" w USING(cruise_id,window_id);
