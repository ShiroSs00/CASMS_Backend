package com.casms.coreiam;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.FleetDtos.Capability.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class FleetModels {
    private static final String PROVISIONABLE_MODEL_SCOPE = """
            (ship_model.status = 'ACTIVE' AND EXISTS (
                SELECT 1 FROM casms_core.ship_model_version v
                WHERE v.model_id = ship_model.id AND v.status = 'ACTIVE'))
            OR EXISTS (SELECT 1 FROM casms_core.ship s
                JOIN casms_core.ship_model_version v ON v.id = s.model_version_id
                JOIN casms_core.ship_manager_assignment a ON a.ship_id = s.id AND a.assignment_status = 'ACTIVE'
                WHERE v.model_id = ship_model.id AND a.manager_user_id = ?)
            """;
    private static final String PROVISIONABLE_VERSION_SCOPE = """
            EXISTS (SELECT 1 FROM casms_core.ship_model m
                WHERE m.id = ship_model_version.model_id AND m.status = 'ACTIVE')
            OR EXISTS (SELECT 1 FROM casms_core.ship s
                WHERE s.model_version_id = ship_model_version.id AND casms_core.manages_ship(?, s.id))
            """;
    private final CatalogStore store;
    private final FleetAccess fleet;
    private final ObjectMapper json;

    FleetModels(CatalogStore store, FleetAccess fleet, ObjectMapper json) {
        this.store = store;
        this.fleet = fleet;
        this.json = json;
    }

    @Transactional(readOnly = true)
    Page<Model> models(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, ADMIN, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        var page = actor.role() == SHIP_MANAGER
                ? store.page("*", "casms_core.ship_model", PROVISIONABLE_MODEL_SCOPE, "name", filters, actor.id())
                : store.page("*", "casms_core.ship_model", "true", "name", filters);
        return FleetAccess.page(page, row -> model(row, null));
    }

    private static final String VERSION_FIELDS = """
            id, model_id, version, manifest_sha256, manifest::text AS manifest,
            EXISTS (SELECT 1 FROM casms_core.ship_model_version_asset a
                WHERE a.model_version_id = ship_model_version.id) AS binary_asset_available
            """;

    @Transactional(readOnly = true)
    ModelDetail detail(CorePrincipal actor, UUID model) {
        authorizeModel(actor, model);
        var m = modelRow(model);
        long versionCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_version WHERE model_id = ? AND status = 'ACTIVE'",
                Long.class, model);
        var latestRows = store.jdbc.queryForList("""
                SELECT
                """ + VERSION_FIELDS + """
                FROM casms_core.ship_model_version
                WHERE model_id = ? AND status = 'ACTIVE'
                ORDER BY version DESC LIMIT 1
                """, model);
        ModelVersion latest = latestRows.isEmpty() ? null : version(latestRows.getFirst());
        MappingCompleteness completeness = latest == null
                ? new MappingCompleteness(0, 0, 0, 0, 0, null, false)
                : versionCompleteness(latest.id(), null);
        return new ModelDetail(uuid(m, "id"), string(m, "code"), string(m, "name"), string(m, "status"),
                latest, versionCount, completeness);
    }

    @Transactional
    Model retire(CorePrincipal actor, UUID model) {
        fleet.requireCapabilities(actor, FLEET_MODEL_VERSION);
        var row = lockModelRow(model);
        if ("RETIRED".equals(string(row, "status"))) {
            throw error(CONFLICT, "MODEL_RETIRED", "status", "Ship model is already retired.");
        }
        long activeShips = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.ship s
                JOIN casms_core.ship_model_version v ON v.id = s.model_version_id
                WHERE v.model_id = ? AND s.status <> 'DECOMMISSIONED'
                """, Long.class, model);
        if (activeShips > 0) {
            throw error(CONFLICT, "MODEL_IN_USE_BY_ACTIVE_SHIPS", "modelId",
                    "Cannot retire ship model while active ships still reference it.");
        }
        long activeCruises = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise c
                JOIN casms_core.ship_model_version v ON v.id = c.model_version_id
                WHERE v.model_id = ? AND c.status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                """, Long.class, model);
        if (activeCruises > 0) {
            throw error(CONFLICT, "MODEL_IN_USE_BY_ACTIVE_CRUISES", "modelId",
                    "Cannot retire ship model while active cruises still reference it.");
        }
        store.changed(store.jdbc.update(
                "UPDATE casms_core.ship_model SET status = 'RETIRED', updated_by = ? WHERE id = ? AND status = 'ACTIVE'",
                actor.id(), model));
        return model(modelRow(model), null);
    }

    MappingCompleteness versionCompleteness(UUID modelVersionId, UUID shipId) {
        int deckCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_deck WHERE model_version_id = ?",
                Integer.class, modelVersionId);
        int areaCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_area WHERE model_version_id = ?",
                Integer.class, modelVersionId);
        int modelCabinCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_cabin WHERE model_version_id = ?",
                Integer.class, modelVersionId);
        var assetRows = store.jdbc.queryForList(
                "SELECT scene_node_count FROM casms_core.ship_model_version_asset WHERE model_version_id = ?",
                modelVersionId);
        boolean binaryAvailable = !assetRows.isEmpty();
        Integer sceneNodeCount = binaryAvailable ? integer(assetRows.getFirst(), "scene_node_count") : null;
        int boundPhysical = 0;
        int totalPhysical = 0;
        if (shipId != null) {
            totalPhysical = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_cabin WHERE ship_id = ?", Integer.class, shipId);
            boundPhysical = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_cabin WHERE ship_id = ? AND model_cabin_code IS NOT NULL",
                    Integer.class, shipId);
        }
        return new MappingCompleteness(deckCount, areaCount, modelCabinCount, boundPhysical, totalPhysical,
                sceneNodeCount, binaryAvailable);
    }

    @Transactional(readOnly = true)
    Page<ModelVersion> versions(CorePrincipal actor, UUID model, Map<String, String> filters) {
        authorizeModel(actor, model);
        String table = "casms_core.ship_model_version";
        String filter = "model_id = ? AND status = 'ACTIVE'";
        var page = actor.role() == SHIP_MANAGER
                ? store.page(VERSION_FIELDS, table, filter + " AND (" + PROVISIONABLE_VERSION_SCOPE + ")", "manifest_sha256", filters, model, actor.id())
                : store.page(VERSION_FIELDS, table, filter, "manifest_sha256", filters, model);
        return FleetAccess.page(page, this::version);
    }

    @Transactional(readOnly = true)
    ModelVersion version(CorePrincipal actor, UUID model, UUID version) {
        authorizeModel(actor, model);
        if (actor.role() == SHIP_MANAGER) {
            var scoped = store.jdbc.queryForList("""
                    SELECT
                    """ + VERSION_FIELDS + """
                    FROM casms_core.ship_model_version WHERE model_id = ? AND id = ? AND status = 'ACTIVE' AND (
                    """ + PROVISIONABLE_VERSION_SCOPE + ")", model, version, actor.id());
            if (scoped.isEmpty()) {
                throw error(FORBIDDEN);
            }
            return version(scoped.getFirst());
        }
        return version(versionRow(model, version));
    }

    @Transactional(readOnly = true)
    BinaryAsset versionAsset(CorePrincipal actor, UUID model, UUID version) {
        // Reuse exact revision-scoped authorization (SHIP_MANAGER strictly bound to currently assigned pinned revision)
        version(actor, model, version);
        var rows = store.jdbc.queryForList("""
                SELECT va.asset_reference, b.sha256, b.mime_type, b.byte_length, b.content
                FROM casms_core.ship_model_version_asset va
                JOIN casms_core.ship_model_asset_blob b ON b.sha256 = va.asset_sha256
                WHERE va.model_version_id = ?
                """, version);
        if (rows.isEmpty()) {
            throw error(NOT_FOUND);
        }
        var row = rows.getFirst();
        return new BinaryAsset(
                string(row, "asset_reference"),
                string(row, "sha256"),
                string(row, "mime_type"),
                count(row, "byte_length"),
                (byte[]) row.get("content"));
    }

    @Transactional
    Model provision(CorePrincipal actor, ModelCreate body) {
        fleet.requireCapabilities(actor, FLEET_MODEL_PROVISION);
        Manifest manifest = ShipManifestValidator.validate(body.manifest());
        return saveNewModel(actor, body.code(), body.name(), manifest, null);
    }

    @Transactional
    Model provisionFromBundle(CorePrincipal actor, String code, String name, byte[] zipBytes) {
        fleet.requireCapabilities(actor, FLEET_MODEL_PROVISION);
        var bundle = ShipModelBundleImporter.parseAndVerifyBundle(zipBytes, json);
        return saveNewModel(actor, code, name, bundle.manifest(), bundle);
    }

    private Model saveNewModel(CorePrincipal actor, String rawCode, String rawName, Manifest manifest,
                               ShipModelBundleImporter.VerifiedBundle bundle) {
        UUID modelId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.ship_model(id, code, name, created_by) VALUES (?, ?, ?, ?)
                """, modelId, code(rawCode), text(rawName, 200), actor.id());
        ModelVersion version = saveVersion(actor, modelId, 1, manifest, bundle);
        return model(modelRow(modelId), version);
    }

    @Transactional
    ModelVersion newVersion(CorePrincipal actor, UUID model, ModelVersionCreate body) {
        fleet.requireCapabilities(actor, FLEET_MODEL_VERSION);
        store.state(lockModelRow(model), "ACTIVE");
        Manifest manifest = ShipManifestValidator.validate(body.manifest());
        return saveNextVersion(actor, model, manifest, null);
    }

    @Transactional
    ModelVersion newVersionFromBundle(CorePrincipal actor, UUID model, byte[] zipBytes) {
        fleet.requireCapabilities(actor, FLEET_MODEL_VERSION);
        store.state(lockModelRow(model), "ACTIVE");
        var bundle = ShipModelBundleImporter.parseAndVerifyBundle(zipBytes, json);
        return saveNextVersion(actor, model, bundle.manifest(), bundle);
    }

    private ModelVersion saveNextVersion(CorePrincipal actor, UUID model, Manifest manifest,
                                         ShipModelBundleImporter.VerifiedBundle bundle) {
        int next = store.jdbc.queryForObject("""
                SELECT coalesce(max(version), 0) + 1 FROM casms_core.ship_model_version WHERE model_id = ?
                """, Integer.class, model);
        return saveVersion(actor, model, next, manifest, bundle);
    }

    private ModelVersion saveVersion(CorePrincipal actor, UUID model, int number, Manifest manifest,
                                     ShipModelBundleImporter.VerifiedBundle bundle) {
        UUID id = UUID.randomUUID();
        String snapshot = encode(manifest);
        store.jdbc.update("""
                INSERT INTO casms_core.ship_model_version(id, model_id, version, manifest_schema_version, manifest_sha256,
                    manifest, manufacturer, length_m, beam_m, gross_tonnage, capacity, coordinate_system, coordinate_unit,
                    model_units_per_meter, asset_reference, asset_sha256, created_by)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, model, number, manifest.schemaVersion(), hash(snapshot), snapshot, manifest.manufacturer(),
                manifest.lengthMeters(), manifest.beamMeters(), manifest.grossTonnage(), manifest.capacity(),
                manifest.coordinateSystem(), manifest.coordinateUnit(), manifest.modelUnitsPerMeter(),
                manifest.assetReference(), manifest.assetSha256(), actor.id());
        for (ModelDeck deck : manifest.decks()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_model_deck(model_version_id, code, ordinal, name) VALUES (?, ?, ?, ?)
                    """, id, deck.code(), deck.ordinal(), deck.name());
        }
        var ids = new HashMap<String, UUID>();
        manifest.areas().forEach(area -> ids.put(area.code(), UUID.randomUUID()));
        for (ModelArea area : manifest.areas()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_model_area(id, model_version_id, deck_code, code, name, area_type,
                        capacity, geometry, parent_area_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
                    """, ids.get(area.code()), id, area.deckCode(), area.code(), area.name(), area.areaType().name(),
                    area.capacity(), encode(area.geometry()), ids.get(area.parentAreaCode()));
        }
        for (ModelCabin cabin : manifest.cabins()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_model_cabin(id, model_version_id, deck_code, code, name, geometry)
                    VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb))
                    """, UUID.randomUUID(), id, cabin.deckCode(), cabin.code(), cabin.name(), encode(cabin.geometry()));
        }
        if (bundle != null) {
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_model_asset_blob(sha256, mime_type, byte_length, content, created_by)
                    VALUES (?, 'model/gltf-binary', ?, ?, ?)
                    ON CONFLICT (sha256) DO NOTHING
                    """, bundle.assetSha256(), bundle.glbBytes().length, bundle.glbBytes(), actor.id());
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_model_version_asset(model_version_id, asset_reference, asset_sha256,
                        scene_node_count, verified_by)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, bundle.assetReference(), bundle.assetSha256(), bundle.sceneNodeCount(), actor.id());
        }
        store.changed(store.jdbc.update("UPDATE casms_core.ship_model_version SET status = 'ACTIVE' WHERE id = ?", id));
        return version(versionRow(model, id));
    }

    private void authorizeModel(CorePrincipal actor, UUID model) {
        store.authorize(actor, ADMIN, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        if (actor.role() == SHIP_MANAGER) {
            boolean scoped = Boolean.TRUE.equals(store.jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM casms_core.ship_model WHERE id = ? AND (" + PROVISIONABLE_MODEL_SCOPE + "))",
                    Boolean.class, model, actor.id()));
            if (!scoped) {
                throw error(FORBIDDEN);
            }
        } else {
            modelRow(model);
        }
    }

    private Map<String, Object> modelRow(UUID id) {
        return store.one("SELECT * FROM casms_core.ship_model WHERE id = ?", id);
    }

    private Map<String, Object> lockModelRow(UUID id) {
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "ship-model-version:" + id);
        return store.one("SELECT * FROM casms_core.ship_model WHERE id = ?", id);
    }

    private Map<String, Object> versionRow(UUID model, UUID version) {
        return store.one("SELECT " + VERSION_FIELDS
                + " FROM casms_core.ship_model_version WHERE id = ? AND model_id = ? AND status = 'ACTIVE'",
                version, model);
    }

    private Model model(Map<String, Object> row, ModelVersion version) {
        return new Model(uuid(row, "id"), string(row, "code"), string(row, "name"), string(row, "status"), version);
    }

    private ModelVersion version(Map<String, Object> row) {
        try {
            return new ModelVersion(uuid(row, "id"), uuid(row, "model_id"), integer(row, "version"),
                    string(row, "manifest_sha256"), json.readTree(string(row, "manifest")),
                    Boolean.TRUE.equals(row.get("binary_asset_available")));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Stored manifest is invalid", ex);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize validated manifest", ex);
        }
    }

    private String hash(String content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}


