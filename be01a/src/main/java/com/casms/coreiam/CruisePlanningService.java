package com.casms.coreiam;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.CruiseDtos.*;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

/**
 * BE04 Cruise Planning, Multi-Cabin-Type Pricing, Commercial Setup, Lifecycle,
 * Derived Economics, T-3 Ship Inspection Scaffold, and Public Catalogue Service.
 */
@Service
class CruisePlanningService {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final CatalogStore store;
    private final FleetAccess fleet;
    private final ObjectMapper json;
    private final BookingClock clock;
    private final BookingPaymentService bookingService;
    private final ItineraryService itineraryService;

    CruisePlanningService(CatalogStore store, FleetAccess fleet, ObjectMapper json,
                          BookingClock clock, BookingPaymentService bookingService,
                          ItineraryService itineraryService) {
        this.store = store;
        this.fleet = fleet;
        this.json = json;
        this.clock = clock;
        this.bookingService = bookingService;
        this.itineraryService = itineraryService;
    }

    // --- 1. Cabin Types & Physical Ship Cabins ---

    @Transactional(readOnly = true)
    List<CabinType> listCabinTypes(CorePrincipal actor) {
        return listCabinTypes(actor, null, null);
    }

    @Transactional(readOnly = true)
    List<CabinType> listCabinTypes(CorePrincipal actor, UUID modelVersionId, Boolean activeOnly) {
        store.authorize(actor, ADMIN, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        boolean onlyActive = Boolean.TRUE.equals(activeOnly);
        if (modelVersionId != null) {
            // FS-R05: Only expose cabin types from APPROVED profiles & explicitly approved per-profile alternatives
            String sql = """
                    SELECT DISTINCT ct.*
                    FROM casms_core.cabin_type ct
                    WHERE (
                        EXISTS (SELECT 1 FROM casms_core.ship_model_cabin_profile p
                                WHERE p.model_version_id = ? AND p.default_cabin_type_id = ct.id AND p.approval_status = 'APPROVED')
                        OR EXISTS (SELECT 1 FROM casms_core.ship_model_cabin_profile p
                                   JOIN casms_core.ship_model_cabin_profile_allowed_type a ON a.profile_id = p.id
                                   WHERE p.model_version_id = ? AND p.approval_status = 'APPROVED'
                                     AND a.cabin_type_id = ct.id AND a.approved = true)
                    )
                    """ + (onlyActive ? " AND ct.status = 'ACTIVE' " : "") + " ORDER BY ct.code";
            return store.jdbc.queryForList(sql, modelVersionId, modelVersionId)
                    .stream().map(this::cabinType).toList();
        }
        String sql = onlyActive
                ? "SELECT * FROM casms_core.cabin_type WHERE status = 'ACTIVE' ORDER BY code"
                : "SELECT * FROM casms_core.cabin_type ORDER BY code";
        return store.jdbc.queryForList(sql)
                .stream().map(this::cabinType).toList();
    }

    @Transactional
    CabinType createCabinType(CorePrincipal actor, CabinTypeCreate body) {
        store.authorize(actor, ADMIN);
        required(body);
        int minOcc = positive(body.minOccupancy());
        int maxOcc = positive(body.maxOccupancy());
        if (maxOcc < minOcc) throw error(BAD_REQUEST);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cabin_type(id, code, name, min_occupancy, max_occupancy, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, code(body.code()), text(body.name(), 200), minOcc, maxOcc, actor.id(), actor.id());
        return cabinType(store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", id));
    }

    @Transactional
    CabinType updateCabinType(CorePrincipal actor, UUID id, CabinTypePatch body) {
        store.authorize(actor, ADMIN);
        required(body);
        var current = store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", id);
        store.revision(current, body.revision());
        String nextName = body.name() != null ? text(body.name(), 200) : string(current, "name");
        String nextStatus = body.status() != null ? body.status().trim().toUpperCase(Locale.ROOT) : string(current, "status");
        if (!"ACTIVE".equals(nextStatus) && !"INACTIVE".equals(nextStatus)) {
            throw error(BAD_REQUEST);
        }
        // BE-R3-10: Block deactivating cabin_type while actively referenced by model cabin profiles, active ship cabins, or non-terminal cruises
        if ("ACTIVE".equals(string(current, "status")) && "INACTIVE".equals(nextStatus)) {
            long profileRefs = store.jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.ship_model_cabin_profile p
                    JOIN casms_core.ship_model_version v ON v.id = p.model_version_id
                    WHERE p.default_cabin_type_id = ? AND p.approval_status <> 'RETIRED' AND v.status = 'ACTIVE'
                    """, Long.class, id);
            long shipCabinRefs = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.ship_cabin WHERE cabin_type_id = ? AND status = 'ACTIVE'",
                    Long.class, id);
            long cruiseCabinRefs = store.jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.cruise_cabin cc
                    JOIN casms_core.cruise c ON c.id = cc.cruise_id
                    WHERE cc.cabin_type_id = ? AND c.status NOT IN ('COMPLETED', 'CANCELLED')
                    """, Long.class, id);
            if (profileRefs > 0 || shipCabinRefs > 0 || cruiseCabinRefs > 0) {
                throw error(CONFLICT, "CABIN_TYPE_IN_USE", "status",
                        "Cannot deactivate cabin type while referenced by active model profiles, ship cabins, or active cruises.");
            }
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cabin_type SET name = ?, status = ?, updated_by = ?
                WHERE id = ? AND revision = ?
                """, nextName, nextStatus, actor.id(), id, body.revision()));
        return cabinType(store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", id));
    }

    @Transactional(readOnly = true)
    List<ShipCabin> listShipCabins(CorePrincipal actor, UUID shipId) {
        return listShipCabins(actor, shipId, false);
    }

    @Transactional(readOnly = true)
    List<ShipCabin> listShipCabins(CorePrincipal actor, UUID shipId, boolean includeHistorical) {
        fleet.authorizeShip(actor, shipId);
        var ship = fleet.ship(shipId);
        UUID currentModelVersionId = uuid(ship, "model_version_id");
        if (includeHistorical) {
            return store.jdbc.queryForList("""
                    SELECT sc.*, ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy
                    FROM casms_core.ship_cabin sc
                    JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                    WHERE sc.ship_id = ?
                    ORDER BY sc.model_version_id, sc.deck_code, sc.code
                    """, shipId).stream().map(r -> shipCabin(r, List.of())).toList();
        }
        return store.jdbc.queryForList("""
                SELECT sc.*, ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ?
                ORDER BY sc.deck_code, sc.code
                """, shipId, currentModelVersionId).stream().map(r -> shipCabin(r, List.of())).toList();
    }

    @Transactional
    ShipCabin createShipCabin(CorePrincipal actor, UUID shipId, ShipCabinCreate body) {
        // CLEAN03-03: Only assigned SHIP_MANAGER manages physical cabins (OPS cannot create cabins)
        fleet.lockShip(actor, shipId);
        required(body);
        var ship = fleet.ship(shipId);
        if ("DECOMMISSIONED".equals(string(ship, "status"))) throw error(CONFLICT);
        UUID modelVersionId = uuid(ship, "model_version_id");
        UUID cabinTypeId = required(body.cabinTypeId());
        var ct = store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", cabinTypeId);
        store.state(ct, "ACTIVE");
        String deckCode = code(body.deckCode());
        String cabinCode = code(body.code());
        String modelCabinCode = body.modelCabinCode() == null || body.modelCabinCode().isBlank()
                ? null : code(body.modelCabinCode());

        // FLEET-STANDARD-01 (FS-02): Enforce model-scoped cabin & type rules when model has standardized profiles
        validateStandardModelCabinAssignment(shipId, modelVersionId, deckCode, modelCabinCode, cabinTypeId, null);

        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.ship_cabin(id, ship_id, model_version_id, deck_code, cabin_type_id, code,
                    model_cabin_code, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, shipId, modelVersionId, deckCode, cabinTypeId, cabinCode, modelCabinCode, actor.id(), actor.id());
        return shipCabin(store.one("""
                SELECT sc.*, ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.id = ?
                """, id), List.of());
    }

    @Transactional
    ShipCabin updateShipCabin(CorePrincipal actor, UUID shipId, UUID cabinId, ShipCabinPatch body) {
        fleet.lockShip(actor, shipId);
        required(body);
        var ship = fleet.ship(shipId);
        if ("DECOMMISSIONED".equals(string(ship, "status"))) throw error(CONFLICT);
        var current = store.one("SELECT * FROM casms_core.ship_cabin WHERE id = ? AND ship_id = ?", cabinId, shipId);
        store.revision(current, body.revision());

        UUID nextTypeId = body.cabinTypeId() != null ? body.cabinTypeId() : uuid(current, "cabin_type_id");
        String nextStatus = body.status() != null
                ? body.status().trim().toUpperCase(Locale.ROOT) : string(current, "status");
        if (!Set.of("ACTIVE", "INACTIVE", "MAINTENANCE").contains(nextStatus)) {
            throw error(BAD_REQUEST);
        }
        String nextModelCabinCode = body.modelCabinCode() != null
                ? (body.modelCabinCode().isBlank() ? null : code(body.modelCabinCode()))
                : string(current, "model_cabin_code");

        if (!nextTypeId.equals(uuid(current, "cabin_type_id"))) {
            var ct = store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", nextTypeId);
            store.state(ct, "ACTIVE");
        }
        UUID cabinMvId = uuid(current, "model_version_id");
        // FS-R06: Strictly block ANY modification or reactivation of HISTORICAL generation cabins!
        if (!cabinMvId.equals(uuid(ship, "model_version_id"))) {
            throw error(CONFLICT, "HISTORICAL_CABIN_IMMUTABLE", "cabinId",
                    "Cannot modify or reactivate a physical cabin belonging to a historical model generation.");
        }
        validateStandardModelCabinAssignment(shipId, cabinMvId, string(current, "deck_code"),
                nextModelCabinCode, nextTypeId, cabinId);

        store.changed(store.jdbc.update("""
                UPDATE casms_core.ship_cabin
                SET cabin_type_id = ?, status = ?, model_cabin_code = ?, updated_by = ?
                WHERE id = ? AND ship_id = ? AND revision = ?
                """, nextTypeId, nextStatus, nextModelCabinCode, actor.id(), cabinId, shipId, body.revision()));

        List<UUID> affectedDrafts = store.jdbc.queryForList("""
                SELECT DISTINCT c.id FROM casms_core.cruise_cabin cc
                JOIN casms_core.cruise c ON c.id = cc.cruise_id
                WHERE cc.ship_cabin_id = ? AND c.status = 'DRAFT'
                ORDER BY c.id
                """, cabinId).stream().map(r -> uuid(r, "id")).toList();

        return shipCabin(store.one("""
                SELECT sc.*, ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.id = ?
                """, cabinId), affectedDrafts);
    }

    private void validateStandardModelCabinAssignment(UUID shipId, UUID modelVersionId, String deckCode,
                                                      String modelCabinCode, UUID cabinTypeId, UUID excludeCabinId) {
        String eligibility = store.jdbc.queryForObject(
                "SELECT standard_eligibility FROM casms_core.ship_model_version WHERE id = ?",
                String.class, modelVersionId);
        boolean hasProfiles = Boolean.TRUE.equals(store.jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM casms_core.ship_model_cabin_profile WHERE model_version_id = ?)",
                Boolean.class, modelVersionId));
        if (!"STANDARD_APPROVED".equals(eligibility) && !"STANDARD_DRAFT".equals(eligibility) && !hasProfiles) {
            return;
        }
        if (modelCabinCode == null || modelCabinCode.isBlank()) {
            throw error(UNPROCESSABLE_ENTITY, "MODEL_CABIN_REQUIRED", "modelCabinCode",
                    "Standardized ship models require a non-null modelCabinCode binding.");
        }
        var profileRows = store.jdbc.queryForList("""
                SELECT id, approval_status, default_cabin_type_id
                FROM casms_core.ship_model_cabin_profile
                WHERE model_version_id = ? AND deck_code = ? AND model_cabin_code = ?
                """, modelVersionId, deckCode, modelCabinCode);
        if (profileRows.isEmpty() || !"APPROVED".equals(string(profileRows.getFirst(), "approval_status"))) {
            throw error(UNPROCESSABLE_ENTITY, "CABIN_PROFILE_UNAPPROVED", "modelCabinCode",
                    "Model cabin profile is missing or not APPROVED for this deck and model version.");
        }
        UUID profileId = uuid(profileRows.getFirst(), "id");
        UUID defaultTypeId = uuid(profileRows.getFirst(), "default_cabin_type_id");
        // FS-R05: Compatibility is strictly per-cabin-profile (default type OR explicitly approved alternative on THIS profile!)
        boolean allowedForThisCabin = cabinTypeId.equals(defaultTypeId)
                || Boolean.TRUE.equals(store.jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM casms_core.ship_model_cabin_profile_allowed_type
                            WHERE profile_id = ? AND cabin_type_id = ? AND approved = true
                        )
                        """, Boolean.class, profileId, cabinTypeId));
        if (!allowedForThisCabin) {
            throw error(UNPROCESSABLE_ENTITY, "CABIN_TYPE_MODEL_MISMATCH", "cabinTypeId",
                    "Selected cabin type is not compatible with model cabin " + modelCabinCode + ".");
        }
        boolean alreadyBound = excludeCabinId == null
                ? Boolean.TRUE.equals(store.jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM casms_core.ship_cabin
                            WHERE ship_id = ? AND model_version_id = ? AND model_cabin_code = ?
                        )
                        """, Boolean.class, shipId, modelVersionId, modelCabinCode))
                : Boolean.TRUE.equals(store.jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM casms_core.ship_cabin
                            WHERE ship_id = ? AND model_version_id = ? AND model_cabin_code = ? AND id <> ?
                        )
                        """, Boolean.class, shipId, modelVersionId, modelCabinCode, excludeCabinId));
        if (alreadyBound) {
            throw error(CONFLICT, "MODEL_CABIN_ALREADY_BOUND", "modelCabinCode",
                    "This model cabin is already bound to a physical cabin on this ship generation.");
        }
    }

    // --- 2. Regulations & Cruise Templates ---

    @Transactional(readOnly = true)
    List<Regulation> listRegulations(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        return store.jdbc.queryForList("SELECT * FROM casms_core.regulation ORDER BY code, version DESC")
                .stream().map(this::regulation).toList();
    }

    @Transactional
    Regulation createRegulation(CorePrincipal actor, RegulationCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        String regCode = code(body.code());
        // BE-10: Serialize version numbering per regulation code
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "casms-regulation:" + regCode);
        int nextVer = store.jdbc.queryForObject(
                "SELECT coalesce(max(version), 0) + 1 FROM casms_core.regulation WHERE code = ?",
                Integer.class, regCode);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.regulation(id, code, version, scope_kind, title, body, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, regCode, nextVer, required(body.scopeKind()).name(),
                text(body.title(), 200), text(body.body(), 5000), actor.id());
        return regulation(store.one("SELECT * FROM casms_core.regulation WHERE id = ?", id));
    }

    @Transactional(readOnly = true)
    List<Template> listTemplates(CorePrincipal actor, String status, String q) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER);
        StringBuilder sql = new StringBuilder("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            params.add(status.trim().toUpperCase(Locale.ROOT));
        }
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            sql.append(" AND (lower(code) LIKE ? ESCAPE '\\' OR lower(name) LIKE ? ESCAPE '\\')");
            String like = "%" + escaped + "%";
            params.add(like);
            params.add(like);
        }
        sql.append(" ORDER BY code");
        return store.jdbc.queryForList(sql.toString(), params.toArray()).stream().map(this::template).toList();
    }

    @Transactional
    Template createTemplate(CorePrincipal actor, TemplateCreate body) {
        store.authorize(actor, CRUISE_MANAGER);
        required(body);
        int days = positive(body.durationDays());
        if (days > 30) throw error(BAD_REQUEST);
        List<UUID> regIds = body.standardRegulationIds() == null ? List.of() : body.standardRegulationIds();
        // BUG-BE-01: Reject non-array itinerarySnapshot with structured 400 instead of Postgres CHECK -> 409
        com.fasterxml.jackson.databind.JsonNode snap = body.itinerarySnapshot();
        String itinJson;
        if (snap == null || snap.isNull()) {
            itinJson = "[]";
        } else if (snap.isArray()) {
            itinJson = encode(snap);
        } else {
            throw error(BAD_REQUEST, "INVALID_ITINERARY_SNAPSHOT", "itinerarySnapshot",
                    "itinerarySnapshot must be a JSON array.");
        }
        String tplCode = code(body.code());
        Boolean codeExists = store.jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM casms_core.cruise_template WHERE code = ?)",
                Boolean.class, tplCode);
        if (Boolean.TRUE.equals(codeExists)) {
            throw error(CONFLICT, "TEMPLATE_CODE_EXISTS", "code", "Cruise template code already exists.");
        }
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_template(id, code, name, duration_days, itinerary_snapshot,
                    standard_regulation_ids, created_by, updated_by)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?)
                """, id, tplCode, text(body.name(), 200), days, itinJson, encode(regIds),
                actor.id(), actor.id());
        return template(store.one("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template WHERE id = ?
                """, id));
    }

    @Transactional
    Template updateTemplate(CorePrincipal actor, UUID id, TemplatePatch body) {
        store.authorize(actor, CRUISE_MANAGER);
        required(body);
        var current = store.one("SELECT * FROM casms_core.cruise_template WHERE id = ? FOR UPDATE", id);
        store.state(current, "ACTIVE");
        store.revision(current, body.revision());
        String nextName = body.name() != null ? text(body.name(), 200) : string(current, "name");
        int nextDays = body.durationDays() != null ? positive(body.durationDays()) : integer(current, "duration_days");
        if (nextDays > 30) throw error(BAD_REQUEST);
        String nextRegsJson = body.standardRegulationIds() != null
                ? encode(body.standardRegulationIds())
                : store.jdbc.queryForObject("SELECT standard_regulation_ids::text FROM casms_core.cruise_template WHERE id = ?", String.class, id);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise_template
                SET name = ?, duration_days = ?, standard_regulation_ids = CAST(? AS jsonb), updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, nextName, nextDays, nextRegsJson, actor.id(), id, body.revision()));
        return template(store.one("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template WHERE id = ?
                """, id));
    }

    @Transactional
    Template retireTemplate(CorePrincipal actor, UUID id) {
        store.authorize(actor, CRUISE_MANAGER);
        var current = store.one("SELECT * FROM casms_core.cruise_template WHERE id = ? FOR UPDATE", id);
        if ("RETIRED".equals(string(current, "status"))) throw error(CONFLICT);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise_template
                SET status = 'RETIRED', updated_by = ?, updated_at = now()
                WHERE id = ?
                """, actor.id(), id));
        return template(store.one("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template WHERE id = ?
                """, id));
    }

    @Transactional
    ItineraryDtos.TemplateVersionView retireTemplateVersion(CorePrincipal actor, UUID templateId, UUID versionId) {
        store.authorize(actor, CRUISE_MANAGER);
        var ver = store.one("""
                SELECT id, status FROM casms_core.cruise_template_version
                WHERE id = ? AND template_id = ? FOR UPDATE
                """, versionId, templateId);
        if ("RETIRED".equals(string(ver, "status"))) throw error(CONFLICT);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise_template_version SET status = 'RETIRED'
                WHERE id = ? AND template_id = ?
                """, versionId, templateId));
        return itineraryService.getTemplateVersion(actor, templateId, versionId);
    }

    // --- 3. Cruise Creation, Inventory Snapshot & Multi-Cabin-Type Pricing ---

    @Transactional(readOnly = true)
    List<CruiseDetail> listCruises(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        List<Map<String, Object>> rows;
        if (actor.role() == SHIP_MANAGER) {
            rows = store.jdbc.queryForList("""
                    SELECT c.* FROM casms_core.cruise c
                    WHERE casms_core.manages_ship(?, c.ship_id)
                    ORDER BY c.departure_at DESC, c.code
                    """, actor.id());
        } else if (actor.role() == CRUISE_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            rows = store.jdbc.queryForList("""
                    SELECT c.* FROM casms_core.cruise c
                    JOIN casms_core.cruise_manager cm ON cm.cruise_id = c.id
                    WHERE cm.manager_user_id = ? AND cm.assignment_type = ? AND cm.active = true
                    ORDER BY c.departure_at DESC, c.code
                    """, actor.id(), actor.role().name());
        } else {
            rows = store.jdbc.queryForList("SELECT * FROM casms_core.cruise ORDER BY departure_at DESC, code");
        }
        return rows.stream().map(r -> detail(uuid(r, "id"))).toList();
    }

    private static final java.util.Set<String> VALID_CRUISE_STATUSES = java.util.Set.of(
            "DRAFT", "PENDING_APPROVAL", "APPROVED", "IN_PROGRESS", "COMPLETED", "CANCELLED");
    private static final java.util.Set<String> VALID_INTERNAL_SALE_STATES = java.util.Set.of(
            "NOT_YET_OPEN", "OPEN", "SUSPENDED", "CLOSED");
    private static final String CANONICAL_INTERNAL_SALE_STATE_SQL = """
            (CASE
                WHEN c.status <> 'APPROVED' THEN
                    CASE WHEN c.status = 'CANCELLED' THEN 'CLOSED' ELSE 'NOT_YET_OPEN' END
                WHEN c.sale_control = 'SUSPENDED' THEN 'SUSPENDED'
                WHEN c.sale_control = 'CLOSED' OR CAST(? AS timestamptz) > c.sale_close_at THEN 'CLOSED'
                WHEN c.sale_control = 'NOT_OPEN' OR CAST(? AS timestamptz) < c.sale_open_at THEN 'NOT_YET_OPEN'
                ELSE 'OPEN'
            END)""";

    @Transactional(readOnly = true)
    CruiseSummaryPage listCruiseSummaries(CorePrincipal actor, String q, String status, String saleState, UUID shipId,
                                          LocalDate departureFrom, LocalDate departureTo,
                                          int page, int size, String sort) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        if (page < 0 || size < 1 || size > 100) {
            throw error(BAD_REQUEST);
        }
        String normQ = CatalogStore.normalizeSearchQuery(q);
        if (normQ.length() > 100) {
            throw error(BAD_REQUEST);
        }
        String normStatus = null;
        if (status != null && !status.isBlank()) {
            normStatus = status.trim().toUpperCase(Locale.ROOT);
            if (!VALID_CRUISE_STATUSES.contains(normStatus)) {
                throw error(BAD_REQUEST);
            }
        }
        String normSaleState = null;
        if (saleState != null && !saleState.isBlank()) {
            normSaleState = saleState.trim().toUpperCase(Locale.ROOT);
            if (!VALID_INTERNAL_SALE_STATES.contains(normSaleState)) {
                throw error(BAD_REQUEST);
            }
        }
        if (departureFrom != null && departureTo != null && departureFrom.isAfter(departureTo)) {
            throw error(BAD_REQUEST);
        }
        String normSort = sort == null || sort.isBlank() ? "DEPARTURE_DESC" : sort.trim().toUpperCase(Locale.ROOT);
        String orderBy = switch (normSort) {
            case "DEPARTURE_ASC" -> "c.departure_at ASC, c.code ASC, c.id ASC";
            case "DEPARTURE_DESC" -> "c.departure_at DESC, c.code ASC, c.id ASC";
            case "ACTIONABLE" -> "CASE c.status WHEN 'PENDING_APPROVAL' THEN 1 WHEN 'IN_PROGRESS' THEN 2 WHEN 'APPROVED' THEN 3 WHEN 'DRAFT' THEN 4 WHEN 'COMPLETED' THEN 5 ELSE 6 END ASC, c.departure_at ASC, c.id ASC";
            default -> throw error(BAD_REQUEST);
        };

        Timestamp nowTs = Timestamp.from(clock.now());
        String fromJoin = "FROM casms_core.cruise c JOIN casms_core.ship s ON s.id = c.ship_id ";
        StringBuilder where = new StringBuilder("WHERE true");
        List<Object> params = new ArrayList<>();
        if (actor.role() == SHIP_MANAGER) {
            where.append(" AND casms_core.manages_ship(?, c.ship_id)");
            params.add(actor.id());
        } else if (actor.role() == CRUISE_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            where.append("""
                     AND EXISTS (
                        SELECT 1 FROM casms_core.cruise_manager cm
                        WHERE cm.cruise_id = c.id AND cm.manager_user_id = ? AND cm.assignment_type = ? AND cm.active = true
                    )""");
            params.add(actor.id());
            params.add(actor.role().name());
        }
        if (!normQ.isEmpty()) {
            where.append(" AND (strpos(").append(CatalogStore.accentFoldSqlExpr("c.title")).append(", ")
                    .append(CatalogStore.accentFoldSqlExpr("?")).append(") > 0 OR strpos(")
                    .append(CatalogStore.accentFoldSqlExpr("c.code")).append(", ")
                    .append(CatalogStore.accentFoldSqlExpr("?")).append(") > 0 OR strpos(")
                    .append(CatalogStore.accentFoldSqlExpr("s.name")).append(", ")
                    .append(CatalogStore.accentFoldSqlExpr("?")).append(") > 0)");
            params.add(normQ);
            params.add(normQ);
            params.add(normQ);
        }
        if (normStatus != null) {
            where.append(" AND c.status = ?");
            params.add(normStatus);
        }
        if (normSaleState != null) {
            where.append(" AND ").append(CANONICAL_INTERNAL_SALE_STATE_SQL).append(" = ?");
            params.add(nowTs);
            params.add(nowTs);
            params.add(normSaleState);
        }
        if (shipId != null) {
            where.append(" AND c.ship_id = ?");
            params.add(shipId);
        }
        if (departureFrom != null) {
            where.append(" AND c.departure_at >= ?");
            params.add(Timestamp.from(departureFrom.atStartOfDay(VN_ZONE).toInstant()));
        }
        if (departureTo != null) {
            where.append(" AND c.departure_at < ?");
            params.add(Timestamp.from(departureTo.plusDays(1).atStartOfDay(VN_ZONE).toInstant()));
        }

        long total = store.jdbc.queryForObject(
                "SELECT count(*) " + fromJoin + where, Long.class, params.toArray());
        List<Object> pageParams = new ArrayList<>();
        pageParams.add(nowTs);
        pageParams.add(nowTs);
        pageParams.addAll(params);
        pageParams.add(size);
        pageParams.add((long) page * size);
        var items = store.jdbc.queryForList("""
                SELECT c.id, c.code, c.title, c.ship_id, s.name AS ship_name,
                       c.departure_at, c.return_at, c.status,
                       """ + CANONICAL_INTERNAL_SALE_STATE_SQL + """
                       AS sale_state,
                       c.sale_open_at, c.sale_close_at,
                       c.max_passengers, c.revision, c.updated_at
                """ + fromJoin + where + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?", pageParams.toArray()).stream()
                .map(r -> new CruiseSummaryItem(
                        uuid(r, "id"), string(r, "code"), string(r, "title"),
                        uuid(r, "ship_id"), string(r, "ship_name"),
                        instant(r, "departure_at"), instant(r, "return_at"),
                        string(r, "status"), SaleState.valueOf(string(r, "sale_state")),
                        instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                        integer(r, "max_passengers"), ((Number) r.get("revision")).longValue(),
                        instant(r, "updated_at")))
                .toList();
        return new CruiseSummaryPage(items, total, page, size);
    }

    @Transactional(readOnly = true)
    CruiseDetail getCruise(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail createCruise(CorePrincipal actor, CruiseCreate body) {
        store.authorize(actor, CRUISE_MANAGER);
        required(body);
        UUID shipId = required(body.shipId());
        var ship = fleet.ship(shipId);
        store.state(ship, "ACTIVE");
        UUID modelVersionId = uuid(ship, "model_version_id");
        int shipCap = integer(ship, "operating_capacity");

        Instant dep = required(body.departureAt());
        Instant ret = required(body.returnAt());
        Instant saleOpen = required(body.saleOpenAt());
        Instant saleClose = required(body.saleCloseAt());
        if (!ret.isAfter(dep) || !saleClose.isAfter(saleOpen) || saleClose.isAfter(dep)) {
            throw error(BAD_REQUEST);
        }
        int maxPax = positive(body.maxPassengers());
        if (maxPax > shipCap) {
            throw error(CONFLICT);
        }
        String country = country(body.scopeCountry());

        // P03-02 (ITX-OQ04): Every new cruise MUST be created from a valid ACTIVE template + explicit templateVersionId
        UUID templateId = required(body.templateId());
        UUID templateVersionId = required(body.templateVersionId());
        var tpl = store.one("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status
                FROM casms_core.cruise_template WHERE id = ?
                """, templateId);
        store.state(tpl, "ACTIVE");
        String templateSnap = encode(tpl);

        // BE-07: Serialize cruise creation against concurrent maintenance blocks / capacity / cutover on the same ship
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "casms-cruise-ship-schedule:" + shipId);

        UUID cruiseId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise(id, code, title, ship_id, model_version_id, template_id, template_snapshot,
                    departure_at, return_at, sale_open_at, sale_close_at, scope_country, max_passengers,
                    created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                """, cruiseId, code(body.code()), text(body.title(), 200), shipId, modelVersionId,
                templateId, templateSnap,
                Timestamp.from(dep), Timestamp.from(ret), Timestamp.from(saleOpen), Timestamp.from(saleClose),
                country, maxPax, actor.id(), actor.id());

        // R04: Reject cruise creation if ship has overlapping SHIP-level maintenance block
        boolean shipMaintOverlap = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.fleet_maintenance_block
                    WHERE ship_id = ? AND scope_type = 'SHIP' AND status = 'SCHEDULED'
                      AND starts_at < ? AND ends_at > ?
                )
                """, Boolean.class, shipId, Timestamp.from(ret), Timestamp.from(dep)));
        if (shipMaintOverlap) {
            throw error(CONFLICT);
        }

        // Materialize active physical ship cabins not blocked by overlapping CABIN maintenance into cruise_cabin inventory
        int totalActiveCabins = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                """, Integer.class, shipId, modelVersionId);
        int materializedCabins = store.jdbc.update("""
                INSERT INTO casms_core.cruise_cabin(cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code,
                    min_occupancy, max_occupancy, status)
                SELECT ?, ?, sc.id, sc.cabin_type_id, sc.code, ct.min_occupancy, ct.max_occupancy, 'PLANNED'
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.fleet_maintenance_block m
                      WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                        AND m.starts_at < ? AND m.ends_at > ?
                  )
                """, cruiseId, shipId, shipId, modelVersionId, Timestamp.from(ret), Timestamp.from(dep));
        if (totalActiveCabins > 0 && materializedCabins == 0) {
            throw error(CONFLICT);
        }

        // Attach all active COMMON regulations automatically as immutable snapshot copies
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_regulation(cruise_id, regulation_id, regulation_code,
                    regulation_version, scope_kind, title, body)
                SELECT ?, r.id, r.code, r.version, r.scope_kind, r.title, r.body
                FROM casms_core.regulation r
                WHERE r.status = 'ACTIVE' AND r.scope_kind = 'COMMON'
                ON CONFLICT DO NOTHING
                """, cruiseId);

        // BE-G4-09: Also attach any ACTIVE standard_regulation_ids declared directly on cruise_template
        if (templateId != null) {
            String tplRegsJson = store.jdbc.queryForObject(
                    "SELECT standard_regulation_ids::text FROM casms_core.cruise_template WHERE id = ?",
                    String.class, templateId);
            if (tplRegsJson != null && !tplRegsJson.isBlank()) {
                try {
                    List<UUID> tplRegIds = json.readValue(tplRegsJson, new com.fasterxml.jackson.core.type.TypeReference<List<UUID>>() {});
                    for (UUID regId : tplRegIds) {
                        if (regId == null) continue;
                        store.jdbc.update("""
                                INSERT INTO casms_core.cruise_regulation(cruise_id, regulation_id, regulation_code,
                                    regulation_version, scope_kind, title, body)
                                SELECT ?, r.id, r.code, r.version, r.scope_kind, r.title, r.body
                                FROM casms_core.regulation r
                                WHERE r.id = ? AND r.status = 'ACTIVE'
                                ON CONFLICT DO NOTHING
                                """, cruiseId, regId);
                    }
                } catch (Exception ignored) {
                    // malformed legacy JSON ignored safely
                }
            }
        }

        // Initialize T-3 ship inspection scaffold (PENDING) and attach active standard checklist template if present (F07)
        UUID inspId = UUID.randomUUID();
        var activeTplRows = store.jdbc.queryForList("""
                SELECT id, t3_policy FROM casms_core.inspection_checklist_template
                WHERE status = 'ACTIVE' ORDER BY created_at DESC, version DESC LIMIT 1
                """);
        UUID tplId = activeTplRows.isEmpty() ? null : uuid(activeTplRows.get(0), "id");
        String t3Policy = activeTplRows.isEmpty() ? "HOURS_72" : string(activeTplRows.get(0), "t3_policy");
        store.jdbc.update("""
                INSERT INTO casms_core.ship_inspection(id, cruise_id, ship_id, status, checklist_template_id, t3_policy, updated_by)
                VALUES (?, ?, ?, 'PENDING', ?, ?, ?)
                """, inspId, cruiseId, shipId, tplId, t3Policy, actor.id());
        if (tplId != null) {
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_inspection_item(
                        inspection_id, item_code, label, mandatory, from_standard_template, passed, checked_by, checked_at)
                    SELECT ?, item_code, label, mandatory, true, false, NULL, NULL
                    FROM casms_core.inspection_checklist_template_item
                    WHERE template_id = ?
                    ORDER BY seq
                    """, inspId, tplId);
        }

        // Record primary planning owner (CRUISE_MANAGER) in unified cruise_manager assignment table
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by, active)
                VALUES (?, ?, ?, 'CRUISE_MANAGER', ?, true)
                """, UUID.randomUUID(), cruiseId, actor.id(), actor.id());

        // P03-02 + R04: Materialize exact templateVersionId atomically (never auto-pick latest; validate returnAt & blockers)
        itineraryService.materializeForNewCruise(
                cruiseId, templateId, templateVersionId, shipId, modelVersionId, dep, ret, country, actor.id());

        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail patchCruiseDraft(CorePrincipal actor, UUID cruiseId, CruiseDraftPatch body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        authorizeCruisePlanningWrite(actor, cruiseId);

        String nextTitle = body.title() != null ? text(body.title(), 200) : string(cruise, "title");
        String nextCountry = body.scopeCountry() != null ? country(body.scopeCountry()) : string(cruise, "scope_country");
        // BE-20: Verify existing itinerary stops remain compatible with nextCountry when scopeCountry changes
        if (!nextCountry.equals(string(cruise, "scope_country"))) {
            var badStops = store.jdbc.queryForList("""
                    SELECT cp.id, p.code, p.country_code
                    FROM casms_core.cruise_port cp
                    JOIN casms_core.port p ON p.id = cp.port_id
                    WHERE cp.cruise_id = ? AND p.country_code <> ?
                    ORDER BY cp.seq ASC
                    """, cruiseId, nextCountry);
            if (!badStops.isEmpty()) {
                List<String> stopIds = badStops.stream().map(r -> uuid(r, "id").toString()).toList();
                throw new CatalogRuleViolation(CONFLICT, "PORT_SCOPE_MISMATCH", "scopeCountry",
                        "Cannot change scopeCountry while incompatible port stops exist.",
                        Map.of("incompatibleStopIds", stopIds));
            }
        }
        Instant dep = instant(cruise, "departure_at");
        Instant nextSaleOpen = body.saleOpenAt() != null ? body.saleOpenAt() : instant(cruise, "sale_open_at");
        Instant nextSaleClose = body.saleCloseAt() != null ? body.saleCloseAt() : instant(cruise, "sale_close_at");
        if (!nextSaleClose.isAfter(nextSaleOpen) || nextSaleClose.isAfter(dep)) {
            throw error(BAD_REQUEST);
        }
        int nextMaxPax = body.maxPassengers() != null ? positive(body.maxPassengers()) : integer(cruise, "max_passengers");
        var ship = fleet.ship(uuid(cruise, "ship_id"));
        int shipCap = integer(ship, "operating_capacity");
        int usableCabinCap = loadCabinTypeSummaries(cruiseId).stream()
                .mapToInt(ct -> ct.totalInventory() * ct.maxOccupancy()).sum();
        int capUpper = usableCabinCap > 0 ? Math.min(shipCap, usableCabinCap) : shipCap;
        if (nextMaxPax > capUpper) {
            throw new CatalogRuleViolation(CONFLICT, "MAX_PASSENGERS_EXCEEDS_CAPACITY", "maxPassengers",
                    "maxPassengers exceeds usable ship/cabin capacity (" + capUpper + ").",
                    Map.of("maxAllowed", capUpper));
        }

        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET title = ?, scope_country = ?, max_passengers = ?, sale_open_at = ?, sale_close_at = ?,
                    updated_by = ?, updated_at = now()
                WHERE id = ? AND status = 'DRAFT'
                """, nextTitle, nextCountry, nextMaxPax,
                Timestamp.from(nextSaleOpen), Timestamp.from(nextSaleClose),
                actor.id(), cruiseId));
        recordCruiseRevision(cruiseId);
        return detail(cruiseId);
    }

    @Transactional(readOnly = true)
    ShipReplacementPreview previewShipReplacement(CorePrincipal actor, UUID cruiseId, ShipReplacementRequest body) {
        authorizeCruiseRead(actor, cruiseId);
        required(body);
        return computeShipReplacementPreview(cruiseId, required(body.candidateShipId()));
    }

    @Transactional
    CruiseDetail replaceShip(CorePrincipal actor, UUID cruiseId, ShipReplacementRequest body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        UUID candidateShipId = required(body.candidateShipId());
        var cruise = lockEditableCruise(cruiseId);
        authorizeCruisePlanningWrite(actor, cruiseId);

        ShipReplacementPreview preview = computeShipReplacementPreview(cruiseId, candidateShipId);
        if (!preview.shipAvailable() || preview.availableCabinCount() == 0 || !preview.incompatibleLegIds().isEmpty()) {
            throw error(CONFLICT);
        }
        int currentMaxPax = integer(cruise, "max_passengers");
        if (currentMaxPax > preview.capacityUpperBound()) {
            throw error(CONFLICT);
        }
        if ((!preview.invalidatedOfferingIds().isEmpty() || !preview.invalidatedWindowIds().isEmpty())
                && !Boolean.TRUE.equals(body.confirmInvalidateResources())) {
            throw error(CONFLICT);
        }

        // BE-07: Unified ship schedule advisory lock key matching FleetCapacityAndMaintenanceService & DB triggers
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "casms-cruise-ship-schedule:" + candidateShipId);
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");

        if (!preview.invalidatedWindowIds().isEmpty()) {
            for (UUID winId : preview.invalidatedWindowIds()) {
                store.jdbc.update("DELETE FROM casms_core.offering_window WHERE id = ? AND cruise_id = ?", winId, cruiseId);
            }
        }
        if (!preview.invalidatedOfferingIds().isEmpty()) {
            for (UUID coId : preview.invalidatedOfferingIds()) {
                store.jdbc.update("UPDATE casms_core.cruise_offering SET placement_id = NULL WHERE id = ? AND cruise_id = ?", coId, cruiseId);
            }
        }

        // Rebuild cruise_cabin inventory for candidate ship
        store.jdbc.update("DELETE FROM casms_core.cruise_cabin WHERE cruise_id = ?", cruiseId);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET ship_id = ?, model_version_id = ?, updated_by = ?, updated_at = now()
                WHERE id = ? AND status = 'DRAFT'
                """, candidateShipId, preview.candidateModelVersionId(), actor.id(), cruiseId));
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cabin(cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code,
                    min_occupancy, max_occupancy, status)
                SELECT ?, ?, sc.id, sc.cabin_type_id, sc.code, ct.min_occupancy, ct.max_occupancy, 'PLANNED'
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.fleet_maintenance_block m
                      WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                        AND m.starts_at < ? AND m.ends_at > ?
                  )
                """, cruiseId, candidateShipId, candidateShipId, preview.candidateModelVersionId(),
                Timestamp.from(ret), Timestamp.from(dep));
        // Remove orphaned cabin prices for cabin types absent on candidate ship
        store.jdbc.update("""
                DELETE FROM casms_core.cruise_cabin_price cp
                WHERE cp.cruise_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.cruise_cabin cc
                      WHERE cc.cruise_id = cp.cruise_id AND cc.cabin_type_id = cp.cabin_type_id
                  )
                """, cruiseId);
        // Sync ship_inspection.ship_id for DRAFT cruise
        store.jdbc.update("UPDATE casms_core.ship_inspection SET ship_id = ?, updated_by = ?, updated_at = now() WHERE cruise_id = ?",
                candidateShipId, actor.id(), cruiseId);

        recordCruiseRevision(cruiseId);
        return detail(cruiseId);
    }

    @Transactional
    CabinReconcileResult reconcileCabins(CorePrincipal actor, UUID cruiseId) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        var cruise = lockEditableCruise(cruiseId);
        authorizeCruisePlanningWrite(actor, cruiseId);

        UUID shipId = uuid(cruise, "ship_id");
        UUID modelVersionId = uuid(cruise, "model_version_id");
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");
        int beforeCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_cabin WHERE cruise_id = ?", Integer.class, cruiseId);

        int removed = store.jdbc.update("""
                DELETE FROM casms_core.cruise_cabin cc
                WHERE cc.cruise_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.ship_cabin sc
                      JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                      WHERE sc.id = cc.ship_cabin_id AND sc.ship_id = ? AND sc.model_version_id = ?
                        AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                        AND NOT EXISTS (
                            SELECT 1 FROM casms_core.fleet_maintenance_block m
                            WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                              AND m.starts_at < ? AND m.ends_at > ?
                        )
                  )
                """, cruiseId, shipId, modelVersionId, Timestamp.from(ret), Timestamp.from(dep));

        // BE-20: Clean up orphaned cabin prices for cabin types removed during reconciliation
        store.jdbc.update("""
                DELETE FROM casms_core.cruise_cabin_price cp
                WHERE cp.cruise_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.cruise_cabin cc
                      WHERE cc.cruise_id = cp.cruise_id AND cc.cabin_type_id = cp.cabin_type_id
                  )
                """, cruiseId);

        int added = store.jdbc.update("""
                INSERT INTO casms_core.cruise_cabin(cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code,
                    min_occupancy, max_occupancy, status)
                SELECT ?, ?, sc.id, sc.cabin_type_id, sc.code, ct.min_occupancy, ct.max_occupancy, 'PLANNED'
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.fleet_maintenance_block m
                      WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                        AND m.starts_at < ? AND m.ends_at > ?
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.cruise_cabin cc
                      WHERE cc.cruise_id = ? AND cc.ship_cabin_id = sc.id
                  )
                """, cruiseId, shipId, shipId, modelVersionId, Timestamp.from(ret), Timestamp.from(dep), cruiseId);

        int afterCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_cabin WHERE cruise_id = ?", Integer.class, cruiseId);
        int usableCap = loadCabinTypeSummaries(cruiseId).stream()
                .mapToInt(ct -> ct.totalInventory() * ct.maxOccupancy()).sum();
        var ship = fleet.ship(shipId);
        int effectiveMax = Math.min(integer(cruise, "max_passengers"), Math.min(integer(ship, "operating_capacity"), usableCap));
        recordCruiseRevision(cruiseId);
        return new CabinReconcileResult(cruiseId, beforeCount, afterCount, added, removed, usableCap, effectiveMax);
    }

    @Transactional(readOnly = true)
    List<CruiseRegulationView> listCruiseRegulations(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return store.jdbc.queryForList("""
                SELECT regulation_id, regulation_code, regulation_version, scope_kind, title, body
                FROM casms_core.cruise_regulation
                WHERE cruise_id = ?
                ORDER BY regulation_code, regulation_version
                """, cruiseId).stream().map(r -> new CruiseRegulationView(
                uuid(r, "regulation_id"), string(r, "regulation_code"), integer(r, "regulation_version"),
                ScopeKind.valueOf(string(r, "scope_kind")), string(r, "title"), string(r, "body"))).toList();
    }

    @Transactional
    List<CruisePortView> putPorts(CorePrincipal actor, UUID cruiseId, List<CruisePortInput> ports) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        lockEditableCruise(cruiseId);
        // HITX-03: Delegate legacy PUT /ports to single canonical itinerary mutation engine!
        return itineraryService.commitPortsCanonical(actor, cruiseId, ports);
    }

    @Transactional
    CruiseCabinTypeSummary putCabinPrice(CorePrincipal actor, UUID cruiseId, CruiseCabinPriceInput body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        lockEditableCruise(cruiseId);
        authorizeCruisePlanningWrite(actor, cruiseId);
        UUID cabinTypeId = required(body.cabinTypeId());
        long price = body.roomPriceVnd() == null ? 0L : body.roomPriceVnd();
        if (price <= 0) throw error(BAD_REQUEST);
        store.one("SELECT id FROM casms_core.cabin_type WHERE id = ?", cabinTypeId);
        // CLEAN05-05: Cabin type MUST exist in this cruise's materialized cabin inventory!
        boolean inInventory = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_type_id = ?
                )
                """, Boolean.class, cruiseId, cabinTypeId));
        if (!inInventory) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        // Upsert by UNIQUE (cruise_id, cabin_type_id) — per room per voyage, no physical cabin override
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cabin_price(cruise_id, cabin_type_id, room_price_vnd, updated_by)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (cruise_id, cabin_type_id) DO UPDATE
                SET room_price_vnd = excluded.room_price_vnd, updated_by = excluded.updated_by, updated_at = now()
                """, cruiseId, cabinTypeId, price, actor.id());
        recordCruiseRevision(cruiseId);
        return loadCabinTypeSummaries(cruiseId).stream()
                .filter(ct -> ct.cabinTypeId().equals(cabinTypeId))
                .findFirst().orElseThrow();
    }

    @Transactional
    void deleteCabinPrice(CorePrincipal actor, UUID cruiseId, UUID cabinTypeId) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        lockEditableCruise(cruiseId);
        authorizeCruisePlanningWrite(actor, cruiseId);
        store.changed(store.jdbc.update("""
                DELETE FROM casms_core.cruise_cabin_price
                WHERE cruise_id = ? AND cabin_type_id = ? AND frozen = false
                """, cruiseId, cabinTypeId));
        recordCruiseRevision(cruiseId);
    }

    @Transactional(readOnly = true)
    List<CruiseCabinView> listCruiseCabins(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return store.jdbc.queryForList("""
                SELECT cc.*, ct.code AS cabin_type_code,
                       COALESCE(cc.room_price_vnd, cp.room_price_vnd) AS effective_price_vnd
                FROM casms_core.cruise_cabin cc
                JOIN casms_core.cabin_type ct ON ct.id = cc.cabin_type_id
                LEFT JOIN casms_core.cruise_cabin_price cp ON cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                WHERE cc.cruise_id = ?
                ORDER BY ct.code, cc.cabin_code
                """, cruiseId).stream().map(r -> new CruiseCabinView(
                uuid(r, "id"), uuid(r, "ship_cabin_id"), uuid(r, "cabin_type_id"),
                string(r, "cabin_type_code"), string(r, "cabin_code"),
                integer(r, "min_occupancy"), integer(r, "max_occupancy"),
                r.get("effective_price_vnd") == null ? null : ((Number) r.get("effective_price_vnd")).longValue(),
                string(r, "status")
        )).toList();
    }

    // --- 4. Commercial Setup: Manager (ASM), Teams, Offerings, Windows, Packages, Costs ---

    @Transactional(readOnly = true)
    List<CruiseManagerView> listAssignments(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return store.jdbc.queryForList("""
                SELECT cm.*, u.username AS manager_username
                FROM casms_core.cruise_manager cm
                JOIN casms_core.app_user u ON u.id = cm.manager_user_id
                WHERE cm.cruise_id = ?
                ORDER BY cm.active DESC, cm.assigned_at DESC
                """, cruiseId).stream().map(row -> new CruiseManagerView(
                uuid(row, "id"), cruiseId, uuid(row, "manager_user_id"), string(row, "manager_username"),
                string(row, "assignment_type"), uuid(row, "assigned_by"), instant(row, "assigned_at"),
                Boolean.TRUE.equals(row.get("active"))
        )).toList();
    }

    @Transactional
    CruiseManagerView assignManager(CorePrincipal actor, UUID cruiseId, CruiseManagerInput body) {
        return assignManager(actor, cruiseId, body, null);
    }

    @Transactional
    CruiseManagerView assignManager(CorePrincipal actor, UUID cruiseId, CruiseManagerInput body, Long expectedRevision) {
        required(body);
        String type = (body.assignmentType() == null || body.assignmentType().isBlank())
                ? "ACTIVITY_SERVICE_MANAGER"
                : body.assignmentType().trim().toUpperCase();
        if (!List.of("CRUISE_MANAGER", "ACTIVITY_SERVICE_MANAGER", "STAFF_MANAGER").contains(type)) {
            throw error(BAD_REQUEST);
        }
        // R2-F05 + BE-R3-04: Assigned CRUISE_MANAGER hands off ASM; OPS hands off CRUISE_MANAGER & assigns STAFF_MANAGER.
        // Allow handoff across all active cruise phases (DRAFT, PENDING_APPROVAL, APPROVED, IN_PROGRESS) to avoid account disable/role-change deadlocks.
        if ("ACTIVITY_SERVICE_MANAGER".equals(type)) {
            authorizeCruisePlanningWrite(actor, cruiseId);
        } else {
            store.authorize(actor, OPERATIONS_MANAGER);
        }
        var cruise = lockCruiseAndShip(cruiseId);
        if (expectedRevision != null) {
            store.revision(cruise, expectedRevision);
        }
        if ("CANCELLED".equals(string(cruise, "status")) || "COMPLETED".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        UUID managerId = required(body.managerUserId());
        var user = store.one("SELECT id, username, role, status FROM casms_core.app_user WHERE id = ?", managerId);
        if (!type.equals(string(user, "role")) || !"ACTIVE".equals(string(user, "status"))) {
            throw error(CONFLICT);
        }
        // Must be distinct from ship manager
        boolean isShipMgr = Boolean.TRUE.equals(store.jdbc.queryForObject(
                "SELECT casms_core.manages_ship(?, ?)", Boolean.class, managerId, uuid(cruise, "ship_id")));
        if (isShipMgr) throw error(CONFLICT);

        store.jdbc.update("""
                UPDATE casms_core.cruise_manager
                SET active = false, revoked_at = now(), revoked_by = ?
                WHERE cruise_id = ? AND assignment_type = ? AND active = true
                """, actor.id(), cruiseId, type);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assignment_type, assigned_by, active)
                VALUES (?, ?, ?, ?, ?, true)
                """, id, cruiseId, managerId, type, actor.id());
        recordCruiseRevision(cruiseId);
        var row = store.one("SELECT * FROM casms_core.cruise_manager WHERE id = ?", id);
        return new CruiseManagerView(uuid(row, "id"), cruiseId, uuid(row, "manager_user_id"),
                string(user, "username"), string(row, "assignment_type"), uuid(row, "assigned_by"),
                instant(row, "assigned_at"), Boolean.TRUE.equals(row.get("active")));
    }

    @Transactional
    List<CruiseTeamView> assignTeamsBatch(CorePrincipal actor, UUID cruiseId, List<CruiseTeamInput> items) {
        if (items == null || items.isEmpty() || items.size() > 2) {
            throw error(BAD_REQUEST);
        }
        Set<TeamRole> seenRoles = new LinkedHashSet<>();
        for (CruiseTeamInput item : items) {
            if (item == null || item.teamRole() == null || !seenRoles.add(item.teamRole())) {
                throw error(BAD_REQUEST);
            }
        }
        List<CruiseTeamView> results = new ArrayList<>();
        for (CruiseTeamInput item : items) {
            results.add(assignTeam(actor, cruiseId, item));
        }
        return List.copyOf(results);
    }

    @Transactional
    CruiseTeamView assignTeam(CorePrincipal actor, UUID cruiseId, CruiseTeamInput body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        TeamRole role = required(body.teamRole());
        UUID teamId = required(body.supplierTeamId());
        UUID contractId = required(body.contractId());

        LocalDate depDate = instant(cruise, "departure_at").atZone(VN_ZONE).toLocalDate();
        LocalDate retDate = instant(cruise, "return_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int billableDays = (int) Math.max(1L, ChronoUnit.DAYS.between(depDate, retDate) + 1);

        var team = store.one("""
                SELECT t.id, t.supplier_id, t.contract_id, t.team_type, t.headcount, t.price_per_day_vnd, t.status,
                       k.status AS contract_status, k.valid_from, k.valid_to, s.status AS supplier_status
                FROM casms_core.supplier_team t
                JOIN casms_core.supplier_contract k ON k.id = t.contract_id
                JOIN casms_core.supplier s ON s.id = t.supplier_id
                WHERE t.id = ?
                """, teamId);
        if (!contractId.equals(uuid(team, "contract_id"))
                || !role.name().equals(string(team, "team_type"))
                || !"APPROVED".equals(string(team, "status"))
                || !"ACTIVE".equals(string(team, "contract_status"))
                || !"ACTIVE".equals(string(team, "supplier_status"))) {
            throw error(CONFLICT);
        }
        LocalDate vf = ((Date) team.get("valid_from")).toLocalDate();
        LocalDate vt = ((Date) team.get("valid_to")).toLocalDate();
        if (vf.isAfter(depDate) || vt.isBefore(retDate)) {
            throw error(CONFLICT);
        }

        long dayRate = ((Number) team.get("price_per_day_vnd")).longValue();
        if (dayRate <= 0) throw error(CONFLICT);
        long totalCost = Math.multiplyExact(dayRate, (long) billableDays);
        int hc = integer(team, "headcount");

        store.jdbc.update("DELETE FROM casms_core.cruise_team WHERE cruise_id = ? AND team_role = ?", cruiseId, role.name());
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_team(id, cruise_id, team_role, supplier_id, supplier_team_id, contract_id,
                    headcount_info, billable_days, day_rate_vnd, total_cost_vnd, valid_from, valid_to, assigned_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, cruiseId, role.name(), uuid(team, "supplier_id"), teamId, contractId,
                hc, billableDays, dayRate, totalCost, Date.valueOf(vf), Date.valueOf(vt), actor.id());

        // Sync derived MANAGEMENT cost line
        String derivedKey = "TEAM:" + role.name();
        String costType = role == TeamRole.SHIP_CREW ? "SHIP_CREW_RENTAL" : "HOUSEKEEPING_RENTAL";
        store.jdbc.update("DELETE FROM casms_core.cruise_cost WHERE cruise_id = ? AND derived_source = ?", cruiseId, derivedKey);
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cost(cruise_id, cost_group, cost_type, description,
                    estimated_vnd, actual_vnd, derived_source, created_by)
                VALUES (?, 'MANAGEMENT', ?, ?, ?, NULL, ?, ?)
                """, cruiseId, costType, "Derived " + role.name() + " rental (" + billableDays + " days)",
                totalCost, derivedKey, actor.id());

        recordCruiseRevision(cruiseId);
        return loadTeams(cruiseId).stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    void deleteTeam(CorePrincipal actor, UUID cruiseId, TeamRole teamRole) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(teamRole);
        lockEditableCruise(cruiseId);
        authorizeCruisePlanningWrite(actor, cruiseId);
        store.changed(store.jdbc.update("""
                DELETE FROM casms_core.cruise_team
                WHERE cruise_id = ? AND team_role = ? AND frozen = false
                """, cruiseId, teamRole.name()));
        store.jdbc.update("""
                DELETE FROM casms_core.cruise_cost
                WHERE cruise_id = ? AND derived_source = ?
                """, cruiseId, "TEAM:" + teamRole.name());
        recordCruiseRevision(cruiseId);
    }

    @Transactional(readOnly = true)
    List<CruiseOfferingView> listOfferingsApi(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadOfferings(cruiseId);
    }

    @Transactional(readOnly = true)
    CruiseOfferingView getOfferingApi(CorePrincipal actor, UUID cruiseId, UUID cruiseOfferingId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadOfferings(cruiseId).stream()
                .filter(o -> o.id().equals(cruiseOfferingId))
                .findFirst().orElseThrow(() -> error(NOT_FOUND));
    }

    @Transactional
    CruiseOfferingView addOffering(CorePrincipal actor, UUID cruiseId, CruiseOfferingInput body) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        UUID offeringId = required(body.offeringId());
        var off = store.one("SELECT * FROM casms_core.offering WHERE id = ?", offeringId);
        store.state(off, "ACTIVE");
        String sourceType = string(off, "source_type");
        UUID shipId = uuid(cruise, "ship_id");
        CoverageMode coverageMode = body.coverageMode() == null ? CoverageMode.FULL_VOYAGE : body.coverageMode();

        LocalDate depDate = instant(cruise, "departure_at").atZone(VN_ZONE).toLocalDate();
        LocalDate retDate = instant(cruise, "return_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();

        Integer capLimit = off.get("capacity") == null ? null : ((Number) off.get("capacity")).intValue();
        String locType = string(off, "location_type");
        // BE-20: Unified placement validation shared across POST addOffering and PATCH updateOffering
        if (body.placementId() != null) {
            var pl = store.one("SELECT offering_id, ship_id, destination_id, status FROM casms_core.offering_placement WHERE id = ?", body.placementId());
            if (!offeringId.equals(uuid(pl, "offering_id")) || !"ACTIVE".equals(string(pl, "status"))) throw error(CONFLICT);
            if ("ONBOARD".equals(locType)) {
                UUID plShip = uuid(pl, "ship_id");
                if (plShip == null || !plShip.equals(shipId)) throw error(UNPROCESSABLE_ENTITY);
            } else if ("ONSHORE".equals(locType) && pl.get("destination_id") == null) {
                throw error(UNPROCESSABLE_ENTITY);
            }
        }
        UUID id = UUID.randomUUID();
        if ("SHIP_INCLUDED".equals(sourceType)) {
            if (body.rateId() != null || body.menuId() != null) throw error(BAD_REQUEST);
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(id, cruise_id, offering_id, placement_id, source_kind,
                        offering_name, price_per_passenger_vnd, commission_rate, offering_capacity_limit,
                        coverage_mode, created_by)
                    VALUES (?, ?, ?, ?, 'SHIP_INCLUDED', ?, 0, 0, ?, ?, ?)
                    """, id, cruiseId, offeringId, body.placementId(), string(off, "name"), capLimit,
                    coverageMode.name(), actor.id());
        } else {
            UUID rateId = required(body.rateId());
            var rate = validateCommercialRateForCruise(offeringId, rateId, depDate, retDate, coverageMode);
            UUID supplierId = uuid(rate, "supplier_id");
            if (body.menuId() != null) {
                var menu = store.one("SELECT supplier_id, offering_id, status, effective_from, effective_to FROM casms_core.supplier_menu WHERE id = ?", body.menuId());
                LocalDate menuFrom = ((java.sql.Date) menu.get("effective_from")).toLocalDate();
                LocalDate menuTo = ((java.sql.Date) menu.get("effective_to")).toLocalDate();
                if (!supplierId.equals(uuid(menu, "supplier_id")) || !offeringId.equals(uuid(menu, "offering_id"))
                        || !"ACTIVE".equals(string(menu, "status"))
                        || menuFrom.isAfter(depDate) || menuTo.isBefore(retDate)) {
                    throw error(CONFLICT);
                }
            }
            long price = ((Number) rate.get("price_vnd")).longValue();
            BigDecimal comm = (BigDecimal) rate.get("commission_rate");
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(id, cruise_id, offering_id, placement_id, source_kind,
                        supplier_id, contract_id, rate_id, menu_id, offering_name, price_per_passenger_vnd,
                        commission_rate, offering_capacity_limit, coverage_mode, created_by)
                    VALUES (?, ?, ?, ?, 'COMMERCIAL', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, cruiseId, offeringId, body.placementId(),
                    supplierId, uuid(rate, "contract_id"), rateId, body.menuId(),
                    string(off, "name"), price, comm, capLimit, coverageMode.name(), actor.id());
        }
        recordCruiseRevision(cruiseId);
        return loadOfferings(cruiseId).stream().filter(o -> o.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    CruiseOfferingView updateOffering(CorePrincipal actor, UUID cruiseId, UUID cruiseOfferingId, CruiseOfferingPatch body) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        var existing = store.one("SELECT * FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?", cruiseOfferingId, cruiseId);
        if (Boolean.TRUE.equals(existing.get("frozen"))) throw error(CONFLICT);

        UUID shipId = uuid(cruise, "ship_id");
        UUID offeringId = uuid(existing, "offering_id");
        String sourceKind = string(existing, "source_kind");
        CoverageMode nextMode = body.coverageMode() != null
                ? body.coverageMode() : CoverageMode.valueOf(string(existing, "coverage_mode"));
        UUID nextPlacement = body.placementId() != null ? body.placementId() : uuid(existing, "placement_id");
        UUID nextMenu = Boolean.TRUE.equals(body.clearMenu())
                ? null
                : (body.menuId() != null ? body.menuId() : uuid(existing, "menu_id"));

        var offRow = store.one("SELECT location_type FROM casms_core.offering WHERE id = ?", offeringId);
        String locType = string(offRow, "location_type");
        if (nextPlacement != null) {
            var pl = store.one("SELECT offering_id, ship_id, ship_area_id, destination_id, status FROM casms_core.offering_placement WHERE id = ?", nextPlacement);
            if (!offeringId.equals(uuid(pl, "offering_id")) || !"ACTIVE".equals(string(pl, "status"))) throw error(CONFLICT);
            if ("ONBOARD".equals(locType)) {
                UUID plShip = uuid(pl, "ship_id");
                if (plShip == null || !plShip.equals(shipId)) throw error(UNPROCESSABLE_ENTITY);
            } else if ("ONSHORE".equals(locType) && pl.get("destination_id") == null) {
                throw error(UNPROCESSABLE_ENTITY);
            }
        }

        if ("COMMERCIAL".equals(sourceKind)) {
            UUID nextRateId = body.rateId() != null ? body.rateId() : uuid(existing, "rate_id");
            LocalDate depDate = instant(cruise, "departure_at").atZone(VN_ZONE).toLocalDate();
            LocalDate retDate = instant(cruise, "return_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();
            var rate = validateCommercialRateForCruise(offeringId, nextRateId, depDate, retDate, nextMode);
            UUID supplierId = uuid(rate, "supplier_id");
            // BE-01 + R03 + BE-G4-01: Validate menu ownership, status & validity period against casms_core.supplier_menu
            if (nextMenu != null) {
                var menu = store.one("SELECT supplier_id, offering_id, status, effective_from, effective_to FROM casms_core.supplier_menu WHERE id = ?", nextMenu);
                LocalDate menuFrom = ((java.sql.Date) menu.get("effective_from")).toLocalDate();
                LocalDate menuTo = ((java.sql.Date) menu.get("effective_to")).toLocalDate();
                if (!supplierId.equals(uuid(menu, "supplier_id")) || !offeringId.equals(uuid(menu, "offering_id"))
                        || !"ACTIVE".equals(string(menu, "status"))
                        || menuFrom.isAfter(depDate) || menuTo.isBefore(retDate)) {
                    throw error(CONFLICT);
                }
            }
            long price = ((Number) rate.get("price_vnd")).longValue();
            BigDecimal comm = (BigDecimal) rate.get("commission_rate");
            store.jdbc.update("""
                    UPDATE casms_core.cruise_offering
                    SET placement_id = ?, supplier_id = ?, contract_id = ?, rate_id = ?, menu_id = ?,
                        price_per_passenger_vnd = ?, commission_rate = ?, coverage_mode = ?
                    WHERE id = ? AND cruise_id = ?
                    """, nextPlacement, supplierId, uuid(rate, "contract_id"), nextRateId, nextMenu,
                    price, comm, nextMode.name(), cruiseOfferingId, cruiseId);
            // P03-06 + R03: Reprice all affected service packages atomically
            repriceAffectedPackages(cruiseId, cruiseOfferingId);
        } else {
            if (body.rateId() != null || body.menuId() != null) throw error(BAD_REQUEST);
            store.jdbc.update("""
                    UPDATE casms_core.cruise_offering
                    SET placement_id = ?, coverage_mode = ?
                    WHERE id = ? AND cruise_id = ?
                    """, nextPlacement, nextMode.name(), cruiseOfferingId, cruiseId);
        }

        // R03: Re-validate EVERY persisted offering_window against updated rate/coverageMode/placement!
        // Any structural conflict rolls back the entire transaction and returns structured window dependencies.
        var persistedWindows = store.jdbc.queryForList("""
                SELECT id, cruise_port_id, starts_at, ends_at, capacity
                FROM casms_core.offering_window
                WHERE cruise_offering_id = ? AND cruise_id = ?
                ORDER BY starts_at ASC, id ASC
                """, cruiseOfferingId, cruiseId);
        List<IamRuleViolationException.OperationalBlocker> winBlockers = new ArrayList<>();
        for (var pw : persistedWindows) {
            UUID winId = uuid(pw, "id");
            var issues = itineraryService.validateOfferingWindowRules(
                    cruiseId, cruiseOfferingId, uuid(pw, "cruise_port_id"),
                    instant(pw, "starts_at"), instant(pw, "ends_at"), integer(pw, "capacity"), winId);
            for (var iss : issues) {
                if (iss.severity() == ItineraryFeasibilityEngine.IssueSeverity.BLOCKER) {
                    winBlockers.add(new IamRuleViolationException.OperationalBlocker(
                            "OFFERING_WINDOW", winId, iss.code(), "OFFERING_UPDATE", "BLOCKED", iss.suggestion()));
                }
            }
        }
        if (!winBlockers.isEmpty()) {
            throw new IamRuleViolationException(CONFLICT, "OFFERING_UPDATE_WINDOW_CONFLICT",
                    "Cannot update offering because one or more scheduled windows conflict with the new rate, coverage mode, or placement",
                    winBlockers);
        }

        recordCruiseRevision(cruiseId);
        return loadOfferings(cruiseId).stream().filter(o -> o.id().equals(cruiseOfferingId)).findFirst().orElseThrow();
    }

    @Transactional
    void deleteOffering(CorePrincipal actor, UUID cruiseId, UUID cruiseOfferingId) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        lockEditableCruise(cruiseId);
        var existing = store.one("SELECT frozen FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?", cruiseOfferingId, cruiseId);
        if (Boolean.TRUE.equals(existing.get("frozen"))) throw error(CONFLICT);
        // P03-04: Never silently cascade-delete windows or packages!
        long pkgRefs = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.service_package_offering WHERE cruise_offering_id = ?", Long.class, cruiseOfferingId);
        long winRefs = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.offering_window WHERE cruise_offering_id = ?", Long.class, cruiseOfferingId);
        if (pkgRefs > 0 || winRefs > 0) {
            throw error(CONFLICT);
        }
        store.changed(store.jdbc.update("DELETE FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?",
                cruiseOfferingId, cruiseId));
        recordCruiseRevision(cruiseId);
    }

    @Transactional(readOnly = true)
    List<OfferingWindowView> listWindowsApi(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.offering_window
                WHERE cruise_id = ? ORDER BY starts_at ASC, seq ASC, id ASC
                """, cruiseId).stream().map(row -> new OfferingWindowView(
                uuid(row, "id"), uuid(row, "cruise_offering_id"), uuid(row, "cruise_port_id"),
                integer(row, "seq"), instant(row, "starts_at"), instant(row, "ends_at"), integer(row, "capacity"))).toList();
    }

    @Transactional
    OfferingWindowView addOfferingWindow(CorePrincipal actor, UUID cruiseId, UUID cruiseOfferingId, OfferingWindowInput body) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        store.one("SELECT id FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?", cruiseOfferingId, cruiseId);
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");
        Instant startsAt = required(body.startsAt());
        Instant endsAt = required(body.endsAt());
        int cap = positive(body.capacity());
        int seq = body.seq() != null
                ? positive(body.seq())
                : store.jdbc.queryForObject(
                        "SELECT coalesce(max(seq), 0) + 1 FROM casms_core.offering_window WHERE cruise_offering_id = ?",
                        Integer.class, cruiseOfferingId);
        if (!endsAt.isAfter(startsAt) || startsAt.isBefore(dep) || endsAt.isAfter(ret)) {
            throw error(BAD_REQUEST);
        }
        if (body.cruisePortId() != null) {
            var cp = store.one("SELECT arrival_at, departure_at FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?",
                    body.cruisePortId(), cruiseId);
            if (startsAt.isBefore(instant(cp, "arrival_at")) || endsAt.isAfter(instant(cp, "departure_at"))) {
                throw error(BAD_REQUEST);
            }
        }
        var windowIssues = itineraryService.validateOfferingWindowRules(
                cruiseId, cruiseOfferingId, body.cruisePortId(), startsAt, endsAt, cap, null);
        if (windowIssues.stream().anyMatch(i -> i.severity() == ItineraryFeasibilityEngine.IssueSeverity.BLOCKER)) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offering_window(id, cruise_id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, cruiseId, cruiseOfferingId, body.cruisePortId(), seq,
                Timestamp.from(startsAt), Timestamp.from(endsAt), cap);
        recordCruiseRevision(cruiseId);
        var row = store.one("SELECT * FROM casms_core.offering_window WHERE id = ?", id);
        return new OfferingWindowView(uuid(row, "id"), cruiseOfferingId, uuid(row, "cruise_port_id"),
                integer(row, "seq"), instant(row, "starts_at"), instant(row, "ends_at"), integer(row, "capacity"));
    }

    @Transactional
    OfferingWindowView updateOfferingWindow(CorePrincipal actor, UUID cruiseId, UUID windowId, OfferingWindowPatch body) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        var existing = store.one("SELECT * FROM casms_core.offering_window WHERE id = ? AND cruise_id = ?", windowId, cruiseId);
        UUID cruiseOfferingId = uuid(existing, "cruise_offering_id");
        UUID portId = Boolean.TRUE.equals(body.clearCruisePort())
                ? null
                : (body.cruisePortId() != null ? body.cruisePortId() : uuid(existing, "cruise_port_id"));
        int seq = body.seq() != null ? positive(body.seq()) : integer(existing, "seq");
        Instant startsAt = body.startsAt() != null ? body.startsAt() : instant(existing, "starts_at");
        Instant endsAt = body.endsAt() != null ? body.endsAt() : instant(existing, "ends_at");
        int cap = body.capacity() != null ? positive(body.capacity()) : integer(existing, "capacity");

        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");
        if (!endsAt.isAfter(startsAt) || startsAt.isBefore(dep) || endsAt.isAfter(ret)) {
            throw error(BAD_REQUEST);
        }
        if (portId != null) {
            var cp = store.one("SELECT arrival_at, departure_at FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?",
                    portId, cruiseId);
            if (startsAt.isBefore(instant(cp, "arrival_at")) || endsAt.isAfter(instant(cp, "departure_at"))) {
                throw error(BAD_REQUEST);
            }
        }
        var windowIssues = itineraryService.validateOfferingWindowRules(
                cruiseId, cruiseOfferingId, portId, startsAt, endsAt, cap, windowId);
        if (windowIssues.stream().anyMatch(i -> i.severity() == ItineraryFeasibilityEngine.IssueSeverity.BLOCKER)) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.offering_window
                SET cruise_port_id = ?, seq = ?, starts_at = ?, ends_at = ?, capacity = ?
                WHERE id = ? AND cruise_id = ?
                """, portId, seq, Timestamp.from(startsAt), Timestamp.from(endsAt), cap, windowId, cruiseId));
        recordCruiseRevision(cruiseId);
        var row = store.one("SELECT * FROM casms_core.offering_window WHERE id = ?", windowId);
        return new OfferingWindowView(uuid(row, "id"), cruiseOfferingId, uuid(row, "cruise_port_id"),
                integer(row, "seq"), instant(row, "starts_at"), instant(row, "ends_at"), integer(row, "capacity"));
    }

    @Transactional
    void deleteOfferingWindow(CorePrincipal actor, UUID cruiseId, UUID windowId) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        lockEditableCruise(cruiseId);
        store.changed(store.jdbc.update("DELETE FROM casms_core.offering_window WHERE id = ? AND cruise_id = ?",
                windowId, cruiseId));
        recordCruiseRevision(cruiseId);
    }

    @Transactional(readOnly = true)
    List<ServicePackageView> listPackagesApi(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadPackages(cruiseId);
    }

    @Transactional(readOnly = true)
    ServicePackageView getPackageApi(CorePrincipal actor, UUID cruiseId, UUID packageId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadPackages(cruiseId).stream()
                .filter(p -> p.id().equals(packageId))
                .findFirst().orElseThrow(() -> error(NOT_FOUND));
    }

    @Transactional
    ServicePackageView createPackage(CorePrincipal actor, UUID cruiseId, ServicePackageCreate body) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        required(body);
        lockEditableCruise(cruiseId);
        if (body.cruiseOfferingIds() == null || body.cruiseOfferingIds().isEmpty()) {
            throw error(BAD_REQUEST);
        }
        Set<UUID> uniqueIds = new LinkedHashSet<>(body.cruiseOfferingIds());
        if (uniqueIds.size() != body.cruiseOfferingIds().size()) {
            throw error(BAD_REQUEST); // Duplicate offerings in same package forbidden
        }

        List<CruiseEconomicsEngine.OfferingRateInput> rateInputs = loadCommercialRateInputs(cruiseId, uniqueIds);
        UUID pkgId = UUID.randomUUID();
        String pkgCode = code(body.code());
        var unit = CruiseEconomicsEngine.computePackageUnit(
                new CruiseEconomicsEngine.PackageInput(pkgId, pkgCode, rateInputs));

        store.jdbc.update("""
                INSERT INTO casms_core.service_package(id, cruise_id, code, name, unit_price_vnd,
                    commission_unit_vnd, supplier_payable_unit_vnd, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, pkgId, cruiseId, pkgCode, text(body.name(), 200),
                unit.unitPriceVnd().longValueExact(),
                unit.commissionUnitVnd().longValueExact(),
                unit.supplierPayableUnitVnd().longValueExact(),
                actor.id());
        for (UUID coId : uniqueIds) {
            store.jdbc.update("INSERT INTO casms_core.service_package_offering(package_id, cruise_offering_id, cruise_id) VALUES (?, ?, ?)",
                    pkgId, coId, cruiseId);
        }
        recordCruiseRevision(cruiseId);
        return loadPackages(cruiseId).stream().filter(p -> p.id().equals(pkgId)).findFirst().orElseThrow();
    }

    @Transactional
    ServicePackageView updatePackage(CorePrincipal actor, UUID cruiseId, UUID packageId, ServicePackagePatch body) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        required(body);
        lockEditableCruise(cruiseId);
        var existing = store.one("SELECT * FROM casms_core.service_package WHERE id = ? AND cruise_id = ?", packageId, cruiseId);
        if (Boolean.TRUE.equals(existing.get("frozen"))) throw error(CONFLICT);
        if (body.revision() != null) store.revision(existing, body.revision());

        String nextName = body.name() != null ? text(body.name(), 200) : string(existing, "name");
        String nextStatus = body.status() != null
                ? body.status().trim().toUpperCase(Locale.ROOT) : string(existing, "status");
        if ("INACTIVE".equals(nextStatus)) {
            nextStatus = "RETIRED";
        }
        if (!"ACTIVE".equals(nextStatus) && !"RETIRED".equals(nextStatus)) {
            throw error(BAD_REQUEST);
        }
        List<UUID> offeringIds;
        if (body.cruiseOfferingIds() != null) {
            if (body.cruiseOfferingIds().isEmpty()) throw error(BAD_REQUEST);
            Set<UUID> uniqueIds = new LinkedHashSet<>(body.cruiseOfferingIds());
            if (uniqueIds.size() != body.cruiseOfferingIds().size()) throw error(BAD_REQUEST);
            offeringIds = List.copyOf(uniqueIds);
        } else {
            offeringIds = store.jdbc.queryForList(
                    "SELECT cruise_offering_id FROM casms_core.service_package_offering WHERE package_id = ?",
                    UUID.class, packageId);
        }
        var rateInputs = loadCommercialRateInputs(cruiseId, offeringIds);
        var unit = CruiseEconomicsEngine.computePackageUnit(
                new CruiseEconomicsEngine.PackageInput(packageId, string(existing, "code"), rateInputs));

        store.changed(store.jdbc.update("""
                UPDATE casms_core.service_package
                SET name = ?, status = ?, unit_price_vnd = ?, commission_unit_vnd = ?, supplier_payable_unit_vnd = ?
                WHERE id = ? AND cruise_id = ?
                """, nextName, nextStatus, unit.unitPriceVnd().longValueExact(),
                unit.commissionUnitVnd().longValueExact(), unit.supplierPayableUnitVnd().longValueExact(),
                packageId, cruiseId));
        if (body.cruiseOfferingIds() != null) {
            store.jdbc.update("DELETE FROM casms_core.service_package_offering WHERE package_id = ?", packageId);
            for (UUID coId : offeringIds) {
                store.jdbc.update("INSERT INTO casms_core.service_package_offering(package_id, cruise_offering_id, cruise_id) VALUES (?, ?, ?)",
                        packageId, coId, cruiseId);
            }
        }
        recordCruiseRevision(cruiseId);
        return loadPackages(cruiseId).stream().filter(p -> p.id().equals(packageId)).findFirst().orElseThrow();
    }

    @Transactional
    void deletePackage(CorePrincipal actor, UUID cruiseId, UUID packageId) {
        authorizeCruiseCommercialWrite(actor, cruiseId);
        lockEditableCruise(cruiseId);
        var existing = store.one("SELECT frozen FROM casms_core.service_package WHERE id = ? AND cruise_id = ?", packageId, cruiseId);
        if (Boolean.TRUE.equals(existing.get("frozen"))) throw error(CONFLICT);
        store.jdbc.update("DELETE FROM casms_core.service_package_offering WHERE package_id = ?", packageId);
        store.changed(store.jdbc.update("DELETE FROM casms_core.service_package WHERE id = ? AND cruise_id = ?",
                packageId, cruiseId));
        recordCruiseRevision(cruiseId);
    }

    @Transactional(readOnly = true)
    List<CruiseCostView> listCostsApi(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadCosts(cruiseId);
    }

    @Transactional(readOnly = true)
    CruiseCostView getCostApi(CorePrincipal actor, UUID cruiseId, UUID costId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadCosts(cruiseId).stream()
                .filter(c -> c.id().equals(costId))
                .findFirst().orElseThrow(() -> error(NOT_FOUND));
    }

    @Transactional
    CruiseCostView addOperationCost(CorePrincipal actor, UUID cruiseId, CruiseCostInput body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        lockEditableCruise(cruiseId);
        if (body.costGroup() != CostGroup.OPERATION || body.costType() == CostType.SHIP_PORT_FEE
                || body.costType() == CostType.SHIP_CREW_RENTAL || body.costType() == CostType.HOUSEKEEPING_RENTAL) {
            throw error(BAD_REQUEST); // MANAGEMENT and SHIP_PORT_FEE are derived automatically; never duplicate!
        }
        long est = body.estimatedVnd() == null ? -1L : body.estimatedVnd();
        if (est < 0) throw error(BAD_REQUEST);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cost(id, cruise_id, cost_group, cost_type, description,
                    estimated_vnd, actual_vnd, derived_source, created_by)
                VALUES (?, ?, 'OPERATION', ?, ?, ?, NULL, 'MANUAL', ?)
                """, id, cruiseId, body.costType().name(), text(body.description(), 300), est, actor.id());
        recordCruiseRevision(cruiseId);
        return loadCosts(cruiseId).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    CruiseCostView updateOperationCost(CorePrincipal actor, UUID cruiseId, UUID costId, CruiseCostPatch body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        lockEditableCruise(cruiseId);
        var existing = store.one("SELECT * FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ?", costId, cruiseId);
        if (!"MANUAL".equals(string(existing, "derived_source"))) {
            throw error(CONFLICT); // Derived TEAM/PORT_FEE costs cannot be edited manually
        }
        String nextDesc = body.description() != null ? text(body.description(), 300) : string(existing, "description");
        long nextEst = body.estimatedVnd() != null ? body.estimatedVnd() : ((Number) existing.get("estimated_vnd")).longValue();
        if (nextEst < 0) throw error(BAD_REQUEST);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise_cost SET description = ?, estimated_vnd = ?
                WHERE id = ? AND cruise_id = ? AND derived_source = 'MANUAL'
                """, nextDesc, nextEst, costId, cruiseId));
        recordCruiseRevision(cruiseId);
        return loadCosts(cruiseId).stream().filter(c -> c.id().equals(costId)).findFirst().orElseThrow();
    }

    @Transactional
    void deleteOperationCost(CorePrincipal actor, UUID cruiseId, UUID costId) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        lockEditableCruise(cruiseId);
        var existing = store.one("SELECT derived_source FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ?", costId, cruiseId);
        if (!"MANUAL".equals(string(existing, "derived_source"))) {
            throw error(CONFLICT);
        }
        store.changed(store.jdbc.update("DELETE FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ? AND derived_source = 'MANUAL'",
                costId, cruiseId));
        recordCruiseRevision(cruiseId);
    }

    @Transactional(readOnly = true)
    List<CruiseReviewEventView> listReviewHistory(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadReviewHistory(cruiseId);
    }

    private Map<String, Object> validateCommercialRateForCruise(
            UUID offeringId, UUID rateId, LocalDate depDate, LocalDate retDate, CoverageMode coverageMode) {
        var rate = store.one("""
                SELECT co.id, co.contract_id, co.supplier_id, co.offering_id, co.price_vnd,
                       co.commission_rate, co.effective_from, co.effective_to, co.status,
                       k.status AS contract_status, k.valid_from, k.valid_to, s.status AS supplier_status
                FROM casms_core.contract_offering co
                JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                JOIN casms_core.supplier s ON s.id = co.supplier_id
                WHERE co.id = ?
                """, rateId);
        if (!offeringId.equals(uuid(rate, "offering_id"))
                || !"APPROVED".equals(string(rate, "status"))
                || !"ACTIVE".equals(string(rate, "contract_status"))
                || !"ACTIVE".equals(string(rate, "supplier_status"))) {
            throw error(CONFLICT);
        }
        LocalDate rFrom = ((Date) rate.get("effective_from")).toLocalDate();
        LocalDate rTo = ((Date) rate.get("effective_to")).toLocalDate();
        LocalDate kFrom = ((Date) rate.get("valid_from")).toLocalDate();
        LocalDate kTo = ((Date) rate.get("valid_to")).toLocalDate();
        if (coverageMode == CoverageMode.FULL_VOYAGE) {
            if (rFrom.isAfter(depDate) || rTo.isBefore(retDate) || kFrom.isAfter(depDate) || kTo.isBefore(retDate)) {
                throw error(CONFLICT);
            }
        } else {
            // SCHEDULED_WINDOWS: must at least overlap voyage dates; exact window coverage enforced at window & readiness
            if (rFrom.isAfter(retDate) || rTo.isBefore(depDate) || kFrom.isAfter(retDate) || kTo.isBefore(depDate)) {
                throw error(CONFLICT);
            }
        }
        return rate;
    }

    private List<CruiseEconomicsEngine.OfferingRateInput> loadCommercialRateInputs(UUID cruiseId, java.util.Collection<UUID> offeringIds) {
        List<CruiseEconomicsEngine.OfferingRateInput> rateInputs = new ArrayList<>();
        for (UUID coId : offeringIds) {
            var co = store.one("SELECT * FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?", coId, cruiseId);
            if (!"COMMERCIAL".equals(string(co, "source_kind"))) {
                throw error(BAD_REQUEST);
            }
            rateInputs.add(new CruiseEconomicsEngine.OfferingRateInput(
                    coId, "COMMERCIAL",
                    BigDecimal.valueOf(((Number) co.get("price_per_passenger_vnd")).longValue()),
                    (BigDecimal) co.get("commission_rate")));
        }
        return rateInputs;
    }

    private void repriceAffectedPackages(UUID cruiseId, UUID cruiseOfferingId) {
        List<UUID> pkgIds = store.jdbc.queryForList("""
                SELECT DISTINCT package_id FROM casms_core.service_package_offering
                WHERE cruise_id = ? AND cruise_offering_id = ?
                """, UUID.class, cruiseId, cruiseOfferingId);
        for (UUID pkgId : pkgIds) {
            var pkg = store.one("SELECT code, frozen FROM casms_core.service_package WHERE id = ?", pkgId);
            if (Boolean.TRUE.equals(pkg.get("frozen"))) continue;
            List<UUID> memberIds = store.jdbc.queryForList(
                    "SELECT cruise_offering_id FROM casms_core.service_package_offering WHERE package_id = ?",
                    UUID.class, pkgId);
            var unit = CruiseEconomicsEngine.computePackageUnit(
                    new CruiseEconomicsEngine.PackageInput(pkgId, string(pkg, "code"), loadCommercialRateInputs(cruiseId, memberIds)));
            store.jdbc.update("""
                    UPDATE casms_core.service_package
                    SET unit_price_vnd = ?, commission_unit_vnd = ?, supplier_payable_unit_vnd = ?
                    WHERE id = ?
                    """, unit.unitPriceVnd().longValueExact(),
                    unit.commissionUnitVnd().longValueExact(),
                    unit.supplierPayableUnitVnd().longValueExact(), pkgId);
        }
    }

    // --- 5. T-3 Ship Inspection Scaffold (Separate from Public Sale Visibility!) ---

    @Transactional(readOnly = true)
    ShipInspectionView getInspection(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return requireInspection(cruiseId);
    }

    @Transactional
    ShipInspectionView upsertInspectionItem(CorePrincipal actor, UUID cruiseId, InspectionItemInput body) {
        store.authorize(actor, SHIP_MANAGER);
        required(body);
        var cruise = store.one("SELECT ship_id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(cruise, "ship_id");
        fleet.authorizeShip(actor, shipId);
        // BE-20: Disallow mutating T-3 inspection items after voyage has started, completed, or been cancelled
        String cStatus = string(cruise, "status");
        if ("IN_PROGRESS".equals(cStatus) || "COMPLETED".equals(cStatus) || "CANCELLED".equals(cStatus)) {
            throw error(CONFLICT);
        }

        var inspRows = store.jdbc.queryForList("SELECT id, checklist_template_id FROM casms_core.ship_inspection WHERE cruise_id = ?", cruiseId);
        if (inspRows.isEmpty()) throw error(CONFLICT);
        var insp = inspRows.getFirst();
        UUID inspId = uuid(insp, "id");
        UUID tplId = uuid(insp, "checklist_template_id");
        String itemCode = code(body.itemCode());
        boolean passed = Boolean.TRUE.equals(body.passed());

        if (tplId != null) {
            // F07: Standard template bound — SHIP_MANAGER can ONLY update results of existing template items,
            // cannot invent arbitrary items or remove mandatory flag!
            var existingRows = store.jdbc.queryForList(
                    "SELECT id, mandatory FROM casms_core.ship_inspection_item WHERE inspection_id = ? AND item_code = ?",
                    inspId, itemCode);
            if (existingRows.isEmpty()) {
                throw error(CONFLICT);
            }
            boolean origMandatory = Boolean.TRUE.equals(existingRows.get(0).get("mandatory"));
            if (origMandatory && Boolean.FALSE.equals(body.mandatory())) {
                throw error(FORBIDDEN);
            }
            store.jdbc.update("""
                    UPDATE casms_core.ship_inspection_item
                    SET passed = ?, evidence_note = ?, checked_by = ?, checked_at = now()
                    WHERE inspection_id = ? AND item_code = ?
                    """, passed, optional(body.evidenceNote(), 500), actor.id(), inspId, itemCode);
        } else {
            boolean mandatory = body.mandatory() == null || body.mandatory();
            store.jdbc.update("""
                    INSERT INTO casms_core.ship_inspection_item(inspection_id, item_code, label, mandatory, passed,
                        evidence_note, checked_by, checked_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, now())
                    ON CONFLICT (inspection_id, item_code) DO UPDATE
                    SET label = excluded.label, mandatory = excluded.mandatory, passed = excluded.passed,
                        evidence_note = excluded.evidence_note, checked_by = excluded.checked_by, checked_at = now()
                    """, inspId, itemCode, text(body.label(), 200), mandatory, passed,
                    optional(body.evidenceNote(), 500), actor.id());
        }

        // Derive inspection status strictly from persisted items (never fake pass!)
        long totalMandatory = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_inspection_item WHERE inspection_id = ? AND mandatory = true",
                Long.class, inspId);
        long passedMandatory = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_inspection_item WHERE inspection_id = ? AND mandatory = true AND passed = true",
                Long.class, inspId);
        String nextStatus = totalMandatory > 0 && passedMandatory == totalMandatory ? "READY" : "IN_PROGRESS";
        store.jdbc.update("UPDATE casms_core.ship_inspection SET status = ?, updated_by = ?, updated_at = now() WHERE id = ?",
                nextStatus, actor.id(), inspId);
        return requireInspection(cruiseId);
    }

    // --- 6. Readiness, Lifecycle (Maker != Checker), Sale Control & Economics ---

    @Transactional(readOnly = true)
    CruiseReadiness readiness(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        return evaluateReadiness(cruise);
    }

    @Transactional
    CruiseDetail submit(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
        // SC-BE02: Lock referenced offering_placements AFTER cruise/ship lock (matches FleetLocations.updateOnboardPlacement lock order!)
        // so concurrent placement availability edits serialize cleanly with approve() with zero deadlock.
        store.jdbc.queryForList("""
                SELECT id FROM casms_core.offering_placement
                WHERE id IN (
                    SELECT DISTINCT placement_id FROM casms_core.cruise_offering
                    WHERE cruise_id = ? AND placement_id IS NOT NULL
                )
                ORDER BY id ASC FOR UPDATE
                """, UUID.class, cruiseId);
        // Acquire identity_write_lock after cruise/ship locks so approve() serializes strictly
        // with concurrent contract termination or offering/rate/team retirement (zero deadlock).
        store.jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", actor.id());
        store.revision(cruise, body.revision());
        store.state(cruise, "DRAFT");
        var r = evaluateReadiness(cruise);
        if (!r.planningReady()) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'PENDING_APPROVAL', submitted_by = ?, submitted_at = now(), updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), actor.id(), cruiseId, body.revision()));
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_review_event(cruise_id, decision, actor_user_id, reviewed_revision, reason)
                VALUES (?, 'SUBMITTED', ?, ?, ?)
                """, cruiseId, actor.id(), body.revision(), optional(body.reason(), 1000));
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail approve(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
        // SC-BE02: Lock referenced offering_placements AFTER cruise/ship lock (matches FleetLocations.updateOnboardPlacement lock order!)
        // so concurrent placement availability edits serialize cleanly with approve() with zero deadlock.
        store.jdbc.queryForList("""
                SELECT id FROM casms_core.offering_placement
                WHERE id IN (
                    SELECT DISTINCT placement_id FROM casms_core.cruise_offering
                    WHERE cruise_id = ? AND placement_id IS NOT NULL
                )
                ORDER BY id ASC FOR UPDATE
                """, UUID.class, cruiseId);
        // Acquire identity_write_lock after cruise/ship locks so approve() serializes strictly
        // with concurrent contract termination or offering/rate/team retirement (zero deadlock).
        store.jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", actor.id());
        store.revision(cruise, body.revision());
        store.state(cruise, "PENDING_APPROVAL");
        UUID submitter = uuid(cruise, "submitted_by");
        if (actor.id().equals(submitter)) {
            throw error(FORBIDDEN); // Maker != Checker enforced at both service and DB constraint!
        }
        var r = evaluateReadiness(cruise);
        if (!r.approvalReady()) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        // Freeze all commercial, cabin price, route & shore-terms snapshots atomically on approval (HITX-06)!
        itineraryService.snapshotApprovedItinerary(cruiseId);
        store.jdbc.update("""
                UPDATE casms_core.cruise_cabin cc
                SET room_price_vnd = cp.room_price_vnd, status = 'FROZEN'
                FROM casms_core.cruise_cabin_price cp
                WHERE cc.cruise_id = ? AND cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                """, cruiseId);
        store.jdbc.update("UPDATE casms_core.cruise_cabin_price SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.jdbc.update("UPDATE casms_core.cruise_team SET frozen = true WHERE cruise_id = ?", cruiseId);
        // P04-DEP-01: Freeze customer-facing benefit metadata onto cruise_offering before locking frozen = true!
        store.jdbc.update("""
                UPDATE casms_core.cruise_offering co
                SET benefit_category_snapshot = CASE
                        WHEN co.source_kind = 'SHIP_INCLUDED' THEN 'SHIP_INCLUDED'
                        WHEN o.location_type = 'ONSHORE' THEN 'SHORE_ACTIVITY'
                        WHEN o.kind = 'SERVICE' THEN 'ONBOARD_SERVICE'
                        ELSE 'ONBOARD_ACTIVITY'
                    END,
                    description_snapshot = o.description,
                    location_summary_snapshot = COALESCE(
                        (SELECT sma.name
                         FROM casms_core.offering_placement op
                         JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
                         JOIN casms_core.ship_model_area sma ON sma.id = sa.model_area_id
                         WHERE op.id = co.placement_id),
                        (SELECT d.name || ' (' || p.name || ')'
                         FROM casms_core.offering_placement op
                         JOIN casms_core.destination d ON d.id = op.destination_id
                         JOIN casms_core.port p ON p.id = d.port_id
                         WHERE op.id = co.placement_id)
                    ),
                    usage_conditions_snapshot = (
                        SELECT op.operating_conditions
                        FROM casms_core.offering_placement op
                        WHERE op.id = co.placement_id
                    ),
                    availability_mode_snapshot = (
                        SELECT op.availability_mode
                        FROM casms_core.offering_placement op
                        WHERE op.id = co.placement_id
                    ),
                    availability_timezone_snapshot = (
                        SELECT op.availability_timezone
                        FROM casms_core.offering_placement op
                        WHERE op.id = co.placement_id
                    ),
                    availability_windows_snapshot = (
                        SELECT op.availability_windows_json
                        FROM casms_core.offering_placement op
                        WHERE op.id = co.placement_id
                    ),
                    benefit_snapshot_provenance = 'APPROVAL_FREEZE',
                    ship_area_id_snapshot = (
                        SELECT op.ship_area_id FROM casms_core.offering_placement op WHERE op.id = co.placement_id
                    ),
                    model_area_id_snapshot = (
                        SELECT sa.model_area_id
                        FROM casms_core.offering_placement op
                        JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
                        WHERE op.id = co.placement_id
                    ),
                    deck_code_snapshot = (
                        SELECT sma.deck_code
                        FROM casms_core.offering_placement op
                        JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
                        JOIN casms_core.ship_model_area sma ON sma.id = sa.model_area_id
                        WHERE op.id = co.placement_id
                    )
                FROM casms_core.offering o
                WHERE co.cruise_id = ? AND o.id = co.offering_id
                """, cruiseId);
        // SC-BE02: Compute deterministic human-readable availability_summary_snapshot BEFORE locking frozen = true!
        var frozenOfferings = store.jdbc.queryForList("""
                SELECT id, availability_mode_snapshot, availability_timezone_snapshot,
                       availability_windows_snapshot::text AS win_text
                FROM casms_core.cruise_offering
                WHERE cruise_id = ? AND availability_mode_snapshot IS NOT NULL
                """, cruiseId);
        for (var fo : frozenOfferings) {
            var mode = FleetDtos.AvailabilityMode.valueOf(string(fo, "availability_mode_snapshot"));
            String tz = string(fo, "availability_timezone_snapshot");
            var wins = PlacementAvailabilityValidator.parseStoredWindows(string(fo, "win_text"));
            String sum = PlacementAvailabilityValidator.summarize(mode, tz, wins);
            store.jdbc.update("""
                    UPDATE casms_core.cruise_offering
                    SET availability_summary_snapshot = ?,
                        usage_conditions_snapshot = COALESCE(NULLIF(trim(usage_conditions_snapshot), ''), ?)
                    WHERE id = ?
                    """, sum, sum, uuid(fo, "id"));
        }
        store.jdbc.update("UPDATE casms_core.cruise_offering SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.jdbc.update("UPDATE casms_core.service_package SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), actor.id(), cruiseId, body.revision()));
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_review_event(cruise_id, decision, actor_user_id, reviewed_revision, reason)
                VALUES (?, 'APPROVED', ?, ?, ?)
                """, cruiseId, actor.id(), body.revision(), optional(body.reason(), 1000));
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail reject(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        String returnReason = text(body.reason(), 1000);
        var cruise = lockCruiseAndShip(cruiseId);
        // SC-BE02: Lock referenced offering_placements AFTER cruise/ship lock (matches FleetLocations.updateOnboardPlacement lock order!)
        // so concurrent placement availability edits serialize cleanly with approve() with zero deadlock.
        store.jdbc.queryForList("""
                SELECT id FROM casms_core.offering_placement
                WHERE id IN (
                    SELECT DISTINCT placement_id FROM casms_core.cruise_offering
                    WHERE cruise_id = ? AND placement_id IS NOT NULL
                )
                ORDER BY id ASC FOR UPDATE
                """, UUID.class, cruiseId);
        // Acquire identity_write_lock after cruise/ship locks so approve() serializes strictly
        // with concurrent contract termination or offering/rate/team retirement (zero deadlock).
        store.jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", actor.id());
        store.revision(cruise, body.revision());
        store.state(cruise, "PENDING_APPROVAL");
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'DRAFT', submitted_by = NULL, submitted_at = NULL, updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), cruiseId, body.revision()));
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_review_event(cruise_id, decision, actor_user_id, reviewed_revision, reason)
                VALUES (?, 'RETURNED', ?, ?, ?)
                """, cruiseId, actor.id(), body.revision(), returnReason);
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail cancel(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER);
        required(body);
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                Object.class, cruiseId.toString());
        var cruise = lockCruiseAndShip(cruiseId);
        String status = string(cruise, "status");
        if (actor.role() == CRUISE_MANAGER) {
            authorizeCruisePlanningWrite(actor, cruiseId);
            if (!"DRAFT".equals(status)) {
                throw error(FORBIDDEN);
            }
        }
        // Acquire identity_write_lock after cruise/ship locks so cancel() serializes strictly
        // with concurrent contract termination or offering/rate/team retirement (zero deadlock).
        store.jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", actor.id());
        store.revision(cruise, body.revision());
        if ("CANCELLED".equals(status) || "COMPLETED".equals(status)) {
            throw error(CONFLICT);
        }
        // CLEAN05-03: Never silently cancel bookings or fabricate refunds!
        boolean hasActiveBookings = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.booking
                    WHERE cruise_id = ? AND booking_status IN ('PENDING_PAYMENT', 'CONFIRMED')
                )
                """, Boolean.class, cruiseId));
        if (hasActiveBookings) {
            throw error(CONFLICT);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'CANCELLED', sale_control = 'CLOSED', updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), cruiseId, body.revision()));
        // BE-G4-11: Persist cancellation reason in cruise_review_event audit trail
        String cancelReason = optional(body.reason(), 1000);
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_review_event(id, cruise_id, decision, actor_user_id, reviewed_revision, reason)
                VALUES (?, ?, 'CANCELLED', ?, ?, ?)
                """, UUID.randomUUID(), cruiseId, actor.id(), body.revision(), cancelReason);
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail setSaleControl(CorePrincipal actor, UUID cruiseId, SaleControl control, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
        // SC-BE02: Lock referenced offering_placements AFTER cruise/ship lock (matches FleetLocations.updateOnboardPlacement lock order!)
        // so concurrent placement availability edits serialize cleanly with approve() with zero deadlock.
        store.jdbc.queryForList("""
                SELECT id FROM casms_core.offering_placement
                WHERE id IN (
                    SELECT DISTINCT placement_id FROM casms_core.cruise_offering
                    WHERE cruise_id = ? AND placement_id IS NOT NULL
                )
                ORDER BY id ASC FOR UPDATE
                """, UUID.class, cruiseId);
        // Acquire identity_write_lock after cruise/ship locks so approve() serializes strictly
        // with concurrent contract termination or offering/rate/team retirement (zero deadlock).
        store.jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", actor.id());
        store.revision(cruise, body.revision());
        store.state(cruise, "APPROVED");
        if (control == SaleControl.OPEN) {
            Instant now = clock.now();
            Instant saleCloseAt = instant(cruise, "sale_close_at");
            Instant departureAt = instant(cruise, "departure_at");
            if ((saleCloseAt != null && now.isAfter(saleCloseAt))
                    || (departureAt != null && !now.isBefore(departureAt))) {
                throw error(CONFLICT, "SALE_WINDOW_CLOSED", "saleCloseAt",
                        "Cannot open sale after sale_close_at or departure_at has passed.");
            }
            var r = evaluateReadiness(cruise);
            if (!r.approvalReady()) throw error(UNPROCESSABLE_ENTITY);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET sale_control = ?, updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, control.name(), actor.id(), cruiseId, body.revision()));
        return detail(cruiseId);
    }

    @Transactional(readOnly = true)
    CruiseEconomicsReport economics(CorePrincipal actor, UUID cruiseId, EconomicsRequest request) {
        authorizeCruiseRead(actor, cruiseId);
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        var ship = fleet.ship(uuid(cruise, "ship_id"));
        int cruiseMax = integer(cruise, "max_passengers");
        int shipCap = integer(ship, "operating_capacity");

        List<CruiseCabinTypeSummary> summaries = loadCabinTypeSummaries(cruiseId);
        List<CruiseEconomicsEngine.CabinTypeInput> cabinInputs = summaries.stream()
                .map(s -> new CruiseEconomicsEngine.CabinTypeInput(
                        s.cabinTypeId(), s.cabinTypeCode(), s.totalInventory(),
                        s.minOccupancy(), s.maxOccupancy(),
                        s.roomPriceVnd() == null ? null : BigDecimal.valueOf(s.roomPriceVnd())))
                .toList();

        List<ServicePackageView> pkgs = loadPackages(cruiseId);
        List<CruiseOfferingView> offerings = loadOfferings(cruiseId);
        Map<UUID, CruiseOfferingView> offById = new LinkedHashMap<>();
        offerings.forEach(o -> offById.put(o.id(), o));

        List<CruiseEconomicsEngine.PackageInput> pkgInputs = new ArrayList<>();
        for (ServicePackageView p : pkgs) {
            if (!"ACTIVE".equals(p.status())) continue;
            List<CruiseEconomicsEngine.OfferingRateInput> items = new ArrayList<>();
            for (UUID coId : p.cruiseOfferingIds()) {
                var o = offById.get(coId);
                if (o != null) {
                    items.add(new CruiseEconomicsEngine.OfferingRateInput(
                            o.id(), o.sourceKind(), BigDecimal.valueOf(o.pricePerPassengerVnd()), o.commissionRate()));
                }
            }
            pkgInputs.add(new CruiseEconomicsEngine.PackageInput(p.id(), p.code(), items));
        }

        List<CruiseCostView> costs = loadCosts(cruiseId);
        BigDecimal mgmt = costs.stream().filter(c -> c.costGroup() == CostGroup.MANAGEMENT)
                .map(c -> BigDecimal.valueOf(c.estimatedVnd())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal op = costs.stream().filter(c -> c.costGroup() == CostGroup.OPERATION)
                .map(c -> BigDecimal.valueOf(c.estimatedVnd())).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean hasMgmt = costs.stream().anyMatch(c -> c.costGroup() == CostGroup.MANAGEMENT);
        boolean hasOp = costs.stream().anyMatch(c -> c.costGroup() == CostGroup.OPERATION);

        Map<UUID, Integer> offeringCapById = new LinkedHashMap<>();
        for (var row : store.jdbc.queryForList(
                "SELECT id, offering_capacity_limit FROM casms_core.cruise_offering WHERE cruise_id = ? AND offering_capacity_limit IS NOT NULL",
                cruiseId)) {
            offeringCapById.put(uuid(row, "id"), ((Number) row.get("offering_capacity_limit")).intValue());
        }

        // BE-17: Pass null for operation cost when 0 OPERATION rows exist so OPERATION_COST_MISSING warning fires accurately
        return CruiseEconomicsEngine.evaluate(new CruiseEconomicsEngine.EconomicsInput(
                cruiseId, cruiseMax, shipCap, cabinInputs, pkgInputs,
                hasMgmt ? mgmt : null, hasOp ? op : null,
                request == null ? BigDecimal.ZERO : request.targetProfitVnd(),
                request == null ? null : request.scenarioRoomsByCabinType(),
                request == null ? null : request.scenarioPassengersByPackage(),
                offeringCapById));
    }

    // --- 7. Public Catalogue (Zero Internal Commission, Cost, or Contacts!) ---

    @Transactional(readOnly = true)
    List<PublicCruiseSummary> publicCruises() {
        return publicCruises(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Transactional(readOnly = true)
    List<PublicCruiseSummary> publicCruises(
            String q, LocalDate departureFrom, LocalDate departureTo,
            Integer minDays, Integer maxDays, String originPortCode, String destinationPortCode,
            String country, Long minPriceVnd, Long maxPriceVnd, SaleState saleStateFilter,
            Integer requestedPassengers, String sort, Integer page, Integer size) {
        if (departureFrom != null && departureTo != null && departureFrom.isAfter(departureTo)) {
            throw error(BAD_REQUEST);
        }
        if (minDays != null && maxDays != null && minDays > maxDays) {
            throw error(BAD_REQUEST);
        }
        if (minPriceVnd != null && maxPriceVnd != null && minPriceVnd > maxPriceVnd) {
            throw error(BAD_REQUEST);
        }
        if (requestedPassengers != null && requestedPassengers <= 0) {
            throw error(BAD_REQUEST);
        }
        if (page != null && page < 0) {
            throw error(BAD_REQUEST);
        }
        if (size != null && (size <= 0 || size > 100)) {
            throw error(BAD_REQUEST);
        }
        String normSort = (sort == null || sort.isBlank()) ? "DEPARTURE_ASC" : sort.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("DEPARTURE_ASC", "DEPARTURE_DESC", "PRICE_ASC", "PRICE_DESC", "DURATION_ASC").contains(normSort)) {
            throw error(BAD_REQUEST);
        }

        String normQ = (q == null || q.isBlank()) ? null : CatalogStore.foldVietnamese(q);
        String normOrigin = (originPortCode == null || originPortCode.isBlank()) ? null : originPortCode.trim().toUpperCase(Locale.ROOT);
        String normDest = (destinationPortCode == null || destinationPortCode.isBlank()) ? null : destinationPortCode.trim().toUpperCase(Locale.ROOT);
        String normCountry = (country == null || country.isBlank()) ? null : country.trim().toUpperCase(Locale.ROOT);

        var rows = store.jdbc.queryForList("""
                SELECT c.*, s.name AS ship_name
                FROM casms_core.cruise c
                JOIN casms_core.ship s ON s.id = c.ship_id
                WHERE c.status = 'APPROVED' AND c.sale_control IN ('OPEN','NOT_OPEN','SUSPENDED','CLOSED')
                ORDER BY c.departure_at ASC, c.code ASC
                """);
        List<PublicCruiseSummary> out = new ArrayList<>();
        for (var r : rows) {
            var rd = evaluateReadiness(r);
            if (!rd.publicDisplayEligible()) continue;
            UUID cid = uuid(r, "id");
            Instant depAt = instant(r, "departure_at");
            Instant retAt = instant(r, "return_at");
            LocalDate depLocal = depAt.atZone(VN_ZONE).toLocalDate();
            LocalDate retLocal = retAt.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
            int durationDays = (int) Math.max(1L, ChronoUnit.DAYS.between(depLocal, retLocal) + 1L);

            if (departureFrom != null && depLocal.isBefore(departureFrom)) continue;
            if (departureTo != null && depLocal.isAfter(departureTo)) continue;
            if (minDays != null && durationDays < minDays) continue;
            if (maxDays != null && durationDays > maxDays) continue;
            String scopeCountry = string(r, "scope_country");
            if (normCountry != null && !normCountry.equalsIgnoreCase(scopeCountry)) continue;

            List<PublicPortCall> ports = loadPublicPorts(cid);
            String firstPortCode = ports.isEmpty() ? null : ports.getFirst().portCode();
            String firstPortName = ports.isEmpty() ? null : ports.getFirst().portName();
            if (normOrigin != null && !normOrigin.equalsIgnoreCase(firstPortCode)) continue;
            if (normDest != null && ports.stream().noneMatch(p -> normDest.equalsIgnoreCase(p.portCode()))) continue;

            String code = string(r, "code");
            String title = string(r, "title");
            String shipName = string(r, "ship_name");
            if (normQ != null) {
                boolean matchText = CatalogStore.foldVietnamese(code).contains(normQ)
                        || CatalogStore.foldVietnamese(title).contains(normQ)
                        || CatalogStore.foldVietnamese(shipName).contains(normQ)
                        || ports.stream().anyMatch(p -> CatalogStore.foldVietnamese(p.portCode()).contains(normQ)
                                || CatalogStore.foldVietnamese(p.portName()).contains(normQ))
                        || matchesRegionalPortAlias(ports, normQ)
                        || matchesCruiseDestinationOrLocation(cid, normQ);
                if (!matchText) continue;
            }

            Map<UUID, Integer> reservedByType = loadReservedCabinsByType(cid);
            List<PublicCabinType> cabinTypes = loadCabinTypeSummaries(cid).stream()
                    .filter(ct -> ct.totalInventory() > 0 && ct.roomPriceVnd() != null)
                    .map(ct -> new PublicCabinType(ct.cabinTypeId(), ct.cabinTypeCode(), ct.cabinTypeName(),
                            ct.minOccupancy(), ct.maxOccupancy(),
                            Math.max(0, ct.totalInventory() - reservedByType.getOrDefault(ct.cabinTypeId(), 0)),
                            ct.roomPriceVnd()))
                    .toList();
            int availCabins = cabinTypes.stream().mapToInt(PublicCabinType::availableCabins).sum();
            int remainingPax = remainingPassengerCapacity(cid, integer(r, "max_passengers"));

            // P04-01: Starting room price is strictly from CURRENTLY AVAILABLE cabins (never sold-out types)
            Long minAvailableRoomPrice = cabinTypes.stream()
                    .filter(ct -> ct.availableCabins() > 0)
                    .map(PublicCabinType::roomPriceVnd)
                    .min(Long::compareTo).orElse(null);

            Long minPackagePrice = loadPackages(cid).stream()
                    .filter(p -> "ACTIVE".equals(p.status()))
                    .map(ServicePackageView::unitPriceVnd)
                    .min(Long::compareTo).orElse(null);
            // P04-R01: Account for each available cabin type's minOccupancy when estimating minimum booking total!
            Long minEstimatedBookingPrice = minPackagePrice == null ? null
                    : cabinTypes.stream()
                            .filter(ct -> ct.availableCabins() > 0)
                            .map(ct -> Math.addExact(ct.roomPriceVnd(), Math.multiplyExact((long) ct.minOccupancy(), minPackagePrice)))
                            .min(Long::compareTo).orElse(null);

            Integer minAvailCabinOcc = cabinTypes.stream()
                    .filter(ct -> ct.availableCabins() > 0)
                    .map(PublicCabinType::minOccupancy)
                    .min(Integer::compareTo).orElse(null);
            boolean capacityExhausted = availCabins == 0 || remainingPax == 0
                    || minAvailCabinOcc == null || remainingPax < minAvailCabinOcc;
            SaleState effectiveSaleState = capacityExhausted && rd.saleState() == SaleState.OPEN
                    ? SaleState.SOLD_OUT : rd.saleState();
            boolean sellable = rd.sellable() && !capacityExhausted;
            boolean txReady = rd.transactionReady();

            if (saleStateFilter != null && effectiveSaleState != saleStateFilter) continue;
            if (minPriceVnd != null && (minAvailableRoomPrice == null || minAvailableRoomPrice < minPriceVnd)) continue;
            if (maxPriceVnd != null && (minAvailableRoomPrice == null || minAvailableRoomPrice > maxPriceVnd)) continue;
            if (requestedPassengers != null) {
                int maxAvailableSeats = cabinTypes.stream()
                        .mapToInt(ct -> ct.availableCabins() * ct.maxOccupancy()).sum();
                if (remainingPax < requestedPassengers || maxAvailableSeats < requestedPassengers) continue;
            }

            out.add(new PublicCruiseSummary(
                    cid, code, title, depAt, retAt,
                    instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                    scopeCountry, integer(r, "max_passengers"),
                    effectiveSaleState, sellable, txReady, minAvailableRoomPrice,
                    durationDays, firstPortCode, firstPortName, shipName,
                    availCabins, remainingPax, minPackagePrice, minEstimatedBookingPrice, true));
        }

        Comparator<PublicCruiseSummary> cmp = switch (normSort) {
            case "DEPARTURE_DESC" -> Comparator.comparing(PublicCruiseSummary::departureAt).reversed()
                    .thenComparing(PublicCruiseSummary::code);
            case "PRICE_ASC" -> Comparator.comparing(PublicCruiseSummary::startingRoomPriceVnd,
                    Comparator.nullsLast(Long::compareTo)).thenComparing(PublicCruiseSummary::departureAt);
            case "PRICE_DESC" -> Comparator.comparing(PublicCruiseSummary::startingRoomPriceVnd,
                    Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(PublicCruiseSummary::departureAt);
            case "DURATION_ASC" -> Comparator.comparingInt(PublicCruiseSummary::durationDays)
                    .thenComparing(PublicCruiseSummary::departureAt);
            default -> Comparator.comparing(PublicCruiseSummary::departureAt)
                    .thenComparing(PublicCruiseSummary::code);
        };
        out.sort(cmp);

        if (page != null || size != null) {
            int p = page == null ? 0 : page;
            int s = size == null ? 20 : size;
            int fromIdx = p * s;
            if (fromIdx >= out.size()) return List.of();
            int toIdx = Math.min(out.size(), fromIdx + s);
            return List.copyOf(out.subList(fromIdx, toIdx));
        }
        return List.copyOf(out);
    }

    @Transactional(readOnly = true)
    PublicCruiseDetail publicCruiseDetail(UUID cruiseId) {
        var r = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        var rd = evaluateReadiness(r);
        if (!rd.publicDisplayEligible()) {
            throw error(NOT_FOUND);
        }
        Instant depAt = instant(r, "departure_at");
        Instant retAt = instant(r, "return_at");
        LocalDate depLocal = depAt.atZone(VN_ZONE).toLocalDate();
        LocalDate retLocal = retAt.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int durationDays = (int) Math.max(1L, ChronoUnit.DAYS.between(depLocal, retLocal) + 1L);

        var shipRow = store.one("SELECT id, code, name, operating_capacity FROM casms_core.ship WHERE id = ?", uuid(r, "ship_id"));
        PublicShipSummary shipSummary = new PublicShipSummary(
                uuid(shipRow, "id"), string(shipRow, "code"), string(shipRow, "name"), integer(shipRow, "operating_capacity"));

        List<PublicPortCall> itinerary = loadPublicPorts(cruiseId);
        Map<UUID, Integer> reservedByType = loadReservedCabinsByType(cruiseId);
        List<PublicCabinType> cabinTypes = loadCabinTypeSummaries(cruiseId).stream()
                .filter(ct -> ct.totalInventory() > 0 && ct.roomPriceVnd() != null)
                .map(ct -> new PublicCabinType(ct.cabinTypeId(), ct.cabinTypeCode(), ct.cabinTypeName(),
                        ct.minOccupancy(), ct.maxOccupancy(),
                        Math.max(0, ct.totalInventory() - reservedByType.getOrDefault(ct.cabinTypeId(), 0)),
                        ct.roomPriceVnd()))
                .toList();
        int totalAvail = cabinTypes.stream().mapToInt(PublicCabinType::availableCabins).sum();
        int remainingPax = remainingPassengerCapacity(cruiseId, integer(r, "max_passengers"));
        boolean txReady = rd.transactionReady();

        // P04-DEP-01: Read package benefits & ship-included benefits STRICTLY from frozen cruise_offering snapshots!
        Map<UUID, List<PublicProgramWindow>> windowsByOffering = loadPublicWindowsByOffering(cruiseId);
        Map<UUID, PublicBenefitItem> commercialBenefitsByOffering = new LinkedHashMap<>();
        List<PublicBenefitItem> shipIncludedBenefits = new ArrayList<>();
        for (var co : store.jdbc.queryForList("""
                SELECT id, source_kind, offering_name, coverage_mode,
                       benefit_category_snapshot, description_snapshot,
                       location_summary_snapshot, usage_conditions_snapshot
                FROM casms_core.cruise_offering
                WHERE cruise_id = ?
                ORDER BY source_kind, offering_name, id
                """, cruiseId)) {
            UUID coId = uuid(co, "id");
            String sourceKind = string(co, "source_kind");
            String category = string(co, "benefit_category_snapshot");
            if (category == null) {
                category = "SHIP_INCLUDED".equals(sourceKind) ? "SHIP_INCLUDED" : "ONBOARD_SERVICE";
            }
            PublicBenefitItem item = new PublicBenefitItem(
                    coId, category, string(co, "offering_name"),
                    string(co, "description_snapshot"),
                    string(co, "location_summary_snapshot"),
                    string(co, "coverage_mode"),
                    string(co, "usage_conditions_snapshot"),
                    windowsByOffering.getOrDefault(coId, List.of()));
            if ("SHIP_INCLUDED".equals(sourceKind)) {
                shipIncludedBenefits.add(item);
            } else {
                commercialBenefitsByOffering.put(coId, item);
            }
        }

        List<PublicPackage> packages = loadPackages(cruiseId).stream()
                .filter(p -> "ACTIVE".equals(p.status()))
                .map(p -> {
                    List<PublicBenefitItem> pkgBenefits = p.cruiseOfferingIds().stream()
                            .map(commercialBenefitsByOffering::get)
                            .filter(b -> b != null)
                            .toList();
                    return new PublicPackage(p.id(), p.code(), p.name(), p.unitPriceVnd(), pkgBenefits);
                })
                .toList();

        List<PublicRegulationView> regulations = store.jdbc.queryForList("""
                SELECT regulation_code, regulation_version, scope_kind, title, body
                FROM casms_core.cruise_regulation
                WHERE cruise_id = ?
                ORDER BY scope_kind, regulation_code, regulation_version
                """, cruiseId).stream()
                .map(reg -> new PublicRegulationView(
                        string(reg, "regulation_code"), integer(reg, "regulation_version"),
                        string(reg, "scope_kind"), string(reg, "title"), string(reg, "body")))
                .toList();

        Integer minAvailCabinOcc = cabinTypes.stream()
                .filter(ct -> ct.availableCabins() > 0)
                .map(PublicCabinType::minOccupancy)
                .min(Integer::compareTo).orElse(null);
        boolean capacityExhausted = totalAvail == 0 || remainingPax == 0
                || minAvailCabinOcc == null || remainingPax < minAvailCabinOcc;
        SaleState effectiveSaleState = capacityExhausted && rd.saleState() == SaleState.OPEN
                ? SaleState.SOLD_OUT : rd.saleState();
        return new PublicCruiseDetail(
                cruiseId, string(r, "code"), string(r, "title"),
                depAt, retAt,
                instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                string(r, "scope_country"), integer(r, "max_passengers"),
                effectiveSaleState,
                rd.sellable() && !capacityExhausted, txReady,
                itinerary, cabinTypes, packages,
                durationDays, shipSummary, remainingPax,
                List.copyOf(shipIncludedBenefits), regulations, true);
    }

    @Transactional(readOnly = true)
    PublicAvailableCabinsResponse publicAvailableCabins(UUID cruiseId, UUID cabinTypeId, Integer requestedOccupancy) {
        if (requestedOccupancy != null && requestedOccupancy <= 0) {
            throw error(BAD_REQUEST);
        }
        var r = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        var rd = evaluateReadiness(r);
        if (!rd.publicDisplayEligible()) {
            throw error(NOT_FOUND);
        }
        int remainingPax = remainingPassengerCapacity(cruiseId, integer(r, "max_passengers"));
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("""
                SELECT cc.id AS cruise_cabin_id, cc.cabin_type_id, ct.code AS cabin_type_code,
                       ct.name AS cabin_type_name, cc.cabin_code, cc.min_occupancy, cc.max_occupancy,
                       COALESCE(cc.room_price_vnd, cp.room_price_vnd) AS approved_room_price_vnd,
                       sc.deck_code AS deck_code, smd.name AS deck_name
                FROM casms_core.cruise_cabin cc
                JOIN casms_core.cabin_type ct ON ct.id = cc.cabin_type_id
                LEFT JOIN casms_core.ship_cabin sc ON sc.id = cc.ship_cabin_id
                LEFT JOIN casms_core.ship_model_deck smd
                  ON smd.model_version_id = sc.model_version_id AND smd.code = sc.deck_code
                LEFT JOIN casms_core.cruise_cabin_price cp
                  ON cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                WHERE cc.cruise_id = ?
                  AND COALESCE(cc.room_price_vnd, cp.room_price_vnd) IS NOT NULL
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.booking_room br
                      JOIN casms_core.booking b ON b.id = br.booking_id
                      WHERE br.cruise_cabin_id = cc.id AND br.allocation_status IN ('HELD','CONFIRMED')
                        AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                  )
                """);
        params.add(cruiseId);
        params.add(Timestamp.from(clock.now()));
        if (cabinTypeId != null) {
            sql.append(" AND cc.cabin_type_id = ?");
            params.add(cabinTypeId);
        }
        if (requestedOccupancy != null) {
            sql.append(" AND cc.min_occupancy <= ? AND cc.max_occupancy >= ?");
            params.add(requestedOccupancy);
            params.add(requestedOccupancy);
        }
        sql.append(" ORDER BY ct.code, cc.cabin_code");

        List<PublicAvailableCabin> cabins = store.jdbc.queryForList(sql.toString(), params.toArray()).stream()
                .map(c -> new PublicAvailableCabin(
                        uuid(c, "cruise_cabin_id"), uuid(c, "cabin_type_id"),
                        string(c, "cabin_type_code"), string(c, "cabin_type_name"),
                        string(c, "cabin_code"), integer(c, "min_occupancy"), integer(c, "max_occupancy"),
                        ((Number) c.get("approved_room_price_vnd")).longValue(), true,
                        string(c, "deck_code"), string(c, "deck_name")))
                .toList();
        int totalAvail = countAvailableCabins(cruiseId);
        SaleState effectiveSaleState = (totalAvail == 0 || remainingPax == 0) && rd.saleState() == SaleState.OPEN
                ? SaleState.SOLD_OUT : rd.saleState();
        return new PublicAvailableCabinsResponse(
                cruiseId, effectiveSaleState,
                rd.sellable() && totalAvail > 0 && remainingPax > 0,
                rd.transactionReady(), remainingPax,
                "Final eligibility including shared package and offering capacity is validated at quote and booking creation.",
                cabins);
    }

    private boolean matchesCruiseDestinationOrLocation(UUID cruiseId, String foldedQ) {
        var destRows = store.jdbc.queryForList("""
                SELECT d.code, d.name, d.details
                FROM casms_core.cruise_port cp
                JOIN casms_core.destination d ON d.port_id = cp.port_id
                WHERE cp.cruise_id = ?
                """, cruiseId);
        for (var d : destRows) {
            if (CatalogStore.foldVietnamese(string(d, "code")).contains(foldedQ)
                    || CatalogStore.foldVietnamese(string(d, "name")).contains(foldedQ)
                    || CatalogStore.foldVietnamese(string(d, "details")).contains(foldedQ)) {
                return true;
            }
        }
        var locRows = store.jdbc.queryForList("""
                SELECT location_summary_snapshot
                FROM casms_core.cruise_offering
                WHERE cruise_id = ? AND location_summary_snapshot IS NOT NULL
                """, cruiseId);
        for (var l : locRows) {
            if (CatalogStore.foldVietnamese(string(l, "location_summary_snapshot")).contains(foldedQ)) {
                return true;
            }
        }
        return false;
    }

    private static final List<Map.Entry<List<String>, List<String>>> REGIONAL_PORT_ALIASES = List.of(
            Map.entry(List.of("ha long", "vinh ha long", "quang ninh"),
                    List.of("vnhlg", "vntch", "f1-hl-", "tuan chau", "ti top", "bai chay", "hon gai", "lan ha", "trinh nu", "sang toi", "viet hai")),
            Map.entry(List.of("con dao", "ba ria"),
                    List.of("vncdo", "f1-cd-", "ben dam", "hon cau", "con dao")),
            Map.entry(List.of("nha trang", "khanh hoa"),
                    List.of("vnnha", "f1-nt-", "cau da", "hon tam", "nha trang")),
            Map.entry(List.of("da nang"),
                    List.of("vndad", "f1-dn-", "tien sa", "da nang")),
            Map.entry(List.of("cat ba", "hai phong"),
                    List.of("vncba", "f1-cb-", "cat ba", "hai phong")),
            Map.entry(List.of("phu quoc", "kien giang"),
                    List.of("vnpqc", "f1-pq-", "an thoi", "phu quoc"))
    );

    static boolean matchesRegionalPortAlias(List<PublicPortCall> ports, String foldedQ) {
        if (foldedQ == null || foldedQ.length() < 4 || ports == null || ports.isEmpty()) {
            return false;
        }
        for (var entry : REGIONAL_PORT_ALIASES) {
            boolean queryMatchesRegion = entry.getKey().stream()
                    .anyMatch(alias -> foldedQ.contains(alias) || alias.contains(foldedQ));
            if (!queryMatchesRegion) continue;
            for (var p : ports) {
                String pCode = CatalogStore.foldVietnamese(p.portCode());
                String pName = CatalogStore.foldVietnamese(p.portName());
                if (entry.getValue().stream().anyMatch(tok -> pCode.contains(tok) || pName.contains(tok))) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<PublicPortCall> loadPublicPorts(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT cp.seq, p.code AS port_code, p.name AS port_name, cp.country_code,
                       cp.arrival_at, cp.departure_at, cp.earliest_disembark_at, cp.all_aboard_deadline_at
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq
                """, cruiseId).stream()
                .map(p -> new PublicPortCall(
                        integer(p, "seq"), string(p, "port_code"), string(p, "port_name"),
                        string(p, "country_code"), instant(p, "arrival_at"), instant(p, "departure_at"),
                        instant(p, "earliest_disembark_at"), instant(p, "all_aboard_deadline_at")))
                .toList();
    }

    private Map<UUID, List<PublicProgramWindow>> loadPublicWindowsByOffering(UUID cruiseId) {
        Map<UUID, List<PublicProgramWindow>> map = new LinkedHashMap<>();
        for (var w : store.jdbc.queryForList("""
                SELECT id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity
                FROM casms_core.offering_window
                WHERE cruise_id = ?
                ORDER BY starts_at ASC, seq ASC, id ASC
                """, cruiseId)) {
            UUID coId = uuid(w, "cruise_offering_id");
            map.computeIfAbsent(coId, k -> new ArrayList<>()).add(new PublicProgramWindow(
                    uuid(w, "id"), integer(w, "seq"), uuid(w, "cruise_port_id"),
                    instant(w, "starts_at"), instant(w, "ends_at"), integer(w, "capacity")));
        }
        return map;
    }

    private int remainingPassengerCapacity(UUID cruiseId, int maxPassengers) {
        Timestamp nowTs = Timestamp.from(clock.now());
        long reservedPax = store.jdbc.queryForObject("""
                SELECT coalesce(sum(passenger_count), 0)
                FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status IN ('PENDING_PAYMENT','CONFIRMED')
                  AND NOT (booking_status = 'PENDING_PAYMENT' AND hold_expires_at <= ?)
                """, Long.class, cruiseId, nowTs);
        return (int) Math.max(0L, maxPassengers - reservedPax);
    }

    private int countAvailableCabins(UUID cruiseId) {
        Timestamp nowTs = Timestamp.from(clock.now());
        return store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_cabin cc
                WHERE cc.cruise_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.booking_room br
                      JOIN casms_core.booking b ON b.id = br.booking_id
                      WHERE br.cruise_cabin_id = cc.id AND br.allocation_status IN ('HELD','CONFIRMED')
                        AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                  )
                """, Integer.class, cruiseId, nowTs);
    }

    private Map<UUID, Integer> loadReservedCabinsByType(UUID cruiseId) {
        Timestamp nowTs = Timestamp.from(clock.now());
        Map<UUID, Integer> map = new LinkedHashMap<>();
        for (var row : store.jdbc.queryForList("""
                SELECT br.cabin_type_id, count(*) AS cnt
                FROM casms_core.booking_room br
                JOIN casms_core.booking b ON b.id = br.booking_id
                WHERE br.cruise_id = ? AND br.allocation_status IN ('HELD','CONFIRMED')
                  AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                GROUP BY br.cabin_type_id
                """, cruiseId, nowTs)) {
            map.put(uuid(row, "cabin_type_id"), ((Number) row.get("cnt")).intValue());
        }
        return map;
    }

    // --- Helpers ---

    private CruiseReadiness evaluateReadiness(Map<String, Object> cruise) {
        UUID cruiseId = uuid(cruise, "id");
        UUID shipId = uuid(cruise, "ship_id");
        CruiseStatus status = CruiseStatus.valueOf(string(cruise, "status"));
        SaleControl saleControl = SaleControl.valueOf(string(cruise, "sale_control"));
        // BE-G4-08: Terminal closed cruises (CANCELLED / COMPLETED) never emit planning blockers or readiness
        if (status == CruiseStatus.CANCELLED || status == CruiseStatus.COMPLETED) {
            SaleState closedSaleState = status == CruiseStatus.CANCELLED ? SaleState.CLOSED : SaleState.NOT_YET_OPEN;
            return new CruiseReadiness(false, false, false, false, false, false,
                    closedSaleState, List.of(), List.of(), List.of());
        }
        Instant now = clock.now();
        Instant depAt = instant(cruise, "departure_at");
        Instant retAt = instant(cruise, "return_at");
        Instant saleOpen = instant(cruise, "sale_open_at");
        Instant saleClose = instant(cruise, "sale_close_at");
        LocalDate depDate = depAt.atZone(VN_ZONE).toLocalDate();
        LocalDate retDate = retAt.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int cruiseMax = integer(cruise, "max_passengers");
        boolean approvedSnap = itineraryService.isApprovedSnapshotCruise(cruise);

        List<ReadinessBlocker> blockers = new ArrayList<>();
        List<ItineraryFeasibilityEngine.FeasibilityIssue> issues = new ArrayList<>();
        List<ReadinessGroupCheck> checks = new ArrayList<>();

        // 1. SHIP_AND_ASSIGNMENT (real checks: ship active, capacity, SHIP_MANAGER, ASM, no schedule overlap)
        var ship = fleet.ship(shipId);
        int shipBlockers = 0;
        if (!"ACTIVE".equals(string(ship, "status"))) {
            shipBlockers++;
            blockers.add(new ReadinessBlocker(shipId, "SHIP_NOT_ACTIVE", "Assigned ship is not ACTIVE"));
        }
        if (cruiseMax > integer(ship, "operating_capacity")) {
            shipBlockers++;
            blockers.add(new ReadinessBlocker(shipId, "MAX_PASSENGERS_EXCEEDS_SHIP_CAPACITY", "maxPassengers exceeds ship operating_capacity"));
        }
        long activeShipMgrs = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.ship_manager_assignment
                WHERE ship_id = ? AND assignment_status = 'ACTIVE'
                """, Long.class, shipId);
        if (activeShipMgrs < 1) {
            shipBlockers++;
            blockers.add(new ReadinessBlocker(shipId, "SHIP_MANAGER_REQUIRED", "Active assigned SHIP_MANAGER is required"));
        }
        long activeMgrs = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_manager cm
                JOIN casms_core.app_user u ON u.id = cm.manager_user_id
                WHERE cm.cruise_id = ? AND cm.assignment_type = 'ACTIVITY_SERVICE_MANAGER'
                  AND cm.active = true AND u.status = 'ACTIVE' AND u.role = 'ACTIVITY_SERVICE_MANAGER'
                """, Long.class, cruiseId);
        if (activeMgrs != 1) {
            shipBlockers++;
            blockers.add(new ReadinessBlocker(cruiseId, "CRUISE_ASM_REQUIRED", "One active ASM manager is required"));
        }
        if (!approvedSnap) {
            boolean overlaps = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM casms_core.cruise c
                        WHERE c.ship_id = ? AND c.id <> ?
                          AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                          AND c.departure_at < ? AND c.return_at > ?
                    )
                    """, Boolean.class, shipId, cruiseId, Timestamp.from(retAt), Timestamp.from(depAt)));
            if (overlaps) {
                shipBlockers++;
                blockers.add(new ReadinessBlocker(shipId, "RESOURCE_TIME_CONFLICT", "Ship schedule overlaps another committed cruise"));
            }
            boolean shipMaintOverlap = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM casms_core.fleet_maintenance_block m
                        WHERE m.ship_id = ? AND m.scope_type = 'SHIP' AND m.status = 'SCHEDULED'
                          AND m.starts_at < ? AND m.ends_at > ?
                    )
                    """, Boolean.class, shipId, Timestamp.from(retAt), Timestamp.from(depAt)));
            if (shipMaintOverlap) {
                shipBlockers++;
                blockers.add(new ReadinessBlocker(shipId, "SHIP_MAINTENANCE_CONFLICT", "Ship has a scheduled maintenance block overlapping cruise interval"));
            }
        }
        checks.add(new ReadinessGroupCheck("SHIP_AND_ASSIGNMENT", shipBlockers == 0 ? "PASS" : "BLOCKER", shipBlockers, 0, 0));

        // 2. CABIN_AND_PRICING (for unapproved cruises, also verify live physical cabin status & maintenance blocks)
        var cabinTypes = loadCabinTypeSummaries(cruiseId);
        int cabinBlockers = 0;
        int totalCabinCap = 0;
        for (var ct : cabinTypes) {
            if (ct.totalInventory() > 0) {
                totalCabinCap += ct.totalInventory() * ct.maxOccupancy();
                if (!ct.priceConfigured()) {
                    cabinBlockers++;
                    blockers.add(new ReadinessBlocker(ct.cabinTypeId(), "CABIN_TYPE_PRICE_MISSING",
                            "Missing room price for cabin type " + ct.cabinTypeCode()));
                }
            }
        }
        if (!approvedSnap) {
            long unavailableMaterializedCabins = store.jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.cruise_cabin cc
                    JOIN casms_core.ship_cabin sc ON sc.id = cc.ship_cabin_id
                    WHERE cc.cruise_id = ?
                      AND (sc.status <> 'ACTIVE' OR EXISTS (
                          SELECT 1 FROM casms_core.fleet_maintenance_block m
                          WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                            AND m.starts_at < ? AND m.ends_at > ?
                      ))
                    """, Long.class, cruiseId, Timestamp.from(retAt), Timestamp.from(depAt));
            if (unavailableMaterializedCabins > 0) {
                cabinBlockers++;
                blockers.add(new ReadinessBlocker(cruiseId, "CABIN_UNAVAILABLE_OR_MAINTENANCE",
                        unavailableMaterializedCabins + " cruise cabins are currently inactive or under overlapping maintenance"));
            }
        }
        if (totalCabinCap <= 0) {
            cabinBlockers++;
            blockers.add(new ReadinessBlocker(cruiseId, "CRUISE_CABINS_MISSING", "No active cabins configured for cruise"));
        } else if (cruiseMax > totalCabinCap) {
            cabinBlockers++;
            blockers.add(new ReadinessBlocker(cruiseId, "MAX_PASSENGERS_EXCEEDS_CABIN_CAPACITY",
                    "Cruise maxPassengers (" + cruiseMax + ") exceeds available cabin capacity (" + totalCabinCap + ")"));
        }
        checks.add(new ReadinessGroupCheck("CABIN_AND_PRICING", cabinBlockers == 0 ? "PASS" : "BLOCKER", cabinBlockers, 0, 0));

        // 3. ROUTE_AND_ITINERARY (HITX-01: Complete Itinerary Graph — order, adjacency, no missing/duplicate/disconnected legs, times, routes!)
        int routeBlockers = 0;
        int routeUnknowns = 0;
        var graphIssues = itineraryService.evaluateCruiseItineraryGraph(cruise);
        for (var iss : graphIssues) {
            issues.add(iss);
            if (iss.severity() == ItineraryFeasibilityEngine.IssueSeverity.BLOCKER) {
                routeBlockers++;
                blockers.add(new ReadinessBlocker(iss.entityId() != null ? iss.entityId() : cruiseId, iss.code(), iss.suggestion()));
            } else if (iss.severity() == ItineraryFeasibilityEngine.IssueSeverity.UNKNOWN) {
                routeUnknowns++;
                blockers.add(new ReadinessBlocker(iss.entityId() != null ? iss.entityId() : cruiseId, iss.code(), iss.suggestion()));
            }
        }
        checks.add(new ReadinessGroupCheck("ROUTE_AND_ITINERARY",
                routeBlockers > 0 ? "BLOCKER" : (routeUnknowns > 0 ? "UNKNOWN" : "PASS"),
                routeBlockers, 0, routeUnknowns));

        // 4. PORT_AND_SHORE_WINDOW (real check: stop presence + shore window completeness for stops hosting ONSHORE windows)
        int portWinBlockers = 0;
        int portWinUnknowns = 0;
        var ports = loadPorts(cruiseId);
        if (ports.isEmpty()) portWinBlockers++;
        long missingShoreWinOnOnshoreStop = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering o ON o.id = co.offering_id
                JOIN casms_core.cruise_port cp ON cp.id = ow.cruise_port_id
                WHERE ow.cruise_id = ? AND o.location_type = 'ONSHORE'
                  AND (cp.earliest_disembark_at IS NULL OR cp.all_aboard_deadline_at IS NULL)
                """, Long.class, cruiseId);
        if (missingShoreWinOnOnshoreStop > 0) {
            portWinUnknowns++;
            blockers.add(new ReadinessBlocker(cruiseId, "SHORE_WINDOW_UNKNOWN",
                    "ONSHORE activity scheduled on a stop without confirmed disembark/all-aboard times"));
        }
        checks.add(new ReadinessGroupCheck("PORT_AND_SHORE_WINDOW",
                portWinBlockers > 0 ? "BLOCKER" : (portWinUnknowns > 0 ? "UNKNOWN" : "PASS"),
                portWinBlockers, 0, portWinUnknowns));

        // 5. ACTIVITY_AND_SERVICE (real check: validate all persisted offering_windows & ONBOARD placements for DRAFT cruises)
        int actBlockers = 0;
        var offerings = loadOfferings(cruiseId);
        if (!approvedSnap) {
            // BE-PLAN-01: Every ONBOARD offering with a placement (or configured with fleet placements, e.g. cleared by replaceShip)
            // must have an ACTIVE placement on this cruise's ship & an ACTIVE ship area before submission/approval
            var onboardPlacementRows = store.jdbc.queryForList("""
                    SELECT co.id AS cruise_offering_id, co.offering_name, co.placement_id,
                           op.status AS placement_status, op.ship_id AS placement_ship_id,
                           sa.status AS area_status,
                           EXISTS (
                               SELECT 1 FROM casms_core.offering_placement op2
                               WHERE op2.offering_id = co.offering_id
                           ) AS has_any_fleet_placement
                    FROM casms_core.cruise_offering co
                    JOIN casms_core.offering o ON o.id = co.offering_id
                    LEFT JOIN casms_core.offering_placement op ON op.id = co.placement_id
                    LEFT JOIN casms_core.ship_area sa ON sa.id = op.ship_area_id
                    WHERE co.cruise_id = ? AND o.location_type = 'ONBOARD'
                    ORDER BY co.id
                    """, cruiseId);
            for (var ob : onboardPlacementRows) {
                UUID coId = uuid(ob, "cruise_offering_id");
                String name = string(ob, "offering_name");
                UUID plcId = uuid(ob, "placement_id");
                if (plcId == null) {
                    if (Boolean.TRUE.equals(ob.get("has_any_fleet_placement"))) {
                        actBlockers++;
                        blockers.add(new ReadinessBlocker(coId, "ONBOARD_PLACEMENT_REQUIRED",
                                "Onboard offering '" + name + "' requires an active ship placement before submission"));
                    }
                } else if (!"ACTIVE".equals(string(ob, "placement_status"))
                        || !shipId.equals(uuid(ob, "placement_ship_id"))
                        || !"ACTIVE".equals(string(ob, "area_status"))) {
                    actBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "ONBOARD_PLACEMENT_INVALID",
                            "Onboard offering '" + name + "' placement or ship area is inactive or belongs to another ship"));
                }
            }
            var winRows = store.jdbc.queryForList("""
                    SELECT id, cruise_offering_id, cruise_port_id, starts_at, ends_at, capacity
                    FROM casms_core.offering_window WHERE cruise_id = ?
                    """, cruiseId);
            for (var w : winRows) {
                var wIssues = itineraryService.validateOfferingWindowRules(
                        cruiseId, uuid(w, "cruise_offering_id"), uuid(w, "cruise_port_id"),
                        instant(w, "starts_at"), instant(w, "ends_at"), integer(w, "capacity"), uuid(w, "id"));
                for (var wi : wIssues) {
                    if (wi.severity() == ItineraryFeasibilityEngine.IssueSeverity.BLOCKER) {
                        actBlockers++;
                        issues.add(wi);
                        blockers.add(new ReadinessBlocker(wi.entityId() != null ? wi.entityId() : uuid(w, "id"), wi.code(), wi.suggestion()));
                    }
                }
            }
        }
        checks.add(new ReadinessGroupCheck("ACTIVITY_AND_SERVICE",
                actBlockers > 0 ? "BLOCKER" : (offerings.isEmpty() ? "WARNING" : "PASS"),
                actBlockers, offerings.isEmpty() ? 1 : 0, 0));

        // 6. SUPPLIER_CONTRACT_AND_RATE (CLEAN-02.1 R01 + P03-01 CF-09: FULL_VOYAGE vs SCHEDULED_WINDOWS coverage)
        int supBlockers = 0;
        if (!approvedSnap) {
            var commRows = store.jdbc.queryForList("""
                    SELECT co.id AS cruise_offering_id, co.offering_name, co.coverage_mode,
                           o.status AS offering_status,
                           s.status AS supplier_status,
                           k.status AS contract_status, k.valid_from, k.valid_to,
                           r.status AS rate_status, r.effective_from, r.effective_to
                    FROM casms_core.cruise_offering co
                    JOIN casms_core.offering o ON o.id = co.offering_id
                    JOIN casms_core.contract_offering r ON r.id = co.rate_id
                    JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                    JOIN casms_core.supplier s ON s.id = co.supplier_id
                    WHERE co.cruise_id = ? AND co.source_kind = 'COMMERCIAL'
                    ORDER BY co.id
                    """, cruiseId);
            for (var row : commRows) {
                UUID coId = uuid(row, "cruise_offering_id");
                String name = string(row, "offering_name");
                CoverageMode mode = CoverageMode.valueOf(string(row, "coverage_mode"));
                if (!"ACTIVE".equals(string(row, "supplier_status"))) {
                    supBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "SUPPLIER_INACTIVE",
                            "Supplier for commercial offering '" + name + "' is not ACTIVE"));
                }
                if (!"ACTIVE".equals(string(row, "contract_status"))) {
                    supBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "CONTRACT_NOT_ACTIVE",
                            "Contract for commercial offering '" + name + "' is not ACTIVE (" + string(row, "contract_status") + ")"));
                }
                if (!"ACTIVE".equals(string(row, "offering_status"))) {
                    supBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "OFFERING_RETIRED",
                            "Commercial offering '" + name + "' is not ACTIVE (" + string(row, "offering_status") + ")"));
                }
                if (!"APPROVED".equals(string(row, "rate_status"))) {
                    supBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "RATE_NOT_APPROVED",
                            "Commercial rate for offering '" + name + "' is not APPROVED (" + string(row, "rate_status") + ")"));
                }
                LocalDate kFrom = ((Date) row.get("valid_from")).toLocalDate();
                LocalDate kTo = ((Date) row.get("valid_to")).toLocalDate();
                LocalDate rFrom = ((Date) row.get("effective_from")).toLocalDate();
                LocalDate rTo = ((Date) row.get("effective_to")).toLocalDate();
                if (mode == CoverageMode.FULL_VOYAGE) {
                    if (kFrom.isAfter(depDate) || kTo.isBefore(retDate)) {
                        supBlockers++;
                        blockers.add(new ReadinessBlocker(coId, "CONTRACT_DATE_OUT_OF_RANGE",
                                "Contract validity for offering '" + name + "' does not cover voyage dates"));
                    }
                    if (rFrom.isAfter(depDate) || rTo.isBefore(retDate)) {
                        supBlockers++;
                        blockers.add(new ReadinessBlocker(coId, "RATE_DATE_OUT_OF_RANGE",
                                "Commercial rate dates for offering '" + name + "' do not cover voyage dates"));
                    }
                } else {
                    var coWins = store.jdbc.queryForList(
                            "SELECT id, starts_at, ends_at FROM casms_core.offering_window WHERE cruise_offering_id = ?", coId);
                    if (coWins.isEmpty()) {
                        supBlockers++;
                        blockers.add(new ReadinessBlocker(coId, "OFFERING_WINDOWS_REQUIRED",
                                "Scheduled-windows offering '" + name + "' requires at least one offering window before submission"));
                    } else {
                        for (var cw : coWins) {
                            LocalDate wf = instant(cw, "starts_at").atZone(VN_ZONE).toLocalDate();
                            LocalDate wt = instant(cw, "ends_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                            if (kFrom.isAfter(wf) || kTo.isBefore(wt)) {
                                supBlockers++;
                                blockers.add(new ReadinessBlocker(uuid(cw, "id"), "CONTRACT_DATE_OUT_OF_RANGE",
                                        "Contract validity for offering '" + name + "' does not cover scheduled window dates"));
                            }
                            if (rFrom.isAfter(wf) || rTo.isBefore(wt)) {
                                supBlockers++;
                                blockers.add(new ReadinessBlocker(uuid(cw, "id"), "RATE_DATE_OUT_OF_RANGE",
                                        "Commercial rate dates for offering '" + name + "' do not cover scheduled window dates"));
                            }
                        }
                    }
                }
            }
            var shipIncludedRows = store.jdbc.queryForList("""
                    SELECT co.id AS cruise_offering_id, co.offering_name, co.coverage_mode,
                           o.status AS offering_status,
                           (SELECT count(*) FROM casms_core.offering_window ow WHERE ow.cruise_offering_id = co.id) AS win_cnt
                    FROM casms_core.cruise_offering co
                    JOIN casms_core.offering o ON o.id = co.offering_id
                    WHERE co.cruise_id = ? AND co.source_kind = 'SHIP_INCLUDED'
                    ORDER BY co.id
                    """, cruiseId);
            for (var row : shipIncludedRows) {
                UUID coId = uuid(row, "cruise_offering_id");
                String name = string(row, "offering_name");
                if (!"ACTIVE".equals(string(row, "offering_status"))) {
                    supBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "OFFERING_RETIRED",
                            "Ship-included activity '" + name + "' is not ACTIVE (" + string(row, "offering_status") + ")"));
                }
                // BE-PLAN-05: SCHEDULED_WINDOWS SHIP_INCLUDED offerings also require at least one offering window
                if ("SCHEDULED_WINDOWS".equals(string(row, "coverage_mode"))
                        && ((Number) row.get("win_cnt")).longValue() == 0L) {
                    supBlockers++;
                    blockers.add(new ReadinessBlocker(coId, "OFFERING_WINDOWS_REQUIRED",
                            "Scheduled-windows ship-included offering '" + name + "' requires at least one offering window before submission"));
                }
            }
        }
        checks.add(new ReadinessGroupCheck("SUPPLIER_CONTRACT_AND_RATE", supBlockers == 0 ? "PASS" : "BLOCKER", supBlockers, 0, 0));

        // 7. RENTAL_TEAMS (CLEAN-02.1 R01: live validation of supplier, contract, team status & date coverage for unapproved cruises)
        var teams = loadTeams(cruiseId);
        int teamBlockers = 0;
        boolean hasCrew = teams.stream().anyMatch(t -> t.teamRole() == TeamRole.SHIP_CREW);
        boolean hasHk = teams.stream().anyMatch(t -> t.teamRole() == TeamRole.HOUSEKEEPING_CREW);
        if (!hasCrew) { teamBlockers++; blockers.add(new ReadinessBlocker(cruiseId, "SHIP_CREW_TEAM_REQUIRED", "Approved SHIP_CREW team required")); }
        if (!hasHk) { teamBlockers++; blockers.add(new ReadinessBlocker(cruiseId, "HOUSEKEEPING_TEAM_REQUIRED", "Approved HOUSEKEEPING_CREW team required")); }
        if (!approvedSnap) {
            var liveTeams = store.jdbc.queryForList("""
                    SELECT ct.id AS cruise_team_id, ct.team_role, ct.day_rate_vnd,
                           t.status AS team_status, t.team_type,
                           k.status AS contract_status, k.valid_from, k.valid_to,
                           s.status AS supplier_status
                    FROM casms_core.cruise_team ct
                    JOIN casms_core.supplier_team t ON t.id = ct.supplier_team_id
                    JOIN casms_core.supplier_contract k ON k.id = ct.contract_id
                    JOIN casms_core.supplier s ON s.id = ct.supplier_id
                    WHERE ct.cruise_id = ?
                    ORDER BY ct.team_role
                    """, cruiseId);
            for (var tm : liveTeams) {
                UUID ctId = uuid(tm, "cruise_team_id");
                String roleName = string(tm, "team_role");
                if (!"ACTIVE".equals(string(tm, "supplier_status"))) {
                    teamBlockers++;
                    blockers.add(new ReadinessBlocker(ctId, "TEAM_SUPPLIER_INACTIVE",
                            "Supplier for rental team " + roleName + " is not ACTIVE"));
                }
                if (!"ACTIVE".equals(string(tm, "contract_status"))) {
                    teamBlockers++;
                    blockers.add(new ReadinessBlocker(ctId, "TEAM_CONTRACT_NOT_ACTIVE",
                            "Contract for rental team " + roleName + " is not ACTIVE (" + string(tm, "contract_status") + ")"));
                }
                if (!"APPROVED".equals(string(tm, "team_status"))) {
                    teamBlockers++;
                    blockers.add(new ReadinessBlocker(ctId, "TEAM_NOT_APPROVED",
                            "Crew package for " + roleName + " is no longer APPROVED (" + string(tm, "team_status") + ")"));
                }
                LocalDate kFrom = ((Date) tm.get("valid_from")).toLocalDate();
                LocalDate kTo = ((Date) tm.get("valid_to")).toLocalDate();
                long dayRate = ((Number) tm.get("day_rate_vnd")).longValue();
                if (dayRate <= 0 || kFrom.isAfter(depDate) || kTo.isBefore(retDate)) {
                    teamBlockers++;
                    blockers.add(new ReadinessBlocker(ctId, "TEAM_CONTRACT_EXPIRED",
                            "Rental team " + roleName + " contract does not cover voyage dates"));
                }
            }
        }
        checks.add(new ReadinessGroupCheck("RENTAL_TEAMS", teamBlockers == 0 ? "PASS" : "BLOCKER", teamBlockers, 0, 0));

        // 8. PACKAGE_CAPACITY (real check: active package exists + feasible against lowest cabin min_occupancy)
        var pkgs = loadPackages(cruiseId).stream().filter(p -> "ACTIVE".equals(p.status())).toList();
        int pkgBlockers = pkgs.isEmpty() ? 1 : 0;
        if (pkgs.isEmpty()) {
            blockers.add(new ReadinessBlocker(cruiseId, "SERVICE_PACKAGE_REQUIRED", "At least one commercial service package is required"));
        } else {
            Integer minCabinOcc = store.jdbc.queryForObject("""
                    SELECT min(min_occupancy) FROM casms_core.cruise_cabin
                    WHERE cruise_id = ? AND status = 'ACTIVE'
                    """, Integer.class, cruiseId);
            if (minCabinOcc != null && minCabinOcc > 0) {
                Map<UUID, Integer> offEffectiveCap = new LinkedHashMap<>();
                for (var coRow : store.jdbc.queryForList("""
                        SELECT co.id, co.coverage_mode, co.offering_capacity_limit,
                               (SELECT coalesce(sum(ow.capacity), 0) FROM casms_core.offering_window ow
                                WHERE ow.cruise_offering_id = co.id) AS win_cap_sum
                        FROM casms_core.cruise_offering co
                        WHERE co.cruise_id = ?
                        """, cruiseId)) {
                    UUID coId = uuid(coRow, "id");
                    if ("SCHEDULED_WINDOWS".equals(string(coRow, "coverage_mode"))) {
                        offEffectiveCap.put(coId, ((Number) coRow.get("win_cap_sum")).intValue());
                    } else if (coRow.get("offering_capacity_limit") != null) {
                        offEffectiveCap.put(coId, ((Number) coRow.get("offering_capacity_limit")).intValue());
                    }
                }
                boolean anyFeasiblePkg = false;
                for (var p : pkgs) {
                    boolean pkgOk = true;
                    for (UUID coId : p.cruiseOfferingIds()) {
                        Integer effCap = offEffectiveCap.get(coId);
                        if (effCap != null && effCap < minCabinOcc) {
                            pkgOk = false;
                            break;
                        }
                    }
                    if (pkgOk) {
                        anyFeasiblePkg = true;
                        break;
                    }
                }
                if (!anyFeasiblePkg) {
                    pkgBlockers++;
                    blockers.add(new ReadinessBlocker(cruiseId, "PACKAGE_CAPACITY_INSUFFICIENT",
                            "No active service package can accommodate minimum cabin occupancy (" + minCabinOcc + ")"));
                }
            }
        }
        checks.add(new ReadinessGroupCheck("PACKAGE_CAPACITY", pkgBlockers == 0 ? "PASS" : "BLOCKER", pkgBlockers, 0, 0));

        // 9. COST_COMPLETENESS (real check: crew + hk rental lines + fuel warning if missing)
        var costs = loadCosts(cruiseId);
        boolean hasCrewCost = costs.stream().anyMatch(c -> c.costType() == CostType.SHIP_CREW_RENTAL);
        boolean hasHkCost = costs.stream().anyMatch(c -> c.costType() == CostType.HOUSEKEEPING_RENTAL);
        boolean hasFuelCost = costs.stream().anyMatch(c -> c.costType() == CostType.FUEL);
        int costWarnings = (!hasCrewCost || !hasHkCost ? 1 : 0) + (!hasFuelCost ? 1 : 0);
        checks.add(new ReadinessGroupCheck("COST_COMPLETENESS", costWarnings == 0 ? "PASS" : "WARNING", 0, costWarnings, 0));

        // 10. REGULATIONS (real check: all ACTIVE COMMON regulations attached)
        long missingCommonRegs = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.regulation r
                WHERE r.status = 'ACTIVE' AND r.scope_kind = 'COMMON'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.cruise_regulation cr
                      WHERE cr.cruise_id = ? AND cr.regulation_id = r.id
                  )
                """, Long.class, cruiseId);
        checks.add(new ReadinessGroupCheck("REGULATIONS", missingCommonRegs == 0 ? "PASS" : "WARNING", 0, missingCommonRegs > 0 ? 1 : 0, 0));

        // 11. WEATHER_REFERENCE (SC01-D: scoped to CURRENT schedule revision; never auto-blocks draft or sale!)
        long currentCruiseRev = count(cruise, "revision");
        long availWeather = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.weather_reference
                WHERE cruise_id = ? AND availability_status = 'AVAILABLE'
                  AND (cruise_schedule_revision IS NULL OR cruise_schedule_revision = ?)
                """, Long.class, cruiseId, currentCruiseRev);
        long pendingReReview = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.weather_review WHERE cruise_id = ? AND review_status = 'NEEDS_RE_REVIEW'",
                Long.class, cruiseId);
        long unreviewedActiveAlerts = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.weather_alert
                WHERE cruise_id = ? AND cruise_schedule_revision = ?
                  AND alert_status IN ('OPEN', 'ACKNOWLEDGED', 'REVIEW_REQUIRED')
                  AND (reviewed_alert_revision IS NULL OR reviewed_alert_revision < alert_revision)
                """, Long.class, cruiseId, currentCruiseRev);
        String weatherGroupStatus = (pendingReReview > 0 || unreviewedActiveAlerts > 0)
                ? "WARNING" : (availWeather > 0 ? "PASS" : "UNKNOWN");
        if (pendingReReview > 0) {
            issues.add(new ItineraryFeasibilityEngine.FeasibilityIssue("WEATHER_REVIEW_STALE",
                    ItineraryFeasibilityEngine.IssueSeverity.WARNING, "DEPARTURE", "CRUISE", cruiseId,
                    "weatherReview", pendingReReview, 0, "COUNT", pendingReReview, List.of(cruiseId),
                    "Lịch trình đã thay đổi, cần rà soát lại đánh giá thời tiết trước đó."));
        } else if (unreviewedActiveAlerts > 0) {
            issues.add(new ItineraryFeasibilityEngine.FeasibilityIssue("WEATHER_ALERTS_UNREVIEWED",
                    ItineraryFeasibilityEngine.IssueSeverity.WARNING, "DEPARTURE", "CRUISE", cruiseId,
                    "weatherAlert", unreviewedActiveAlerts, 0, "COUNT", unreviewedActiveAlerts, List.of(cruiseId),
                    "Có " + unreviewedActiveAlerts + " cảnh báo thời tiết hiện hành chưa được OPS rà soát (advisory, không tự khẳng định an toàn)."));
        } else if (availWeather == 0) {
            issues.add(new ItineraryFeasibilityEngine.FeasibilityIssue("WEATHER_DATA_UNAVAILABLE",
                    ItineraryFeasibilityEngine.IssueSeverity.UNKNOWN, "DEPARTURE", "CRUISE", cruiseId,
                    "weatherReference", 0, 1, "COUNT", null, List.of(cruiseId),
                    "Chưa có dữ liệu dự báo thời tiết khả dụng cho phiên bản lịch trình hiện tại (không tự chặn mở bán)."));
        }
        checks.add(new ReadinessGroupCheck("WEATHER_REFERENCE", weatherGroupStatus, 0,
                (pendingReReview > 0 || unreviewedActiveAlerts > 0) ? 1 : 0, availWeather == 0 ? 1 : 0));

        // 12. DEPARTURE_INSPECTION (missing scaffold is an integrity blocker evaluated before planning/approval flags)
        Optional<ShipInspectionView> inspOpt = findInspection(cruiseId);
        boolean departureReady;
        if (inspOpt.isEmpty()) {
            departureReady = false;
            blockers.add(new ReadinessBlocker(cruiseId, "SHIP_INSPECTION_MISSING",
                    "Cruise is missing its mandatory T-3 ship inspection scaffold"));
            checks.add(new ReadinessGroupCheck("DEPARTURE_INSPECTION", "BLOCKER", 1, 0, 0));
        } else {
            departureReady = inspOpt.get().departureReady();
            checks.add(new ReadinessGroupCheck("DEPARTURE_INSPECTION", departureReady ? "PASS" : "WARNING", 0, departureReady ? 0 : 1, 0));
        }

        boolean isTerminalClosed = status == CruiseStatus.CANCELLED || status == CruiseStatus.COMPLETED;
        boolean planningReady = !isTerminalClosed && blockers.isEmpty();
        boolean approvalReady = planningReady;

        SaleState saleState;
        if (status != CruiseStatus.APPROVED) {
            saleState = status == CruiseStatus.CANCELLED ? SaleState.CLOSED : SaleState.NOT_YET_OPEN;
        } else if (saleControl == SaleControl.SUSPENDED) {
            saleState = SaleState.SUSPENDED;
        } else if (saleControl == SaleControl.CLOSED || now.isAfter(saleClose)) {
            saleState = SaleState.CLOSED;
        } else if (saleControl == SaleControl.NOT_OPEN || now.isBefore(saleOpen)) {
            saleState = SaleState.NOT_YET_OPEN;
        } else {
            saleState = SaleState.OPEN;
        }

        boolean publicDisplayEligible = status == CruiseStatus.APPROVED && approvalReady
                && (saleState == SaleState.OPEN || saleState == SaleState.NOT_YET_OPEN);
        boolean sellable = status == CruiseStatus.APPROVED && approvalReady && saleState == SaleState.OPEN;

        // 13. PAYMENT_READINESS (HITX-08: real booking feasibility — remaining passenger cap + feasible cabin + feasible package!)
        boolean payInfra = bookingService.isPaymentInfrastructureReady();
        boolean hasFeasibleBookingOption = false;
        if (sellable && payInfra) {
            Timestamp evalNowTs = Timestamp.from(clock.now());
            int activePax = store.jdbc.queryForObject("""
                    SELECT coalesce(sum(passenger_count), 0) FROM casms_core.booking
                    WHERE cruise_id = ? AND booking_status IN ('PENDING_PAYMENT','CONFIRMED')
                      AND NOT (booking_status = 'PENDING_PAYMENT' AND hold_expires_at <= ?)
                    """, Integer.class, cruiseId, evalNowTs);
            int remainingPaxCap = cruiseMax - activePax;
            Integer minAvailCabinOcc = store.jdbc.queryForObject("""
                    SELECT min(cc.min_occupancy) FROM casms_core.cruise_cabin cc
                    WHERE cc.cruise_id = ?
                      AND NOT EXISTS (
                          SELECT 1 FROM casms_core.booking_room br
                          JOIN casms_core.booking b ON b.id = br.booking_id
                          WHERE br.cruise_cabin_id = cc.id
                            AND br.allocation_status IN ('HELD','CONFIRMED')
                            AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                      )
                    """, Integer.class, cruiseId, evalNowTs);
            if (minAvailCabinOcc != null && remainingPaxCap >= minAvailCabinOcc) {
                // Verify at least 1 active service package has remaining shared-offering capacity >= minAvailCabinOcc
                for (var p : pkgs) {
                    boolean pkgFeasible = true;
                    for (UUID coId : p.cruiseOfferingIds()) {
                        var capRow = store.jdbc.queryForList("""
                                SELECT co.offering_capacity_limit,
                                       coalesce((
                                           SELECT sum(b.passenger_count)
                                           FROM casms_core.booking b
                                           JOIN casms_core.service_package_offering spo ON spo.package_id = b.service_package_id
                                           WHERE b.cruise_id = ? AND b.booking_status IN ('PENDING_PAYMENT','CONFIRMED')
                                             AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                                             AND spo.cruise_offering_id = co.id
                                       ), 0) AS used_pax
                                FROM casms_core.cruise_offering co WHERE co.id = ?
                                """, cruiseId, evalNowTs, coId);
                        if (!capRow.isEmpty() && capRow.get(0).get("offering_capacity_limit") != null) {
                            int lim = ((Number) capRow.get(0).get("offering_capacity_limit")).intValue();
                            int used = ((Number) capRow.get(0).get("used_pax")).intValue();
                            if (lim - used < minAvailCabinOcc) {
                                pkgFeasible = false;
                                break;
                            }
                        }
                    }
                    if (pkgFeasible) {
                        hasFeasibleBookingOption = true;
                        break;
                    }
                }
            }
        }
        boolean transactionReady = sellable && payInfra && hasFeasibleBookingOption;
        checks.add(new ReadinessGroupCheck("PAYMENT_READINESS", payInfra ? "PASS" : "WARNING", 0, payInfra ? 0 : 1, 0));

        return new CruiseReadiness(planningReady, approvalReady, sellable, publicDisplayEligible,
                transactionReady, departureReady, saleState,
                List.copyOf(blockers), List.copyOf(checks), List.copyOf(issues));
    }

    private CruiseDetail detail(UUID cruiseId) {
        var r = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        var ship = fleet.ship(uuid(r, "ship_id"));
        var cabinTypes = loadCabinTypeSummaries(cruiseId);
        int totalCabinCap = cabinTypes.stream().mapToInt(ct -> ct.totalInventory() * ct.maxOccupancy()).sum();
        int effectiveMax = Math.min(integer(r, "max_passengers"), Math.min(integer(ship, "operating_capacity"), totalCabinCap));
        var rd = evaluateReadiness(r);
        var reviews = loadReviewHistory(cruiseId);
        CruiseReviewEventView latestReview = reviews.isEmpty() ? null : reviews.getFirst();
        return new CruiseDetail(
                cruiseId, string(r, "code"), string(r, "title"),
                uuid(r, "ship_id"), uuid(r, "model_version_id"), uuid(r, "template_id"),
                uuid(r, "template_version_id"),
                instant(r, "departure_at"), instant(r, "return_at"),
                instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                string(r, "scope_country"), integer(r, "max_passengers"), effectiveMax,
                CruiseStatus.valueOf(string(r, "status")),
                SaleControl.valueOf(string(r, "sale_control")),
                rd.saleState(), rd.publicDisplayEligible(), rd.sellable(), rd.transactionReady(),
                rd.departureReady(), count(r, "revision"),
                uuid(r, "created_by"), uuid(r, "submitted_by"), uuid(r, "approved_by"), instant(r, "approved_at"),
                latestReview,
                cabinTypes, loadPorts(cruiseId), loadTeams(cruiseId), loadPackages(cruiseId), rd.blockers());
    }

    private ShipReplacementPreview computeShipReplacementPreview(UUID cruiseId, UUID candidateShipId) {
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID prevShipId = uuid(cruise, "ship_id");
        var prevShip = fleet.ship(prevShipId);
        var candShip = fleet.ship(candidateShipId);
        UUID candMvId = uuid(candShip, "model_version_id");
        int candShipCap = integer(candShip, "operating_capacity");
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");

        List<String> blockers = new ArrayList<>();
        List<String> actions = new ArrayList<>();
        boolean shipAvail = true;
        if (!"ACTIVE".equals(string(candShip, "status"))) {
            shipAvail = false;
            blockers.add("CANDIDATE_SHIP_NOT_ACTIVE");
        }
        boolean overlaps = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.cruise c
                    WHERE c.ship_id = ? AND c.id <> ?
                      AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                      AND c.departure_at < ? AND c.return_at > ?
                )
                """, Boolean.class, candidateShipId, cruiseId, Timestamp.from(ret), Timestamp.from(dep)));
        if (overlaps) {
            shipAvail = false;
            blockers.add("CANDIDATE_SHIP_SCHEDULE_CONFLICT");
        }
        boolean maintOverlap = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.fleet_maintenance_block m
                    WHERE m.ship_id = ? AND m.scope_type = 'SHIP' AND m.status = 'SCHEDULED'
                      AND m.starts_at < ? AND m.ends_at > ?
                )
                """, Boolean.class, candidateShipId, Timestamp.from(ret), Timestamp.from(dep)));
        if (maintOverlap) {
            shipAvail = false;
            blockers.add("CANDIDATE_SHIP_MAINTENANCE_CONFLICT");
        }

        var candCabinRows = store.jdbc.queryForList("""
                SELECT sc.cabin_type_id, ct.max_occupancy
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.fleet_maintenance_block m
                      WHERE m.ship_cabin_id = sc.id AND m.scope_type = 'CABIN' AND m.status = 'SCHEDULED'
                        AND m.starts_at < ? AND m.ends_at > ?
                  )
                """, candidateShipId, candMvId, Timestamp.from(ret), Timestamp.from(dep));
        int availCabins = candCabinRows.size();
        int usableCap = candCabinRows.stream().mapToInt(r -> integer(r, "max_occupancy")).sum();
        int capUpper = Math.min(candShipCap, usableCap);
        Set<UUID> candCabinTypes = new LinkedHashSet<>();
        candCabinRows.forEach(r -> candCabinTypes.add(uuid(r, "cabin_type_id")));
        if (availCabins == 0) {
            blockers.add("CANDIDATE_SHIP_NO_AVAILABLE_CABINS");
        }
        if (integer(cruise, "max_passengers") > capUpper) {
            blockers.add("MAX_PASSENGERS_EXCEEDS_CANDIDATE_CAPACITY");
            actions.add("REDUCE_MAX_PASSENGERS: Reduce cruise maxPassengers to <= " + capUpper);
        }

        // Affected cabin prices whose cabin_type_id is not on candidate ship
        List<UUID> affectedCabinTypes = store.jdbc.queryForList(
                        "SELECT cabin_type_id FROM casms_core.cruise_cabin_price WHERE cruise_id = ?", UUID.class, cruiseId)
                .stream().filter(ctId -> !candCabinTypes.contains(ctId)).toList();
        if (!affectedCabinTypes.isEmpty()) {
            actions.add("Reconfigure cabin prices for candidate ship cabin types");
        }

        // Invalidated onboard offerings & their windows (tied to previous ship's areas/placements)
        List<UUID> invalidatedOfferings = prevShipId.equals(candidateShipId) ? List.of() : store.jdbc.queryForList("""
                SELECT co.id FROM casms_core.cruise_offering co
                JOIN casms_core.offering_placement op ON op.id = co.placement_id
                WHERE co.cruise_id = ? AND op.ship_id IS NOT NULL AND op.ship_id <> ?
                ORDER BY co.id
                """, UUID.class, cruiseId, candidateShipId);
        List<UUID> invalidatedWindows = invalidatedOfferings.isEmpty() ? List.of() : store.jdbc.queryForList("""
                SELECT ow.id FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering_placement op ON op.id = co.placement_id
                WHERE ow.cruise_id = ? AND op.ship_id IS NOT NULL AND op.ship_id <> ?
                ORDER BY ow.id
                """, UUID.class, cruiseId, candidateShipId);
        if (!invalidatedOfferings.isEmpty()) {
            actions.add("Confirm resource invalidation (confirmInvalidateResources=true) and reassign onboard placements on candidate ship");
        }

        // Route leg applicability & max-speed feasibility against candidate ship & model version (BE-PLAN-06)
        Set<UUID> incompatibleLegSet = new LinkedHashSet<>();
        for (var lg : store.jdbc.queryForList("""
                SELECT cl.id, r.ship_id, r.ship_model_version_id
                FROM casms_core.cruise_leg cl
                LEFT JOIN casms_core.route_leg_version r ON r.id = cl.route_leg_version_id
                WHERE cl.cruise_id = ?
                """, cruiseId)) {
            UUID rShip = uuid(lg, "ship_id");
            UUID rMv = uuid(lg, "ship_model_version_id");
            if ((rShip != null && !rShip.equals(candidateShipId))
                    || (rMv != null && !rMv.equals(candMvId))) {
                incompatibleLegSet.add(uuid(lg, "id"));
            }
        }
        for (var legIssue : itineraryService.evaluateExistingLegsForShip(cruiseId, candidateShipId, candMvId)) {
            if (legIssue.severity() == ItineraryFeasibilityEngine.IssueSeverity.BLOCKER
                    && List.of("LEG_MAX_SPEED_EXCEEDED", "SHIP_MAX_SPEED_UNVERIFIED", "ROUTE_NOT_APPLICABLE")
                            .contains(legIssue.code())) {
                if (legIssue.entityId() != null) {
                    incompatibleLegSet.add(legIssue.entityId());
                }
                if (!blockers.contains(legIssue.code())) {
                    blockers.add(legIssue.code());
                }
            }
        }
        List<UUID> incompatibleLegs = List.copyOf(incompatibleLegSet);
        if (!incompatibleLegs.isEmpty()) {
            if (!blockers.contains("ROUTE_LEG_INCOMPATIBLE_WITH_CANDIDATE_SHIP")) {
                blockers.add("ROUTE_LEG_INCOMPATIBLE_WITH_CANDIDATE_SHIP");
            }
            actions.add("UPDATE_ITINERARY_LEGS: Re-verify route legs and schedule for the candidate ship");
        }

        return new ShipReplacementPreview(
                cruiseId, prevShipId, string(prevShip, "code"),
                candidateShipId, string(candShip, "code"), candMvId,
                shipAvail, availCabins, usableCap, capUpper,
                invalidatedOfferings, invalidatedWindows, affectedCabinTypes, incompatibleLegs,
                List.copyOf(blockers), List.copyOf(actions));
    }

    private void recordCruiseRevision(UUID cruiseId) {
        Long rev = store.jdbc.queryForObject("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
        if (rev != null) {
            CruiseRevisionResponseAdvice.recordCommittedRevision(rev);
        }
    }

    private Map<String, Object> lockEditableCruise(UUID cruiseId) {
        var cruise = lockCruiseAndShip(cruiseId);
        if (!"DRAFT".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        // CLEAN05-00 (F01): Mandatory optimistic concurrency precondition via If-Match on all DRAFT sub-resource mutations!
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sra) {
            String ifMatch = sra.getRequest().getHeader("If-Match");
            if (ifMatch == null || ifMatch.isBlank()) {
                throw error(PRECONDITION_REQUIRED);
            }
            String cleaned = ifMatch.trim();
            if (cleaned.startsWith("W/") || cleaned.startsWith("w/")) {
                cleaned = cleaned.substring(2).trim();
            }
            cleaned = cleaned.replace("\"", "").trim();
            long expectedRev;
            try {
                expectedRev = Long.parseLong(cleaned);
            } catch (NumberFormatException ex) {
                throw error(BAD_REQUEST);
            }
            if (count(cruise, "revision") != expectedRev) {
                throw error(CONFLICT);
            }
        }
        return cruise;
    }

    private Map<String, Object> lockCruiseAndShip(UUID cruiseId) {
        var row = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(row, "ship_id");
        // BE-07: Unified lock ordering: ship schedule advisory lock -> cruise row lock
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "casms-cruise-ship-schedule:" + shipId);
        return store.one("SELECT * FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
    }

    private void authorizeCruiseRead(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        var cruise = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(cruise, "ship_id"));
        } else if (actor.role() == CRUISE_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                        WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = ? AND active = true)
                    """, Boolean.class, cruiseId, actor.id(), actor.role().name()));
            if (!assigned) throw error(FORBIDDEN);
        }
    }

    private void authorizeCruisePlanningWrite(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, CRUISE_MANAGER);
        boolean owner = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                    WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = 'CRUISE_MANAGER' AND active = true)
                """, Boolean.class, cruiseId, actor.id()));
        if (!owner) throw error(FORBIDDEN);
    }

    private void authorizeCruiseCommercialWrite(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER);
        boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                    WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = ? AND active = true)
                """, Boolean.class, cruiseId, actor.id(), actor.role().name()));
        if (!assigned) throw error(FORBIDDEN);
    }

    private List<CruiseCabinTypeSummary> loadCabinTypeSummaries(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT ct.id AS cabin_type_id, ct.code, ct.name, ct.min_occupancy, ct.max_occupancy,
                       count(cc.id)::int AS total_inventory,
                       cp.room_price_vnd,
                       coalesce(cp.frozen, false) AS frozen
                FROM casms_core.cruise_cabin cc
                JOIN casms_core.cabin_type ct ON ct.id = cc.cabin_type_id
                LEFT JOIN casms_core.cruise_cabin_price cp ON cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = ct.id
                WHERE cc.cruise_id = ?
                GROUP BY ct.id, ct.code, ct.name, ct.min_occupancy, ct.max_occupancy, cp.room_price_vnd, cp.frozen
                ORDER BY ct.code
                """, cruiseId).stream().map(r -> {
            Long price = r.get("room_price_vnd") == null ? null : ((Number) r.get("room_price_vnd")).longValue();
            return new CruiseCabinTypeSummary(
                    uuid(r, "cabin_type_id"), string(r, "code"), string(r, "name"),
                    integer(r, "min_occupancy"), integer(r, "max_occupancy"),
                    integer(r, "total_inventory"), price, price != null && price > 0,
                    Boolean.TRUE.equals(r.get("frozen")));
        }).toList();
    }

    private List<CruisePortView> loadPorts(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT cp.*, p.code AS port_code
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq
                """, cruiseId).stream().map(r -> new CruisePortView(
                uuid(r, "id"), integer(r, "seq"), uuid(r, "port_id"), string(r, "port_code"),
                string(r, "country_code"), instant(r, "arrival_at"), instant(r, "departure_at"),
                ((Number) r.get("ship_port_fee_vnd")).longValue())).toList();
    }

    private List<CruiseTeamView> loadTeams(UUID cruiseId) {
        return store.jdbc.queryForList("SELECT * FROM casms_core.cruise_team WHERE cruise_id = ? ORDER BY team_role", cruiseId)
                .stream().map(r -> new CruiseTeamView(
                        uuid(r, "id"), TeamRole.valueOf(string(r, "team_role")),
                        uuid(r, "supplier_id"), uuid(r, "supplier_team_id"), uuid(r, "contract_id"),
                        integer(r, "headcount_info"), integer(r, "billable_days"),
                        ((Number) r.get("day_rate_vnd")).longValue(),
                        ((Number) r.get("total_cost_vnd")).longValue(),
                        ((Date) r.get("valid_from")).toLocalDate(),
                        ((Date) r.get("valid_to")).toLocalDate(),
                        Boolean.TRUE.equals(r.get("frozen")))).toList();
    }

    private List<CruiseOfferingView> loadOfferings(UUID cruiseId) {
        return store.jdbc.queryForList("SELECT * FROM casms_core.cruise_offering WHERE cruise_id = ? ORDER BY created_at, id", cruiseId)
                .stream().map(r -> new CruiseOfferingView(
                        uuid(r, "id"), uuid(r, "offering_id"), uuid(r, "placement_id"), string(r, "source_kind"),
                        uuid(r, "supplier_id"), uuid(r, "contract_id"), uuid(r, "rate_id"), uuid(r, "menu_id"),
                        string(r, "offering_name"), ((Number) r.get("price_per_passenger_vnd")).longValue(),
                        (BigDecimal) r.get("commission_rate"),
                        CoverageMode.valueOf(string(r, "coverage_mode")),
                        Boolean.TRUE.equals(r.get("frozen")))).toList();
    }

    private List<CruiseReviewEventView> loadReviewHistory(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.cruise_review_event
                WHERE cruise_id = ? ORDER BY created_at DESC, id DESC
                """, cruiseId).stream().map(r -> new CruiseReviewEventView(
                uuid(r, "id"), uuid(r, "cruise_id"), string(r, "decision"), uuid(r, "actor_user_id"),
                count(r, "reviewed_revision"), string(r, "reason"), instant(r, "created_at"))).toList();
    }

    private List<ServicePackageView> loadPackages(UUID cruiseId) {
        var rows = store.jdbc.queryForList("SELECT * FROM casms_core.service_package WHERE cruise_id = ? ORDER BY code", cruiseId);
        List<ServicePackageView> out = new ArrayList<>();
        for (var r : rows) {
            UUID pkgId = uuid(r, "id");
            List<UUID> offeringIds = store.jdbc.queryForList(
                    "SELECT cruise_offering_id FROM casms_core.service_package_offering WHERE package_id = ? ORDER BY cruise_offering_id",
                    UUID.class, pkgId);
            out.add(new ServicePackageView(
                    pkgId, string(r, "code"), string(r, "name"),
                    ((Number) r.get("unit_price_vnd")).longValue(),
                    ((Number) r.get("commission_unit_vnd")).longValue(),
                    ((Number) r.get("supplier_payable_unit_vnd")).longValue(),
                    string(r, "status"), Boolean.TRUE.equals(r.get("frozen")),
                    count(r, "revision"), offeringIds));
        }
        return out;
    }

    private List<CruiseCostView> loadCosts(UUID cruiseId) {
        return store.jdbc.queryForList("SELECT * FROM casms_core.cruise_cost WHERE cruise_id = ? ORDER BY cost_group, cost_type, created_at", cruiseId)
                .stream().map(r -> new CruiseCostView(
                        uuid(r, "id"), CostGroup.valueOf(string(r, "cost_group")),
                        CostType.valueOf(string(r, "cost_type")), string(r, "description"),
                        ((Number) r.get("estimated_vnd")).longValue(),
                        r.get("actual_vnd") == null ? null : ((Number) r.get("actual_vnd")).longValue(),
                        string(r, "derived_source"),
                        string(r, "verification_status"),
                        r.get("revision") == null ? null : ((Number) r.get("revision")).longValue(),
                        string(r, "return_reason"),
                        instant(r, "returned_at"),
                        string(r, "evidence_ref"),
                        instant(r, "verified_at"))).toList();
    }

    private ShipInspectionView requireInspection(UUID cruiseId) {
        store.one("SELECT id FROM casms_core.cruise WHERE id = ?", cruiseId);
        return findInspection(cruiseId).orElseThrow(() -> error(CONFLICT));
    }

    private Optional<ShipInspectionView> findInspection(UUID cruiseId) {
        var rows = store.jdbc.queryForList("SELECT * FROM casms_core.ship_inspection WHERE cruise_id = ?", cruiseId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        var row = rows.getFirst();
        var cruise = store.one("SELECT departure_at FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID inspId = uuid(row, "id");
        UUID tplId = uuid(row, "checklist_template_id");
        String t3Policy = string(row, "t3_policy");
        Instant depAt = instant(cruise, "departure_at");
        Instant now = clock.now();

        var items = store.jdbc.queryForList(
                "SELECT * FROM casms_core.ship_inspection_item WHERE inspection_id = ? ORDER BY item_code", inspId)
                .stream().map(i -> new InspectionItemView(
                        uuid(i, "id"), string(i, "item_code"), string(i, "label"),
                        Boolean.TRUE.equals(i.get("mandatory")), Boolean.TRUE.equals(i.get("passed")),
                        string(i, "evidence_note"), uuid(i, "checked_by"),
                        i.get("checked_at") == null ? null : instant(i, "checked_at")))
                .toList();
        boolean ready = "READY".equals(string(row, "status"));
        boolean anyFailed = items.stream().anyMatch(i -> i.mandatory() && i.checkedAt() != null && !i.passed());
        boolean anyChecked = items.stream().anyMatch(i -> i.checkedAt() != null);

        // Compute T-3 due boundary per configured policy (HOURS_72 vs CALENDAR_DAYS_3_VN)
        Instant dueAt = "CALENDAR_DAYS_3_VN".equals(t3Policy)
                ? depAt.atZone(VN_ZONE).toLocalDate().minusDays(3).atStartOfDay(VN_ZONE).toInstant()
                : depAt.minus(72, ChronoUnit.HOURS);

        String dueStatus;
        if (ready) {
            dueStatus = "READY";
        } else if (anyFailed) {
            dueStatus = "FAILED";
        } else if (now.isAfter(depAt)) {
            dueStatus = "OVERDUE";
        } else if (!now.isBefore(dueAt)) {
            dueStatus = anyChecked ? "IN_PROGRESS" : "DUE";
        } else {
            dueStatus = anyChecked ? "IN_PROGRESS" : "NOT_DUE";
        }
        return Optional.of(new ShipInspectionView(inspId, cruiseId, uuid(row, "ship_id"), string(row, "status"),
                ready, tplId, t3Policy, dueStatus, items));
    }

    private CabinType cabinType(Map<String, Object> r) {
        return new CabinType(uuid(r, "id"), string(r, "code"), string(r, "name"),
                integer(r, "min_occupancy"), integer(r, "max_occupancy"), string(r, "status"), count(r, "revision"));
    }

    private ShipCabin shipCabin(Map<String, Object> r, List<UUID> affectedDraftCruiseIds) {
        return new ShipCabin(uuid(r, "id"), uuid(r, "ship_id"), uuid(r, "model_version_id"),
                string(r, "deck_code"), uuid(r, "cabin_type_id"), string(r, "cabin_type_code"),
                string(r, "code"), string(r, "model_cabin_code"), integer(r, "min_occupancy"), integer(r, "max_occupancy"),
                string(r, "status"), count(r, "revision"), affectedDraftCruiseIds == null ? List.of() : affectedDraftCruiseIds);
    }

    private Regulation regulation(Map<String, Object> r) {
        return new Regulation(uuid(r, "id"), string(r, "code"), integer(r, "version"),
                ScopeKind.valueOf(string(r, "scope_kind")), string(r, "title"), string(r, "body"), string(r, "status"));
    }

    private Template template(Map<String, Object> r) {
        try {
            JsonNode itin = json.readTree(string(r, "itinerary_snapshot"));
            List<UUID> regIds = json.readValue(string(r, "standard_regulation_ids"), new TypeReference<>() {});
            return new Template(uuid(r, "id"), string(r, "code"), string(r, "name"),
                    integer(r, "duration_days"), itin, regIds, string(r, "status"), count(r, "revision"));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid template JSON", ex);
        }
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize JSON", ex);
        }
    }
}
