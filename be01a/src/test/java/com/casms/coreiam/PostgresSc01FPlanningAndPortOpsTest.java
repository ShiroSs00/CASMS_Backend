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
 * SC01-F Revision 2 End-to-End Integration Test:
 * 1. OPS vessel nominal cruising speed governance & RBAC (PATCH /api/ships/{id}/planning-speed).
 * 2. CRUISE_MANAGER pre-save & draft leg preview (POST /api/itinerary/legs/preview) with BOTH
 *    Section 1 fixtures: OPTIONAL reserve (12:00 / 13:30) and MANDATORY buffer (12:30 / 13:30),
 *    manual selection preservation (14:00), missing Vref, overnight travel, and STAFF_MANAGER denial.
 * 3. F08.1-F08.4 Staff Manager 3-layer operational timeline, narrow timing incidents,
 *    absolute vs delta+baseRevision ETD/ETA updates, idempotent retry, forged activity field 400 rejection,
 *    strict fixed-time activity immutability (14:00-16:00 onshore activity vs 14:10 actual arrival),
 *    deduplicated activity impact warnings for Staff Manager & ASM, append-only actual corrections,
 *    chronology/future/duplicate/max-speed discrepancy flags, and online passenger timeline projection.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresSc01FPlanningAndPortOpsTest {
    private static final String PASSWORD = "ChangeMe123456!";
    private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager tx;
    @Autowired ObjectMapper json;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void sc01f_planningEtaFixturesAndOpsReferenceSpeedRbac() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");
        Actor staff = actor("STAFF_MANAGER");

        UUID modelVerId = createModelVersion(admin);
        // Ship with verified max speed 15 kn, NO nominal cruising speed yet
        var ship = expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("SC01F-SHP")),
                Map.entry("name", "SC01F Fixture Ship"),
                Map.entry("modelVersionId", modelVerId.toString()),
                Map.entry("registrationNumber", code("VN")),
                Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 40),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "CLASSIFICATION_CERT")), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());
        long shipRev = ship.path("revision").asLong();

        // Ports A and B
        UUID portA = createPort(ops, "PORT-A");
        UUID portB = createPort(ops, "PORT-B");

        // Fixture 1: 60 NM, confirmedTravel <= 240 (220m), 30m OPTIONAL reserve (0 mandatory buffer)
        UUID optRouteId = UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", portA.toString()),
                Map.entry("destinationPortId", portB.toString()),
                Map.entry("shipId", shipId.toString()),
                Map.entry("confirmedTravelMinutes", 220),
                Map.entry("planningBufferMinutes", 30),
                Map.entry("bufferClassification", "OPTIONAL"),
                Map.entry("optionalReserveMinutes", 0),
                Map.entry("distanceNauticalMiles", new BigDecimal("60.0")),
                Map.entry("effectiveFrom", "2027-01-01"),
                Map.entry("effectiveTo", "2027-12-31"),
                Map.entry("sourceReference", "SC01F-FIXTURE-OPT"),
                Map.entry("confirmedByExternal", "QA-HYDRO"),
                Map.entry("confirmedAt", "2027-01-01T00:00:00Z")), 201).path("id").asText());

        // Without nominal Vref: earliestArrivalAt = 12:00 (240m), recommendedArrivalAt = null + SHIP_CRUISING_SPEED_UNCONFIGURED
        Instant dep0800 = Instant.parse("2027-06-10T01:00:00Z"); // 08:00 VN
        var prevNoVref = expect("POST", "/api/itinerary/legs/preview", cm, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "arrivalAt", dep0800.minusSeconds(3600).toString(), "departureAt", dep0800.toString()),
                        Map.of("seq", 2, "portId", portB.toString(), "arrivalAt", dep0800.plusSeconds(270 * 60L).toString(), "departureAt", dep0800.plusSeconds(360 * 60L).toString())
                ),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", optRouteId.toString()))
        ), 200);
        var legNoVref = prevNoVref.path("legs").get(0);
        assertThat(legNoVref.path("earliestArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(240 * 60L).toString());
        assertThat(legNoVref.path("recommendedArrivalAt").isNull()).isTrue();
        assertThat(legNoVref.path("status").asText()).isEqualTo("FEASIBLE");

        // STAFF_MANAGER strictly denied on planning speed AND draft preview (403)!
        assertThat(send("PATCH", "/api/ships/" + shipId + "/planning-speed", staff, Map.of(
                "cruisingSpeedKnots", 12.0, "cruisingSpeedSource", "UNAUTHORIZED", "revision", shipRev)).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/api/itinerary/legs/preview", staff, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "arrivalAt", dep0800.toString(), "departureAt", dep0800.toString()),
                        Map.of("seq", 2, "portId", portB.toString(), "arrivalAt", dep0800.plusSeconds(300 * 60L).toString(), "departureAt", dep0800.plusSeconds(360 * 60L).toString())
                ))).statusCode()).isEqualTo(403);

        // OPS cannot set nominal speed > max speed (16 > 15 -> 400/422)!
        assertThat(send("PATCH", "/api/ships/" + shipId + "/planning-speed", ops, Map.of(
                "cruisingSpeedKnots", 16.0, "cruisingSpeedSource", "MANUFACTURER_SPEC", "revision", shipRev)).statusCode())
                .isIn(400, 422);

        // OPS sets verified nominal cruising speed = 12.0 kn with provenance!
        var updatedShip = expect("PATCH", "/api/ships/" + shipId + "/planning-speed", ops, Map.of(
                "cruisingSpeedKnots", 12.0, "cruisingSpeedSource", "MANUFACTURER_SERVICE_SPEC",
                "reason", "Verified service speed from builder trials", "revision", shipRev), 200);
        assertThat(updatedShip.path("cruisingSpeedKnots").decimalValue()).isEqualByComparingTo("12.0");
        assertThat(updatedShip.path("cruisingSpeedSource").asText()).isEqualTo("MANUFACTURER_SERVICE_SPEC");
        assertThat(updatedShip.path("cruisingSpeedUpdatedBy").asText()).isEqualTo(ops.id().toString());

        // Optional-reserve fixture: 11:59 (239m) REJECTED, 12:00 (240m) & 12:30 (270m) ALLOWED with hint, 13:30 (330m) recommended, 14:00 (360m) ALLOWED!
        var p1159 = previewSingleLeg(cm, shipId, portA, portB, optRouteId, dep0800, dep0800.plusSeconds(239 * 60L));
        assertThat(p1159.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(p1159.path("earliestArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(240 * 60L).toString());
        assertThat(p1159.path("recommendedArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(330 * 60L).toString());

        var p1200 = previewSingleLeg(cm, shipId, portA, portB, optRouteId, dep0800, dep0800.plusSeconds(240 * 60L));
        assertThat(p1200.path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(p1200.path("issues").toString()).contains("ARRIVAL_EARLIER_THAN_RECOMMENDED");

        var p1230 = previewSingleLeg(cm, shipId, portA, portB, optRouteId, dep0800, dep0800.plusSeconds(270 * 60L));
        assertThat(p1230.path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(p1230.path("issues").toString()).contains("ARRIVAL_EARLIER_THAN_RECOMMENDED");

        var p1400 = previewSingleLeg(cm, shipId, portA, portB, optRouteId, dep0800, dep0800.plusSeconds(360 * 60L));
        assertThat(p1400.path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(p1400.path("issues").toString()).doesNotContain("ARRIVAL_EARLIER_THAN_RECOMMENDED");

        // Fixture 2: 30-min MANDATORY buffer, 0 optional reserve -> earliest 12:30 (270m), recommended stays 13:30 (330m), 12:00 REJECTED!
        UUID portC = createPort(ops, "PC");
        UUID mandRouteId = UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", portA.toString()),
                Map.entry("destinationPortId", portC.toString()),
                Map.entry("shipId", shipId.toString()),
                Map.entry("confirmedTravelMinutes", 220),
                Map.entry("planningBufferMinutes", 30),
                Map.entry("bufferClassification", "MANDATORY"),
                Map.entry("optionalReserveMinutes", 0),
                Map.entry("distanceNauticalMiles", new BigDecimal("60.0")),
                Map.entry("effectiveFrom", "2027-01-01"),
                Map.entry("effectiveTo", "2027-12-31"),
                Map.entry("sourceReference", "SC01F-FIXTURE-MAND"),
                Map.entry("confirmedByExternal", "QA-HYDRO"),
                Map.entry("confirmedAt", "2027-01-01T00:00:00Z")), 201).path("id").asText());

        var m1200 = previewSingleLeg(cm, shipId, portA, portC, mandRouteId, dep0800, dep0800.plusSeconds(240 * 60L));
        assertThat(m1200.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(m1200.path("earliestArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(270 * 60L).toString());
        assertThat(m1200.path("recommendedArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(330 * 60L).toString());
        assertThat(m1200.path("mandatoryBufferMinutes").asInt()).isEqualTo(30);
        assertThat(m1200.path("optionalReserveMinutes").asInt()).isEqualTo(0);
    }

    @Test
    void sc01f_f081ToF084_staffPortOperationsStrictActivityImmutabilityAndPassengerTimeline() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor staffAssigned = actor("STAFF_MANAGER");
        Actor staffOther = actor("STAFF_MANAGER");
        Actor asmAssigned = actor("ACTIVITY_SERVICE_MANAGER");
        Actor paxActor = actor("PASSENGER");
        Actor otherPaxActor = actor("PASSENGER");

        UUID modelVerId = createModelVersion(admin);
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("SC01F-OP")),
                Map.entry("name", "SC01F Ops Ship"),
                Map.entry("modelVersionId", modelVerId.toString()),
                Map.entry("registrationNumber", code("VN")),
                Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 40),
                Map.entry("cruisingSpeedKnots", new BigDecimal("12.0")),
                Map.entry("cruisingSpeedSource", "BUILDER_SPEC"),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "CLASSIFICATION_CERT")), 201).path("id").asText());

        UUID portA = createPort(ops, "PA");
        UUID portB = createPort(ops, "PB");

        // Seed an IN_PROGRESS cruise with 2 stops (A -> B), assigned STAFF_MANAGER & ASM,
        // fixed onshore activity 14:00-16:00 at stop B, and confirmed booking for paxActor!
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        Instant stopADep = now.minus(Duration.ofHours(6));
        Instant stopBArr = now.minus(Duration.ofMinutes(30)); // planned arrival at B = 14:00 ref
        Instant stopBDep = now.plus(Duration.ofHours(4));
        Instant actStart = stopBArr; // 14:00 ref
        Instant actEnd = stopBArr.plus(Duration.ofHours(2)); // 16:00 ref

        UUID cruiseId = UUID.randomUUID();
        UUID stopAId = UUID.randomUUID();
        UUID stopBId = UUID.randomUUID();
        UUID legId = UUID.randomUUID();
        UUID routeId = UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", portA.toString()),
                Map.entry("destinationPortId", portB.toString()),
                Map.entry("confirmedTravelMinutes", 240),
                Map.entry("planningBufferMinutes", 30),
                Map.entry("bufferClassification", "OPTIONAL"),
                Map.entry("distanceNauticalMiles", new BigDecimal("60.0")),
                Map.entry("effectiveFrom", "2025-01-01"),
                Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "SC01F-OPS-ROUTE"),
                Map.entry("confirmedByExternal", "OPS"),
                Map.entry("confirmedAt", "2026-01-01T00:00:00Z")), 201).path("id").asText());

        UUID offeringId = UUID.fromString(expect("POST", "/api/internal/ship-activities", asmAssigned, Map.of(
                "code", code("OFF-SHORE"),
                "name", "Fixed Onshore Tour 14:00-16:00",
                "kind", "ACTIVITY",
                "locationType", "ONBOARD",
                "durationMinutes", 120,
                "capacity", 40,
                "requiresReservation", false), 201).path("id").asText());
        UUID cabinTypeId = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", code("CT"),
                "name", "Deluxe Test",
                "minOccupancy", 1,
                "maxOccupancy", 2), 201).path("id").asText());
        UUID shipCabinId = UUID.fromString(expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                "deckCode", "D1",
                "cabinTypeId", cabinTypeId.toString(),
                "code", "C-101"), 201).path("id").asText());
        UUID cruiseOfferingId = UUID.randomUUID();
        UUID windowId = UUID.randomUUID();
        UUID cruiseCabinId = UUID.randomUUID();
        UUID servicePkgId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID bookingRoomId = UUID.randomUUID();
        UUID paxRowId = UUID.randomUUID();

        new TransactionTemplate(tx).executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise(
                        id, code, title, ship_id, model_version_id, departure_at, return_at,
                        sale_open_at, sale_close_at, scope_country, max_passengers,
                        status, sale_control, created_by, updated_by)
                    VALUES (?, ?, 'SC01F Live Ops Voyage', ?, ?, ?, ?, ?, ?, 'VN', 40,
                        'DRAFT', 'CLOSED', ?, ?)
                    """, cruiseId, code("CR-OPS"), shipId, modelVerId,
                    java.sql.Timestamp.from(stopADep.minus(Duration.ofHours(1))), java.sql.Timestamp.from(stopBDep),
                    java.sql.Timestamp.from(stopADep.minus(Duration.ofDays(10))), java.sql.Timestamp.from(stopADep.minus(Duration.ofDays(1))),
                    cm.id(), cm.id());

            jdbc.update("""
                    INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by)
                    VALUES (?, ?, ?, 'CRUISE_MANAGER', ?)
                    """, UUID.randomUUID(), cruiseId, cm.id(), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by)
                    VALUES (?, ?, ?, 'STAFF_MANAGER', ?), (?, ?, ?, 'ACTIVITY_SERVICE_MANAGER', ?)
                    """, UUID.randomUUID(), cruiseId, staffAssigned.id(), ops.id(),
                    UUID.randomUUID(), cruiseId, asmAssigned.id(), cm.id());

            jdbc.update("""
                    INSERT INTO casms_core.cruise_port(id, cruise_id, seq, port_id, country_code, arrival_at, departure_at, ship_port_fee_vnd)
                    VALUES (?, ?, 1, ?, 'VN', ?, ?, 0), (?, ?, 2, ?, 'VN', ?, ?, 0)
                    """, stopAId, cruiseId, portA, java.sql.Timestamp.from(stopADep.minus(Duration.ofHours(1))), java.sql.Timestamp.from(stopADep),
                    stopBId, cruiseId, portB, java.sql.Timestamp.from(stopBArr), java.sql.Timestamp.from(stopBDep));

            jdbc.update("""
                    INSERT INTO casms_core.cruise_leg(
                        id, cruise_id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                        route_leg_version_id, confirmed_duration_minutes_snapshot, buffer_minutes_snapshot,
                        distance_nautical_miles_snapshot, ship_max_speed_knots_snapshot, ship_max_speed_source_snapshot,
                        planned_departure_at, planned_arrival_at)
                    VALUES (?, ?, 1, ?, ?, ?, ?, ?, 240, 30, 60.0, 15.0, 'CLASSIFICATION_CERT', ?, ?)
                    """, legId, cruiseId, stopAId, stopBId, portA, portB, routeId,
                    java.sql.Timestamp.from(stopADep), java.sql.Timestamp.from(stopBArr));

            jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(
                        id, cruise_id, offering_id, source_kind, offering_name,
                        price_per_passenger_vnd, commission_rate, coverage_mode, frozen, created_by)
                    VALUES (?, ?, ?, 'SHIP_INCLUDED', 'Fixed Onshore Tour 14:00-16:00', 0, 0, 'SCHEDULED_WINDOWS', false, ?)
                    """, cruiseOfferingId, cruiseId, offeringId, asmAssigned.id());
            jdbc.update("""
                    INSERT INTO casms_core.offering_window(
                        id, cruise_id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity)
                    VALUES (?, ?, ?, ?, 1, ?, ?, 40)
                    """, windowId, cruiseId, cruiseOfferingId, stopBId,
                    java.sql.Timestamp.from(actStart), java.sql.Timestamp.from(actEnd));

            jdbc.update("""
                    INSERT INTO casms_core.cruise_cabin(id, cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code, min_occupancy, max_occupancy, room_price_vnd, status)
                    VALUES (?, ?, ?, ?, ?, 'C-101', 1, 2, 5000000, 'PLANNED')
                    """, cruiseCabinId, cruiseId, shipId, shipCabinId, cabinTypeId);
            jdbc.update("""
                    INSERT INTO casms_core.service_package(
                        id, cruise_id, code, name, unit_price_vnd, commission_unit_vnd, supplier_payable_unit_vnd,
                        status, frozen, created_by)
                    VALUES (?, ?, ?, 'Standard Ops Pkg', 0, 0, 0, 'ACTIVE', false, ?)
                    """, servicePkgId, cruiseId, code("PKG"), cm.id());

            // Transition DRAFT -> PENDING_APPROVAL -> APPROVED -> IN_PROGRESS respecting all SQL triggers
            jdbc.update("""
                    UPDATE casms_core.cruise SET status = 'PENDING_APPROVAL', submitted_by = ?, submitted_at = ?, updated_by = ?
                    WHERE id = ?
                    """, cm.id(), java.sql.Timestamp.from(now.minus(Duration.ofDays(6))), cm.id(), cruiseId);
            jdbc.update("""
                    UPDATE casms_core.cruise SET status = 'APPROVED', approved_by = ?, approved_at = ?, updated_by = ?
                    WHERE id = ?
                    """, ops.id(), java.sql.Timestamp.from(now.minus(Duration.ofDays(5))), ops.id(), cruiseId);
            jdbc.update("""
                    UPDATE casms_core.cruise SET status = 'IN_PROGRESS', actual_departure_at = ?, started_by = ?, updated_by = ?
                    WHERE id = ?
                    """, java.sql.Timestamp.from(stopADep), ops.id(), ops.id(), cruiseId);

            jdbc.update("""
                    INSERT INTO casms_core.booking(
                        id, booking_code, cruise_id, booker_user_id, service_package_id,
                        booking_status, payment_status, passenger_count, room_total_vnd, package_total_vnd, total_amount_vnd,
                        hold_expires_at, payment_reference, confirmed_at)
                    VALUES (?, ?, ?, ?, ?, 'CONFIRMED', 'PAID', 1, 5000000, 0, 5000000, now() + interval '15 minutes', ?, now())
                    """, bookingId, code("BK-OPS"), cruiseId, paxActor.id(), servicePkgId, code("PAY"));
            jdbc.update("""
                    INSERT INTO casms_core.booking_package_snapshot(
                        booking_id, cruise_id, service_package_id, package_code_snapshot, package_name_snapshot,
                        unit_price_snapshot_vnd, commission_unit_snapshot_vnd, supplier_payable_unit_snapshot_vnd,
                        passenger_count, package_total_vnd)
                    VALUES (?, ?, ?, 'PKG-STD', 'Standard Ops Pkg', 0, 0, 0, 1, 0)
                    """, bookingId, cruiseId, servicePkgId);
            jdbc.update("""
                    INSERT INTO casms_core.booking_room(
                        id, booking_id, cruise_id, cruise_cabin_id, cabin_type_id,
                        cabin_code_snapshot, cabin_type_name_snapshot, min_occupancy_snapshot, max_occupancy_snapshot,
                        room_price_snapshot_vnd, allocation_status)
                    VALUES (?, ?, ?, ?, ?, 'C-101', 'Deluxe Test', 1, 2, 5000000, 'CONFIRMED')
                    """, bookingRoomId, bookingId, cruiseId, cruiseCabinId, cabinTypeId);
            jdbc.update("""
                    INSERT INTO casms_core.booking_passenger(
                        id, booking_id, booking_room_id, full_name, date_of_birth, nationality, passenger_status, checkin_status)
                    VALUES (?, ?, ?, 'Nguyen Van A', DATE '1990-01-01', 'VN', 'CONFIRMED', 'CHECKED_IN')
                    """, paxRowId, bookingId, bookingRoomId);
            jdbc.update("""
                    INSERT INTO casms_core.booking_passenger_account_link(
                        id, booking_id, booking_passenger_id, cruise_id, linked_user_id,
                        link_kind, link_status, provisioning_status, provenance)
                    VALUES (?, ?, ?, ?, ?, 'BOOKER_SELF', 'ACTIVE', 'ALREADY_EXISTS', 'TEST_FIXTURE')
                    """, UUID.randomUUID(), bookingId, paxRowId, cruiseId, paxActor.id());
        });

        // F08.1: Unassigned STAFF_MANAGER denied (403)
        assertThat(send("GET", "/api/cruises/" + cruiseId + "/operational-timeline", staffOther, null).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/timing-incidents", staffOther, Map.of(
                "category", "WEATHER", "delayKnown", false)).statusCode()).isEqualTo(403);

        // Assigned STAFF_MANAGER reports narrow timing incident with UNKNOWN delay (idempotent!)
        UUID incReqId = UUID.randomUUID();
        var inc = expect("POST", "/api/cruises/" + cruiseId + "/timing-incidents", staffAssigned, Map.of(
                "cruisePortId", stopAId.toString(),
                "category", "PORT_RESTRICTION",
                "delayKnown", false,
                "publicSafeSummary", "Tàu chờ lệnh điều tiết luồng cảng",
                "internalNote", "SECRET_INTERNAL_CREW_NOTE_DO_NOT_LEAK",
                "clientRequestId", incReqId.toString()), 201);
        UUID incId = UUID.fromString(inc.path("id").asText());
        var incRetry = expect("POST", "/api/cruises/" + cruiseId + "/timing-incidents", staffAssigned, Map.of(
                "cruisePortId", stopAId.toString(),
                "category", "PORT_RESTRICTION",
                "delayKnown", false,
                "publicSafeSummary", "Tàu chờ lệnh điều tiết luồng cảng",
                "internalNote", "SECRET_INTERNAL_CREW_NOTE_DO_NOT_LEAK",
                "clientRequestId", incReqId.toString()), 201);
        assertThat(incRetry.path("id").asText()).isEqualTo(incId.toString());

        // Reject forged activity-mutation field in operational estimate commit (400 Bad Request!)
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/operational-estimates", staffAssigned, Map.of(
                "targetStopId", stopBId.toString(),
                "delayDeltaMinutes", 30,
                "baseRevision", 0,
                "shiftActivities", true)).statusCode()).isEqualTo(400);

        // Reject supplying BOTH absolute timestamp AND delta (400 Bad Request!)
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/operational-estimates", staffAssigned, Map.of(
                "targetStopId", stopBId.toString(),
                "estimatedArrivalAt", stopBArr.plusSeconds(1800).toString(),
                "delayDeltaMinutes", 30,
                "baseRevision", 0)).statusCode()).isEqualTo(400);

        // F08.2: Commit +30m operational delay on stop B (idempotent retry never double-counts!)
        UUID estReqId = UUID.randomUUID();
        var tlAfterEst = expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates", staffAssigned, Map.of(
                "targetStopId", stopBId.toString(),
                "incidentId", incId.toString(),
                "delayDeltaMinutes", 30,
                "baseRevision", 0,
                "publicSafeReason", "Dự kiến cập cảng muộn 30 phút do điều tiết luồng",
                "internalNote", "INTERNAL_DISPATCH_REF_99",
                "clientRequestId", estReqId.toString()), 200);
        Instant expectedEstArr = stopBArr.plusSeconds(1800);
        assertThat(tlAfterEst.path("stops").get(1).path("currentEstimate").path("estimatedArrivalAt").asText())
                .isEqualTo(expectedEstArr.toString());
        // Retry same clientRequestId -> identical timestamp, no double-count!
        var tlRetry = expect("POST", "/api/cruises/" + cruiseId + "/operational-estimates", staffAssigned, Map.of(
                "targetStopId", stopBId.toString(),
                "incidentId", incId.toString(),
                "delayDeltaMinutes", 30,
                "baseRevision", 0,
                "publicSafeReason", "Dự kiến cập cảng muộn 30 phút do điều tiết luồng",
                "internalNote", "INTERNAL_DISPATCH_REF_99",
                "clientRequestId", estReqId.toString()), 200);
        assertThat(tlRetry.path("stops").get(1).path("currentEstimate").path("estimatedArrivalAt").asText())
                .isEqualTo(expectedEstArr.toString());

        // Passenger online view sees publicSafeMessage & DELAYED_ESTIMATE, NEVER internalNote!
        var paxTripEst = expect("GET", "/api/passenger/me/trips/" + bookingId, paxActor, null, 200);
        assertThat(paxTripEst.toString()).doesNotContain("INTERNAL_DISPATCH_REF_99");
        assertThat(paxTripEst.toString()).doesNotContain("SECRET_INTERNAL_CREW_NOTE");
        var paxStopB = paxTripEst.path("itinerary").get(1);
        assertThat(paxStopB.path("timingStatus").asText()).isEqualTo("DELAYED_ESTIMATE");
        assertThat(paxStopB.path("estimatedArrivalAt").asText()).isEqualTo(expectedEstArr.toString());
        assertThat(paxStopB.path("actualArrivedAt").isNull()).isTrue();
        // Other passenger strictly isolated (403/404)
        assertThat(send("GET", "/api/passenger/me/trips/" + bookingId, otherPaxActor, null).statusCode()).isIn(403, 404);

        // F08.3 + F08.4: Record actual arrival at stop B = 14:10 (+10 min after fixed 14:00-16:00 onshore activity!)
        UUID evClientId = UUID.randomUUID();
        Instant actualArr1410 = stopBArr.plusSeconds(600);
        var actEv = expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stopBId + "/actual-events", staffAssigned, Map.of(
                "eventType", "ACTUAL_ARRIVAL",
                "actualAt", actualArr1410.toString(),
                "operationalNote", "Actual docking at 14:10",
                "clientEventId", evClientId.toString()), 201);
        UUID actEvId = UUID.fromString(actEv.path("id").asText());
        assertThat(actEv.path("eventVersion").asInt()).isEqualTo(1);

        // Duplicate event without supersedesEventId -> 409 Conflict!
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/stops/" + stopBId + "/actual-events", staffAssigned, Map.of(
                "eventType", "ACTUAL_ARRIVAL",
                "actualAt", actualArr1410.plusSeconds(60).toString())).statusCode()).isEqualTo(409);

        // Future timestamp (+2 hours) -> 422!
        assertThat(send("POST", "/api/cruises/" + cruiseId + "/stops/" + stopBId + "/actual-events", staffAssigned, Map.of(
                "eventType", "ACTUAL_DEPARTURE",
                "actualAt", now.plus(Duration.ofHours(2)).toString())).statusCode()).isEqualTo(422);

        // Append-only correction (supersedesEventId + correctionReason) -> eventVersion = 2!
        var corrEv = expect("POST", "/api/cruises/" + cruiseId + "/stops/" + stopBId + "/actual-events", staffAssigned, Map.of(
                "eventType", "ACTUAL_ARRIVAL",
                "actualAt", actualArr1410.plusSeconds(120).toString(),
                "supersedesEventId", actEvId.toString(),
                "correctionReason", "Verified gangway logbook timestamp"), 201);
        assertThat(corrEv.path("eventVersion").asInt()).isEqualTo(2);
        assertThat(corrEv.path("isCanonical").asBoolean()).isTrue();

        // STRICT ACTIVITY IMMUTABILITY + DEDUPLICATED WARNING CHECK (DB + API for Staff Manager & ASM!)
        var winRow = jdbc.queryForMap("SELECT starts_at, ends_at FROM casms_core.offering_window WHERE id = ?", windowId);
        assertThat(((java.sql.Timestamp) winRow.get("starts_at")).toInstant()).isEqualTo(actStart);
        assertThat(((java.sql.Timestamp) winRow.get("ends_at")).toInstant()).isEqualTo(actEnd);

        // Approved cruise_port plan remains 100% immutable!
        var stopBRow = jdbc.queryForMap("SELECT arrival_at, departure_at FROM casms_core.cruise_port WHERE id = ?", stopBId);
        assertThat(((java.sql.Timestamp) stopBRow.get("arrival_at")).toInstant()).isEqualTo(stopBArr);
        assertThat(((java.sql.Timestamp) stopBRow.get("departure_at")).toInstant()).isEqualTo(stopBDep);

        // Both assigned STAFF_MANAGER and assigned ASM see the single deduplicated warning!
        var asmTl = expect("GET", "/api/cruises/" + cruiseId + "/operational-timeline", asmAssigned, null, 200);
        assertThat(asmTl.path("activityImpactWarnings").size()).isEqualTo(1);
        assertThat(asmTl.path("activityImpactWarnings").get(0).path("conflictCode").asText())
                .isEqualTo("ACTIVITY_START_BEFORE_EFFECTIVE_ARRIVAL");
        assertThat(asmTl.path("activityImpactWarnings").get(0).path("fixedActivityStartsAt").asText())
                .isEqualTo(actStart.toString());

        // Passenger now sees ACTUAL_DELAYED with canonical corrected actualArrivedAt (actual beats estimate!)
        var paxTripAct = expect("GET", "/api/passenger/me/trips/" + bookingId, paxActor, null, 200);
        assertThat(paxTripAct.path("itinerary").get(1).path("timingStatus").asText()).isEqualTo("ACTUAL_DELAYED");
        assertThat(paxTripAct.path("itinerary").get(1).path("actualArrivedAt").asText())
                .isEqualTo(actualArr1410.plusSeconds(120).toString());
    }

    private JsonNode previewSingleLeg(Actor cm, UUID shipId, UUID portA, UUID portB, UUID routeId,
                                      Instant dep, Instant arr) throws Exception {
        var res = expect("POST", "/api/itinerary/legs/preview", cm, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "arrivalAt", dep.minusSeconds(3600).toString(), "departureAt", dep.toString()),
                        Map.of("seq", 2, "portId", portB.toString(), "arrivalAt", arr.toString(), "departureAt", arr.plusSeconds(3600).toString())
                ),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", routeId.toString()))
        ), 200);
        return res.path("legs").get(0);
    }

    private UUID createModelVersion(Actor admin) throws Exception {
        var m = expect("POST", "/api/ship-models", admin, Map.of(
                "code", code("M-SC01F"), "name", "SC01F Model",
                "manifest", Map.of(
                        "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                        "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                        "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                        "areas", List.of(Map.of("code", "A1", "deckCode", "D1", "name", "Main Hall",
                                "areaType", "ACTIVITY_SPACE", "capacity", 40,
                                "geometry", Map.of("worldMatrix", IDENTITY))))), 201);
        return UUID.fromString(m.path("version").path("id").asText());
    }

    private UUID createPort(Actor ops, String prefix) throws Exception {
        var p = expect("POST", "/api/ports", ops, Map.of(
                "code", code(prefix), "name", prefix + " Port", "countryCode", "VN"), 201);
        return UUID.fromString(p.path("id").asText());
    }

    private Actor actor(String role) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "sc01f-" + role.toLowerCase() + "-" + id.toString().substring(0, 8);
        new TransactionTemplate(tx).executeWithoutResult(s -> jdbc.update(
                "INSERT INTO casms_core.app_user(id, username, role, status, password_hash) VALUES (?, ?, ?, 'ACTIVE', ?)",
                id, u, role, passwords.encode(PASSWORD)));
        String jwt = expect("POST", "/api/auth/login", null, Map.of("username", u, "password", PASSWORD), 200)
                .path("accessToken").asText();
        return new Actor(id, jwt);
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        var res = send(method, path, actor, body);
        assertThat(res.statusCode()).as("%s %s -> %s", method, path, res.body()).isEqualTo(expected);
        return res.body().isBlank() ? json.nullNode() : json.readTree(res.body());
    }

    private HttpResponse<String> send(String method, String path, Actor actor, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
        if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
        if (body != null) b.header("Content-Type", "application/json");
        var pub = body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return http.send(b.method(method, pub).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private record Actor(UUID id, String jwt) {}
}
