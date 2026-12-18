package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * SC01-F-R1 Hardening Integration Tests (V43):
 * Covers BE-F01 (approved snapshot parity + legacy readback),
 * BE-F02 (insert-stop canonical physical min + overnight shift),
 * BE-F03 (draft preview zero sentinel, port eligibility, duplicate pins, RBAC),
 * BE-F04 (unified cruising speed provenance + legacy unsourced warning),
 * BE-F05 (numeric boundaries, concurrent route creation, CONFIRMED immutability).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresSc01FR1HardeningTest {
    private static final String PASSWORD = "StrongPassword!123";
    private static final List<Double> IDENTITY = List.of(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0
    );

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager tx;
    @Autowired ObjectMapper json;
    @Autowired ItineraryService itineraryService;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void r1_01_approvedSnapshotParityPostApprovalIsolationAndLegacyCompatibility() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");

        UUID mvId = createModelVersion(admin);
        var ship = expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("R1SH")), Map.entry("name", "R1 Snapshot Ship"),
                Map.entry("modelVersionId", mvId.toString()),
                Map.entry("registrationNumber", code("VN")), Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 60),
                Map.entry("cruisingSpeedKnots", new BigDecimal("12.0")),
                Map.entry("cruisingSpeedSource", "SYNTHETIC_TRIAL_SPEC"),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "SYNTHETIC_REGISTRY_CERT")), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());
        long shipRev = ship.path("revision").asLong();

        UUID portA = createPort(ops, "R1A");
        UUID portB = createPort(ops, "R1B");
        UUID portC = createPort(ops, "R1C");

        // Fixture A: D=60 NM, Vmax=15, Vref=12, Tconfirm=220m, buffer=30 OPTIONAL, optReserve=0 -> min=240, rec=330
        UUID routeOptA = createRoute(ops, portA, portB, shipId, 220, 30, "OPTIONAL", 0, "60.0", "2027-01-01", "2027-12-31");
        // Fixture C: D=60 NM, Tconfirm=220m, buffer=30 OPTIONAL, optReserve=15 -> M=0, O=45, min=240, rec=345
        UUID routeOptC = createRoute(ops, portB, portC, shipId, 220, 30, "OPTIONAL", 15, "60.0", "2027-01-01", "2027-12-31");

        // Depart 08:00 ICT = 01:00 UTC
        Instant depA = Instant.parse("2027-06-10T01:00:00Z");
        Instant arrB = depA.plusSeconds(240 * 60L); // 12:00 ICT (exact earliest, earlier than 13:30 rec)
        Instant depB = arrB.plusSeconds(120 * 60L); // 14:00 ICT
        Instant arrC = depB.plusSeconds(240 * 60L); // 18:00 ICT (exact earliest, earlier than 19:45 rec)
        Instant retC = arrC.plusSeconds(60 * 60L);

        UUID cruiseId = UUID.randomUUID();
        UUID stopAId = UUID.randomUUID();
        UUID stopBId = UUID.randomUUID();
        UUID stopCId = UUID.randomUUID();
        UUID leg1Id = UUID.randomUUID();
        UUID leg2Id = UUID.randomUUID();

        new TransactionTemplate(tx).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise(id, code, title, ship_id, model_version_id, departure_at, return_at,
                        sale_open_at, sale_close_at, scope_country, max_passengers, status, sale_control, created_by, updated_by)
                    VALUES (?, ?, 'R1 Approved Snapshot Cruise', ?, ?, ?, ?, ?, ?, 'VN', 60, 'DRAFT', 'CLOSED', ?, ?)
                    """, cruiseId, code("CR-R1"), shipId, mvId,
                    Timestamp.from(depA.minusSeconds(3600)), Timestamp.from(retC),
                    Timestamp.from(depA.minus(Duration.ofDays(30))), Timestamp.from(depA.minus(Duration.ofDays(2))),
                    cm.id(), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by)
                    VALUES (?, ?, ?, 'CRUISE_MANAGER', ?)
                    """, UUID.randomUUID(), cruiseId, cm.id(), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_port(id, cruise_id, seq, port_id, country_code, arrival_at, departure_at, ship_port_fee_vnd)
                    VALUES (?, ?, 1, ?, 'VN', ?, ?, 0), (?, ?, 2, ?, 'VN', ?, ?, 0), (?, ?, 3, ?, 'VN', ?, ?, 0)
                    """, stopAId, cruiseId, portA, Timestamp.from(depA.minusSeconds(3600)), Timestamp.from(depA),
                    stopBId, cruiseId, portB, Timestamp.from(arrB), Timestamp.from(depB),
                    stopCId, cruiseId, portC, Timestamp.from(arrC), Timestamp.from(retC));
            jdbc.update("""
                    INSERT INTO casms_core.cruise_leg(id, cruise_id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                        route_leg_version_id, planned_departure_at, planned_arrival_at)
                    VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?), (?, ?, 2, ?, ?, ?, ?, ?, ?, ?)
                    """, leg1Id, cruiseId, stopAId, stopBId, portA, portB, routeOptA, Timestamp.from(depA), Timestamp.from(arrB),
                    leg2Id, cruiseId, stopBId, stopCId, portB, portC, routeOptC, Timestamp.from(depB), Timestamp.from(arrC));
            jdbc.update("INSERT INTO casms_core.ship_inspection(id, cruise_id, ship_id, status, updated_by) VALUES (?, ?, ?, 'READY', ?)",
                    UUID.randomUUID(), cruiseId, shipId, ops.id());
        });

        // Before approval: Draft GET itinerary -> Fixture A min=240 rec=330 FEASIBLE; Fixture C min=240 rec=345 O=45 FEASIBLE
        var beforeItin = expect("GET", "/api/cruises/" + cruiseId + "/itinerary", cm, null, 200);
        assertThat(beforeItin.path("legs").get(0).path("minimumTravelMinutes").asInt()).isEqualTo(240);
        assertThat(beforeItin.path("legs").get(0).path("recommendedTravelMinutes").asInt()).isEqualTo(330);
        assertThat(beforeItin.path("legs").get(0).path("mandatoryBufferMinutes").asInt()).isEqualTo(0);
        assertThat(beforeItin.path("legs").get(0).path("optionalReserveMinutes").asInt()).isEqualTo(30);
        assertThat(beforeItin.path("legs").get(0).path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(beforeItin.path("legs").get(1).path("optionalReserveMinutes").asInt()).isEqualTo(45);
        assertThat(beforeItin.path("legs").get(1).path("recommendedTravelMinutes").asInt()).isEqualTo(345);

        // Freeze snapshot & transition DRAFT -> PENDING_APPROVAL -> APPROVED (canonical approval path)
        new TransactionTemplate(tx).executeWithoutResult(st -> {
            itineraryService.snapshotApprovedItinerary(cruiseId);
            jdbc.update("UPDATE casms_core.cruise SET status = 'PENDING_APPROVAL', submitted_by = ?, submitted_at = now(), updated_by = ? WHERE id = ?",
                    cm.id(), cm.id(), cruiseId);
            jdbc.update("UPDATE casms_core.cruise SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ? WHERE id = ?",
                    ops.id(), ops.id(), cruiseId);
        });

        // Mutate live ship cruising speed to 10.0 kn AND retire routeOptA AFTER approval!
        expect("PATCH", "/api/ships/" + shipId + "/planning-speed", ops, Map.of(
                "cruisingSpeedKnots", 10.0, "cruisingSpeedSource", "POST_APPROVAL_NEW_SPEC", "revision", shipRev), 200);
        expect("POST", "/api/route-legs/" + routeOptA + "/retire", ops, null, 200);

        // After approval + live master mutations: GET itinerary MUST read strictly from frozen V43 snapshot!
        var afterItin = expect("GET", "/api/cruises/" + cruiseId + "/itinerary", ops, null, 200);
        var leg1 = afterItin.path("legs").get(0);
        var leg2 = afterItin.path("legs").get(1);
        assertThat(leg1.path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(leg1.path("minimumTravelMinutes").asInt()).isEqualTo(240);
        assertThat(leg1.path("mandatoryBufferMinutes").asInt()).isEqualTo(0);
        assertThat(leg1.path("optionalReserveMinutes").asInt()).isEqualTo(30);
        assertThat(leg1.path("recommendedTravelMinutes").asInt()).isEqualTo(330);
        assertThat(leg1.path("vesselCruisingSpeedKnots").decimalValue()).isEqualByComparingTo("12.0");
        assertThat(leg1.path("plannedArrivalAt").asText()).isEqualTo(arrB.toString());

        assertThat(leg2.path("status").asText()).isEqualTo("FEASIBLE");
        assertThat(leg2.path("mandatoryBufferMinutes").asInt()).isEqualTo(0);
        assertThat(leg2.path("optionalReserveMinutes").asInt()).isEqualTo(45);
        assertThat(leg2.path("recommendedTravelMinutes").asInt()).isEqualTo(345);
    }

    @Test
    void r1_02_insertStopCanonicalPhysicalMinimumAndOvernightShiftParity() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");

        UUID mvId = createModelVersion(admin);
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("R2SH")), Map.entry("name", "R2 Insert Ship"),
                Map.entry("modelVersionId", mvId.toString()),
                Map.entry("registrationNumber", code("VN")), Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 60),
                Map.entry("cruisingSpeedKnots", new BigDecimal("12.0")),
                Map.entry("cruisingSpeedSource", "SYNTHETIC_SPEC"),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "SYNTHETIC_CERT")), 201).path("id").asText());

        UUID portA = createPort(ops, "I2A");
        UUID portB = createPort(ops, "I2B");
        UUID portC = createPort(ops, "I2C");
        UUID portD = createPort(ops, "I2D");

        // A->B and B->C: D=60 NM, Tconfirm=220m, Vmax=15 -> physical min = 240m each (total 480m, NOT 440m!)
        createRoute(ops, portA, portB, shipId, 220, 0, "MANDATORY", 0, "60.0", "2027-01-01", "2027-12-31");
        createRoute(ops, portB, portC, shipId, 220, 0, "MANDATORY", 0, "60.0", "2027-01-01", "2027-12-31");
        // Downstream C->D valid ONLY on 2027-06-10 (expires 2027-06-10 so overnight shift to 2027-06-11 blocks!)
        UUID routeCD = createRoute(ops, portC, portD, shipId, 120, 0, "MANDATORY", 0, "20.0", "2027-06-10", "2027-06-10");

        // 08:00 ICT -> 16:00 ICT (exact 480m gap!)
        Instant depA = Instant.parse("2027-06-10T01:00:00Z");
        Instant arrC = depA.plusSeconds(480 * 60L); // 16:00 ICT
        Instant depC = Instant.parse("2027-06-10T16:50:00Z"); // 23:50 ICT (10m before midnight!)
        Instant arrD = depC.plusSeconds(120 * 60L);

        UUID cruiseId = UUID.randomUUID();
        UUID stopAId = UUID.randomUUID();
        UUID stopCId = UUID.randomUUID();
        UUID stopDId = UUID.randomUUID();

        new TransactionTemplate(tx).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise(id, code, title, ship_id, model_version_id, departure_at, return_at,
                        sale_open_at, sale_close_at, scope_country, max_passengers, status, sale_control, created_by, updated_by)
                    VALUES (?, ?, 'R2 Insert Cruise', ?, ?, ?, ?, ?, ?, 'VN', 60, 'DRAFT', 'CLOSED', ?, ?)
                    """, cruiseId, code("CR-R2"), shipId, mvId,
                    Timestamp.from(depA.minusSeconds(3600)), Timestamp.from(arrD.plusSeconds(3600)),
                    Timestamp.from(depA.minus(Duration.ofDays(30))), Timestamp.from(depA.minus(Duration.ofDays(2))),
                    cm.id(), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by)
                    VALUES (?, ?, ?, 'CRUISE_MANAGER', ?)
                    """, UUID.randomUUID(), cruiseId, cm.id(), cm.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_port(id, cruise_id, seq, port_id, country_code, arrival_at, departure_at, ship_port_fee_vnd)
                    VALUES (?, ?, 1, ?, 'VN', ?, ?, 0), (?, ?, 2, ?, 'VN', ?, ?, 0), (?, ?, 3, ?, 'VN', ?, ?, 0)
                    """, stopAId, cruiseId, portA, Timestamp.from(depA.minusSeconds(3600)), Timestamp.from(depA),
                    stopCId, cruiseId, portC, Timestamp.from(arrC), Timestamp.from(depC),
                    stopDId, cruiseId, portD, Timestamp.from(arrD), Timestamp.from(arrD.plusSeconds(3600)));
            jdbc.update("""
                    INSERT INTO casms_core.cruise_leg(id, cruise_id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                        route_leg_version_id, planned_departure_at, planned_arrival_at)
                    VALUES (?, ?, 2, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), cruiseId, stopCId, stopDId, portC, portD, routeCD,
                    Timestamp.from(depC), Timestamp.from(arrD));
        });

        // Request stay = 20m inside 480m gap: KEEP MUST be BLOCKED; SHIFT needs +20m which pushes C->D past midnight ICT (blocked by ROUTE_EXPIRED_AFTER_SHIFT!)
        var prev = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/insert-stop-preview", cm, Map.of(
                "afterStopId", stopAId.toString(),
                "beforeStopId", stopCId.toString(),
                "candidatePortId", portB.toString(),
                "requestedStayMinutes", 20), 200);
        var keep = prev.path("options").get(0);
        var shift = prev.path("options").get(1);
        assertThat(keep.path("mode").asText()).isEqualTo("KEEP_DOWNSTREAM_SCHEDULE");
        assertThat(keep.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(keep.path("maxStayMinutes").asLong()).isEqualTo(0L);
        assertThat(shift.path("mode").asText()).isEqualTo("SHIFT_DOWNSTREAM_SCHEDULE");
        assertThat(shift.path("downstreamShiftMinutes").asLong()).isEqualTo(20L);
        assertThat(shift.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(shift.path("issues").toString()).contains("ROUTE_EXPIRED_AFTER_SHIFT");
    }

    @Test
    void r1_03_draftPreviewIncompleteInputPortEligibilityDuplicatePinsAndRbac() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor cmOwner = actor("CRUISE_MANAGER");
        Actor cmOther = actor("CRUISE_MANAGER");
        Actor staff = actor("STAFF_MANAGER");

        UUID mvId = createModelVersion(admin);
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("R3SH")), Map.entry("name", "R3 Preview Ship"),
                Map.entry("modelVersionId", mvId.toString()),
                Map.entry("registrationNumber", code("VN")), Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 60),
                Map.entry("cruisingSpeedKnots", new BigDecimal("12.0")),
                Map.entry("cruisingSpeedSource", "SYNTHETIC_SPEC"),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "SYNTHETIC_CERT")), 201).path("id").asText());

        UUID portA = createPort(ops, "P3A");
        UUID portB = createPort(ops, "P3B");
        UUID waypointId = createPort(ops, "P3W");
        expect("PATCH", "/api/ports/" + waypointId, ops, Map.of(
                "latitude", 20.5, "longitude", 107.1, "shoreAccessConfirmed", false, "pointKind", "WAYPOINT"), 200);
        UUID routeAB = createRoute(ops, portA, portB, shipId, 220, 30, "OPTIONAL", 0, "60.0", "2027-01-01", "2027-12-31");

        // R1-AC12: Missing arrivalAt -> NO fake 365-day sentinel, NO fake FEASIBLE, NO fake allocated=0/avgSpeed!
        Instant dep0800 = Instant.parse("2027-06-10T01:00:00Z");
        int cruiseCountBefore = jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise", Integer.class);
        var incPrev = expect("POST", "/api/itinerary/legs/preview", cmOwner, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "departureAt", dep0800.toString()),
                        Map.of("seq", 2, "portId", portB.toString())
                )), 200);
        assertThat(incPrev.path("overallStatus").asText()).isEqualTo("UNKNOWN");
        var incLeg = incPrev.path("legs").get(0);
        assertThat(incLeg.path("status").asText()).isEqualTo("UNKNOWN");
        assertThat(incLeg.path("earliestArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(240 * 60L).toString());
        assertThat(incLeg.path("recommendedArrivalAt").asText()).isEqualTo(dep0800.plusSeconds(330 * 60L).toString());
        assertThat(incLeg.path("allocatedSailingMinutes").isNull()).isTrue();
        assertThat(incLeg.path("slackMinutes").isNull()).isTrue();
        assertThat(incLeg.path("requiredAverageSpeedKnots").isNull()).isTrue();
        assertThat(incLeg.path("issues").toString()).contains("ARRIVAL_TIME_NOT_SELECTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise", Integer.class)).isEqualTo(cruiseCountBefore);

        // R1-AC14: WAYPOINT stop -> BLOCKED with STOP_NOT_ELIGIBLE; Duplicate leg pin -> 400
        var wpPrev = expect("POST", "/api/itinerary/legs/preview", cmOwner, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "departureAt", dep0800.toString()),
                        Map.of("seq", 2, "portId", waypointId.toString(), "arrivalAt", dep0800.plusSeconds(300 * 60L).toString())
                )), 200);
        assertThat(wpPrev.path("overallStatus").asText()).isEqualTo("BLOCKED");
        assertThat(wpPrev.path("issues").toString()).contains("STOP_NOT_ELIGIBLE");

        assertThat(send("POST", "/api/itinerary/legs/preview", cmOwner, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "departureAt", dep0800.toString()),
                        Map.of("seq", 2, "portId", portB.toString(), "arrivalAt", dep0800.plusSeconds(300 * 60L).toString())
                ),
                "legs", List.of(
                        Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", routeAB.toString()),
                        Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2, "routeLegVersionId", routeAB.toString())
                ))).statusCode()).isEqualTo(400);

        // R1-AC15: cruiseId scope authorization (assigned CM = 200, unassigned CM = 403, STAFF = 403, OPS = 200)
        UUID cruiseId = UUID.randomUUID();
        new TransactionTemplate(tx).executeWithoutResult(st -> {
            jdbc.update("""
                    INSERT INTO casms_core.cruise(id, code, title, ship_id, model_version_id, departure_at, return_at,
                        sale_open_at, sale_close_at, scope_country, max_passengers, status, sale_control, created_by, updated_by)
                    VALUES (?, ?, 'R3 Scope Cruise', ?, ?, ?, ?, ?, ?, 'VN', 60, 'DRAFT', 'CLOSED', ?, ?)
                    """, cruiseId, code("CR-R3"), shipId, mvId,
                    Timestamp.from(dep0800), Timestamp.from(dep0800.plus(Duration.ofDays(2))),
                    Timestamp.from(dep0800.minus(Duration.ofDays(30))), Timestamp.from(dep0800.minus(Duration.ofDays(2))),
                    cmOwner.id(), cmOwner.id());
            jdbc.update("""
                    INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by)
                    VALUES (?, ?, ?, 'CRUISE_MANAGER', ?)
                    """, UUID.randomUUID(), cruiseId, cmOwner.id(), cmOwner.id());
        });
        Map<String, Object> scopedBody = Map.of(
                "cruiseId", cruiseId.toString(),
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "departureAt", dep0800.toString()),
                        Map.of("seq", 2, "portId", portB.toString(), "arrivalAt", dep0800.plusSeconds(330 * 60L).toString())
                ));
        assertThat(send("POST", "/api/itinerary/legs/preview", cmOwner, scopedBody).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/api/itinerary/legs/preview", ops, scopedBody).statusCode()).isEqualTo(200);
        assertThat(send("POST", "/api/itinerary/legs/preview", cmOther, scopedBody).statusCode()).isEqualTo(403);
        assertThat(send("POST", "/api/itinerary/legs/preview", staff, scopedBody).statusCode()).isEqualTo(403);
    }

    @Test
    void r1_04_and_r1_05_provenanceNumericBoundsConcurrencyAndRouteImmutability() throws Exception {
        Actor admin = actor("ADMIN");
        Actor ops = actor("OPERATIONS_MANAGER");
        Actor sm = actor("SHIP_MANAGER");
        Actor cm = actor("CRUISE_MANAGER");

        UUID mvId = createModelVersion(admin);

        // R1-AC17: Create ship with cruisingSpeedKnots WITHOUT cruisingSpeedSource -> 400
        assertThat(send("POST", "/api/ships", sm, Map.of(
                "code", code("NOSRC"), "name", "No Source Ship", "modelVersionId", mvId.toString(),
                "registrationNumber", code("VN"), "registrationCountry", "VN",
                "operatingCapacity", 60, "cruisingSpeedKnots", 12.0,
                "maxSpeedKnots", 15.0, "maxSpeedSource", "SYNTHETIC_CERT")).statusCode()).isEqualTo(400);

        // R1-AC20: Tiny fractional speed 0.001 -> 400 (never silently rounds to 0.00!)
        assertThat(send("POST", "/api/ships", sm, Map.of(
                "code", code("TINY"), "name", "Tiny Speed Ship", "modelVersionId", mvId.toString(),
                "registrationNumber", code("VN"), "registrationCountry", "VN",
                "operatingCapacity", 60, "maxSpeedKnots", new BigDecimal("0.001"),
                "maxSpeedSource", "SYNTHETIC_CERT")).statusCode()).isEqualTo(400);

        // Valid ship creation
        var ship = expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("R4SH")), Map.entry("name", "R4 Valid Ship"),
                Map.entry("modelVersionId", mvId.toString()),
                Map.entry("registrationNumber", code("VN")), Map.entry("registrationCountry", "VN"),
                Map.entry("operatingCapacity", 60),
                Map.entry("cruisingSpeedKnots", new BigDecimal("12.0")),
                Map.entry("cruisingSpeedSource", "SYNTHETIC_TRIAL_1"),
                Map.entry("maxSpeedKnots", new BigDecimal("15.0")),
                Map.entry("maxSpeedSource", "SYNTHETIC_CERT")), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());
        long rev0 = ship.path("revision").asLong();

        // R1-AC19: PATCH changing cruisingSpeedKnots without fresh source -> 400; omitting speed while editing name -> 200
        assertThat(send("PATCH", "/api/ships/" + shipId, sm, Map.of(
                "name", "R4 Valid Ship", "operatingCapacity", 60, "status", "ACTIVE",
                "cruisingSpeedKnots", 13.0, "revision", rev0)).statusCode()).isEqualTo(400);
        var patched = expect("PATCH", "/api/ships/" + shipId, sm, Map.of(
                "name", "R4 Renamed Ship", "operatingCapacity", 60, "status", "ACTIVE", "revision", rev0), 200);
        assertThat(patched.path("cruisingSpeedKnots").decimalValue()).isEqualByComparingTo("12.0");
        assertThat(patched.path("cruisingSpeedSource").asText()).isEqualTo("SYNTHETIC_TRIAL_1");

        // R1-AC18: Simulate legacy unsourced cruising_speed_knots in DB -> engine returns recommendedArrivalAt = null + warning!
        UUID portA = createPort(ops, "P4A");
        UUID portB = createPort(ops, "P4B");
        UUID routeId = createRoute(ops, portA, portB, shipId, 220, 30, "OPTIONAL", 0, "60.0", "2027-01-01", "2027-06-30");
        new TransactionTemplate(tx).executeWithoutResult(st ->
                jdbc.update("UPDATE casms_core.ship SET cruising_speed_source = NULL, updated_by = ? WHERE id = ?", sm.id(), shipId));
        Instant dep = Instant.parse("2027-05-10T01:00:00Z");
        var legacyPrev = expect("POST", "/api/itinerary/legs/preview", cm, Map.of(
                "shipId", shipId.toString(),
                "stops", List.of(
                        Map.of("seq", 1, "portId", portA.toString(), "departureAt", dep.toString()),
                        Map.of("seq", 2, "portId", portB.toString(), "arrivalAt", dep.plusSeconds(300 * 60L).toString())
                )), 200);
        assertThat(legacyPrev.path("legs").get(0).path("earliestArrivalAt").asText()).isEqualTo(dep.plusSeconds(240 * 60L).toString());
        assertThat(legacyPrev.path("legs").get(0).path("recommendedArrivalAt").isNull()).isTrue();
        assertThat(legacyPrev.path("legs").get(0).path("issues").toString()).contains("SHIP_CRUISING_SPEED_UNCONFIGURED");

        // R1-AC20: Route tiny fractional distance 0.001 & huge travel minutes -> 400
        assertThat(send("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", portA.toString()), Map.entry("destinationPortId", portB.toString()),
                Map.entry("confirmedTravelMinutes", 120), Map.entry("distanceNauticalMiles", new BigDecimal("0.001")),
                Map.entry("effectiveFrom", "2028-01-01"), Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "R5"), Map.entry("confirmedByExternal", "QA"),
                Map.entry("confirmedAt", "2027-01-01T00:00:00Z"))).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", portA.toString()), Map.entry("destinationPortId", portB.toString()),
                Map.entry("confirmedTravelMinutes", 9999999), Map.entry("distanceNauticalMiles", new BigDecimal("50.0")),
                Map.entry("effectiveFrom", "2028-01-01"), Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "R5"), Map.entry("confirmedByExternal", "QA"),
                Map.entry("confirmedAt", "2027-01-01T00:00:00Z"))).statusCode()).isEqualTo(400);

        // R1-AC21: Concurrent route leg version creation on same scope (non-overlapping windows -> distinct versions!)
        UUID portC = createPort(ops, "P4C");
        var f1 = CompletableFuture.supplyAsync(() -> {
            try {
                return send("POST", "/api/route-legs", ops, Map.ofEntries(
                        Map.entry("originPortId", portA.toString()), Map.entry("destinationPortId", portC.toString()),
                        Map.entry("shipId", shipId.toString()), Map.entry("confirmedTravelMinutes", 180),
                        Map.entry("distanceNauticalMiles", new BigDecimal("40.0")),
                        Map.entry("effectiveFrom", "2027-01-01"), Map.entry("effectiveTo", "2027-06-30"),
                        Map.entry("sourceReference", "CONC-1"), Map.entry("confirmedByExternal", "QA"),
                        Map.entry("confirmedAt", "2027-01-01T00:00:00Z")));
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        var f2 = CompletableFuture.supplyAsync(() -> {
            try {
                return send("POST", "/api/route-legs", ops, Map.ofEntries(
                        Map.entry("originPortId", portA.toString()), Map.entry("destinationPortId", portC.toString()),
                        Map.entry("shipId", shipId.toString()), Map.entry("confirmedTravelMinutes", 185),
                        Map.entry("distanceNauticalMiles", new BigDecimal("40.0")),
                        Map.entry("effectiveFrom", "2027-07-01"), Map.entry("effectiveTo", "2027-12-31"),
                        Map.entry("sourceReference", "CONC-2"), Map.entry("confirmedByExternal", "QA"),
                        Map.entry("confirmedAt", "2027-01-01T00:00:00Z")));
            } catch (Exception e) { throw new RuntimeException(e); }
        });
        var r1 = f1.join();
        var r2 = f2.join();
        assertThat(r1.statusCode()).isEqualTo(201);
        assertThat(r2.statusCode()).isEqualTo(201);
        int v1 = json.readTree(r1.body()).path("version").asInt();
        int v2 = json.readTree(r2.body()).path("version").asInt();
        assertThat(List.of(v1, v2)).containsExactlyInAnyOrder(1, 2);

        // V43 immutability guard: CONFIRMED route_leg_version cannot mutate buffer_classification!
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new TransactionTemplate(tx).executeWithoutResult(st ->
                        jdbc.update("UPDATE casms_core.route_leg_version SET buffer_classification = 'MANDATORY' WHERE id = ?", routeId)))
                .rootCause()
                .isInstanceOfSatisfying(java.sql.SQLException.class, err -> assertThat(err.getSQLState()).isEqualTo("23514"));
    }

    private UUID createRoute(Actor ops, UUID from, UUID to, UUID shipId, int travel, int buf, String bufClass,
                             int optRes, String distNm, String effFrom, String effTo) throws Exception {
        return UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", from.toString()),
                Map.entry("destinationPortId", to.toString()),
                Map.entry("shipId", shipId.toString()),
                Map.entry("confirmedTravelMinutes", travel),
                Map.entry("planningBufferMinutes", buf),
                Map.entry("bufferClassification", bufClass),
                Map.entry("optionalReserveMinutes", optRes),
                Map.entry("distanceNauticalMiles", new BigDecimal(distNm)),
                Map.entry("effectiveFrom", effFrom),
                Map.entry("effectiveTo", effTo),
                Map.entry("sourceReference", "R1-TEST-ROUTE"),
                Map.entry("confirmedByExternal", "QA-HYDRO"),
                Map.entry("confirmedAt", "2027-01-01T00:00:00Z")), 201).path("id").asText());
    }

    private UUID createModelVersion(Actor admin) throws Exception {
        var m = expect("POST", "/api/ship-models", admin, Map.of(
                "code", code("M-R1"), "name", "R1 Model",
                "manifest", Map.of(
                        "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                        "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                        "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                        "areas", List.of(Map.of("code", "A1", "deckCode", "D1", "name", "Hall",
                                "areaType", "ACTIVITY_SPACE", "capacity", 60,
                                "geometry", Map.of("worldMatrix", IDENTITY))))), 201);
        return UUID.fromString(m.path("version").path("id").asText());
    }

    private UUID createPort(Actor ops, String prefix) throws Exception {
        return UUID.fromString(expect("POST", "/api/ports", ops, Map.of(
                "code", code(prefix), "name", prefix + " Port", "countryCode", "VN"), 201).path("id").asText());
    }

    private Actor actor(String role) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "r1-" + role.toLowerCase() + "-" + id.toString().substring(0, 8);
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
