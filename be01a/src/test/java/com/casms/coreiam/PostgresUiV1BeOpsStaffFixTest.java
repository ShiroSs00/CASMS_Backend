package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * UI-V1 BE OPS & STAFF Consolidated Fix Verification:
 * - BE-01: Cruise template & template-version mutations restricted to CRUISE_MANAGER only;
 *          OPERATIONS_MANAGER retains read + materialize-preview + ports/route-legs/regulations/T-3 templates;
 *          RETIRED template rejects new ACTIVE template version (409).
 * - BE-02: Port operations writes (actual-events, timing-incidents, operational-estimates preview/commit)
 *          restricted to actively assigned STAFF_MANAGER only; OPERATIONS_MANAGER gets 403 on writes
 *          while retaining read access to operational-timeline and actual-itinerary.
 * - BE-03: Actual stop event sequence by stop type:
 *          Departure port (seq==1) allows ACTUAL_DEPARTURE without prior ACTUAL_ARRIVAL;
 *          Intermediate port (1 < seq < maxSeq) enforces ACTUAL_ARRIVAL -> DISEMBARK -> RETURN -> DEPARTURE;
 *          Final port (seq==maxSeq) allows ACTUAL_ARRIVAL, rejects ACTUAL_DEPARTURE (422), and never auto-completes cruise.
 * - BE-04: Cruise assignment APIs (PUT /manager and GET /assignments) return managerUsername,
 *          enforce single active assignment per role, handoff revokes old manager & grants new manager,
 *          reject wrong role / inactive user, and never leak sensitive user columns.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresUiV1BeOpsStaffFixTest {
    private static final String PASSWORD = "ChangeMe123456!";
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager tx;
    @Autowired ObjectMapper json;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void be01_cruiseTemplateMutationsRestrictedToCruiseManagerAndRetiredTemplateBlocksNewVersion() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");
        Actor sm = actor("SHIP_MANAGER");

        UUID modelVerId = createModelVersion(admin);
        UUID shipId = createShip(sm, modelVerId);
        // OPS retains Ports, Route Legs, Regulations & T-3 Checklist Templates write permissions
        UUID port1 = createPort(ops, "UIV1-P1");
        UUID port2 = createPort(ops, "UIV1-P2");
        LocalDate d0 = LocalDate.now(VN).plusDays(60);
        UUID legVerId = createRouteLeg(ops, port1, port2, modelVerId, d0.minusDays(5), d0.plusDays(60));
        expect("POST", "/api/regulations", ops, Map.of(
                "code", code("UIV1-REG"), "scopeKind", "COMMON", "title", "Safety Rule", "body", "Mandatory"), 201);
        expect("POST", "/api/inspection-checklist-templates", ops, Map.of(
                "code", code("UIV1-CHK"), "name", "T-3 Ops Check",
                "t3Policy", "HOURS_72", "t3PolicyConfirmed", false,
                "sourceReference", "UIV1-TEST",
                "items", List.of(Map.of("itemCode", "HULL", "label", "Hull OK", "mandatory", true, "seq", 1))), 201);

        // 1. OPS blocked (403) from creating a cruise template
        expect("POST", "/api/cruise-templates", ops, Map.of(
                "code", code("OPS-TPL"), "name", "Ops Should Fail", "durationDays", 3), 403);

        // 2. CRUISE_MANAGER creates template (201)
        JsonNode tpl = expect("POST", "/api/cruise-templates", cm, Map.of(
                "code", code("CM-TPL"), "name", "CM Bay 3D2N", "durationDays", 3), 201);
        UUID tplId = UUID.fromString(tpl.path("id").asText());
        long tplRev = tpl.path("revision").asLong();

        // 3. OPS blocked (403) from updating template, creating version, retiring version/template
        expect("PATCH", "/api/cruise-templates/" + tplId, ops, Map.of(
                "name", "Ops Rename Attempt", "revision", tplRev), 403);
        expect("POST", "/api/cruise-templates/" + tplId + "/versions", ops, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", port1.toString(), "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 120, "shipPortFeeVnd", 500_000L),
                        Map.of("seq", 2, "portId", port2.toString(), "arrivalOffsetMinutes", 360, "departureOffsetMinutes", 480, "shipPortFeeVnd", 500_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()))), 403);

        // 4. CRUISE_MANAGER updates template & creates version (200 / 201)
        JsonNode patched = expect("PATCH", "/api/cruise-templates/" + tplId, cm, Map.of(
                "name", "CM Bay 3D2N Updated", "revision", tplRev), 200);
        assertThat(patched.path("name").asText()).isEqualTo("CM Bay 3D2N Updated");

        JsonNode ver = expect("POST", "/api/cruise-templates/" + tplId + "/versions", cm, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", port1.toString(), "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 120, "shipPortFeeVnd", 500_000L),
                        Map.of("seq", 2, "portId", port2.toString(), "arrivalOffsetMinutes", 360, "departureOffsetMinutes", 480, "shipPortFeeVnd", 500_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()))), 201);
        UUID verId = UUID.fromString(ver.path("id").asText());

        // 5. OPS retains read & materialize-preview access (200)
        assertThat(expect("GET", "/api/cruise-templates", ops, null, 200).toString()).contains(tplId.toString());
        assertThat(expect("GET", "/api/cruise-templates/" + tplId, ops, null, 200).path("id").asText()).isEqualTo(tplId.toString());
        assertThat(expect("GET", "/api/cruise-templates/" + tplId + "/versions", ops, null, 200).size()).isEqualTo(1);
        assertThat(expect("GET", "/api/cruise-templates/" + tplId + "/versions/" + verId, ops, null, 200).path("id").asText()).isEqualTo(verId.toString());
        expect("POST", "/api/cruise-templates/" + tplId + "/materialize-preview", ops, Map.of(
                "templateVersionId", verId.toString(), "shipId", shipId.toString(),
                "departureAt", d0.atTime(8, 0).atZone(VN).toInstant().toString(), "scopeCountry", "VN"), 200);

        // 6. OPS blocked (403) from retiring template version & template
        expect("POST", "/api/cruise-templates/" + tplId + "/versions/" + verId + "/retire", ops, null, 403);
        expect("POST", "/api/cruise-templates/" + tplId + "/retire", ops, null, 403);

        // 7. CRUISE_MANAGER retires version & template (200)
        assertThat(expect("POST", "/api/cruise-templates/" + tplId + "/versions/" + verId + "/retire", cm, null, 200)
                .path("status").asText()).isEqualTo("RETIRED");
        assertThat(expect("POST", "/api/cruise-templates/" + tplId + "/retire", cm, null, 200)
                .path("status").asText()).isEqualTo("RETIRED");

        // 8. Lifecycle guard: creating a new ACTIVE version on a RETIRED template fails with 409 CONFLICT
        expect("POST", "/api/cruise-templates/" + tplId + "/versions", cm, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", port1.toString(), "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 120, "shipPortFeeVnd", 500_000L),
                        Map.of("seq", 2, "portId", port2.toString(), "arrivalOffsetMinutes", 360, "departureOffsetMinutes", 480, "shipPortFeeVnd", 500_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", legVerId.toString()))), 409);
    }

    @Test
    void be02_be03_be04_portOpsStaffOnly_stopTypeSequences_andAssignmentUsernameHandoff() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor staff1 = actor("STAFF_MANAGER");
        Actor staff2 = actor("STAFF_MANAGER");
        Actor staffUnassigned = actor("STAFF_MANAGER");
        Actor staffInactive = actor("STAFF_MANAGER");
        new TransactionTemplate(tx).executeWithoutResult(s ->
                jdbc.update("UPDATE casms_core.app_user SET status = 'DISABLED' WHERE id = ?", staffInactive.id()));

        UUID modelVerId = createModelVersion(admin);
        UUID shipId = createShip(sm, modelVerId);
        UUID port1 = createPort(ops, "SEQ-P1");
        UUID port2 = createPort(ops, "SEQ-P2");
        UUID port3 = createPort(ops, "SEQ-P3");
        UUID port4 = createPort(ops, "SEQ-P4");

        Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant dep = now.minus(16, ChronoUnit.HOURS);
        Instant ret = now.plus(36, ChronoUnit.HOURS);
        UUID cruiseId = UUID.randomUUID();
        UUID stop1Id = UUID.randomUUID();
        UUID stop2Id = UUID.randomUUID();
        UUID stop3Id = UUID.randomUUID();
        UUID stop4Id = UUID.randomUUID();
        UUID leg1Id = UUID.randomUUID();
        UUID leg2Id = UUID.randomUUID();
        UUID leg3Id = UUID.randomUUID();

        // Seed a 4-stop IN_PROGRESS cruise respecting all SQL triggers:
        // stop1 (departure), stop2 (intermediate with disembark), stop3 (intermediate no-disembark), stop4 (final)
        new TransactionTemplate(tx).executeWithoutResult(s -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise(
                        id, code, title, ship_id, model_version_id, departure_at, return_at, sale_open_at, sale_close_at,
                        scope_country, max_passengers, status, created_by, updated_by)
                    VALUES (?, ?, '4-Stop Ops Staff Fix Voyage', ?, ?, ?, ?, ?, ?, 'VN', 40, 'DRAFT', ?, ?)
                    """, cruiseId, code("UIV1-CR"), shipId, modelVerId,
                    java.sql.Timestamp.from(dep), java.sql.Timestamp.from(ret),
                    java.sql.Timestamp.from(dep.minus(10, ChronoUnit.DAYS)), java.sql.Timestamp.from(dep.minus(1, ChronoUnit.DAYS)),
                    cm.id(), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_port(id, cruise_id, seq, port_id, country_code, arrival_at, departure_at, ship_port_fee_vnd)
                    VALUES
                      (?, ?, 1, ?, 'VN', ?, ?, 500000),
                      (?, ?, 2, ?, 'VN', ?, ?, 500000),
                      (?, ?, 3, ?, 'VN', ?, ?, 500000),
                      (?, ?, 4, ?, 'VN', ?, ?, 500000)
                    """,
                    stop1Id, cruiseId, port1, java.sql.Timestamp.from(dep), java.sql.Timestamp.from(dep.plus(1, ChronoUnit.HOURS)),
                    stop2Id, cruiseId, port2, java.sql.Timestamp.from(dep.plus(4, ChronoUnit.HOURS)), java.sql.Timestamp.from(dep.plus(8, ChronoUnit.HOURS)),
                    stop3Id, cruiseId, port3, java.sql.Timestamp.from(dep.plus(10, ChronoUnit.HOURS)), java.sql.Timestamp.from(dep.plus(13, ChronoUnit.HOURS)),
                    stop4Id, cruiseId, port4, java.sql.Timestamp.from(ret.minus(2, ChronoUnit.HOURS)), java.sql.Timestamp.from(ret));
            jdbc.update("""
                    INSERT INTO casms_core.cruise_leg(
                        id, cruise_id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                        confirmed_duration_minutes_snapshot, buffer_minutes_snapshot,
                        distance_nautical_miles_snapshot, ship_max_speed_knots_snapshot, ship_max_speed_source_snapshot,
                        planned_departure_at, planned_arrival_at)
                    VALUES
                      (?, ?, 1, ?, ?, ?, ?, 150, 30, 18.0, 15.0, 'CLASSIFICATION_CERT', ?, ?),
                      (?, ?, 2, ?, ?, ?, ?, 100, 20, 12.0, 15.0, 'CLASSIFICATION_CERT', ?, ?),
                      (?, ?, 3, ?, ?, ?, ?, 150, 30, 18.0, 15.0, 'CLASSIFICATION_CERT', ?, ?)
                    """,
                    leg1Id, cruiseId, stop1Id, stop2Id, port1, port2,
                    java.sql.Timestamp.from(dep.plus(1, ChronoUnit.HOURS)), java.sql.Timestamp.from(dep.plus(4, ChronoUnit.HOURS)),
                    leg2Id, cruiseId, stop2Id, stop3Id, port2, port3,
                    java.sql.Timestamp.from(dep.plus(8, ChronoUnit.HOURS)), java.sql.Timestamp.from(dep.plus(10, ChronoUnit.HOURS)),
                    leg3Id, cruiseId, stop3Id, stop4Id, port3, port4,
                    java.sql.Timestamp.from(dep.plus(13, ChronoUnit.HOURS)), java.sql.Timestamp.from(ret.minus(2, ChronoUnit.HOURS)));
            jdbc.update("""
                    INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by, active)
                    VALUES (?, ?, ?, 'CRUISE_MANAGER', ?, true)
                    """, UUID.randomUUID(), cruiseId, cm.id(), ops.id());
            jdbc.update("""
                    UPDATE casms_core.cruise SET status = 'PENDING_APPROVAL', submitted_by = ?, submitted_at = ?, updated_by = ?
                    WHERE id = ?
                    """, cm.id(), java.sql.Timestamp.from(dep.minus(6, ChronoUnit.DAYS)), cm.id(), cruiseId);
            jdbc.update("""
                    UPDATE casms_core.cruise SET status = 'APPROVED', approved_by = ?, approved_at = ?, updated_by = ?
                    WHERE id = ?
                    """, ops.id(), java.sql.Timestamp.from(dep.minus(5, ChronoUnit.DAYS)), ops.id(), cruiseId);
            jdbc.update("""
                    UPDATE casms_core.cruise SET status = 'IN_PROGRESS', actual_departure_at = ?, started_by = ?, updated_by = ?
                    WHERE id = ?
                    """, java.sql.Timestamp.from(dep.plus(1, ChronoUnit.HOURS)), ops.id(), ops.id(), cruiseId);
        });

        // === BE-04: Assignment API returns managerUsername, rejects wrong role & inactive user ===
        // Reject wrong role (CM as STAFF_MANAGER -> 409) & inactive user (409)
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops, Map.of(
                "managerUserId", cm.id().toString(), "assignmentType", "STAFF_MANAGER"), 409);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops, Map.of(
                "managerUserId", staffInactive.id().toString(), "assignmentType", "STAFF_MANAGER"), 409);

        // Assign staff1 -> response contains managerUsername and no sensitive fields
        JsonNode assign1 = expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops, Map.of(
                "managerUserId", staff1.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        assertThat(assign1.path("managerUsername").asText()).isEqualTo(staff1.username());
        assertThat(assign1.path("active").asBoolean()).isTrue();
        assertThat(assign1.has("passwordHash")).isFalse();
        assertThat(assign1.has("email")).isFalse();

        JsonNode list1 = expect("GET", "/api/cruises/" + cruiseId + "/assignments", ops, null, 200);
        assertThat(list1.toString()).contains(staff1.username()).contains(cm.username());

        // === BE-02: Port operations write restricted to assigned STAFF_MANAGER only ===
        // OPS blocked (403) on all 5 port-ops write endpoints
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop1Id + "/actual-events", ops, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(65, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 403);
        expect("POST", "/api/cruises/" + cruiseId + "/timing-incidents", ops, Map.of(
                "cruisePortId", stop2Id.toString(), "category", "PORT_RESTRICTION",
                "delayKnown", false, "publicSafeSummary", "OPS should be forbidden",
                "clientRequestId", UUID.randomUUID().toString()), 403);
        expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates/preview", ops, Map.of(
                "targetStopId", stop2Id.toString(), "delayDeltaMinutes", 20,
                "baseRevision", 0, "publicSafeReason", "OPS forbidden"), 403);
        expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates", ops, Map.of(
                "targetStopId", stop2Id.toString(), "delayDeltaMinutes", 20,
                "baseRevision", 0, "publicSafeReason", "OPS forbidden",
                "clientRequestId", UUID.randomUUID().toString()), 403);

        // Unassigned STAFF_MANAGER also blocked (403)
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop1Id + "/actual-events", staffUnassigned, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(65, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 403);

        // Assigned staff1 succeeds on timing-incident create, patch, estimate preview & commit
        JsonNode inc = expect("POST", "/api/cruises/" + cruiseId + "/timing-incidents", staff1, Map.of(
                "cruisePortId", stop2Id.toString(), "category", "PORT_RESTRICTION",
                "delayKnown", false, "publicSafeSummary", "Berth queue delay",
                "clientRequestId", UUID.randomUUID().toString()), 201);
        UUID incId = UUID.fromString(inc.path("id").asText());
        long incRev = inc.path("revision").asLong();

        // OPS blocked (403) on PATCH timing-incident; staff1 succeeds (200)
        expect("PATCH", "/api/cruises/" + cruiseId + "/timing-incidents/" + incId, ops, Map.of(
                "status", "MONITORING", "delayKnown", true, "reportedDelayMinutes", 15, "revision", incRev), 403);
        expect("PATCH", "/api/cruises/" + cruiseId + "/timing-incidents/" + incId, staff1, Map.of(
                "status", "MONITORING", "delayKnown", true, "reportedDelayMinutes", 15, "revision", incRev), 200);

        expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates/preview", staff1, Map.of(
                "targetStopId", stop2Id.toString(), "delayDeltaMinutes", 15,
                "baseRevision", 0, "publicSafeReason", "Berth wait"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates", staff1, Map.of(
                "targetStopId", stop2Id.toString(), "delayDeltaMinutes", 15,
                "baseRevision", 0, "publicSafeReason", "Berth wait",
                "incidentId", incId.toString(), "clientRequestId", UUID.randomUUID().toString()), 200);

        // OPS retains read access on operational-timeline & actual-itinerary
        assertThat(expect("GET", "/api/cruises/" + cruiseId + "/operational-timeline", ops, null, 200)
                .path("incidents").size()).isGreaterThanOrEqualTo(1);
        expect("GET", "/api/cruises/" + cruiseId + "/actual-itinerary", ops, null, 200);

        // === BE-03: Actual Stop Event Sequence by Stop Type ===
        // 1) Departure port (seq==1): ACTUAL_DEPARTURE succeeds WITHOUT prior ACTUAL_ARRIVAL
        JsonNode dep1 = expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop1Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(65, ChronoUnit.MINUTES).toString(),
                "operationalNote", "Cast off on time", "clientEventId", UUID.randomUUID().toString()), 201);
        assertThat(dep1.path("eventType").asText()).isEqualTo("ACTUAL_DEPARTURE");

        // 2) Intermediate port (seq==2): must record ACTUAL_ARRIVAL first
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(300, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DISEMBARK", "actualAt", dep.plus(270, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_RETURN_TO_SHIP", "actualAt", dep.plus(290, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);

        // Record ACTUAL_ARRIVAL at stop 2 -> 201
        JsonNode arr2 = expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_ARRIVAL", "actualAt", dep.plus(255, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);
        UUID arr2Id = UUID.fromString(arr2.path("id").asText());

        // Cannot record ACTUAL_RETURN_TO_SHIP before ACTUAL_DISEMBARK -> 422
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_RETURN_TO_SHIP", "actualAt", dep.plus(290, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);

        // Valid intermediate sequence: DISEMBARK -> (DEPARTURE blocked while disembarked!) -> RETURN_TO_SHIP -> DEPARTURE
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DISEMBARK", "actualAt", dep.plus(270, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);
        // R01: Cannot depart after ACTUAL_DISEMBARK without ACTUAL_RETURN_TO_SHIP -> 422
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(360, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_RETURN_TO_SHIP", "actualAt", dep.plus(330, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(360, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);

        // Append-only correction on stop 2 arrival still works (v2)
        JsonNode corr2 = expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop2Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_ARRIVAL", "actualAt", dep.plus(258, ChronoUnit.MINUTES).toString(),
                "supersedesEventId", arr2Id.toString(), "correctionReason", "Bridge log confirmed 3m later",
                "clientEventId", UUID.randomUUID().toString()), 201);
        assertThat(corr2.path("eventVersion").asInt()).isEqualTo(2);

        // R01: Intermediate port (seq==3) WITHOUT disembark:
        // Inter-stop chronology rejects arrival earlier than stop2 departure -> 422
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop3Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_ARRIVAL", "actualAt", dep.plus(350, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);
        // Valid ARRIVAL -> DEPARTURE directly when no passengers disembark -> 201 / 201
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop3Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_ARRIVAL", "actualAt", dep.plus(600, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop3Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", dep.plus(720, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);

        // === BE-04 Handoff: Reassign STAFF_MANAGER from staff1 to staff2 ===
        JsonNode assign2 = expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops, Map.of(
                "managerUserId", staff2.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        assertThat(assign2.path("managerUsername").asText()).isEqualTo(staff2.username());
        assertThat(assign2.path("active").asBoolean()).isTrue();

        // Only 1 active STAFF_MANAGER assignment; both active & revoked rows expose managerUsername
        JsonNode list2 = expect("GET", "/api/cruises/" + cruiseId + "/assignments", ops, null, 200);
        int activeStaffCount = 0;
        boolean sawRevokedStaff1WithUsername = false;
        boolean sawActiveStaff2WithUsername = false;
        for (JsonNode row : list2) {
            if ("STAFF_MANAGER".equals(row.path("assignmentType").asText())) {
                if (row.path("active").asBoolean()) {
                    activeStaffCount++;
                    if (staff2.username().equals(row.path("managerUsername").asText())) sawActiveStaff2WithUsername = true;
                } else if (staff1.username().equals(row.path("managerUsername").asText())) {
                    sawRevokedStaff1WithUsername = true;
                }
            }
        }
        assertThat(activeStaffCount).isEqualTo(1);
        assertThat(sawActiveStaff2WithUsername).isTrue();
        assertThat(sawRevokedStaff1WithUsername).isTrue();

        // Old manager staff1 immediately loses write access (403); new manager staff2 gains write access!
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop4Id + "/actual-events", staff1, Map.of(
                "eventType", "ACTUAL_ARRIVAL", "actualAt", now.minus(10, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 403);

        // 3) Final port (seq==4): staff2 records ACTUAL_ARRIVAL -> 201; ACTUAL_DEPARTURE rejected -> 422
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop4Id + "/actual-events", staff2, Map.of(
                "eventType", "ACTUAL_ARRIVAL", "actualAt", now.minus(10, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 201);
        expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stop4Id + "/actual-events", staff2, Map.of(
                "eventType", "ACTUAL_DEPARTURE", "actualAt", now.minus(5, ChronoUnit.MINUTES).toString(),
                "clientEventId", UUID.randomUUID().toString()), 422);

        // Cruise must remain IN_PROGRESS (never auto-completed by final port arrival)
        String statusAfterFinalArr = jdbc.queryForObject(
                "SELECT status FROM casms_core.cruise WHERE id = ?", String.class, cruiseId);
        assertThat(statusAfterFinalArr).isEqualTo("IN_PROGRESS");

        // === R02: Preview blocked (409) when offline sync is CLOSED; read history still allowed (200) ===
        new TransactionTemplate(tx).executeWithoutResult(s -> jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, closed_at, closed_by)
                VALUES (?, 'CLOSED', now(), ?)
                ON CONFLICT (cruise_id) DO UPDATE SET sync_status = 'CLOSED', closed_at = now(), closed_by = EXCLUDED.closed_by
                """, cruiseId, ops.id()));
        expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates/preview", staff2, Map.of(
                "targetStopId", stop4Id.toString(), "delayDeltaMinutes", 10,
                "baseRevision", 0, "publicSafeReason", "Sync closed preview must fail"), 409);
        expect("GET", "/api/cruises/" + cruiseId + "/operational-timeline", staff2, null, 200);
        expect("GET", "/api/cruises/" + cruiseId + "/actual-itinerary", staff2, null, 200);
    }

    // --- Helpers ---

    private record Actor(UUID id, String username, String token) {}

    private Actor actor(String role) throws Exception {
        String username = role.toLowerCase() + "_" + UUID.randomUUID().toString().substring(0, 8);
        UUID id = UUID.randomUUID();
        new TransactionTemplate(tx).executeWithoutResult(s -> jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, status, role)
                VALUES (?, ?, ?, 'ACTIVE', ?)
                """, id, username, passwords.encode(PASSWORD), role));
        JsonNode login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200);
        return new Actor(id, username, login.path("accessToken").asText());
    }

    private UUID createModelVersion(Actor admin) throws Exception {
        var m = expect("POST", "/api/ship-models", admin, Map.of(
                "code", code("M-UIV1"), "name", "UI-V1 Standard Model",
                "manifest", Map.of(
                        "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                        "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                        "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                        "areas", List.of(Map.of("code", "A1", "deckCode", "D1", "name", "Main Hall",
                                "areaType", "ACTIVITY_SPACE", "capacity", 40,
                                "geometry", Map.of("worldMatrix", IDENTITY))))), 201);
        return UUID.fromString(m.path("version").path("id").asText());
    }

    private UUID createShip(Actor sm, UUID modelVerId) throws Exception {
        return UUID.fromString(expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("SHP")), Map.entry("name", "UI-V1 Ship"),
                Map.entry("modelVersionId", modelVerId.toString()),
                Map.entry("registrationNumber", code("VN")), Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 40),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "CLASSIFICATION_CERT")), 201).path("id").asText());
    }

    private UUID createPort(Actor ops, String prefix) throws Exception {
        return UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", code(prefix), "name", prefix + " Port", "countryCode", "VN"), 201)
                .path("id").asText());
    }

    private UUID createRouteLeg(Actor ops, UUID p1, UUID p2, UUID modelVerId, LocalDate from, LocalDate to) throws Exception {
        return UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", p1.toString()), Map.entry("destinationPortId", p2.toString()),
                Map.entry("shipModelVersionId", modelVerId.toString()),
                Map.entry("confirmedTravelMinutes", 120), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", new BigDecimal("18.5")),
                Map.entry("effectiveFrom", from.toString()), Map.entry("effectiveTo", to.toString()),
                Map.entry("sourceReference", "VN-CHART"), Map.entry("confirmedByExternal", "Bureau"),
                Map.entry("confirmedAt", Instant.now().toString())), 201).path("id").asText());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(15));
        if (actor != null) b.header("Authorization", "Bearer " + actor.token());
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode())
                .withFailMessage("Expected HTTP %d for %s %s but got %d: %s", expectedStatus, method, path, res.statusCode(), res.body())
                .isEqualTo(expectedStatus);
        return res.body().isBlank() ? json.createObjectNode() : json.readTree(res.body());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
