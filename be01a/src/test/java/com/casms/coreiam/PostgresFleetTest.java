package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresFleetTest {
    private static final String MODELS = "/api/ship-models";
    private static final String SHIPS = "/api/ships";
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final List<Integer> IDENTITY = List.of(
        1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
        "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Flyway flyway;
    @Autowired FleetShips fleetShips;
    @Autowired AccountDirectory accounts;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @Test
    void be03ModelImportUsesExplicitCapabilitiesAndImmutableVersions() throws Exception {
        var provisioner = ops(FLEET);
        var ordinary = identity("OPERATIONS_MANAGER");
        var admin = identity("ADMIN");
        var manager = identity("SHIP_MANAGER");
        String modelCode = code("MODEL");
        var create = Map.of("code", modelCode, "name", "Manifest fixture", "manifest", manifest());
        expect("POST", MODELS, null, create, 401);
        expect("POST", MODELS, ordinary, create, 403);
        expect("POST", MODELS, provisioner, create, 403);
        expect("POST", MODELS, manager, create, 403);
        var model = expect("POST", MODELS, admin, create, 201);
        assertThat(model.path("version").path("manifestSha256").asText()).matches("[0-9a-fA-F]{64}");
        expect("POST", MODELS, admin, create, 409);
        var invalid = new HashMap<>(manifest());
        invalid.put("schemaVersion", 99);
        expect("POST", MODELS, admin, Map.of("code", code("BAD"), "name", "Invalid", "manifest", invalid), 400);
        invalid = new HashMap<>(manifest());
        invalid.remove("lengthMeters");
        expect("POST", MODELS, admin, Map.of("code", code("BAD"), "name", "Invalid", "manifest", invalid), 400);
        invalid = new HashMap<>(manifest());
        invalid.put("areas", List.of(area("ROOM", "MISSING", IDENTITY)));
        expect("POST", MODELS, admin, Map.of("code", code("BAD"), "name", "Invalid", "manifest", invalid), 400);
        invalid = new HashMap<>(manifest());
        invalid.put("areas", List.of(area("ROOM", "D1", List.of(1, 0, 0))));
        expect("POST", MODELS, admin, Map.of("code", code("BAD"), "name", "Invalid", "manifest", invalid), 400);

        String modelId = id(model);
        String oldVersion = id(model.path("version"));
        var ship = createShip(manager, manager, oldVersion);
        String versions = MODELS + "/" + modelId + "/versions";
        expect("POST", versions, ordinary, Map.of("manifest", manifest()), 403);
        var revised = new HashMap<>(manifest());
        revised.put("lengthMeters", 81);
        var next = expect("POST", versions, admin, Map.of("manifest", revised), 201);
        assertThat(id(next)).isNotEqualTo(oldVersion);
        assertThat(next.path("version").asInt()).isEqualTo(2);
        // R2-F03: Ship Manager can read ACTIVE catalog versions (2) while ship remains pinned to oldVersion
        expect("GET", versions + "/" + id(next), manager, null, 200);
        var scopedVersions = expect("GET", versions, manager, null, 200);
        assertThat(scopedVersions.path("total").asInt()).isEqualTo(2);
        assertThat(expect("GET", SHIPS + "/" + id(ship), manager, null, 200).path("modelVersionId").asText())
            .isEqualTo(oldVersion);
        assertThat(jdbc.queryForObject("select count(*) from casms_core.ship_model_version where model_id=?",
            Integer.class, UUID.fromString(modelId))).isEqualTo(2);
        assertThatThrownBy(() -> jdbc.update("update casms_core.ship_model_version set capacity=60 where id=?",
            UUID.fromString(oldVersion))).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void be03ProvisioningConsumesBothGrantsAndRollsBackWhenManagerIsInvalid() throws Exception {
        var provisioner = ops(FLEET);
        var provisionOnly = ops(List.of("SHIP_PROVISION"));
        var admin = identity("ADMIN");
        var manager = identity("SHIP_MANAGER");
        var unassigned = identity("SHIP_MANAGER");
        var passenger = identity("PASSENGER");
        String model = version(admin);
        var body = shipBody(manager, model, code("SHIP"), 75);
        expect("POST", SHIPS, provisionOnly, body, 403);
        expect("POST", SHIPS, provisioner, body, 403);
        expect("POST", SHIPS, admin, body, 403);
        String invalidCode = code("BAD");
        expect("POST", SHIPS, manager, shipBody(passenger, model, invalidCode, 75), 403);
        assertThat(jdbc.queryForObject("select count(*) from casms_core.ship where code=?", Integer.class, invalidCode))
            .isZero();
        expect("POST", SHIPS, manager, shipBody(manager, UUID.randomUUID().toString(), code("BAD"), 75), 404);
        expect("POST", SHIPS, manager, shipBody(manager, model, code("BAD"), 85), 409);

        var ship = expect("POST", SHIPS, manager, body, 201);
        String path = SHIPS + "/" + id(ship);
        var patch = Map.of("name", "New operational label", "operatingCapacity", 74, "status", "ACTIVE", "revision", 0);
        expect("PATCH", path, unassigned, patch, 403);
        assertThatThrownBy(() -> fleetShips.edit(accounts.byId(unassigned.userId()).principal(),
            UUID.fromString(id(ship)), new FleetDtos.ShipPatch("Denied", 74, FleetDtos.ShipOperationalStatus.ACTIVE, 0L)))
            .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                exception -> assertThat(exception.getStatusCode().value()).isEqualTo(403));
        expect("PATCH", path, admin, patch, 403);
        expect("PATCH", path, manager, Map.of("name", "Other", "operatingCapacity", 74, "status", "ACTIVE",
            "revision", 0, "modelVersionId", model), 400);
        expect("PATCH", path, manager, patch, 200);
        expect("PATCH", path, manager, patch, 409);
        assertThatThrownBy(() -> jdbc.update("insert into casms_core.fleet_capability(user_id,capability) values (?,?)",
            manager.userId(), "SHIP_PROVISION")).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.ship set model_version_id=? where id=?",
            UUID.fromString(version(admin)), UUID.fromString(id(ship))))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void be03ReassignmentIsAtomicAndRevokesPriorScopeImmediately() throws Exception {
        var admin = identity("ADMIN");
        var provisioner = ops(FLEET);
        var current = identity("SHIP_MANAGER");
        var next = identity("SHIP_MANAGER");
        var other = identity("SHIP_MANAGER");
        var passenger = identity("PASSENGER");
        var ship = createShip(current, current, version(admin));
        String path = SHIPS + "/" + id(ship);
        String transfer = path + "/manager/reassign";
        expect("POST", transfer, current, assignment(next, 0), 403);
        expect("POST", transfer, provisioner, assignment(passenger, 0), 409);
        expect("GET", path, current, null, 200);

        var a = CompletableFuture.supplyAsync(() -> postStatus(transfer, provisioner, assignment(next, 0)));
        var b = CompletableFuture.supplyAsync(() -> postStatus(transfer, provisioner, assignment(other, 0)));
        assertThat(List.of(a.join(), b.join())).containsExactlyInAnyOrder(200, 409);
        var winner = a.join() == 200 ? next : other;
        var loser = a.join() == 200 ? other : next;
        expect("GET", path, current, null, 403);
        var currentShip = expect("GET", path, winner, null, 200);
        expect("GET", path, loser, null, 403);
        UUID shipId = UUID.fromString(id(ship));
        assertThat(jdbc.queryForObject("""
            select count(*) from casms_core.ship_manager_assignment where ship_id=? and effective_to is null
            """, Integer.class, shipId)).isOne();
        assertThat(jdbc.queryForObject("""
            select count(*) from casms_core.ship_manager_assignment where ship_id=? and effective_to is not null
            """, Integer.class, shipId)).isOne();
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.ship_manager_assignment(ship_id,manager_user_id,assigned_by,assigned_at,
                effective_from,assignment_status,reason)
            values (?,?,?,now(),now(),'ACTIVE','invalid duplicate')
            """, shipId, loser.userId(), provisioner.userId())).isInstanceOf(org.springframework.dao.DataAccessException.class);
        var decommission = Map.of("reason", "End fleet QA fixture", "revision", currentShip.path("revision").asLong());
        expect("POST", path + "/decommission", identity("OPERATIONS_MANAGER"), decommission, 403);
        var ended = expect("POST", path + "/decommission", provisioner, decommission, 200);
        assertThat(ended.path("status").asText()).isEqualTo("DECOMMISSIONED");
        expect("GET", path, winner, null, 403);
        assertThat(jdbc.queryForObject("""
            select count(*) from casms_core.ship_manager_assignment where ship_id=? and effective_to is null
            """, Integer.class, shipId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from casms_core.ship_manager_assignment where ship_id=?",
            Integer.class, shipId)).isEqualTo(2);
    }

    @Test
    void be03SupplierDashboardsUseRealTenantRowsAndRestrictAggregate() throws Exception {
        var a = supplier();
        var b = supplier();
        String own = "/api/supplier/me";
        expect("POST", own + "/products", a, Map.of("code", code("A"), "name", "Only A", "unit", "piece"), 201);
        var aRow = expect("GET", own + "/dashboard", a, null, 200);
        var bRow = expect("GET", own + "/dashboard", b, null, 200);
        assertThat(aRow.path("supplierId").asText()).isEqualTo(a.supplierId().toString());
        assertThat(bRow.path("supplierId").asText()).isEqualTo(b.supplierId().toString());
        assertThat(aRow.path("productCount").asInt()).isOne();
        assertThat(bRow.path("productCount").asInt()).isZero();
        expect("GET", own + "/dashboard?supplierId=" + b.supplierId(), a, null, 400);
        String all = "/api/internal/supplier-dashboards";
        expect("GET", all, a, null, 403);
        for (String role : List.of("ADMIN", "OPERATIONS_MANAGER", "SHIP_MANAGER", "PASSENGER")) {
            expect("GET", all, identity(role), null, 403);
        }
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        var seenSupplierIds = new java.util.ArrayList<String>();
        for (int p = 0; p < 10; p++) {
            var aggregate = expect("GET", all + "?size=100&page=" + p, asm, null, 200);
            var ids = aggregate.findValuesAsText("supplierId");
            if (ids.isEmpty()) break;
            seenSupplierIds.addAll(ids);
        }
        assertThat(seenSupplierIds).contains(a.supplierId().toString(), b.supplierId().toString());
        assertThat(jdbc.queryForObject("select count(*) from casms_core.product where supplier_id=?",
            Integer.class, b.supplierId())).isZero();
    }

    @Test
    void be03OnboardPlacementUsesExactAreaAndShipModel() throws Exception {
        var admin = identity("ADMIN");
        var manager = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        String model = version(admin);
        var ship = createShip(manager, manager, model);
        var wrong = createShip(manager, manager, version(admin));
        var area = areas(ship, manager).get(0);
        var foreignArea = areas(wrong, manager).get(0);
        var offering = expect("POST", "/api/internal/ship-activities", asm,
            Map.of("code", code("OFFER"), "name", "Briefing", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "requiresReservation", false), 201);
        String offeringId = id(offering);
        expect("POST", "/api/internal/ship-activities/" + offeringId + "/activate", asm, Map.of("revision", 0), 200);
        String path = SHIPS + "/" + id(ship) + "/offering-placements";
        var mismatch = expect("POST", path, asm, Map.of("offeringId", offeringId,
            "modelVersionId", wrong.path("modelVersionId").asText(), "shipAreaId", id(foreignArea)), 422);
        assertThat(mismatch.toString()).contains("ACTIVITY_AREA_MODEL_MISMATCH");
        expect("POST", path, asm, Map.of("offeringId", offeringId,
            "modelVersionId", model, "shipAreaId", id(area), "operatingConditions", "Safety briefing"), 201);
        expect("GET", path, manager, null, 200);
        assertThatThrownBy(() -> jdbc.update("""
            update casms_core.ship_area set operating_capacity=99 where id=?
            """, UUID.fromString(id(area)))).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void be03PosMoveIsSerializedAndKeepsHistoricalLocation() throws Exception {
        var admin = identity("ADMIN");
        var manager = identity("SHIP_MANAGER");
        String model = version(admin);
        var ship = createShip(manager, manager, model);
        var other = createShip(manager, manager, model);
        var areas = areas(ship, manager);
        String first = id(areas.get(0));
        String second = id(areas.get(1));
        String foreignArea = id(areas(other, manager).get(0));
        String devices = SHIPS + "/" + id(ship) + "/pos-devices";
        expect("POST", devices + "/" + UUID.randomUUID() + "/placements", manager,
            Map.of("shipAreaId", first, "revision", 0), 404);
        var device = expect("POST", devices, manager,
            Map.of("code", code("POS"), "serialNumber", code("SERIAL"), "deviceType", "TERMINAL"), 201);
        String devicePath = devices + "/" + id(device);
        String placements = devicePath + "/placements";
        assertThat(postStatus(placements, manager, Map.of("shipAreaId", foreignArea, "revision", 0)))
            .isIn(404, 422);
        var a = CompletableFuture.supplyAsync(() ->
            postStatus(placements, manager, Map.of("shipAreaId", first, "revision", 0)));
        var b = CompletableFuture.supplyAsync(() ->
            postStatus(placements, manager, Map.of("shipAreaId", first, "revision", 0)));
        assertThat(List.of(a.join(), b.join())).containsExactlyInAnyOrder(201, 409);
        var current = expect("GET", devicePath, manager, null, 200);
        expect("POST", placements, manager, Map.of("shipAreaId", first, "revision", current.path("revision").asLong()), 409);
        expect("POST", placements, manager, Map.of("shipAreaId", second, "revision", current.path("revision").asLong()), 201);

        UUID deviceId = UUID.fromString(id(device));
        assertThat(jdbc.queryForObject("""
            select ship_area_id from casms_core.pos_placement where device_id=? and released_at is not null
            """, UUID.class, deviceId)).isEqualTo(UUID.fromString(first));
        assertThat(jdbc.queryForObject("""
            select ship_area_id from casms_core.pos_placement where device_id=? and released_at is null
            """, UUID.class, deviceId)).isEqualTo(UUID.fromString(second));
        expect("GET", placements, manager, null, 200);
        var historicalPlacementId = jdbc.queryForObject("""
            select id from casms_core.pos_placement where device_id=? and released_at is not null
            """, UUID.class, deviceId);
        var historicalScan = jdbc.queryForObject("""
            select placed_at from casms_core.pos_placement where device_id=? and released_at is not null
            """, java.time.OffsetDateTime.class, deviceId);
        assertThat(jdbc.queryForObject("""
            select ship_area_id from casms_core.pos_placement where device_id=?
              and tstzrange(placed_at,released_at,'[)') @> ?::timestamptz
            """, UUID.class, deviceId, historicalScan)).isEqualTo(UUID.fromString(first));
        // HTTP as-of historical placement query & immutable placement-by-ID lookup after move
        var asOf = expect("GET", placements + "?at=" + java.net.URLEncoder.encode(historicalScan.toString(), java.nio.charset.StandardCharsets.UTF_8), manager, null, 200);
        assertThat(asOf.path("total").asInt()).isOne();
        assertThat(asOf.path("items").get(0).path("shipAreaId").asText()).isEqualTo(first);
        var byIdBeforeRetire = expect("GET", SHIPS + "/" + id(ship) + "/pos-placements/" + historicalPlacementId, manager, null, 200);
        assertThat(byIdBeforeRetire.path("shipAreaId").asText()).isEqualTo(first);
        var moved = expect("GET", devicePath, manager, null, 200);
        var inactive = expect("PATCH", devicePath, manager,
            Map.of("status", "INACTIVE", "revision", moved.path("revision").asLong()), 200);
        expect("POST", placements, manager, Map.of("shipAreaId", first, "revision", inactive.path("revision").asLong()), 409);
        var retired = expect("PATCH", devicePath, manager,
            Map.of("status", "RETIRED", "revision", inactive.path("revision").asLong()), 200);
        expect("PATCH", devicePath, manager, Map.of("status", "ACTIVE", "revision", retired.path("revision").asLong()), 409);
        assertThat(jdbc.queryForObject("""
            select count(*) from casms_core.pos_placement where device_id=? and released_at is null
            """, Integer.class, deviceId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from casms_core.pos_placement where device_id=?",
            Integer.class, deviceId)).isEqualTo(2);
        // Historical placement remains queryable by API even after device retirement, and composite FK target exists
        var byIdAfterRetire = expect("GET", SHIPS + "/" + id(ship) + "/pos-placements/" + historicalPlacementId, manager, null, 200);
        assertThat(byIdAfterRetire.path("shipAreaId").asText()).isEqualTo(first);
        assertThat(jdbc.queryForObject("""
            select count(*) from pg_constraint where conname='pos_placement_ref_key'
            """, Integer.class)).isOne();
        assertThatThrownBy(() -> jdbc.update("delete from casms_core.pos_placement where device_id=?", deviceId))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void be03ZipGlbBundleImportVerifiesBinarySha256AndSceneNodes() throws Exception {
        var admin = identity("ADMIN");
        var provisioner = ops(FLEET);
        var ordinary = identity("OPERATIONS_MANAGER");
        byte[] glb = ShipManifestValidatorTest.buildGlb(List.of("D1", "ROOM", "HALL"));
        String expectedSha = ShipManifestValidatorTest.sha256(glb);
        var manifest = new HashMap<>(manifest());
        manifest.put("assets", Map.of("full", "models/vessel.glb"));
        byte[] validZip = ShipManifestValidatorTest.buildZip(Map.of(
            "manifest.json", json.writeValueAsBytes(manifest),
            "models/vessel.glb", glb));

        String modelCode = code("ZIPMOD");
        String importUrl = MODELS + "/import-bundle?code=" + modelCode + "&name=Zip+Vessel";
        assertThat(postMultipart(importUrl, ordinary, validZip).statusCode()).isEqualTo(403);
        assertThat(postMultipart(importUrl, provisioner, validZip).statusCode()).isEqualTo(403);
        var createdResp = postMultipart(importUrl, admin, validZip);
        assertThat(createdResp.statusCode()).isEqualTo(201);
        var created = json.readTree(createdResp.body());
        assertThat(created.path("version").path("manifest").path("assetReference").asText()).isEqualTo("models/vessel.glb");
        assertThat(created.path("version").path("manifest").path("assetSha256").asText()).isEqualTo(expectedSha);
        assertThat(created.path("version").path("binaryAssetAvailable").asBoolean()).isTrue();

        // Download persisted binary GLB and verify exact byte digest, headers, and RBAC
        String v1AssetPath = MODELS + "/" + id(created) + "/versions/" + id(created.path("version")) + "/asset";
        var dl = getBytes(v1AssetPath, admin);
        assertThat(dl.statusCode()).isEqualTo(200);
        assertThat(dl.headers().firstValue("Content-Type").orElse("")).contains("model/gltf-binary");
        assertThat(dl.headers().firstValue("ETag").orElse("")).isEqualTo("\"" + expectedSha + "\"");
        assertThat(dl.body()).isEqualTo(glb);
        assertThat(ShipManifestValidatorTest.sha256(dl.body())).isEqualTo(expectedSha);

        // Unauthorized roles denied; SHIP_MANAGER can read ACTIVE catalog version asset for self-provision (R2-F03)
        assertThat(getBytes(v1AssetPath, null).statusCode()).isEqualTo(401);
        assertThat(getBytes(v1AssetPath, identity("PASSENGER")).statusCode()).isEqualTo(403);
        var manager = identity("SHIP_MANAGER");
        var nextManager = identity("SHIP_MANAGER");
        assertThat(getBytes(v1AssetPath, manager).statusCode()).isEqualTo(200);

        var ship = createShip(manager, manager, id(created.path("version")));
        expect("POST", SHIPS + "/" + id(ship) + "/manager/reassign", provisioner, assignment(nextManager, 0), 200);
        assertThat(getBytes(v1AssetPath, nextManager).statusCode()).isEqualTo(200);

        // Metadata-only JSON revision reports binaryAssetAvailable=false and returns 404 on /asset
        var metaModel = expect("POST", MODELS, admin, Map.of("code", code("META"), "name", "Meta", "manifest", manifest()), 201);
        assertThat(metaModel.path("version").path("binaryAssetAvailable").asBoolean()).isFalse();
        assertThat(getBytes(MODELS + "/" + id(metaModel) + "/versions/" + id(metaModel.path("version")) + "/asset", admin).statusCode())
            .isEqualTo(404);

        // Tampered declared SHA-256 rejected 400
        var tamperedManifest = new HashMap<>(manifest);
        tamperedManifest.put("assetSha256", "f".repeat(64));
        byte[] tamperedZip = ShipManifestValidatorTest.buildZip(Map.of(
            "manifest.json", json.writeValueAsBytes(tamperedManifest),
            "models/vessel.glb", glb));
        assertThat(postMultipart(MODELS + "/import-bundle?code=" + code("BADSHA") + "&name=Bad", admin, tamperedZip).statusCode())
            .isEqualTo(400);

        // Missing GLB scene node rejected 400
        byte[] partialGlb = ShipManifestValidatorTest.buildGlb(List.of("D1", "ROOM"));
        byte[] missingNodeZip = ShipManifestValidatorTest.buildZip(Map.of(
            "manifest.json", json.writeValueAsBytes(manifest),
            "models/vessel.glb", partialGlb));
        assertThat(postMultipart(MODELS + "/import-bundle?code=" + code("BADNODE") + "&name=Bad", admin, missingNodeZip).statusCode())
            .isEqualTo(400);

        // New immutable version via ZIP/GLB bundle import (same GLB bytes deduplicated in blob table!)
        var v2Manifest = new HashMap<>(manifest);
        v2Manifest.put("lengthMeters", 82);
        byte[] v2Zip = ShipManifestValidatorTest.buildZip(Map.of(
            "manifest.json", json.writeValueAsBytes(v2Manifest),
            "models/vessel.glb", glb));
        var v2Resp = postMultipart(MODELS + "/" + id(created) + "/versions/import-bundle", admin, v2Zip);
        assertThat(v2Resp.statusCode()).isEqualTo(201);
        var v2 = json.readTree(v2Resp.body());
        assertThat(v2.path("version").asInt()).isEqualTo(2);
        assertThat(v2.path("binaryAssetAvailable").asBoolean()).isTrue();
        assertThat(v2.path("manifest").path("assetSha256").asText()).isEqualTo(expectedSha);
        assertThat(jdbc.queryForObject("select count(*) from casms_core.ship_model_asset_blob where sha256=?",
            Integer.class, expectedSha)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from casms_core.ship_model_version_asset where asset_sha256=?",
            Integer.class, expectedSha)).isEqualTo(2);
        assertThat(getBytes(MODELS + "/" + id(created) + "/versions/" + id(v2) + "/asset", nextManager).statusCode())
            .isEqualTo(200);
    }

    private HttpResponse<byte[]> getBytes(String path, Actor actor) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(25)).GET();
        if (actor != null) {
            builder.header("Authorization", "Bearer " + actor.jwt());
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<String> postMultipart(String path, Actor actor, byte[] zipBytes) throws Exception {
        String boundary = "----CasmsBe03Boundary" + UUID.randomUUID().toString().replace("-", "");
        var out = new java.io.ByteArrayOutputStream();
        out.write(("--" + boundary + "\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.write("Content-Disposition: form-data; name=\"file\"; filename=\"bundle.zip\"\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.write("Content-Type: application/zip\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        out.write(zipBytes);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()));
        if (actor != null) {
            builder.header("Authorization", "Bearer " + actor.jwt());
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void be03FlywayValidatesAllPhasesAndKeepsMigrationHistoryProtected() {
        assertThat(jdbc.queryForObject("show server_version_num", Integer.class)).isGreaterThanOrEqualTo(170000);
        // DB-FINAL.2 + SC01-F-R1 + IAM-R01 + IAM-04 + IAM-R02 + FLEET-STANDARD-01.2 + BE-W2-03 lineage-aware Flyway verification: accepts either full historical V1-V48 OR baseline B40 + V41..V48
        int failedCount = jdbc.queryForObject("select count(*) from public.flyway_schema_history where not success", Integer.class);
        assertThat(failedCount).isEqualTo(0);
        int latestVersion = jdbc.queryForObject(
                "select max(CAST(version AS integer)) from public.flyway_schema_history where success and version ~ '^[0-9]+$'",
                Integer.class);
        assertThat(latestVersion).isEqualTo(52);
        int successCount = jdbc.queryForObject("select count(*) from public.flyway_schema_history where success", Integer.class);
        boolean isBaselineLineage = Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from public.flyway_schema_history where success and type = 'SQL_BASELINE' and version = '40')",
                Boolean.class));
        if (isBaselineLineage) {
            assertThat(successCount).isGreaterThanOrEqualTo(13);
        } else {
            assertThat(successCount).isEqualTo(52);
        }
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("""
            select has_table_privilege(current_user, 'casms_core.fleet_capability', 'INSERT')
               or has_table_privilege(current_user, 'public.flyway_schema_history', 'UPDATE')
               or has_schema_privilege(current_user, 'casms_core', 'CREATE')
            """, Boolean.class)).isFalse();
    }

    @Test
    void be03RecordsCoreRuntimeContractAndRetainsKnownRoutes() throws Exception {
        Map<String, Object> operations = new java.util.TreeMap<>();
        var schemaTypes = new java.util.TreeMap<String, Map<String, Object>>();
        for (var entry : mappings.getHandlerMethods().entrySet()) {
            var handler = entry.getValue();
            if (!handler.getBeanType().getPackageName().equals("com.casms.coreiam")) continue;
            Map<String, Object> operation = new HashMap<>();
            operation.put("controller", handler.getBeanType().getSimpleName());
            operation.put("handler", handler.getMethod().getName());
            operation.put("responseType", contractType(handler.getMethod().getGenericReturnType(), schemaTypes));
            for (var parameter : handler.getMethodParameters()) {
                if (parameter.hasParameterAnnotation(RequestBody.class)) {
                    operation.put("requestType", contractType(parameter.getGenericParameterType(), schemaTypes));
                }
                if (parameter.hasParameterAnnotation(org.springframework.web.bind.annotation.RequestParam.class)) {
                    operation.put("query", true);
                }
            }
            var response = handler.getMethodAnnotation(org.springframework.web.bind.annotation.ResponseStatus.class);
            if (response != null) operation.put("success", response.value().value());
            for (var path : entry.getKey().getPatternValues()) {
                for (var verb : entry.getKey().getMethodsCondition().getMethods()) {
                    assertThat(operations.put(verb + " " + path, operation)).isNull();
                }
            }
        }
        assertThat(operations.keySet()).contains("POST /api/auth/register", "POST /api/supplier/me/products",
            "POST /api/ship-models", "POST /api/ships", "GET /api/supplier/me/dashboard");
        var openApi = json.readTree(Path.of("docs/BE03_OPENAPI.json").toFile());
        var documented = new java.util.TreeSet<String>();
        openApi.path("paths").fields().forEachRemaining(path ->
            path.getValue().fieldNames().forEachRemaining(verb ->
                documented.add(verb.toUpperCase(java.util.Locale.ROOT) + " " + path.getKey())));
        assertThat(documented).isEqualTo(operations.keySet());
        var indexed = new java.util.TreeSet<String>();
        var inventory = Path.of("docs/sequence-diagrams");
        var entry = java.util.regex.Pattern.compile("^\\| (GET|POST|PUT|PATCH|DELETE) \\| ([^ ]+) \\| .*\\(([^)]+\\.md)\\) \\|$");
        for (String line : Files.readAllLines(inventory.resolve("BE03_API_INVENTORY.md"))) {
            var match = entry.matcher(line);
            if (!match.matches()) continue;
            String route = match.group(1) + " " + match.group(2);
            indexed.add(route);
            String diagram = Files.readString(inventory.resolve(match.group(3))).replace("\r\n", "\n");
            assertThat(diagram).contains(route).contains("```mermaid\nsequenceDiagram");
            int depth = 0;
            for (String content : diagram.split("```", -1)[1].lines().toList()) {
                if (content.strip().matches("(alt|opt|loop|par|critical) .*")) depth++;
                if (content.strip().equals("end")) depth--;
                assertThat(depth).isNotNegative();
            }
            assertThat(depth).isZero();
        }
        assertThat(indexed).isEqualTo(operations.keySet());
        Files.createDirectories(Path.of("target"));
        json.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/be03-runtime-contract.json").toFile(),
            Map.of("operations", operations, "schemaTypes", schemaTypes));
    }

    private Object contractType(java.lang.reflect.Type type, Map<String, Map<String, Object>> types) {
        if (type instanceof java.lang.reflect.ParameterizedType parameterized) {
            var arguments = java.util.Arrays.stream(parameterized.getActualTypeArguments())
                .map(argument -> contractType(argument, types)).toList();
            return Map.of("raw", parameterized.getRawType().getTypeName(), "arguments", arguments);
        }
        if (!(type instanceof Class<?> candidate)) return type.getTypeName();
        if (candidate.isRecord() && !types.containsKey(candidate.getSimpleName())) {
            Map<String, Object> fields = new java.util.LinkedHashMap<>();
            types.put(candidate.getSimpleName(), fields);
            for (var component : candidate.getRecordComponents()) {
                fields.put(component.getName(), contractType(component.getGenericType(), types));
            }
        }
        return candidate.isRecord() ? candidate.getSimpleName() : candidate.getName();
    }

    private JsonNode areas(JsonNode ship, Actor manager) throws Exception {
        var result = expect("GET", SHIPS + "/" + id(ship) + "/areas", manager, null, 200);
        return result.isArray() ? result : result.path("items");
    }

    @Test
    void be03ShoreUsesCanonicalOfferingAndRejectsWrongPortOrTenant() throws Exception {
        var ops = identity("OPERATIONS_MANAGER");
        var owner = supplier();
        var other = supplier();
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHORE_ACTIVITY')",
            owner.supplierId());
        var port = expect("POST", "/api/ports", ops, Map.of("code",code("PORT"),"name","Port","countryCode","VN"), 201);
        var otherPort = expect("POST", "/api/ports", ops, Map.of("code",code("PORT"),"name","Other port","countryCode","VN"), 201);
        var destination = expect("POST", "/api/ports/" + id(port) + "/destinations", ops,
            Map.of("code", code("DEST"), "name", "Shore location"), 201);
        var offer = expect("POST", "/api/supplier/me/offerings", owner,
            Map.of("code", code("SHORE"), "name", "Guided activity", "kind", "ACTIVITY",
                "locationType", "ONSHORE", "requiresReservation", false), 201);
        String path = "/api/supplier/me/offerings/" + id(offer);
        expect("POST", path + "/activate", owner, Map.of("revision", 0), 409);
        expect("PUT", path + "/shore-location", other,
            Map.of("portId", id(port), "destinationId", id(destination)), 404);
        int wrongPort = request("PUT", path + "/shore-location", owner,
            Map.of("portId", id(otherPort), "destinationId", id(destination))).statusCode();
        assertThat(wrongPort).isIn(400, 404, 409, 422);
        expect("PUT", path + "/shore-location", owner,
            Map.of("portId", id(port), "destinationId", id(destination), "operatingConditions", "Confirm tide"), 200);
        expect("GET", path + "/shore-location", other, null, 404);
        var updated = expect("GET", path, owner, null, 200);
        expect("POST", path + "/activate", owner, Map.of("revision", updated.path("revision").asLong()), 200);
        assertThat(jdbc.queryForObject("select count(*) from casms_core.offering where id=? and location_type='ONSHORE'",
            Integer.class, UUID.fromString(id(offer)))).isOne();
    }

    @Test
    void be03CommercialActivitiesBecomeOperationalOnlyWithApprovedOwnRate() throws Exception {
        var admin = identity("ADMIN");
        var finance = identity("FINANCE_OFFICER");
        var manager = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        var supplier = supplier();
        String model = version(admin);
        var ship = createShip(manager, manager, model);
        var area = areas(ship, manager).get(0);
        var offering = expect("POST", "/api/supplier/me/offerings", supplier,
            Map.of("code", code("OFFER"), "name", "Supplier activity", "kind", "ACTIVITY", "locationType", "ONBOARD",
                "capacity", 20, "requiresReservation", false), 201);
        String offeringId = id(offering);
        expect("POST", "/api/supplier/me/offerings/" + offeringId + "/activate", supplier, Map.of("revision", 0), 200);
        String placement = SHIPS + "/" + id(ship) + "/offering-placements";
        var request = Map.of("offeringId", offeringId, "modelVersionId", model, "shipAreaId", id(area));
        var configured = expect("POST", placement, asm, request, 201);
        assertThat(configured.path("operationallyEligible").asBoolean()).isFalse();

        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        String supplierContracts = "/api/suppliers/" + supplier.supplierId() + "/contracts";
        var contract = expect("POST", supplierContracts, asm, Map.of("code", code("CONTRACT"), "validFrom", today.minusDays(1),
            "validTo", today.plusMonths(5), "signedOn", today.minusDays(2), "documentRef", "fixture.pdf",
            "terms", "Operational test"), 201);
        String contractPath = supplierContracts + "/" + id(contract);
        var submitted = expect("POST", contractPath + "/submit", asm,
            Map.of("revision", contract.path("revision").asLong()), 200);
        expect("POST", contractPath + "/approve", finance, Map.of("revision", submitted.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + id(contract) + "/rates", supplier,
            Map.of("offeringId", offeringId, "priceVnd", 123000, "commissionRate", new java.math.BigDecimal("0.2"),
                "effectiveFrom", today, "effectiveTo", today.plusDays(10)), 201);
        // BE-02 (UI-07): Direct rate activation on ACTIVE contract makes placement operationally eligible immediately
        assertThat(expect("GET", placement, manager, null, 200).path("items").get(0)
            .path("operationallyEligible").asBoolean()).isTrue();
        expect("POST", contractPath + "/rates/" + id(rate) + "/approve", finance, Map.of("revision", rate.path("revision").asLong()), 200);
        var eligible = expect("GET", placement, manager, null, 200).path("items").get(0);
        assertThat(eligible.path("operationallyEligible").asBoolean()).isTrue();
        expect("PATCH", SHIPS + "/" + id(ship) + "/areas/" + id(area), manager,
            Map.of("revision", area.path("revision").asLong(), "status", "ACTIVE", "operatingCapacity", 15), 200);
        var resized = expect("GET", placement, manager, null, 200).path("items").get(0);
        assertThat(id(resized)).isEqualTo(id(eligible));
        assertThat(resized.path("operationallyEligible").asBoolean()).isFalse();
    }

    private Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
            "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
            "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
            "areas", List.of(area("ROOM", "D1", IDENTITY), area("HALL", "D1", IDENTITY)));
    }

    private Map<String, Object> area(String code, String deck, List<Integer> matrix) {
        return Map.of("code", code, "deckCode", deck, "name", code, "areaType", "ACTIVITY_SPACE", "capacity", 35,
            "geometry", Map.of("worldMatrix", matrix));
    }

    private String version(Actor actor) throws Exception {
        return id(expect("POST", MODELS, actor, Map.of("code", code("MODEL"), "name", "Vessel model",
            "manifest", manifest()), 201).path("version"));
    }

    private Map<String, Object> shipBody(Actor manager, String model, String code, int capacity) {
        return Map.of("code", code, "name", "Vessel fixture", "modelVersionId", model,
            "registrationNumber", code, "registrationCountry", "VN", "operatingCapacity", capacity,
            "managerUserId", manager.userId(), "reason", "Initial QA assignment");
    }

    private JsonNode createShip(Actor ops, Actor manager, String version) throws Exception {
        return expect("POST", SHIPS, ops, shipBody(manager, version, code("SHIP"), 75), 201);
    }

    private Map<String, Object> assignment(Actor manager, int revision) {
        return Map.of("managerUserId", manager.userId(), "reason", "QA transfer", "revision", revision);
    }

    private Actor ops(List<String> capabilities) throws Exception {
        var actor = identity("OPERATIONS_MANAGER");
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String capability : capabilities) {
            ddl.update("insert into casms_core.fleet_capability(user_id,capability) values (?,?)", actor.userId(), capability);
        }
        return actor;
    }

    private Actor supplier() throws Exception {
        UUID tenant = jdbc.queryForObject("""
            insert into casms_core.supplier(name,kind,status) values ('Fleet fixture','SERVICE_ACTIVITY','ACTIVE') returning id
            """, UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", tenant);
        return identity("SUPPLIER", tenant);
    }

    private Actor identity(String role) throws Exception {
        return identity(role, null);
    }

    private Actor identity(String role, UUID tenant) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "fleet-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("insert into casms_core.app_user(id,username,role,status,password_hash) values (?,?,?,'ACTIVE',?)",
                id, username, role, passwords.encode(PASSWORD));
            if (tenant != null) {
                jdbc.update("insert into casms_core.supplier_account(user_id,supplier_id) values (?,?)", id, tenant);
            }
        });
        String jwt = expect("POST", "/api/auth/login", null,
            Map.of("username", username, "password", PASSWORD), 200).path("accessToken").asText();
        return new Actor(id, tenant, jwt);
    }

    private int postStatus(String path, Actor actor, Object body) {
        try {
            return request("POST", path, actor, body).statusCode();
        } catch (Exception e) {
            throw new CompletionException(e);
        }
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int status) throws Exception {
        var response = request(method, path, actor, body);
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return response.body().isBlank() ? json.nullNode() : json.readTree(response.body());
    }

    private HttpResponse<String> request(String method, String path, Actor actor, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(25));
        if (actor != null) request.header("Authorization", "Bearer " + actor.jwt());
        if (body != null) request.header("Content-Type", "application/json");
        var publisher = body == null ? HttpRequest.BodyPublishers.noBody() :
            HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        return client.send(request.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String id(JsonNode row) {
        assertThat(row.path("id").isTextual()).as("resource id available").isTrue();
        return row.path("id").asText();
    }

    private static String code(String prefix) { return prefix + "-" + UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT); }

    private record Actor(UUID userId, UUID supplierId, String jwt) {}
}












