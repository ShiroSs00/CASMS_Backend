package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * FLEET-STANDARD-01 (FS-01, FS-02, FS-03, FS-04):
 * - Imports BHAYA_SOUL (4/7/20) and CAPELLA_CRUISE (6/11/29) via real GLB 2.0 ZIP bundles.
 * - Creates 12 canonical cabin types & approves all 49 model cabin profiles.
 * - Verifies auto-materialization of 20/29 physical cabins + 7/11 areas on ship provisioning.
 * - Verifies model-scoped cabin type filtering and manual cabin guards (MODEL_CABIN_REQUIRED,
 *   CABIN_TYPE_MODEL_MISMATCH, MODEL_CABIN_ALREADY_BOUND, CABIN_PROFILE_UNAPPROVED).
 * - Verifies versioned ship_model_binding cutover dry-run/apply, COMMITTED_CRUISE_BLOCKER,
 *   direct SQL immutability guard, zero double-counting, historical voyage/cabin preservation,
 *   and legacy model retirement.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresFleetStandard01Test {
    private static final String PASSWORD = "StrongPass!2027-FS01";
    private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    @Test
    void fs01_fs02_fs03_endToEndStandardModelsCabinAutoMaterializationAndVersionedCutover() throws Exception {
        String tag = uniqueTag();
        Actor admin = seedUser(HumanRole.ADMIN, List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION", "SHIP_DECOMMISSION"));
        Actor ops = seedUser(HumanRole.OPERATIONS_MANAGER, List.of("SHIP_MANAGER_REASSIGN"));
        Actor cm = seedUser(HumanRole.CRUISE_MANAGER, List.of());
        Actor shipMgr = seedUser(HumanRole.SHIP_MANAGER, List.of("SHIP_PROVISION", "SHIP_MANAGER_ASSIGN"));

        // 1. FS-01: Import BHAYA_SOUL (4/7/20) and CAPELLA_CRUISE (6/11/29) via multipart /api/ship-models/import-bundle
        byte[] bhayaZip = buildStandardBundleZip(40, bhayaDecks(), bhayaAreas(), bhayaCabins());
        byte[] capellaZip = buildStandardBundleZip(72, capellaDecks(), capellaAreas(), capellaCabins());

        String bhayaCode = "BHAYA_" + tag;
        String capellaCode = "CAPELLA_" + tag;
        JsonNode bhayaModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", bhayaCode, "Bhaya Soul Standard", bhayaZip, 201);
        JsonNode capellaModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", capellaCode, "Capella Cruise Standard", capellaZip, 201);

        UUID bhayaModelId = UUID.fromString(bhayaModel.path("id").asText());
        UUID bhayaMvId = UUID.fromString(bhayaModel.path("version").path("id").asText());
        UUID capellaModelId = UUID.fromString(capellaModel.path("id").asText());
        UUID capellaMvId = UUID.fromString(capellaModel.path("version").path("id").asText());

        // Verify binary GLB asset download + ETag
        var assetResp = sendRaw("GET", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/asset", admin.jwt(), null);
        assertThat(assetResp.statusCode()).isEqualTo(200);
        assertThat(assetResp.headers().firstValue("ETag")).isPresent();

        // 2. FS-02: Create 12 standardized cabin types + 1 legacy cabin type
        Map<String, UUID> typeIds = new LinkedHashMap<>();
        for (String[] ct : standardCabinTypes()) {
            String uniqueCode = ct[0] + "_" + tag;
            var res = expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                    "code", uniqueCode, "name", ct[1], "minOccupancy", 1, "maxOccupancy", 2), 201);
            typeIds.put(ct[0], UUID.fromString(res.path("id").asText()));
        }
        UUID legacyTypeId = UUID.fromString(expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                "code", "LEG_DELUXE_" + tag, "name", "Legacy Deluxe", "minOccupancy", 1, "maxOccupancy", 2), 201)
                .path("id").asText());

        // 2a. FS-R03: STANDARD_DRAFT with 0 profiles is blocked (409 MODEL_NOT_STANDARD_ELIGIBLE),
        // and cannot be promoted to STANDARD_APPROVED until all profiles are APPROVED
        expect("POST", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_DRAFT"), 200);
        var draftBlockErr = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "BS_DRAFT_" + tag, "name", "Draft Model Test", "modelVersionId", bhayaMvId.toString(),
                "registrationNumber", "VN-DRF-" + tag, "registrationCountry", "VN", "operatingCapacity", 40), 409);
        assertThat(draftBlockErr.path("code").asText()).isEqualTo("MODEL_NOT_STANDARD_ELIGIBLE");

        // Unapproved cabin profiles block promoting to STANDARD_APPROVED (409 CABIN_PROFILE_UNAPPROVED)
        List<Map<String, Object>> bhayaPendingProfiles = buildProfileItems(bhayaCabins(), typeIds, "PENDING_APPROVAL");
        expect("PUT", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", bhayaPendingProfiles), 200);
        // FS-R05: PENDING_APPROVAL profiles MUST NOT leak cabin types into GET /api/cabin-types?modelVersionId=
        var pendingScopedTypes = expect("GET", "/api/cabin-types?modelVersionId=" + bhayaMvId + "&activeOnly=true",
                shipMgr.jwt(), null, 200);
        assertThat(pendingScopedTypes.size()).isZero();
        var unapprovedPromoteErr = expect("POST", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 409);
        assertThat(unapprovedPromoteErr.path("code").asText()).isEqualTo("CABIN_PROFILE_UNAPPROVED");

        // 2b. Approve all 20 Bhaya & 29 Capella profiles (49 total) and promote both to STANDARD_APPROVED
        var bhayaApproved = expect("PUT", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfileItems(bhayaCabins(), typeIds, "APPROVED")), 200);
        assertThat(bhayaApproved.size()).isEqualTo(20);
        expect("POST", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);

        var capellaApproved = expect("PUT", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfileItems(capellaCabins(), typeIds, "APPROVED")), 200);
        assertThat(capellaApproved.size()).isEqualTo(29);
        expect("POST", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);

        // 2c. Scoped GET /api/cabin-types?modelVersionId=...&activeOnly=true returns ONLY 4 Bhaya / 8 Capella types (excludes legacy!)
        var bhayaScopedTypes = expect("GET", "/api/cabin-types?modelVersionId=" + bhayaMvId + "&activeOnly=true", shipMgr.jwt(), null, 200);
        assertThat(bhayaScopedTypes.size()).isEqualTo(4);
        assertThat(bhayaScopedTypes.toString()).doesNotContain("LEG_DELUXE_" + tag, "CP_OAS_" + tag);
        var capellaScopedTypes = expect("GET", "/api/cabin-types?modelVersionId=" + capellaMvId + "&activeOnly=true", shipMgr.jwt(), null, 200);
        assertThat(capellaScopedTypes.size()).isEqualTo(8);
        assertThat(capellaScopedTypes.toString()).doesNotContain("LEG_DELUXE_" + tag, "BS_SIG_" + tag);

        // 2d. Provision 1 Bhaya ship -> auto-materializes 20 cabins + 7 areas in 1 TX
        var bhayaShip = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "BS_STD_" + tag, "name", "OceVie Bhaya Standard", "modelVersionId", bhayaMvId.toString(),
                "registrationNumber", "VN-BS-" + tag, "registrationCountry", "VN", "operatingCapacity", 40), 201);
        UUID bhayaShipId = UUID.fromString(bhayaShip.path("id").asText());
        assertThat(expect("GET", "/api/ships/" + bhayaShipId + "/cabins", shipMgr.jwt(), null, 200).size()).isEqualTo(20);
        assertThat(expect("GET", "/api/ships/" + bhayaShipId + "/areas", shipMgr.jwt(), null, 200).path("total").asInt()).isEqualTo(7);

        // 2e. Provision 1 Capella ship -> over approved occupancy (59 > 29*2=58) rejected 409; 58 succeeds -> 29 cabins + 11 areas!
        var overCapErr = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "CP_OVER_" + tag, "name", "Capella Over Cap", "modelVersionId", capellaMvId.toString(),
                "registrationNumber", "VN-CPO-" + tag, "registrationCountry", "VN", "operatingCapacity", 59), 409);
        assertThat(overCapErr.path("code").asText()).isEqualTo("CAPACITY_EXCEEDS_STANDARD_MODEL");

        var capellaShip = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "CP_STD_" + tag, "name", "OceVie Capella Standard", "modelVersionId", capellaMvId.toString(),
                "registrationNumber", "VN-CP-" + tag, "registrationCountry", "VN", "operatingCapacity", 58), 201);
        UUID capellaShipId = UUID.fromString(capellaShip.path("id").asText());
        assertThat(expect("GET", "/api/ships/" + capellaShipId + "/cabins", shipMgr.jwt(), null, 200).size()).isEqualTo(29);
        assertThat(expect("GET", "/api/ships/" + capellaShipId + "/areas", shipMgr.jwt(), null, 200).path("total").asInt()).isEqualTo(11);

        // 2f. Manual cabin guards on standardized ship: null modelCabinCode -> 422, legacy type -> 422, duplicate bound -> 409
        var nullMcErr = expect("POST", "/api/ships/" + bhayaShipId + "/cabins", shipMgr.jwt(), Map.of(
                "deckCode", "D01_MAIN", "cabinTypeId", typeIds.get("BS_SIG").toString(), "code", "FAKE-99"), 422);
        assertThat(nullMcErr.path("code").asText()).isEqualTo("MODEL_CABIN_REQUIRED");

        var mismatchTypeErr = expect("POST", "/api/ships/" + bhayaShipId + "/cabins", shipMgr.jwt(), Map.of(
                "deckCode", "D01_MAIN", "cabinTypeId", legacyTypeId.toString(), "code", "FAKE-98",
                "modelCabinCode", "BHAYA_SOUL_CABIN_D01_SIG_01"), 422);
        assertThat(mismatchTypeErr.path("code").asText()).isEqualTo("CABIN_TYPE_MODEL_MISMATCH");

        var dupBindErr = expect("POST", "/api/ships/" + bhayaShipId + "/cabins", shipMgr.jwt(), Map.of(
                "deckCode", "D01_MAIN", "cabinTypeId", typeIds.get("BS_SIG").toString(), "code", "FAKE-97",
                "modelCabinCode", "BHAYA_SOUL_CABIN_D01_SIG_01"), 409);
        assertThat(dupBindErr.path("code").asText()).isEqualTo("MODEL_CABIN_ALREADY_BOUND");

        // 3. FS-03: Versioned Model Cutover for Legacy Ship (preserving ship UUID, manager & historical voyage!)
        byte[] legacyZip = buildStandardBundleZip(30,
                List.<String[]>of(new String[]{"D01_OLD", "Old Deck"}),
                List.<String[]>of(new String[]{"OLD_DINING", "D01_OLD", "Old Dining", "SERVICE"}),
                List.<String[]>of(new String[]{"OLD_CABIN_01", "D01_OLD", "OLD-01", "LEG"}));
        JsonNode legacyModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", "LEG_MOD_" + tag, "Legacy Model", legacyZip, 201);
        UUID legacyModelId = UUID.fromString(legacyModel.path("id").asText());
        UUID legacyMvId = UUID.fromString(legacyModel.path("version").path("id").asText());

        var legacyShip = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "OCV_LEG_" + tag, "name", "Legacy Ship One", "modelVersionId", legacyMvId.toString(),
                "registrationNumber", "VN-LEG-" + tag, "registrationCountry", "VN", "operatingCapacity", 24), 201);
        UUID legacyShipId = UUID.fromString(legacyShip.path("id").asText());
        expect("POST", "/api/ships/" + legacyShipId + "/cabins", shipMgr.jwt(), Map.of(
                "deckCode", "D01_OLD", "cabinTypeId", legacyTypeId.toString(), "code", "OLD-01",
                "modelCabinCode", "OLD_CABIN_01"), 201);

        // 3a. Direct SQL UPDATE of ship.model_version_id MUST fail closed (guard_ship immutability preserved!)
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.ship SET model_version_id = ? WHERE id = ?", bhayaMvId, legacyShipId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Ship identity and model binding are immutable");

        // 3b. Seed 1 COMPLETED historical cruise + 1 APPROVED committed cruise on legacyShip
        UUID completedCruiseId = UUID.randomUUID();
        UUID approvedCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, status,
                    departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, created_by, updated_by)
                VALUES
                    (?, ?, 'Historical Completed Voyage', ?, ?, 'COMPLETED',
                     now() - interval '30 days', now() - interval '28 days',
                     now() - interval '60 days', now() - interval '31 days',
                     'VN', 24, ?, ?),
                    (?, ?, 'Committed Approved Voyage', ?, ?, 'APPROVED',
                     now() + interval '10 days', now() + interval '12 days',
                     now() - interval '5 days', now() + interval '9 days',
                     'VN', 24, ?, ?)
                """, completedCruiseId, "CR-HIST-" + tag, legacyShipId, legacyMvId, cm.id(), cm.id(),
                approvedCruiseId, "CR-COMM-" + tag, legacyShipId, legacyMvId, cm.id(), cm.id());

        // Dry-run while APPROVED cruise exists -> eligible=false, COMMITTED_CRUISE_BLOCKER!
        var blockedDryRun = expect("POST", "/api/ships/" + legacyShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 24), 200);
        assertThat(blockedDryRun.path("eligible").asBoolean()).isFalse();
        assertThat(blockedDryRun.path("blockers").toString()).contains("COMMITTED_CRUISE_BLOCKER");

        // Apply while blocked -> 409!
        expect("POST", "/api/ships/" + legacyShipId + "/model-cutover/apply", ops.jwt(), Map.of(
                "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 24,
                "revision", blockedDryRun.path("shipRevision").asLong(),
                "planHash", blockedDryRun.path("planHash").asText(),
                "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "Should be blocked"), 409);

        // Complete the committed cruise -> dry-run now eligible=true!
        jdbc.update("UPDATE casms_core.cruise SET status = 'COMPLETED' WHERE id = ?", approvedCruiseId);
        var okDryRun = expect("POST", "/api/ships/" + legacyShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 24), 200);
        assertThat(okDryRun.path("eligible").asBoolean()).isTrue();
        assertThat(okDryRun.path("blockers").size()).isZero();

        // Apply cutover -> 200!
        var applied = expect("POST", "/api/ships/" + legacyShipId + "/model-cutover/apply", ops.jwt(), Map.of(
                "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 24,
                "revision", okDryRun.path("shipRevision").asLong(),
                "planHash", okDryRun.path("planHash").asText(),
                "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "Standardize to BHAYA_SOUL"), 200);
        assertThat(applied.path("previousModelVersionId").asText()).isEqualTo(legacyMvId.toString());
        assertThat(applied.path("currentModelVersionId").asText()).isEqualTo(bhayaMvId.toString());
        assertThat(applied.path("retiredCabins").asInt()).isEqualTo(1);
        assertThat(applied.path("retiredAreas").asInt()).isEqualTo(1);
        assertThat(applied.path("materializedCabins").asInt()).isEqualTo(20);
        assertThat(applied.path("materializedAreas").asInt()).isEqualTo(7);

        // Verify ship UUID & manager preserved, binding history = 2 (CURRENT + HISTORICAL), zero double-counting!
        var bindings = expect("GET", "/api/ships/" + legacyShipId + "/model-bindings", ops.jwt(), null, 200);
        assertThat(bindings.size()).isEqualTo(2);
        assertThat(bindings.toString()).contains("CURRENT", "HISTORICAL");

        assertThat(expect("GET", "/api/ships/" + legacyShipId + "/cabins", shipMgr.jwt(), null, 200).size()).isEqualTo(20);
        assertThat(expect("GET", "/api/ships/" + legacyShipId + "/cabins?includeHistorical=true", shipMgr.jwt(), null, 200).size()).isEqualTo(21);
        assertThat(expect("GET", "/api/ships/" + legacyShipId + "/areas", shipMgr.jwt(), null, 200).path("total").asInt()).isEqualTo(7);
        assertThat(expect("GET", "/api/ships/" + legacyShipId + "/model-binding", shipMgr.jwt(), null, 200)
                .path("cabins").size()).isEqualTo(20);

        // Availability counts ONLY the 20 new cabins (zero double-counting!)
        Instant dep = Instant.parse("2028-06-01T05:00:00Z");
        Instant ret = Instant.parse("2028-06-03T05:00:00Z");
        var avail = expect("GET", "/api/ships/" + legacyShipId + "/availability?departureAt=" + dep + "&returnAt=" + ret,
                ops.jwt(), null, 200);
        assertThat(avail.path("available").asBoolean()).isTrue();
        assertThat(avail.path("availableCabinCapacity").asInt()).isEqualTo(40);
        assertThat(avail.path("feasibleGuestUpperBound").asInt()).isEqualTo(24);
        assertThat(avail.path("areaSummary").path("totalAreas").asInt()).isEqualTo(7);

        // Historical completed cruise STILL pinned to legacyMvId & legacy model can now be RETIRED!
        assertThat(jdbc.queryForObject("SELECT model_version_id FROM casms_core.cruise WHERE id = ?",
                UUID.class, completedCruiseId)).isEqualTo(legacyMvId);
        var retired = expect("POST", "/api/ship-models/" + legacyModelId + "/retire", admin.jwt(), null, 200);
        assertThat(retired.path("status").asText()).isEqualTo("RETIRED");
    }

    @Test
    void fsR02_fsR04_fsR05_fsR06_fsR07_businessIntegrityAndDbGuardHardening() throws Exception {
        String tag = uniqueTag();
        Actor admin = seedUser(HumanRole.ADMIN, List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION", "SHIP_DECOMMISSION"));
        Actor ops = seedUser(HumanRole.OPERATIONS_MANAGER, List.of("SHIP_MANAGER_REASSIGN"));
        Actor cm = seedUser(HumanRole.CRUISE_MANAGER, List.of());
        Actor shipMgr = seedUser(HumanRole.SHIP_MANAGER, List.of("SHIP_PROVISION", "SHIP_MANAGER_ASSIGN"));

        // 1. Setup 2-cabin standard model + 1-cabin legacy model
        byte[] stdZip = buildStandardBundleZip(10,
                List.<String[]>of(new String[]{"D01_STD", "Main Deck"}),
                List.<String[]>of(new String[]{"STD_AREA_01", "D01_STD", "Lounge", "SERVICE"}),
                List.<String[]>of(
                        new String[]{"STD_CABIN_01", "D01_STD", "S-101", "T1"},
                        new String[]{"STD_CABIN_02", "D01_STD", "S-102", "T1"}));
        byte[] legZip = buildStandardBundleZip(10,
                List.<String[]>of(new String[]{"D01_LEG", "Legacy Deck"}),
                List.<String[]>of(new String[]{"LEG_AREA_01", "D01_LEG", "Legacy Lounge", "SERVICE"}),
                List.<String[]>of(new String[]{"LEG_CABIN_01", "D01_LEG", "L-101", "T1"}));

        JsonNode stdModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", "STD_H_" + tag, "Hardening Standard", stdZip, 201);
        UUID stdModelId = UUID.fromString(stdModel.path("id").asText());
        UUID stdMvId = UUID.fromString(stdModel.path("version").path("id").asText());

        JsonNode legModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", "LEG_H_" + tag, "Hardening Legacy", legZip, 201);
        UUID legModelId = UUID.fromString(legModel.path("id").asText());
        UUID legMvId = UUID.fromString(legModel.path("version").path("id").asText());

        UUID typeA = UUID.fromString(expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                "code", "TA_" + tag, "name", "Type A", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        UUID typeB = UUID.fromString(expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                "code", "TB_" + tag, "name", "Type B", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());

        // 2. FS-R04: APPROVED profile MUST have non-null occupancy matching cabin_type
        Map<String, Object> nullOccProfile = new LinkedHashMap<>();
        nullOccProfile.put("deckCode", "D01_STD");
        nullOccProfile.put("modelCabinCode", "STD_CABIN_01");
        nullOccProfile.put("defaultCabinTypeId", typeA.toString());
        nullOccProfile.put("displayRoomLabel", "S-101");
        nullOccProfile.put("physicalBays", 1);
        nullOccProfile.put("approvalStatus", "APPROVED");
        nullOccProfile.put("provenance", "TEST_NULL_OCC");
        var nullOccErr = expect("PUT", "/api/ship-models/" + stdModelId + "/versions/" + stdMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", List.of(nullOccProfile)), 422);
        assertThat(nullOccErr.path("code").asText()).isEqualTo("OCCUPANCY_REQUIRED_FOR_APPROVAL");

        Map<String, Object> mismatchOccProfile = new LinkedHashMap<>(nullOccProfile);
        mismatchOccProfile.put("approvedMinOccupancy", 1);
        mismatchOccProfile.put("approvedMaxOccupancy", 4); // Type A is max 2!
        var mismatchOccErr = expect("PUT", "/api/ship-models/" + stdModelId + "/versions/" + stdMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", List.of(mismatchOccProfile)), 422);
        assertThat(mismatchOccErr.path("code").asText()).isEqualTo("OCCUPANCY_MISMATCH_WITH_CABIN_TYPE");

        // 3. FS-R05: Per-cabin-profile compatibility isolation (STD_CABIN_01 allows [typeB], STD_CABIN_02 allows [])
        Map<String, Object> p1 = new LinkedHashMap<>();
        p1.put("deckCode", "D01_STD");
        p1.put("modelCabinCode", "STD_CABIN_01");
        p1.put("defaultCabinTypeId", typeA.toString());
        p1.put("displayRoomLabel", "S-101");
        p1.put("physicalBays", 1);
        p1.put("approvedMinOccupancy", 1);
        p1.put("approvedMaxOccupancy", 2);
        p1.put("approvalStatus", "APPROVED");
        p1.put("provenance", "TEST_APPROVED");
        p1.put("allowedCabinTypeIds", List.of(typeB.toString()));

        Map<String, Object> p2 = new LinkedHashMap<>(p1);
        p2.put("modelCabinCode", "STD_CABIN_02");
        p2.put("displayRoomLabel", "S-102");
        p2.put("allowedCabinTypeIds", List.of());

        expect("PUT", "/api/ship-models/" + stdModelId + "/versions/" + stdMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", List.of(p1, p2)), 200);
        expect("POST", "/api/ship-models/" + stdModelId + "/versions/" + stdMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);

        var stdShip = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "STD_S_" + tag, "name", "Standard Ship", "modelVersionId", stdMvId.toString(),
                "registrationNumber", "VN-STDH-" + tag, "registrationCountry", "VN", "operatingCapacity", 4), 201);
        UUID stdShipId = UUID.fromString(stdShip.path("id").asText());

        // Attempting to assign typeB to STD_CABIN_02 MUST fail with 422 CABIN_TYPE_MODEL_MISMATCH even though STD_CABIN_01 allows typeB!
        var perCabinIsolationErr = expect("POST", "/api/ships/" + stdShipId + "/cabins", shipMgr.jwt(), Map.of(
                "deckCode", "D01_STD", "cabinTypeId", typeB.toString(), "code", "S-102-ALT",
                "modelCabinCode", "STD_CABIN_02"), 422);
        assertThat(perCabinIsolationErr.path("code").asText()).isEqualTo("CABIN_TYPE_MODEL_MISMATCH");

        // 4. FS-R03: LEGACY_RESTRICTED blocks new ship provisioning
        var legShip = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "LEG_S_" + tag, "name", "Legacy Ship H", "modelVersionId", legMvId.toString(),
                "registrationNumber", "VN-LEGH-" + tag, "registrationCountry", "VN", "operatingCapacity", 4), 201);
        UUID legShipId = UUID.fromString(legShip.path("id").asText());
        var legCabin = expect("POST", "/api/ships/" + legShipId + "/cabins", shipMgr.jwt(), Map.of(
                "deckCode", "D01_LEG", "cabinTypeId", typeA.toString(), "code", "L-101",
                "modelCabinCode", "LEG_CABIN_01"), 201);
        UUID legCabinId = UUID.fromString(legCabin.path("id").asText());

        expect("POST", "/api/ship-models/" + legModelId + "/versions/" + legMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "LEGACY_RESTRICTED"), 200);
        var restrictedErr = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "LEG_BLK_" + tag, "name", "Restricted Ship", "modelVersionId", legMvId.toString(),
                "registrationNumber", "VN-LEGB-" + tag, "registrationCountry", "VN", "operatingCapacity", 4), 409);
        assertThat(restrictedErr.path("code").asText()).isEqualTo("MODEL_NOT_STANDARD_ELIGIBLE");

        // 5. FS-R02: Runtime DB guards (direct ship_model_binding DML denied, forged GUC denied, unauthorized actor denied)
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.ship_model_binding SET binding_state = 'HISTORICAL' WHERE ship_id = ?", legShipId))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO casms_core.ship_model_binding(ship_id, model_version_id, binding_state, created_by, updated_by)
                VALUES (?, ?, 'HISTORICAL', ?, ?)
                """, legShipId, stdMvId, ops.id(), ops.id()))
                .isInstanceOf(DataAccessException.class);

        TransactionTemplate tx = new TransactionTemplate(txManager);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            jdbc.execute("SELECT set_config('casms.authorized_ship_model_cutover', 'true', true)");
            jdbc.update("UPDATE casms_core.ship SET model_version_id = ? WHERE id = ?", stdMvId, legShipId);
        })).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Ship identity and model binding are immutable");

        long currentShipRev = jdbc.queryForObject("SELECT revision FROM casms_core.ship WHERE id = ?", Long.class, legShipId);
        assertThatThrownBy(() -> jdbc.queryForList(
                "SELECT * FROM casms_core.execute_authorized_ship_model_cutover(?, ?, ?, ?, ?, ?)",
                legShipId, stdMvId, 4, currentShipRev, shipMgr.id(), "Unauthorized actor attempt"))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("CUTOVER_UNAUTHORIZED_ACTOR");

        // 6. FS-R07: POS placement, offline sync state, open settlement blockers & stale planHash
        UUID legAreaId = jdbc.queryForObject(
                "SELECT id FROM casms_core.ship_area WHERE ship_id = ? LIMIT 1", UUID.class, legShipId);
        var posDevice = expect("POST", "/api/ships/" + legShipId + "/pos-devices", shipMgr.jwt(), Map.of(
                "code", "POS_" + tag, "serialNumber", "SN-" + tag, "deviceType", "BAR_POS",
                "deviceModel", "Sunmi-T2"), 201);
        UUID posDeviceId = UUID.fromString(posDevice.path("id").asText());
        expect("POST", "/api/ships/" + legShipId + "/pos-devices/" + posDeviceId + "/placements", shipMgr.jwt(), Map.of(
                "shipAreaId", legAreaId.toString(), "revision", posDevice.path("revision").asLong()), 201);
        var posBlocked = expect("POST", "/api/ships/" + legShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                "targetModelVersionId", stdMvId.toString(), "targetOperatingCapacity", 4), 200);
        assertThat(posBlocked.path("eligible").asBoolean()).isFalse();
        assertThat(posBlocked.path("blockers").toString()).contains("ACTIVE_POS_PLACEMENT_BLOCKER");

        // Release POS placement via DDL helper (simulating device retirement/release before cutover)
        JdbcTemplate ddlJdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddlJdbc.update("UPDATE casms_core.pos_placement SET released_at = now() + interval '1 second', released_by = ? WHERE device_id = ?",
                shipMgr.id(), posDeviceId);

        // Seed completed cruise with unclosed sync state -> OFFLINE_SYNC_OR_SESSION_BLOCKER
        UUID histCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, status,
                    departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, created_by, updated_by)
                VALUES (?, ?, 'Completed With Open Sync', ?, ?, 'COMPLETED',
                    now() - interval '10 days', now() - interval '8 days',
                    now() - interval '20 days', now() - interval '11 days',
                    'VN', 4, ?, ?)
                """, histCruiseId, "CR-SYNC-" + tag, legShipId, legMvId, cm.id(), cm.id());
        ddlJdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status)
                VALUES (?, 'AWAITING_SYNC', 'FROZEN')
                """, histCruiseId);
        var syncBlocked = expect("POST", "/api/ships/" + legShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                "targetModelVersionId", stdMvId.toString(), "targetOperatingCapacity", 4), 200);
        assertThat(syncBlocked.path("eligible").asBoolean()).isFalse();
        assertThat(syncBlocked.path("blockers").toString()).contains("OFFLINE_SYNC_OR_SESSION_BLOCKER");
        ddlJdbc.update("UPDATE casms_core.cruise_sync_state SET sync_status = 'CLOSED', closed_at = now(), closed_by = ? WHERE cruise_id = ?",
                ops.id(), histCruiseId);

        // Stale planHash detection: capture dry-run, bump profile revision, then apply with old planHash -> 409 CUTOVER_PLAN_HASH_MISMATCH
        var freshDryRun = expect("POST", "/api/ships/" + legShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                "targetModelVersionId", stdMvId.toString(), "targetOperatingCapacity", 4), 200);
        assertThat(freshDryRun.path("eligible").asBoolean()).isTrue();
        String stalePlanHash = freshDryRun.path("planHash").asText();

        expect("PUT", "/api/ship-models/" + stdModelId + "/versions/" + stdMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", List.of(p1, p2)), 200);
        var staleErr = expect("POST", "/api/ships/" + legShipId + "/model-cutover/apply", ops.jwt(), Map.of(
                "targetModelVersionId", stdMvId.toString(), "targetOperatingCapacity", 4,
                "revision", freshDryRun.path("shipRevision").asLong(),
                "planHash", stalePlanHash,
                "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "Stale hash test"), 409);
        assertThat(staleErr.path("code").asText()).isEqualTo("CUTOVER_PLAN_HASH_MISMATCH");

        // Re-run dry-run and apply cleanly
        var cleanDryRun = expect("POST", "/api/ships/" + legShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                "targetModelVersionId", stdMvId.toString(), "targetOperatingCapacity", 4), 200);
        assertThat(cleanDryRun.path("eligible").asBoolean()).isTrue();
        expect("POST", "/api/ships/" + legShipId + "/model-cutover/apply", ops.jwt(), Map.of(
                "targetModelVersionId", stdMvId.toString(), "targetOperatingCapacity", 4,
                "revision", cleanDryRun.path("shipRevision").asLong(),
                "planHash", cleanDryRun.path("planHash").asText(),
                "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "Hardening cutover"), 200);

        // 7. FS-R06: Historical generation cabin cannot be edited/reactivated via API (409) or direct SQL (23514)
        long oldCabRev = jdbc.queryForObject("SELECT revision FROM casms_core.ship_cabin WHERE id = ?", Long.class, legCabinId);
        var histApiErr = expect("PATCH", "/api/ships/" + legShipId + "/cabins/" + legCabinId, shipMgr.jwt(), Map.of(
                "status", "ACTIVE", "revision", oldCabRev), 409);
        assertThat(histApiErr.path("code").asText()).isEqualTo("HISTORICAL_CABIN_IMMUTABLE");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.ship_cabin SET status = 'ACTIVE', updated_by = ? WHERE id = ?", shipMgr.id(), legCabinId))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("HISTORICAL_GENERATION_IMMUTABLE");

        // 8. FS-R12, FS-R13, FS-R14: Strict standard catalog mode, occupancy PATCH guard, alternative capacity guard,
        //    PUBLIC EXECUTE revocation on SECURITY DEFINER functions, and actor-context mismatch guard!
        // FS-R14: Direct runtime UPDATE on ship_model_version.standard_eligibility is revoked
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.ship_model_version SET standard_eligibility = 'STANDARD_APPROVED' WHERE id = ?", legMvId))
                .isInstanceOf(DataAccessException.class);

        // FS-R14: Calling execute_authorized_ship_model_cutover with valid OPS UUID WITHOUT authenticated casms.actor_id context fails!
        long legRevNow = jdbc.queryForObject("SELECT revision FROM casms_core.ship WHERE id = ?", Long.class, legShipId);
        assertThatThrownBy(() -> jdbc.queryForList(
                "SELECT * FROM casms_core.execute_authorized_ship_model_cutover(?, ?, ?, ?, ?, ?)",
                legShipId, stdMvId, 4, legRevNow, ops.id(), "Missing actor context"))
                .isInstanceOf(DataAccessException.class)
                .hasStackTraceContaining("ACTOR_CONTEXT_MISMATCH");

        // FS-R14: Zero PUBLIC EXECUTE on all 4 V47 SECURITY DEFINER functions
        Boolean publicCanExec = jdbc.queryForObject("""
                SELECT has_function_privilege('public', 'casms_core.seed_initial_ship_model_binding()', 'EXECUTE')
                    OR has_function_privilege('public', 'casms_core.execute_authorized_ship_model_cutover(uuid,uuid,integer,bigint,uuid,text)', 'EXECUTE')
                    OR has_function_privilege('public', 'casms_core.set_model_version_standard_eligibility(uuid,text,uuid)', 'EXECUTE')
                    OR has_function_privilege('public', 'casms_core.set_fleet_standard_catalog_policy(boolean,text,uuid)', 'EXECUTE')
                """, Boolean.class);
        assertThat(publicCanExec).isFalse();

        // FS-R13: PATCH /api/ships/{id} operatingCapacity > active cabin capacity (4) rejected 409
        long stdShipRev = jdbc.queryForObject("SELECT revision FROM casms_core.ship WHERE id = ?", Long.class, stdShipId);
        var patchOverCap = expect("PATCH", "/api/ships/" + stdShipId, shipMgr.jwt(), Map.of(
                "name", "Standard Ship", "operatingCapacity", 6, "status", "ACTIVE", "revision", stdShipRev), 409);
        assertThat(patchOverCap.path("code").asText()).isEqualTo("CAPACITY_EXCEEDS_STANDARD_MODEL");

        // FS-R13: Alternative cabin type with maxOccupancy > profile approvedMaxOccupancy rejected 422
        UUID typeLarge = UUID.fromString(expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                "code", "TL_" + tag, "name", "Large Family", "minOccupancy", 1, "maxOccupancy", 4), 201).path("id").asText());
        Map<String, Object> badAltProfile = new LinkedHashMap<>(p1);
        badAltProfile.put("allowedCabinTypeIds", List.of(typeLarge.toString()));
        var badAltErr = expect("PUT", "/api/ship-models/" + stdModelId + "/versions/" + stdMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", List.of(badAltProfile)), 422);
        assertThat(badAltErr.path("code").asText()).isEqualTo("ALTERNATIVE_CABIN_TYPE_CAPACITY_MISMATCH");

        // FS-R12: Strict standard catalog mode blocks LEGACY_ALLOWED (API 409 + direct SQL 23514) and arbitrary model approval
        byte[] rogueZip = buildStandardBundleZip(10,
                List.<String[]>of(new String[]{"D01_RG", "Rogue Deck"}),
                List.<String[]>of(new String[]{"RG_AREA_01", "D01_RG", "Rogue Lounge", "SERVICE"}),
                List.<String[]>of(new String[]{"RG_CABIN_01", "D01_RG", "RG-01", "T1"}));
        JsonNode rogueModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", "ROGUE_" + tag, "Rogue Model", rogueZip, 201);
        UUID rogueModelId = UUID.fromString(rogueModel.path("id").asText());
        UUID rogueMvId = UUID.fromString(rogueModel.path("version").path("id").asText());
        Map<String, Object> rogueProf = new LinkedHashMap<>(p1);
        rogueProf.put("deckCode", "D01_RG");
        rogueProf.put("modelCabinCode", "RG_CABIN_01");
        rogueProf.put("displayRoomLabel", "RG-01");
        rogueProf.put("allowedCabinTypeIds", List.of());
        expect("PUT", "/api/ship-models/" + rogueModelId + "/versions/" + rogueMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", List.of(rogueProf)), 200);

        try {
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, admin.id().toString());
                jdbc.queryForObject("SELECT casms_core.set_fleet_standard_catalog_policy(true, ?, ?)",
                        Object.class, "BHAYA_SOUL,CAPELLA_CRUISE,STD_H_" + tag, admin.id());
            });
            // LEGACY_ALLOWED rogue model blocked at API (409 STANDARD_CATALOG_MODEL_REQUIRED)
            var rogueProvErr = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "RG_S_" + tag, "name", "Rogue Ship", "modelVersionId", rogueMvId.toString(),
                    "registrationNumber", "VN-RG-" + tag, "registrationCountry", "VN", "operatingCapacity", 2), 409);
            assertThat(rogueProvErr.path("code").asText()).isEqualTo("STANDARD_CATALOG_MODEL_REQUIRED");

            // LEGACY_ALLOWED rogue model ALSO blocked at DB trigger guard_ship()
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO casms_core.ship(id, code, name, model_version_id, registration_number, registration_country,
                        operating_capacity, created_by, updated_by)
                    VALUES (?, ?, 'SQL Rogue', ?, ?, 'VN', 2, ?, ?)
                    """, UUID.randomUUID(), "RG_SQL_" + tag, rogueMvId, "VN-RGS-" + tag, shipMgr.id(), shipMgr.id()))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("STANDARD_CATALOG_MODEL_REQUIRED");

            // Arbitrary non-allowlisted model CANNOT be approved into STANDARD_APPROVED
            var rogueApproveErr = expect("POST", "/api/ship-models/" + rogueModelId + "/versions/" + rogueMvId + "/standard-eligibility",
                    admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 409);
            assertThat(rogueApproveErr.path("code").asText()).isEqualTo("MODEL_NOT_IN_STANDARD_CATALOG");

            // Existing legacy ships & historical cruises remain readable!
            expect("GET", "/api/ships/" + legShipId, ops.jwt(), null, 200);
        } finally {
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, admin.id().toString());
                jdbc.queryForObject("SELECT casms_core.set_fleet_standard_catalog_policy(false, 'BHAYA_SOUL,CAPELLA_CRUISE', ?)",
                        Object.class, admin.id());
            });
        }
    }

    // --- Catalog fixtures matching CABIN_CATALOG.csv & AREA_CATALOG.csv ---

    private static List<String[]> standardCabinTypes() {
        return List.of(
                new String[]{"BS_SIG", "Signature Suite"},
                new String[]{"BS_HOR", "Horizon Suite"},
                new String[]{"BS_SYM", "Symphony Suite"},
                new String[]{"BS_LEG", "Soul Legacy Suite"},
                new String[]{"CP_OAS", "Oasis Suite"},
                new String[]{"CP_HAR", "Harmony Suite"},
                new String[]{"CP_LSC", "La Suite de Capella"},
                new String[]{"CP_HFM", "Harmony Family Suite"},
                new String[]{"CP_SKY", "Sky Suite"},
                new String[]{"CP_SKT", "Sky Terrace Suite"},
                new String[]{"CP_SFM", "Sky Family Suite"},
                new String[]{"CP_OWN", "The Owner Suite"}
        );
    }

    private static List<String[]> bhayaDecks() {
        return List.of(
                new String[]{"D01_MAIN", "Main Deck"},
                new String[]{"D02_UPPER", "Upper Deck"},
                new String[]{"D03_TERRACE", "Terrace Deck"},
                new String[]{"D04_SUN", "Sun Deck"}
        );
    }

    private static List<String[]> bhayaAreas() {
        return List.of(
                new String[]{"BHAYA_SOUL_DECK_01_RECEPTION", "D01_MAIN", "Reception", "OTHER"},
                new String[]{"BHAYA_SOUL_DECK_01_WELLNESS_SPA", "D01_MAIN", "Wellness Spa", "SERVICE"},
                new String[]{"BHAYA_SOUL_DECK_03_INDOOR_LOUNGE_BAR", "D03_TERRACE", "Indoor Lounge Bar", "SERVICE"},
                new String[]{"BHAYA_SOUL_DECK_03_OUTDOOR_BAR", "D03_TERRACE", "Outdoor Bar", "SERVICE"},
                new String[]{"BHAYA_SOUL_DECK_03_POOL_DECK", "D03_TERRACE", "Pool Deck", "ACTIVITY_SPACE"},
                new String[]{"BHAYA_SOUL_DECK_04_OBSERVATION_DECK", "D04_SUN", "Observation Deck", "ACTIVITY_SPACE"},
                new String[]{"BHAYA_SOUL_TERRACE_RESTAURANT", "D03_TERRACE", "Terrace Restaurant", "SERVICE"}
        );
    }

    private static List<String[]> bhayaCabins() {
        List<String[]> c = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            String n = String.format("%02d", i);
            c.add(new String[]{"BHAYA_SOUL_CABIN_D01_SIG_" + n, "D01_MAIN", "SIG-" + n, "BS_SIG"});
        }
        for (int i = 1; i <= 2; i++) {
            String n = String.format("%02d", i);
            c.add(new String[]{"BHAYA_SOUL_CABIN_D02_HOR_" + n, "D02_UPPER", "HOR-" + n, "BS_HOR"});
        }
        for (int i = 1; i <= 2; i++) {
            String n = String.format("%02d", i);
            c.add(new String[]{"BHAYA_SOUL_CABIN_D02_LEG_" + n, "D02_UPPER", "LEG-" + n, "BS_LEG"});
        }
        for (int i = 1; i <= 6; i++) {
            String n = String.format("%02d", i);
            c.add(new String[]{"BHAYA_SOUL_CABIN_D02_SYM_" + n, "D02_UPPER", "SYM-" + n, "BS_SYM"});
        }
        return c;
    }

    private static List<String[]> capellaDecks() {
        return List.of(
                new String[]{"D00_CLUB", "Club Deck"},
                new String[]{"D01_OASIS", "Oasis Deck"},
                new String[]{"D02_HARMONY", "Harmony Deck"},
                new String[]{"D03_SKY", "Sky Deck"},
                new String[]{"D04_SPIRIT", "Spirit Deck"},
                new String[]{"D05_SUN", "Sun Deck"}
        );
    }

    private static List<String[]> capellaAreas() {
        return List.of(
                new String[]{"CAPELLA_ZONE_D00_FITNESS_GYM", "D00_CLUB", "Fitness Gym", "ACTIVITY_SPACE"},
                new String[]{"CAPELLA_ZONE_D00_POKER_CLUB", "D00_CLUB", "Poker / Cigar Club", "ACTIVITY_SPACE"},
                new String[]{"CAPELLA_ZONE_D00_SEA_MELODY_THEATRE", "D00_CLUB", "Sea Melody Theatre", "ACTIVITY_SPACE"},
                new String[]{"CAPELLA_ZONE_D00_SEA_MEMORY_SPA", "D00_CLUB", "Sea Memory Spa", "SERVICE"},
                new String[]{"CAPELLA_ZONE_D01_OASIS_POOL", "D01_OASIS", "Oasis Pool", "ACTIVITY_SPACE"},
                new String[]{"CAPELLA_ZONE_D01_POOL_BAR", "D01_OASIS", "Pool Bar", "SERVICE"},
                new String[]{"CAPELLA_ZONE_D01_RECEPTION", "D01_OASIS", "Reception", "OTHER"},
                new String[]{"CAPELLA_ZONE_D02_HARMONY_RESTAURANT", "D02_HARMONY", "Harmony Restaurant", "SERVICE"},
                new String[]{"CAPELLA_ZONE_D04_SPIRIT_LOUNGE", "D04_SPIRIT", "Spirit Lounge", "SERVICE"},
                new String[]{"CAPELLA_ZONE_D05_MINI_GOLF", "D05_SUN", "Mini Golf", "ACTIVITY_SPACE"},
                new String[]{"CAPELLA_ZONE_D05_OCEAN_SKY_SUNDECK", "D05_SUN", "Ocean Sky Sundeck", "ACTIVITY_SPACE"}
        );
    }

    private static List<String[]> capellaCabins() {
        List<String[]> c = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            c.add(new String[]{String.format("CAPELLA_CABIN_D01_OAS_%02d", i), "D01_OASIS", "R." + (100 + i), "CP_OAS"});
        }
        c.add(new String[]{"CAPELLA_CABIN_D02_LSC_01", "D02_HARMONY", "R.201", "CP_LSC"});
        c.add(new String[]{"CAPELLA_CABIN_D02_LSC_02", "D02_HARMONY", "R.202", "CP_LSC"});
        c.add(new String[]{"CAPELLA_CABIN_D02_HFM_01", "D02_HARMONY", "R.203", "CP_HFM"});
        for (int i = 1; i <= 5; i++) {
            c.add(new String[]{String.format("CAPELLA_CABIN_D02_HAR_%02d", i), "D02_HARMONY", "R." + (203 + i), "CP_HAR"});
        }
        c.add(new String[]{"CAPELLA_CABIN_D03_SKT_01", "D03_SKY", "R.301", "CP_SKT"});
        c.add(new String[]{"CAPELLA_CABIN_D03_SKT_02", "D03_SKY", "R.302", "CP_SKT"});
        c.add(new String[]{"CAPELLA_CABIN_D03_SFM_01", "D03_SKY", "R.303", "CP_SFM"});
        for (int i = 1; i <= 7; i++) {
            c.add(new String[]{String.format("CAPELLA_CABIN_D03_SKY_%02d", i), "D03_SKY", "R." + (303 + i), "CP_SKY"});
        }
        c.add(new String[]{"CAPELLA_CABIN_D03_OWN_01", "D03_SKY", "R.311", "CP_OWN"});
        return c;
    }

    private static List<Map<String, Object>> buildProfileItems(List<String[]> cabins, Map<String, UUID> typeIds, String status) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] c : cabins) {
            out.add(Map.of(
                    "deckCode", c[1],
                    "modelCabinCode", c[0],
                    "defaultCabinTypeId", typeIds.get(c[3]).toString(),
                    "displayRoomLabel", c[2],
                    "marketedAreaM2", new BigDecimal("32.00"),
                    "physicalBays", c[3].endsWith("FM") ? 2 : 1,
                    "approvedMinOccupancy", 1,
                    "approvedMaxOccupancy", 2,
                    "approvalStatus", status,
                    "provenance", "PROVISIONAL_DEMO_APPROVED_MIN1_MAX2"));
        }
        return out;
    }

    private byte[] buildStandardBundleZip(int capacity, List<String[]> decks, List<String[]> areas, List<String[]> cabins) throws Exception {
        List<String> nodeNames = new ArrayList<>();
        for (String[] d : decks) nodeNames.add(d[0]);
        for (String[] a : areas) nodeNames.add(a[0]);
        for (String[] c : cabins) nodeNames.add(c[0]);
        byte[] glb = buildMinimalGlb(nodeNames);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(glb));

        List<Map<String, Object>> deckObjs = new ArrayList<>();
        for (int i = 0; i < decks.size(); i++) {
            deckObjs.add(Map.of("code", decks.get(i)[0], "name", decks.get(i)[1], "ordinal", i + 1));
        }
        List<Map<String, Object>> areaObjs = new ArrayList<>();
        for (String[] a : areas) {
            areaObjs.add(Map.of("code", a[0], "deckCode", a[1], "name", a[2], "areaType", a[3], "geometry", geom()));
        }
        List<Map<String, Object>> cabinObjs = new ArrayList<>();
        for (String[] c : cabins) {
            cabinObjs.add(Map.of("code", c[0], "deckCode", c[1], "name", c[2], "geometry", geom()));
        }
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schemaVersion", 1);
        manifest.put("lengthMeters", 65);
        manifest.put("beamMeters", 13);
        manifest.put("capacity", capacity);
        manifest.put("coordinateSystem", "MODEL_LOCAL");
        manifest.put("coordinateUnit", "METER");
        manifest.put("modelUnitsPerMeter", 1);
        manifest.put("assetReference", "ship.glb");
        manifest.put("assetSha256", sha);
        manifest.put("decks", deckObjs);
        manifest.put("areas", areaObjs);
        manifest.put("cabins", cabinObjs);

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(json.writeValueAsBytes(manifest));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("ship.glb"));
            zos.write(glb);
            zos.closeEntry();
        }
        return bos.toByteArray();
    }

    private static Map<String, Object> geom() {
        return Map.of("worldMatrix", IDENTITY, "boundsMin", List.of(0, 0, 0), "boundsMax", List.of(5, 3, 5));
    }

    private byte[] buildMinimalGlb(List<String> nodeNames) throws Exception {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Integer> roots = new ArrayList<>();
        for (int i = 0; i < nodeNames.size(); i++) {
            nodes.add(Map.of("name", nodeNames.get(i)));
            roots.add(i);
        }
        Map<String, Object> gltf = Map.of(
                "asset", Map.of("version", "2.0"),
                "scene", 0,
                "scenes", List.of(Map.of("nodes", roots)),
                "nodes", nodes);
        byte[] rawJson = json.writeValueAsBytes(gltf);
        int paddedLen = (rawJson.length + 3) & ~3;
        byte[] padded = new byte[paddedLen];
        System.arraycopy(rawJson, 0, padded, 0, rawJson.length);
        for (int i = rawJson.length; i < paddedLen; i++) padded[i] = 0x20;
        int totalLen = 12 + 8 + paddedLen;
        ByteBuffer buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0x46546C67); // glTF
        buf.putInt(2);
        buf.putInt(totalLen);
        buf.putInt(paddedLen);
        buf.putInt(0x4E4F534A); // JSON
        buf.put(padded);
        return buf.array();
    }

    private record Actor(UUID id, String jwt) {}

    private Actor seedUser(HumanRole role, List<String> caps) throws Exception {
        UUID id = UUID.randomUUID();
        String uname = "fs01_" + role.name().toLowerCase() + "_" + uniqueTag();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                VALUES (?, ?, ?, ?, 'ACTIVE')
                """, id, uname, encoder.encode(PASSWORD), role.name());
        JdbcTemplate ddlJdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : caps) {
            ddlJdbc.update("""
                    INSERT INTO casms_core.fleet_capability(user_id, capability)
                    VALUES (?, ?) ON CONFLICT DO NOTHING
                    """, id, cap);
        }
        String jwt = expect("POST", "/api/auth/login", null, Map.of("username", uname, "password", PASSWORD), 200)
                .path("accessToken").asText();
        return new Actor(id, jwt);
    }

    private JsonNode uploadBundle(String jwt, String path, String code, String name, byte[] zipBytes, int expected) throws Exception {
        String boundary = "----CasmsBoundary" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeFormField(out, boundary, "code", code);
        writeFormField(out, boundary, "name", name);
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"bundle.zip\"\r\n"
                + "Content-Type: application/zip\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(zipBytes);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + jwt)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
                .build();
        HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("POST %s body=%s", path, resp.body()).isEqualTo(expected);
        return json.readTree(resp.body());
    }

    private static void writeFormField(ByteArrayOutputStream out, String boundary, String name, String val) throws Exception {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + val + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode expect(String method, String path, String jwt, Object body, int expectedStatus) throws Exception {
        var resp = sendRaw(method, path, jwt, body);
        assertThat(resp.statusCode()).as("%s %s body=%s", method, path, resp.body()).isEqualTo(expectedStatus);
        if (resp.body() == null || resp.body().isBlank()) return json.createObjectNode();
        return json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, String jwt, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");
        if (jwt != null) b.header("Authorization", "Bearer " + jwt);
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String uniqueTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
