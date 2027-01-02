package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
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
 * SC-01 + DB-FINAL Integrated Acceptance Suite.
 * Covers SC-BE01 (structured availability), SC-BE02 (feasibility, impact, approval freeze),
 * SC-BE03 (supplier-scoped discovery & non-circular ASM candidates),
 * SC-BE04 (ADMIN supplier lookup), SC-BE05 (model cabin candidates), and SC-BE06 (device type references).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresSc01AndDbFinalTest {
    private static final String PASSWORD = "StrongPass!2027-SC01";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired WeatherProviderAdapter weatherAdapter;
    @Autowired Flyway flyway;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager transactions;
    @Autowired BookingClock clock;

    @AfterEach
    void resetClock() { clock.reset(); }

    // =========================================================================
    // 1. SC-BE01 & SC-BE02: Structured Availability, Feasibility, Impact & Approval Freeze
    // =========================================================================
    @Test
    void sc01_be01_be02_structuredAvailabilityFeasibilityImpactAndApprovalFreeze() throws Exception {
        clock.setFixed(Instant.parse("2027-07-01T00:00:00Z"));
        Actor admin = identity("ADMIN", null);
        Actor ops1 = ops(FLEET);
        Actor ops2 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER", null);
        Actor cm = identity("CRUISE_MANAGER", null);
        Actor asm = identity("ACTIVITY_SERVICE_MANAGER", null);
        Actor staff = identity("STAFF_MANAGER", null);
        Actor finance = identity("FINANCE_OFFICER", null);

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("MSC"), "name", "SC01 Vessel", "manifest", shipManifestWithCabins()), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String sCode = code("SSC");
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship SC01", "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "SC01"), 201).path("id").asText());

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/cabins", sm,
                Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C101", "modelCabinCode", "MC101"), 201);

        // --- SC-BE05: Model Cabin Candidates ---
        var cabinCands = expect("GET", "/api/ships/" + shipId + "/model-cabin-candidates", sm, null, 200);
        assertThat(cabinCands.size()).isEqualTo(2);
        assertThat(cabinCands.get(0).path("modelCabinCode").asText()).isEqualTo("MC101");
        assertThat(cabinCands.get(0).path("bound").asBoolean()).isTrue();
        assertThat(cabinCands.get(1).path("modelCabinCode").asText()).isEqualTo("MC102");
        assertThat(cabinCands.get(1).path("bound").asBoolean()).isFalse();

        // --- SC-BE06: POS Device Type References ---
        var devTypes = expect("GET", "/api/pos-device-types", sm, null, 200);
        assertThat(devTypes.toString()).contains("TABLET_POS", "HANDHELD_POS", "COUNTER_POS", "KIOSK_POS");

        UUID barAreaId = jdbc.queryForObject("""
                SELECT sa.id FROM casms_core.ship_area sa
                JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                WHERE sa.ship_id = ? AND ma.code = 'LOUNGE'
                """, UUID.class, shipId);

        // Supplier + contract + onboard service offering
        LocalDate vf = LocalDate.of(2026, 1, 1), vt = LocalDate.of(2028, 12, 31), signed = LocalDate.of(2025, 12, 1);
        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('SC01 Dining','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_SERVICE')", svcSup);
        Actor supActor = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SCSC"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        var diningOff = expect("POST", "/api/supplier/me/offerings", supActor, Map.of(
                "code", code("DIN"), "name", "Ocean Dining", "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 30, "durationMinutes", 90, "requiresReservation", false), 201);
        UUID diningOffId = UUID.fromString(expect("POST", "/api/supplier/me/offerings/" + diningOff.path("id").asText() + "/activate",
                supActor, Map.of("revision", diningOff.path("revision").asLong()), 200).path("id").asText());
        var diningRate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supActor, Map.of(
                "offeringId", diningOffId.toString(), "priceVnd", 1200000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + diningRate.path("id").asText() + "/approve", finance,
                Map.of("revision", diningRate.path("revision").asLong()), 200);

        // --- SC-BE01: Legacy placement defaults honestly to UNCONFIGURED (NOT UNRESTRICTED_DAILY!) ---
        var placed = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", diningOffId.toString(), "modelVersionId", verId.toString(),
                "shipAreaId", barAreaId.toString(), "operatingConditions", "Legacy note: dining hall"), 201);
        UUID plId = UUID.fromString(placed.path("id").asText());
        assertThat(placed.path("availabilityMode").asText()).isEqualTo("UNCONFIGURED");

        // Invalid interval (non-overnight end <= start) -> 422
        assertThat(sendRaw("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(), Map.of(
                "revision", 0, "availabilityMode", "FIXED_DAILY_WINDOWS",
                "availabilityWindows", List.of(Map.of("startTime", "14:00", "endTime", "12:00", "overnight", false)))).statusCode())
                .isEqualTo(422);

        // Overlapping windows -> 422
        assertThat(sendRaw("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(), Map.of(
                "revision", 0, "availabilityMode", "FIXED_DAILY_WINDOWS",
                "availabilityWindows", List.of(
                        Map.of("startTime", "09:00", "endTime", "12:00", "overnight", false),
                        Map.of("startTime", "11:00", "endTime", "13:00", "overnight", false)))).statusCode())
                .isEqualTo(422);

        // Unauthorized role (CM) cannot update placement -> 403
        assertThat(sendRaw("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, cm, Map.of(), Map.of(
                "revision", 0, "availabilityMode", "UNRESTRICTED_DAILY")).statusCode()).isEqualTo(403);

        // Configure 3 daily windows (Breakfast, Lunch, Dinner) + Overnight late bar
        var configured = expect("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(
                "revision", 0,
                "availabilityMode", "FIXED_DAILY_WINDOWS",
                "availabilityTimezone", "Asia/Ho_Chi_Minh",
                "availabilityWindows", List.of(
                        Map.of("startTime", "07:00", "endTime", "10:00", "overnight", false),
                        Map.of("startTime", "11:30", "endTime", "14:00", "overnight", false),
                        Map.of("startTime", "17:00", "endTime", "21:00", "overnight", false),
                        Map.of("startTime", "22:00", "endTime", "01:00", "overnight", true)),
                "availabilityNotes", "Dining & late lounge hours"), 200);
        assertThat(configured.path("availabilityMode").asText()).isEqualTo("FIXED_DAILY_WINDOWS");
        assertThat(configured.path("availabilityWindows").size()).isEqualTo(4);
        assertThat(configured.path("availabilitySummary").asText()).contains("07:00-10:00", "17:00-21:00", "22:00-01:00 (+1d)");
        long rev1 = configured.path("revision").asLong();

        // Stale revision -> 409
        assertThat(sendRaw("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(), Map.of(
                "revision", 0, "availabilityMode", "UNRESTRICTED_DAILY")).statusCode()).isEqualTo(409);

        // V37 backward compatibility: PATCH omitting availabilityMode MUST NOT erase configured structured schedule!
        var v37Patch = expect("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(
                "revision", rev1, "operatingConditions", "Updated legacy text only"), 200);
        assertThat(v37Patch.path("availabilityMode").asText()).isEqualTo("FIXED_DAILY_WINDOWS");
        assertThat(v37Patch.path("availabilityWindows").size()).isEqualTo(4);
        long rev2 = v37Patch.path("revision").asLong();

        // --- SC-BE02: Create Draft Cruise -> Preview/Create Windows -> Change Impact -> Approval Freeze ---
        Instant dep = Instant.parse("2027-10-10T00:00:00Z"); // 07:00 VN
        Instant ret = Instant.parse("2027-10-12T10:00:00Z"); // 17:00 VN
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CRSC")), Map.entry("title", "SC01 Cruise"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-10-05T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 2)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("PSC"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 3000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops2, Map.of("managerUserId", staff.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);

        // Attach crew teams so cruise can be approved later
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('SC01 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CCSC"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "c.pdf", "terms", "t"), 201);
        String ccPath = "/api/suppliers/" + crewSup + "/contracts/" + cc.path("id").asText();
        var sub = expect("POST", ccPath + "/submit", asm, Map.of("revision", cc.path("revision").asLong()), 200);
        expect("POST", ccPath + "/approve", finance, Map.of("revision", sub.path("revision").asLong()), 200);
        var t1 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T1"), "name", "Crew",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 1000000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t1.path("id").asText() + "/approve", asm, Map.of("revision", t1.path("revision").asLong()), 200);
        var t2 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T2"), "name", "HK",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 6, "pricePerDayVnd", 600000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t2.path("id").asText() + "/approve", asm, Map.of("revision", t2.path("revision").asLong()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of("teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of("teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        UUID diningCoId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", diningOffId.toString(), "rateId", diningRate.path("id").asText(),
                "placementId", plId.toString()), 201).path("id").asText());

        // Preview 1: Crossing disallowed break (09:30-12:00 VN = 02:30-05:00Z) -> BLOCKED!
        var prevGap = expect("POST", "/api/cruises/" + cruiseId + "/offering-window-preview", cm, Map.of(
                "cruiseOfferingId", diningCoId.toString(),
                "startsAt", "2027-10-11T02:30:00Z", "endsAt", "2027-10-11T05:00:00Z", "capacity", 10), 200);
        assertThat(prevGap.path("status").asText()).isEqualTo("BLOCKED");
        assertThat(prevGap.path("issues").toString()).contains("PLACEMENT_AVAILABILITY_VIOLATION");

        // Preview 2: Overnight window (22:30-00:30 VN = 15:30-17:30Z) -> FEASIBLE!
        var prevOvernight = expect("POST", "/api/cruises/" + cruiseId + "/offering-window-preview", cm, Map.of(
                "cruiseOfferingId", diningCoId.toString(),
                "startsAt", "2027-10-11T15:30:00Z", "endsAt", "2027-10-11T17:30:00Z", "capacity", 10), 200);
        assertThat(prevOvernight.path("status").asText()).isEqualTo("FEASIBLE");

        // Create Draft Window 18:00-19:30 VN (11:00-12:30Z) inside 17:00-21:00 -> 201 Created!
        UUID winId = UUID.fromString(expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + diningCoId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", "2027-10-11T11:00:00Z", "endsAt", "2027-10-11T12:30:00Z", "capacity", 10), 201)
                .path("id").asText());

        // Change Impact: ASM updates hours from 17:00-21:00 to 20:00-22:00!
        // MUST flag affected draft window 18:00-19:30 WITHOUT silently moving/deleting it!
        var changed = expect("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(
                "revision", rev2,
                "availabilityMode", "FIXED_DAILY_WINDOWS",
                "availabilityTimezone", "Asia/Ho_Chi_Minh",
                "availabilityWindows", List.of(Map.of("startTime", "20:00", "endTime", "22:00", "overnight", false))), 200);
        assertThat(changed.path("impactedDraftWindows").size()).isEqualTo(1);
        assertThat(changed.path("impactedDraftWindows").get(0).path("windowId").asText()).isEqualTo(winId.toString());
        assertThat(changed.path("impactedDraftWindows").get(0).path("issueCode").asText()).isEqualTo("PLACEMENT_AVAILABILITY_VIOLATION");

        // Verify draft cruise CANNOT be submitted while window violates updated placement availability!
        expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "SC01-PKG", "name", "Dining Pkg", "cruiseOfferingIds", List.of(diningCoId.toString())), 201);
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Fuel", "estimatedVnd", 1000000L), 201);
        long cRev = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
        assertThat(sendRaw("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of(),
                Map.of("revision", cRev, "reason", "should fail")).statusCode()).isEqualTo(422);

        // CM fixes window to exact boundary 20:00-22:00 VN (13:00-15:00Z) -> submit & approve succeed!
        expect("PATCH", "/api/cruises/" + cruiseId + "/windows/" + winId, cm, Map.of(
                "startsAt", "2027-10-11T13:00:00Z", "endsAt", "2027-10-11T15:00:00Z", "capacity", 10), 200);
        long cRev2 = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", cRev2, "reason", "fixed"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);

        // Verify frozen structured availability snapshot on cruise_offering!
        var snapRow = jdbc.queryForMap("""
                SELECT availability_mode_snapshot, availability_timezone_snapshot, availability_summary_snapshot
                FROM casms_core.cruise_offering WHERE id = ?
                """, diningCoId);
        assertThat(snapRow.get("availability_mode_snapshot")).isEqualTo("FIXED_DAILY_WINDOWS");
        assertThat(snapRow.get("availability_timezone_snapshot")).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(snapRow.get("availability_summary_snapshot").toString()).contains("20:00-22:00");

        // Committed placement cannot be modified while cruise is APPROVED -> 409!
        assertThat(sendRaw("PATCH", "/api/ships/" + shipId + "/offering-placements/" + plId, asm, Map.of(), Map.of(
                "revision", changed.path("revision").asLong(), "availabilityMode", "UNRESTRICTED_DAILY")).statusCode())
                .isEqualTo(409);
    }

    // =========================================================================
    // 2. SC-BE03 (Supplier Discovery & ASM Candidates) + SC-BE04 (ADMIN Supplier Lookup)
    // =========================================================================
    @Test
    void sc01_be03_be04_scopedDiscoveryAndAdminSupplierLookup() throws Exception {
        clock.setFixed(Instant.parse("2027-07-01T00:00:00Z"));
        Actor admin = identity("ADMIN", null);
        Actor ops1 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER", null);
        Actor cm = identity("CRUISE_MANAGER", null);
        Actor asmAssigned = identity("ACTIVITY_SERVICE_MANAGER", null);
        Actor asmUnassigned = identity("ACTIVITY_SERVICE_MANAGER", null);
        Actor finance = identity("FINANCE_OFFICER", null);

        // Create 3 suppliers: supA (related ACTIVE), supB (unrelated ACTIVE), supInactive (INACTIVE for ADMIN lookup eligibility)
        UUID supA = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('SC01 Shore Alpha','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        UUID supB = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('SC01 Shore Beta','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier(name,kind,status) values ('SC01 Shore Inactive','SERVICE_ACTIVITY','INACTIVE')");
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHORE_ACTIVITY'),(?,'SHORE_ACTIVITY')", supA, supB);
        Actor supAActor = identity("SUPPLIER", supA);
        Actor supBActor = identity("SUPPLIER", supB);

        // --- SC-BE04: ADMIN Supplier Lookup ---
        var lookup = expect("GET", "/api/admin/suppliers/lookup?q=SC01%20Shore", admin, null, 200);
        assertThat(lookup.path("total").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(lookup.toString()).contains("SC01 Shore Alpha", "SC01 Shore Beta", "SC01 Shore Inactive");
        assertThat(lookup.toString()).contains("\"eligibleForAccountAssignment\":false");
        assertThat(lookup.toString()).doesNotContain("commissionRate", "priceVnd", "documentRef");
        // Non-ADMIN denied
        assertThat(sendRaw("GET", "/api/admin/suppliers/lookup", cm, Map.of(), null).statusCode()).isEqualTo(403);
        assertThat(sendRaw("GET", "/api/admin/suppliers/lookup", supAActor, Map.of(), null).statusCode()).isEqualTo(403);

        // Seed ship, port, destination, shore offering & contract for supA
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M3"), "name", "SC03 Ship", "manifest", shipManifestWithCabins()), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String sCode = code("S3");
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship SC03", "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "SC03"), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        UUID destId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P3"), "Da Nang", "VN", ops1.id());
        jdbc.update("insert into casms_core.destination(id,port_id,code,name,created_by) values (?,?,?,?,?)",
                destId, portId, code("D3"), "Ba Na Hills", ops1.id());

        LocalDate vf = LocalDate.of(2026, 1, 1), vt = LocalDate.of(2028, 12, 31), signed = LocalDate.of(2025, 12, 1);
        var sc = expect("POST", "/api/suppliers/" + supA + "/contracts", asmAssigned, Map.of(
                "code", code("SC3"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + supA + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asmAssigned, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        var tour = expect("POST", "/api/supplier/me/offerings", supAActor, Map.of(
                "code", code("TUR"), "name", "Ba Na Day Tour", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 25, "durationMinutes", 180, "requiresReservation", false), 201);
        UUID tourId = UUID.fromString(tour.path("id").asText());
        expect("PUT", "/api/supplier/me/offerings/" + tourId + "/shore-location", supAActor, Map.of(
                "portId", portId.toString(), "destinationId", destId.toString(), "operatingConditions", "Weather permitting"), 200);
        expect("POST", "/api/supplier/me/offerings/" + tourId + "/activate", supAActor,
                Map.of("revision", tour.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supAActor, Map.of(
                "offeringId", tourId.toString(), "priceVnd", 800000L,
                "commissionRate", new BigDecimal("0.15"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance,
                Map.of("revision", rate.path("revision").asLong()), 200);

        // Create DRAFT cruise with stop at Da Nang + assign asmAssigned + attach tour offering
        Instant dep = Instant.parse("2027-11-10T01:00:00Z");
        Instant ret = Instant.parse("2027-11-12T10:00:00Z");
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR3")), Map.entry("title", "SC03 Shore Cruise"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-11-05T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201).path("id").asText());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        UUID stopId = jdbc.queryForObject("SELECT id FROM casms_core.cruise_port WHERE cruise_id = ? LIMIT 1", UUID.class, cruiseId);
        jdbc.update("""
                UPDATE casms_core.cruise_port
                SET earliest_disembark_at = '2027-11-10T02:00:00Z',
                    all_aboard_deadline_at = '2027-11-10T10:00:00Z',
                    shore_access_applicable = true
                WHERE id = ?
                """, stopId);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asmAssigned.id().toString()), 200);

        // --- SC-BE03: Non-circular ASM candidate discovery BEFORE any confirmation exists! ---
        var cands = expect("GET", "/api/cruises/" + cruiseId + "/stops/" + stopId + "/shore-confirmation-candidates",
                asmAssigned, null, 200);
        assertThat(cands.size()).isEqualTo(1);
        assertThat(cands.get(0).path("offeringId").asText()).isEqualTo(tourId.toString());
        assertThat(cands.get(0).path("confirmationRequired").asBoolean()).isTrue();
        // Unassigned ASM denied!
        assertThat(sendRaw("GET", "/api/cruises/" + cruiseId + "/stops/" + stopId + "/shore-confirmation-candidates",
                asmUnassigned, Map.of(), null).statusCode()).isEqualTo(403);

        // Before supA is attached to cruise, supA MUST NOT see this draft cruise!
        var discBefore = expect("GET", "/api/supplier/me/shore-confirmation-cruises", supAActor, null, 200);
        assertThat(discBefore.toString()).doesNotContain(cruiseId.toString());
        assertThat(sendRaw("GET", "/api/cruises/" + cruiseId + "/shore-confirmations", supAActor, Map.of(), null).statusCode())
                .isEqualTo(403);

        // Attach supA's offering to cruise -> now supA has verified supply context!
        UUID plId = jdbc.queryForObject("SELECT id FROM casms_core.offering_placement WHERE offering_id = ?", UUID.class, tourId);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", tourId.toString(), "rateId", rate.path("id").asText(), "placementId", plId.toString()), 201);

        var discAfter = expect("GET", "/api/supplier/me/shore-confirmation-cruises", supAActor, null, 200);
        assertThat(discAfter.path("total").asLong()).isEqualTo(1);
        assertThat(discAfter.path("items").get(0).path("cruiseId").asText()).isEqualTo(cruiseId.toString());
        assertThat(discAfter.path("items").get(0).path("allowedActions").toString()).contains("CAN_CONFIRM");

        // Unrelated supplier supB STILL sees 0 cruises and gets 403 on ID guessing!
        var discB = expect("GET", "/api/supplier/me/shore-confirmation-cruises", supBActor, null, 200);
        assertThat(discB.path("total").asLong()).isEqualTo(0);
        assertThat(sendRaw("GET", "/api/cruises/" + cruiseId + "/shore-confirmations", supBActor, Map.of(), null).statusCode())
                .isEqualTo(403);
    }

    // =========================================================================
    // 3. SC01-A: Mandatory Itinerary Max-Speed Constraint & No Travel-Time Estimator
    // =========================================================================
    @Test
    void sc01_a_mandatoryMaxSpeedLegConstraintAndNoEstimator() throws Exception {
        clock.setFixed(Instant.parse("2027-07-01T00:00:00Z"));
        Actor admin = identity("ADMIN", null);
        Actor ops1 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER", null);
        Actor cm = identity("CRUISE_MANAGER", null);

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("SC07M"), "name", "SC07 Vessel Model", "manifest", shipManifestWithCabins()), 201);
        String verId = model.path("version").path("id").asText();

        // 1) Removed V40 estimator endpoint must NOT be exposed (NO_TRAVEL_TIME_ESTIMATOR_PASS)
        assertThat(sendRaw("POST", "/api/route-legs/estimate", cm, Map.of(), Map.of()).statusCode())
                .isIn(404, 405);

        // 2) Ship without verified maxSpeedSource rejected 400; cruising > max rejected 400
        assertThat(sendRaw("POST", "/api/ships", sm, Map.of(), Map.of(
                "code", code("BAD1"), "name", "Bad Max", "modelVersionId", verId,
                "registrationNumber", code("RB1"), "registrationCountry", "VN",
                "operatingCapacity", 60, "maxSpeedKnots", 15.0)).statusCode()).isEqualTo(400);
        assertThat(sendRaw("POST", "/api/ships", sm, Map.of(), Map.of(
                "code", code("BAD2"), "name", "Bad Coherence", "modelVersionId", verId,
                "registrationNumber", code("RB2"), "registrationCountry", "VN",
                "operatingCapacity", 60, "cruisingSpeedKnots", 18.0,
                "maxSpeedKnots", 15.0, "maxSpeedSource", "Registry Cert")).statusCode()).isEqualTo(400);

        // 3) Provision ship with verified maxSpeedKnots=15.0 (TEST fixture D=60 NM, Vmax=15 kn)
        var shipCreated = expect("POST", "/api/ships", sm, Map.ofEntries(
                Map.entry("code", code("SC07S")), Map.entry("name", "SC07 Ship 15kn"),
                Map.entry("modelVersionId", verId), Map.entry("registrationNumber", code("REG07")),
                Map.entry("registrationCountry", "VN"), Map.entry("operatingCapacity", 60),
                Map.entry("cruisingSpeedKnots", 12.0), Map.entry("cruisingSpeedSource", "Nominal plan"),
                Map.entry("maxSpeedKnots", 15.0), Map.entry("maxSpeedSource", "VR Vessel Registry Cert #TEST-01")), 201);
        UUID shipId = UUID.fromString(shipCreated.path("id").asText());
        assertThat(shipCreated.path("maxSpeedKnots").asDouble()).isEqualTo(15.0);
        assertThat(shipCreated.path("maxSpeedVerifiedAt").asText()).isNotBlank();

        // Provision ship WITHOUT maxSpeedKnots (must NOT backfill from cruisingSpeedKnots!)
        var shipNoMax = expect("POST", "/api/ships", sm, Map.of(
                "code", code("SC07N"), "name", "SC07 Ship NoMax", "modelVersionId", verId,
                "registrationNumber", code("REG07N"), "registrationCountry", "VN",
                "operatingCapacity", 60, "cruisingSpeedKnots", 12.0,
                "cruisingSpeedSource", "SYNTHETIC_TEST_SPEC"), 201);
        assertThat(shipNoMax.path("maxSpeedKnots").isNull()).isTrue();
        UUID shipNoMaxId = UUID.fromString(shipNoMax.path("id").asText());

        UUID pA = UUID.fromString(expect("POST", "/api/ports", ops1, Map.of("code", code("PA7"), "name", "Port A", "countryCode", "VN"), 201).path("id").asText());
        UUID pB = UUID.fromString(expect("POST", "/api/ports", ops1, Map.of("code", code("PB7"), "name", "Port B", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + pA, ops1, Map.of("latitude", 20.950000, "longitude", 107.070000, "shoreAccessConfirmed", true, "pointKind", "PORT"), 200);
        expect("PATCH", "/api/ports/" + pB, ops1, Map.of("latitude", 19.950000, "longitude", 107.070000, "shoreAccessConfirmed", true, "pointKind", "PORT"), 200);

        // Confirmed directional route A->B: D=60 NM, confirmed min=180m, buffer=0m (pure fixture for 08:00->11:00 vs 12:00 vs 13:00)
        expect("POST", "/api/route-legs", ops1, Map.ofEntries(
                Map.entry("originPortId", pA.toString()), Map.entry("destinationPortId", pB.toString()),
                Map.entry("confirmedTravelMinutes", 180), Map.entry("distanceNauticalMiles", 60.0),
                Map.entry("planningBufferMinutes", 0), Map.entry("effectiveFrom", "2027-07-01"),
                Map.entry("effectiveTo", "2027-12-31"), Map.entry("status", "CONFIRMED"),
                Map.entry("sourceReference", "VN Maritime Pilot #TEST"), Map.entry("confirmedByExternal", "Master A"),
                Map.entry("confirmedAt", "2027-07-01T00:00:00Z")), 201);

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        Instant dep = Instant.parse("2027-08-01T01:00:00Z"); // 08:00 VN
        Instant ret = Instant.parse("2027-08-02T01:00:00Z");
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR07")), Map.entry("title", "SC01-A Max Speed Test"),
                Map.entry("shipId", shipId.toString()), Map.entry("templateId", tplRef.templateId().toString()),
                Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-07-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-07-31T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201).path("id").asText());
        long rev = expect("GET", "/api/cruises/" + cruiseId, cm, null, 200).path("revision").asLong();

        // Case A: 08:00->11:00 (3h, 60 NM -> 20 kn > 15 kn) -> BLOCKED (LEG_MAX_SPEED_EXCEEDED) on preview & direct API commit!
        var previewTooFast = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/preview", cm, Map.of(
                "revision", rev,
                "stops", List.of(
                        Map.of("seq", 1, "portId", pA.toString(), "arrivalAt", dep.toString(), "departureAt", dep.toString(), "shipPortFeeVnd", 0L),
                        Map.of("seq", 2, "portId", pB.toString(), "arrivalAt", dep.plusSeconds(3 * 3600L).toString(), "departureAt", ret.toString(), "shipPortFeeVnd", 0L))), 200);
        assertThat(previewTooFast.path("overallStatus").asText()).isEqualTo("BLOCKED");
        assertThat(previewTooFast.toString()).contains("LEG_MAX_SPEED_EXCEEDED");
        assertThat(previewTooFast.path("candidateLegs").get(0).path("requiredAverageSpeedKnots").asDouble()).isEqualTo(20.0);

        // Case B: 08:00->12:00 (4h, 60 NM -> exact 15.0 kn == 15.0 kn) -> FEASIBLE!
        var previewExact = expect("POST", "/api/cruises/" + cruiseId + "/itinerary/preview", cm, Map.of(
                "revision", rev,
                "stops", List.of(
                        Map.of("seq", 1, "portId", pA.toString(), "arrivalAt", dep.toString(), "departureAt", dep.toString(), "shipPortFeeVnd", 0L),
                        Map.of("seq", 2, "portId", pB.toString(), "arrivalAt", dep.plusSeconds(4 * 3600L).toString(), "departureAt", ret.toString(), "shipPortFeeVnd", 0L))), 200);
        assertThat(previewExact.path("overallStatus").asText()).isEqualTo("FEASIBLE");
        assertThat(previewExact.path("candidateLegs").get(0).path("requiredAverageSpeedKnots").asDouble()).isEqualTo(15.0);

        // Case C: 08:00->13:00 (5h, 60 NM -> 12.0 kn <= 15.0 kn) -> FEASIBLE & commit preserves exact entered timestamps!
        var committed = expect("PUT", "/api/cruises/" + cruiseId + "/itinerary", cm, Map.of(
                "revision", rev,
                "stops", List.of(
                        Map.of("seq", 1, "portId", pA.toString(), "arrivalAt", dep.toString(), "departureAt", dep.toString(), "shipPortFeeVnd", 0L),
                        Map.of("seq", 2, "portId", pB.toString(), "arrivalAt", dep.plusSeconds(5 * 3600L).toString(), "departureAt", ret.toString(), "shipPortFeeVnd", 0L)),
                "reason", "SC01-A valid 5h leg"), 200);
        assertThat(committed.path("overallStatus").asText()).isEqualTo("FEASIBLE");
        assertThat(committed.path("stops").get(1).path("arrivalAt").asText()).isEqualTo(dep.plusSeconds(5 * 3600L).toString());

        // Case D: Ship without verified maxSpeedKnots -> BLOCKED (SHIP_MAX_SPEED_UNVERIFIED)
        UUID cruiseNoMax = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR07N")), Map.entry("title", "SC01-A Missing Max Speed"),
                Map.entry("shipId", shipNoMaxId.toString()), Map.entry("templateId", tplRef.templateId().toString()),
                Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", "2027-07-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-07-31T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201).path("id").asText());
        long revN = expect("GET", "/api/cruises/" + cruiseNoMax, cm, null, 200).path("revision").asLong();
        var prevNoMax = expect("POST", "/api/cruises/" + cruiseNoMax + "/itinerary/preview", cm, Map.of(
                "revision", revN,
                "stops", List.of(
                        Map.of("seq", 1, "portId", pA.toString(), "arrivalAt", dep.toString(), "departureAt", dep.toString(), "shipPortFeeVnd", 0L),
                        Map.of("seq", 2, "portId", pB.toString(), "arrivalAt", dep.plusSeconds(5 * 3600L).toString(), "departureAt", ret.toString(), "shipPortFeeVnd", 0L))), 200);
        assertThat(prevNoMax.path("overallStatus").asText()).isEqualTo("BLOCKED");
        assertThat(prevNoMax.toString()).contains("SHIP_MAX_SPEED_UNVERIFIED");
    }

    // =========================================================================
    // 4. SC-BE08: Weather Provider Parsing, Monitoring Sweep, Bulletins, Alerts & Reschedule Guard
    // =========================================================================
    @Test
    void sc01_be08_weatherProviderMonitoringBulletinsAlertsAndRescheduleGuard() throws Exception {
        Instant fixedNow = Instant.parse("2027-07-10T01:00:00Z");
        clock.setFixed(fixedNow);

        String marinePayload = """
                {
                  "timezone": "Asia/Ho_Chi_Minh",
                  "hourly_units": {"wave_height": "m", "wave_period": "s", "wave_direction": "°"},
                  "hourly": {
                    "time": ["2027-07-11T12:00", "2027-07-11T13:00", "2027-07-11T14:00"],
                    "wave_height": [0.4, 0.9, 3.1],
                    "wave_period": [4.0, 5.0, 8.5],
                    "wave_direction": [90.0, 100.0, 145.0]
                  }
                }
                """;
        String forecastPayload = """
                {
                  "timezone": "Asia/Ho_Chi_Minh",
                  "hourly_units": {"precipitation": "mm", "weather_code": "wmo code", "wind_gusts_10m": "km/h"},
                  "hourly": {
                    "time": ["2027-07-11T12:00", "2027-07-11T13:00", "2027-07-11T14:00"],
                    "precipitation": [0.0, 1.2, 22.5],
                    "weather_code": [1, 3, 95],
                    "wind_gusts_10m": [15.0, 25.0, 62.0]
                  }
                }
                """;
        Instant targetValidAt = Instant.parse("2027-07-11T07:30:00Z");
        var parsed = weatherAdapter.parseOpenMeteoPayloads(marinePayload, forecastPayload, targetValidAt, fixedNow, List.of());
        assertThat(parsed.availabilityStatus()).isEqualTo("AVAILABLE");
        assertThat(parsed.values().get("wave_height")).isEqualTo(3.1);
        assertThat(parsed.values().get("precipitation")).isEqualTo(22.5);
        assertThat(parsed.values().get("weather_code")).isEqualTo(95);
        assertThat(parsed.values().get("precipitation_semantics")).isEqualTo("PRECEDING_HOUR_SUM");
        assertThat(parsed.forecastIssuedAt()).isNull();
        assertThat(parsed.fetchedAt()).isEqualTo(fixedNow);

        var missingRes = weatherAdapter.parseOpenMeteoPayloads("{\"hourly\":{\"time\":[\"2027-07-11T14:00\"],\"wave_height\":[null]}}", "{bad json", targetValidAt, fixedNow, List.of());
        assertThat(missingRes.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(missingRes.values()).isEmpty();

        Actor admin = identity("ADMIN", null);
        Actor ops1 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER", null);
        Actor cm = identity("CRUISE_MANAGER", null);
        Actor passenger = identity("PASSENGER", null);

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("SC08M"), "name", "SC08 Model", "manifest", shipManifestWithCabins()), 201);
        String verId = model.path("version").path("id").asText();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", code("SC08S"), "name", "SC08 Ship", "modelVersionId", verId,
                "registrationNumber", code("REG08"), "registrationCountry", "VN", "operatingCapacity", 40), 201).path("id").asText());
        UUID portH = UUID.fromString(expect("POST", "/api/ports", ops1, Map.of("code", code("PH8"), "name", "Ha Long 8", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + portH, ops1, Map.of("latitude", 20.950000, "longitude", 107.070000, "shoreAccessConfirmed", true, "pointKind", "PORT"), 200);
        UUID portOther = UUID.fromString(expect("POST", "/api/ports", ops1, Map.of("code", code("PO8"), "name", "Phu Quoc 8", "countryCode", "VN"), 201).path("id").asText());
        expect("PATCH", "/api/ports/" + portOther, ops1, Map.of("latitude", 10.227000, "longitude", 103.963000, "shoreAccessConfirmed", true, "pointKind", "PORT"), 200);

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        Instant depNear = Instant.parse("2027-07-11T07:00:00Z");
        Instant retNear = Instant.parse("2027-07-12T10:00:00Z");
        UUID cruiseNear = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("SC08C1")), Map.entry("title", "SC08 Near Voyage"),
                Map.entry("shipId", shipId.toString()), Map.entry("templateId", tplRef.templateId().toString()),
                Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", depNear.toString()), Map.entry("returnAt", retNear.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", depNear.minusSeconds(3600).toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201).path("id").asText());
        expect("PUT", "/api/cruises/" + cruiseNear + "/ports", cm, List.of(Map.of(
                "seq", 1, "portId", portH.toString(), "arrivalAt", depNear.toString(), "departureAt", retNear.toString(),
                "shipPortFeeVnd", 500000L)), 200);

        Instant depFar = Instant.parse("2027-09-01T07:00:00Z");
        Instant retFar = Instant.parse("2027-09-02T10:00:00Z");
        UUID cruiseFar = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("SC08C2")), Map.entry("title", "SC08 Far Voyage"),
                Map.entry("shipId", shipId.toString()), Map.entry("templateId", tplRef.templateId().toString()),
                Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", depFar.toString()), Map.entry("returnAt", retFar.toString()),
                Map.entry("saleOpenAt", "2027-01-01T00:00:00Z"), Map.entry("saleCloseAt", depFar.minusSeconds(3600).toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201).path("id").asText());
        expect("PUT", "/api/cruises/" + cruiseFar + "/ports", cm, List.of(Map.of(
                "seq", 1, "portId", portOther.toString(), "arrivalAt", depFar.toString(), "departureAt", retFar.toString(),
                "shipPortFeeVnd", 500000L)), 200);

        try {
            // SC01-B: Clear on arrival hour (07:00Z), hazardous mid-stay (12:00Z-14:00Z) -> must detect entire port stay!
            weatherAdapter.setOverrideFetcher((lat, lon, validAt, now) -> {
                boolean midStayHazard = !validAt.isBefore(Instant.parse("2027-07-11T12:00:00Z"))
                        && validAt.isBefore(Instant.parse("2027-07-11T15:00:00Z"));
                return new WeatherProviderAdapter.ForecastResult(
                        "TEST_FIXTURE_OPEN_METEO", "AVAILABLE", validAt, null, now,
                        Map.of("wave_height", midStayHazard ? 2.7 : 0.6, "wind_gusts_10m", 15.0, "precipitation", 0.0, "weather_code", 1),
                        Map.of("wave_height", "m"), "Deterministic full-stay fixture");
            });

            var run1 = expect("POST", "/api/ops/weather-monitoring/run", ops1, null, 200);
            assertThat(run1.path("alertsCreated").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(run1.path("triggeredByActorId").asText()).isEqualTo(ops1.id().toString());
            int sysRefCount = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.weather_reference WHERE cruise_id = ? AND source_origin = 'SYSTEM_JOB' AND created_by IS NULL",
                    Integer.class, cruiseNear);
            assertThat(sysRefCount).isGreaterThanOrEqualTo(1);

            // SC01-C: Insignificant fluctuation (2.7m -> 2.8m, same 0.5m bucket) -> NO new alert revision, NO ACK reset!
            var inbox = expect("GET", "/api/ops/weather-alerts?cruiseId=" + cruiseNear, ops1, null, 200);
            assertThat(inbox.path("total").asLong()).isEqualTo(1);
            UUID alertId = UUID.fromString(inbox.path("items").get(0).path("id").asText());
            assertThat(inbox.path("items").get(0).path("reviewPriority").asText()).isEqualTo("HIGH");
            assertThat(inbox.path("items").get(0).path("alertRevision").asInt()).isEqualTo(1);
            assertThat(inbox.path("items").get(0).path("contributingObservations").size()).isEqualTo(3);

            var acked = expect("POST", "/api/ops/weather-alerts/" + alertId + "/acknowledge", ops1, Map.of(
                    "expectedAlertRevision", 1, "note", "OPS đã xem và theo dõi bản tin tiếp theo."), 200);
            assertThat(acked.path("alertStatus").asText()).isEqualTo("ACKNOWLEDGED");

            weatherAdapter.setOverrideFetcher((lat, lon, validAt, now) -> {
                boolean midStayHazard = !validAt.isBefore(Instant.parse("2027-07-11T12:00:00Z"))
                        && validAt.isBefore(Instant.parse("2027-07-11T15:00:00Z"));
                return new WeatherProviderAdapter.ForecastResult(
                        "TEST_FIXTURE_OPEN_METEO", "AVAILABLE", validAt, null, now,
                        Map.of("wave_height", midStayHazard ? 2.8 : 0.6, "wind_gusts_10m", 15.0, "precipitation", 0.0, "weather_code", 1),
                        Map.of("wave_height", "m"), "Insignificant jitter");
            });
            var run2 = expect("POST", "/api/ops/weather-monitoring/run", ops1, null, 200);
            assertThat(run2.path("alertsCreated").asInt()).isZero();
            assertThat(run2.path("alertsUpdatedOrReopened").asInt()).isZero();
            assertThat(run2.path("alertsDeduplicatedNoop").asInt()).isGreaterThanOrEqualTo(1);
            // ACK preserved!
            assertThat(expect("GET", "/api/ops/weather-alerts?cruiseId=" + cruiseNear, ops1, null, 200)
                    .path("items").get(0).path("alertStatus").asText()).isEqualTo("ACKNOWLEDGED");

            assertThat(sendRaw("GET", "/api/ops/weather-alerts", passenger, Map.of(), null).statusCode()).isEqualTo(403);
            assertThat(sendRaw("GET", "/api/ops/weather-alerts", cm, Map.of(), null).statusCode()).isEqualTo(403);

            // Material escalation (wave 3.9m CRITICAL) -> alertRevision=2, reopens ACKNOWLEDGED -> REVIEW_REQUIRED!
            weatherAdapter.setOverrideFetcher((lat, lon, validAt, now) -> {
                boolean midStayHazard = !validAt.isBefore(Instant.parse("2027-07-11T12:00:00Z"))
                        && validAt.isBefore(Instant.parse("2027-07-11T15:00:00Z"));
                return new WeatherProviderAdapter.ForecastResult(
                        "TEST_FIXTURE_OPEN_METEO", "AVAILABLE", validAt, null, now,
                        Map.of("wave_height", midStayHazard ? 3.9 : 0.6, "wind_gusts_10m", 15.0, "precipitation", 0.0, "weather_code", 1),
                        Map.of("wave_height", "m"), "Escalation fixture");
            });
            var run3 = expect("POST", "/api/ops/weather-monitoring/run", ops1, null, 200);
            assertThat(run3.path("alertsUpdatedOrReopened").asInt()).isGreaterThanOrEqualTo(1);
            var inboxAfterEsc = expect("GET", "/api/ops/weather-alerts?cruiseId=" + cruiseNear, ops1, null, 200);
            assertThat(inboxAfterEsc.path("items").get(0).path("alertStatus").asText()).isEqualTo("REVIEW_REQUIRED");
            assertThat(inboxAfterEsc.path("items").get(0).path("reviewPriority").asText()).isEqualTo("CRITICAL");
            assertThat(inboxAfterEsc.path("items").get(0).path("alertRevision").asInt()).isEqualTo(2);

            // Stale revision ACK / Review -> 409 Conflict!
            assertThat(sendRaw("POST", "/api/ops/weather-alerts/" + alertId + "/acknowledge", ops1, Map.of(),
                    Map.of("expectedAlertRevision", 1, "note", "stale")).statusCode()).isEqualTo(409);
            assertThat(sendRaw("POST", "/api/ops/weather-alerts/" + alertId + "/review", ops1, Map.of(),
                    Map.of("expectedAlertRevision", 1, "decision", "MONITOR", "rationale", "stale")).statusCode()).isEqualTo(409);

            // Substantive OPS review at current revision 2 -> succeeds & recorded in append-only history!
            var reviewed = expect("POST", "/api/ops/weather-alerts/" + alertId + "/review", ops1, Map.of(
                    "expectedAlertRevision", 2, "decision", "MONITOR_AND_PREPARE_SHIFT",
                    "rationale", "Sóng dự báo 3.9m khung 19:00-22:00 VN, theo dõi bản tin tiếp theo."), 200);
            assertThat(reviewed.path("reviewedAlertRevision").asInt()).isEqualTo(2);
            var history = expect("GET", "/api/ops/weather-alerts/" + alertId + "/history", ops1, null, 200);
            assertThat(history.size()).isGreaterThanOrEqualTo(4);

            // WEATHER-BE-FINAL-01 (W04/W05): Marine missing (PARTIAL coverage) MUST NOT resolve open wave alert
            // and MUST surface FORECAST_DATA_GAP until Marine recovers!
            weatherAdapter.setOverrideFetcher((lat, lon, validAt, now) -> new WeatherProviderAdapter.ForecastResult(
                    "TEST_FIXTURE_OPEN_METEO", "AVAILABLE", validAt, null, now,
                    Map.of("wind_gusts_10m", 12.0, "precipitation", 0.0, "weather_code", 1),
                    Map.of("wind_gusts_10m", "km/h"), "Marine unavailable fixture"));
            var runPartial = expect("POST", "/api/ops/weather-monitoring/run", ops1, null, 200);
            assertThat(runPartial.path("alertsResolved").asInt()).isZero();
            String waveStatusDuringGap = jdbc.queryForObject(
                    "SELECT alert_status FROM casms_core.weather_alert WHERE id = ?", String.class, alertId);
            assertThat(waveStatusDuringGap).isEqualTo("ACKNOWLEDGED");
            int openGapCount = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.weather_alert WHERE cruise_id = ? AND hazard_type = 'FORECAST_DATA_GAP' AND alert_status = 'OPEN'",
                    Integer.class, cruiseNear);
            assertThat(openGapCount).isEqualTo(1);
            int partialRefCount = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.weather_reference WHERE cruise_id = ? AND values_json->>'coverageState' = 'PARTIAL'",
                    Integer.class, cruiseNear);
            assertThat(partialRefCount).isEqualTo(1);
            int fullRefBeforeClear = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.weather_reference WHERE cruise_id = ? AND values_json->>'coverageState' = 'FULL'",
                    Integer.class, cruiseNear);

            // Clear weather on FULL covered stay -> BOTH wave alert and FORECAST_DATA_GAP RESOLVED!
            weatherAdapter.setOverrideFetcher((lat, lon, validAt, now) -> new WeatherProviderAdapter.ForecastResult(
                    "TEST_FIXTURE_OPEN_METEO", "AVAILABLE", validAt, null, now,
                    Map.of("wave_height", 0.5, "wind_gusts_10m", 12.0, "precipitation", 0.0, "weather_code", 1),
                    Map.of("wave_height", "m"), "Cleared fixture"));
            var runClear = expect("POST", "/api/ops/weather-monitoring/run", ops1, null, 200);
            assertThat(runClear.path("alertsResolved").asInt()).isGreaterThanOrEqualTo(2);
            int remainingOpenGap = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.weather_alert WHERE cruise_id = ? AND hazard_type = 'FORECAST_DATA_GAP' AND alert_status = 'OPEN'",
                    Integer.class, cruiseNear);
            assertThat(remainingOpenGap).isZero();
            int fullRefAfterClear = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.weather_reference WHERE cruise_id = ? AND values_json->>'coverageState' = 'FULL'",
                    Integer.class, cruiseNear);
            assertThat(fullRefAfterClear).isEqualTo(fullRefBeforeClear + 1);

            // SC01-B: Unmapped bulletin region (empty affectedPortIds) -> UNMAPPED_REGION_REQUIRES_OPS_MAPPING, ZERO broadcast!
            var unmappedBul = expect("POST", "/api/ops/weather-bulletins", ops1, Map.ofEntries(
                    Map.entry("externalEventId", "NCHMF-2027-UNMAPPED-01"),
                    Map.entry("issuer", "NCHMF"),
                    Map.entry("sourceReference", "NCHMF Tin Chung"),
                    Map.entry("hazardType", "TROPICAL_CYCLONE"),
                    Map.entry("officialSeverity", "WARNING"),
                    Map.entry("regionCode", "VN_UNMAPPED_ZONE"),
                    Map.entry("affectedPortIds", List.of()),
                    Map.entry("title", "Cảnh báo khu vực chưa ánh xạ cảng"),
                    Map.entry("summary", "Cần OPS ánh xạ cảng ảnh hưởng."),
                    Map.entry("effectiveFrom", "2027-07-11T00:00:00Z"),
                    Map.entry("expiresAt", "2027-07-12T23:59:00Z")), 201);
            assertThat(unmappedBul.path("status").asText()).isEqualTo("UNMAPPED_REGION_REQUIRES_OPS_MAPPING");
            assertThat(unmappedBul.path("impactedCruiseAlertCount").asInt()).isZero();

            // Mapped official bulletin -> impacts cruiseNear ONLY, not cruiseFar!
            var bul = expect("POST", "/api/ops/weather-bulletins", ops1, Map.ofEntries(
                    Map.entry("externalEventId", "NCHMF-2027-TYPHOON-01"),
                    Map.entry("issuer", "NCHMF"),
                    Map.entry("sourceUrl", "https://nchmf.gov.vn/kttv/bulletin-01"),
                    Map.entry("sourceReference", "NCHMF Tin Bao So 1"),
                    Map.entry("hazardType", "TROPICAL_CYCLONE"),
                    Map.entry("officialSeverity", "SEVERE_WARNING"),
                    Map.entry("regionCode", "VN_NORTH_GULF"),
                    Map.entry("affectedPortIds", List.of(portH.toString())),
                    Map.entry("title", "Cảnh báo bão số 1 khu vực Vịnh Bắc Bộ"),
                    Map.entry("summary", "Gió mạnh cấp 9-10, biển động rất mạnh."),
                    Map.entry("effectiveFrom", "2027-07-11T00:00:00Z"),
                    Map.entry("expiresAt", "2027-07-12T23:59:00Z")), 201);
            UUID bulletinId = UUID.fromString(bul.path("id").asText());
            assertThat(bul.path("ingestionMode").asText()).isEqualTo("MANUAL_INGESTION");
            assertThat(bul.path("impactedCruiseAlertCount").asInt()).isGreaterThanOrEqualTo(1);
            assertThat(expect("GET", "/api/ops/weather-alerts?cruiseId=" + cruiseFar, ops1, null, 200).path("total").asLong()).isZero();

            // SC01-D: Departure readiness exposes weatherAdvisory (strictly advisory, no unapproved hard weather gate)
            var depReady = expect("GET", "/api/cruises/" + cruiseNear + "/departure-readiness", ops1, null, 200);
            assertThat(depReady.path("weatherAdvisory").path("policyNote").asText())
                    .isEqualTo("ADVISORY_ONLY_NO_UNAPPROVED_HARD_WEATHER_GATE");
            assertThat(depReady.path("weatherAdvisory").path("activeAlertCount").asInt()).isGreaterThanOrEqualTo(1);

            var retracted = expect("POST", "/api/ops/weather-bulletins/" + bulletinId + "/retract", ops1, Map.of(
                    "reason", "Bão suy yếu thành áp thấp nhiệt đới."), 200);
            assertThat(retracted.path("status").asText()).isEqualTo("RETRACTED");

            var draftPreview = expect("POST", "/api/cruises/" + cruiseNear + "/weather-reschedule-preview", ops1, Map.of(
                    "proposedDepartureAt", "2027-07-25T07:00:00Z", "reason", "Tránh bão số 1"), 200);
            assertThat(draftPreview.path("actionStatus").asText()).isEqualTo("DRAFT_RESCHEDULE_PREVIEW_READY");
            assertThat(draftPreview.path("proposedDateForecastCoverage").asText()).isEqualTo("OUTSIDE_HORIZON");
            assertThat(draftPreview.path("mutationAllowed").asBoolean()).isFalse();

            jdbc.update("""
                    UPDATE casms_core.cruise
                    SET status = 'APPROVED', submitted_by = ?, submitted_at = now(),
                        approved_by = ?, approved_at = now(), sale_control = 'OPEN'
                    WHERE id = ?
                    """, cm.id(), ops1.id(), cruiseFar);
            long revBefore = jdbc.queryForObject("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseFar);
            var approvedPreview = expect("POST", "/api/cruises/" + cruiseFar + "/weather-reschedule-preview", ops1, Map.of(
                    "proposedDepartureAt", "2027-09-05T07:00:00Z", "reason", "Kiểm tra dời lịch chuyến đã duyệt"), 200);
            assertThat(approvedPreview.path("actionStatus").asText()).isEqualTo("POST_APPROVAL_RESCHEDULE_DECISION_REQUIRED");
            assertThat(approvedPreview.path("decisionCode").asText()).isEqualTo("RESCHEDULE_REVIEW_REQUIRED");
            assertThat(approvedPreview.path("mutationAllowed").asBoolean()).isFalse();
            long revAfter = jdbc.queryForObject("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseFar);
            String statusAfter = jdbc.queryForObject("SELECT status FROM casms_core.cruise WHERE id = ?", String.class, cruiseFar);
            assertThat(revAfter).isEqualTo(revBefore);
            assertThat(statusAfter).isEqualTo("APPROVED");
        } finally {
            weatherAdapter.resetOverrideFetcher();
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================
    private record Actor(UUID id, String token) {}

    private Map<String, Object> shipManifestWithCabins() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Main Deck", "ordinal", 1)),
                "areas", List.of(
                        Map.of("code", "LOUNGE", "deckCode", "D1", "name", "Ocean Lounge",
                                "areaType", "SERVICE", "capacity", 40, "geometry", Map.of("worldMatrix", IDENTITY))),
                "cabins", List.of(
                        Map.of("code", "MC101", "deckCode", "D1", "name", "Cabin 101", "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "MC102", "deckCode", "D1", "name", "Cabin 102", "geometry", Map.of("worldMatrix", IDENTITY))));
    }

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER", null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String g : grants) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?)", actor.id(), g);
        }
        return actor;
    }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String u = "sc01-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, role, status, password_hash)
                    VALUES (?, ?, ?, 'ACTIVE', ?)
                    """, id, u, role, encoder.encode(PASSWORD));
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", u, "password", PASSWORD), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        var resp = sendRaw(method, path, actor, Map.of(), body);
        assertThat(resp.statusCode()).as("%s %s -> body: %s", method, path, resp.body()).isEqualTo(expectedStatus);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, Actor actor, Map<String, String> extraHeaders,
            Object body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + port + path));
        if (actor != null && actor.token() != null) {
            req.header("Authorization", "Bearer " + actor.token());
        }
        for (var e : extraHeaders.entrySet()) req.header(e.getKey(), e.getValue());
        if (extraHeaders.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) {
            P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        }
        if (body != null) {
            req.header("Content-Type", "application/json");
            req.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            req.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
