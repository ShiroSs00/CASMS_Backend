package com.casms.activity.service;

import com.casms.activity.dto.request.SupplierRequest;
import com.casms.activity.dto.request.SupplierVerificationRequest;
import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;

import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@Transactional
public class SupplierService {

    private final SupplierRepository supplierRepository;
    private final ShoreExcursionRepository shoreExcursionRepository;

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public enum Engagement { LONG_TERM, SHORT_TERM }
    public enum Capability { SHORE_TOUR, ONBOARD_SERVICE, ONBOARD_ACTIVITY, CREW_SUPPLY,
        HOUSEKEEPING_CREW, INSURANCE, INTERNAL_SHIP, UNCLASSIFIED }

    public record Classification(UUID supplierId, String supplierName, String status,
                                 String verificationStatus, Engagement engagementType,
                                 List<String> capabilities, String supplierGroup,
                                 boolean groupLocked, List<String> groupLockReasons) {
        public Classification(UUID supplierId, String supplierName, String status,
                              String verificationStatus, Engagement engagementType,
                              List<String> capabilities) {
            this(supplierId, supplierName, status, verificationStatus, engagementType, capabilities,
                    deriveSupplierGroup(capabilities), false, List.of());
        }
    }

    private static final String EXTERNAL_SUPPLIER = """
             AND COALESCE(s.supplier_type, '') NOT IN ('UNRESOLVED_SOURCE', 'INTERNAL_SHIP', 'INTERNAL_FLEET', 'CASMS_SIMULATION_ONLY')
             AND NOT EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
            """;

    public List<Classification> classifications(Capability capability, Engagement engagement) {
        return classifications(null, capability, engagement);
    }

    public List<Classification> classificationsInsuranceEligible(Engagement engagement) {
        return classifications(null, Capability.INSURANCE, engagement).stream()
                .filter(c -> "ACTIVE".equals(c.status()) && "VERIFIED".equals(c.verificationStatus()))
                .toList();
    }

