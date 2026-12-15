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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

    CruisePlanningService(CatalogStore store, FleetAccess fleet, ObjectMapper json,
                          BookingClock clock, BookingPaymentService bookingService) {
        this.store = store;
        this.fleet = fleet;
        this.json = json;
        this.clock = clock;
        this.bookingService = bookingService;
    }

    // --- 1. Cabin Types & Physical Ship Cabins ---

    @Transactional(readOnly = true)
    List<CabinType> listCabinTypes(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        return store.jdbc.queryForList("SELECT * FROM casms_core.cabin_type ORDER BY code")
                .stream().map(this::cabinType).toList();
    }

    @Transactional
    CabinType createCabinType(CorePrincipal actor, CabinTypeCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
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

    @Transactional(readOnly = true)
    List<ShipCabin> listShipCabins(CorePrincipal actor, UUID shipId) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        fleet.authorizeShip(actor, shipId);
        fleet.ship(shipId);
        return store.jdbc.queryForList("""
                SELECT sc.*, ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ?
                ORDER BY sc.deck_code, sc.code
                """, shipId).stream().map(this::shipCabin).toList();
    }

    @Transactional
    ShipCabin createShipCabin(CorePrincipal actor, UUID shipId, ShipCabinCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var ship = fleet.ship(shipId);
        if ("DECOMMISSIONED".equals(string(ship, "status"))) throw error(CONFLICT);
        UUID modelVersionId = uuid(ship, "model_version_id");
        UUID cabinTypeId = required(body.cabinTypeId());
        var ct = store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", cabinTypeId);
        store.state(ct, "ACTIVE");
        String deckCode = code(body.deckCode());
        String cabinCode = code(body.code());
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.ship_cabin(id, ship_id, model_version_id, deck_code, cabin_type_id, code,
                    created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, shipId, modelVersionId, deckCode, cabinTypeId, cabinCode, actor.id(), actor.id());
        return shipCabin(store.one("""
                SELECT sc.*, ct.code AS cabin_type_code, ct.min_occupancy, ct.max_occupancy
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.id = ?
                """, id));
    }

    // --- 2. Regulations & Cruise Templates ---

    @Transactional(readOnly = true)
    List<Regulation> listRegulations(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        return store.jdbc.queryForList("SELECT * FROM casms_core.regulation ORDER BY code, version DESC")
                .stream().map(this::regulation).toList();
    }

    @Transactional
    Regulation createRegulation(CorePrincipal actor, RegulationCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        String regCode = code(body.code());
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
    List<Template> listTemplates(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER);
        return store.jdbc.queryForList("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template ORDER BY code
                """).stream().map(this::template).toList();
    }

    @Transactional
    Template createTemplate(CorePrincipal actor, TemplateCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        int days = positive(body.durationDays());
        if (days > 30) throw error(BAD_REQUEST);
        List<UUID> regIds = body.standardRegulationIds() == null ? List.of() : body.standardRegulationIds();
        String itinJson = body.itinerarySnapshot() == null ? "[]" : encode(body.itinerarySnapshot());
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_template(id, code, name, duration_days, itinerary_snapshot,
                    standard_regulation_ids, created_by, updated_by)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?)
                """, id, code(body.code()), text(body.name(), 200), days, itinJson, encode(regIds),
                actor.id(), actor.id());
        return template(store.one("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template WHERE id = ?
                """, id));
    }

    // --- 3. Cruise Creation, Inventory Snapshot & Multi-Cabin-Type Pricing ---

    @Transactional(readOnly = true)
    List<CruiseDetail> listCruises(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        List<Map<String, Object>> rows;
        if (actor.role() == SHIP_MANAGER) {
            rows = store.jdbc.queryForList("""
                    SELECT c.* FROM casms_core.cruise c
                    WHERE casms_core.manages_ship(?, c.ship_id)
                    ORDER BY c.departure_at DESC, c.code
                    """, actor.id());
        } else {
            rows = store.jdbc.queryForList("SELECT * FROM casms_core.cruise ORDER BY departure_at DESC, code");
        }
        return rows.stream().map(r -> detail(uuid(r, "id"))).toList();
    }

    @Transactional(readOnly = true)
    CruiseDetail getCruise(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail createCruise(CorePrincipal actor, CruiseCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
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

        String templateSnap = null;
        if (body.templateId() != null) {
            var tpl = store.one("""
                    SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                           standard_regulation_ids::text AS standard_regulation_ids, status
                    FROM casms_core.cruise_template WHERE id = ?
                    """, body.templateId());
            store.state(tpl, "ACTIVE");
            templateSnap = encode(tpl);
        }

        UUID cruiseId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise(id, code, title, ship_id, model_version_id, template_id, template_snapshot,
                    departure_at, return_at, sale_open_at, sale_close_at, scope_country, max_passengers,
                    created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                """, cruiseId, code(body.code()), text(body.title(), 200), shipId, modelVersionId,
                body.templateId(), templateSnap,
                Timestamp.from(dep), Timestamp.from(ret), Timestamp.from(saleOpen), Timestamp.from(saleClose),
                country, maxPax, actor.id(), actor.id());

        // Materialize active physical ship cabins into cruise_cabin inventory (with ship_id composite FK)
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cabin(cruise_id, ship_id, ship_cabin_id, cabin_type_id, cabin_code,
                    min_occupancy, max_occupancy, status)
                SELECT ?, ?, sc.id, sc.cabin_type_id, sc.code, ct.min_occupancy, ct.max_occupancy, 'PLANNED'
                FROM casms_core.ship_cabin sc
                JOIN casms_core.cabin_type ct ON ct.id = sc.cabin_type_id
                WHERE sc.ship_id = ? AND sc.model_version_id = ? AND sc.status = 'ACTIVE' AND ct.status = 'ACTIVE'
                """, cruiseId, shipId, shipId, modelVersionId);

        // Attach all active COMMON regulations automatically as immutable snapshot copies
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_regulation(cruise_id, regulation_id, regulation_code,
                    regulation_version, scope_kind, title, body)
                SELECT ?, r.id, r.code, r.version, r.scope_kind, r.title, r.body
                FROM casms_core.regulation r
                WHERE r.status = 'ACTIVE' AND r.scope_kind = 'COMMON'
                ON CONFLICT DO NOTHING
                """, cruiseId);

        // Initialize T-3 ship inspection scaffold (PENDING)
        store.jdbc.update("""
                INSERT INTO casms_core.ship_inspection(cruise_id, ship_id, status, updated_by)
                VALUES (?, ?, 'PENDING', ?)
                """, cruiseId, shipId, actor.id());

        return detail(cruiseId);
    }

    @Transactional
    List<CruisePortView> putPorts(CorePrincipal actor, UUID cruiseId, List<CruisePortInput> ports) {
        store.authorize(actor, OPERATIONS_MANAGER);
        var cruise = lockEditableCruise(cruiseId);
        if (ports == null || ports.isEmpty()) throw error(BAD_REQUEST);
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");

        var sorted = new ArrayList<>(ports);
        sorted.sort((a, b) -> Integer.compare(required(a.seq()), required(b.seq())));
        Instant prevDep = null;
        int expectedSeq = 1;
        long totalPortFee = 0L;

        store.jdbc.update("DELETE FROM casms_core.cruise_port WHERE cruise_id = ?", cruiseId);
        for (CruisePortInput p : sorted) {
            int seq = required(p.seq());
            if (seq != expectedSeq++) throw error(BAD_REQUEST);
            Instant arr = required(p.arrivalAt());
            Instant pDep = required(p.departureAt());
            long fee = p.shipPortFeeVnd() == null ? -1L : p.shipPortFeeVnd();
            if (fee < 0 || pDep.isBefore(arr) || arr.isBefore(dep) || pDep.isAfter(ret)) {
                throw error(BAD_REQUEST);
            }
            if (prevDep != null && arr.isBefore(prevDep)) {
                throw error(BAD_REQUEST);
            }
            var portRow = store.one("SELECT id, code, country_code FROM casms_core.port WHERE id = ?", required(p.portId()));
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_port(cruise_id, seq, port_id, country_code, arrival_at, departure_at, ship_port_fee_vnd)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, cruiseId, seq, uuid(portRow, "id"), string(portRow, "country_code"),
                    Timestamp.from(arr), Timestamp.from(pDep), fee);
            prevDep = pDep;
            totalPortFee += fee;
        }
        // Sync derived SHIP_PORT_FEE cost line (never duplicated)
        store.jdbc.update("DELETE FROM casms_core.cruise_cost WHERE cruise_id = ? AND derived_source = 'PORTS'", cruiseId);
        if (totalPortFee > 0) {
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_cost(cruise_id, cost_group, cost_type, description,
                        estimated_vnd, actual_vnd, derived_source, created_by)
                    VALUES (?, 'OPERATION', 'SHIP_PORT_FEE', 'Derived ship port-call fees', ?, NULL, 'PORTS', ?)
                    """, cruiseId, totalPortFee, actor.id());
        }
        return loadPorts(cruiseId);
    }

    @Transactional
    CruiseCabinTypeSummary putCabinPrice(CorePrincipal actor, UUID cruiseId, CruiseCabinPriceInput body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        lockEditableCruise(cruiseId);
        UUID cabinTypeId = required(body.cabinTypeId());
        long price = body.roomPriceVnd() == null ? 0L : body.roomPriceVnd();
        if (price <= 0) throw error(BAD_REQUEST);
        store.one("SELECT id FROM casms_core.cabin_type WHERE id = ?", cabinTypeId);
        // Upsert by UNIQUE (cruise_id, cabin_type_id) — per room per voyage, no physical cabin override
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_cabin_price(cruise_id, cabin_type_id, room_price_vnd, updated_by)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (cruise_id, cabin_type_id) DO UPDATE
                SET room_price_vnd = excluded.room_price_vnd, updated_by = excluded.updated_by, updated_at = now()
                """, cruiseId, cabinTypeId, price, actor.id());
        return loadCabinTypeSummaries(cruiseId).stream()
                .filter(ct -> ct.cabinTypeId().equals(cabinTypeId))
                .findFirst()
                .orElseGet(() -> {
                    var ct = store.one("SELECT * FROM casms_core.cabin_type WHERE id = ?", cabinTypeId);
                    return new CruiseCabinTypeSummary(cabinTypeId, string(ct, "code"), string(ct, "name"),
                            integer(ct, "min_occupancy"), integer(ct, "max_occupancy"), 0, price, true, false);
                });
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

    @Transactional
    CruiseManagerView assignManager(CorePrincipal actor, UUID cruiseId, CruiseManagerInput body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockEditableCruise(cruiseId);
        UUID managerId = required(body.managerUserId());
        var user = store.one("SELECT id, role, status FROM casms_core.app_user WHERE id = ?", managerId);
        if (!"ACTIVITY_SERVICE_MANAGER".equals(string(user, "role")) || !"ACTIVE".equals(string(user, "status"))) {
            throw error(CONFLICT);
        }
        // Must be distinct from ship manager
        boolean isShipMgr = Boolean.TRUE.equals(store.jdbc.queryForObject(
                "SELECT casms_core.manages_ship(?, ?)", Boolean.class, managerId, uuid(cruise, "ship_id")));
        if (isShipMgr) throw error(CONFLICT);

        store.jdbc.update("UPDATE casms_core.cruise_manager SET active = false WHERE cruise_id = ? AND active = true", cruiseId);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_manager(id, cruise_id, manager_user_id, assigned_by, active)
                VALUES (?, ?, ?, ?, true)
                """, id, cruiseId, managerId, actor.id());
        var row = store.one("SELECT * FROM casms_core.cruise_manager WHERE id = ?", id);
        return new CruiseManagerView(uuid(row, "id"), cruiseId, uuid(row, "manager_user_id"),
                uuid(row, "assigned_by"), instant(row, "assigned_at"), Boolean.TRUE.equals(row.get("active")));
    }

    @Transactional
    CruiseTeamView assignTeam(CorePrincipal actor, UUID cruiseId, CruiseTeamInput body) {
        store.authorize(actor, OPERATIONS_MANAGER);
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

        return loadTeams(cruiseId).stream().filter(t -> t.id().equals(id)).findFirst().orElseThrow();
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

        LocalDate depDate = instant(cruise, "departure_at").atZone(VN_ZONE).toLocalDate();
        LocalDate retDate = instant(cruise, "return_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();

        Integer capLimit = off.get("capacity") == null ? null : ((Number) off.get("capacity")).intValue();
        UUID id = UUID.randomUUID();
        if ("SHIP_INCLUDED".equals(sourceType)) {
            if (body.rateId() != null) throw error(BAD_REQUEST);
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(id, cruise_id, offering_id, placement_id, source_kind,
                        offering_name, price_per_passenger_vnd, commission_rate, offering_capacity_limit, created_by)
                    VALUES (?, ?, ?, ?, 'SHIP_INCLUDED', ?, 0, 0, ?, ?)
                    """, id, cruiseId, offeringId, body.placementId(), string(off, "name"), capLimit, actor.id());
        } else {
            UUID rateId = required(body.rateId());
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
            if (rFrom.isAfter(depDate) || rTo.isBefore(retDate) || kFrom.isAfter(depDate) || kTo.isBefore(retDate)) {
                throw error(CONFLICT);
            }
            // Validate placement if provided
            if (body.placementId() != null) {
                var pl = store.one("SELECT offering_id, ship_id FROM casms_core.offering_placement WHERE id = ?", body.placementId());
                if (!offeringId.equals(uuid(pl, "offering_id"))) throw error(CONFLICT);
                UUID plShip = uuid(pl, "ship_id");
                if (plShip != null && !plShip.equals(shipId)) throw error(UNPROCESSABLE_ENTITY);
            }
            long price = ((Number) rate.get("price_vnd")).longValue();
            BigDecimal comm = (BigDecimal) rate.get("commission_rate");
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_offering(id, cruise_id, offering_id, placement_id, source_kind,
                        supplier_id, contract_id, rate_id, menu_id, offering_name, price_per_passenger_vnd,
                        commission_rate, offering_capacity_limit, created_by)
                    VALUES (?, ?, ?, ?, 'COMMERCIAL', ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, cruiseId, offeringId, body.placementId(),
                    uuid(rate, "supplier_id"), uuid(rate, "contract_id"), rateId, body.menuId(),
                    string(off, "name"), price, comm, capLimit, actor.id());
        }
        return loadOfferings(cruiseId).stream().filter(o -> o.id().equals(id)).findFirst().orElseThrow();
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
        int seq = positive(body.seq());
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
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offering_window(id, cruise_id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, cruiseId, cruiseOfferingId, body.cruisePortId(), seq,
                Timestamp.from(startsAt), Timestamp.from(endsAt), cap);
        var row = store.one("SELECT * FROM casms_core.offering_window WHERE id = ?", id);
        return new OfferingWindowView(uuid(row, "id"), cruiseOfferingId, uuid(row, "cruise_port_id"),
                integer(row, "seq"), instant(row, "starts_at"), instant(row, "ends_at"), integer(row, "capacity"));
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

        List<CruiseEconomicsEngine.OfferingRateInput> rateInputs = new ArrayList<>();
        for (UUID coId : uniqueIds) {
            var co = store.one("SELECT * FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?", coId, cruiseId);
            if (!"COMMERCIAL".equals(string(co, "source_kind"))) {
                throw error(BAD_REQUEST); // SHIP_INCLUDED stays outside commercial package price
            }
            rateInputs.add(new CruiseEconomicsEngine.OfferingRateInput(
                    coId, "COMMERCIAL",
                    BigDecimal.valueOf(((Number) co.get("price_per_passenger_vnd")).longValue()),
                    (BigDecimal) co.get("commission_rate")));
        }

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
        return loadPackages(cruiseId).stream().filter(p -> p.id().equals(pkgId)).findFirst().orElseThrow();
    }

    @Transactional
    CruiseCostView addOperationCost(CorePrincipal actor, UUID cruiseId, CruiseCostInput body) {
        store.authorize(actor, OPERATIONS_MANAGER);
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
        return loadCosts(cruiseId).stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    // --- 5. T-3 Ship Inspection Scaffold (Separate from Public Sale Visibility!) ---

    @Transactional(readOnly = true)
    ShipInspectionView getInspection(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return loadInspection(cruiseId);
    }

    @Transactional
    ShipInspectionView upsertInspectionItem(CorePrincipal actor, UUID cruiseId, InspectionItemInput body) {
        store.authorize(actor, SHIP_MANAGER);
        required(body);
        var cruise = store.one("SELECT ship_id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(cruise, "ship_id");
        fleet.authorizeShip(actor, shipId);
        if ("CANCELLED".equals(string(cruise, "status"))) throw error(CONFLICT);

        var insp = store.one("SELECT id FROM casms_core.ship_inspection WHERE cruise_id = ?", cruiseId);
        UUID inspId = uuid(insp, "id");
        boolean mandatory = body.mandatory() == null || body.mandatory();
        boolean passed = Boolean.TRUE.equals(body.passed());
        store.jdbc.update("""
                INSERT INTO casms_core.ship_inspection_item(inspection_id, item_code, label, mandatory, passed,
                    evidence_note, checked_by, checked_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (inspection_id, item_code) DO UPDATE
                SET label = excluded.label, mandatory = excluded.mandatory, passed = excluded.passed,
                    evidence_note = excluded.evidence_note, checked_by = excluded.checked_by, checked_at = now()
                """, inspId, code(body.itemCode()), text(body.label(), 200), mandatory, passed,
                optional(body.evidenceNote(), 500), actor.id());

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
        return loadInspection(cruiseId);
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
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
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
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail approve(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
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

        // Freeze all commercial & cabin price snapshots atomically on approval!
        store.jdbc.update("""
                UPDATE casms_core.cruise_cabin cc
                SET room_price_vnd = cp.room_price_vnd, status = 'FROZEN'
                FROM casms_core.cruise_cabin_price cp
                WHERE cc.cruise_id = ? AND cp.cruise_id = cc.cruise_id AND cp.cabin_type_id = cc.cabin_type_id
                """, cruiseId);
        store.jdbc.update("UPDATE casms_core.cruise_cabin_price SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.jdbc.update("UPDATE casms_core.cruise_team SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.jdbc.update("UPDATE casms_core.cruise_offering SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.jdbc.update("UPDATE casms_core.service_package SET frozen = true WHERE cruise_id = ?", cruiseId);
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), actor.id(), cruiseId, body.revision()));
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail reject(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
        store.revision(cruise, body.revision());
        store.state(cruise, "PENDING_APPROVAL");
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'DRAFT', submitted_by = NULL, submitted_at = NULL, updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), cruiseId, body.revision()));
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail cancel(CorePrincipal actor, UUID cruiseId, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                Object.class, cruiseId.toString());
        var cruise = lockCruiseAndShip(cruiseId);
        store.revision(cruise, body.revision());
        if ("CANCELLED".equals(string(cruise, "status")) || "COMPLETED".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'CANCELLED', sale_control = 'CLOSED', updated_by = ?, updated_at = now()
                WHERE id = ? AND revision = ?
                """, actor.id(), cruiseId, body.revision()));
        return detail(cruiseId);
    }

    @Transactional
    CruiseDetail setSaleControl(CorePrincipal actor, UUID cruiseId, SaleControl control, CruiseAction body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var cruise = lockCruiseAndShip(cruiseId);
        store.revision(cruise, body.revision());
        store.state(cruise, "APPROVED");
        if (control == SaleControl.OPEN) {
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

        Map<UUID, Integer> offeringCapById = new LinkedHashMap<>();
        for (var row : store.jdbc.queryForList(
                "SELECT id, offering_capacity_limit FROM casms_core.cruise_offering WHERE cruise_id = ? AND offering_capacity_limit IS NOT NULL",
                cruiseId)) {
            offeringCapById.put(uuid(row, "id"), ((Number) row.get("offering_capacity_limit")).intValue());
        }

        return CruiseEconomicsEngine.evaluate(new CruiseEconomicsEngine.EconomicsInput(
                cruiseId, cruiseMax, shipCap, cabinInputs, pkgInputs,
                hasMgmt ? mgmt : null, op,
                request == null ? BigDecimal.ZERO : request.targetProfitVnd(),
                request == null ? null : request.scenarioRoomsByCabinType(),
                request == null ? null : request.scenarioPassengersByPackage(),
                offeringCapById));
    }

    // --- 7. Public Catalogue (Zero Internal Commission, Cost, or Contacts!) ---

    @Transactional(readOnly = true)
    List<PublicCruiseSummary> publicCruises() {
        var rows = store.jdbc.queryForList("""
                SELECT * FROM casms_core.cruise
                WHERE status = 'APPROVED' AND sale_control IN ('OPEN','NOT_OPEN','SUSPENDED','CLOSED')
                ORDER BY departure_at ASC, code ASC
                """);
        List<PublicCruiseSummary> out = new ArrayList<>();
        for (var r : rows) {
            var rd = evaluateReadiness(r);
            if (!rd.publicDisplayEligible()) continue;
            UUID cid = uuid(r, "id");
            Long minPrice = loadCabinTypeSummaries(cid).stream()
                    .filter(ct -> ct.totalInventory() > 0 && ct.roomPriceVnd() != null)
                    .map(CruiseCabinTypeSummary::roomPriceVnd)
                    .min(Long::compareTo).orElse(null);
            int availCabins = countAvailableCabins(cid);
            boolean txReady = rd.sellable() && availCabins > 0 && bookingService.isPaymentInfrastructureReady();
            out.add(new PublicCruiseSummary(
                    cid, string(r, "code"), string(r, "title"),
                    instant(r, "departure_at"), instant(r, "return_at"),
                    instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                    string(r, "scope_country"), integer(r, "max_passengers"),
                    availCabins == 0 && rd.saleState() == SaleState.OPEN ? SaleState.SOLD_OUT : rd.saleState(),
                    rd.sellable() && availCabins > 0, txReady, minPrice));
        }
        return out;
    }

    @Transactional(readOnly = true)
    PublicCruiseDetail publicCruiseDetail(UUID cruiseId) {
        var r = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        var rd = evaluateReadiness(r);
        if (!rd.publicDisplayEligible()) {
            throw error(NOT_FOUND);
        }
        List<PublicPortCall> itinerary = loadPorts(cruiseId).stream()
                .map(p -> new PublicPortCall(p.seq(), p.portCode(), p.countryCode(), p.arrivalAt(), p.departureAt()))
                .toList();
        Map<UUID, Integer> reservedByType = loadReservedCabinsByType(cruiseId);
        List<PublicCabinType> cabinTypes = loadCabinTypeSummaries(cruiseId).stream()
                .filter(ct -> ct.totalInventory() > 0 && ct.roomPriceVnd() != null)
                .map(ct -> new PublicCabinType(ct.cabinTypeId(), ct.cabinTypeCode(), ct.cabinTypeName(),
                        ct.minOccupancy(), ct.maxOccupancy(),
                        Math.max(0, ct.totalInventory() - reservedByType.getOrDefault(ct.cabinTypeId(), 0)),
                        ct.roomPriceVnd()))
                .toList();
        int totalAvail = cabinTypes.stream().mapToInt(PublicCabinType::availableCabins).sum();
        boolean txReady = rd.sellable() && totalAvail > 0 && bookingService.isPaymentInfrastructureReady();
        List<PublicPackage> packages = loadPackages(cruiseId).stream()
                .filter(p -> "ACTIVE".equals(p.status()))
                .map(p -> new PublicPackage(p.id(), p.code(), p.name(), p.unitPriceVnd()))
                .toList();
        return new PublicCruiseDetail(
                cruiseId, string(r, "code"), string(r, "title"),
                instant(r, "departure_at"), instant(r, "return_at"),
                instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                string(r, "scope_country"), integer(r, "max_passengers"),
                totalAvail == 0 && rd.saleState() == SaleState.OPEN ? SaleState.SOLD_OUT : rd.saleState(),
                rd.sellable() && totalAvail > 0, txReady, itinerary, cabinTypes, packages);
    }

    private int countAvailableCabins(UUID cruiseId) {
        return store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_cabin cc
                WHERE cc.cruise_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_core.booking_room br
                      WHERE br.cruise_cabin_id = cc.id AND br.allocation_status IN ('HELD','CONFIRMED')
                  )
                """, Integer.class, cruiseId);
    }

    private Map<UUID, Integer> loadReservedCabinsByType(UUID cruiseId) {
        Map<UUID, Integer> map = new LinkedHashMap<>();
        for (var row : store.jdbc.queryForList("""
                SELECT cabin_type_id, count(*) AS cnt
                FROM casms_core.booking_room
                WHERE cruise_id = ? AND allocation_status IN ('HELD','CONFIRMED')
                GROUP BY cabin_type_id
                """, cruiseId)) {
            map.put(uuid(row, "cabin_type_id"), ((Number) row.get("cnt")).intValue());
        }
        return map;
    }

    // --- Helpers ---

    private CruiseReadiness evaluateReadiness(Map<String, Object> cruise) {
        UUID cruiseId = uuid(cruise, "id");
        CruiseStatus status = CruiseStatus.valueOf(string(cruise, "status"));
        SaleControl saleControl = SaleControl.valueOf(string(cruise, "sale_control"));
        Instant now = clock.now();
        Instant saleOpen = instant(cruise, "sale_open_at");
        Instant saleClose = instant(cruise, "sale_close_at");
        int cruiseMax = integer(cruise, "max_passengers");

        List<ReadinessBlocker> blockers = new ArrayList<>();
        var cabinTypes = loadCabinTypeSummaries(cruiseId);
        int totalCabinCap = 0;
        for (var ct : cabinTypes) {
            if (ct.totalInventory() > 0) {
                totalCabinCap += ct.totalInventory() * ct.maxOccupancy();
                if (!ct.priceConfigured()) {
                    blockers.add(new ReadinessBlocker(ct.cabinTypeId(), "CABIN_TYPE_PRICE_MISSING",
                            "Missing room price for cabin type " + ct.cabinTypeCode()));
                }
            }
        }
        if (totalCabinCap <= 0) {
            blockers.add(new ReadinessBlocker(cruiseId, "CRUISE_CABINS_MISSING", "No active cabins configured for cruise"));
        } else if (cruiseMax > totalCabinCap) {
            blockers.add(new ReadinessBlocker(cruiseId, "MAX_PASSENGERS_EXCEEDS_CABIN_CAPACITY",
                    "Cruise maxPassengers (" + cruiseMax + ") exceeds available cabin capacity (" + totalCabinCap + ")"));
        }

        if (loadPorts(cruiseId).isEmpty()) {
            blockers.add(new ReadinessBlocker(cruiseId, "CRUISE_PORTS_MISSING", "At least one port call is required"));
        }

        var teams = loadTeams(cruiseId);
        boolean hasCrew = teams.stream().anyMatch(t -> t.teamRole() == TeamRole.SHIP_CREW);
        boolean hasHk = teams.stream().anyMatch(t -> t.teamRole() == TeamRole.HOUSEKEEPING_CREW);
        if (!hasCrew) blockers.add(new ReadinessBlocker(cruiseId, "SHIP_CREW_TEAM_REQUIRED", "Approved SHIP_CREW team required"));
        if (!hasHk) blockers.add(new ReadinessBlocker(cruiseId, "HOUSEKEEPING_TEAM_REQUIRED", "Approved HOUSEKEEPING_CREW team required"));

        long activeMgrs = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_manager WHERE cruise_id = ? AND active = true",
                Long.class, cruiseId);
        if (activeMgrs != 1) {
            blockers.add(new ReadinessBlocker(cruiseId, "CRUISE_ASM_REQUIRED", "One active ASM manager is required"));
        }

        var pkgs = loadPackages(cruiseId).stream().filter(p -> "ACTIVE".equals(p.status())).toList();
        if (pkgs.isEmpty()) {
            blockers.add(new ReadinessBlocker(cruiseId, "SERVICE_PACKAGE_REQUIRED", "At least one commercial service package is required"));
        }

        boolean planningReady = blockers.isEmpty();
        boolean approvalReady = planningReady;
        ShipInspectionView insp = loadInspection(cruiseId);
        boolean departureReady = insp.departureReady();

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

        // T-3 departureReady NEVER hides an approved public cruise!
        boolean publicDisplayEligible = status == CruiseStatus.APPROVED && approvalReady
                && (saleState == SaleState.OPEN || saleState == SaleState.NOT_YET_OPEN);
        boolean sellable = status == CruiseStatus.APPROVED && approvalReady && saleState == SaleState.OPEN;

        return new CruiseReadiness(planningReady, approvalReady, sellable, publicDisplayEligible,
                false, departureReady, saleState, List.copyOf(blockers));
    }

    private CruiseDetail detail(UUID cruiseId) {
        var r = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        var ship = fleet.ship(uuid(r, "ship_id"));
        var cabinTypes = loadCabinTypeSummaries(cruiseId);
        int totalCabinCap = cabinTypes.stream().mapToInt(ct -> ct.totalInventory() * ct.maxOccupancy()).sum();
        int effectiveMax = Math.min(integer(r, "max_passengers"), Math.min(integer(ship, "operating_capacity"), totalCabinCap));
        var rd = evaluateReadiness(r);
        return new CruiseDetail(
                cruiseId, string(r, "code"), string(r, "title"),
                uuid(r, "ship_id"), uuid(r, "model_version_id"), uuid(r, "template_id"),
                instant(r, "departure_at"), instant(r, "return_at"),
                instant(r, "sale_open_at"), instant(r, "sale_close_at"),
                string(r, "scope_country"), integer(r, "max_passengers"), effectiveMax,
                CruiseStatus.valueOf(string(r, "status")),
                SaleControl.valueOf(string(r, "sale_control")),
                rd.saleState(), rd.publicDisplayEligible(), rd.sellable(), rd.transactionReady(),
                rd.departureReady(), count(r, "revision"),
                uuid(r, "created_by"), uuid(r, "submitted_by"), uuid(r, "approved_by"), instant(r, "approved_at"),
                cabinTypes, loadPorts(cruiseId), loadTeams(cruiseId), loadPackages(cruiseId), rd.blockers());
    }

    private Map<String, Object> lockEditableCruise(UUID cruiseId) {
        var cruise = lockCruiseAndShip(cruiseId);
        if (!"DRAFT".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        return cruise;
    }

    private Map<String, Object> lockCruiseAndShip(UUID cruiseId) {
        var row = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(row, "ship_id");
        // Consistent lock ordering: ship advisory lock -> cruise row lock
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "cruise-ship:" + shipId);
        return store.one("SELECT * FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
    }

    private void authorizeCruiseRead(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        var cruise = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(cruise, "ship_id"));
        }
    }

    private void authorizeCruiseCommercialWrite(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER);
        if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
            boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                        WHERE cruise_id = ? AND manager_user_id = ? AND active = true)
                    """, Boolean.class, cruiseId, actor.id()));
            if (!assigned) throw error(FORBIDDEN);
        }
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
                        (BigDecimal) r.get("commission_rate"), Boolean.TRUE.equals(r.get("frozen")))).toList();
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
                        string(r, "derived_source"))).toList();
    }

    private ShipInspectionView loadInspection(UUID cruiseId) {
        var row = store.one("SELECT * FROM casms_core.ship_inspection WHERE cruise_id = ?", cruiseId);
        UUID inspId = uuid(row, "id");
        var items = store.jdbc.queryForList(
                "SELECT * FROM casms_core.ship_inspection_item WHERE inspection_id = ? ORDER BY item_code", inspId)
                .stream().map(i -> new InspectionItemView(
                        uuid(i, "id"), string(i, "item_code"), string(i, "label"),
                        Boolean.TRUE.equals(i.get("mandatory")), Boolean.TRUE.equals(i.get("passed")),
                        string(i, "evidence_note"), uuid(i, "checked_by"), instant(i, "checked_at")))
                .toList();
        boolean ready = "READY".equals(string(row, "status"));
        return new ShipInspectionView(inspId, cruiseId, uuid(row, "ship_id"), string(row, "status"), ready, items);
    }

    private CabinType cabinType(Map<String, Object> r) {
        return new CabinType(uuid(r, "id"), string(r, "code"), string(r, "name"),
                integer(r, "min_occupancy"), integer(r, "max_occupancy"), string(r, "status"), count(r, "revision"));
    }

    private ShipCabin shipCabin(Map<String, Object> r) {
        return new ShipCabin(uuid(r, "id"), uuid(r, "ship_id"), uuid(r, "model_version_id"),
                string(r, "deck_code"), uuid(r, "cabin_type_id"), string(r, "cabin_type_code"),
                string(r, "code"), integer(r, "min_occupancy"), integer(r, "max_occupancy"),
                string(r, "status"), count(r, "revision"));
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
