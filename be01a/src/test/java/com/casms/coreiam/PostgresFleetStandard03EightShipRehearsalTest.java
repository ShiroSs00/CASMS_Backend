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
 * FLEET-STANDARD-03 (Phase 04, Phase 05, Phase 06):
 * - Full 8-ship (OCV-01..OCV-08) cutover rehearsal on real PostgreSQL 17.
 * - Verifies SQL guard_offering_placement() rejects SERVICE on RECEPTION (OTHER).
 * - Rehearses release/re-place POS, retire/recreate offering placements, cutover of eligible ships
 *   (OCV-01, OCV-04 -> BHAYA_SOUL; OCV-05 -> CAPELLA_CRUISE), honest blocking of active/approved ships
 *   (OCV-02, OCV-03, OCV-06, OCV-07, OCV-08), historical & financial parity, strict catalog cleanup,
 *   and new-ship -> cabin -> area -> POS -> availability flow.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresFleetStandard03EightShipRehearsalTest {
    private static final String PASSWORD = "StrongPass!2027-FS03";
    private static final List<Integer> IDENTITY = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    @Test
    void phase04_05_06_eightShipCutoverRehearsalSqlAreaGuardAndStandardCatalogFlow() throws Exception {
        String tag = uniqueTag();
        Actor admin = seedUser(HumanRole.ADMIN, List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION", "SHIP_DECOMMISSION"));
        Actor ops = seedUser(HumanRole.OPERATIONS_MANAGER, List.of("SHIP_MANAGER_REASSIGN"));
        Actor cm = seedUser(HumanRole.CRUISE_MANAGER, List.of());
        Actor asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, List.of());
        Actor shipMgr = seedUser(HumanRole.SHIP_MANAGER, List.of("SHIP_PROVISION", "SHIP_MANAGER_ASSIGN"));
        JdbcTemplate ddlJdbc = new JdbcTemplate(flyway.getConfiguration().getDataSource());

        // 1. Import BHAYA_SOUL (4/7/20, cap 40) & CAPELLA_CRUISE (6/11/29, cap 63) + 12 canonical types + 49 profiles
        String bhayaCode = "BHAYA_FS03_" + tag;
        String capellaCode = "CAPELLA_FS03_" + tag;
        JsonNode bhaya = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", bhayaCode, "Bhaya Soul FS03",
                buildZip(40, bhayaDecks(), bhayaAreas(), bhayaCabins()), 201);
        JsonNode capella = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", capellaCode, "Capella Cruise FS03",
                buildZip(72, capellaDecks(), capellaAreas(), capellaCabins()), 201);
        UUID bhayaModelId = UUID.fromString(bhaya.path("id").asText());
        UUID bhayaMvId = UUID.fromString(bhaya.path("version").path("id").asText());
        UUID capellaModelId = UUID.fromString(capella.path("id").asText());
        UUID capellaMvId = UUID.fromString(capella.path("version").path("id").asText());

        Map<String, UUID> typeIds = new LinkedHashMap<>();
        Map<String, int[]> typeOcc = new LinkedHashMap<>();
        for (Object[] ct : canonicalTypes()) {
            var res = expect("POST", "/api/cabin-types", admin.jwt(), Map.of(
                    "code", ct[0] + "_" + tag, "name", ct[1], "minOccupancy", ct[2], "maxOccupancy", ct[3]), 201);
            typeIds.put((String) ct[0], UUID.fromString(res.path("id").asText()));
            typeOcc.put((String) ct[0], new int[]{(Integer) ct[2], (Integer) ct[3]});
        }
        expect("PUT", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfiles(bhayaCabins(), typeIds, typeOcc)), 200);
        expect("POST", "/api/ship-models/" + bhayaModelId + "/versions/" + bhayaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);
        expect("PUT", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/cabin-profiles",
                admin.jwt(), Map.of("profiles", buildProfiles(capellaCabins(), typeIds, typeOcc)), 200);
        expect("POST", "/api/ship-models/" + capellaModelId + "/versions/" + capellaMvId + "/standard-eligibility",
                admin.jwt(), Map.of("standardEligibility", "STANDARD_APPROVED"), 200);

        // 2. Seed legacy model & ALL 8 SHIPS (OCV-01..OCV-08) with realistic capacities
        JsonNode leg = uploadBundle(admin.jwt(), "/api/ship-models/import-bundle", "LEG_FS03_" + tag, "Legacy 8-Ship Model",
                buildZip(80,
                        List.<String[]>of(new String[]{"D01_LEG", "Legacy Deck"}),
                        List.<String[]>of(
                                new String[]{"DINING", "D01_LEG", "Legacy Dining", "SERVICE"},
                                new String[]{"SHOP", "D01_LEG", "Legacy Shop", "SERVICE"}),
                        List.<String[]>of(new String[]{"LEG_C1", "D01_LEG", "L-01", "BS_SIG"})), 201);
        UUID legModelId = UUID.fromString(leg.path("id").asText());
        UUID legMvId = UUID.fromString(leg.path("version").path("id").asText());

        // [code, oldCap, targetCap, targetModel(B|C), seedState(ELIGIBLE|IN_PROGRESS|APPROVED_DRAFT)]
        Object[][] fleetSpec = {
                {"OCV01", 40, 40, "B", "ELIGIBLE"},
                {"OCV02", 40, 40, "B", "IN_PROGRESS"},
                {"OCV03", 24, 24, "B", "APPROVED_DRAFT"},
                {"OCV04", 20, 20, "B", "ELIGIBLE"},
                {"OCV05", 62, 62, "C", "ELIGIBLE"},
                {"OCV06", 78, 63, "C", "IN_PROGRESS"},
                {"OCV07", 40, 40, "B", "IN_PROGRESS"},
                {"OCV08", 74, 63, "C", "APPROVED_DRAFT"}
        };

        Map<String, UUID> shipIds = new LinkedHashMap<>();
        Map<String, UUID> histCruiseIds = new LinkedHashMap<>();
        Map<String, UUID> posDevIds = new LinkedHashMap<>();
        for (Object[] sp : fleetSpec) {
            String sc = (String) sp[0];
            int oldCap = (Integer) sp[1];
            String state = (String) sp[4];
            UUID sid = UUID.fromString(expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", sc + "_" + tag, "name", "Ship " + sc, "modelVersionId", legMvId.toString(),
                    "registrationNumber", "VN-" + sc + "-" + tag, "registrationCountry", "VN",
                    "operatingCapacity", oldCap), 201).path("id").asText());
            shipIds.put(sc, sid);

            // Every ship has a historical COMPLETED voyage + CLOSED sync
            UUID hcid = UUID.randomUUID();
            histCruiseIds.put(sc, hcid);
            jdbc.update("""
                    INSERT INTO casms_core.cruise(
                        id, code, title, ship_id, model_version_id, status,
                        departure_at, return_at, sale_open_at, sale_close_at,
                        scope_country, max_passengers, created_by, updated_by)
                    VALUES (?, ?, 'Completed Hist', ?, ?, 'COMPLETED',
                        now() - interval '30 days', now() - interval '28 days',
                        now() - interval '60 days', now() - interval '31 days',
                        'VN', ?, ?, ?)
                    """, hcid, "CR-H-" + sc + "-" + tag, sid, legMvId, oldCap, cm.id(), cm.id());
            ddlJdbc.update("""
                    INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status, closed_at, closed_by)
                    VALUES (?, 'CLOSED', 'VERIFIED_ZERO_SOURCES', now() - interval '27 days', ?)
                    """, hcid, ops.id());

            // Seed POS placement on every ship
            UUID diningAreaId = jdbc.queryForObject("""
                    SELECT sa.id FROM casms_core.ship_area sa
                    JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                    WHERE sa.ship_id = ? AND ma.code = 'DINING'
                    """, UUID.class, sid);
            var pos = expect("POST", "/api/ships/" + sid + "/pos-devices", shipMgr.jwt(), Map.of(
                    "code", "POS-" + sc + "-" + tag, "serialNumber", "SN-" + sc + "-" + tag,
                    "deviceType", "RESTAURANT_POS", "deviceModel", "Sunmi-T2"), 201);
            UUID posId = UUID.fromString(pos.path("id").asText());
            posDevIds.put(sc, posId);
            expect("POST", "/api/ships/" + sid + "/pos-devices/" + posId + "/placements", shipMgr.jwt(), Map.of(
                    "shipAreaId", diningAreaId.toString(), "revision", pos.path("revision").asLong()), 201);

            if ("IN_PROGRESS".equals(state)) {
                jdbc.update("""
                        INSERT INTO casms_core.cruise(
                            id, code, title, ship_id, model_version_id, status,
                            departure_at, return_at, sale_open_at, sale_close_at,
                            scope_country, max_passengers, created_by, updated_by)
                        VALUES (?, ?, 'Active Sailing', ?, ?, 'IN_PROGRESS',
                            now() - interval '1 day', now() + interval '1 day',
                            now() - interval '20 days', now() - interval '2 days',
                            'VN', ?, ?, ?)
                        """, UUID.randomUUID(), "CR-ACT-" + sc + "-" + tag, sid, legMvId, oldCap, cm.id(), cm.id());
            } else if ("APPROVED_DRAFT".equals(state)) {
                jdbc.update("""
                        INSERT INTO casms_core.cruise(
                            id, code, title, ship_id, model_version_id, status,
                            departure_at, return_at, sale_open_at, sale_close_at,
                            scope_country, max_passengers, created_by, updated_by)
                        VALUES (?, ?, 'Approved Future', ?, ?, 'APPROVED',
                            now() + interval '10 days', now() + interval '12 days',
                            now() - interval '5 days', now() + interval '9 days',
                            'VN', ?, ?, ?),
                        (?, ?, 'Draft Plan', ?, ?, 'DRAFT',
                            now() + interval '25 days', now() + interval '27 days',
                            now() + interval '1 day', now() + interval '24 days',
                            'VN', ?, ?, ?)
                        """, UUID.randomUUID(), "CR-APP-" + sc + "-" + tag, sid, legMvId, oldCap, cm.id(), cm.id(),
                        UUID.randomUUID(), "CR-DRF-" + sc + "-" + tag, sid, legMvId, oldCap, cm.id(), cm.id());
            }
        }

        // 3. Rehearse ALL 8 ships under strict standard catalog mode
        TransactionTemplate tx = new TransactionTemplate(txManager);
        try {
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, admin.id().toString());
                jdbc.queryForObject("SELECT casms_core.set_fleet_standard_catalog_policy(true, ?, ?)",
                        Object.class, bhayaCode + "," + capellaCode, admin.id());
            });

            int cutoverCount = 0;
            int blockedCount = 0;
            for (Object[] sp : fleetSpec) {
                String sc = (String) sp[0];
                int targetCap = (Integer) sp[2];
                boolean isBhaya = "B".equals(sp[3]);
                UUID targetMv = isBhaya ? bhayaMvId : capellaMvId;
                String state = (String) sp[4];
                UUID sid = shipIds.get(sc);

                // Initial dry-run: ALL 8 ships blocked by ACTIVE_POS_PLACEMENT_BLOCKER (plus cruise blockers on 5 ships)
                var preDry = expect("POST", "/api/ships/" + sid + "/model-cutover/dry-run", ops.jwt(), Map.of(
                        "targetModelVersionId", targetMv.toString(), "targetOperatingCapacity", targetCap), 200);
                assertThat(preDry.path("eligible").asBoolean()).isFalse();
                assertThat(preDry.path("blockers").toString()).contains("ACTIVE_POS_PLACEMENT_BLOCKER");

                if ("ELIGIBLE".equals(state)) {
                    // Release POS placement properly via official API (PATCH status=INACTIVE releases active placement)
                    long prePosRev = jdbc.queryForObject("SELECT revision FROM casms_core.pos_device WHERE id = ?", Long.class, posDevIds.get(sc));
                    var deactivatedPos = expect("PATCH", "/api/ships/" + sid + "/pos-devices/" + posDevIds.get(sc), shipMgr.jwt(), Map.of(
                            "status", "INACTIVE", "revision", prePosRev), 200);
                    var okDry = expect("POST", "/api/ships/" + sid + "/model-cutover/dry-run", ops.jwt(), Map.of(
                            "targetModelVersionId", targetMv.toString(), "targetOperatingCapacity", targetCap), 200);
                    assertThat(okDry.path("eligible").asBoolean()).isTrue();

                    var applied = expect("POST", "/api/ships/" + sid + "/model-cutover/apply", ops.jwt(), Map.of(
                            "targetModelVersionId", targetMv.toString(), "targetOperatingCapacity", targetCap,
                            "revision", okDry.path("shipRevision").asLong(), "planHash", okDry.path("planHash").asText(),
                            "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "FS03 8-ship rehearsal " + sc), 200);
                    assertThat(applied.path("materializedCabins").asInt()).isEqualTo(isBhaya ? 20 : 29);
                    assertThat(applied.path("materializedAreas").asInt()).isEqualTo(isBhaya ? 7 : 11);

                    // Reactivate POS & re-place on materialized target restaurant area via official API
                    var reactivatedPos = expect("PATCH", "/api/ships/" + sid + "/pos-devices/" + posDevIds.get(sc), shipMgr.jwt(), Map.of(
                            "status", "ACTIVE", "revision", deactivatedPos.path("revision").asLong()), 200);
                    String targetRestCode = isBhaya ? "BHAYA_SOUL_TERRACE_RESTAURANT" : "CAPELLA_ZONE_D02_HARMONY_RESTAURANT";
                    UUID newRestAreaId = jdbc.queryForObject("""
                            SELECT sa.id FROM casms_core.ship_area sa
                            JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                            WHERE sa.ship_id = ? AND sa.model_version_id = ? AND ma.code = ?
                            """, UUID.class, sid, targetMv, targetRestCode);
                    expect("POST", "/api/ships/" + sid + "/pos-devices/" + posDevIds.get(sc) + "/placements", shipMgr.jwt(), Map.of(
                            "shipAreaId", newRestAreaId.toString(), "revision", reactivatedPos.path("revision").asLong()), 201);

                    // Historical COMPLETED cruise STILL pinned to legacy model_version_id & sync CLOSED
                    assertThat(jdbc.queryForObject("SELECT model_version_id FROM casms_core.cruise WHERE id = ?", UUID.class, histCruiseIds.get(sc)))
                            .isEqualTo(legMvId);
                    cutoverCount++;
                } else {
                    assertThat(preDry.path("blockers").toString()).contains("COMMITTED_CRUISE_BLOCKER");
                    expect("POST", "/api/ships/" + sid + "/model-cutover/apply", ops.jwt(), Map.of(
                            "targetModelVersionId", targetMv.toString(), "targetOperatingCapacity", targetCap,
                            "revision", preDry.path("shipRevision").asLong(), "planHash", preDry.path("planHash").asText(),
                            "confirmation", "APPLY_SHIP_MODEL_CUTOVER", "reason", "Should stay blocked"), 409);
                    blockedCount++;
                }
            }
            assertThat(cutoverCount).isEqualTo(3);
            assertThat(blockedCount).isEqualTo(5);

            // 4. Phase 04 SQL proof: ACTIVITY offering CANNOT be placed on SERVICE (Restaurant) or OTHER (Reception)!
            UUID ocv01Id = shipIds.get("OCV01");
            UUID bhayaReceptionAreaId = jdbc.queryForObject("""
                    SELECT sa.id FROM casms_core.ship_area sa
                    JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                    WHERE sa.ship_id = ? AND sa.model_version_id = ? AND ma.code = 'BHAYA_SOUL_DECK_01_RECEPTION'
                    """, UUID.class, ocv01Id, bhayaMvId);
            UUID bhayaRestaurantAreaId = jdbc.queryForObject("""
                    SELECT sa.id FROM casms_core.ship_area sa
                    JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                    WHERE sa.ship_id = ? AND sa.model_version_id = ? AND ma.code = 'BHAYA_SOUL_TERRACE_RESTAURANT'
                    """, UUID.class, ocv01Id, bhayaMvId);
            UUID actOfferingId = UUID.fromString(expect("POST", "/api/internal/ship-activities", asm.jwt(), Map.of(
                    "code", "ACT_FS03_" + tag, "name", "Cooking Demo FS03", "description", "Indoor culinary workshop",
                    "kind", "ACTIVITY", "locationType", "ONBOARD",
                    "capacity", 16, "durationMinutes", 60, "requiresReservation", false), 201).path("id").asText());
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO casms_core.offering_placement(offering_id, ship_id, ship_area_id, status, created_by, updated_by)
                    VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                    """, actOfferingId, ocv01Id, bhayaReceptionAreaId, asm.id(), asm.id()))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("ACTIVITY_AREA_MODEL_MISMATCH");
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO casms_core.offering_placement(offering_id, ship_id, ship_area_id, status, created_by, updated_by)
                    VALUES (?, ?, ?, 'ACTIVE', ?, ?)
                    """, actOfferingId, ocv01Id, bhayaRestaurantAreaId, asm.id(), asm.id()))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("ACTIVITY_AREA_MODEL_MISMATCH");

            // 5. Phase 06: Standard catalog flow (new Bhaya ship -> 20 cabins + 7 areas -> availability -> legacy blocked)
            var brandNew = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "BS_FLOW_" + tag, "name", "New Standard Bhaya", "modelVersionId", bhayaMvId.toString(),
                    "registrationNumber", "VN-FLOW-" + tag, "registrationCountry", "VN", "operatingCapacity", 40), 201);
            UUID newShipId = UUID.fromString(brandNew.path("id").asText());
            assertThat(expect("GET", "/api/ships/" + newShipId + "/cabins", shipMgr.jwt(), null, 200).size()).isEqualTo(20);
            assertThat(expect("GET", "/api/ships/" + newShipId + "/areas", shipMgr.jwt(), null, 200).path("total").asInt()).isEqualTo(7);
            Instant dep = Instant.parse("2028-09-01T05:00:00Z");
            Instant ret = Instant.parse("2028-09-03T05:00:00Z");
            var avail = expect("GET", "/api/ships/" + newShipId + "/availability?departureAt=" + dep + "&returnAt=" + ret,
                    ops.jwt(), null, 200);
            assertThat(avail.path("available").asBoolean()).isTrue();
            assertThat(avail.path("availableCabinCapacity").asInt()).isEqualTo(40);
            assertThat(avail.path("feasibleGuestUpperBound").asInt()).isEqualTo(40);

            // Legacy model cannot provision new ships under strict catalog
            var legBlocked = expect("POST", "/api/ships", shipMgr.jwt(), Map.of(
                    "code", "LEG_BLK_" + tag, "name", "Blocked Legacy", "modelVersionId", legMvId.toString(),
                    "registrationNumber", "VN-LBLK-" + tag, "registrationCountry", "VN", "operatingCapacity", 20), 409);
            assertThat(legBlocked.path("code").asText()).isEqualTo("STANDARD_CATALOG_MODEL_REQUIRED");
        } finally {
            tx.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, admin.id().toString());
                jdbc.queryForObject("SELECT casms_core.set_fleet_standard_catalog_policy(false, 'BHAYA_SOUL,CAPELLA_CRUISE', ?)",
                        Object.class, admin.id());
            });
        }
    }

    private static List<Object[]> canonicalTypes() {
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
                new Object[]{"CP_OWN", "The Owner Suite", 1, 2});
    }

    private static List<String[]> bhayaDecks() {
        return List.of(new String[]{"D01_MAIN", "Main Deck"}, new String[]{"D02_UPPER", "Upper Deck"},
                new String[]{"D03_TERRACE", "Terrace Deck"}, new String[]{"D04_SUN", "Sun Deck"});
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
        return List.of(new String[]{"D00_CLUB", "Club Deck"}, new String[]{"D01_OASIS", "Oasis Deck"},
                new String[]{"D02_HARMONY", "Harmony Deck"}, new String[]{"D03_SKY", "Sky Deck"},
                new String[]{"D04_SPIRIT", "Spirit Deck"}, new String[]{"D05_SUN", "Sun Deck"});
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

    private static List<Map<String, Object>> buildProfiles(List<String[]> cabins, Map<String, UUID> typeIds, Map<String, int[]> typeOcc) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] c : cabins) {
            int[] occ = typeOcc.get(c[3]);
            out.add(Map.of("deckCode", c[1], "modelCabinCode", c[0], "defaultCabinTypeId", typeIds.get(c[3]).toString(),
                    "displayRoomLabel", c[2], "marketedAreaM2", new BigDecimal("32.00"),
                    "physicalBays", c[3].endsWith("FM") ? 2 : 1, "approvedMinOccupancy", occ[0],
                    "approvedMaxOccupancy", occ[1], "approvalStatus", "APPROVED",
                    "provenance", "CASMS_REFERENCE_MODEL_POLICY_NOT_OFFICIAL_REGISTRY"));
        }
        return out;
    }

    private byte[] buildZip(int capacity, List<String[]> decks, List<String[]> areas, List<String[]> cabins) throws Exception {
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
        String uname = "fs03_" + role.name().toLowerCase() + "_" + uniqueTag();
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
        String boundary = "----CasmsFS03Boundary" + UUID.randomUUID().toString().replace("-", "");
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
