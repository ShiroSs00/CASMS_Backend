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
        return activityAreaDeck(area, cruiseId, lock, false);
    }

    @Transactional
    public UUID prepareActivityArea(UUID area, UUID cruiseId) {
        return activityAreaDeck(area, cruiseId, true, true);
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
                SELECT o.ship_model_object_id AS id, o.display_name AS name, o.deck_id AS "deckId", o.area_usage AS usage
                FROM "StaffingShipModel" m
                JOIN "ShipModelObject" o USING(ship_model_id)
                JOIN "Deck" d ON d.deck_id=o.deck_id AND d.ship_id=m.ship_id
                WHERE m.cruise_id=?
                  AND o.object_type='FACILITY' AND o.cabin_id IS NULL
                  AND NOT EXISTS(
                    SELECT 1 FROM "AreaServiceAssignment" a
                    WHERE a.area_object_id=o.ship_model_object_id AND a.enabled)
                  AND (
                    (o.area_usage='ACTIVITY_SPACE'
                     AND NOT (""" + SERVICE_POS_EXISTS_SQL + """
                     )
                     AND NOT (""" + SERVICE_STAFF_EXISTS_SQL + """
                     )
                    )
                    OR
                    (o.area_usage='OTHER'
                     AND NOT EXISTS(SELECT 1 FROM "PosTerminalArea" p
                                    WHERE p.area_object_id=o.ship_model_object_id AND p.enabled)
                     AND NOT EXISTS(SELECT 1 FROM "AreaStaffAssignment" st
                                    WHERE st.area_object_id=o.ship_model_object_id AND st.enabled))
                  )
                ORDER BY d.deck_number,o.display_name,o.ship_model_object_id
                """, cruiseId);
    }

    private UUID activityAreaDeck(UUID area, UUID cruiseId, boolean lock, boolean allowUnclassified) {
        var rows = jdbc.queryForList("""
                SELECT o.area_usage, o.object_type, o.cabin_id, o.ship_model_id, d.deck_id, d.ship_id,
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
                JOIN "Deck" d ON d.deck_id=o.deck_id AND d.ship_id=m.ship_id
                WHERE o.ship_model_object_id=? AND m.cruise_id=?
                """ + (lock ? " FOR UPDATE OF o" : ""), area, cruiseId);
        boolean unclassified = rows.size() == 1 && "OTHER".equals(rows.getFirst().get("area_usage"));
        boolean blockedForUsage = rows.size() != 1
                || !"FACILITY".equals(rows.getFirst().get("object_type"))
                || rows.getFirst().get("cabin_id") != null
                || Boolean.TRUE.equals(rows.getFirst().get("service_assigned"))
                || (unclassified
                        ? (!allowUnclassified
                                || Boolean.TRUE.equals(rows.getFirst().get("pos_assigned"))
                                || Boolean.TRUE.equals(rows.getFirst().get("staff_assigned")))
                        : (!"ACTIVITY_SPACE".equals(rows.getFirst().get("area_usage"))
                                || Boolean.TRUE.equals(rows.getFirst().get("service_pos_assigned"))
                                || Boolean.TRUE.equals(rows.getFirst().get("service_staff_assigned"))));
        if (blockedForUsage)
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_REQUIRED",
                    "Chọn khu vực hoạt động hợp lệ trên tàu đã phân công.");
        if (unclassified) {
            jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='ACTIVITY_SPACE' WHERE ship_model_object_id=?", area);
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            UUID actorId = auth != null && auth.getPrincipal() instanceof com.casms.security.principal.CasmsPrincipal p
                    ? p.getUserId() : null;
            String detail = "cruiseId=" + cruiseId
                    + "|shipId=" + rows.getFirst().get("ship_id")
                    + "|shipModelId=" + rows.getFirst().get("ship_model_id")
                    + "|before=OTHER|after=ACTIVITY_SPACE";
            jdbc.update("""
                    INSERT INTO audit_log (audit_id, actor_user_id, action, entity_type, entity_id, result, detail, occurred_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), actorId, "SHIP_AREA_USAGE_PROMOTED", "ShipModelObject", area,
                    "SUCCESS", detail, java.sql.Timestamp.from(Instant.now()));
        }
        return (UUID) rows.getFirst().get("deck_id");
    }

    public void requireDestination(UUID stop, UUID destination) {
        if (destination == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "CruiseStop" s JOIN "Destination" d ON d.destination_id=?
                 WHERE s.cruise_stop_id=? AND s.status NOT IN ('OMITTED','SUBSTITUTED')
                 AND d.status='ACTIVE' AND (s.destination_id=d.destination_id OR EXISTS(
                   SELECT 1 FROM "CruiseDestinationVisit" v
                    WHERE v.cruise_stop_id=s.cruise_stop_id AND v.destination_id=d.destination_id)))
                """, Boolean.class, destination, stop)))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_DESTINATION_NOT_PLANNED",
                    "The destination must be explicitly planned for this exact port call");
    }

    /** A selected tour destination must be planned for this call and reachable via its port. */
    public void requireServedDestination(UUID stop, UUID destination) {
        requireDestination(stop, destination);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                  SELECT 1 FROM "CruiseStop" s
                  JOIN "PortDestinationAccess" a ON a.port_id=s.port_id AND a.destination_id=?
                  JOIN "Port" p ON p.port_id=a.port_id AND p.status='ACTIVE'
                  JOIN "Destination" d ON d.destination_id=a.destination_id AND d.status='ACTIVE'
                  WHERE s.cruise_stop_id=?)
                """, Boolean.class, destination, stop)))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_DESTINATION_NOT_SERVED",
                    "The selected destination is not served from this port call");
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
                    requireServedDestination(stopId, (UUID) e.get("destination_id"));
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
