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

        // 2a. Unapproved cabin profile blocks ship provisioning (409 CABIN_PROFILE_UNAPPROVED)
        List<Map<String, Object>> bhayaPendingProfiles = buildProfileItems(bhayaCabins(), typeIds, "PENDING_APPROVAL");
        expect("PUT", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", bhayaPendingProfiles), 200);
        var unapprovedErr = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", "BS_UNAPP_" + tag, "name", "Unapproved Test", "modelVersionId", bhayaMvId.toString(),
                "registrationNumber", "VN-UNAPP-" + tag, "registrationCountry", "VN", "operatingCapacity", 40), 409);
        assertThat(unapprovedErr.path("code").asText()).isEqualTo("CABIN_PROFILE_UNAPPROVED");

        // 2b. Approve all 20 Bhaya & 29 Capella profiles (49 total)
        var bhayaApproved = expect("PUT", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfileItems(bhayaCabins(), typeIds, "APPROVED")), 200);
        assertThat(bhayaApproved.size()).isEqualTo(20);
        var capellaApproved = expect("PUT", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfileItems(capellaCabins(), typeIds, "APPROVED")), 200);
        assertThat(capellaApproved.size()).isEqualTo(29);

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
        assertThat(avail.path("feasiblePassengerUpperBound").asInt()).isEqualTo(24);
        assertThat(avail.path("areaSummary").path("totalAreas").asInt()).isEqualTo(7);

        // Historical completed cruise STILL pinned to legacyMvId & legacy model can now be RETIRED!
        assertThat(jdbc.queryForObject("SELECT model_version_id FROM casms_core.cruise WHERE id = ?",
                UUID.class, completedCruiseId)).isEqualTo(legacyMvId);
        var retired = expect("POST", "/api/ship-models/" + legacyModelId + "/retire", admin.jwt(), null, 200);
        assertThat(retired.path("status").asText()).isEqualTo("RETIRED");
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