    @Transactional(Transactional.TxType.SUPPORTS)
    public List<Supplier> listInsuranceEligible() {
        List<UUID> ids = jdbc.queryForList("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                """ + EXTERNAL_SUPPLIER + " ORDER BY s.supplier_name, s.supplier_id", UUID.class);
        if (ids.isEmpty()) return List.of();
        java.util.Map<UUID, Supplier> byId = new java.util.HashMap<>();
        supplierRepository.findAllById(ids).forEach(s -> byId.put(s.getSupplierId(), s));
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    @Transactional(Transactional.TxType.SUPPORTS)
    public boolean isInsuranceEligible(UUID supplierId) {
        return supplierId != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "Supplier" s
                    WHERE s.supplier_id=? AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                      AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                """ + EXTERNAL_SUPPLIER + ")", Boolean.class, supplierId));
    }

    private List<Classification> classifications(UUID supplierId, Capability capability, Engagement engagement) {
        return jdbc.query("""
                SELECT s.supplier_id,s.supplier_name,s.status,s.verification_status,s.engagement_type,
                    ARRAY(SELECT c.capability FROM "SupplierCapability" c
                          WHERE c.supplier_id=s.supplier_id ORDER BY c.capability)
                FROM "Supplier" s WHERE (?::uuid IS NULL OR s.supplier_id=?)
                  AND (?::text IS NULL OR s.engagement_type=?)
                  AND (?::text IS NULL OR EXISTS (SELECT 1 FROM "SupplierCapability" c
                       WHERE c.supplier_id=s.supplier_id AND c.capability=?))
                """ + EXTERNAL_SUPPLIER + " ORDER BY s.supplier_name,s.supplier_id", (rs, row) -> {
                    UUID sid = rs.getObject(1, UUID.class);
                    String type = rs.getString(5);
                    List<String> caps = java.util.Arrays.asList((String[]) rs.getArray(6).getArray());
                    String group = deriveSupplierGroup(caps);
                    List<String> lockReasons = findSupplierGroupLockReasons(sid, group);
                    return new Classification(sid, rs.getString(2), rs.getString(3),
                            rs.getString(4), type == null ? null : Engagement.valueOf(type),
                            caps, group, !lockReasons.isEmpty(), lockReasons);
                }, supplierId, supplierId, engagement == null ? null : engagement.name(),
                engagement == null ? null : engagement.name(), capability == null ? null : capability.name(),
                capability == null ? null : capability.name());
    }

    public record CapabilityBlocker(
            String capability,
            String entityType,
            String entityId,
            String code,
            String status,
            String category,
            String recommendedAction) {}

    private static String capabilityGroup(Capability cap) {
        return switch (cap) {
            case ONBOARD_SERVICE, ONBOARD_ACTIVITY, SHORE_TOUR -> "SERVICE_ACTIVITY";
            case CREW_SUPPLY, HOUSEKEEPING_CREW -> "STAFFING";
            case INSURANCE -> "INSURANCE";
            default -> "OTHER";
        };
    }

    private static String deriveSupplierGroup(java.util.Collection<String> caps) {
        if (caps == null || caps.isEmpty()) return "UNCLASSIFIED";
        boolean hasIns = caps.contains("INSURANCE");
        boolean hasStaff = caps.contains("CREW_SUPPLY") || caps.contains("HOUSEKEEPING_CREW");
        boolean hasSvc = caps.contains("ONBOARD_SERVICE") || caps.contains("ONBOARD_ACTIVITY") || caps.contains("SHORE_TOUR");
        if (hasIns && !hasStaff && !hasSvc) return "INSURANCE";
        if (hasStaff && !hasIns && !hasSvc) return "STAFFING";
        if (hasSvc && !hasIns && !hasStaff) return "SERVICE_ACTIVITY";
        return "UNCLASSIFIED";
    }

    private long countRows(String sql, Object... args) {
        Long val = jdbc.queryForObject(sql, Long.class, args);
        return val == null ? 0L : val;
    }

    private List<String> findSupplierGroupLockReasons(UUID supplierId, String currentGroup) {
        List<String> reasons = new java.util.ArrayList<>();
        if (countRows("SELECT COUNT(*) FROM \"SupplierContract\" WHERE supplier_id=?", supplierId) > 0) {
            reasons.add("HAS_SUPPLIER_CONTRACTS");
        }
        if ("SERVICE_ACTIVITY".equals(currentGroup) || "UNCLASSIFIED".equals(currentGroup)) {
            if (countRows("""
                    SELECT COUNT(*) FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id = o.contract_id
                    WHERE k.supplier_id=? AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL OR o.excursion_id IS NOT NULL)
                    """, supplierId) > 0) {
                reasons.add("HAS_SERVICE_ACTIVITY_OFFERINGS");
            }
            if (countRows("SELECT COUNT(*) FROM \"SupplierMenu\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_SUPPLIER_MENUS");
            }
            if (countRows("""
                    SELECT COUNT(*) FROM "SupplierMenuProgramItem" mpi
                    JOIN "SupplierMenu" m ON m.menu_id = mpi.menu_id
                    WHERE m.supplier_id=?
                    """, supplierId) > 0) {
                reasons.add("HAS_SUPPLIER_MENU_PROGRAM_ITEMS");
            }
            if (countRows("SELECT COUNT(*) FROM \"ShoreExcursion\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_SHORE_EXCURSION_LINKS");
            }
            if (countRows("""
                    SELECT COUNT(*) FROM "SupplierServiceStation" st
                    JOIN "SupplierContractOffering" o ON o.offering_id = st.offering_id
                    JOIN "SupplierContract" k ON k.contract_id = o.contract_id
                    WHERE k.supplier_id=?
                    """, supplierId) > 0) {
                reasons.add("HAS_SERVICE_STATIONS");
            }
            if (countRows("SELECT COUNT(*) FROM \"ServiceSchedule\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_SERVICE_SCHEDULES");
            }
        }
        if ("STAFFING".equals(currentGroup) || "UNCLASSIFIED".equals(currentGroup)) {
            if (countRows("""
                    SELECT COUNT(*) FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id = o.contract_id
                    WHERE k.supplier_id=? AND o.workforce_position IS NOT NULL
                    """, supplierId) > 0) {
                reasons.add("HAS_STAFFING_OFFERINGS");
            }
            if (countRows("SELECT COUNT(*) FROM \"SupplierWorkforceTeam\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_WORKFORCE_TEAMS");
            }
            if (countRows("SELECT COUNT(*) FROM \"SupplierWorkforceMember\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_WORKFORCE_ROSTER");
            }
        }
        if ("INSURANCE".equals(currentGroup) || "UNCLASSIFIED".equals(currentGroup)) {
            if (countRows("SELECT COUNT(*) FROM \"InsuranceReferencePlan\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_INSURANCE_REFERENCE_PLANS");
            }
            if (countRows("SELECT COUNT(*) FROM \"CruiseInsuranceSelection\" WHERE supplier_id=?", supplierId) > 0) {
                reasons.add("HAS_CRUISE_INSURANCE_SELECTIONS");
            }
        }
        if (countRows("SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE supplier_id=?", supplierId) > 0) {
            reasons.add("HAS_CRUISE_SUPPLY_ASSIGNMENTS");
        }
        return List.copyOf(reasons);
    }

    private String detectHistoricalDataGroup(UUID supplierId) {
        if (countRows("SELECT COUNT(*) FROM \"InsuranceReferencePlan\" WHERE supplier_id=?", supplierId) > 0
                || countRows("SELECT COUNT(*) FROM \"CruiseInsuranceSelection\" WHERE supplier_id=?", supplierId) > 0) {
            return "INSURANCE";
        }
        if (countRows("SELECT COUNT(*) FROM \"SupplierWorkforceTeam\" WHERE supplier_id=?", supplierId) > 0
                || countRows("SELECT COUNT(*) FROM \"SupplierWorkforceMember\" WHERE supplier_id=?", supplierId) > 0
                || countRows("""
                        SELECT COUNT(*) FROM "SupplierContractOffering" o
                        JOIN "SupplierContract" k ON k.contract_id = o.contract_id
                        WHERE k.supplier_id=? AND o.workforce_position IS NOT NULL
                        """, supplierId) > 0) {
            return "STAFFING";
        }
        if (countRows("SELECT COUNT(*) FROM \"SupplierMenu\" WHERE supplier_id=?", supplierId) > 0
                || countRows("SELECT COUNT(*) FROM \"ShoreExcursion\" WHERE supplier_id=?", supplierId) > 0
                || countRows("SELECT COUNT(*) FROM \"ServiceSchedule\" WHERE supplier_id=?", supplierId) > 0
                || countRows("""
                        SELECT COUNT(*) FROM "SupplierContractOffering" o
                        JOIN "SupplierContract" k ON k.contract_id = o.contract_id
                        WHERE k.supplier_id=? AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL OR o.excursion_id IS NOT NULL)
                        """, supplierId) > 0) {
            return "SERVICE_ACTIVITY";
        }
        return null;
    }

    public Classification classify(UUID supplierId, Engagement engagement, java.util.Set<Capability> capabilities) {
        if (capabilities == null || capabilities.isEmpty()
                || capabilities.contains(Capability.INTERNAL_SHIP)
                || capabilities.contains(Capability.UNCLASSIFIED)) {
            throw new com.casms.common.exception.BusinessException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "SUPPLIER_CAPABILITY_INVALID", "Chọn năng lực cung ứng bên ngoài đã xác định.");
        }
        java.util.Set<String> groups = capabilities.stream()
                .map(SupplierService::capabilityGroup)
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        if (groups.size() > 1) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "SUPPLIER_CAPABILITY_GROUP_CONFLICT",
                    "Không thể kết hợp các nhóm năng lực độc quyền (SERVICE_ACTIVITY, STAFFING, INSURANCE) trên cùng một nhà cung cấp.",
                    java.util.Map.of(
                            "groups", List.copyOf(groups),
                            "capabilities", capabilities.stream().map(Enum::name).sorted().toList()));
        }
        jdbc.query("""
                SELECT s.supplier_id FROM "Supplier" s WHERE s.supplier_id=?
                """ + EXTERNAL_SUPPLIER + " FOR UPDATE", (rs, row) -> rs.getObject(1, UUID.class), supplierId)
                .stream().findFirst().orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException(
                        "External supplier", supplierId));

        var existingCaps = jdbc.queryForList(
                "SELECT capability FROM \"SupplierCapability\" WHERE supplier_id=? ORDER BY capability", String.class, supplierId);
        var desiredCaps = capabilities.stream().map(Enum::name).collect(java.util.stream.Collectors.toSet());
        String currentGroup = deriveSupplierGroup(existingCaps);
        String desiredGroup = groups.iterator().next();

        // Enforce supplier group lock: cannot switch to a different exclusive group once business/historical data exists
        if (!"UNCLASSIFIED".equals(currentGroup) && !currentGroup.equals(desiredGroup)) {
            List<String> lockReasons = findSupplierGroupLockReasons(supplierId, currentGroup);
            if (!lockReasons.isEmpty()) {
                throw new com.casms.common.exception.BusinessException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "SUPPLIER_GROUP_LOCKED",
                        "Không thể chuyển nhóm nhà cung cấp từ " + currentGroup + " sang " + desiredGroup
                                + " vì đã phát sinh dữ liệu nghiệp vụ hoặc dữ liệu lịch sử thuộc nhóm hiện tại.",
                        java.util.Map.of(
                                "currentGroup", currentGroup,
                                "requestedGroup", desiredGroup,
                                "groupLocked", true,
                                "groupLockReasons", lockReasons));
            }
        } else if ("UNCLASSIFIED".equals(currentGroup)) {
            String historicalGroup = detectHistoricalDataGroup(supplierId);
            if (historicalGroup != null && !historicalGroup.equals(desiredGroup)) {
                List<String> lockReasons = findSupplierGroupLockReasons(supplierId, historicalGroup);
                throw new com.casms.common.exception.BusinessException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "SUPPLIER_GROUP_LOCKED",
                        "Nhà cung cấp đã có dữ liệu lịch sử thuộc nhóm " + historicalGroup
                                + ", không thể phân loại sang nhóm " + desiredGroup + ".",
                        java.util.Map.of(
                                "currentGroup", historicalGroup,
                                "requestedGroup", desiredGroup,
                                "groupLocked", true,
                                "groupLockReasons", lockReasons));
            }
        }

        // Validate all removed capabilities BEFORE mutating engagement_type or capabilities
        List<CapabilityBlocker> allBlockers = new java.util.ArrayList<>();
        java.util.Set<String> blockedCaps = new java.util.LinkedHashSet<>();
        for (String oldCap : existingCaps) {
            if (!desiredCaps.contains(oldCap)) {
                List<CapabilityBlocker> capBlockers = findCapabilityBlockers(supplierId, oldCap);
                if (!capBlockers.isEmpty()) {
                    blockedCaps.add(oldCap);
                    allBlockers.addAll(capBlockers);
                }
            }
        }
        if (!allBlockers.isEmpty()) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "SUPPLIER_CAPABILITY_IN_USE",
                    "Không thể gỡ năng lực " + String.join(", ", blockedCaps)
                            + " vì còn " + allBlockers.size() + " đối tượng đang liên kết.",
                    java.util.Map.of(
                            "blockedCapabilities", List.copyOf(blockedCaps),
                            "blockerCount", allBlockers.size(),
                            "blockers", List.copyOf(allBlockers)));
        }

        jdbc.update("""
                UPDATE "Supplier" SET engagement_type=?, updated_at=now() WHERE supplier_id=?
                """, engagement.name(), supplierId);
        jdbc.update("""
                DELETE FROM "SupplierCapability" WHERE supplier_id=?
                """, supplierId);
        for (var capability : capabilities) {
            jdbc.update("""
                    INSERT INTO "SupplierCapability" (supplier_id,capability) VALUES (?,?)
                    """, supplierId, capability.name());
        }
        return classifications(supplierId, null, null).getFirst();
    }

    public record Contract(UUID contractId, String code, int version, String status, Engagement engagementType,
                           java.time.LocalDate validFrom, java.time.LocalDate validTo, String terms,
                           UUID previousContractId, java.time.LocalDate signedOn, String documentRef) {}
    public record ContractDraft(String code, Engagement engagementType, java.time.LocalDate validFrom,
                                java.time.LocalDate validTo, String terms) {}
    public record Offering(UUID offeringId, String code, UUID serviceId, UUID activityId, UUID excursionId,
                           String workforcePosition, UUID shipId, UUID areaId, String unit,
                           java.math.BigDecimal unitCost, String currency, Integer maxQuantity, String terms,
                           CostComponent costComponent, FulfillmentMode fulfillmentMode,
                           boolean menuGoodsIncludedInContract) {
        public Offering(UUID offeringId, String code, UUID serviceId, UUID activityId, UUID excursionId,
                        String workforcePosition, UUID shipId, UUID areaId, String unit,
                        java.math.BigDecimal unitCost, String currency, Integer maxQuantity, String terms,
                        CostComponent costComponent) {
            this(offeringId, code, serviceId, activityId, excursionId, workforcePosition, shipId, areaId,
                    unit, unitCost, currency, maxQuantity, terms, costComponent, FulfillmentMode.SERVICE_ONLY, false);
        }
        public Offering(UUID offeringId, String code, UUID serviceId, UUID activityId, UUID excursionId,
                        String workforcePosition, UUID shipId, UUID areaId, String unit,
                        java.math.BigDecimal unitCost, String currency, Integer maxQuantity, String terms,
                        CostComponent costComponent, FulfillmentMode fulfillmentMode) {
            this(offeringId, code, serviceId, activityId, excursionId, workforcePosition, shipId, areaId,
                    unit, unitCost, currency, maxQuantity, terms, costComponent, fulfillmentMode, false);
        }
    }
    public enum CostComponent { ALL_IN, DIRECT_NON_LABOR }
    public enum Currency { VND, USD }
    public enum FulfillmentMode { SERVICE_ONLY, MENU_ONLY, HYBRID }

    private static final String CONTRACT_FIELDS =
            "contract_id,contract_code,version,status,engagement_type,valid_from,valid_to,terms,previous_contract_id,signed_on,document_ref";
    private static final String OFFERING_FIELDS = """
            offering_id,offering_code,service_id,activity_id,excursion_id,workforce_position,
            ship_id,area_id,unit,unit_cost,currency,max_quantity,terms,cost_component,fulfillment_mode,
            menu_goods_included_in_contract
            """;

    private Contract mapContract(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        String engagement = rs.getString(5);
        return new Contract(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getString(4),
                engagement == null ? null : Engagement.valueOf(engagement),
                rs.getObject(6, java.time.LocalDate.class), rs.getObject(7, java.time.LocalDate.class), rs.getString(8),
                rs.getObject(9, UUID.class), rs.getObject(10, java.time.LocalDate.class), rs.getString(11));
    }

    private Offering mapOffering(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        String component = rs.getString(14);
        String fm = rs.getString(15);
        return new Offering(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getString(6),
                rs.getObject(7, UUID.class), rs.getObject(8, UUID.class), rs.getString(9), rs.getBigDecimal(10),
                rs.getString(11), rs.getObject(12, Integer.class), rs.getString(13),
                component == null ? null : CostComponent.valueOf(component),
                fm == null ? FulfillmentMode.SERVICE_ONLY : FulfillmentMode.valueOf(fm),
                rs.getBoolean(16));
    }

    public List<Contract> contracts(UUID supplierId) {
        requireExternalSupplier(supplierId, false);
        return jdbc.query("SELECT " + CONTRACT_FIELDS + " " + """
                FROM "SupplierContract" WHERE supplier_id=? ORDER BY contract_code,version DESC
                """, this::mapContract, supplierId);
    }

    private void requireNotPureInsuranceForContract(UUID supplierId) {
        boolean pureIns = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "SupplierCapability" WHERE supplier_id=? AND capability='INSURANCE')
                   AND NOT EXISTS (SELECT 1 FROM "SupplierCapability" WHERE supplier_id=? AND capability<>'INSURANCE')
                """, Boolean.class, supplierId, supplierId));
        if (pureIns) {
            throw invalidSupply("INSURANCE_SUPPLIER_CONTRACT_NOT_APPLICABLE",
                    "Nhà cung cấp bảo hiểm quản lý danh mục gói bảo hiểm trực tiếp, không tạo hợp đồng cung ứng thông thường.");
        }
    }

    public Contract createContract(UUID supplierId, ContractDraft input, UUID actorId) {
        requireExternalSupplier(supplierId, true);
        requireNotPureInsuranceForContract(supplierId);
        if (input.validTo().isBefore(input.validFrom())) {
            throw invalidSupply("SUPPLIER_CONTRACT_DATES_INVALID", "Ngày kết thúc phải từ ngày bắt đầu trở đi.");
        }
        return jdbc.query("""
                INSERT INTO "SupplierContract" (supplier_id,contract_code,engagement_type,valid_from,valid_to,terms,created_by)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT (supplier_id,contract_code,version) DO NOTHING RETURNING
                """ + CONTRACT_FIELDS, this::mapContract, supplierId, input.code().strip(), input.engagementType().name(),
                input.validFrom(), input.validTo(), input.terms(), actorId).stream().findFirst()
                .orElseThrow(() -> supplyConflict("SUPPLIER_CONTRACT_CODE_EXISTS", "Mã hợp đồng đã tồn tại."));
    }

    public Contract activateContract(UUID supplierId, UUID contractId, java.time.LocalDate signedOn, String documentRef) {
        requireExternalSupplier(supplierId, true);
        requireNotPureInsuranceForContract(supplierId);
        Contract contract = lockedContract(supplierId, contractId);
        if (!"DRAFT".equals(contract.status())) {
            throw supplyConflict("SUPPLIER_CONTRACT_IMMUTABLE", "Chỉ kích hoạt hợp đồng nháp.");
        }
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        if (signedOn.isAfter(today) || contract.validTo().isBefore(today)
                || signedOn.isAfter(contract.validTo())) {
            throw invalidSupply("SUPPLIER_CONTRACT_DATES_INVALID", "Ngày ký và thời hạn hợp đồng không hợp lệ.");
        }
        if (contract.engagementType() == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "Supplier" WHERE supplier_id=?
                    AND status='ACTIVE' AND verification_status='VERIFIED')
                AND EXISTS (SELECT FROM "SupplierContractOffering" WHERE contract_id=?)
                AND NOT EXISTS (SELECT FROM "SupplierContractOffering" o
                    WHERE o.contract_id=? AND (o.cost_component IS NULL OR NOT EXISTS (
                        SELECT FROM "SupplierCapability" c WHERE c.supplier_id=? AND
                          ((o.service_id IS NOT NULL AND c.capability='ONBOARD_SERVICE')
                           OR (o.activity_id IS NOT NULL AND c.capability='ONBOARD_ACTIVITY')
                           OR (o.excursion_id IS NOT NULL AND c.capability='SHORE_TOUR')
                           OR (o.workforce_position IS NOT NULL AND c.capability IN ('CREW_SUPPLY','HOUSEKEEPING_CREW'))))))
                """, Boolean.class, supplierId, contractId, contractId, supplierId))) {
            throw invalidSupply("SUPPLIER_CONTRACT_NOT_READY",
                    "Cần nhà cung cấp đã xác minh và đang hoạt động, loại cung ứng và offering có loại giá vốn.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "SupplierContract" WHERE supplier_id=? AND contract_code=?
                    AND contract_id<>? AND status='ACTIVE' AND valid_from<=? AND valid_to>=?)
                """, Boolean.class, supplierId, contract.code(), contractId, contract.validTo(), contract.validFrom()))) {
            throw supplyConflict("SUPPLIER_CONTRACT_PERIOD_OVERLAP", "Thời hạn trùng phiên bản đã kích hoạt.");
        }
        return jdbc.queryForObject("""
                UPDATE "SupplierContract" SET status='ACTIVE',signed_on=?,document_ref=?
                WHERE supplier_id=? AND contract_id=? RETURNING
                """ + CONTRACT_FIELDS, this::mapContract, signedOn, documentRef.strip(), supplierId, contractId);
    }

    public Contract renewContract(UUID supplierId, UUID contractId, ContractDraft input, UUID actorId) {
        requireExternalSupplier(supplierId, true);
        requireNotPureInsuranceForContract(supplierId);
        Contract prior = lockedContract(supplierId, contractId);
        if (!List.of("ACTIVE","EXPIRED").contains(prior.status())) {
            throw supplyConflict("SUPPLIER_CONTRACT_RENEWAL_INVALID", "Chỉ gia hạn phiên bản đã kích hoạt hoặc hết hạn.");
        }
        Integer latest = jdbc.queryForObject("""
                SELECT max(version) FROM "SupplierContract" WHERE supplier_id=? AND contract_code=?
                """, Integer.class, supplierId, prior.code());
        if (!Objects.equals(latest, prior.version())) {
            throw supplyConflict("SUPPLIER_CONTRACT_RENEWAL_INVALID", "Chỉ gia hạn từ phiên bản mới nhất.");
        }
        if (!input.validFrom().isAfter(prior.validTo()) || input.validTo().isBefore(input.validFrom())) {
            throw invalidSupply("SUPPLIER_CONTRACT_DATES_INVALID", "Thời hạn gia hạn phải bắt đầu sau phiên bản trước.");
        }
        return jdbc.queryForObject("""
                INSERT INTO "SupplierContract" (supplier_id,contract_code,version,previous_contract_id,
                    engagement_type,valid_from,valid_to,terms,created_by)
                VALUES (?,?,?,?,?,?,?,?,?) RETURNING
                """ + CONTRACT_FIELDS, this::mapContract, supplierId, prior.code(), prior.version()+1,
                prior.contractId(), input.engagementType().name(), input.validFrom(), input.validTo(),
                input.terms(), actorId);
    }

    private Contract lockedContract(UUID supplierId, UUID contractId) {
        return jdbc.query("SELECT " + CONTRACT_FIELDS + " " + """
                 FROM "SupplierContract" WHERE supplier_id=? AND contract_id=? FOR UPDATE
                """, this::mapContract, supplierId, contractId).stream().findFirst()
                .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("SupplierContract", contractId));
    }

    private static final java.util.Set<String> CREW_POSITIONS = java.util.Set.of(
            "CAPTAIN", "CHIEF_OFFICER", "CHIEF_ENGINEER", "SECOND_OFFICER", "ENGINEER",
            "DECK_OFFICER", "DECK_CREW", "BOSUN", "SAFETY_OFFICER", "NAVIGATION_OFFICER", "CREW");
    private static final java.util.Set<String> HOUSEKEEPING_POSITIONS =
            java.util.Set.of("HOUSEKEEPING", "HOUSEKEEPING_SUPERVISOR", "LAUNDRY");
    public static final java.util.Set<String> ALLOWED_WORKFORCE_POSITIONS = java.util.Set.of(
            "CAPTAIN", "CHIEF_OFFICER", "CHIEF_ENGINEER", "SECOND_OFFICER", "ENGINEER",
            "DECK_OFFICER", "DECK_CREW", "BOSUN", "SAFETY_OFFICER", "NAVIGATION_OFFICER", "CREW",
            "HOUSEKEEPING", "HOUSEKEEPING_SUPERVISOR", "LAUNDRY");
    public static final java.util.Set<String> ALLOWED_UNITS = java.util.Set.of(
            "SESSION", "HOUR", "DAY", "TRIP", "PERSON", "PERSON_DAY", "PERSON_TRIP",
            "TEAM_DAY", "TEAM_TRIP", "GUEST", "PORTION", "ITEM", "PACKAGE", "CABIN_NIGHT", "TOUR", "MEAL");

    private record ValidatedOffering(
            String unit, String currency, String workforcePosition, FulfillmentMode fulfillmentMode) {}

    public void validateOfferingForExternal(UUID supplierId, Offering input) {
        validateOfferingInput(supplierId, input);
    }

    private ValidatedOffering validateOfferingInput(UUID supplierId, Offering input) {
        if (input == null) {
            throw invalidSupply("SUPPLIER_OFFERING_INVALID", "Thiếu dữ liệu phạm vi cung ứng.");
        }
        if (java.util.stream.Stream.of(input.serviceId(), input.activityId(), input.excursionId(), input.workforcePosition())
                .filter(Objects::nonNull).count() != 1 || input.workforcePosition() != null && input.workforcePosition().isBlank()) {
            throw invalidSupply("SUPPLIER_OFFERING_TARGET_INVALID", "Chọn đúng một đối tượng cung ứng.");
        }
        String normalizedUnit = input.unit() == null ? "" : input.unit().strip().toUpperCase(Locale.ROOT);
        if (normalizedUnit.isEmpty() || !ALLOWED_UNITS.contains(normalizedUnit)) {
            throw invalidSupply("SUPPLIER_OFFERING_UNIT_INVALID",
                    "Đơn vị tính (unit) không hợp lệ: " + input.unit());
        }
        if (input.unitCost() == null || input.unitCost().signum() < 0) {
            throw invalidSupply("SUPPLIER_OFFERING_COST_INVALID", "Đơn giá vốn (unitCost) phải >= 0 và không được để trống.");
        }
        String normalizedCurrency = input.currency() == null ? "" : input.currency().strip().toUpperCase(Locale.ROOT);
        if (!java.util.Set.of("VND", "USD").contains(normalizedCurrency)) {
            throw invalidSupply("SUPPLIER_OFFERING_CURRENCY_INVALID", "Đơn vị tiền tệ phải là VND hoặc USD.");
        }
        if (input.maxQuantity() != null && input.maxQuantity() <= 0) {
            throw invalidSupply("SUPPLIER_OFFERING_QUANTITY_INVALID", "Hạn mức (maxQuantity) phải > 0.");
        }
        if (input.costComponent() == null) {
            throw invalidSupply("SUPPLIER_OFFERING_COST_COMPONENT_INVALID", "Thiếu costComponent (ALL_IN hoặc DIRECT_NON_LABOR).");
        }
        String normalizedWp = null;
        String requiredCap;
        if (input.serviceId() != null) {
            requiredCap = "ONBOARD_SERVICE";
        } else if (input.activityId() != null) {
            requiredCap = "ONBOARD_ACTIVITY";
        } else if (input.excursionId() != null) {
            requiredCap = "SHORE_TOUR";
        } else {
            normalizedWp = input.workforcePosition().strip().toUpperCase(Locale.ROOT);
            if (!ALLOWED_WORKFORCE_POSITIONS.contains(normalizedWp)) {
                throw invalidSupply("SUPPLIER_OFFERING_WORKFORCE_POSITION_INVALID",
                        "Chức danh nhân lực không hợp lệ: " + input.workforcePosition());
            }
            requiredCap = HOUSEKEEPING_POSITIONS.contains(normalizedWp) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"SupplierCapability\" WHERE supplier_id=? AND capability=?)",
                Boolean.class, supplierId, requiredCap))) {
            throw invalidSupply("SUPPLIER_OFFERING_CAPABILITY_MISSING",
                    "Nhà cung cấp không có năng lực " + requiredCap + " cho phạm vi cung ứng này.");
        }
        if (input.serviceId() != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Service\" WHERE service_id=?)", Boolean.class, input.serviceId()))) {
            throw invalidSupply("SUPPLIER_OFFERING_CATALOG_NOT_FOUND", "Dịch vụ danh mục không tồn tại.");
        }
        if (input.activityId() != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"OnboardActivity\" WHERE onboard_activity_id=? AND catalog_entry)",
                Boolean.class, input.activityId()))) {
            throw invalidSupply("SUPPLIER_OFFERING_CATALOG_NOT_FOUND", "Hoạt động danh mục không tồn tại.");
        }
        if (input.excursionId() != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"ShoreExcursion\" WHERE shore_excursion_id=? AND cruise_stop_id IS NULL AND source_excursion_id IS NULL)",
                Boolean.class, input.excursionId()))) {
            throw invalidSupply("SUPPLIER_OFFERING_CATALOG_NOT_FOUND", "Định nghĩa tour bờ không tồn tại.");
        }
        if (input.shipId() != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Ship\" WHERE ship_id=? AND archived_at IS NULL)",
                Boolean.class, input.shipId()))) {
            throw invalidSupply("SUPPLIER_OFFERING_SHIP_INVALID", "Tàu không tồn tại hoặc đã lưu trữ.");
        }
        if (input.areaId() != null && (input.shipId() == null || !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"ShipModelObject\" a JOIN \"Deck\" d USING(deck_id) WHERE a.ship_model_object_id=? AND d.ship_id=?)",
                Boolean.class, input.areaId(), input.shipId())))) {
            throw invalidSupply("SUPPLIER_OFFERING_AREA_INVALID", "Khu vực không thuộc tàu đã chọn hoặc thiếu shipId.");
        }
        FulfillmentMode fulfillmentMode = input.fulfillmentMode() == null ? FulfillmentMode.SERVICE_ONLY : input.fulfillmentMode();
        boolean supportsMenu = input.serviceId() != null || input.activityId() != null;
        if (!supportsMenu && fulfillmentMode != FulfillmentMode.SERVICE_ONLY) {
            throw invalidSupply("SUPPLIER_OFFERING_FULFILLMENT_MODE_INVALID",
                    "Chỉ offering dịch vụ hoặc hoạt động mới được cấu hình MENU_ONLY hoặc HYBRID.");
        }
        if (input.menuGoodsIncludedInContract() && (!supportsMenu || fulfillmentMode == FulfillmentMode.SERVICE_ONLY)) {
            throw invalidSupply("SUPPLIER_OFFERING_MENU_GOODS_INVALID",
                    "Chỉ offering dịch vụ/hoạt động có menu (MENU_ONLY hoặc HYBRID) mới được cấu hình menuGoodsIncludedInContract.");
        }
        return new ValidatedOffering(normalizedUnit, normalizedCurrency, normalizedWp, fulfillmentMode);
    }

    public List<Offering> offerings(UUID supplierId, UUID contractId) {
        requireExternalSupplier(supplierId, false);
        contractStatus(supplierId, contractId, false);
        return jdbc.query("SELECT " + OFFERING_FIELDS + " " + """
                FROM "SupplierContractOffering" WHERE contract_id=? AND retired_at IS NULL ORDER BY offering_code
                """, this::mapOffering, contractId);
    }

    public Offering createOffering(UUID supplierId, UUID contractId, Offering input) {
        requireExternalSupplier(supplierId, true);
        if (!"DRAFT".equals(contractStatus(supplierId, contractId, true))) {
            throw supplyConflict("SUPPLIER_CONTRACT_IMMUTABLE", "Chỉ thêm phạm vi cung ứng cho hợp đồng nháp.");
        }
        ValidatedOffering v = validateOfferingInput(supplierId, input);
        return jdbc.query("""
                INSERT INTO "SupplierContractOffering" (contract_id,offering_code,service_id,activity_id,excursion_id,
                    workforce_position,ship_id,area_id,unit,unit_cost,currency,max_quantity,terms,cost_component,
                    fulfillment_mode,menu_goods_included_in_contract)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (contract_id,offering_code) DO NOTHING RETURNING
                """ + OFFERING_FIELDS, this::mapOffering, contractId, input.code().strip(), input.serviceId(),
                input.activityId(), input.excursionId(), v.workforcePosition(), input.shipId(), input.areaId(),
                v.unit(), input.unitCost(), v.currency(), input.maxQuantity(), input.terms(),
                input.costComponent().name(), v.fulfillmentMode().name(), input.menuGoodsIncludedInContract()).stream().findFirst()
                .orElseThrow(() -> supplyConflict("SUPPLIER_OFFERING_CODE_EXISTS", "Mã phạm vi cung ứng đã tồn tại."));
    }

    public record ServiceStation(UUID stationId, UUID shipId, UUID areaId, UUID terminalId,
                                 long revision, boolean placementReady) {}
    public record StationChange(UUID areaId, UUID terminalId, long expectedRevision) {}

    private static final String MATCHED_STATION = """
            SELECT 1 FROM "Ship" sh JOIN "Deck" d USING(ship_id)
            JOIN "ShipModelObject" a ON a.deck_id=d.deck_id
            JOIN "ShipModel" m ON m.ship_model_id=a.ship_model_id AND m.ship_id=sh.ship_id
            JOIN "PosTerminal" t ON t.ship_id=sh.ship_id AND t.area_object_id=a.ship_model_object_id
            JOIN "PosTerminalArea" link ON link.terminal_id=t.terminal_id
                AND link.area_object_id=a.ship_model_object_id AND link.enabled
            WHERE sh.archived_at IS NULL AND m.status='READY' AND a.cabin_id IS NULL
              AND a.object_type='FACILITY' AND a.area_usage='SERVICE'
              AND t.enabled AND 'SERVICE_READ'=ANY(t.permissions)
            """;

    private ServiceStation mapStation(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new ServiceStation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), rs.getObject(4, UUID.class), rs.getLong(5), rs.getBoolean(6));
    }

    public List<ServiceStation> stations(UUID supplier, UUID contract, UUID offering) {
        requireExternalSupplier(supplier, false);
        contractStatus(supplier, contract, false);
        validateStationOffering(contract, offering, null, null);
        return listStations(offering);
    }

    private List<ServiceStation> listStations(UUID offering) {
        return jdbc.query("""
                SELECT s.station_id,s.ship_id,s.area_id,s.terminal_id,s.revision,EXISTS (
                """ + MATCHED_STATION + """
                    AND sh.ship_id=s.ship_id AND a.ship_model_object_id=s.area_id AND t.terminal_id=s.terminal_id)
                FROM "SupplierServiceStation" s WHERE s.offering_id=? AND s.active ORDER BY s.ship_id
                """, this::mapStation, offering);
    }

    public ServiceStation saveStation(UUID supplier, UUID contract, UUID offering, UUID ship,
                                      StationChange input, UUID actor) {
        requireExternalSupplier(supplier, true);
        Contract current = lockedContract(supplier, contract);
        if (!"ACTIVE".equals(current.status()) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "Supplier" WHERE supplier_id=?
                    AND status='ACTIVE' AND verification_status='VERIFIED')
                """, Boolean.class, supplier))) {
            throw invalidSupply("SUPPLIER_CONTRACT_NOT_READY", "Cần hợp đồng và nhà cung cấp đủ điều kiện.");
        }
        validateStationOffering(contract, offering, ship, input.areaId());
        jdbc.queryForList("""
                SELECT terminal_id FROM "PosTerminal" WHERE terminal_id=? FOR SHARE
                """, UUID.class, input.terminalId());
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (" + MATCHED_STATION
                + " AND sh.ship_id=? AND a.ship_model_object_id=? AND t.terminal_id=?)",
                Boolean.class, ship, input.areaId(), input.terminalId()))) {
            throw invalidSupply("SUPPLIER_STATION_PLACEMENT_INVALID", "Chọn POS đang hoạt động tại khu vực dịch vụ đúng tàu.");
        }
        int changed;
        if (input.expectedRevision() == 0) {
            changed = jdbc.update("""
                    INSERT INTO "SupplierServiceStation" (offering_id,ship_id,area_id,terminal_id,created_by)
                    VALUES (?,?,?,?,?) ON CONFLICT (offering_id,ship_id) WHERE active DO NOTHING
                    """, offering, ship, input.areaId(), input.terminalId(), actor);
        } else {
            changed = jdbc.update("""
                    UPDATE "SupplierServiceStation"
                    SET area_id=?,terminal_id=?,revision=revision+1,updated_at=now()
                    WHERE offering_id=? AND ship_id=? AND revision=? AND active
                    """, input.areaId(), input.terminalId(), offering, ship, input.expectedRevision());
        }
        if (changed != 1) throw supplyConflict("STALE_REVISION", "Tải lại station trước khi lưu.");
        return listStations(offering).stream().filter(station -> ship.equals(station.shipId())).findFirst().orElseThrow();
    }

    private void validateStationOffering(UUID contract, UUID offering, UUID ship, UUID area) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "SupplierContractOffering" o JOIN "SupplierContract" c USING(contract_id)
                    WHERE c.contract_id=? AND o.offering_id=? AND c.engagement_type='LONG_TERM'
                      AND o.service_id IS NOT NULL AND (?::uuid IS NULL OR o.ship_id IS NULL OR o.ship_id=?)
                      AND (?::uuid IS NULL OR o.area_id IS NULL OR o.area_id=?))
                """, Boolean.class, contract, offering, ship, ship, area, area))) {
            throw invalidSupply("SUPPLIER_STATION_OFFERING_INVALID", "Station chỉ áp dụng cho offering dịch vụ dài hạn đúng tàu.");
        }
    }

    public enum MemberStatus { PENDING, ACTIVE, INACTIVE }
    public record RosterInput(String memberCode, String fullName, String positionCode, String credentialType,
                              String credentialReference, java.time.LocalDate credentialValidUntil,
                              MemberStatus status, long expectedRevision) {
        public RosterInput(String memberCode, String fullName, String positionCode, String credentialReference,
                           java.time.LocalDate credentialValidUntil, MemberStatus status, long expectedRevision) {
            this(memberCode, fullName, positionCode, null, credentialReference, credentialValidUntil, status, expectedRevision);
        }
    }
    public record RosterMember(UUID memberId, String memberCode, String fullName, String positionCode,
                               String credentialType, String credentialReference, java.time.LocalDate credentialValidUntil,
                               MemberStatus status, long revision) {}
    private static final String ROSTER_FIELDS = """
            member_id,member_code,full_name,position_code,credential_type,credential_reference,credential_valid_until,status,revision
            """;

    private RosterMember mapRosterMember(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new RosterMember(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, java.time.LocalDate.class),
                MemberStatus.valueOf(rs.getString(8)), rs.getLong(9));
    }

    public List<RosterMember> roster(UUID supplier, MemberStatus status) {
        requireExternalSupplier(supplier, false);
        String filter = status == null ? null : status.name();
        return jdbc.query("SELECT " + ROSTER_FIELDS + """
                FROM "SupplierWorkforceMember" WHERE supplier_id=? AND (?::text IS NULL OR status=?)
                ORDER BY member_code
                """, this::mapRosterMember, supplier, filter, filter);
    }

    public RosterMember createRosterMember(UUID supplier, RosterInput input) {
        requireExternalSupplier(supplier, true);
        if (input.status() != MemberStatus.PENDING || input.expectedRevision() != 0) {
            throw invalidSupply("SUPPLIER_MEMBER_CREATE_INVALID", "Thành viên mới phải ở trạng thái PENDING với revision 0.");
        }
        String canonicalCredType = canonicalCredentialType(input.credentialType());
        validateRosterMember(supplier, input, canonicalCredType);
        return jdbc.query("""
                INSERT INTO "SupplierWorkforceMember" (supplier_id,member_code,full_name,position_code,
                    credential_type,credential_reference,credential_valid_until) VALUES (?,?,?,?,?,?,?)
                ON CONFLICT (supplier_id,member_code) DO NOTHING RETURNING
                """ + ROSTER_FIELDS, this::mapRosterMember, supplier, input.memberCode().strip(),
                input.fullName().strip(), input.positionCode().strip(), canonicalCredType,
                input.credentialReference(), input.credentialValidUntil()).stream().findFirst()
                .orElseThrow(() -> supplyConflict("SUPPLIER_MEMBER_CODE_EXISTS", "Mã thành viên đã tồn tại."));
    }

    public RosterMember updateRosterMember(UUID supplier, UUID memberId, RosterInput input) {
        requireExternalSupplier(supplier, true);
        var current = jdbc.query("SELECT " + ROSTER_FIELDS + """
                FROM "SupplierWorkforceMember" WHERE supplier_id=? AND member_id=?
                """, this::mapRosterMember, supplier, memberId).stream().findFirst()
                .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("Supplier workforce member", memberId));
        if (!current.memberCode().equals(input.memberCode().strip())) {
            throw invalidSupply("SUPPLIER_MEMBER_CODE_IMMUTABLE", "Mã thành viên giữ nguyên sau khi tạo.");
        }
        if (input.expectedRevision() != current.revision()) {
            throw supplyConflict("STALE_REVISION", "Tải lại thành viên trước khi lưu.");
        }
        // Preserve existing structured credentialType on legacy updates that omit credentialType
        // (unless credentialReference itself is cleared).
        String effectiveCredType = input.credentialType() != null
                ? canonicalCredentialType(input.credentialType())
                : (input.credentialReference() != null ? current.credentialType() : null);
        validateRosterMember(supplier, input, effectiveCredType);
        return jdbc.queryForObject("""
                UPDATE "SupplierWorkforceMember" SET full_name=?,position_code=?,credential_type=?,
                    credential_reference=?,credential_valid_until=?,status=?,revision=revision+1
                WHERE supplier_id=? AND member_id=? RETURNING
                """ + ROSTER_FIELDS, this::mapRosterMember, input.fullName().strip(), input.positionCode().strip(),
                effectiveCredType, input.credentialReference(), input.credentialValidUntil(),
                input.status().name(), supplier, memberId);
    }

    private String canonicalCredentialType(String raw) {
        if (raw == null) return null;
        String stripped = raw.strip().toUpperCase(Locale.ROOT);
        if (stripped.isEmpty() || stripped.length() > 80) {
            throw invalidSupply("SUPPLIER_MEMBER_CREDENTIAL_INVALID",
                    "Loại chứng chỉ (credentialType) không hợp lệ (tối đa 80 ký tự, không để trống).");
        }
        return stripped;
    }

    private void validateRosterMember(UUID supplier, RosterInput input, String canonicalCredType) {
        boolean hasReference = input.credentialReference() != null && !input.credentialReference().isBlank();
        if ((input.credentialReference() != null && !hasReference)
                || hasReference != (input.credentialValidUntil() != null)
                || (canonicalCredType != null && !hasReference)
                || (input.status() == MemberStatus.ACTIVE && (input.credentialValidUntil() != null
                    && input.credentialValidUntil().isBefore(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")))
                    || "CAPTAIN".equalsIgnoreCase(input.positionCode().strip()) && !hasReference))) {
            throw invalidSupply("SUPPLIER_MEMBER_CREDENTIAL_INVALID", "Kiểm tra loại, tham chiếu và thời hạn chứng chỉ.");
        }
        String posNorm = input.positionCode() == null ? "" : input.positionCode().strip().toUpperCase(Locale.ROOT);
        String requiredCap = HOUSEKEEPING_POSITIONS.contains(posNorm) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
        if (input.status() != MemberStatus.INACTIVE && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "SupplierCapability"
                    WHERE supplier_id=? AND capability=?)
                """, Boolean.class, supplier, requiredCap))) {
            throw invalidSupply("SUPPLIER_WORKFORCE_CAPABILITY_REQUIRED",
                    "Nhà cung cấp không có năng lực " + requiredCap + " cho chức danh " + posNorm + ".");
        }
        if (input.status() == MemberStatus.ACTIVE && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "Supplier" WHERE supplier_id=?
                    AND status='ACTIVE' AND verification_status='VERIFIED')
                """, Boolean.class, supplier))) {
            throw invalidSupply("SUPPLIER_CONTRACT_NOT_READY", "Nhà cung cấp cần hoạt động và đã xác minh.");
        }
    }

    private void requireExternalSupplier(UUID supplierId, boolean lock) {
        jdbc.query("""
                SELECT s.supplier_id FROM "Supplier" s WHERE s.supplier_id=?
                """ + EXTERNAL_SUPPLIER + (lock ? " FOR UPDATE" : ""), (rs, row) -> rs.getObject(1, UUID.class), supplierId).stream().findFirst()
                .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("External supplier", supplierId));
    }

    private String contractStatus(UUID supplierId, UUID contractId, boolean lock) {
        return jdbc.queryForList("""
                SELECT status FROM "SupplierContract" WHERE supplier_id=? AND contract_id=?
                """ + (lock ? " FOR UPDATE" : ""), String.class, supplierId, contractId).stream().findFirst()
                .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("SupplierContract", contractId));
    }

    private com.casms.common.exception.BusinessException invalidSupply(String code, String message) {
        return new com.casms.common.exception.BusinessException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                code, message);
    }

    private com.casms.common.exception.BusinessException supplyConflict(String code, String message) {
        return new com.casms.common.exception.BusinessException(org.springframework.http.HttpStatus.CONFLICT, code, message);
    }

    public SupplierService(
            SupplierRepository supplierRepository,
            ShoreExcursionRepository shoreExcursionRepository, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.supplierRepository = supplierRepository;
        this.shoreExcursionRepository = shoreExcursionRepository;
        this.jdbc = jdbc;
    }

    // CREATE
    public Supplier create(SupplierRequest request) {
        validateRequest(request);

        String name = request.supplierName().trim();

        if (supplierRepository.existsBySupplierNameIgnoreCase(name)) {
            throw new IllegalStateException("Supplier name already exists");
        }

        Supplier supplier = new Supplier();
        applyRequest(supplier, request);

        supplier.setStatus(SupplierStatus.INACTIVE);
        supplier.setVerificationStatus(SupplierVerificationStatus.PENDING);

        return supplierRepository.save(supplier);
    }

    // READ ALL (default commercial external suppliers; optional admin/OPS filter for internal/simulation/unresolved)
    @Transactional(Transactional.TxType.SUPPORTS)
    public List<Supplier> list() {
        return list(null, false);
    }

    @Transactional(Transactional.TxType.SUPPORTS)
    public List<Supplier> list(String supplierType, boolean includeInternal) {
        if (supplierType != null && !supplierType.isBlank()) {
            String normalizedType = supplierType.trim().toUpperCase(java.util.Locale.ROOT);
            List<UUID> ids = jdbc.queryForList("""
                    SELECT s.supplier_id FROM "Supplier" s
                    WHERE UPPER(COALESCE(s.supplier_type, '')) = ?
                    ORDER BY s.supplier_name, s.supplier_id
                    """, UUID.class, normalizedType);
            return loadOrderedByIds(ids);
        }
        if (includeInternal) {
            return supplierRepository.findAll();
        }
        List<UUID> ids = jdbc.queryForList("""
                SELECT s.supplier_id FROM "Supplier" s
                WHERE 1=1
                """ + EXTERNAL_SUPPLIER + " ORDER BY s.supplier_name, s.supplier_id", UUID.class);
        return loadOrderedByIds(ids);
    }

    private List<Supplier> loadOrderedByIds(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        java.util.Map<UUID, Supplier> byId = new java.util.HashMap<>();
        supplierRepository.findAllById(ids).forEach(s -> byId.put(s.getSupplierId(), s));
        return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    // READ DETAIL
    @Transactional(Transactional.TxType.SUPPORTS)
    public Supplier detail(UUID supplierId) {
        return findSupplier(supplierId);
    }

    // UPDATE
    public Supplier update(UUID supplierId, SupplierRequest request) {
        validateRequest(request);

        Supplier supplier = findSupplier(supplierId);
        String name = request.supplierName().trim();

        if (supplierRepository.existsBySupplierNameIgnoreCaseAndSupplierIdNot(name, supplierId)) {
            throw new IllegalStateException("Supplier name already exists");
        }

        // RG-09: Only downgrade VERIFIED -> PENDING when critical identity fields change.
        // Routine internal notes or contact updates preserve VERIFIED status.
        boolean criticalIdentityChanged =
                !Objects.equals(supplier.getSupplierName(), name)
                        || !Objects.equals(supplier.getSupplierType(), request.supplierType());

        applyRequest(supplier, request);

        if (criticalIdentityChanged
                && supplier.getVerificationStatus() == SupplierVerificationStatus.VERIFIED) {
            supplier.setVerificationStatus(SupplierVerificationStatus.PENDING);
            supplier.setVerifiedAt(null);
            supplier.setVerifiedBy(null);
            supplier.setVerificationNotes(null);
            if (supplier.getStatus() == SupplierStatus.ACTIVE) {
                supplier.setStatus(SupplierStatus.INACTIVE);
            }
        }

        return supplierRepository.save(supplier);
    }

    // DELETE ONLY WHEN UNUSED (checks all supplier relationships & FKs)
    public void deleteUnused(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);
        List<String> blockers = new java.util.ArrayList<>();
        if (shoreExcursionRepository.existsBySupplier_SupplierId(supplierId)) blockers.add("SHORE_EXCURSIONS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierContract\" WHERE supplier_id=?", supplierId) > 0) blockers.add("CONTRACTS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierMenu\" WHERE supplier_id=?", supplierId) > 0) blockers.add("MENUS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierWorkforceTeam\" WHERE supplier_id=?", supplierId) > 0) blockers.add("WORKFORCE_TEAMS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierWorkforceMember\" WHERE supplier_id=?", supplierId) > 0) blockers.add("WORKFORCE_ROSTER");
        if (countInt("SELECT COUNT(*) FROM \"InsuranceReferencePlan\" WHERE supplier_id=?", supplierId) > 0) blockers.add("INSURANCE_PLANS");
        if (countInt("SELECT COUNT(*) FROM \"CruiseInsuranceSelection\" WHERE supplier_id=?", supplierId) > 0) blockers.add("CRUISE_INSURANCE");
        if (countInt("SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE supplier_id=?", supplierId) > 0) blockers.add("CRUISE_ASSIGNMENTS");
        if (countInt("SELECT COUNT(*) FROM \"ServiceSchedule\" WHERE supplier_id=?", supplierId) > 0) blockers.add("SERVICE_SCHEDULES");
        if (countInt("SELECT COUNT(*) FROM \"SupplierServiceStation\" st JOIN \"SupplierContractOffering\" o ON o.offering_id=st.offering_id JOIN \"SupplierContract\" c ON c.contract_id=o.contract_id WHERE c.supplier_id=?", supplierId) > 0) blockers.add("SERVICE_STATIONS");
        if (countInt("SELECT COUNT(*) FROM \"CatalogSupply\" WHERE supplier_id=?", supplierId) > 0) blockers.add("CATALOG_SUPPLY");
        if (countInt("SELECT COUNT(*) FROM \"OperationalSeedTour\" WHERE verified_supplier_id=?", supplierId) > 0) blockers.add("OPERATIONAL_SEED_TOURS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierInternalShip\" WHERE supplier_id=?", supplierId) > 0) blockers.add("INTERNAL_SHIP");
        if (!blockers.isEmpty()) {
            throw supplyConflict("SUPPLIER_IN_USE",
                    "Không thể xóa nhà cung cấp đang có dữ liệu liên kết: " + String.join(", ", blockers));
        }
        jdbc.update("DELETE FROM \"SupplierCapability\" WHERE supplier_id=?", supplierId);
        supplierRepository.delete(supplier);
    }

    // ACTIVATE
    public Supplier activate(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        validateSupplier(supplierId);

        if (supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED) {
            throw new IllegalStateException("Supplier must be verified before activation");
        }

        supplier.setStatus(SupplierStatus.ACTIVE);
        return supplierRepository.save(supplier);
    }

    // DEACTIVATE (RG-09: allow recording real-world loss of validity without deleting linked excursions)
    public Supplier deactivate(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        long activeExcursions =
                shoreExcursionRepository.findBySupplier_SupplierId(supplierId).stream()
                        .filter(
                                ex ->
                                        ex.getStatus()
                                                        != com.casms.activity.enums
                                                                .ShoreExcursionStatus.COMPLETED
                                                && ex.getStatus()
                                                        != com.casms.activity.enums
                                                                .ShoreExcursionStatus.CANCELLED)
                        .count();
        if (activeExcursions > 0) {
            log.warn(
                    "Deactivating supplier {} ({}) while {} active/upcoming shore excursion(s)"
                        + " reference it; linked excursions and bookings are preserved for"
                        + " operational review.",
                    supplierId,
                    supplier.getSupplierName(),
                    activeExcursions);
        }

        supplier.setStatus(SupplierStatus.INACTIVE);
        return supplierRepository.save(supplier);
    }

    // RECORD EMPLOYEE VERIFICATION RESULT
    public Supplier recordVerification(
            UUID supplierId, SupplierVerificationRequest request, UUID employeeId) {
        if (request == null) {
            throw new IllegalArgumentException("Verification request must not be null");
        }

        if (employeeId == null) {
            throw new IllegalArgumentException("Employee ID must not be null");
        }

        Supplier supplier = findSupplier(supplierId);

        validateSupplier(supplierId);

        SupplierVerificationStatus newStatus = request.verificationStatus();

        supplier.setVerificationStatus(newStatus);
        supplier.setVerificationNotes(request.verificationNotes());
        supplier.setVerifiedBy(employeeId);
        supplier.setVerifiedAt(Instant.now());

        // Nếu kết quả xác minh không còn hợp lệ,
        // không để nhà cung cấp tiếp tục ở trạng thái ACTIVE.
        if (newStatus != SupplierVerificationStatus.VERIFIED) {
            supplier.setStatus(SupplierStatus.INACTIVE);
        }

        return supplierRepository.save(supplier);
    }

    // VALIDATE SUPPLIER INFORMATION
    @Transactional(Transactional.TxType.SUPPORTS)
    public void validateSupplier(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        validateRequiredFields(supplier);
    }

    private Supplier findSupplier(UUID supplierId) {
        if (supplierId == null) {
            throw new IllegalArgumentException("Supplier ID must not be null");
        }

        return supplierRepository
                .findById(supplierId)
                .orElseThrow(
                        () -> new EntityNotFoundException("Supplier not found: " + supplierId));
    }

    private void validateRequest(SupplierRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Supplier request must not be null");
        }

        if (request.supplierName() == null || request.supplierName().isBlank()) {
            throw new IllegalArgumentException("Supplier name is required");
        }

        if (request.contactName() == null || request.contactName().isBlank()) {
            throw new IllegalArgumentException("Contact name is required");
        }
    }

    private void validateRequiredFields(Supplier supplier) {
        if (supplier.getSupplierName() == null || supplier.getSupplierName().isBlank()) {
            throw new IllegalStateException("Supplier name is required");
        }

        if (supplier.getContactName() == null || supplier.getContactName().isBlank()) {
            throw new IllegalStateException("Contact name is required");
        }
    }

    private void applyRequest(Supplier supplier, SupplierRequest request) {
        supplier.setSupplierName(request.supplierName().trim());
        supplier.setSupplierType(request.supplierType());
        supplier.setContactName(request.contactName().trim());
        supplier.setContactPhone(request.contactPhone());
        supplier.setContactEmail(request.contactEmail());
        supplier.setNotes(request.notes());
    }

    public record SupplierReadiness(
            UUID supplierId,
            String supplierName,
            String supplierType,
            boolean classified,
            boolean active,
            boolean verified,
            String engagementType,
            java.util.Set<String> capabilities,
            List<String> applicableActions,
            boolean planningReady,
            boolean operationalReady,
            List<String> blockers,
            int activeContractCount,
            int activeOfferingCount,
            int activeMenuCount,
            int activeTeamCount,
            int activeRosterCount,
            int insurancePlanCount,
            int usableOfferingCount,
            int missingMenuOfferingCount,
            String supplierGroup,
            boolean groupLocked,
            List<String> groupLockReasons) {
        public SupplierReadiness(
                UUID supplierId, String supplierName, String supplierType,
                boolean classified, boolean active, boolean verified, String engagementType,
                java.util.Set<String> capabilities, List<String> applicableActions,
                boolean planningReady, boolean operationalReady, List<String> blockers,
                int activeContractCount, int activeOfferingCount, int activeMenuCount,
                int activeTeamCount, int activeRosterCount, int insurancePlanCount,
                int usableOfferingCount, int missingMenuOfferingCount, String supplierGroup) {
            this(supplierId, supplierName, supplierType, classified, active, verified, engagementType,
                    capabilities, applicableActions, planningReady, operationalReady, blockers,
                    activeContractCount, activeOfferingCount, activeMenuCount, activeTeamCount,
                    activeRosterCount, insurancePlanCount, usableOfferingCount, missingMenuOfferingCount,
                    supplierGroup, false, List.of());
        }
        public SupplierReadiness(
                UUID supplierId, String supplierName, String supplierType,
                boolean classified, boolean active, boolean verified, String engagementType,
                java.util.Set<String> capabilities, List<String> applicableActions,
                boolean planningReady, boolean operationalReady, List<String> blockers,
                int activeContractCount, int activeOfferingCount, int activeMenuCount,
                int activeTeamCount, int activeRosterCount, int insurancePlanCount,
                int usableOfferingCount, int missingMenuOfferingCount) {
            this(supplierId, supplierName, supplierType, classified, active, verified, engagementType,
                    capabilities, applicableActions, planningReady, operationalReady, blockers,
                    activeContractCount, activeOfferingCount, activeMenuCount, activeTeamCount,
                    activeRosterCount, insurancePlanCount, usableOfferingCount, missingMenuOfferingCount,
                    null, false, List.of());
        }
        public SupplierReadiness(
                UUID supplierId, String supplierName, String supplierType,
                boolean classified, boolean active, boolean verified, String engagementType,
                java.util.Set<String> capabilities, List<String> applicableActions,
                boolean planningReady, boolean operationalReady, List<String> blockers,
                int activeContractCount, int activeOfferingCount, int activeMenuCount,
                int activeTeamCount, int activeRosterCount, int insurancePlanCount) {
            this(supplierId, supplierName, supplierType, classified, active, verified, engagementType,
                    capabilities, applicableActions, planningReady, operationalReady, blockers,
                    activeContractCount, activeOfferingCount, activeMenuCount, activeTeamCount,
                    activeRosterCount, insurancePlanCount, activeOfferingCount, 0, null);
        }
    }

    public record ReferenceOptions(List<String> units, List<String> crewPositions, List<String> housekeepingPositions) {}

    public ReferenceOptions referenceOptions() {
        return new ReferenceOptions(
                List.of("SESSION", "HOUR", "DAY", "TRIP", "PERSON", "PERSON_DAY", "PERSON_TRIP",
                        "TEAM_DAY", "TEAM_TRIP", "GUEST", "PORTION", "ITEM", "PACKAGE", "CABIN_NIGHT", "TOUR", "MEAL"),
                List.of("CAPTAIN", "CHIEF_OFFICER", "CHIEF_ENGINEER", "SECOND_OFFICER", "ENGINEER",
                        "DECK_OFFICER", "DECK_CREW", "BOSUN", "SAFETY_OFFICER", "NAVIGATION_OFFICER", "CREW"),
                List.of("HOUSEKEEPING", "HOUSEKEEPING_SUPERVISOR", "LAUNDRY")
        );
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public SupplierReadiness readiness(UUID supplierId) {
        var rows = jdbc.queryForList("""
                SELECT s.supplier_id, s.supplier_name, COALESCE(s.supplier_type, '') AS supplier_type,
                       s.status::text AS status, COALESCE(s.verification_status, '') AS verification_status,
                       s.engagement_type
                FROM "Supplier" s WHERE s.supplier_id=?
                """, supplierId);
        if (rows.isEmpty()) {
            throw new com.casms.common.exception.ResourceNotFoundException("Supplier", supplierId);
        }
        var r = rows.getFirst();
        String name = String.valueOf(r.get("supplier_name"));
        String type = String.valueOf(r.get("supplier_type"));
        boolean active = "ACTIVE".equals(r.get("status"));
        boolean verified = "VERIFIED".equals(r.get("verification_status"));
        String engagement = r.get("engagement_type") == null ? null : String.valueOf(r.get("engagement_type"));
        java.util.Set<String> caps = new java.util.LinkedHashSet<>(jdbc.queryForList(
                "SELECT capability FROM \"SupplierCapability\" WHERE supplier_id=? ORDER BY capability",
                String.class, supplierId));
        boolean classified = engagement != null && !caps.isEmpty();

        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        int activeContracts = countInt("""
                SELECT COUNT(*) FROM "SupplierContract"
                WHERE supplier_id=? AND status='ACTIVE' AND valid_from <= ? AND valid_to >= ?
                """, supplierId, today, today);
        int activeOfferings = countInt("""
                SELECT COUNT(*) FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE k.supplier_id=? AND k.status='ACTIVE' AND k.valid_from <= ? AND k.valid_to >= ?
                  AND o.retired_at IS NULL
                """, supplierId, today, today);
        int activeMenus = countInt("""
                SELECT COUNT(*) FROM "SupplierMenu"
                WHERE supplier_id=? AND status='ACTIVE'
                  AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                """, supplierId, today, today);
        int activeTeams = countInt("SELECT COUNT(*) FROM \"SupplierWorkforceTeam\" WHERE supplier_id=? AND status='ACTIVE'", supplierId);
        int activeRoster = countInt("SELECT COUNT(*) FROM \"SupplierWorkforceMember\" WHERE supplier_id=? AND status='ACTIVE'", supplierId);
        // InsuranceReferencePlan schema only supports ESTIMATE and RETIRED
        int insurancePlans = countInt("""
                SELECT COUNT(*) FROM "InsuranceReferencePlan"
                WHERE supplier_id=? AND status='ESTIMATE'
                  AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                  AND NULLIF(btrim(coverage_note), '') IS NOT NULL
                  AND NULLIF(btrim(exclusions), '') IS NOT NULL
                  AND (coverage_kind='BASELINE' OR premium_per_person_day_vnd > 0)
                """, supplierId, today, today);

        List<String> actions = new java.util.ArrayList<>();
        actions.add("PROFILE");
        actions.add("CLASSIFICATION");
        boolean hasService = caps.contains("ONBOARD_SERVICE");
        boolean hasActivity = caps.contains("ONBOARD_ACTIVITY");
        boolean hasShore = caps.contains("SHORE_TOUR");
        boolean hasCrew = caps.contains("CREW_SUPPLY");
        boolean hasHk = caps.contains("HOUSEKEEPING_CREW");
        boolean hasInsurance = caps.contains("INSURANCE");

        if (hasService || hasActivity || hasShore || hasCrew || hasHk) actions.add("CONTRACTS");
        if (hasService || hasActivity || hasShore || hasCrew || hasHk) actions.add("OFFERINGS");
        if (hasService || hasActivity) actions.add("MENUS");
        if (hasService) actions.add("STATIONS");
        if (hasShore) actions.add("SHORE_TOURS");
        if (hasCrew || hasHk) {
            actions.add("WORKFORCE_ROSTER");
            actions.add("WORKFORCE_TEAMS");
        }
        if (hasInsurance) actions.add("INSURANCE_PLANS");

        List<String> blockers = new java.util.ArrayList<>();
        if (!active) blockers.add("SUPPLIER_INACTIVE");
        if (!verified) blockers.add("SUPPLIER_NOT_VERIFIED");
        if (!classified) blockers.add("SUPPLIER_UNCLASSIFIED");

        boolean needsContracts = hasService || hasActivity || hasShore || hasCrew || hasHk;
        if (needsContracts && activeContracts == 0) blockers.add("ACTIVE_CONTRACT_REQUIRED");
        if (needsContracts && activeOfferings == 0) blockers.add("ACTIVE_OFFERING_REQUIRED");
        if ((hasCrew || hasHk) && activeTeams == 0) blockers.add("ACTIVE_WORKFORCE_TEAM_REQUIRED");
        if ((hasCrew || hasHk) && activeRoster == 0) blockers.add("ACTIVE_WORKFORCE_ROSTER_REQUIRED");
        if (hasInsurance && insurancePlans == 0) blockers.add("INSURANCE_REFERENCE_PLAN_REQUIRED");

        // Per-offering menu check: every active MENU_ONLY/HYBRID offering must have an active, effective menu
        int missingMenuOfferings = 0;
        if (hasService || hasActivity) {
            missingMenuOfferings = countInt("""
                    SELECT COUNT(*) FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    WHERE k.supplier_id=? AND k.status='ACTIVE' AND k.valid_from <= ? AND k.valid_to >= ?
                      AND o.retired_at IS NULL
                      AND o.fulfillment_mode IN ('MENU_ONLY', 'HYBRID')
                      AND NOT EXISTS (
                          SELECT 1 FROM "SupplierMenu" m
                          WHERE m.supplier_id=k.supplier_id AND m.status='ACTIVE'
                            AND m.effective_from <= ? AND (m.effective_to IS NULL OR m.effective_to >= ?)
                            AND EXISTS (
                                SELECT 1 FROM "SupplierMenuItem" smi
                                JOIN "Product" p ON p.product_id=smi.product_id
                                WHERE smi.menu_id=m.menu_id AND smi.enabled AND p.status='ACTIVE'
                            )
                            AND (
                                m.offering_id=o.offering_id
                                OR (
                                    EXISTS (SELECT 1 FROM "SupplierMenuProgramItem" pi WHERE pi.menu_id=m.menu_id AND pi.offering_id=o.offering_id)
                                    AND ((o.service_id IS NOT NULL AND m.service_id=o.service_id) OR (o.activity_id IS NOT NULL AND m.activity_id=o.activity_id))
                                )
                            )
                      )
                    """, supplierId, today, today, today, today);
        }
        if (missingMenuOfferings > 0) {
            blockers.add(activeMenus == 0 ? "ACTIVE_MENU_REQUIRED" : "OFFERING_MISSING_ACTIVE_MENU");
        }

        int usableOfferings = Math.max(0, activeOfferings - missingMenuOfferings);
        boolean operationalReady = blockers.isEmpty();
        boolean planningReady = classified && active
                && (!hasInsurance || insurancePlans > 0)
                && (!needsContracts || activeOfferings > 0 || countInt("""
                        SELECT COUNT(*) FROM "SupplierContractOffering" o
                        JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                        WHERE k.supplier_id=? AND o.retired_at IS NULL
                        """, supplierId) > 0);

        String supplierGroup = hasInsurance && !(hasService || hasActivity || hasShore || hasCrew || hasHk)
                ? "INSURANCE"
                : (hasCrew || hasHk) && !(hasService || hasActivity || hasShore || hasInsurance)
                ? "STAFFING"
                : (hasService || hasActivity || hasShore) && !(hasCrew || hasHk || hasInsurance)
                ? "SERVICE_ACTIVITY"
                : "UNCLASSIFIED";
        List<String> groupLockReasons = findSupplierGroupLockReasons(supplierId, supplierGroup);
        return new SupplierReadiness(
                supplierId, name, type, classified, active, verified, engagement,
                java.util.Collections.unmodifiableSet(caps), List.copyOf(actions),
                planningReady, operationalReady, List.copyOf(blockers),
                activeContracts, activeOfferings, activeMenus, activeTeams, activeRoster,
                insurancePlans, usableOfferings, missingMenuOfferings, supplierGroup,
                !groupLockReasons.isEmpty(), groupLockReasons);
    }

    public record SupplyCatalogProgramEntry(
            UUID offeringId, UUID contractId, String contractCode, String contractStatus,
            String contextType, UUID contextId, String contextCode, String contextName,
            String offeringCode, String fulfillmentMode, java.math.BigDecimal unitCost,
            String currency, String unit, Integer maxQuantity, String costComponent,
            boolean menuGoodsIncludedInContract, List<UUID> menuIds, List<String> blockers) {}

    public record SupplyCatalogProductEntry(
            UUID menuItemId, UUID menuId, String menuCode, long menuVersion, String menuStatus,
            UUID offeringId, UUID contractId, String contextType, UUID contextId,
            UUID productId, String productCode, String itemCode, String displayName,
            String portionDescription, String unitCode, java.math.BigDecimal unitCostVnd,
            java.math.BigDecimal referenceSalePriceVnd, String taxCode, boolean taxIncluded,
            boolean enabled, List<String> blockers) {}

    public record SupplyCatalogExcursionEntry(
            UUID offeringId, String offeringCode, UUID contractId, String contractCode, String contractStatus,
            UUID excursionId, String excursionCode, String excursionName, String definitionStatus,
            UUID destinationId, String destinationName, UUID portId,
            String unit, java.math.BigDecimal unitCost, String currency, Integer maxQuantity,
            String costComponent, boolean planningReady, boolean operationalReady, List<String> blockers) {}

    public record SupplyCatalogView(
            UUID supplierId, UUID contractId,
            List<SupplyCatalogProgramEntry> services,
            List<SupplyCatalogProgramEntry> activities,
            List<SupplyCatalogProductEntry> products,
            List<SupplyCatalogExcursionEntry> excursions) {
        public SupplyCatalogView(
                UUID supplierId, UUID contractId,
                List<SupplyCatalogProgramEntry> services,
                List<SupplyCatalogProgramEntry> activities,
                List<SupplyCatalogProductEntry> products) {
            this(supplierId, contractId, services, activities, products, List.of());
        }
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public SupplyCatalogView supplyCatalog(UUID supplierId, UUID contractId) {
        requireExternalSupplier(supplierId, false);
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));

        StringBuilder progSql = new StringBuilder("""
                SELECT o.offering_id, o.contract_id, k.contract_code, k.status AS contract_status,
                       k.valid_from, k.valid_to,
                       o.service_id, sv.service_code, sv.service_name,
                       o.activity_id, act.activity_code, act.activity_name,
                       o.offering_code, o.fulfillment_mode, o.unit_cost, o.currency, o.unit,
                       o.max_quantity, o.cost_component, o.menu_goods_included_in_contract
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                LEFT JOIN "Service" sv ON sv.service_id=o.service_id
                LEFT JOIN "OnboardActivity" act ON act.onboard_activity_id=o.activity_id
                WHERE k.supplier_id=? AND o.retired_at IS NULL
                  AND (o.service_id IS NOT NULL OR o.activity_id IS NOT NULL)
                """);
        List<Object> progParams = new java.util.ArrayList<>();
        progParams.add(supplierId);
        if (contractId != null) {
            progSql.append(" AND o.contract_id=?");
            progParams.add(contractId);
        }
        progSql.append(" ORDER BY k.status='ACTIVE' DESC, o.offering_code");

        List<SupplyCatalogProgramEntry> services = new java.util.ArrayList<>();
        List<SupplyCatalogProgramEntry> activities = new java.util.ArrayList<>();
        for (var r : jdbc.queryForList(progSql.toString(), progParams.toArray())) {
            UUID offId = (UUID) r.get("offering_id");
            UUID cId = (UUID) r.get("contract_id");
            String cStatus = String.valueOf(r.get("contract_status"));
            java.time.LocalDate vf = r.get("valid_from") instanceof java.sql.Date d ? d.toLocalDate() : null;
            java.time.LocalDate vt = r.get("valid_to") instanceof java.sql.Date d ? d.toLocalDate() : null;
            String mode = r.get("fulfillment_mode") == null ? "SERVICE_ONLY" : String.valueOf(r.get("fulfillment_mode"));

            UUID svcIdCtx = (UUID) r.get("service_id");
            UUID actIdCtx = (UUID) r.get("activity_id");
            List<UUID> linkedMenus = jdbc.queryForList("""
                    SELECT DISTINCT m.menu_id FROM "SupplierMenu" m
                    WHERE m.supplier_id=? AND m.status<>'RETIRED'
                      AND (
                          m.offering_id=?
                          OR (
                              EXISTS (SELECT 1 FROM "SupplierMenuProgramItem" pi WHERE pi.menu_id=m.menu_id AND pi.offering_id=?)
                              AND ((?::uuid IS NOT NULL AND m.service_id=?::uuid) OR (?::uuid IS NOT NULL AND m.activity_id=?::uuid))
                          )
                      )
                    """, UUID.class, supplierId, offId, offId, svcIdCtx, svcIdCtx, actIdCtx, actIdCtx);

            List<String> blockers = new java.util.ArrayList<>();
            if (!"ACTIVE".equals(cStatus)) blockers.add("CONTRACT_NOT_ACTIVE");
            if (vf == null || vt == null || vf.isAfter(today) || vt.isBefore(today)) blockers.add("CONTRACT_OUT_OF_WINDOW");
            if (("MENU_ONLY".equals(mode) || "HYBRID".equals(mode)) && linkedMenus.isEmpty()) {
                blockers.add("MENU_REQUIRED_FOR_FULFILLMENT_MODE");
            }

            UUID svcId = (UUID) r.get("service_id");
            UUID actId = (UUID) r.get("activity_id");
            boolean isSvc = svcId != null;
            var entry = new SupplyCatalogProgramEntry(
                    offId, cId, String.valueOf(r.get("contract_code")), cStatus,
                    isSvc ? "SERVICE" : "ACTIVITY",
                    isSvc ? svcId : actId,
                    isSvc ? (r.get("service_code") == null ? null : String.valueOf(r.get("service_code")))
                          : (r.get("activity_code") == null ? null : String.valueOf(r.get("activity_code"))),
                    isSvc ? (r.get("service_name") == null ? null : String.valueOf(r.get("service_name")))
                          : (r.get("activity_name") == null ? null : String.valueOf(r.get("activity_name"))),
                    String.valueOf(r.get("offering_code")), mode,
                    (java.math.BigDecimal) r.get("unit_cost"), String.valueOf(r.get("currency")),
                    String.valueOf(r.get("unit")), (Integer) r.get("max_quantity"),
                    r.get("cost_component") == null ? null : String.valueOf(r.get("cost_component")),
                    Boolean.TRUE.equals(r.get("menu_goods_included_in_contract")),
                    linkedMenus, List.copyOf(blockers));
            if (isSvc) services.add(entry); else activities.add(entry);
        }

        StringBuilder prodSql = new StringBuilder("""
                SELECT i.menu_item_id, m.menu_id, m.menu_code, m.version, m.status AS menu_status,
                       m.effective_from, m.effective_to,
                       m.offering_id, o.contract_id, m.service_id, m.activity_id,
                       i.product_id, p.product_code, p.status::text AS product_status,
                       i.item_code, i.display_name, i.portion_description, i.unit_code,
                       i.unit_cost_vnd, i.reference_sale_price_vnd, i.tax_code, i.tax_included, i.enabled
                FROM "SupplierMenuItem" i
                JOIN "SupplierMenu" m ON m.menu_id=i.menu_id
                JOIN "Product" p ON p.product_id=i.product_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=m.offering_id
                WHERE m.supplier_id=? AND m.status<>'RETIRED'
                  AND (o.offering_id IS NULL OR o.retired_at IS NULL)
                """);
        List<Object> prodParams = new java.util.ArrayList<>();
        prodParams.add(supplierId);
        if (contractId != null) {
            prodSql.append(" AND o.contract_id=?");
            prodParams.add(contractId);
        }
        prodSql.append(" ORDER BY m.menu_code, m.version DESC, i.item_code");

        List<SupplyCatalogProductEntry> products = new java.util.ArrayList<>();
        for (var r : jdbc.queryForList(prodSql.toString(), prodParams.toArray())) {
            String mStatus = String.valueOf(r.get("menu_status"));
            java.time.LocalDate mf = r.get("effective_from") instanceof java.sql.Date d ? d.toLocalDate() : null;
            java.time.LocalDate mt = r.get("effective_to") instanceof java.sql.Date d ? d.toLocalDate() : null;
            List<String> blockers = new java.util.ArrayList<>();
            if (!"ACTIVE".equals(mStatus)) blockers.add("MENU_NOT_ACTIVE");
            if (mf == null || mf.isAfter(today) || (mt != null && mt.isBefore(today))) blockers.add("MENU_OUT_OF_WINDOW");
            if (!"ACTIVE".equals(r.get("product_status"))) blockers.add("PRODUCT_NOT_ACTIVE");
            if (!Boolean.TRUE.equals(r.get("enabled"))) blockers.add("MENU_ITEM_DISABLED");

            UUID svcId = (UUID) r.get("service_id");
            UUID actId = (UUID) r.get("activity_id");
            products.add(new SupplyCatalogProductEntry(
                    (UUID) r.get("menu_item_id"), (UUID) r.get("menu_id"),
                    String.valueOf(r.get("menu_code")), ((Number) r.get("version")).longValue(), mStatus,
                    (UUID) r.get("offering_id"), (UUID) r.get("contract_id"),
                    svcId != null ? "SERVICE" : "ACTIVITY", svcId != null ? svcId : actId,
                    (UUID) r.get("product_id"), String.valueOf(r.get("product_code")),
                    String.valueOf(r.get("item_code")), String.valueOf(r.get("display_name")),
                    String.valueOf(r.get("portion_description")), String.valueOf(r.get("unit_code")),
                    (java.math.BigDecimal) r.get("unit_cost_vnd"),
                    (java.math.BigDecimal) r.get("reference_sale_price_vnd"),
                    r.get("tax_code") == null ? null : String.valueOf(r.get("tax_code")),
                    Boolean.TRUE.equals(r.get("tax_included")),
                    Boolean.TRUE.equals(r.get("enabled")), List.copyOf(blockers)));
        }
        // Shore excursions: JOIN SupplierContractOffering.excursion_id directly with ShoreExcursion definition (multi-supplier safe)
        var supMeta = jdbc.queryForMap(
                "SELECT status::text AS status, COALESCE(verification_status,'') AS verif, "
                + "EXISTS (SELECT 1 FROM \"SupplierCapability\" c WHERE c.supplier_id=s.supplier_id AND c.capability='SHORE_TOUR') AS has_shore "
                + "FROM \"Supplier\" s WHERE s.supplier_id=?", supplierId);
        boolean supActive = "ACTIVE".equals(supMeta.get("status"));
        boolean supVerified = "VERIFIED".equals(supMeta.get("verif"));
        boolean hasShoreCap = Boolean.TRUE.equals(supMeta.get("has_shore"));

        StringBuilder excSql = new StringBuilder("""
                SELECT o.offering_id, o.offering_code, o.contract_id, k.contract_code, k.status AS contract_status,
                       k.valid_from, k.valid_to,
                       o.excursion_id, e.excursion_code, e.excursion_name, e.status::text AS definition_status,
                       e.cruise_stop_id, e.source_excursion_id,
                       e.destination_id, d.destination_name, d.status::text AS destination_status,
                       e.port_id,
                       o.unit, o.unit_cost, o.currency, o.max_quantity, o.cost_component
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                LEFT JOIN "ShoreExcursion" e ON e.shore_excursion_id=o.excursion_id
                LEFT JOIN "Destination" d ON d.destination_id=e.destination_id
                WHERE k.supplier_id=? AND o.retired_at IS NULL AND o.excursion_id IS NOT NULL
                """);
        List<Object> excParams = new java.util.ArrayList<>();
        excParams.add(supplierId);
        if (contractId != null) {
            excSql.append(" AND o.contract_id=?");
            excParams.add(contractId);
        }
        excSql.append(" ORDER BY k.status='ACTIVE' DESC, e.excursion_code, o.offering_code");

        List<SupplyCatalogExcursionEntry> excursions = new java.util.ArrayList<>();
        for (var r : jdbc.queryForList(excSql.toString(), excParams.toArray())) {
            String cStatus = String.valueOf(r.get("contract_status"));
            java.time.LocalDate vf = r.get("valid_from") instanceof java.sql.Date d ? d.toLocalDate() : null;
            java.time.LocalDate vt = r.get("valid_to") instanceof java.sql.Date d ? d.toLocalDate() : null;
            String excCode = r.get("excursion_code") == null ? null : String.valueOf(r.get("excursion_code"));
            String excName = r.get("excursion_name") == null ? null : String.valueOf(r.get("excursion_name"));
            String defStatus = r.get("definition_status") == null ? null : String.valueOf(r.get("definition_status"));
            UUID destId = (UUID) r.get("destination_id");
            String destName = r.get("destination_name") == null ? null : String.valueOf(r.get("destination_name"));
            String destStatus = r.get("destination_status") == null ? null : String.valueOf(r.get("destination_status"));
            java.math.BigDecimal unitCost = (java.math.BigDecimal) r.get("unit_cost");
            String costComp = r.get("cost_component") == null ? null : String.valueOf(r.get("cost_component"));

            boolean isDefinition = excCode != null && r.get("cruise_stop_id") == null && r.get("source_excursion_id") == null;
            boolean defActive = defStatus != null && !java.util.Set.of("CANCELLED", "INACTIVE", "RETIRED", "ARCHIVED").contains(defStatus);
            boolean destActive = destId != null && "ACTIVE".equals(destStatus);
            boolean costValid = unitCost != null && unitCost.signum() >= 0;

            List<String> blockers = new java.util.ArrayList<>();
            if (!supActive) blockers.add("SUPPLIER_INACTIVE");
            if (!supVerified) blockers.add("SUPPLIER_NOT_VERIFIED");
            if (!hasShoreCap) blockers.add("SHORE_TOUR_CAPABILITY_MISSING");
            if (!isDefinition) blockers.add("EXCURSION_DEFINITION_INVALID");
            else if (!defActive) blockers.add("EXCURSION_DEFINITION_NOT_ACTIVE");
            if (!destActive) blockers.add("DESTINATION_NOT_ACTIVE");
            if (!"ACTIVE".equals(cStatus)) blockers.add("CONTRACT_NOT_ACTIVE");
            if (vf == null || vt == null || vf.isAfter(today) || vt.isBefore(today)) blockers.add("CONTRACT_OUT_OF_WINDOW");
            if (!costValid) blockers.add("OFFERING_COST_INVALID");
            if (costComp == null) blockers.add("OFFERING_COST_COMPONENT_MISSING");

            boolean opReady = blockers.isEmpty();
            boolean planReady = supActive && hasShoreCap && isDefinition && defActive && destActive
                    && costValid && costComp != null
                    && ("ACTIVE".equals(cStatus) || "DRAFT".equals(cStatus));

            excursions.add(new SupplyCatalogExcursionEntry(
                    (UUID) r.get("offering_id"),
                    String.valueOf(r.get("offering_code")),
                    (UUID) r.get("contract_id"),
                    String.valueOf(r.get("contract_code")),
                    cStatus,
                    (UUID) r.get("excursion_id"),
                    excCode,
                    excName,
                    defStatus,
                    destId,
                    destName,
                    (UUID) r.get("port_id"),
                    String.valueOf(r.get("unit")),
                    unitCost,
                    String.valueOf(r.get("currency")),
                    (Integer) r.get("max_quantity"),
                    costComp,
                    planReady,
                    opReady,
                    List.copyOf(blockers)));
        }
        return new SupplyCatalogView(supplierId, contractId, List.copyOf(services), List.copyOf(activities),
                List.copyOf(products), List.copyOf(excursions));
    }

    private int countInt(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private List<CapabilityBlocker> findCapabilityBlockers(UUID supplierId, String capability) {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        List<CapabilityBlocker> blockers = new java.util.ArrayList<>();

        // 1. Contract offerings (only DRAFT or ACTIVE within valid_to >= today; ignore retired, expired, terminated, cancelled)
        String offeringCond = switch (capability) {
            case "ONBOARD_SERVICE" -> "o.service_id IS NOT NULL";
            case "ONBOARD_ACTIVITY" -> "o.activity_id IS NOT NULL";
            case "SHORE_TOUR" -> "o.excursion_id IS NOT NULL";
            case "CREW_SUPPLY" -> "o.workforce_position IS NOT NULL AND upper(o.workforce_position) NOT IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY')";
            case "HOUSEKEEPING_CREW" -> "o.workforce_position IS NOT NULL AND upper(o.workforce_position) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY')";
            default -> null;
        };
        if (offeringCond != null) {
            for (var r : jdbc.queryForList("""
                    SELECT o.offering_id, o.offering_code, k.contract_code, k.status AS contract_status
                    FROM "SupplierContractOffering" o
                    JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                    WHERE k.supplier_id=? AND o.retired_at IS NULL
                      AND (
                          k.status='DRAFT'
                          OR (k.status='ACTIVE' AND (k.valid_to IS NULL OR k.valid_to >= ?))
                      )
                      AND %s
                    ORDER BY k.status='ACTIVE' DESC, o.offering_code
                    """.formatted(offeringCond), supplierId, today)) {
                String cStatus = String.valueOf(r.get("contract_status"));
                boolean isDraft = "DRAFT".equals(cStatus);
                blockers.add(new CapabilityBlocker(
                        capability,
                        "CONTRACT_OFFERING",
                        String.valueOf(r.get("offering_id")),
                        String.valueOf(r.get("contract_code")) + "/" + String.valueOf(r.get("offering_code")),
                        cStatus,
                        isDraft ? "DRAFT_UNUSED" : "ACTIVE_EFFECTIVE",
                        isDraft
                                ? "Xóa hoặc ngừng áp dụng (retire) offering nháp trước khi gỡ năng lực."
                                : "Ngừng áp dụng (retire) offering hoặc kết thúc hợp đồng hiệu lực trước khi gỡ năng lực."));
            }
        }

        // 2. SupplierMenu & SupplierMenuProgramItem (ignore RETIRED or expired effective_to < today)
        if ("ONBOARD_SERVICE".equals(capability) || "ONBOARD_ACTIVITY".equals(capability)) {
            String menuCond = "ONBOARD_SERVICE".equals(capability) ? "m.service_id IS NOT NULL" : "m.activity_id IS NOT NULL";
            for (var r : jdbc.queryForList("""
                    SELECT m.menu_id, m.menu_code, m.status
                    FROM "SupplierMenu" m
                    WHERE m.supplier_id=? AND m.status<>'RETIRED'
                      AND (m.effective_to IS NULL OR m.effective_to >= ?)
                      AND %s
                    ORDER BY m.menu_code
                    """.formatted(menuCond), supplierId, today)) {
                String mStatus = String.valueOf(r.get("status"));
                boolean isDraft = "DRAFT".equals(mStatus) || "ESTIMATE".equals(mStatus);
                blockers.add(new CapabilityBlocker(
                        capability,
                        "SUPPLIER_MENU",
                        String.valueOf(r.get("menu_id")),
                        String.valueOf(r.get("menu_code")),
                        mStatus,
                        isDraft ? "DRAFT_UNUSED" : "ACTIVE_EFFECTIVE",
                        isDraft
                                ? "Xóa hoặc ngừng áp dụng (retire) menu nháp trước khi gỡ năng lực."
                                : "Ngừng áp dụng (retire) menu đang hiệu lực trước khi gỡ năng lực."));
            }

            String piCond = "ONBOARD_SERVICE".equals(capability) ? "o.service_id IS NOT NULL" : "o.activity_id IS NOT NULL";
            for (var r : jdbc.queryForList("""
                    SELECT pi.menu_id, m.menu_code, m.status, o.offering_code
                    FROM "SupplierMenuProgramItem" pi
                    JOIN "SupplierMenu" m ON m.menu_id=pi.menu_id
                    JOIN "SupplierContractOffering" o ON o.offering_id=pi.offering_id
                    WHERE m.supplier_id=? AND m.status<>'RETIRED'
                      AND (m.effective_to IS NULL OR m.effective_to >= ?)
                      AND o.retired_at IS NULL
                      AND %s
                    ORDER BY m.menu_code, o.offering_code
                    """.formatted(piCond), supplierId, today)) {
                String mStatus = String.valueOf(r.get("status"));
                boolean isDraft = "DRAFT".equals(mStatus) || "ESTIMATE".equals(mStatus);
                blockers.add(new CapabilityBlocker(
                        capability,
                        "MENU_PROGRAM_ITEM",
                        String.valueOf(r.get("menu_id")),
                        String.valueOf(r.get("menu_code")) + ":" + String.valueOf(r.get("offering_code")),
                        mStatus,
                        isDraft ? "DRAFT_UNUSED" : "ACTIVE_EFFECTIVE",
                        "Gỡ offering khỏi danh mục chương trình menu hoặc retire menu trước khi gỡ năng lực."));
            }
        }

        // 3. ShoreExcursion catalog definitions (ignore INACTIVE/RETIRED/CANCELLED/ARCHIVED & cruise occurrences)
        if ("SHORE_TOUR".equals(capability)) {
            for (var r : jdbc.queryForList("""
                    SELECT shore_excursion_id, excursion_code, status::text AS status
                    FROM "ShoreExcursion"
                    WHERE supplier_id=? AND cruise_stop_id IS NULL AND source_excursion_id IS NULL
                      AND status::text NOT IN ('INACTIVE', 'RETIRED', 'CANCELLED', 'ARCHIVED')
                    ORDER BY excursion_code
                    """, supplierId)) {
                String eStatus = String.valueOf(r.get("status"));
                boolean isDraft = "DRAFT".equals(eStatus);
                blockers.add(new CapabilityBlocker(
                        capability,
                        "SHORE_EXCURSION",
                        String.valueOf(r.get("shore_excursion_id")),
                        String.valueOf(r.get("excursion_code")),
                        eStatus,
                        isDraft ? "DRAFT_UNUSED" : "ACTIVE_EFFECTIVE",
                        isDraft
                                ? "Xóa hoặc ngừng kích hoạt tour bờ nháp trước khi gỡ năng lực SHORE_TOUR."
                                : "Ngừng kích hoạt hoặc chuyển nhà cung cấp cho tour bờ trước khi gỡ năng lực SHORE_TOUR."));
            }
        }

        // 4. Workforce teams & roster (ignore RETIRED / INACTIVE)
        if ("CREW_SUPPLY".equals(capability) || "HOUSEKEEPING_CREW".equals(capability)) {
            String teamType = "HOUSEKEEPING_CREW".equals(capability) ? "HOUSEKEEPING" : "SHIP_CREW";
            for (var r : jdbc.queryForList("""
                    SELECT team_id, team_code, status
                    FROM "SupplierWorkforceTeam"
                    WHERE supplier_id=? AND team_type=? AND status NOT IN ('RETIRED', 'INACTIVE')
                    ORDER BY team_code
                    """, supplierId, teamType)) {
                String tStatus = String.valueOf(r.get("status"));
                blockers.add(new CapabilityBlocker(
                        capability,
                        "WORKFORCE_TEAM",
                        String.valueOf(r.get("team_id")),
                        String.valueOf(r.get("team_code")),
                        tStatus,
                        "DRAFT".equals(tStatus) ? "DRAFT_UNUSED" : "ACTIVE_EFFECTIVE",
                        "Ngừng áp dụng (retire) đội ngũ nhân lực trước khi gỡ năng lực."));
            }
            String posCond = "HOUSEKEEPING_CREW".equals(capability)
                    ? "upper(position_code) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY')"
                    : "upper(position_code) NOT IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY')";
            for (var r : jdbc.queryForList("""
                    SELECT member_id, member_code, status
                    FROM "SupplierWorkforceMember"
                    WHERE supplier_id=? AND status NOT IN ('INACTIVE', 'RETIRED') AND %s
                    ORDER BY member_code
                    """.formatted(posCond), supplierId)) {
                String mStatus = String.valueOf(r.get("status"));
                blockers.add(new CapabilityBlocker(
                        capability,
                        "WORKFORCE_ROSTER",
                        String.valueOf(r.get("member_id")),
                        String.valueOf(r.get("member_code")),
                        mStatus,
                        "PENDING".equals(mStatus) ? "DRAFT_UNUSED" : "ACTIVE_EFFECTIVE",
                        "Chuyển thành viên roster sang INACTIVE trước khi gỡ năng lực."));
            }
        }

        // 5. InsuranceReferencePlan & active CruiseInsuranceSelection (ignore RETIRED / expired / completed cruises)
        if ("INSURANCE".equals(capability)) {
            for (var r : jdbc.queryForList("""
                    SELECT plan_code, status
                    FROM "InsuranceReferencePlan"
                    WHERE supplier_id=? AND status='ESTIMATE'
                      AND (effective_to IS NULL OR effective_to >= ?)
                    ORDER BY plan_code
                    """, supplierId, today)) {
                blockers.add(new CapabilityBlocker(
                        capability,
                        "INSURANCE_PLAN",
                        String.valueOf(r.get("plan_code")),
                        String.valueOf(r.get("plan_code")),
                        String.valueOf(r.get("status")),
                        "ACTIVE_EFFECTIVE",
                        "Ngừng áp dụng (retire) phương án bảo hiểm tham chiếu trước khi gỡ năng lực INSURANCE."));
            }
            for (var r : jdbc.queryForList("""
                    SELECT cis.selection_id, c.cruise_code, cis.status
                    FROM "CruiseInsuranceSelection" cis
                    JOIN "Cruise" c ON c.cruise_id=cis.cruise_id
                    WHERE cis.supplier_id=? AND cis.status<>'CANCELLED'
                      AND c.status::text NOT IN ('COMPLETED', 'CANCELLED')
                    ORDER BY c.cruise_code
                    """, supplierId)) {
                blockers.add(new CapabilityBlocker(
                        capability,
                        "CRUISE_ASSIGNMENT",
                        String.valueOf(r.get("selection_id")),
                        String.valueOf(r.get("cruise_code")),
                        String.valueOf(r.get("status")),
                        "ACTIVE_ASSIGNMENT",
                        "Hủy hoặc thay đổi nhà cung cấp bảo hiểm trên chuyến trước khi gỡ năng lực INSURANCE."));
            }
        }

        // 6. Active CruiseSupplyAssignment on non-completed/non-cancelled cruises (ignore historical/cancelled)
        if (offeringCond != null) {
            for (var r : jdbc.queryForList("""
                    SELECT a.assignment_id, c.cruise_code, a.status, o.offering_code
                    FROM "CruiseSupplyAssignment" a
                    JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                    JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                    WHERE a.supplier_id=? AND a.status IN ('DRAFT', 'CONFIRMED')
                      AND c.status::text NOT IN ('COMPLETED', 'CANCELLED')
                      AND %s
                    ORDER BY c.cruise_code, o.offering_code
                    """.formatted(offeringCond), supplierId)) {
                blockers.add(new CapabilityBlocker(
                        capability,
                        "CRUISE_ASSIGNMENT",
                        String.valueOf(r.get("assignment_id")),
                        String.valueOf(r.get("cruise_code")) + "/" + String.valueOf(r.get("offering_code")),
                        String.valueOf(r.get("status")),
                        "ACTIVE_ASSIGNMENT",
                        "Hủy phân công nguồn cung trên chuyến trước khi gỡ năng lực."));
            }
        }

        return blockers;
    }

    // =========================================================================
    // TASK 1: DRAFT Contract / Offering CRUD, Retire Offering & Remove Station
    // =========================================================================
    public Contract updateDraftContract(UUID supplierId, UUID contractId, ContractDraft input) {
        requireExternalSupplier(supplierId, true);
        if (!"DRAFT".equals(contractStatus(supplierId, contractId, true))) {
            throw supplyConflict("SUPPLIER_CONTRACT_IMMUTABLE",
                    "Chỉ được sửa hợp đồng ở trạng thái DRAFT; hợp đồng ACTIVE phải tạo version mới.");
        }
        if (input == null || input.engagementType() == null || input.validFrom() == null || input.validTo() == null
                || input.validTo().isBefore(input.validFrom()) || input.terms() == null || input.terms().isBlank()) {
            throw invalidSupply("SUPPLIER_CONTRACT_INVALID", "Thông tin hợp đồng nháp không hợp lệ.");
        }
        // Impact guard 1: cannot switch away from LONG_TERM when active stations exist on offerings of this contract
        if (input.engagementType() != Engagement.LONG_TERM && countInt("""
                SELECT COUNT(*) FROM "SupplierServiceStation" st
                JOIN "SupplierContractOffering" o ON o.offering_id=st.offering_id
                WHERE o.contract_id=? AND st.active
                """, contractId) > 0) {
            throw supplyConflict("SUPPLIER_CONTRACT_STATIONS_CONFLICT",
                    "Không thể đổi loại hợp đồng khỏi LONG_TERM khi đang có station dịch vụ hoạt động.");
        }
        // Impact guard 2: cannot shrink dates outside referenced non-retired SupplierMenu windows
        if (countInt("""
                SELECT COUNT(DISTINCT m.menu_id) FROM "SupplierMenu" m
                WHERE m.supplier_id=? AND m.status<>'RETIRED'
                  AND (
                      EXISTS (SELECT 1 FROM "SupplierContractOffering" o WHERE o.offering_id=m.offering_id AND o.contract_id=?)
                      OR EXISTS (
                          SELECT 1 FROM "SupplierMenuProgramItem" pi
                          JOIN "SupplierContractOffering" o ON o.offering_id=pi.offering_id
                          WHERE pi.menu_id=m.menu_id AND o.contract_id=?
                      )
                  )
                  AND (m.effective_from < ? OR (m.effective_to IS NOT NULL AND m.effective_to > ?))
                """, supplierId, contractId, contractId, input.validFrom(), input.validTo()) > 0) {
            throw supplyConflict("SUPPLIER_CONTRACT_DATES_CONFLICT_WITH_MENUS",
                    "Không thể thu hẹp thời hạn hợp đồng ngoài khoảng hiệu lực của menu đang liên kết.");
        }
        // Impact guard 3: cannot shrink dates outside referenced non-cancelled CruiseSupplyAssignment cruises
        if (countInt("""
                SELECT COUNT(*) FROM "CruiseSupplyAssignment" a
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                WHERE o.contract_id=? AND a.status<>'CANCELLED'
                  AND (
                      (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date < ?
                      OR ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date > ?
                  )
                """, contractId, input.validFrom(), input.validTo()) > 0) {
            throw supplyConflict("SUPPLIER_CONTRACT_DATES_CONFLICT_WITH_ASSIGNMENTS",
                    "Không thể thu hẹp thời hạn hợp đồng ngoài lịch chuyến đang tham chiếu.");
        }
        try {
            return jdbc.query("""
                    UPDATE "SupplierContract"
                    SET contract_code=COALESCE(NULLIF(btrim(?), ''), contract_code),
                        engagement_type=?, valid_from=?, valid_to=?, terms=?
                    WHERE supplier_id=? AND contract_id=? AND status='DRAFT'
                    RETURNING 
                    """ + CONTRACT_FIELDS, this::mapContract,
                    input.code(), input.engagementType().name(), input.validFrom(), input.validTo(),
                    input.terms().strip(), supplierId, contractId).stream().findFirst()
                    .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("SupplierContract", contractId));
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            throw supplyConflict("SUPPLIER_CONTRACT_CODE_EXISTS", "Mã hợp đồng đã tồn tại cho nhà cung cấp này.");
        }
    }

    public void deleteDraftContract(UUID supplierId, UUID contractId) {
        requireExternalSupplier(supplierId, true);
        if (!"DRAFT".equals(contractStatus(supplierId, contractId, true))) {
            throw supplyConflict("SUPPLIER_CONTRACT_IMMUTABLE", "Chỉ được xóa hợp đồng ở trạng thái DRAFT.");
        }
        List<String> blockers = new java.util.ArrayList<>();
        if (countInt("""
                SELECT COUNT(*) FROM "CruiseSupplyAssignment" a
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                WHERE o.contract_id=?
                """, contractId) > 0) blockers.add("CRUISE_ASSIGNMENTS");
        if (countInt("""
                SELECT COUNT(*) FROM "SupplierMenu" m
                JOIN "SupplierContractOffering" o ON o.offering_id=m.offering_id
                WHERE o.contract_id=?
                """, contractId) > 0) blockers.add("MENUS");
        if (countInt("""
                SELECT COUNT(*) FROM "SupplierMenuProgramItem" pi
                JOIN "SupplierContractOffering" o ON o.offering_id=pi.offering_id
                WHERE o.contract_id=?
                """, contractId) > 0) blockers.add("MENU_PROGRAM_ITEMS");
        if (countInt("""
                SELECT COUNT(*) FROM "SupplierWorkforceTeam" t
                JOIN "SupplierContractOffering" o ON o.offering_id=t.offering_id
                WHERE o.contract_id=?
                """, contractId) > 0) blockers.add("WORKFORCE_TEAMS");
        if (countInt("""
                SELECT COUNT(*) FROM "SupplierServiceStation" st
                JOIN "SupplierContractOffering" o ON o.offering_id=st.offering_id
                WHERE o.contract_id=?
                """, contractId) > 0) blockers.add("SERVICE_STATIONS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierContract\" WHERE previous_contract_id=?", contractId) > 0) {
            blockers.add("RENEWED_BY_CONTRACT");
        }
        if (!blockers.isEmpty()) {
            throw supplyConflict("SUPPLIER_CONTRACT_IN_USE",
                    "Không thể xóa hợp đồng nháp đang có dữ liệu liên kết: " + String.join(", ", blockers));
        }
        jdbc.update("DELETE FROM \"SupplierContractOffering\" WHERE contract_id=?", contractId);
        jdbc.update("DELETE FROM \"SupplierContract\" WHERE supplier_id=? AND contract_id=? AND status='DRAFT'", supplierId, contractId);
    }

    public Offering updateDraftOffering(UUID supplierId, UUID contractId, UUID offeringId, Offering input) {
        requireExternalSupplier(supplierId, true);
        if (!"DRAFT".equals(contractStatus(supplierId, contractId, true))) {
            throw supplyConflict("SUPPLIER_CONTRACT_IMMUTABLE", "Chỉ được sửa offering thuộc hợp đồng DRAFT.");
        }
        var existingRows = jdbc.queryForList("""
                SELECT offering_id, service_id, activity_id, excursion_id, workforce_position,
                       ship_id, area_id, fulfillment_mode, retired_at
                FROM "SupplierContractOffering" WHERE contract_id=? AND offering_id=? FOR UPDATE
                """, contractId, offeringId);
        if (existingRows.isEmpty()) {
            throw new com.casms.common.exception.ResourceNotFoundException("SupplierContractOffering", offeringId);
        }
        var ex = existingRows.getFirst();
        if (ex.get("retired_at") != null) {
            throw supplyConflict("SUPPLIER_OFFERING_RETIRED", "Offering đã ngừng áp dụng, không thể chỉnh sửa.");
        }
        ValidatedOffering v = validateOfferingInput(supplierId, input);

        String exWp = ex.get("workforce_position") == null ? null : String.valueOf(ex.get("workforce_position")).strip().toUpperCase(Locale.ROOT);
        boolean targetChanged = !Objects.equals(ex.get("service_id"), input.serviceId())
                || !Objects.equals(ex.get("activity_id"), input.activityId())
                || !Objects.equals(ex.get("excursion_id"), input.excursionId())
                || !Objects.equals(exWp, v.workforcePosition());

        // Impact guard 1: Menus referencing this offering (primary or SupplierMenuProgramItem)
        int refMenus = countInt("""
                SELECT COUNT(DISTINCT m.menu_id) FROM "SupplierMenu" m
                WHERE m.status<>'RETIRED' AND (
                    m.offering_id=? OR EXISTS (SELECT 1 FROM "SupplierMenuProgramItem" pi WHERE pi.menu_id=m.menu_id AND pi.offering_id=?)
                )
                """, offeringId, offeringId);
        if (refMenus > 0) {
            if (targetChanged) {
                throw supplyConflict("SUPPLIER_OFFERING_TARGET_IMMUTABLE_WHEN_REFERENCED",
                        "Không thể đổi đối tượng dịch vụ/hoạt động của offering đang được menu tham chiếu.");
            }
            if (v.fulfillmentMode() == FulfillmentMode.SERVICE_ONLY && countInt("""
                    SELECT COUNT(*) FROM "SupplierMenuItem" i
                    JOIN "SupplierMenu" m ON m.menu_id=i.menu_id
                    WHERE m.status<>'RETIRED' AND m.offering_id=?
                    """, offeringId) > 0) {
                throw supplyConflict("SUPPLIER_OFFERING_MODE_CONFLICT_WITH_MENU_ITEMS",
                        "Không thể chuyển offering sang SERVICE_ONLY khi menu gắn trực tiếp đang có sản phẩm.");
            }
            if (v.fulfillmentMode() == FulfillmentMode.MENU_ONLY && countInt("""
                    SELECT COUNT(*) FROM "SupplierMenuProgramItem" pi
                    JOIN "SupplierMenu" m ON m.menu_id=pi.menu_id
                    WHERE m.status<>'RETIRED' AND pi.offering_id=?
                    """, offeringId) > 0) {
                throw supplyConflict("SUPPLIER_OFFERING_MODE_CONFLICT_WITH_PROGRAM_MENU",
                        "Không thể chuyển offering sang MENU_ONLY khi đang được liên kết làm dòng chương trình trong menu.");
            }
        }

        // Impact guard 2: Workforce teams referencing this offering
        if (targetChanged && countInt(
                "SELECT COUNT(*) FROM \"SupplierWorkforceTeam\" WHERE offering_id=? AND status<>'RETIRED'",
                offeringId) > 0) {
            throw supplyConflict("SUPPLIER_OFFERING_REFERENCED_BY_WORKFORCE",
                    "Không thể đổi đối tượng/chức danh của offering đang được đội nhân lực tham chiếu.");
        }

        // Impact guard 3: Active service stations referencing this offering
        if (countInt("SELECT COUNT(*) FROM \"SupplierServiceStation\" WHERE offering_id=? AND active", offeringId) > 0) {
            if (targetChanged
                    || (input.shipId() != null && countInt("SELECT COUNT(*) FROM \"SupplierServiceStation\" WHERE offering_id=? AND active AND ship_id<>?", offeringId, input.shipId()) > 0)
                    || (input.areaId() != null && countInt("SELECT COUNT(*) FROM \"SupplierServiceStation\" WHERE offering_id=? AND active AND area_id<>?", offeringId, input.areaId()) > 0)) {
                throw supplyConflict("SUPPLIER_OFFERING_REFERENCED_BY_STATIONS",
                        "Không thể thay đổi đối tượng hoặc phạm vi tàu/khu vực mâu thuẫn với station đang hoạt động.");
            }
        }

        // Impact guard 4: Planning / cruise supply assignments referencing this offering
        if (countInt("SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE offering_id=? AND status<>'CANCELLED'", offeringId) > 0) {
            if (targetChanged) {
                throw supplyConflict("SUPPLIER_OFFERING_REFERENCED_BY_ASSIGNMENTS",
                        "Không thể đổi đối tượng cung ứng của offering đang có phân công chuyến.");
            }
            if (v.fulfillmentMode() == FulfillmentMode.SERVICE_ONLY && countInt("""
                    SELECT COUNT(*) FROM "CruiseSupplierMenuItem" cmi
                    JOIN "CruiseSupplyAssignment" a ON a.assignment_id=cmi.supply_assignment_id
                    WHERE a.offering_id=? AND a.status<>'CANCELLED'
                    """, offeringId) > 0) {
                throw supplyConflict("SUPPLIER_OFFERING_MODE_CONFLICT_WITH_ASSIGNMENTS",
                        "Không thể chuyển offering sang SERVICE_ONLY khi phân công chuyến đã chọn sản phẩm menu.");
            }
        }

        try {
            return jdbc.query("""
                    UPDATE "SupplierContractOffering"
                    SET offering_code=COALESCE(NULLIF(btrim(?), ''), offering_code),
                        service_id=?, activity_id=?, excursion_id=?, workforce_position=?,
                        ship_id=?, area_id=?, unit=?, unit_cost=?, currency=?, max_quantity=?,
                        terms=?, cost_component=?, fulfillment_mode=?, menu_goods_included_in_contract=?
                    WHERE contract_id=? AND offering_id=?
                    RETURNING 
                    """ + OFFERING_FIELDS, this::mapOffering,
                    input.code(), input.serviceId(), input.activityId(), input.excursionId(),
                    v.workforcePosition(), input.shipId(), input.areaId(), v.unit(),
                    input.unitCost(), v.currency(), input.maxQuantity(),
                    input.terms(), input.costComponent().name(), v.fulfillmentMode().name(), input.menuGoodsIncludedInContract(),
                    contractId, offeringId).stream().findFirst()
                    .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("SupplierContractOffering", offeringId));
        } catch (org.springframework.dao.DataIntegrityViolationException exDup) {
            throw supplyConflict("SUPPLIER_OFFERING_CODE_EXISTS", "Mã offering đã tồn tại trong hợp đồng.");
        }
    }

    public void deleteDraftOffering(UUID supplierId, UUID contractId, UUID offeringId) {
        requireExternalSupplier(supplierId, true);
        if (!"DRAFT".equals(contractStatus(supplierId, contractId, true))) {
            throw supplyConflict("SUPPLIER_CONTRACT_IMMUTABLE", "Chỉ được xóa offering thuộc hợp đồng DRAFT; hợp đồng ACTIVE hãy dùng retire.");
        }
        if (countInt("SELECT COUNT(*) FROM \"SupplierContractOffering\" WHERE contract_id=? AND offering_id=?", contractId, offeringId) == 0) {
            throw new com.casms.common.exception.ResourceNotFoundException("SupplierContractOffering", offeringId);
        }
        List<String> blockers = new java.util.ArrayList<>();
        if (countInt("SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE offering_id=?", offeringId) > 0) blockers.add("CRUISE_ASSIGNMENTS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierMenu\" WHERE offering_id=?", offeringId) > 0) blockers.add("MENUS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierMenuProgramItem\" WHERE offering_id=?", offeringId) > 0) blockers.add("MENU_PROGRAM_ITEMS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierWorkforceTeam\" WHERE offering_id=?", offeringId) > 0) blockers.add("WORKFORCE_TEAMS");
        if (countInt("SELECT COUNT(*) FROM \"SupplierServiceStation\" WHERE offering_id=?", offeringId) > 0) blockers.add("SERVICE_STATIONS");
        if (!blockers.isEmpty()) {
            throw supplyConflict("SUPPLIER_OFFERING_IN_USE",
                    "Không thể xóa offering đang được tham chiếu: " + String.join(", ", blockers));
        }
        jdbc.update("DELETE FROM \"SupplierContractOffering\" WHERE contract_id=? AND offering_id=?", contractId, offeringId);
    }

    public Offering retireOffering(UUID supplierId, UUID contractId, UUID offeringId, String reason) {
        requireExternalSupplier(supplierId, true);
        contractStatus(supplierId, contractId, true);
        String cleanReason = (reason == null || reason.isBlank()) ? "Ngừng cung ứng theo yêu cầu quản lý." : reason.strip();
        return jdbc.query("""
                UPDATE "SupplierContractOffering"
                SET retired_at=COALESCE(retired_at, now()),
                    retired_reason=COALESCE(NULLIF(btrim(?), ''), retired_reason)
                WHERE contract_id=? AND offering_id=?
                RETURNING 
                """ + OFFERING_FIELDS, this::mapOffering, cleanReason, contractId, offeringId)
                .stream().findFirst()
                .orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException("SupplierContractOffering", offeringId));
    }

    public void removeStation(UUID supplierId, UUID contractId, UUID offeringId, UUID shipId) {
        requireExternalSupplier(supplierId, true);
        contractStatus(supplierId, contractId, true);
        if (countInt("SELECT COUNT(*) FROM \"SupplierContractOffering\" WHERE contract_id=? AND offering_id=?", contractId, offeringId) == 0) {
            throw new com.casms.common.exception.ResourceNotFoundException("SupplierContractOffering", offeringId);
        }
        var stRows = jdbc.queryForList(
                "SELECT station_id FROM \"SupplierServiceStation\" WHERE offering_id=? AND ship_id=? FOR UPDATE",
                offeringId, shipId);
        if (stRows.isEmpty()) {
            throw new com.casms.common.exception.ResourceNotFoundException("SupplierServiceStation", shipId);
        }
        UUID stationId = (UUID) stRows.getFirst().get("station_id");
        if (countInt("SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE station_id=? AND status<>'CANCELLED'", stationId) > 0) {
            throw supplyConflict("SUPPLIER_STATION_IN_USE",
                    "Không thể gỡ station đang được sử dụng trong phân công chuyến chưa hủy.");
        }
        if (countInt("SELECT COUNT(*) FROM \"CruiseSupplyAssignment\" WHERE station_id=?", stationId) > 0) {
            // Preserve historical FK by deactivating instead of hard-deleting
            jdbc.update("UPDATE \"SupplierServiceStation\" SET active=false, revision=revision+1 WHERE station_id=?", stationId);
        } else {
            jdbc.update("DELETE FROM \"SupplierServiceStation\" WHERE station_id=?", stationId);
        }
    }
}
