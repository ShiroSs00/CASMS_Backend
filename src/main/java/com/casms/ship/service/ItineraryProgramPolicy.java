package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.sql.Timestamp;
import java.time.OffsetDateTime;

/** Shared operations-submission rules. Drafts and departmental preparation remain independent. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ItineraryProgramPolicy {
    private final JdbcTemplate jdbc;
    public record Issue(String code, String kind, UUID id, String message) {}

    /** Uses the same canonical contract, cost and occurrence scope as the commercial supply gate. */
    public boolean hasConfirmedExcursionSupply(UUID excursionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "ShoreExcursion" e
                    JOIN "CruiseStop" st USING(cruise_stop_id)
                    JOIN "Itinerary" i USING(itinerary_id)
                    JOIN "CruiseSupplyAssignment" x ON x.excursion_id=e.shore_excursion_id AND x.cruise_id=i.cruise_id
                    JOIN "SupplierContractOffering" o USING(offering_id)
                    JOIN "SupplierContract" k USING(contract_id)
                    JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                    WHERE e.shore_excursion_id=? AND e.status<>'CANCELLED'
                      AND x.status='CONFIRMED' AND x.supplier_id=s.supplier_id AND e.supplier_id=s.supplier_id
                      AND x.unit_cost_snapshot IS NOT NULL AND x.unit_snapshot IS NOT NULL
                      AND x.cost_component_snapshot IS NOT NULL
                      AND x.starts_at=e.start_time AND x.ends_at=e.planned_return_time
                      AND e.start_time<e.planned_return_time
                      AND s.status='ACTIVE' AND s.verification_status='VERIFIED' AND k.status='ACTIVE'
                      AND k.valid_from<=(e.start_time AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                      AND k.valid_to>=((e.planned_return_time-interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                )
                """, Boolean.class, excursionId));
    }

    public List<java.util.Map<String, Object>> v3ProgramSalePrices(UUID cruiseId) {
        return jdbc.queryForList("""
                SELECT 'SERVICE' AS kind, w.service_id AS service_id, w.service_schedule_id AS occurrence_id,
                       COALESCE(w.proposed_sale_amount, s.price) AS amount,
                       COALESCE(w.proposed_sale_currency, s.currency_code) AS currency,
                       s.unit_code AS unit_code, w.proposed_sale_reason AS adjustment_reason,
                       false AS internal_guidance
                FROM "ServiceSchedule" w JOIN "Service" s USING (service_id)
                WHERE w.cruise_id = ? AND w.status <> 'CANCELLED'
                  AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM "CruiseSupplyAssignment" a
                      JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                      WHERE a.service_schedule_id=w.service_schedule_id
                        AND a.status IN ('DRAFT','CONFIRMED')
                        AND o.fulfillment_mode='MENU_ONLY'
                  )
                UNION ALL
                SELECT 'ACTIVITY', NULL::uuid, a.onboard_activity_id, a.price, a.currency_code, 'PERSON', NULL,
                       COALESCE(a.internal_guidance_source, false)
                FROM "OnboardActivity" a
                WHERE a.cruise_id = ? AND NOT a.catalog_entry AND a.status <> 'CANCELLED'
                UNION ALL
                SELECT 'SHORE', NULL::uuid, e.shore_excursion_id, e.price, e.currency_code, 'PERSON', NULL,
                       false
                FROM "Itinerary" i JOIN "CruiseStop" st USING (itinerary_id)
                JOIN "ShoreExcursion" e USING (cruise_stop_id)
                WHERE i.cruise_id = ? AND e.status <> 'CANCELLED'
                ORDER BY kind, occurrence_id
                """, cruiseId, cruiseId, cruiseId);
    }

    public List<Issue> v3CommercialSupplyIssues(UUID cruiseId) {
        return jdbc.query("""
                WITH voyage AS (
                    SELECT ?::uuid AS id WHERE EXISTS (SELECT FROM "StaffingRequest"
                        WHERE cruise_id=? AND workflow_version='V3' AND status NOT IN ('CANCELLED','RETURNED'))
                ), program AS (
                    SELECT 'SERVICE' AS kind,w.service_schedule_id AS id,w.starts_at,w.ends_at,
                        COALESCE(w.proposed_sale_amount,s.price) AS price,
                        COALESCE(w.proposed_sale_currency,s.currency_code) AS currency_code,
                        false AS internal_guidance_source, NULL::uuid AS source_activity_id, NULL::uuid AS responsible_user_id
                    FROM voyage v JOIN "ServiceSchedule" w ON w.cruise_id=v.id JOIN "Service" s USING(service_id)
                    WHERE w.status<>'CANCELLED' AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                      AND NOT EXISTS (
                          SELECT 1 FROM "CruiseSupplyAssignment" a
                          JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                          WHERE a.service_schedule_id=w.service_schedule_id
                            AND a.status IN ('DRAFT','CONFIRMED')
                            AND o.fulfillment_mode='MENU_ONLY'
                      )
                    UNION ALL
                    SELECT 'ACTIVITY',a.onboard_activity_id,a.start_time,a.end_time,a.price,a.currency_code,
                        COALESCE(a.internal_guidance_source,false), a.source_activity_id, a.responsible_user_id
                    FROM voyage v JOIN "OnboardActivity" a ON a.cruise_id=v.id
                    WHERE NOT a.catalog_entry AND a.status<>'CANCELLED'
                    UNION ALL
                    SELECT 'SHORE',e.shore_excursion_id,e.start_time,e.planned_return_time,e.price,e.currency_code,
                        false, NULL::uuid, NULL::uuid
                    FROM voyage v JOIN "Itinerary" i ON i.cruise_id=v.id JOIN "CruiseStop" st USING(itinerary_id)
                    JOIN "ShoreExcursion" e USING(cruise_stop_id) WHERE e.status<>'CANCELLED'
                )
                SELECT p.kind,p.id,'V3_PROGRAM_PRICE_REQUIRED' AS code FROM program p
                WHERE p.price IS NULL OR p.price<0 OR nullif(btrim(p.currency_code),'') IS NULL
                UNION ALL
                SELECT p.kind,p.id,'V3_INTERNAL_GUIDANCE_INVALID' AS code FROM program p
                WHERE p.kind='ACTIVITY' AND p.internal_guidance_source
                  AND (
                    p.price IS NULL OR p.price <> 0
                    OR NOT EXISTS (
                        SELECT 1 FROM "OnboardActivity" cat
                        WHERE cat.onboard_activity_id=p.source_activity_id
                          AND cat.catalog_entry AND COALESCE(cat.internal_guidance_allowed, false)
                    )
                    OR p.responsible_user_id IS NULL
                    OR NOT EXISTS (
                        SELECT 1 FROM "CruiseStaff" cs
                        JOIN "User" u ON u.user_id=cs.user_id AND u.status='ACTIVE'
                        JOIN "Employee" emp ON emp.user_id=cs.user_id AND emp.status='ACTIVE'
                        WHERE cs.cruise_id=? AND cs.user_id=p.responsible_user_id AND cs.status='ACTIVE'
                          AND upper(cs.role_in_cruise) IN ('ONBOARD_STAFF','ACTIVITY_SERVICE_MANAGER','TOUR_COORDINATOR','PORT_COORDINATOR')
                          AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ADMIN')
                    )
                  )
                UNION ALL
                SELECT p.kind,p.id,'V3_INTERNAL_GUIDANCE_CONFLICT' AS code FROM program p
                WHERE p.kind='ACTIVITY' AND p.internal_guidance_source
                  AND EXISTS (
                      SELECT 1 FROM "CruiseSupplyAssignment" x
                      WHERE x.cruise_id=? AND x.activity_id=p.id AND x.status<>'CANCELLED'
                  )
                UNION ALL
                SELECT p.kind,p.id,'V3_PROGRAM_SUPPLY_REQUIRED' FROM program p
                WHERE NOT (p.kind='ACTIVITY' AND p.internal_guidance_source)
                  AND NOT EXISTS (
                    SELECT FROM "CruiseSupplyAssignment" x JOIN "SupplierContractOffering" o USING(offering_id)
                    JOIN "SupplierContract" k USING(contract_id) JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                    WHERE x.cruise_id=? AND x.status<>'CANCELLED' AND x.supplier_id=s.supplier_id
                      AND x.unit_cost_snapshot IS NOT NULL AND x.unit_snapshot IS NOT NULL
                      AND x.cost_component_snapshot IS NOT NULL AND x.starts_at=p.starts_at AND x.ends_at=p.ends_at
                      AND p.starts_at<p.ends_at AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                      AND k.status='ACTIVE'
                      AND k.valid_from<=(p.starts_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                      AND k.valid_to>=((p.ends_at-interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                      AND CASE p.kind WHEN 'SERVICE' THEN x.service_schedule_id=p.id
                          WHEN 'ACTIVITY' THEN x.activity_id=p.id ELSE x.excursion_id=p.id END)
                ORDER BY 1,2,3
                """, (rs,row) -> {
                    String code = rs.getString(3);
                    String msg = switch (code) {
                        case "V3_PROGRAM_PRICE_REQUIRED" -> "Chương trình chưa có giá bán hợp lệ.";
                        case "V3_INTERNAL_GUIDANCE_INVALID" -> "Hoạt động do nội bộ thực hiện phải miễn phí (0), thuộc danh mục được phép và có nhân sự nội bộ đang hoạt động được phân công vào chuyến.";
                        case "V3_INTERNAL_GUIDANCE_CONFLICT" -> "Hoạt động đang đồng thời có phân công nội bộ và phân công nhà cung cấp; mỗi hoạt động chỉ được có một bên thực hiện.";
                        default -> "Chương trình chưa có nguồn cung và giá vốn còn hiệu lực.";
                    };
                    return new Issue(code,rs.getString(1),rs.getObject(2,UUID.class),msg);
                }, cruiseId,cruiseId,cruiseId,cruiseId,cruiseId);
    }

    /** Same lock order as staged edits: cruise, then itinerary, before reading transition state. */
    @Transactional
    public void lockForTransition(UUID itineraryId) {
        var rows = jdbc.queryForList("SELECT cruise_id FROM \"Itinerary\" WHERE itinerary_id=?", itineraryId);
        if (rows.isEmpty()) return; // transition service retains its normal not-found response
        jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=? FOR UPDATE", rows.getFirst().get("cruise_id"));
        jdbc.queryForList("SELECT itinerary_id FROM \"Itinerary\" WHERE itinerary_id=? FOR UPDATE", itineraryId);
    }

    public static Instant instant(Object value) {
        if (value instanceof Timestamp t) return t.toInstant();
        if (value instanceof OffsetDateTime t) return t.toInstant();
        return value instanceof Instant t ? t : null;
    }

    public static void requireWindow(Instant start, Instant end, Instant earliest, Instant latest, String code) {
        if (start == null || end == null || earliest == null || latest == null
                || !end.isAfter(start) || start.isBefore(earliest) || end.isAfter(latest))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code,
                    "Thời gian bắt đầu và kết thúc phải hợp lệ và nằm trọn trong khung giờ chuyến khởi hành hoặc lần ghé cảng.");
    }

    public UUID requireActivityArea(UUID area, UUID cruiseId, boolean lock) {
        return activityAreaDeck(area, cruiseId, lock);
    }

    @Transactional
    public UUID prepareActivityArea(UUID area, UUID cruiseId) {
        return activityAreaDeck(area, cruiseId, true);
    }

    private static final String SERVICE_POS_EXISTS_SQL = """
            EXISTS(SELECT 1 FROM "PosTerminalArea" p
                   JOIN "PosTerminal" t ON t.terminal_id=p.terminal_id
                   WHERE p.area_object_id=o.ship_model_object_id AND p.enabled AND t.enabled
                     AND (t.permissions && ARRAY['SERVICE_READ','SERVICE_REQUEST_READ','SERVICE_REQUEST_ASSIGN','SERVICE_REQUEST_EXECUTE','SERVICE_SALE']::text[]
                          OR EXISTS(SELECT 1 FROM "PosAreaServicePermission" pasp
                                    WHERE pasp.terminal_id=p.terminal_id AND pasp.area_object_id=p.area_object_id AND pasp.enabled)))
            """;

    private static final String SERVICE_STAFF_EXISTS_SQL = """
            EXISTS(SELECT 1 FROM "AreaStaffAssignment" st
                   JOIN "StaffServiceAssignment" ssa ON ssa.assignment_id=st.assignment_id AND ssa.enabled
                   WHERE st.area_object_id=o.ship_model_object_id AND st.enabled)
            """;

    public List<Map<String, Object>> eligibleActivityAreas(UUID cruiseId) {
        return jdbc.queryForList("""
                SELECT o.ship_model_object_id AS id, o.display_name AS name, o.deck_id AS "deckId", o.area_usage AS usage, o.ship_model_id AS "modelId", model.status AS "modelStatus"
                FROM "StaffingShipModel" m
                JOIN "ShipModelObject" o USING(ship_model_id)
                JOIN "ShipModel" model ON model.ship_model_id=o.ship_model_id AND model.ship_id=m.ship_id
                JOIN "Cruise" c ON c.cruise_id=m.cruise_id AND c.ship_id=m.ship_id
                JOIN "Deck" d ON d.deck_id=o.deck_id AND d.ship_id=m.ship_id
                WHERE m.cruise_id=?
                  AND o.object_type='FACILITY' AND o.cabin_id IS NULL
                  AND NOT EXISTS(
                    SELECT 1 FROM "AreaServiceAssignment" a
                    WHERE a.area_object_id=o.ship_model_object_id AND a.enabled)
                  AND model.status='READY' AND o.area_usage='ACTIVITY_SPACE'
                  AND NOT (""" + SERVICE_POS_EXISTS_SQL + """
                  )
                  AND NOT (""" + SERVICE_STAFF_EXISTS_SQL + """
                  )
                ORDER BY d.deck_number,o.display_name,o.ship_model_object_id
                """, cruiseId);
    }

    private UUID activityAreaDeck(UUID area, UUID cruiseId, boolean lock) {
        if (lock) jdbc.queryForList("""
                SELECT s.ship_id FROM "Ship" s JOIN "Cruise" c ON c.ship_id=s.ship_id
                WHERE c.cruise_id=? FOR UPDATE OF s
                """, cruiseId);
        var rows = jdbc.queryForList("""
                SELECT o.area_usage, o.object_type, o.cabin_id, o.ship_model_id, d.deck_id, d.ship_id, model.status AS model_status,
                       EXISTS(SELECT 1 FROM "AreaServiceAssignment" s
                              WHERE s.area_object_id=o.ship_model_object_id AND s.enabled) AS service_assigned,
                       """ + SERVICE_POS_EXISTS_SQL + """
                       AS service_pos_assigned,
                       EXISTS(SELECT 1 FROM "PosTerminalArea" p
                              WHERE p.area_object_id=o.ship_model_object_id AND p.enabled) AS pos_assigned,
                       """ + SERVICE_STAFF_EXISTS_SQL + """
                       AS service_staff_assigned,
                       EXISTS(SELECT 1 FROM "AreaStaffAssignment" st
                              WHERE st.area_object_id=o.ship_model_object_id AND st.enabled) AS staff_assigned
                FROM "ShipModelObject" o JOIN "StaffingShipModel" m USING(ship_model_id)
                JOIN "ShipModel" model ON model.ship_model_id=o.ship_model_id AND model.ship_id=m.ship_id
                JOIN "Cruise" c ON c.cruise_id=m.cruise_id AND c.ship_id=m.ship_id
                JOIN "Deck" d ON d.deck_id=o.deck_id AND d.ship_id=m.ship_id
                WHERE o.ship_model_object_id=? AND m.cruise_id=?
                """ + (lock ? " FOR UPDATE OF model,o" : ""), area, cruiseId);
        if (rows.size() != 1)
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_MODEL_MISMATCH",
                    "Khu vực không thuộc mô hình đang được chọn cho tàu của chuyến. Tải lại danh sách và chọn khu vực trên đúng mô hình.");
        var row = rows.getFirst();
        if (!"READY".equals(row.get("model_status")))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_MODEL_NOT_READY",
                    "Mô hình khu vực chưa sẵn sàng. Quản trị viên cần hoàn tất kiểm tra và phát hành mô hình trước khi gán hoạt động.");
        if (!"FACILITY".equals(row.get("object_type")) || row.get("cabin_id") != null
                || !"ACTIVITY_SPACE".equals(row.get("area_usage")))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_INCOMPATIBLE",
                    "Khu vực chưa được phân loại để tổ chức hoạt động. Chọn khu vực hoạt động đã được cấu hình; không tự đổi phân loại khi gán lịch.");
        if (Boolean.TRUE.equals(row.get("service_assigned"))
                || Boolean.TRUE.equals(row.get("service_pos_assigned"))
                || Boolean.TRUE.equals(row.get("service_staff_assigned")))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_RESOURCE_CONFLICT",
                    "Khu vực đang được dùng cho dịch vụ hoặc POS dịch vụ. Chọn khu vực hoạt động khác hoặc yêu cầu Quản lý tàu xử lý bố trí xung đột.");
        return (UUID) rows.getFirst().get("deck_id");
    }

    public void requireDestination(UUID stop, UUID destination) {
        if (destination == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "CruiseStop" s
                 JOIN "Port" p ON p.port_id=s.port_id AND p.status='ACTIVE'
                 JOIN "Destination" d ON d.destination_id=?
                 WHERE s.cruise_stop_id=? AND s.status NOT IN ('OMITTED','SUBSTITUTED')
                 AND d.status='ACTIVE' AND (s.destination_id=d.destination_id OR EXISTS(
                   SELECT 1 FROM "CruiseDestinationVisit" v
                    WHERE v.cruise_stop_id=s.cruise_stop_id AND v.destination_id=d.destination_id)))
                """, Boolean.class, destination, stop)))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_DESTINATION_NOT_PLANNED",
                    "The active destination must be explicitly planned for this exact active port call");
    }

    public List<Issue> issues(UUID cruiseId) {
        var issues = new ArrayList<Issue>();
        var cruises = jdbc.queryForList("SELECT * FROM \"Cruise\" WHERE cruise_id=?", cruiseId);
        if (cruises.isEmpty()) return List.of(new Issue("CRUISE_REQUIRED", "CRUISE", cruiseId, "Cruise not found"));
        var cruise = cruises.getFirst();
        try { requireWindow(instant(cruise.get("departure_datetime")), instant(cruise.get("return_datetime")),
                instant(cruise.get("departure_datetime")), instant(cruise.get("return_datetime")), "CRUISE_TIMES_REQUIRED"); }
        catch (BusinessException ex) { issues.add(issue(ex, "CRUISE", cruiseId)); }
        for (var a : jdbc.queryForList("SELECT * FROM \"OnboardActivity\" WHERE cruise_id=? AND status<>'CANCELLED'", cruiseId)) {
            UUID id = (UUID) a.get("onboard_activity_id");
            try {
                requireWindow(instant(a.get("start_time")), instant(a.get("end_time")),
                        instant(cruise.get("departure_datetime")), instant(cruise.get("return_datetime")), "ACTIVITY_OUTSIDE_CRUISE");
                requireActivityArea((UUID) a.get("area_object_id"), cruiseId, false);
                requireDetails(a.get("capacity"), a.get("price"), a.get("currency_code"), a.get("location"));
            } catch (BusinessException ex) { issues.add(issue(ex, "ACTIVITY", id)); }
        }
        Instant previousDeparture = null;
        for (var stop : jdbc.queryForList("""
                SELECT s.* FROM "CruiseStop" s JOIN "Itinerary" i USING(itinerary_id)
                WHERE i.cruise_id=? AND s.status NOT IN ('OMITTED','SUBSTITUTED') ORDER BY s.stop_order
                """, cruiseId)) {
            UUID stopId = (UUID) stop.get("cruise_stop_id");
            Instant arrival = instant(stop.get("planned_arrival")), departure = instant(stop.get("planned_departure"));
            if (arrival == null || departure == null || !departure.isAfter(arrival)
                    || previousDeparture != null && arrival.isBefore(previousDeparture))
                issues.add(new Issue("PORT_CALL_TIMES_INVALID", "PORT_CALL", stopId, "Complete ordered arrival/departure times without overlapping port calls"));
            Instant allAboard = instant(stop.get("all_aboard_time"));
            if (allAboard != null && (arrival == null || departure == null || allAboard.isBefore(arrival) || allAboard.isAfter(departure)))
                issues.add(new Issue("PORT_CALL_TIMES_INVALID", "PORT_CALL", stopId, "All-aboard time must fit the port call"));
            if ("NORMAL".equals(Objects.toString(stop.get("call_type")))) {
                try { requireWindow(arrival, departure, instant(cruise.get("departure_datetime")),
                        instant(cruise.get("return_datetime")), "PORT_CALL_OUTSIDE_CRUISE"); }
                catch (BusinessException ex) { issues.add(issue(ex, "PORT_CALL", stopId)); }
            }
            previousDeparture = departure;
            for (var e : jdbc.queryForList("SELECT * FROM \"ShoreExcursion\" WHERE cruise_stop_id=? AND status<>'CANCELLED'", stopId)) {
                UUID id = (UUID) e.get("shore_excursion_id");
                try {
                    validateExcursionTimes(stop, instant(e.get("start_time")), instant(e.get("planned_return_time")), cruise);
                    requireDestination(stopId, (UUID) e.get("destination_id"));
                    requireDetails(e.get("maximum_capacity"), e.get("price"), e.get("currency_code"), e.get("meeting_point"));
                    if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"Supplier\" WHERE supplier_id=? AND status='ACTIVE' AND verification_status='VERIFIED')", Boolean.class, e.get("supplier_id"))))
                        throw new BusinessException("EXCURSION_SUPPLIER_INVALID", "Excursion supplier must remain active and verified");
                } catch (BusinessException ex) { issues.add(issue(ex, "EXCURSION", id)); }
            }
        }
        return List.copyOf(issues);
    }

    public void validateExcursionTimes(Map<String, Object> stop, Instant start, Instant end, Map<String, Object> cruise) {
        Instant departure = instant(stop.get("planned_departure"));
        Instant deadline = instant(stop.get("all_aboard_time"));
        if (deadline == null || departure != null && deadline.isAfter(departure)) deadline = departure;
        Instant arrival = instant(stop.get("planned_arrival"));
        Instant disembarkation = requireFinalPortTourWindow(stop, cruise);
        if (disembarkation != null && end != null && end.isAfter(disembarkation)) {
            throw new BusinessException("EXCURSION_DISEMBARKATION_OVERLAP",
                    "Tour bờ phải kết thúc trước hoặc đúng giờ bắt đầu trả khách.");
        }
        if (arrival != null && stop.get("tender_transfer_minutes") instanceof Number minutes)
            arrival = arrival.plusSeconds(Math.max(0, minutes.longValue()) * 60);
        requireWindow(start, end, arrival, deadline, "EXCURSION_OUTSIDE_PORT_CALL");
        if (!end.isBefore(deadline)) throw new BusinessException("EXCURSION_OUTSIDE_PORT_CALL", "Return before all-aboard/departure");
        requireWindow(start, end, instant(cruise.get("departure_datetime")), instant(cruise.get("return_datetime")), "EXCURSION_OUTSIDE_CRUISE");
    }

    public Instant requireFinalPortTourWindow(Map<String,Object> stop, Map<String,Object> cruise) {
        Instant arrival=instant(stop.get("planned_arrival")), departure=instant(stop.get("planned_departure"));
        Instant disembarkation = validDisembarkationStart(stop);
        boolean finalPort = departure != null && Objects.equals(departure, instant(cruise.get("return_datetime")));
        if (!finalPort && stop.get("cruise_stop_id") != null && cruise.get("cruise_id") != null)
            finalPort = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM "CruiseStop" s JOIN "Itinerary" i USING(itinerary_id)
                    JOIN "Cruise" c USING(cruise_id) WHERE s.cruise_stop_id=? AND c.cruise_id=? AND s.port_id=c.return_port_id
                    AND NOT EXISTS(SELECT 1 FROM "CruiseStop" later WHERE later.itinerary_id=s.itinerary_id AND later.stop_order>s.stop_order))
                    """, Boolean.class, stop.get("cruise_stop_id"), cruise.get("cruise_id")));
        if (finalPort && disembarkation == null)
            throw new BusinessException("DISEMBARKATION_PLAN_REQUIRED", "Cần nhập giờ trả khách trước khi thêm tour.");
        ActivityTimingPolicy.requireShoreExcursionBeforeDisembarkation(arrival, disembarkation);
        return disembarkation;
    }

    static Instant validDisembarkationStart(Map<String, Object> stop) {
        Instant disembarkation = instant(stop.get("disembarkation_starts_at"));
        Instant departure = instant(stop.get("planned_departure"));
        return disembarkation != null && instant(stop.get("planned_arrival")) != null
                && Objects.equals(instant(stop.get("planned_arrival")), instant(stop.get("disembarkation_planned_arrival")))
                && stop.get("disembarkation_minutes") instanceof Number minutes && minutes.longValue() > 0
                && !disembarkation.isBefore(instant(stop.get("planned_arrival")))
                && departure != null && !disembarkation.plusSeconds(minutes.longValue() * 60).isAfter(departure)
                ? disembarkation : null;
    }

    public static void requireDetails(Object capacity, Object price, Object currency, Object location) {
        String curr = Objects.toString(currency, "").trim().toUpperCase(Locale.ROOT);
        if (!(capacity instanceof Number n) || n.intValue() < 1 || !(price instanceof BigDecimal p)
                || p.signum() < 0 || (!"USD".equals(curr) && !"VND".equals(curr))
                || location == null || location.toString().isBlank())
            throw new BusinessException("PROGRAM_DETAILS_REQUIRED", "Positive capacity, explicit price/currency and location are required");
    }

    private Issue issue(BusinessException ex, String kind, UUID id) {
        return new Issue(ex.getCode(), kind, id, ex.getMessage());
    }

    public void requireComplete(UUID cruiseId) {
        var issues = issues(cruiseId);
        if (!issues.isEmpty()) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                "ITINERARY_PROGRAMS_INCOMPLETE", "Complete selected programs before sending to operations",
                Map.of("issues", issues));
    }
}
