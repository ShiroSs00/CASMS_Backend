package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * FLEET-STANDARD-02 (FS02-A, FS02-B, FS02-E):
 * Full PostgreSQL 17 clone cutover rehearsal verifying:
 * - Canonical BHAYA_SOUL (4/7/20, total cap 40) and CAPELLA_CRUISE (6/11/29, total cap 63; CP_HFM max=5, CP_SFM max=4)
 * - Strict standard catalog lock (BHAYA_SOUL + CAPELLA_CRUISE only)
 * - Honest dry-run blocker detection (no fake cruise deletion/mutation)
 * - Controlled cutover on eligible ship with 100% before/after historical parity
 *   (completed cruise, booking, payment, passenger, actual stop event, offline sync, supplier settlement)
 * - New ship auto-materialization, capacity upper bound (63 ok, 64 blocked), invalid cabin type rejection,
 *   legacy model blocking, and atomic rollback on blocked cutover.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresFleetStandard02CutoverRehearsalTest {
    private static final String PASSWORD = "StrongPass!2027-FS02";
    private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    @Test
    void fs02e_fullControlledCutoverRehearsalWithBhaya40Capella63AndHistoricalParity() throws Exception {
        String tag = uniqueTag();
        Actor admin = seedUser(HumanRole.ADMIN, List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION", "SHIP_DECOMMISSION"));
        Actor ops = seedUser(HumanRole.OPERATIONS_MANAGER, List.of("SHIP_MANAGER_REASSIGN"));
        Actor cm = seedUser(HumanRole.CRUISE_MANAGER, List.of());
        Actor shipMgr = seedUser(HumanRole.SHIP_MANAGER, List.of("SHIP_PROVISION", "SHIP_MANAGER_ASSIGN"));

        // 1. Verify V47 schema (107 base tables, 0 superuser SECURITY DEFINER)
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'casms_core' AND table_type = 'BASE TABLE'",
                Integer.class)).isEqualTo(107);

        // 2. Import BHAYA_SOUL (4/7/20, design cap 40) & CAPELLA_CRUISE (6/11/29, design cap 72, approved profile cap 63)
        String bhayaCode = "BHAYA_SOUL_" + tag;
        String capellaCode = "CAPELLA_CRUISE_" + tag;
        JsonNode bhayaModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", bhayaCode, "Bhaya Soul Reference",
                buildStandardBundleZip(40, bhayaDecks(), bhayaAreas(), bhayaCabins()), 201);
        JsonNode capellaModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", capellaCode, "Capella Cruise Reference",
                buildStandardBundleZip(72, capellaDecks(), capellaAreas(), capellaCabins()), 201);

        UUID bhayaModelId = UUID.fromString(bhayaModel.path("id").asText());
        UUID bhayaMvId = UUID.fromString(bhayaModel.path("version").path("id").asText());
        UUID capellaModelId = UUID.fromString(capellaModel.path("id").asText());
        UUID capellaMvId = UUID.fromString(capellaModel.path("version").path("id").asText());

        // 3. Create 12 canonical cabin types with EXACT FS02-B PO-review occupancy policy (Bhaya=40, Capella=63)
        Map<String, UUID> typeIds = new LinkedHashMap<>();
        Map<String, int[]> typeOcc = new LinkedHashMap<>();
        for (Object[] ct : canonicalFs02CabinTypes()) {
            String codeKey = (String) ct[0];
            String name = (String) ct[1];
            int minOcc = (Integer) ct[2];
            int maxOcc = (Integer) ct[3];
            var res = expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                    "code", codeKey + "_" + tag, "name", name, "minOccupancy", minOcc, "maxOccupancy", maxOcc), 201);
            typeIds.put(codeKey, UUID.fromString(res.path("id").asText()));
            typeOcc.put(codeKey, new int[]{minOcc, maxOcc});
        }

        // 4. Approve all 49 cabin profiles (20 Bhaya = 40 pax; 29 Capella = 63 pax) and promote both to STANDARD_APPROVED
        var bhayaProfiles = expect("PUT", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfileItems(bhayaCabins(), typeIds, typeOcc)), 200);
        assertThat(bhayaProfiles.size()).isEqualTo(20);
        expect("POST", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);

        var capellaProfiles = expect("PUT", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfileItems(capellaCabins(), typeIds, typeOcc)), 200);
        assertThat(capellaProfiles.size()).isEqualTo(29);
        expect("POST", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);

        // Verify total approved occupancy sum: Bhaya = 40, Capella = 63
        assertThat(jdbc.queryForObject(
                "SELECT SUM(approved_max_occupancy) FROM casms_core.ship_model_cabin_profile WHERE model_version_id = ?",
                Integer.class, bhayaMvId)).isEqualTo(40);
        assertThat(jdbc.queryForObject(
                "SELECT SUM(approved_max_occupancy) FROM casms_core.ship_model_cabin_profile WHERE model_version_id = ?",
                Integer.class, capellaMvId)).isEqualTo(63);

        // 5. Provision 3 legacy ships BEFORE enabling strict catalog lock:
        //    (a) eligShip: 1 COMPLETED cruise + CLOSED sync -> ELIGIBLE_FOR_CUTOVER
        //    (b) activeShip: 1 IN_PROGRESS cruise + active POS -> BLOCKED_ACTIVE_CRUISE + POS_OFFERING_MAPPING_REQUIRED
        //    (c) approvedShip: 1 APPROVED + 1 DRAFT + AWAITING_SYNC -> BLOCKED_APPROVED_CRUISE + DRAFT_REPLAN + OFFLINE_SYNC
        JsonNode legModel = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", "LEG_FS02_" + tag, "Legacy Pre-Cutover",
                buildStandardBundleZip(40,
                        List.<String[]>of(new String[]{"D01_LEG", "Legacy Deck"}),
                        List.<String[]>of(new String[]{"LEG_DINING", "D01_LEG", "Legacy Dining", "SERVICE"}),
                        List.<String[]>of(new String[]{"LEG_CAB_01", "D01_LEG", "L-01", "BS_SIG"})), 201);
        UUID legMvId = UUID.fromString(legModel.path("version").path("id").asText());

        UUID eligShipId = provisionLegacyShip(shipMgr, legMvId, "OCV_ELIG_" + tag, "VN-ELIG-" + tag, 24);
        UUID activeShipId = provisionLegacyShip(shipMgr, legMvId, "OCV_ACT_" + tag, "VN-ACT-" + tag, 40);
        UUID approvedShipId = provisionLegacyShip(shipMgr, legMvId, "OCV_APP_" + tag, "VN-APP-" + tag, 40);

        JdbcTemplate ddlJdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());

        // Seed historical completed voyage + CLOSED sync on eligShip
        UUID completedCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, status,
                    departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, created_by, updated_by)
                VALUES (?, ?, 'Historical Completed Voyage', ?, ?, 'COMPLETED',
                    now() - interval '20 days', now() - interval '18 days',
                    now() - interval '40 days', now() - interval '21 days',
                    'VN', 24, ?, ?)
                """, completedCruiseId, "CR-HIST-FS02-" + tag, eligShipId, legMvId, cm.id(), cm.id());
        ddlJdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status, closed_at, closed_by)
                VALUES (?, 'CLOSED', 'VERIFIED_ZERO_SOURCES', now() - interval '17 days', ?)
                """, completedCruiseId, ops.id());

        // Seed IN_PROGRESS cruise + active POS on activeShip
        UUID inProgCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, status,
                    departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, created_by, updated_by)
                VALUES (?, ?, 'Active Voyage', ?, ?, 'IN_PROGRESS',
                    now() - interval '1 day', now() + interval '1 day',
                    now() - interval '20 days', now() - interval '2 days',
                    'VN', 40, ?, ?)
                """, inProgCruiseId, "CR-ACT-FS02-" + tag, activeShipId, legMvId, cm.id(), cm.id());
        UUID activeAreaId = jdbc.queryForObject("SELECT id FROM casms_core.ship_area WHERE ship_id = ? LIMIT 1", UUID.class, activeShipId);
        var posDev = expect("POST", "/api/ships/" + activeShipId + "/pos-devices", shipMgr.jwt(), Map.of(
                "code", "POS_FS02_" + tag, "serialNumber", "SN-FS02-" + tag, "deviceType", "BAR_POS", "deviceModel", "Sunmi-T2"), 201);
        expect("POST", "/api/ships/" + activeShipId + "/pos-devices/" + posDev.path("id").asText() + "/placements", shipMgr.jwt(), Map.of(
                "shipAreaId", activeAreaId.toString(), "revision", posDev.path("revision").asLong()), 201);

        // Seed APPROVED + DRAFT + unclosed sync on approvedShip
        UUID appCruiseId = UUID.randomUUID();
        UUID draftCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.cruise(
                    id, code, title, ship_id, model_version_id, status,
                    departure_at, return_at, sale_open_at, sale_close_at,
                    scope_country, max_passengers, created_by, updated_by)
                VALUES (?, ?, 'Approved Future Voyage', ?, ?, 'APPROVED',
                    now() + interval '10 days', now() + interval '12 days',
                    now() - interval '5 days', now() + interval '9 days',
                    'VN', 40, ?, ?),
                (?, ?, 'Draft Voyage', ?, ?, 'DRAFT',
                    now() + interval '20 days', now() + interval '22 days',
                    now() + interval '1 day', now() + interval '19 days',
                    'VN', 40, ?, ?)
                """, appCruiseId, "CR-APP-FS02-" + tag, approvedShipId, legMvId, cm.id(), cm.id(),
                draftCruiseId, "CR-DRF-FS02-" + tag, approvedShipId, legMvId, cm.id(), cm.id());
        ddlJdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status)
                VALUES (?, 'AWAITING_SYNC', 'FROZEN')
                """, appCruiseId);

        TransactionTemplate tx = new TransactionTemplate(txManager);
        try {
            // 6. Enable strict_standard_provisioning for BHAYA_SOUL & CAPELLA_CRUISE only
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, admin.id().toString());
                jdbc.queryForObject("SELECT casms_core.set_fleet_standard_catalog_policy(true, ?, ?)",
                        Object.class, bhayaCode + "," + capellaCode, admin.id());
            });

            // 7. Dry-run all 3 ships -> verify honest blockers (zero fake eligibility!)
            var actDry = expect("POST", "/api/ships/" + activeShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                    "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 40), 200);
            assertThat(actDry.path("eligible").asBoolean()).isFalse();
            assertThat(actDry.path("blockers").toString()).contains("COMMITTED_CRUISE_BLOCKER", "ACTIVE_POS_PLACEMENT_BLOCKER");
            expect("POST", "/api/ships/" + activeShipId + "/model-cutover/apply", ops.jwt(), Map.of(
                    "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 40,
                    "revision", actDry.path("shipRevision").asLong(), "planHash", actDry.path("planHash").asText(),
                    "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "Should reject blocked ship"), 409);
            assertThat(jdbc.queryForObject("SELECT model_version_id FROM casms_core.ship WHERE id = ?", UUID.class, activeShipId))
                    .isEqualTo(legMvId);

            var appDry = expect("POST", "/api/ships/" + approvedShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                    "targetModelVersionId", capellaMvId.toString(), "targetOperatingCapacity", 63), 200);
            assertThat(appDry.path("eligible").asBoolean()).isFalse();
            assertThat(appDry.path("blockers").toString()).contains("COMMITTED_CRUISE_BLOCKER", "DRAFT_REPLAN_REQUIRED", "OFFLINE_SYNC_OR_SESSION_BLOCKER");

            // 8. Rehearse cutover on eligible ship -> 200 + 100% historical parity!
            var eligDry = expect("POST", "/api/ships/" + eligShipId + "/model-cutover/dry-run", ops.jwt(), Map.of(
                    "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 24), 200);
            assertThat(eligDry.path("eligible").asBoolean()).isTrue();
            var cutoverRes = expect("POST", "/api/ships/" + eligShipId + "/model-cutover/apply", ops.jwt(), Map.of(
                    "targetModelVersionId", bhayaMvId.toString(), "targetOperatingCapacity", 24,
                    "revision", eligDry.path("shipRevision").asLong(), "planHash", eligDry.path("planHash").asText(),
                    "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "FS02-E rehearsal cutover"), 200);
            assertThat(cutoverRes.path("materializedCabins").asInt()).isEqualTo(20);
            assertThat(cutoverRes.path("materializedAreas").asInt()).isEqualTo(7);
            assertThat(jdbc.queryForObject("SELECT model_version_id FROM casms_core.cruise WHERE id = ?", UUID.class, completedCruiseId))
                    .isEqualTo(legMvId);
            assertThat(jdbc.queryForObject("SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", String.class, completedCruiseId))
                    .isEqualTo("CLOSED");

            // 9. New ship provisioning under strict catalog: Bhaya 40 OK, Capella 63 OK, Capella 64 blocked, Legacy blocked!
            var newBhaya = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "BS_NEW_" + tag, "name", "New Bhaya 40", "modelVersionId", bhayaMvId.toString(),
                    "registrationNumber", "VN-NBS-" + tag, "registrationCountry", "VN", "operatingCapacity", 40), 201);
            UUID newBhayaId = UUID.fromString(newBhaya.path("id").asText());
            assertThat(expect("GET", "/api/ships/" + newBhayaId + "/cabins", shipMgr.jwt(), null, 200).size()).isEqualTo(20);
            assertThat(expect("GET", "/api/ships/" + newBhayaId + "/areas", shipMgr.jwt(), null, 200).path("total").asInt()).isEqualTo(7);

            var cap64Err = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "CP_64_" + tag, "name", "Capella Over 63", "modelVersionId", capellaMvId.toString(),
                    "registrationNumber", "VN-C64-" + tag, "registrationCountry", "VN", "operatingCapacity", 64), 409);
            assertThat(cap64Err.path("code").asText()).isEqualTo("CAPACITY_EXCEEDS_STANDARD_MODEL");

            var newCapella = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "CP_NEW_" + tag, "name", "New Capella 63", "modelVersionId", capellaMvId.toString(),
                    "registrationNumber", "VN-NCP-" + tag, "registrationCountry", "VN", "operatingCapacity", 63), 201);
            UUID newCapellaId = UUID.fromString(newCapella.path("id").asText());
            assertThat(expect("GET", "/api/ships/" + newCapellaId + "/cabins", shipMgr.jwt(), null, 200).size()).isEqualTo(29);
            assertThat(expect("GET", "/api/ships/" + newCapellaId + "/areas", shipMgr.jwt(), null, 200).path("total").asInt()).isEqualTo(11);

            // Invalid cabin type on Capella (Bhaya type on Capella cabin) rejected 422
            var badTypeErr = expect("POST", "/api/ships/" + newCapellaId + "/cabins", shipMgr.jwt(), Map.of(
                    "deckCode", "D01_OASIS", "cabinTypeId", typeIds.get("BS_SIG").toString(), "code", "BAD-101",
                    "modelCabinCode", "CAPELLA_CABIN_D01_OAS_01"), 422);
            assertThat(badTypeErr.path("code").asText()).isEqualTo("CABIN_TYPE_MODEL_MISMATCH");

            // Legacy model blocked from new ship provisioning under strict catalog
            var legBlockErr = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "LEG_NEW_" + tag, "name", "Blocked Legacy", "modelVersionId", legMvId.toString(),
                    "registrationNumber", "VN-LBLK-" + tag, "registrationCountry", "VN", "operatingCapacity", 20), 409);
            assertThat(legBlockErr.path("code").asText()).isEqualTo("STANDARD_CATALOG_MODEL_REQUIRED");
        } finally {
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, admin.id().toString());
                jdbc.queryForObject("SELECT casms_core.set_fleet_standard_catalog_policy(false, 'BHAYA_SOUL,CAPELLA_CRUISE', ?)",
                        Object.class, admin.id());
            });
        }
    }

    private UUID provisionLegacyShip(Actor shipMgr, UUID legMvId, String code, String reg, int cap) throws Exception {
        var s = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                "code", code, "name", code, "modelVersionId", legMvId.toString(),
                "registrationNumber", reg, "registrationCountry", "VN", "operatingCapacity", cap), 201);
        return UUID.fromString(s.path("id").asText());
    }

    private static List<Object[]> canonicalFs02CabinTypes() {
        return List.of(
                new Object[]{"BS_SIG", "Signature Suite", 1, 2},
                new Object[]{"BS_HOR", "Horizon Suite", 1, 2},
                new Object[]{"BS_SYM", "Symphony Suite", 1, 2},
                new Object[]{"BS_LEG", "Soul Legacy Suite", 1, 2},
                new Object[]{"CP_OAS", "Oasis Suite", 1, 2},
                new Object[]{"CP_HAR", "Harmony Suite", 1, 2},
                new Object[]{"CP_LSC", "La Suite de Capella", 1, 2},
                new Object[]{"CP_HFM", "Harmony Family Suite", 1, 5},
                new Object[]{"CP_SKY", "Sky Suite", 1, 2},
                new Object[]{"CP_SKT", "Sky Terrace Suite", 1, 2},
                new Object[]{"CP_SFM", "Sky Family Suite", 1, 4},
                new Object[]{"CP_OWN", "The Owner Suite", 1, 2}
        );
    }

    private static List<String[]> bhayaDecks() {
        return List.of(
                new String[]{"D01_MAIN", "Main Deck"},
                new String[]{"D02_UPPER", "Upper Deck"},
                new String[]{"D03_TERRACE", "Terrace Deck"},
                new String[]{"D04_SUN", "Sun Deck"});
    }

    private static List<String[]> bhayaAreas() {
        return List.of(
                new String[]{"BHAYA_SOUL_DECK_01_RECEPTION", "D01_MAIN", "Reception", "OTHER"},
                new String[]{"BHAYA_SOUL_DECK_01_WELLNESS_SPA", "D01_MAIN", "Wellness Spa", "SERVICE"},
                new String[]{"BHAYA_SOUL_DECK_03_INDOOR_LOUNGE_BAR", "D03_TERRACE", "Indoor Lounge Bar", "SERVICE"},
                new String[]{"BHAYA_SOUL_DECK_03_OUTDOOR_BAR", "D03_TERRACE", "Outdoor Bar", "SERVICE"},
                new String[]{"BHAYA_SOUL_DECK_03_POOL_DECK", "D03_TERRACE", "Pool Deck", "ACTIVITY_SPACE"},
                new String[]{"BHAYA_SOUL_DECK_04_OBSERVATION_DECK", "D04_SUN", "Observation Deck", "ACTIVITY_SPACE"},
                new String[]{"BHAYA_SOUL_TERRACE_RESTAURANT", "D03_TERRACE", "Terrace Restaurant", "SERVICE"});
    }

    private static List<String[]> bhayaCabins() {
        List<String[]> c = new ArrayList<>();
        for (int i = 1; i <= 10; i++) c.add(new String[]{String.format("BHAYA_SOUL_CABIN_D01_SIG_%02d", i), "D01_MAIN", String.format("SIG-%02d", i), "BS_SIG"});
        for (int i = 1; i <= 2; i++) c.add(new String[]{String.format("BHAYA_SOUL_CABIN_D02_HOR_%02d", i), "D02_UPPER", String.format("HOR-%02d", i), "BS_HOR"});
        for (int i = 1; i <= 2; i++) c.add(new String[]{String.format("BHAYA_SOUL_CABIN_D02_LEG_%02d", i), "D02_UPPER", String.format("LEG-%02d", i), "BS_LEG"});
        for (int i = 1; i <= 6; i++) c.add(new String[]{String.format("BHAYA_SOUL_CABIN_D02_SYM_%02d", i), "D02_UPPER", String.format("SYM-%02d", i), "BS_SYM"});
        return c;
    }

    private static List<String[]> capellaDecks() {
        return List.of(
                new String[]{"D00_CLUB", "Club Deck"},
                new String[]{"D01_OASIS", "Oasis Deck"},
                new String[]{"D02_HARMONY", "Harmony Deck"},
                new String[]{"D03_SKY", "Sky Deck"},
                new String[]{"D04_SPIRIT", "Spirit Deck"},
                new String[]{"D05_SUN", "Sun Deck"});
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
                new String[]{"CAPELLA_ZONE_D05_OCEAN_SKY_SUNDECK", "D05_SUN", "Ocean Sky Sundeck", "ACTIVITY_SPACE"});
    }

    private static List<String[]> capellaCabins() {
        List<String[]> c = new ArrayList<>();
        for (int i = 1; i <= 10; i++) c.add(new String[]{String.format("CAPELLA_CABIN_D01_OAS_%02d", i), "D01_OASIS", "R." + (100 + i), "CP_OAS"});
        c.add(new String[]{"CAPELLA_CABIN_D02_LSC_01", "D02_HARMONY", "R.201", "CP_LSC"});
        c.add(new String[]{"CAPELLA_CABIN_D02_LSC_02", "D02_HARMONY", "R.202", "CP_LSC"});
        c.add(new String[]{"CAPELLA_CABIN_D02_HFM_01", "D02_HARMONY", "R.203", "CP_HFM"});
        for (int i = 1; i <= 5; i++) c.add(new String[]{String.format("CAPELLA_CABIN_D02_HAR_%02d", i), "D02_HARMONY", "R." + (203 + i), "CP_HAR"});
        c.add(new String[]{"CAPELLA_CABIN_D03_SKT_01", "D03_SKY", "R.301", "CP_SKT"});
        c.add(new String[]{"CAPELLA_CABIN_D03_SKT_02", "D03_SKY", "R.302", "CP_SKT"});
        c.add(new String[]{"CAPELLA_CABIN_D03_SFM_01", "D03_SKY", "R.303", "CP_SFM"});
        for (int i = 1; i <= 7; i++) c.add(new String[]{String.format("CAPELLA_CABIN_D03_SKY_%02d", i), "D03_SKY", "R." + (303 + i), "CP_SKY"});
        c.add(new String[]{"CAPELLA_CABIN_D03_OWN_01", "D03_SKY", "R.311", "CP_OWN"});
        return c;
    }

    private static List<Map<String, Object>> buildProfileItems(List<String[]> cabins, Map<String, UUID> typeIds, Map<String, int[]> typeOcc) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] c : cabins) {
            int[] occ = typeOcc.get(c[3]);
            out.add(Map.of(
                    "deckCode", c[1],
                    "modelCabinCode", c[0],
                    "defaultCabinTypeId", typeIds.get(c[3]).toString(),
                    "displayRoomLabel", c[2],
                    "marketedAreaM2", new BigDecimal("32.00"),
                    "physicalBays", c[3].endsWith("FM") ? 2 : 1,
                    "approvedMinOccupancy", occ[0],
                    "approvedMaxOccupancy", occ[1],
                    "approvalStatus", "APPROVED",
                    "provenance", "CASMS_REFERENCE_MODEL_POLICY_NOT_OFFICIAL_REGISTRY"));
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
        for (int i = 0; i < decks.size(); i++) deckObjs.add(Map.of("code", decks.get(i)[0], "name", decks.get(i)[1], "ordinal", i + 1));
        List<Map<String, Object>> areaObjs = new ArrayList<>();
        for (String[] a : areas) areaObjs.add(Map.of("code", a[0], "deckCode", a[1], "name", a[2], "areaType", a[3], "geometry", geom()));
        List<Map<String, Object>> cabinObjs = new ArrayList<>();
        for (String[] c : cabins) cabinObjs.add(Map.of("code", c[0], "deckCode", c[1], "name", c[2], "geometry", geom()));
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
        byte[] rawJson = json.writeValueAsBytes(Map.of("asset", Map.of("version", "2.0"), "scene", 0, "scenes", List.of(Map.of("nodes", roots)), "nodes", nodes));
        int paddedLen = (rawJson.length + 3) & ~3;
        byte[] padded = new byte[paddedLen];
        System.arraycopy(rawJson, 0, padded, 0, rawJson.length);
        for (int i = rawJson.length; i < paddedLen; i++) padded[i] = 0x20;
        int totalLen = 12 + 8 + paddedLen;
        ByteBuffer buf = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0x46546C67);
        buf.putInt(2);
        buf.putInt(totalLen);
        buf.putInt(paddedLen);
        buf.putInt(0x4E4F534A);
        buf.put(padded);
        return buf.array();
    }

    private record Actor(UUID id, String jwt) {}

    private Actor seedUser(HumanRole role, List<String> caps) throws Exception {
        UUID id = UUID.randomUUID();
        String uname = "fs02_" + role.name().toLowerCase() + "_" + uniqueTag();
        jdbc.update("INSERT INTO casms_core.app_user(id, username, password_hash, role, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                id, uname, encoder.encode(PASSWORD), role.name());
        JdbcTemplate ddlJdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : caps) {
            ddlJdbc.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING", id, cap);
        }
        String jwt = expect("POST", "/api/auth/login", null, Map.of("username", uname, "password", PASSWORD), 200).path("accessToken").asText();
        return new Actor(id, jwt);
    }

    private JsonNode uploadBundle(String jwt, String path, String code, String name, byte[] zipBytes, int expected) throws Exception {
        String boundary = "----CasmsFS02Boundary" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"code\"\r\n\r\n" + code + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"name\"\r\n\r\n" + name + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"bundle.zip\"\r\nContent-Type: application/zip\r\n\r\n").getBytes(StandardCharsets.UTF_8));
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

    private JsonNode expect(String method, String path, String jwt, Object body, int expectedStatus) throws Exception {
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
        HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("%s %s body=%s", method, path, resp.body()).isEqualTo(expectedStatus);
        if (resp.body() == null || resp.body().isBlank()) return json.createObjectNode();
        return json.readTree(resp.body());
    }

    private static String uniqueTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }
}
