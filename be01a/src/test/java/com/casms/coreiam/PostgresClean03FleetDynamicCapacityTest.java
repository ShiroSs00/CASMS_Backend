package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * CLEAN-03: Fleet, Ship, Cabin, Area, 3D Asset, Maintenance, Dynamic Capacity,
 * POS Lifecycle, RBAC Scope & Dashboard Consistency Acceptance Tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean03FleetDynamicCapacityTest {

    @LocalServerPort int port;
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired AccountService accounts;
    @Autowired ObjectMapper json;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void modelAssetLifecycleAnd3DBinding() throws Exception {
        var admin = actor("c3_adm_" + suf(), HumanRole.ADMIN);
        var sm = actor("c3_sm_" + suf(), HumanRole.SHIP_MANAGER);

        // 1. ADMIN imports valid ZIP/GLB bundle with decks, areas, and cabins
        byte[] glb = buildMinimalGlb(List.of("D1", "AREA-BAR", "CAB-101", "CAB-102"));
        String glbSha = sha256(glb);
        String manifestJson = json.writeValueAsString(Map.ofEntries(
                Map.entry("schemaVersion", 1),
                Map.entry("manufacturer", "Clean03 Yards"),
                Map.entry("lengthMeters", 120),
                Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000),
                Map.entry("capacity", 100),
                Map.entry("coordinateSystem", "MODEL_LOCAL"),
                Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("assetReference", "ship.glb"),
                Map.entry("assetSha256", glbSha),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(Map.of("code", "AREA-BAR", "deckCode", "D1", "name", "Main Bar",
                        "areaType", "SERVICE", "capacity", 40, "geometry", identityGeom()))),
                Map.entry("cabins", List.of(
                        Map.of("code", "CAB-101", "deckCode", "D1", "name", "Cabin 101", "geometry", identityGeom()),
                        Map.of("code", "CAB-102", "deckCode", "D1", "name", "Cabin 102", "geometry", identityGeom())))
        ));
        byte[] validZip = buildZip(Map.of("manifest.json", manifestJson.getBytes(StandardCharsets.UTF_8), "ship.glb", glb));

        // SHIP_MANAGER cannot import model bundle
        assertThat(uploadBundle("/api/ship-models/import-bundle", sm, "C3M-" + suf(), "Denied", validZip).getStatusCode().value())
                .isEqualTo(403);

        // Checksum mismatch rejected
        String badManifest = manifestJson.replace(glbSha, "0".repeat(64));
        byte[] badZip = buildZip(Map.of("manifest.json", badManifest.getBytes(StandardCharsets.UTF_8), "ship.glb", glb));
        assertThat(uploadBundle("/api/ship-models/import-bundle", admin, "C3MB-" + suf(), "Bad", badZip).getStatusCode().value())
                .isEqualTo(400);

        // Valid ADMIN import succeeds and persists ship_model_cabin + binary asset
        ResponseEntity<String> imported = uploadBundle("/api/ship-models/import-bundle", admin, "C3M-" + suf(), "Clean03 GLB", validZip);
        assertThat(imported.getStatusCode().value()).isEqualTo(201);
        JsonNode modelNode = json.readTree(imported.getBody());
        UUID modelId = UUID.fromString(modelNode.path("id").asText());
        UUID versionId = UUID.fromString(modelNode.path("version").path("id").asText());
        assertThat(modelNode.path("version").path("binaryAssetAvailable").asBoolean()).isTrue();

        // Model detail endpoint returns mapping completeness
        JsonNode detail = expect("GET", "/api/ship-models/" + modelId, admin, null, 200);
        assertThat(detail.path("versionCount").asLong()).isEqualTo(1);
        assertThat(detail.path("mappingCompleteness").path("binaryAssetAvailable").asBoolean()).isTrue();
        assertThat(detail.path("mappingCompleteness").path("modelCabinCount").asInt()).isEqualTo(2);
        assertThat(detail.path("mappingCompleteness").path("deckCount").asInt()).isEqualTo(1);

        // JSON-only model returns binaryAssetAvailable=false and can be retired when unused
        JsonNode jsonModel = expect("POST", "/api/ship-models", admin, Map.of(
                "code", "C3J-" + suf(), "name", "JSON Only", "manifest", jsonOnlyManifest(100)), 201);
        UUID jsonModelId = UUID.fromString(jsonModel.path("id").asText());
        JsonNode jsonDetail = expect("GET", "/api/ship-models/" + jsonModelId, admin, null, 200);
        assertThat(jsonDetail.path("mappingCompleteness").path("binaryAssetAvailable").asBoolean()).isFalse();
        expect("POST", "/api/ship-models/" + jsonModelId + "/retire", sm, null, 403);
        JsonNode retired = expect("POST", "/api/ship-models/" + jsonModelId + "/retire", admin, null, 200);
        assertThat(retired.path("status").asText()).isEqualTo("RETIRED");

        // Provision ship on GLB model -> cannot retire active-ship model
        String shipCode = "C3S-" + suf();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "Clean03 Ship", "modelVersionId", versionId.toString(),
                "registrationNumber", shipCode, "registrationCountry", "VN", "operatingCapacity", 80), 201)
                .path("id").asText());
        expect("POST", "/api/ship-models/" + modelId + "/retire", admin, null, 409);

        // Create cabin type (ADMIN) and bind physical cabin to 3D model cabin code (SHIP_MANAGER)
        UUID ctId = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "C3STD-" + suf(), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201)
                .path("id").asText());
        JsonNode cab1 = expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                "cabinTypeId", ctId.toString(), "deckCode", "D1", "code", "P101", "modelCabinCode", "CAB-101"), 201);
        assertThat(cab1.path("modelCabinCode").asText()).isEqualTo("CAB-101");

        // Duplicate modelCabinCode on same ship rejected
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                "cabinTypeId", ctId.toString(), "deckCode", "D1", "code", "P102", "modelCabinCode", "CAB-101"), 409);
        // Non-existent modelCabinCode rejected
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                "cabinTypeId", ctId.toString(), "deckCode", "D1", "code", "P103", "modelCabinCode", "CAB-999"), 409);

        // 3D model-binding projection returns decks, areas with geometry, bound cabins with geometry, and assetUrl
        JsonNode binding = expect("GET", "/api/ships/" + shipId + "/model-binding", sm, null, 200);
        assertThat(binding.path("binaryAssetAvailable").asBoolean()).isTrue();
        assertThat(binding.path("assetUrl").asText()).contains("/api/ship-models/" + modelId + "/versions/" + versionId + "/asset");
        assertThat(binding.path("mappingCompleteness").path("boundPhysicalCabinCount").asInt()).isEqualTo(1);
        assertThat(binding.path("cabins").get(0).path("modelCabinCode").asText()).isEqualTo("CAB-101");
        assertThat(binding.path("cabins").get(0).path("geometry").path("worldMatrix").size()).isEqualTo(16);
        assertThat(binding.path("areas").get(0).path("geometry").path("worldMatrix").size()).isEqualTo(16);
    }

    @Test
    void shipLifecycleCapabilitiesReassignmentAndDecommission() {
        var admin = actor("c3_adm2_" + suf(), HumanRole.ADMIN);
        var ops = actor("c3_ops2_" + suf(), HumanRole.OPERATIONS_MANAGER);
        var sm1 = actor("c3_sm1_" + suf(), HumanRole.SHIP_MANAGER);
        var sm2 = actor("c3_sm2_" + suf(), HumanRole.SHIP_MANAGER);

        UUID versionId = createJsonModelVersion(admin, 100);

        // ADMIN cannot provision physical ship; SM1 cannot pass SM2 as managerUserId
        expect("POST", "/api/ships", admin, Map.of(
                "code", "DENY-" + suf(), "name", "Denied", "modelVersionId", versionId.toString(),
                "registrationNumber", "DENY-" + suf(), "registrationCountry", "VN", "operatingCapacity", 50), 403);
        expect("POST", "/api/ships", sm1, Map.of(
                "code", "SPOOF-" + suf(), "name", "Spoof", "modelVersionId", versionId.toString(),
                "registrationNumber", "SPOOF-" + suf(), "registrationCountry", "VN",
                "operatingCapacity", 50, "managerUserId", sm2.id().toString()), 403);

        // Capacity > model design capacity rejected
        expect("POST", "/api/ships", sm1, Map.of(
                "code", "OVER-" + suf(), "name", "Over", "modelVersionId", versionId.toString(),
                "registrationNumber", "OVER-" + suf(), "registrationCountry", "VN", "operatingCapacity", 120), 409);

        String code = "C3SH-" + suf();
        JsonNode ship = expect("POST", "/api/ships", sm1, Map.of(
                "code", code, "name", "Vessel Alpha", "modelVersionId", versionId.toString(),
                "registrationNumber", code, "registrationCountry", "VN", "operatingCapacity", 80), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());
        long rev = ship.path("revision").asLong();

        // OPS without capability cannot reassign; ADMIN cannot self-grant capability
        expect("POST", "/api/ships/" + shipId + "/manager/reassign", ops, Map.of(
                "managerUserId", sm2.id().toString(), "reason", "No cap", "revision", rev), 403);
        expect("POST", "/api/fleet-capabilities/" + admin.id(), admin,
                Map.of("capability", "SHIP_MANAGER_REASSIGN"), 403);

        // ADMIN grants governance capabilities to OPS
        JsonNode granted = expect("POST", "/api/fleet-capabilities/" + ops.id(), admin,
                Map.of("capability", "SHIP_MANAGER_REASSIGN"), 200);
        assertThat(granted.path("capabilities").toString()).contains("SHIP_MANAGER_REASSIGN");
        expect("POST", "/api/fleet-capabilities/" + ops.id(), admin,
                Map.of("capability", "SHIP_DECOMMISSION"), 200);

        // Reassign SM1 -> SM2
        JsonNode reassigned = expect("POST", "/api/ships/" + shipId + "/manager/reassign", ops, Map.of(
                "managerUserId", sm2.id().toString(), "reason", "Handover", "revision", rev), 200);
        rev = reassigned.path("revision").asLong();

        // SM1 lost access; SM2 can read history and schedule maintenance
        expect("GET", "/api/ships/" + shipId, sm1, null, 403);
        expect("GET", "/api/ships/" + shipId + "/manager/history", sm1, null, 403);
        assertThat(expect("GET", "/api/ships/" + shipId + "/manager/history", sm2, null, 200).path("total").asLong())
                .isEqualTo(2);

        // Schedule maintenance block -> decommission blocked until cancelled
        JsonNode maint = expect("POST", "/api/ships/" + shipId + "/maintenance-blocks", sm2, Map.of(
                "scopeType", "SHIP",
                "startsAt", "2028-02-01T00:00:00Z",
                "endsAt", "2028-02-05T00:00:00Z",
                "reason", "Dry dock"), 201);
        UUID maintId = UUID.fromString(maint.path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/decommission", ops, Map.of(
                "reason", "End of service", "revision", rev), 409);

        // Cancel maintenance -> decommission succeeds
        expect("POST", "/api/ships/" + shipId + "/maintenance-blocks/" + maintId + "/cancel", sm2, null, 200);
        JsonNode decomm = expect("POST", "/api/ships/" + shipId + "/decommission", ops, Map.of(
                "reason", "End of service", "revision", rev), 200);
        assertThat(decomm.path("status").asText()).isEqualTo("DECOMMISSIONED");

        // Revoke capability from OPS works
        JsonNode revoked = expect("DELETE", "/api/fleet-capabilities/" + ops.id() + "/SHIP_DECOMMISSION", admin, null, 200);
        assertThat(revoked.path("capabilities").toString()).doesNotContain("SHIP_DECOMMISSION");
    }

    @Test
    void dynamicCapacityQaExampleMaintenanceAndCommittedDependencies() {
        var admin = actor("c3_adm3_" + suf(), HumanRole.ADMIN);
        var ops = actor("c3_ops3_" + suf(), HumanRole.OPERATIONS_MANAGER);
        var sm = actor("c3_sm3_" + suf(), HumanRole.SHIP_MANAGER);
        var cm = actor("c3_cm3_" + suf(), HumanRole.CRUISE_MANAGER);
        var asm = actor("c3_asm3_" + suf(), HumanRole.ACTIVITY_SERVICE_MANAGER);

        UUID versionId = createJsonModelVersion(admin, 100);
        String code = "C3CAP-" + suf();
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", code, "name", "Capacity QA Ship", "modelVersionId", versionId.toString(),
                "registrationNumber", code, "registrationCountry", "VN", "operatingCapacity", 80), 201)
                .path("id").asText());

        // OPS cannot create cabin type or physical cabin
        expect("POST", "/api/cabin-types", ops, Map.of(
                "code", "OPSDENY-" + suf(), "name", "Denied", "minOccupancy", 1, "maxOccupancy", 2), 403);

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "STD-" + suf(), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        UUID dlxType = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "DLX-" + suf(), "name", "Deluxe", "minOccupancy", 1, "maxOccupancy", 3), 201).path("id").asText());
        UUID steType = UUID.fromString(expect("POST", "/api/cabin-types", admin, Map.of(
                "code", "STE-" + suf(), "name", "Suite", "minOccupancy", 1, "maxOccupancy", 4), 201).path("id").asText());

        expect("POST", "/api/ships/" + shipId + "/cabins", ops, Map.of(
                "cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "OPS1"), 403);

        // Exact CLEAN03-06 QA example: 16 Standard x 2 = 32, 8 Deluxe x 3 = 24, 4 Suite x 4 = 16 => 72
        for (int i = 1; i <= 16; i++) {
            expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                    "cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "STD" + i), 201);
        }
        UUID dlx1Id = null;
        for (int i = 1; i <= 8; i++) {
            UUID id = UUID.fromString(expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                    "cabinTypeId", dlxType.toString(), "deckCode", "D1", "code", "DLX" + i), 201).path("id").asText());
            if (i == 1) dlx1Id = id;
        }
        UUID ste1Id = null;
        long ste1Rev = 0;
        for (int i = 1; i <= 4; i++) {
            JsonNode c = expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of(
                    "cabinTypeId", steType.toString(), "deckCode", "D1", "code", "STE" + i), 201);
            if (i == 1) {
                ste1Id = UUID.fromString(c.path("id").asText());
                ste1Rev = c.path("revision").asLong();
            }
        }

        String q1 = "departureAt=2028-04-10T00:00:00Z&returnAt=2028-04-13T00:00:00Z";
        JsonNode av1 = expect("GET", "/api/ships/" + shipId + "/availability?" + q1, cm, null, 200);
        assertThat(av1.path("available").asBoolean()).isTrue();
        assertThat(av1.path("modelDesignCapacity").asInt()).isEqualTo(100);
        assertThat(av1.path("shipOperatingCapacity").asInt()).isEqualTo(80);
        assertThat(av1.path("availableCabinCapacity").asInt()).isEqualTo(72);
        assertThat(av1.path("feasibleGuestUpperBound").asInt()).isEqualTo(72);

        // Inactivate 1 Suite -> availableCabinCapacity = 68, feasibleGuestUpperBound = 68
        JsonNode updSte = expect("PATCH", "/api/ships/" + shipId + "/cabins/" + ste1Id, sm, Map.of(
                "status", "INACTIVE", "revision", ste1Rev), 200);
        assertThat(updSte.path("status").asText()).isEqualTo("INACTIVE");
        JsonNode av2 = expect("GET", "/api/ships/" + shipId + "/availability?" + q1, cm, null, 200);
        assertThat(av2.path("availableCabinCapacity").asInt()).isEqualTo(68);
        assertThat(av2.path("feasibleGuestUpperBound").asInt()).isEqualTo(68);

        // Invalid maintenance interval rejected (endsAt <= startsAt)
        expect("POST", "/api/ships/" + shipId + "/maintenance-blocks", sm, Map.of(
                "scopeType", "CABIN", "shipCabinId", dlx1Id.toString(),
                "startsAt", "2028-04-12T00:00:00Z", "endsAt", "2028-04-12T00:00:00Z", "reason", "Bad"), 400);

        // Schedule CABIN maintenance on 1 Deluxe overlapping [Apr 10, Apr 13) -> 65 during window, 68 outside!
        expect("POST", "/api/ships/" + shipId + "/maintenance-blocks", sm, Map.of(
                "scopeType", "CABIN", "shipCabinId", dlx1Id.toString(),
                "startsAt", "2028-04-11T00:00:00Z", "endsAt", "2028-04-12T00:00:00Z", "reason", "Plumbing"), 201);
        JsonNode av3 = expect("GET", "/api/ships/" + shipId + "/availability?" + q1, cm, null, 200);
        assertThat(av3.path("availableCabinCapacity").asInt()).isEqualTo(65);
        assertThat(av3.path("feasibleGuestUpperBound").asInt()).isEqualTo(65);

        String qOutside = "departureAt=2028-05-10T00:00:00Z&returnAt=2028-05-13T00:00:00Z";
        JsonNode avOutside = expect("GET", "/api/ships/" + shipId + "/availability?" + qOutside, cm, null, 200);
        assertThat(avOutside.path("availableCabinCapacity").asInt()).isEqualTo(68);

        // Schedule SHIP maintenance overlapping [Apr 10, Apr 13) -> unavailable!
        JsonNode shipMaint = expect("POST", "/api/ships/" + shipId + "/maintenance-blocks", sm, Map.of(
                "scopeType", "SHIP",
                "startsAt", "2028-04-10T12:00:00Z", "endsAt", "2028-04-11T12:00:00Z", "reason", "Hull check"), 201);
        JsonNode av4 = expect("GET", "/api/ships/" + shipId + "/availability?" + q1, cm, null, 200);
        assertThat(av4.path("available").asBoolean()).isFalse();
        assertThat(av4.path("feasibleGuestUpperBound").asInt()).isEqualTo(0);
        assertThat(av4.path("unavailabilityReasons").toString()).contains("SHIP_MAINTENANCE_OVERLAP");

        // List availability endpoint returns ship with reasons
        JsonNode listAv = expect("GET", "/api/ships/availability?" + q1, cm, null, 200);
        assertThat(listAv.toString()).contains(code);

        // Area detail returns geometry, modelCapacity, exclusiveOccupancy
        JsonNode areas = expect("GET", "/api/ships/" + shipId + "/areas", sm, null, 200).path("items");
        UUID areaId = UUID.fromString(areas.get(0).path("id").asText());
        long areaRev = areas.get(0).path("revision").asLong();
        JsonNode areaDetail = expect("GET", "/api/ships/" + shipId + "/areas/" + areaId, sm, null, 200);
        assertThat(areaDetail.path("geometry").path("worldMatrix").size()).isEqualTo(16);
        assertThat(areaDetail.path("capacitySpecified").asBoolean()).isTrue();
        expect("PATCH", "/api/ships/" + shipId + "/areas/" + areaId, sm, Map.of(
                "operatingCapacity", 35, "status", "ACTIVE", "revision", areaRev, "exclusiveOccupancy", true), 200);
        assertThat(expect("GET", "/api/ships/" + shipId + "/areas/" + areaId, asm, null, 200)
                .path("exclusiveOccupancy").asBoolean()).isTrue();

        // Create DRAFT cruise on [May 10, May 13) with 40 pax, then mark it APPROVED directly via SQL fixture to verify committed guards
        var tplMay = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        JsonNode cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "C3CR-" + suf()), Map.entry("title", "May Voyage"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplMay.templateId().toString()), Map.entry("templateVersionId", tplMay.templateVersionId().toString()),
                Map.entry("departureAt", "2028-05-10T00:00:00Z"), Map.entry("returnAt", "2028-05-13T00:00:00Z"),
                Map.entry("saleOpenAt", "2028-04-01T00:00:00Z"), Map.entry("saleCloseAt", "2028-05-09T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 40)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());

        // While cruise is DRAFT, updating cabin status returns affectedDraftCruiseIds
        long dlxRev = jdbc.queryForObject("SELECT revision FROM casms_core.ship_cabin WHERE id = ?", Long.class, dlx1Id);
        JsonNode draftImp = expect("PATCH", "/api/ships/" + shipId + "/cabins/" + dlx1Id, sm, Map.of(
                "status", "MAINTENANCE", "revision", dlxRev), 200);
        assertThat(draftImp.path("affectedDraftCruiseIds").toString()).contains(cruiseId.toString());
        // Restore to ACTIVE before approving
        expect("PATCH", "/api/ships/" + shipId + "/cabins/" + dlx1Id, sm, Map.of(
                "status", "ACTIVE", "revision", draftImp.path("revision").asLong()), 200);

        // Transition cruise to APPROVED
        jdbc.update("UPDATE casms_core.cruise SET status = 'APPROVED', submitted_by = ?, approved_by = ?, approved_at = now() WHERE id = ?",
                cm.id(), ops.id(), cruiseId);

        // 1) Maintenance overlapping APPROVED cruise is blocked with 409 + affected cruise blocker
        JsonNode conflict = expect("POST", "/api/ships/" + shipId + "/maintenance-blocks", sm, Map.of(
                "scopeType", "SHIP",
                "startsAt", "2028-05-11T00:00:00Z", "endsAt", "2028-05-12T00:00:00Z", "reason", "Conflict"), 409);
        assertThat(conflict.toString()).contains(cruiseId.toString());

        // 2) Inactivating a cabin committed in APPROVED cruise is blocked with 409
        long dlxRev2 = jdbc.queryForObject("SELECT revision FROM casms_core.ship_cabin WHERE id = ?", Long.class, dlx1Id);
        expect("PATCH", "/api/ships/" + shipId + "/cabins/" + dlx1Id, sm, Map.of(
                "status", "INACTIVE", "revision", dlxRev2), 409);

        // 3) Reducing ship operating_capacity below APPROVED cruise max_passengers (40) is blocked with 409
        long shipRev = jdbc.queryForObject("SELECT revision FROM casms_core.ship WHERE id = ?", Long.class, shipId);
        expect("PATCH", "/api/ships/" + shipId, sm, Map.of(
                "name", "Capacity QA Ship", "operatingCapacity", 30, "status", "ACTIVE", "revision", shipRev), 409);

        // Clean up ship maintenance block so dashboard check is clean too
        expect("POST", "/api/ships/" + shipId + "/maintenance-blocks/" + shipMaint.path("id").asText() + "/cancel", sm, null, 200);
    }

    @Test
    void posLifecycleRbacScopingAndDashboardConsistency() {
        var admin = actor("c3_adm4_" + suf(), HumanRole.ADMIN);
        var ops = actor("c3_ops4_" + suf(), HumanRole.OPERATIONS_MANAGER);
        var sm1 = actor("c3_sm4a_" + suf(), HumanRole.SHIP_MANAGER);
        var sm2 = actor("c3_sm4b_" + suf(), HumanRole.SHIP_MANAGER);
        var cm = actor("c3_cm4_" + suf(), HumanRole.CRUISE_MANAGER);
        var asm = actor("c3_asm4_" + suf(), HumanRole.ACTIVITY_SERVICE_MANAGER);
        var staff = actor("c3_stf4_" + suf(), HumanRole.STAFF_MANAGER);
        var passenger = actor("c3_pax4_" + suf(), HumanRole.PASSENGER);

        UUID versionId = createTwoAreaModelVersion(admin, 100);
        String s1Code = "C3P1-" + suf();
        String s2Code = "C3P2-" + suf();
        UUID ship1 = UUID.fromString(expect("POST", "/api/ships", sm1, Map.of(
                "code", s1Code, "name", "POS Ship 1", "modelVersionId", versionId.toString(),
                "registrationNumber", s1Code, "registrationCountry", "VN", "operatingCapacity", 60), 201).path("id").asText());
        UUID ship2 = UUID.fromString(expect("POST", "/api/ships", sm2, Map.of(
                "code", s2Code, "name", "POS Ship 2", "modelVersionId", versionId.toString(),
                "registrationNumber", s2Code, "registrationCountry", "VN", "operatingCapacity", 60), 201).path("id").asText());

        // SM1/SM2 isolation; STAFF_MANAGER with no assigned cruise cannot read ship1 or ship2; PASSENGER forbidden
        expect("GET", "/api/ships/" + ship2, sm1, null, 403);
        expect("GET", "/api/ships/" + ship1, staff, null, 403);
        assertThat(expect("GET", "/api/ships", staff, null, 200).path("total").asLong()).isEqualTo(0);
        expect("GET", "/api/ships", passenger, null, 403);
        expect("GET", "/api/ships/" + ship1 + "/availability?departureAt=2028-06-01T00:00:00Z&returnAt=2028-06-03T00:00:00Z",
                passenger, null, 403);

        // Assign STAFF_MANAGER to a cruise on ship1 -> can read ship1 and its POS devices, still forbidden on ship2!
        var tplStaff = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        UUID cruise1 = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "C3ST-" + suf()), Map.entry("title", "Staff Scope Voyage"), Map.entry("shipId", ship1.toString()),
                Map.entry("templateId", tplStaff.templateId().toString()), Map.entry("templateVersionId", tplStaff.templateVersionId().toString()),
                Map.entry("departureAt", "2028-06-10T00:00:00Z"), Map.entry("returnAt", "2028-06-12T00:00:00Z"),
                Map.entry("saleOpenAt", "2028-05-01T00:00:00Z"), Map.entry("saleCloseAt", "2028-06-09T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201).path("id").asText());
        expect("PUT", "/api/cruises/" + cruise1 + "/manager", ops, Map.of(
                "managerUserId", staff.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);
        expect("GET", "/api/ships/" + ship1, staff, null, 200);
        expect("GET", "/api/ships/" + ship1 + "/pos-devices", staff, null, 200);
        expect("GET", "/api/ships/" + ship2, staff, null, 403);

        // POS lifecycle: register, place in Area A, set offering scope, move to Area B -> stale scope pruned, retire revokes credential
        JsonNode areas = expect("GET", "/api/ships/" + ship1 + "/areas", sm1, null, 200).path("items");
        UUID areaA = UUID.fromString(areas.get(0).path("id").asText());
        UUID areaB = UUID.fromString(areas.get(1).path("id").asText());

        // Create ship-included activity offering and place in Area A
        UUID offA = UUID.fromString(expect("POST", "/api/internal/ship-activities", asm, Map.of(
                "code", "C3OFF-" + suf(), "name", "Deck Lounge Activity",
                "kind", "ACTIVITY", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 30, "requiresReservation", false), 201)
                .path("id").asText());
        expect("POST", "/api/ships/" + ship1 + "/offering-placements", asm, Map.of(
                "offeringId", offA.toString(), "modelVersionId", versionId.toString(), "shipAreaId", areaA.toString()), 201);

        JsonNode dev = expect("POST", "/api/ships/" + ship1 + "/pos-devices", sm1, Map.of(
                "code", "POS-" + suf(), "serialNumber", "SN-" + suf(), "deviceType", "HANDHELD", "deviceModel", "X1"), 201);
        UUID devId = UUID.fromString(dev.path("id").asText());
        long devRev = dev.path("revision").asLong();

        // Place POS in Area A and issue credential + offering scope
        expect("POST", "/api/ships/" + ship1 + "/pos-devices/" + devId + "/placements", sm1, Map.of(
                "shipAreaId", areaA.toString(), "revision", devRev), 201);
        devRev = expect("GET", "/api/ships/" + ship1 + "/pos-devices/" + devId, sm1, null, 200).path("revision").asLong();
        expect("POST", "/api/ships/" + ship1 + "/pos-devices/" + devId + "/credentials", sm1, Map.of("ttlHours", 24), 201);
        expect("PUT", "/api/ships/" + ship1 + "/pos-devices/" + devId + "/offering-scope", asm,
                Map.of("offeringIds", List.of(offA.toString())), 200);

        // Move POS from Area A to Area B -> stale Area A offering scope automatically pruned!
        expect("POST", "/api/ships/" + ship1 + "/pos-devices/" + devId + "/placements", sm1, Map.of(
                "shipAreaId", areaB.toString(), "revision", devRev), 201);
        long remainingScopes = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ?", Long.class, devId);
        assertThat(remainingScopes).isZero();

        // Attempting to bind Area A offering while POS is in Area B is rejected (422)
        expect("PUT", "/api/ships/" + ship1 + "/pos-devices/" + devId + "/offering-scope", asm,
                Map.of("offeringIds", List.of(offA.toString())), 422);

        // Retiring POS revokes active device credentials & closes current placement
        devRev = expect("GET", "/api/ships/" + ship1 + "/pos-devices/" + devId, sm1, null, 200).path("revision").asLong();
        expect("PATCH", "/api/ships/" + ship1 + "/pos-devices/" + devId, sm1, Map.of(
                "status", "RETIRED", "revision", devRev), 200);
        long activeCreds = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_device_credential WHERE device_id = ? AND status = 'ACTIVE'",
                Long.class, devId);
        assertThat(activeCreds).isZero();

        // Dashboard consistency for SM1: scoped only to ship1, reflects retired POS, missing binary asset blocker, etc.
        JsonNode dash = expect("GET", "/api/dashboards/ship-manager", sm1, null, 200);
        assertThat(dash.path("managedShipCount").asInt()).isEqualTo(1);
        JsonNode item = dash.path("ships").get(0);
        assertThat(item.path("shipId").asText()).isEqualTo(ship1.toString());
        assertThat(item.path("operatingCapacity").asInt()).isEqualTo(60);
        assertThat(item.path("binaryAssetAvailable").asBoolean()).isFalse();
        assertThat(item.path("retiredPosCount").asInt()).isEqualTo(1);
        assertThat(item.path("activePosCount").asInt()).isZero();
        assertThat(item.path("activeAreas").asInt()).isEqualTo(2);
        assertThat(item.path("resourceBlockers").toString()).contains("BINARY_3D_ASSET_MISSING");
    }

    // --- Helpers ---

    private record Actor(UUID id, String token) {}

    private Actor actor(String username, HumanRole role) {
        String pw = "Pass1234!";
        UUID id = UUID.randomUUID();
        String hash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(pw);
        jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, status, role) VALUES (?, ?, ?, 'ACTIVE', ?)",
                id, username, hash, role.name());
        JsonNode login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", pw), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private UUID createJsonModelVersion(Actor admin, int capacity) {
        JsonNode model = expect("POST", "/api/ship-models", admin, Map.of(
                "code", "C3JM-" + suf(), "name", "Model " + suf(), "manifest", jsonOnlyManifest(capacity)), 201);
        return UUID.fromString(model.path("version").path("id").asText());
    }

    private UUID createTwoAreaModelVersion(Actor admin, int capacity) {
        Map<String, Object> manifest = Map.ofEntries(
                Map.entry("schemaVersion", 1),
                Map.entry("manufacturer", "Clean03 Yards"),
                Map.entry("lengthMeters", 120),
                Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000),
                Map.entry("capacity", capacity),
                Map.entry("coordinateSystem", "MODEL_LOCAL"),
                Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(
                        Map.of("code", "AREA-A", "deckCode", "D1", "name", "Area A", "areaType", "ACTIVITY_SPACE", "capacity", 40, "geometry", identityGeom()),
                        Map.of("code", "AREA-B", "deckCode", "D1", "name", "Area B", "areaType", "ACTIVITY_SPACE", "capacity", 40, "geometry", identityGeom()))),
                Map.entry("cabins", List.of())
        );
        JsonNode model = expect("POST", "/api/ship-models", admin, Map.of(
                "code", "C3M2-" + suf(), "name", "Two Area Model", "manifest", manifest), 201);
        return UUID.fromString(model.path("version").path("id").asText());
    }

    private Map<String, Object> jsonOnlyManifest(int capacity) {
        return Map.ofEntries(
                Map.entry("schemaVersion", 1),
                Map.entry("manufacturer", "Clean03 Yards"),
                Map.entry("lengthMeters", 120),
                Map.entry("beamMeters", 24),
                Map.entry("grossTonnage", 15000),
                Map.entry("capacity", capacity),
                Map.entry("coordinateSystem", "MODEL_LOCAL"),
                Map.entry("coordinateUnit", "METER"),
                Map.entry("modelUnitsPerMeter", 1),
                Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
                Map.entry("areas", List.of(Map.of("code", "AREA-MAIN", "deckCode", "D1", "name", "Main Service",
                        "areaType", "SERVICE", "capacity", 40, "geometry", identityGeom()))),
                Map.entry("cabins", List.of())
        );
    }

    private Map<String, Object> identityGeom() {
        return Map.of(
                "worldMatrix", List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1),
                "boundsMin", List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                "boundsMax", List.of(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
    }

    private ResponseEntity<String> uploadBundle(String path, Actor actor, String code, String name, byte[] zipBytes) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(actor.token());
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("code", code);
        body.add("name", name);
        body.add("file", new ByteArrayResource(zipBytes) {
            @Override public String getFilename() { return "bundle.zip"; }
        });
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private byte[] buildZip(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (var e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private byte[] buildMinimalGlb(List<String> nodeNames) throws Exception {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Integer> roots = new ArrayList<>();
        for (int i = 0; i < nodeNames.size(); i++) {
            nodes.add(Map.of("name", nodeNames.get(i)));
            roots.add(i);
        }
        byte[] rawJson = json.writeValueAsBytes(Map.of(
                "asset", Map.of("version", "2.0"),
                "scene", 0,
                "scenes", List.of(Map.of("nodes", roots)),
                "nodes", nodes));
        int pad = (4 - (rawJson.length % 4)) % 4;
        byte[] jsonChunk = new byte[rawJson.length + pad];
        System.arraycopy(rawJson, 0, jsonChunk, 0, rawJson.length);
        for (int i = rawJson.length; i < jsonChunk.length; i++) jsonChunk[i] = 0x20;
        int total = 12 + 8 + jsonChunk.length;
        ByteBuffer buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0x46546C67); // glTF
        buf.putInt(2);
        buf.putInt(total);
        buf.putInt(jsonChunk.length);
        buf.putInt(0x4E4F534A); // JSON
        buf.put(jsonChunk);
        return buf.array();
    }

    private String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) {
        try {
            HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("Content-Type", "application/json");
            if (actor != null) req.header("Authorization", "Bearer " + actor.token());
            HttpRequest.BodyPublisher pub = body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
            P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        req.method(method, pub);
            HttpResponse<String> res = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode())
                    .as("%s %s -> %s", method, path, res.body())
                    .isEqualTo(expectedStatus);
            if (res.body() == null || res.body().isBlank()) return json.createObjectNode();
            return json.readTree(res.body());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private String suf() {
        return UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }
}
