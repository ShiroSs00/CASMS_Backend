package com.casms.coreiam;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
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
        Map<UUID, ModelVersion> latestByModel = latestActiveVersions(
                page.items().stream().map(row -> uuid(row, "id")).toList());
        return FleetAccess.page(page, row -> model(row, latestByModel.get(uuid(row, "id"))));
    }

    private Map<UUID, ModelVersion> latestActiveVersions(List<UUID> modelIds) {
        if (modelIds.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(", ", Collections.nCopies(modelIds.size(), "?"));
        var rows = store.jdbc.queryForList("""
                SELECT DISTINCT ON (model_id)
                """ + VERSION_FIELDS + """
                FROM casms_core.ship_model_version
                WHERE status = 'ACTIVE' AND model_id IN (""" + placeholders + """
                )
                ORDER BY model_id, version DESC
                """, modelIds.toArray());
        Map<UUID, ModelVersion> result = new HashMap<>(rows.size());
        for (var row : rows) {
            ModelVersion mv = version(row);
            result.put(mv.modelId(), mv);
        }
        return result;
    }

    private static final String VERSION_FIELDS = """
            id, model_id, version, manifest_sha256, manifest::text AS manifest, standard_eligibility,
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
                    "SELECT count(*) FROM casms_core.ship_cabin WHERE ship_id = ? AND model_version_id = ?",
                    Integer.class, shipId, modelVersionId);
            boundPhysical = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_cabin WHERE ship_id = ? AND model_version_id = ? AND model_cabin_code IS NOT NULL",
                    Integer.class, shipId, modelVersionId);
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
                ? store.pageOrdered(VERSION_FIELDS, table, filter + " AND (" + PROVISIONABLE_VERSION_SCOPE + ")",
                        "manifest_sha256", "version DESC, id DESC", filters, model, actor.id())
                : store.pageOrdered(VERSION_FIELDS, table, filter,
                        "manifest_sha256", "version DESC, id DESC", filters, model);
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

    // --- FLEET-STANDARD-01 / 01.1 (FS-R03, FS-R04, FS-R05): Model-Version Cabin Profiles & Standard Eligibility ---

    @Transactional(readOnly = true)
    java.util.List<ModelCabinProfileView> cabinProfiles(CorePrincipal actor, UUID modelId, UUID versionId) {
        // BUG-BE-04: Lightweight auth + version existence check without loading full manifest/decks/areas/cabins/asset DTO
        authorizeModel(actor, modelId);
        if (actor.role() == SHIP_MANAGER) {
            var scoped = store.jdbc.queryForList("""
                    SELECT id FROM casms_core.ship_model_version
                    WHERE model_id = ? AND id = ? AND status = 'ACTIVE' AND (
                    """ + PROVISIONABLE_VERSION_SCOPE + ")", modelId, versionId, actor.id());
            if (scoped.isEmpty()) throw error(NOT_FOUND);
        } else {
            store.one("SELECT id FROM casms_core.ship_model_version WHERE model_id = ? AND id = ? AND status = 'ACTIVE'",
                    modelId, versionId);
        }
        var rows = store.jdbc.queryForList("""
                SELECT p.*, ct.code AS cabin_type_code, ct.name AS cabin_type_name
                FROM casms_core.ship_model_cabin_profile p
                JOIN casms_core.cabin_type ct ON ct.id = p.default_cabin_type_id
                WHERE p.model_version_id = ?
                ORDER BY p.deck_code ASC, p.display_room_label ASC, p.model_cabin_code ASC
                """, versionId);
        if (rows.isEmpty()) return List.of();
        // BE-28: Batch-load all approved alternative cabin types in 1 single SQL query (zero N+1)
        Map<UUID, java.util.List<UUID>> altTypesByProfile = new java.util.HashMap<>();
        for (var alt : store.jdbc.queryForList("""
                SELECT a.profile_id, a.cabin_type_id
                FROM casms_core.ship_model_cabin_profile_allowed_type a
                JOIN casms_core.ship_model_cabin_profile p ON p.id = a.profile_id
                WHERE p.model_version_id = ? AND a.approved = true
                ORDER BY a.profile_id, a.cabin_type_id
                """, versionId)) {
            altTypesByProfile.computeIfAbsent(uuid(alt, "profile_id"), k -> new java.util.ArrayList<>())
                    .add(uuid(alt, "cabin_type_id"));
        }
        return rows.stream().map(r -> toCabinProfile(r, altTypesByProfile.getOrDefault(uuid(r, "id"), List.of()))).toList();
    }

    @Transactional
    java.util.List<ModelCabinProfileView> upsertCabinProfiles(CorePrincipal actor, UUID modelId, UUID versionId,
                                                              ModelCabinProfileUpsertRequest body) {
        fleet.requireCapabilities(actor, FLEET_MODEL_VERSION);
        versionRow(modelId, versionId);
        // FS-R14: Lock model version row to serialize profile updates deterministically against cutover
        var lockedVer = store.one("SELECT id, standard_eligibility FROM casms_core.ship_model_version WHERE id = ? FOR UPDATE", versionId);
        boolean isStandardApproved = "STANDARD_APPROVED".equals(string(lockedVer, "standard_eligibility"));
        required(body);
        if (body.profiles() == null || body.profiles().isEmpty()) {
            throw error(BAD_REQUEST, "PROFILES_REQUIRED", "profiles", "At least one model cabin profile is required.");
        }
        for (var item : body.profiles()) {
            required(item);
            String deckCode = code(item.deckCode());
            String modelCabinCode = code(item.modelCabinCode());
            UUID defaultTypeId = required(item.defaultCabinTypeId());
            String label = text(item.displayRoomLabel(), 40);
            int bays = item.physicalBays() == null ? 1 : positive(item.physicalBays());
            Integer minOcc = item.approvedMinOccupancy();
            Integer maxOcc = item.approvedMaxOccupancy();
            if ((minOcc != null && minOcc < 1) || (maxOcc != null && maxOcc < 1)
                    || (minOcc != null && maxOcc != null && maxOcc < minOcc)) {
                throw error(BAD_REQUEST, "INVALID_OCCUPANCY_BOUNDS", "approvedMaxOccupancy",
                        "Occupancy bounds must be positive and max >= min.");
            }
            String approvalStatus = (item.approvalStatus() == null || item.approvalStatus().isBlank())
                    ? "PENDING_APPROVAL"
                    : item.approvalStatus().trim().toUpperCase(java.util.Locale.ROOT);
            if (!java.util.Set.of("PENDING_APPROVAL", "APPROVED", "RETIRED").contains(approvalStatus)) {
                throw error(BAD_REQUEST, "INVALID_APPROVAL_STATUS", "approvalStatus",
                        "approvalStatus must be PENDING_APPROVAL, APPROVED, or RETIRED.");
            }
            // BE-18: Protect STANDARD_APPROVED invariant — do not allow downgrading an APPROVED profile while version is STANDARD_APPROVED
            if (isStandardApproved && !"APPROVED".equals(approvalStatus)) {
                var prevProf = store.jdbc.queryForList("""
                        SELECT approval_status FROM casms_core.ship_model_cabin_profile
                        WHERE model_version_id = ? AND model_cabin_code = ?
                        """, versionId, modelCabinCode);
                if (!prevProf.isEmpty() && "APPROVED".equals(string(prevProf.getFirst(), "approval_status"))) {
                    throw error(CONFLICT, "STANDARD_APPROVED_PROFILE_IMMUTABLE", "approvalStatus",
                            "Cannot downgrade an APPROVED cabin profile while model version is STANDARD_APPROVED.");
                }
            }
            String provenance = (item.provenance() == null || item.provenance().isBlank())
                    ? "REFERENCE_MODEL_NOT_CERTIFIED" : text(item.provenance(), 200);
            var ct = store.one("SELECT id, status, min_occupancy, max_occupancy FROM casms_core.cabin_type WHERE id = ?", defaultTypeId);
            if (!"ACTIVE".equals(string(ct, "status"))) {
                throw error(CONFLICT, "CABIN_TYPE_INACTIVE", "defaultCabinTypeId",
                        "Default cabin type must be ACTIVE.");
            }
            // FS-R04: APPROVED profiles MUST have non-null occupancy matching canonical cabin_type occupancy (no silent fallback!)
            if ("APPROVED".equals(approvalStatus)) {
                if (minOcc == null || maxOcc == null) {
                    throw error(UNPROCESSABLE_ENTITY, "OCCUPANCY_REQUIRED_FOR_APPROVAL", "approvedMaxOccupancy",
                            "APPROVED cabin profiles require non-null approvedMinOccupancy and approvedMaxOccupancy.");
                }
                int ctMin = integer(ct, "min_occupancy");
                int ctMax = integer(ct, "max_occupancy");
                if (minOcc != ctMin || maxOcc != ctMax) {
                    throw error(UNPROCESSABLE_ENTITY, "OCCUPANCY_MISMATCH_WITH_CABIN_TYPE", "approvedMaxOccupancy",
                            "Approved profile occupancy (" + minOcc + ".." + maxOcc + ") must match canonical cabin type occupancy ("
                                    + ctMin + ".." + ctMax + ").");
                }
            }
            boolean exists = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM casms_core.ship_model_cabin
                        WHERE model_version_id = ? AND deck_code = ? AND code = ?
                    )
                    """, Boolean.class, versionId, deckCode, modelCabinCode));
            if (!exists) {
                throw error(UNPROCESSABLE_ENTITY, "MODEL_CABIN_NOT_FOUND", "modelCabinCode",
                        "Model cabin " + modelCabinCode + " on deck " + deckCode + " does not exist on this model version.");
            }
            UUID profileId = store.jdbc.queryForObject("""
                    INSERT INTO casms_core.ship_model_cabin_profile(
                        model_version_id, deck_code, model_cabin_code, default_cabin_type_id,
                        display_room_label, marketed_area_m2, physical_bays,
                        approved_min_occupancy, approved_max_occupancy, approval_status, provenance,
                        created_by, updated_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (model_version_id, model_cabin_code) DO UPDATE SET
                        default_cabin_type_id = EXCLUDED.default_cabin_type_id,
                        display_room_label = EXCLUDED.display_room_label,
                        marketed_area_m2 = EXCLUDED.marketed_area_m2,
                        physical_bays = EXCLUDED.physical_bays,
                        approved_min_occupancy = EXCLUDED.approved_min_occupancy,
                        approved_max_occupancy = EXCLUDED.approved_max_occupancy,
                        approval_status = EXCLUDED.approval_status,
                        provenance = EXCLUDED.provenance,
                        updated_by = EXCLUDED.updated_by,
                        updated_at = now(),
                        revision = casms_core.ship_model_cabin_profile.revision + 1
                    RETURNING id
                    """, UUID.class, versionId, deckCode, modelCabinCode, defaultTypeId,
                    label, item.marketedAreaM2(), bays, minOcc, maxOcc, approvalStatus, provenance,
                    actor.id(), actor.id());

            // FS-R05 & FS-R13: Sync per-cabin-profile allowed alternative types ONLY when APPROVED,
            // enforcing that every alternative cabin type is ACTIVE and capacity-compatible with the physical cabin profile.
            store.jdbc.update("DELETE FROM casms_core.ship_model_cabin_profile_allowed_type WHERE profile_id = ?", profileId);
            if ("APPROVED".equals(approvalStatus) && item.allowedCabinTypeIds() != null) {
                for (UUID altTypeId : item.allowedCabinTypeIds()) {
                    if (altTypeId == null || altTypeId.equals(defaultTypeId)) continue;
                    var altCt = store.one(
                            "SELECT id, status, min_occupancy, max_occupancy FROM casms_core.cabin_type WHERE id = ?", altTypeId);
                    if (!"ACTIVE".equals(string(altCt, "status"))) {
                        throw error(CONFLICT, "CABIN_TYPE_INACTIVE", "allowedCabinTypeIds",
                                "Allowed alternative cabin type must be ACTIVE.");
                    }
                    int altMin = integer(altCt, "min_occupancy");
                    int altMax = integer(altCt, "max_occupancy");
                    if (altMin < minOcc || altMax > maxOcc) {
                        throw error(UNPROCESSABLE_ENTITY, "ALTERNATIVE_CABIN_TYPE_CAPACITY_MISMATCH", "allowedCabinTypeIds",
                                "Alternative cabin type occupancy (" + altMin + ".." + altMax
                                        + ") must stay within approved physical cabin profile bounds ("
                                        + minOcc + ".." + maxOcc + ").");
                    }
                    store.jdbc.update("""
                            INSERT INTO casms_core.ship_model_cabin_profile_allowed_type(profile_id, cabin_type_id, approved, created_by)
                            VALUES (?, ?, true, ?)
                            ON CONFLICT (profile_id, cabin_type_id) DO UPDATE SET approved = true
                            """, profileId, altTypeId, actor.id());
                }
            }
        }
        // FS-R13: Ensure profile updates never drop total approved capacity below any active bound ship's operating_capacity
        Integer sumApprovedMax = store.jdbc.queryForObject("""
                SELECT COALESCE(SUM(p.approved_max_occupancy), 0)
                FROM casms_core.ship_model_cabin_profile p
                WHERE p.model_version_id = ? AND p.approval_status = 'APPROVED' AND p.approved_max_occupancy IS NOT NULL
                """, Integer.class, versionId);
        int violatingShips = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.ship
                WHERE model_version_id = ? AND status <> 'DECOMMISSIONED' AND operating_capacity > ?
                """, Integer.class, versionId, sumApprovedMax == null ? 0 : sumApprovedMax);
        if (violatingShips > 0) {
            throw error(CONFLICT, "PROFILE_CHANGE_VIOLATES_SHIP_CAPACITY", "profiles",
                    "Cabin profile capacity reduction violates operating_capacity of " + violatingShips
                            + " active bound ship(s).");
        }
        return cabinProfiles(actor, modelId, versionId);
    }

    @Transactional
    StandardEligibilityView updateStandardEligibility(CorePrincipal actor, UUID modelId, UUID versionId,
                                                      StandardEligibilityUpdateRequest body) {
        fleet.requireCapabilities(actor, FLEET_MODEL_VERSION);
        required(body);
        String target = required(body.standardEligibility()).trim().toUpperCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("STANDARD_APPROVED", "STANDARD_DRAFT", "LEGACY_RESTRICTED").contains(target)) {
            throw error(BAD_REQUEST, "INVALID_STANDARD_ELIGIBILITY", "standardEligibility",
                    "standardEligibility must be STANDARD_APPROVED, STANDARD_DRAFT, or LEGACY_RESTRICTED.");
        }
        var mv = store.one("""
                SELECT v.id, v.status AS version_status, m.status AS model_status,
                       EXISTS (SELECT 1 FROM casms_core.ship_model_version_asset va WHERE va.model_version_id = v.id) AS has_asset
                FROM casms_core.ship_model_version v
                JOIN casms_core.ship_model m ON m.id = v.model_id
                WHERE v.model_id = ? AND v.id = ?
                """, modelId, versionId);
        int deckCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_deck WHERE model_version_id = ?", Integer.class, versionId);
        int areaCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_area WHERE model_version_id = ?", Integer.class, versionId);
        int cabinCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_model_cabin WHERE model_version_id = ?", Integer.class, versionId);
        int approvedProfiles = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.ship_model_cabin_profile p
                JOIN casms_core.cabin_type ct ON ct.id = p.default_cabin_type_id
                WHERE p.model_version_id = ?
                  AND p.approval_status = 'APPROVED'
                  AND ct.status = 'ACTIVE'
                  AND p.approved_min_occupancy IS NOT NULL
                  AND p.approved_max_occupancy IS NOT NULL
                  AND p.approved_min_occupancy = ct.min_occupancy
                  AND p.approved_max_occupancy = ct.max_occupancy
                """, Integer.class, versionId);

        if ("STANDARD_APPROVED".equals(target)) {
            if (!"ACTIVE".equals(string(mv, "version_status")) || !"ACTIVE".equals(string(mv, "model_status"))) {
                throw error(CONFLICT, "MODEL_NOT_ACTIVE", "standardEligibility",
                        "Model and version must be ACTIVE to approve standard eligibility.");
            }
            if (!Boolean.TRUE.equals(mv.get("has_asset")) || deckCount <= 0 || areaCount <= 0 || cabinCount <= 0) {
                throw error(CONFLICT, "MODEL_STRUCTURE_INCOMPLETE", "standardEligibility",
                        "Standard model must have verified binary asset, decks, areas, and cabins.");
            }
            if (approvedProfiles != cabinCount) {
                throw error(CONFLICT, "CABIN_PROFILE_UNAPPROVED", "standardEligibility",
                        "All " + cabinCount + " model cabins must have APPROVED profiles with valid occupancy (found "
                                + approvedProfiles + ").");
            }
        }
        // FS-R12 & FS-R14: Bind authenticated actor context and transition exclusively via SECURITY DEFINER governance function
        store.jdbc.queryForObject("SELECT set_config('casms.actor_id', ?, true)", String.class, actor.id().toString());
        try {
            store.jdbc.queryForObject("SELECT casms_core.set_model_version_standard_eligibility(?, ?, ?)",
                    Object.class, versionId, target, actor.id());
        } catch (org.springframework.dao.DataAccessException ex) {
            String msg = ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : ex.getMessage();
            if (msg != null && msg.contains("MODEL_NOT_IN_STANDARD_CATALOG")) {
                throw error(CONFLICT, "MODEL_NOT_IN_STANDARD_CATALOG", "standardEligibility",
                        "Only canonical models in the governed standard catalog policy may be approved as STANDARD_APPROVED.");
            }
            throw ex;
        }
        return new StandardEligibilityView(modelId, versionId, target, deckCount, areaCount, cabinCount, approvedProfiles);
    }

    private ModelCabinProfileView toCabinProfile(Map<String, Object> r, java.util.List<UUID> altTypes) {
        UUID profileId = uuid(r, "id");
        return new ModelCabinProfileView(
                profileId, uuid(r, "model_version_id"), string(r, "deck_code"), string(r, "model_cabin_code"),
                uuid(r, "default_cabin_type_id"), string(r, "cabin_type_code"), string(r, "cabin_type_name"),
                string(r, "display_room_label"), (java.math.BigDecimal) r.get("marketed_area_m2"),
                integer(r, "physical_bays"), (Integer) r.get("approved_min_occupancy"),
                (Integer) r.get("approved_max_occupancy"), string(r, "approval_status"),
                string(r, "provenance"), count(r, "revision"), List.copyOf(altTypes));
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
                    Boolean.TRUE.equals(row.get("binary_asset_available")),
                    string(row, "standard_eligibility"));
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


