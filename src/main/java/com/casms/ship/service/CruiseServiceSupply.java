package com.casms.ship.service;

import com.casms.activity.service.SupplierService;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.security.principal.CasmsPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseServiceSupply {
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;
    private final SupplierService suppliers;

    public record Selection(UUID assignmentId, UUID serviceScheduleId, UUID supplierId, UUID offeringId,
                            UUID stationId, BigDecimal quantity, BigDecimal unitCost, String currency,
                            String unit, String costComponent, String engagementType, String status,
                            UUID activityId, UUID excursionId, String fulfillmentMode) {
        public Selection(UUID assignmentId, UUID serviceScheduleId, UUID supplierId, UUID offeringId,
                         UUID stationId, BigDecimal quantity, BigDecimal unitCost, String currency,
                         String unit, String costComponent, String engagementType, String status,
                         UUID activityId, UUID excursionId) {
            this(assignmentId, serviceScheduleId, supplierId, offeringId, stationId, quantity, unitCost,
                    currency, unit, costComponent, engagementType, status, activityId, excursionId, null);
        }
    }
    private record Eligible(UUID supplier, UUID contract, UUID ship, UUID offering, String code, String supplierName, BigDecimal unitCost, String currency,
                            String unit, String component, String engagement, Integer maximum,
                            boolean operationalReady, String dataOrigin, List<String> operationalBlockers) {}

    private static final String FIELDS = """
            assignment_id,service_schedule_id,supplier_id,offering_id,station_id,quantity,unit_cost_snapshot,
            currency,unit_snapshot,cost_component_snapshot,engagement_type_snapshot,status,activity_id,excursion_id
            """;

    private Selection map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Selection(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getBigDecimal(6),
                rs.getBigDecimal(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12),
                rs.getObject(13, UUID.class), rs.getObject(14, UUID.class));
    }

    private Selection mapWithMode(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Selection(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getBigDecimal(6),
                rs.getBigDecimal(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12),
                rs.getObject(13, UUID.class), rs.getObject(14, UUID.class), rs.getString(15));
    }

    @Transactional(readOnly = true)
    public List<Selection> list(UUID cruise, CasmsPrincipal actor) {
        if (!handoffs.asmAssigned(cruise, actor, false) && !handoffs.coordinator(cruise, actor)) throw forbidden();
        return jdbc.query("""
                SELECT a.assignment_id,a.service_schedule_id,a.supplier_id,a.offering_id,a.station_id,a.quantity,a.unit_cost_snapshot,
                       a.currency,a.unit_snapshot,a.cost_component_snapshot,a.engagement_type_snapshot,a.status,a.activity_id,a.excursion_id,
                       o.fulfillment_mode
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id = a.offering_id
                WHERE a.cruise_id=? AND a.unit_snapshot IS NOT NULL AND a.workforce_position IS NULL
                ORDER BY a.starts_at, a.assignment_id
                """, this::mapWithMode, cruise);
    }

    @Transactional
    public Selection select(UUID cruise, UUID schedule, UUID offering, BigDecimal quantity, CasmsPrincipal actor) {
        return select(cruise, schedule, offering, quantity, false, actor);
    }

    @Transactional
    public Selection select(UUID cruise, UUID schedule, UUID offering, BigDecimal quantity,
                            boolean allowPlanningEstimate, CasmsPrincipal actor) {
        requireEdit(cruise, actor);
        var eligible = eligibleOfferings(cruise, schedule, offering, true, allowPlanningEstimate).stream().findFirst()
                .orElseThrow(() -> invalid("CRUISE_SUPPLY_OFFERING_INVALID",
                        "Offering không đủ điều kiện áp dụng cho lịch dịch vụ."));
        requireQuantity(cruise, offering, quantity, eligible.maximum());
        UUID station = eligible.operationalReady() ? station(eligible) : null;
        if (eligible.operationalReady() && "LONG_TERM".equals(eligible.engagement()) && station == null) {
            throw invalid("CRUISE_SUPPLY_STATION_REQUIRED", "Cần station khả dụng trên đúng tàu.");
        }
        Selection created = jdbc.query("""
                INSERT INTO "CruiseSupplyAssignment" (cruise_id,service_schedule_id,service_id,
                    source_type,offering_id,supplier_id,quantity,unit_cost_snapshot,currency,
                    unit_snapshot,cost_component_snapshot,engagement_type_snapshot,station_id,
                    starts_at,ends_at,created_by)
                SELECT cruise_id,service_schedule_id,service_id,'OUTSOURCED',?,?,?,?,?,?,?,?,?,starts_at,ends_at,?
                FROM "ServiceSchedule" WHERE service_schedule_id=?
                ON CONFLICT (service_schedule_id) WHERE service_schedule_id IS NOT NULL AND status<>'CANCELLED'
                DO NOTHING RETURNING
                """ + FIELDS, this::map, offering, eligible.supplier(), quantity, eligible.unitCost(), eligible.currency(),
                eligible.unit(), eligible.component(), eligible.engagement(), station, actor.getUserId(), schedule)
                .stream().findFirst().orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT,
                        "CRUISE_SUPPLY_ALREADY_SELECTED", "Lịch dịch vụ đã có lựa chọn nguồn cung."));
        jdbc.update("""
                UPDATE "ServiceSchedule" SET supplier_id=?, updated_at=now()
                WHERE service_schedule_id=? AND cruise_id=?
                """, eligible.supplier(), schedule, cruise);
        return created;
    }

    public enum ProgramKind {
        ACTIVITY("activity_id", "ONBOARD_ACTIVITY", """
                SELECT a.cruise_id,a.onboard_activity_id AS id,a.source_activity_id AS definition_id,
                    a.start_time AS starts_at,a.end_time AS ends_at,NULL::uuid AS supplier_id,a.area_object_id AS area_id
                FROM "OnboardActivity" a
                WHERE a.onboard_activity_id=? AND a.cruise_id=? AND NOT a.catalog_entry AND a.status<>'CANCELLED'
                """),
        SHORE("excursion_id", "SHORE_TOUR", """
                SELECT i.cruise_id,e.shore_excursion_id AS id,e.source_excursion_id AS definition_id,
                    e.start_time AS starts_at,e.planned_return_time AS ends_at,e.supplier_id,NULL::uuid AS area_id
                FROM "ShoreExcursion" e JOIN "CruiseStop" st USING(cruise_stop_id)
                JOIN "Itinerary" i USING(itinerary_id)
                JOIN "Port" port ON port.port_id=st.port_id AND port.status='ACTIVE'
                JOIN "Destination" d ON d.destination_id=e.destination_id AND d.status='ACTIVE'
                WHERE e.shore_excursion_id=? AND i.cruise_id=? AND e.status<>'CANCELLED'
                  AND st.status NOT IN ('OMITTED','SUBSTITUTED')
                  AND e.start_time>=st.planned_arrival AND e.planned_return_time<=st.planned_departure
                  AND (st.destination_id=e.destination_id OR EXISTS (SELECT FROM "CruiseDestinationVisit" v
                     WHERE v.cruise_stop_id=st.cruise_stop_id AND v.destination_id=e.destination_id))
                """);

        private final String column;
        private final String capability;
        private final String occurrenceSql;

        ProgramKind(String column, String capability, String occurrenceSql) {
            this.column = column;
            this.capability = capability;
            this.occurrenceSql = occurrenceSql;
        }
    }

    private record ProgramOffering(Eligible data, java.time.OffsetDateTime startsAt,
                                    java.time.OffsetDateTime endsAt) {}

    @Transactional(readOnly = true)
    public List<OfferingOption> programOptions(UUID cruise, ProgramKind kind, UUID occurrence, CasmsPrincipal actor) {
        return programOptions(cruise, kind, occurrence, false, actor);
    }

    @Transactional(readOnly = true)
    public List<OfferingOption> programOptions(UUID cruise, ProgramKind kind, UUID occurrence,
                                               boolean includePlanning, CasmsPrincipal actor) {
        if (!handoffs.asmAssigned(cruise, actor, true) || !handoffs.canChange(cruise)) throw forbidden();
        return programOfferings(cruise, kind, occurrence, null, false, includePlanning).stream().map(ProgramOffering::data)
                .map(item -> new OfferingOption(item.offering(), item.code(), item.supplier(), item.supplierName(),
                        null, item.unitCost(), item.currency(), item.unit(), item.component(), item.engagement(), item.maximum(),
                        true, true, item.operationalReady(), item.dataOrigin(), item.operationalBlockers()))
                .toList();
    }

    @Transactional
    public Selection selectProgram(UUID cruise, ProgramKind kind, UUID occurrence, UUID offering,
                                   BigDecimal quantity, CasmsPrincipal actor) {
        return selectProgram(cruise, kind, occurrence, offering, quantity, false, actor);
    }

    @Transactional
    public Selection selectProgram(UUID cruise, ProgramKind kind, UUID occurrence, UUID offering,
                                   BigDecimal quantity, boolean allowPlanningEstimate, CasmsPrincipal actor) {
        requireEdit(cruise, actor);
        var option = programOfferings(cruise, kind, occurrence, offering, true, allowPlanningEstimate).stream().findFirst()
                .orElseThrow(() -> invalid("CRUISE_SUPPLY_OFFERING_INVALID",
                        "Offering không đủ điều kiện cho hoạt động hoặc tour bờ này."));
        Eligible item = option.data();
        requireQuantity(cruise, offering, quantity, item.maximum());
        Selection created = jdbc.query("""
                INSERT INTO "CruiseSupplyAssignment" (cruise_id,%s,source_type,offering_id,supplier_id,
                    quantity,unit_cost_snapshot,currency,unit_snapshot,cost_component_snapshot,starts_at,ends_at,created_by)
                VALUES (?,?,'OUTSOURCED',?,?,?,?,?,?,?,?,?,?)
                ON CONFLICT (%s) WHERE %s IS NOT NULL AND unit_snapshot IS NOT NULL AND status<>'CANCELLED'
                DO NOTHING RETURNING
                """.formatted(kind.column, kind.column, kind.column) + FIELDS, this::map, cruise, occurrence, offering,
                item.supplier(), quantity, item.unitCost(), item.currency(), item.unit(), item.component(),
                option.startsAt(), option.endsAt(), actor.getUserId()).stream().findFirst()
                .orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "CRUISE_SUPPLY_ALREADY_SELECTED",
                        "Chương trình đã có lựa chọn nguồn cung."));
        if (kind == ProgramKind.ACTIVITY) {
            // Atomically clear internal guidance & restore catalog sale price when switching internal -> external
            jdbc.update("""
                    UPDATE "OnboardActivity" a
                    SET internal_guidance_source=false,
                        responsible_user_id=NULL,
                        price=CASE
                            WHEN COALESCE(a.internal_guidance_source, false) AND COALESCE(a.price, 0)=0
                            THEN COALESCE((SELECT cat.price FROM "OnboardActivity" cat WHERE cat.onboard_activity_id=a.source_activity_id), a.price)
                            ELSE a.price
                        END,
                        updated_at=now()
                    WHERE a.onboard_activity_id=? AND a.cruise_id=?
                    """, occurrence, cruise);
        }
        return created;
    }

    @Transactional
    public void cancelProgram(UUID cruise, ProgramKind kind, UUID occurrence, CasmsPrincipal actor) {
        requireEdit(cruise, actor);
        if (jdbc.update("""
                UPDATE "CruiseSupplyAssignment" SET status='CANCELLED',revision=revision+1
                WHERE cruise_id=? AND %s=? AND status='DRAFT' AND unit_snapshot IS NOT NULL
                """.formatted(kind.column), cruise, occurrence) != 1) {
            throw new ResourceNotFoundException("Draft program supply selection", occurrence);
        }
    }

    private List<ProgramOffering> programOfferings(UUID cruise, ProgramKind kind, UUID occurrence, UUID offering,
                                                   boolean lock, boolean includePlanning) {
        boolean allowPlan = includePlanning && isDraftCruise(cruise);
        return jdbc.query("""
                WITH target AS (%s)
                SELECT s.supplier_id,k.contract_id,c.ship_id,o.offering_id,o.offering_code,s.supplier_name,
                       o.unit_cost,o.currency,o.unit,o.cost_component,o.max_quantity,t.starts_at,t.ends_at,
                       k.engagement_type,
                       (s.status='ACTIVE' AND s.verification_status='VERIFIED' AND k.status='ACTIVE') AS op_ready,
                       s.status AS sup_status, s.verification_status AS sup_verif, k.status AS ctr_status
                FROM target t JOIN "Cruise" c USING(cruise_id)
                JOIN "SupplierContractOffering" o ON o.%s=t.definition_id
                JOIN "SupplierContract" k USING(contract_id)
                JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                WHERE (?::uuid IS NULL OR o.offering_id=?) AND (t.supplier_id IS NULL OR t.supplier_id=s.supplier_id)
                  AND t.ends_at>t.starts_at AND t.starts_at>=c.departure_datetime AND t.ends_at<=c.return_datetime
                  AND COALESCE(s.supplier_type,'') NOT IN ('INTERNAL_FLEET','INTERNAL_SHIP','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                  AND EXISTS (SELECT FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id AND p.capability=?)
                  AND o.cost_component IS NOT NULL
                  AND k.valid_from<=(t.starts_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND k.valid_to>=((t.ends_at - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND (o.ship_id IS NULL OR o.ship_id=c.ship_id)
                  AND (o.area_id IS NULL OR o.area_id=t.area_id)
                  AND (
                      (s.status='ACTIVE' AND s.verification_status='VERIFIED' AND k.status='ACTIVE')
                      OR (? AND k.status='DRAFT' AND k.signed_on IS NULL AND k.document_ref IS NULL
                          AND EXISTS (
                              SELECT 1 FROM "MasterDataSourceEvidence" e
                              WHERE e.source_kind='ESTIMATE'
                                AND (
                                    (e.entity_kind='PLAN_OFFER'
                                        AND md5('CASMS-V58-PLAN-OFFER:' || e.entity_code)::uuid = o.offering_id)
                                    OR (e.entity_kind='PLAN59_OFFER'
                                        AND COALESCE(c.planned_scope,'DOMESTIC')='DOMESTIC'
                                        AND md5('CASMS-V59-PLAN-OFFER:' || e.entity_code)::uuid = o.offering_id)
                                )
                          ))
                  )
                ORDER BY op_ready DESC, s.supplier_name,o.offering_code,o.offering_id
                """.formatted(kind.occurrenceSql, kind.column) + (lock ? " FOR SHARE OF o,k,s" : ""),
                (rs, row) -> {
                    boolean opReady = rs.getBoolean(15);
                    List<String> blockers = opReady ? List.of() : buildOperationalBlockers(
                            rs.getString(16), rs.getString(17), rs.getString(18));
                    return new ProgramOffering(new Eligible(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                            rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6),
                            rs.getBigDecimal(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(14),
                            rs.getObject(11, Integer.class), opReady, opReady ? "OPERATIONAL" : "ESTIMATE", blockers),
                            rs.getObject(12, java.time.OffsetDateTime.class),
                            rs.getObject(13, java.time.OffsetDateTime.class));
                }, occurrence, cruise, offering, offering, kind.capability, allowPlan);
    }

    private void requireQuantity(UUID cruise, UUID offering, BigDecimal quantity, Integer maximum) {
        if (maximum != null) {
            BigDecimal used = jdbc.queryForObject("""
                    SELECT COALESCE(sum(quantity),0) FROM "CruiseSupplyAssignment"
                    WHERE cruise_id=? AND offering_id=? AND status<>'CANCELLED'
                    """, BigDecimal.class, cruise, offering);
            if (used.add(quantity).compareTo(BigDecimal.valueOf(maximum)) > 0) {
                throw invalid("CRUISE_SUPPLY_QUANTITY_EXCEEDED", "Vượt định mức của offering trên chuyến.");
            }
        }
    }

    public record OfferingOption(UUID offeringId, String code, UUID supplierId, String supplierName,
                                 UUID stationId, BigDecimal unitCost, String currency, String unit,
                                 String costComponent, String engagementType, Integer maxQuantity,
                                 boolean selectable, boolean planningReady, boolean operationalReady,
                                 String dataOrigin, List<String> operationalBlockers) {
        public OfferingOption(UUID offeringId, String code, UUID supplierId, String supplierName,
                              UUID stationId, BigDecimal unitCost, String currency, String unit,
                              String costComponent, String engagementType, Integer maxQuantity,
                              boolean selectable) {
            this(offeringId, code, supplierId, supplierName, stationId, unitCost, currency, unit,
                    costComponent, engagementType, maxQuantity, selectable, true, true, "OPERATIONAL", List.of());
        }
    }

    @Transactional(readOnly = true)
    public List<OfferingOption> options(UUID cruise, UUID schedule, CasmsPrincipal actor) {
        return options(cruise, schedule, false, actor);
    }

    @Transactional(readOnly = true)
    public List<OfferingOption> options(UUID cruise, UUID schedule, boolean includePlanning, CasmsPrincipal actor) {
        if (!handoffs.asmAssigned(cruise, actor, true) || !handoffs.canChange(cruise)) throw forbidden();
        return eligibleOfferings(cruise, schedule, null, false, includePlanning).stream().map(item -> {
            UUID station = item.operationalReady() ? station(item) : null;
            boolean selectable = !item.operationalReady() || !"LONG_TERM".equals(item.engagement()) || station != null;
            return new OfferingOption(item.offering(), item.code(), item.supplier(), item.supplierName(), station,
                    item.unitCost(), item.currency(), item.unit(), item.component(), item.engagement(), item.maximum(),
                    selectable, true, item.operationalReady(), item.dataOrigin(), item.operationalBlockers());
        }).toList();
    }

    private UUID station(Eligible eligible) {
        if (!"LONG_TERM".equals(eligible.engagement())) return null;
        return suppliers.stations(eligible.supplier(), eligible.contract(), eligible.offering()).stream()
                .filter(item -> eligible.ship().equals(item.shipId()) && item.placementReady())
                .map(SupplierService.ServiceStation::stationId).findFirst().orElse(null);
    }

    private boolean isDraftCruise(UUID cruiseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"Cruise\" WHERE cruise_id=? AND status='DRAFT')",
                Boolean.class, cruiseId));
    }

    private List<String> buildOperationalBlockers(String supStatus, String supVerif, String ctrStatus) {
        List<String> b = new java.util.ArrayList<>();
        if (!"ACTIVE".equals(supStatus) || !"VERIFIED".equals(supVerif)) b.add("SUPPLIER_NOT_VERIFIED");
        if (!"ACTIVE".equals(ctrStatus)) b.add("SUPPLIER_CONTRACT_NOT_SIGNED");
        return List.copyOf(b);
    }

    private List<Eligible> eligibleOfferings(UUID cruise, UUID schedule, UUID offering, boolean lock, boolean includePlanning) {
        boolean allowPlan = includePlanning && isDraftCruise(cruise);
        return jdbc.query("""
                SELECT s.supplier_id,k.contract_id,c.ship_id,o.offering_id,o.offering_code,s.supplier_name,o.unit_cost,o.currency,o.unit,
                    o.cost_component,k.engagement_type,o.max_quantity,
                    (s.status='ACTIVE' AND s.verification_status='VERIFIED' AND k.status='ACTIVE') AS op_ready,
                    s.status AS sup_status, s.verification_status AS sup_verif, k.status AS ctr_status
                FROM "Cruise" c JOIN "ServiceSchedule" w USING(cruise_id)
                JOIN "Service" item ON item.service_id=w.service_id AND item.status='ACTIVE'
                JOIN "SupplierContractOffering" o ON o.service_id=w.service_id
                JOIN "SupplierContract" k USING(contract_id)
                JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                WHERE c.cruise_id=? AND w.service_schedule_id=? AND (?::uuid IS NULL OR o.offering_id=?)
                  AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL AND w.status<>'CANCELLED'
                  AND w.starts_at>=c.departure_datetime AND w.ends_at<=c.return_datetime
                  AND (w.supplier_id IS NULL OR w.supplier_id=s.supplier_id)
                  AND COALESCE(s.supplier_type,'') NOT IN ('INTERNAL_FLEET','INTERNAL_SHIP','UNRESOLVED_SOURCE','CASMS_SIMULATION_ONLY')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                  AND EXISTS (SELECT FROM "SupplierCapability" capability WHERE capability.supplier_id=s.supplier_id
                      AND capability.capability='ONBOARD_SERVICE')
                  AND k.engagement_type IS NOT NULL AND o.cost_component IS NOT NULL
                  AND k.valid_from<=(w.starts_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND k.valid_to>=((w.ends_at - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND c.ship_id IS NOT NULL AND (o.ship_id IS NULL OR o.ship_id=c.ship_id)
                  AND (
                      (s.status='ACTIVE' AND s.verification_status='VERIFIED' AND k.status='ACTIVE')
                      OR (? AND k.status='DRAFT' AND k.signed_on IS NULL AND k.document_ref IS NULL
                          AND EXISTS (
                              SELECT 1 FROM "MasterDataSourceEvidence" e
                              WHERE e.source_kind='ESTIMATE'
                                AND (
                                    (e.entity_kind='PLAN_OFFER'
                                        AND md5('CASMS-V58-PLAN-OFFER:' || e.entity_code)::uuid = o.offering_id)
                                    OR (e.entity_kind='PLAN59_OFFER'
                                        AND COALESCE(c.planned_scope,'DOMESTIC')='DOMESTIC'
                                        AND md5('CASMS-V59-PLAN-OFFER:' || e.entity_code)::uuid = o.offering_id)
                                )
                          ))
                  )
                ORDER BY op_ready DESC, s.supplier_name,o.offering_code,o.offering_id
                """ + (lock ? " FOR SHARE OF w,o,k,s" : ""), (rs, row) -> {
            boolean opReady = rs.getBoolean(13);
            List<String> blockers = opReady ? List.of() : buildOperationalBlockers(
                    rs.getString(14), rs.getString(15), rs.getString(16));
            return new Eligible(
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                    rs.getObject(4, UUID.class), rs.getString(5), rs.getString(6), rs.getBigDecimal(7),
                    rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getObject(12, Integer.class),
                    opReady, opReady ? "OPERATIONAL" : "ESTIMATE", blockers);
        }, cruise, schedule, offering, offering, allowPlan);
    }

    @Transactional
    public void cancel(UUID cruise, UUID schedule, CasmsPrincipal actor) {
        requireEdit(cruise, actor);
        List<UUID> cancelledIds = jdbc.queryForList("""
                UPDATE "CruiseSupplyAssignment" SET status='CANCELLED',revision=revision+1
                WHERE cruise_id=? AND service_schedule_id=? AND status='DRAFT'
                RETURNING assignment_id
                """, UUID.class, cruise, schedule);
        if (cancelledIds.size() != 1) {
            throw new ResourceNotFoundException("Draft service supply selection", schedule);
        }
        jdbc.update("""
                UPDATE "CruiseSupplierMenuItem" SET status='CANCELLED', revision=revision+1
                WHERE supply_assignment_id=? AND status<>'CANCELLED'
                """, cancelledIds.getFirst());
        jdbc.update("""
                UPDATE "ServiceSchedule" SET supplier_id=NULL, updated_at=now()
                WHERE service_schedule_id=? AND cruise_id=?
                """, schedule, cruise);
    }

    private void requireEdit(UUID cruise, CasmsPrincipal actor) {
        var status = jdbc.queryForList("""
                SELECT status::text FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, String.class, cruise).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruise));
        if (!"DRAFT".equals(status) || !handoffs.asmAssigned(cruise, actor, true) || !handoffs.canChange(cruise)) {
            throw forbidden();
        }
    }

    private BusinessException invalid(String code, String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }

    private BusinessException forbidden() {
        return new BusinessException(HttpStatus.FORBIDDEN, "CRUISE_SUPPLY_SCOPE_FORBIDDEN",
                "Tài khoản không có quyền xử lý nguồn cung trên chuyến hoặc chuyến đã qua bước ASM.");
    }

    public record InternalGuidanceResult(UUID activityId, boolean internalGuidanceSource, UUID responsibleUserId,
                                         BigDecimal price, String currencyCode) {}

    public record ActivitySupplyReadback(
            UUID activityId,
            boolean internalGuidanceAllowed,
            boolean internalGuidanceSource,
            UUID responsibleUserId,
            String responsibleUserName,
            UUID supplierId,
            UUID offeringId,
            UUID assignmentId,
            BigDecimal salePrice,
            String currencyCode,
            boolean eligible,
            String eligibilityBlocker,
            boolean canEdit) {}

    @Transactional(readOnly = true)
    public ActivitySupplyReadback activitySupplyReadback(UUID cruise, UUID activityId, CasmsPrincipal actor) {
        if (!handoffs.asmAssigned(cruise, actor, false) && !handoffs.coordinator(cruise, actor)) throw forbidden();
        var rows = jdbc.queryForList("""
                SELECT a.onboard_activity_id,
                       COALESCE(cat.internal_guidance_allowed, a.internal_guidance_allowed, false) AS ig_allowed,
                       COALESCE(a.internal_guidance_source, false) AS ig_source,
                       a.responsible_user_id,
                       COALESCE(NULLIF(btrim(e.full_name),''), u.username) AS responsible_name,
                       a.price, a.currency_code,
                       sa.assignment_id, sa.supplier_id, sa.offering_id,
                       EXISTS (
                           SELECT 1 FROM "CruiseStaff" cs
                           JOIN "User" cu ON cu.user_id=cs.user_id AND cu.status='ACTIVE'
                           WHERE cs.cruise_id=a.cruise_id AND cs.user_id=a.responsible_user_id AND cs.status='ACTIVE'
                             AND upper(cs.role_in_cruise) IN ('ONBOARD_STAFF','ACTIVITY_SERVICE_MANAGER','TOUR_GUIDE','PORT_COORDINATOR')
                             AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=cu.user_id AND ur.role='ADMIN')
                       ) AS staff_eligible
                FROM "OnboardActivity" a
                LEFT JOIN "OnboardActivity" cat ON cat.onboard_activity_id=a.source_activity_id AND cat.catalog_entry
                LEFT JOIN "User" u ON u.user_id=a.responsible_user_id
                LEFT JOIN "Employee" e ON e.user_id=a.responsible_user_id
                LEFT JOIN LATERAL (
                    SELECT x.assignment_id, x.supplier_id, x.offering_id
                    FROM "CruiseSupplyAssignment" x
                    WHERE x.cruise_id=a.cruise_id AND x.activity_id=a.onboard_activity_id AND x.status<>'CANCELLED'
                    ORDER BY x.created_at DESC LIMIT 1
                ) sa ON true
                WHERE a.onboard_activity_id=? AND a.cruise_id=? AND NOT a.catalog_entry AND a.status<>'CANCELLED'
                """, activityId, cruise);
        if (rows.isEmpty()) throw new ResourceNotFoundException("Onboard activity", activityId);
        var r = rows.getFirst();
        boolean igAllowed = Boolean.TRUE.equals(r.get("ig_allowed"));
        boolean igSource = Boolean.TRUE.equals(r.get("ig_source"));
        UUID respId = (UUID) r.get("responsible_user_id");
        String respName = r.get("responsible_name") == null ? null : String.valueOf(r.get("responsible_name"));
        UUID assignId = (UUID) r.get("assignment_id");
        UUID supId = (UUID) r.get("supplier_id");
        UUID offId = (UUID) r.get("offering_id");
        BigDecimal price = (BigDecimal) r.get("price");
        String currency = r.get("currency_code") == null ? "VND" : String.valueOf(r.get("currency_code")).trim();
        boolean staffOk = Boolean.TRUE.equals(r.get("staff_eligible"));

        String blocker = null;
        if (igSource) {
            if (!igAllowed) blocker = "V3_INTERNAL_GUIDANCE_NOT_ALLOWED";
            else if (assignId != null) blocker = "V3_INTERNAL_GUIDANCE_CONFLICT";
            else if (respId == null || !staffOk) blocker = "V3_INTERNAL_GUIDANCE_STAFF_INVALID";
            else if (price == null || price.signum() != 0) blocker = "V3_INTERNAL_GUIDANCE_PRICE_NOT_ZERO";
        } else if (assignId == null) {
            blocker = "V3_PROGRAM_SUPPLY_REQUIRED";
        }
        boolean canEdit = isDraftCruise(cruise) && handoffs.asmAssigned(cruise, actor, true) && handoffs.canChange(cruise);
        return new ActivitySupplyReadback(
                activityId, igAllowed, igSource, respId, respName,
                supId, offId, assignId, price, currency,
                blocker == null, blocker, canEdit);
    }

    @Transactional
    public InternalGuidanceResult configureInternalGuidance(UUID cruise, UUID activityId, UUID responsibleUserId,
                                                            CasmsPrincipal actor) {
        requireEdit(cruise, actor);
        var rows = jdbc.queryForList("""
                SELECT a.onboard_activity_id, a.source_activity_id,
                       COALESCE(cat.internal_guidance_allowed, false) AS allowed
                FROM "OnboardActivity" a
                LEFT JOIN "OnboardActivity" cat ON cat.onboard_activity_id=a.source_activity_id AND cat.catalog_entry
                WHERE a.onboard_activity_id=? AND a.cruise_id=? AND NOT a.catalog_entry AND a.status<>'CANCELLED'
                """, activityId, cruise);
        if (rows.isEmpty()) throw new ResourceNotFoundException("Onboard activity", activityId);
        if (!Boolean.TRUE.equals(rows.getFirst().get("allowed"))) {
            throw invalid("V3_INTERNAL_GUIDANCE_NOT_ALLOWED",
                    "Hoạt động danh mục chưa được bật internal_guidance_allowed.");
        }
        boolean staffAssigned = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseStaff" cs
                    JOIN "User" u ON u.user_id=cs.user_id AND u.status='ACTIVE'
                    WHERE cs.cruise_id=? AND cs.user_id=? AND cs.status='ACTIVE'
                      AND upper(cs.role_in_cruise) IN ('ONBOARD_STAFF','ACTIVITY_SERVICE_MANAGER','TOUR_GUIDE','PORT_COORDINATOR')
                      AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ADMIN')
                )
                """, Boolean.class, cruise, responsibleUserId));
        if (!staffAssigned) {
            throw invalid("V3_INTERNAL_GUIDANCE_STAFF_REQUIRED",
                    "Nhân viên hướng dẫn nội bộ phải là nhân viên công ty đã được CRM phân công vào chuyến.");
        }
        jdbc.update("""
                UPDATE "CruiseSupplyAssignment" SET status='CANCELLED', revision=revision+1
                WHERE cruise_id=? AND activity_id=? AND status='DRAFT'
                """, cruise, activityId);
        jdbc.update("""
                UPDATE "OnboardActivity"
                SET internal_guidance_source=true, responsible_user_id=?, price=0, currency_code='VND', updated_at=now()
                WHERE onboard_activity_id=? AND cruise_id=?
                """, responsibleUserId, activityId, cruise);
        return new InternalGuidanceResult(activityId, true, responsibleUserId, BigDecimal.ZERO, "VND");
    }

    @Transactional
    public void inheritLongTermStations(UUID requestId, UUID cruiseId) {
        if (requestId == null || cruiseId == null) return;
        var stations = jdbc.queryForList("""
                SELECT DISTINCT a.assignment_id, COALESCE(a.service_id, ss.service_id) AS service_id,
                       st.area_id, st.terminal_id, ea.deck_id
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                JOIN "SupplierServiceStation" st ON st.station_id=a.station_id AND st.active
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id AND st.ship_id=c.ship_id
                JOIN "StaffingV2EligibleArea" ea ON ea.cruise_id=c.cruise_id AND ea.area_id=st.area_id
                JOIN "StaffingAreaPos" ap ON ap.cruise_id=c.cruise_id AND ap.area_id=st.area_id AND ap.terminal_id=st.terminal_id
                JOIN "PosTerminal" t ON t.terminal_id=st.terminal_id AND 'SERVICE_READ'=ANY(t.permissions)
                WHERE a.cruise_id=? AND a.status<>'CANCELLED'
                  AND a.engagement_type_snapshot='LONG_TERM'
                  AND COALESCE(a.service_id, ss.service_id) IS NOT NULL
                  AND a.station_id IS NOT NULL
                """, cruiseId);
        for (var row : stations) {
            UUID assignmentId = (UUID) row.get("assignment_id");
            UUID serviceId = (UUID) row.get("service_id");
            UUID areaId = (UUID) row.get("area_id");
            UUID terminalId = (UUID) row.get("terminal_id");
            UUID deckId = (UUID) row.get("deck_id");
            // Always bind exact area_id & terminal_id onto this specific supply assignment
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment"
                    SET area_id=?, terminal_id=?
                    WHERE assignment_id=? AND (area_id IS DISTINCT FROM ? OR terminal_id IS DISTINCT FROM ?)
                    """, areaId, terminalId, assignmentId, areaId, terminalId);
            jdbc.update("""
                    INSERT INTO "StaffingActiveArea" (request_id, area_id, terminal_id)
                    VALUES (?, ?, ?)
                    ON CONFLICT (request_id, area_id) DO NOTHING
                    """, requestId, areaId, terminalId);
            jdbc.update("""
                    INSERT INTO "StaffingServicePlacement" (request_id, service_id, area_id)
                    VALUES (?, ?, ?)
                    ON CONFLICT (request_id, service_id) DO NOTHING
                    """, requestId, serviceId, areaId);
            jdbc.update("""
                    INSERT INTO "StaffingServicePlacement" (request_id, service_id, area_id)
                    VALUES (?, ?, ?)
                    ON CONFLICT (request_id, service_id) DO NOTHING
                    """, requestId, serviceId, areaId);
            if (deckId != null) {
                jdbc.update("""
                        INSERT INTO "DeckServiceAssignment" (assignment_id, deck_id, service_id, created_at)
                        VALUES (gen_random_uuid(), ?, ?, now())
                        ON CONFLICT (deck_id, service_id) DO NOTHING
                        """, deckId, serviceId);
            }
            jdbc.update("""
                    INSERT INTO "AreaServiceAssignment" (assignment_id, area_object_id, service_id, enabled, inherit_permissions)
                    VALUES (gen_random_uuid(), ?, ?, true, true)
                    ON CONFLICT (area_object_id, service_id) DO UPDATE SET enabled=true, inherit_permissions=true
                    """, areaId, serviceId);
        }
    }
}
