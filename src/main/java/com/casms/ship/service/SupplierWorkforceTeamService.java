package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SupplierWorkforceTeamService {
    public enum SaveIntent { SAVE_DRAFT, SAVE_AND_APPLY }
    private static final Set<String> TEAM_TYPES = Set.of("SHIP_CREW", "HOUSEKEEPING");
    private static final Set<String> HOUSEKEEPING_POSITIONS = Set.of("HOUSEKEEPING", "HOUSEKEEPING_SUPERVISOR", "LAUNDRY");
    private static final Set<String> TRAFFIC_SCOPES = Set.of("DOMESTIC", "INTERNATIONAL", "ALL");
    private static final Set<String> PRICING_UNITS = Set.of("TEAM_TRIP", "TEAM_DAY", "PERSON_TRIP", "PERSON_DAY");
    private static final Set<String> COST_COMPONENTS = Set.of("ALL_IN", "DIRECT_NON_LABOR");

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public record TeamMemberView(UUID memberId, String memberCode, String fullName, String positionCode,
                                 String credentialType, String credentialReference, LocalDate credentialValidUntil,
                                 String status) {}

    public record PlanningSlotView(String slotCode, String positionCode, String displayName, boolean actualPerson) {}

    public record TeamView(UUID teamId, UUID supplierId, String supplierName, String teamCode, String teamName,
                           String teamType, UUID offeringId, UUID shipTypeId, UUID shipId, String trafficScope,
                           int minPassengers, int maxPassengers, Integer maxCabins,
                           int minTripDays, int maxTripDays, int plannedHeadcount, int actualRosterCount,
                           Map<String, Integer> roleCounts, String pricingUnit,
                           BigDecimal referenceUnitCostVnd, BigDecimal offeringUnitCostVnd, String costComponent,
                           String status, String evidence, String sourceUrl, long revision,
                           List<TeamMemberView> members,
                           boolean planningReady, boolean operationalReady, String dataOrigin,
                           List<String> operationalBlockers, List<PlanningSlotView> planningSlots) {}

    public record TeamInput(String teamCode, String teamName, String teamType, UUID offeringId,
                            UUID shipTypeId, UUID shipId, String trafficScope,
                            int minPassengers, int maxPassengers, Integer maxCabins,
                            int minTripDays, int maxTripDays, int plannedHeadcount,
                            Map<String, Integer> roleCounts, String pricingUnit,
                            BigDecimal referenceUnitCostVnd, String costComponent,
                            String evidence, String sourceUrl, Long expectedRevision) {}

    public record RequirementView(UUID requirementId, String requirementCode, long revision,
                                  UUID shipTypeId, UUID shipId, String trafficScope,
                                  int maxServicePassengers, int minCrew, int minHousekeeping,
                                  Map<String, Integer> minimumRoleCounts, Map<String, Object> credentialRequirements,
                                  String evidence, LocalDate effectiveFrom, LocalDate effectiveTo,
                                  String status, UUID approvedBy, Instant approvedAt,
                                  boolean planningReady, boolean operationalReady, String dataOrigin,
                                  boolean canEdit, boolean canApprove, List<String> blockers,
                                  UUID predecessorId, int businessVersion, String effectiveStatus) {}

    public record RequirementInput(String requirementCode, UUID shipTypeId, UUID shipId, String trafficScope,
                                   int maxServicePassengers, int minCrew, int minHousekeeping,
                                   Map<String, Integer> minimumRoleCounts, Map<String, Object> credentialRequirements,
                                   String evidence, LocalDate effectiveFrom, LocalDate effectiveTo,
                                   Long expectedRevision) {}

    @Transactional(readOnly = true)
    public List<TeamView> listTeams(UUID supplierId) {
        requireSupplierExists(supplierId);
        List<UUID> teamIds = jdbc.queryForList(
                "SELECT team_id FROM \"SupplierWorkforceTeam\" WHERE supplier_id=? ORDER BY team_code, team_id",
                UUID.class, supplierId);
        List<TeamView> result = new ArrayList<>(teamIds.size());
        for (UUID tid : teamIds) {
            result.add(readTeam(supplierId, tid));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public TeamView getTeam(UUID supplierId, UUID teamId) {
        return readTeam(supplierId, teamId);
    }

    @Transactional
    public TeamView createTeam(UUID supplierId, TeamInput input) {
        requireSupplierForUpdate(supplierId);
        validateTeamInput(input, true);
        String teamType = normalize(input.teamType());
        requireTeamCapability(supplierId, teamType);
        if (input.offeringId() != null) {
            validateOfferingBelongsToSupplier(supplierId, input.offeringId(), teamType, false);
        }
        UUID teamId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO "SupplierWorkforceTeam" (
                        team_id, supplier_id, team_code, team_name, team_type, offering_id,
                        ship_type_id, ship_id, traffic_scope, min_passengers, max_passengers, max_cabins,
                        min_trip_days, max_trip_days, planned_headcount, role_counts, pricing_unit,
                        reference_unit_cost_vnd, cost_component, status, evidence, source_url, revision
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, 'DRAFT', ?, ?, 1)
                    """,
                    teamId, supplierId, input.teamCode().trim(), input.teamName().trim(),
                    normalize(input.teamType()), input.offeringId(),
                    input.shipTypeId(), input.shipId(), normalize(input.trafficScope()),
                    input.minPassengers(), input.maxPassengers(), input.maxCabins(),
                    input.minTripDays(), input.maxTripDays(), input.plannedHeadcount(),
                    writeJson(normalizeRoleCounts(input.roleCounts())), normalize(input.pricingUnit()),
                    input.referenceUnitCostVnd(),
                    input.costComponent() == null ? "ALL_IN" : normalize(input.costComponent()),
                    input.evidence().trim(), blankToNull(input.sourceUrl()));
        } catch (DataIntegrityViolationException e) {
            throw conflict("WORKFORCE_TEAM_DUPLICATE", "Mã đội ngũ hoặc offering đã được gán cho đội khác.");
        }
        return readTeam(supplierId, teamId);
    }

    @Transactional
    public TeamView updateTeam(UUID supplierId, UUID teamId, TeamInput input) {
        requireSupplierExists(supplierId);
        validateTeamInput(input, false);
        var row = lockTeamRow(supplierId, teamId);
        String status = String.valueOf(row.get("status"));
        long currentRev = ((Number) row.get("revision")).longValue();
        if ("ACTIVE".equals(status) || "RETIRED".equals(status)) {
            throw conflict("WORKFORCE_TEAM_IMMUTABLE", "Đội ngũ ở trạng thái " + status + " không thể chỉnh sửa trực tiếp.");
        }
        if (input.expectedRevision() != null && input.expectedRevision() != currentRev) {
            throw conflict("WORKFORCE_TEAM_REVISION_STALE", "Phiên bản đội ngũ đã thay đổi; vui lòng tải lại.");
        }
        String teamType = normalize(input.teamType());
        requireTeamCapability(supplierId, teamType);
        if (input.offeringId() != null) {
            validateOfferingBelongsToSupplier(supplierId, input.offeringId(), teamType, false);
        }
        try {
            jdbc.update("""
                    UPDATE "SupplierWorkforceTeam"
                    SET team_name=?, team_type=?, offering_id=?, ship_type_id=?, ship_id=?, traffic_scope=?,
                        min_passengers=?, max_passengers=?, max_cabins=?, min_trip_days=?, max_trip_days=?,
                        planned_headcount=?, role_counts=?::jsonb, pricing_unit=?, reference_unit_cost_vnd=?,
                        cost_component=?, evidence=?, source_url=?,
                        status=CASE WHEN status='ESTIMATE' THEN 'DRAFT' ELSE status END,
                        revision=revision+1
                    WHERE supplier_id=? AND team_id=?
                    """,
                    input.teamName().trim(), normalize(input.teamType()), input.offeringId(),
                    input.shipTypeId(), input.shipId(), normalize(input.trafficScope()),
                    input.minPassengers(), input.maxPassengers(), input.maxCabins(),
                    input.minTripDays(), input.maxTripDays(), input.plannedHeadcount(),
                    writeJson(normalizeRoleCounts(input.roleCounts())), normalize(input.pricingUnit()),
                    input.referenceUnitCostVnd(),
                    input.costComponent() == null ? "ALL_IN" : normalize(input.costComponent()),
                    input.evidence().trim(), blankToNull(input.sourceUrl()),
                    supplierId, teamId);
        } catch (DataIntegrityViolationException e) {
            throw conflict("WORKFORCE_TEAM_CONFLICT", "Offering đã được gán cho đội ngũ khác.");
        }
        return readTeam(supplierId, teamId);
    }

    @Transactional
    public TeamView replaceMembers(UUID supplierId, UUID teamId, List<UUID> memberIds, long expectedRevision) {
        requireSupplierExists(supplierId);
        var row = lockTeamRow(supplierId, teamId);
        long currentRev = ((Number) row.get("revision")).longValue();
        String status = String.valueOf(row.get("status"));
        if ("RETIRED".equals(status)) {
            throw conflict("WORKFORCE_TEAM_RETIRED", "Không thể cập nhật roster cho đội ngũ đã ngừng sử dụng.");
        }
        if (expectedRevision != currentRev) {
            throw conflict("WORKFORCE_TEAM_REVISION_STALE", "Phiên bản đội ngũ đã thay đổi; vui lòng tải lại.");
        }
        String teamType = String.valueOf(row.get("team_type"));
        requireTeamCapability(supplierId, teamType);
        List<UUID> distinct = memberIds == null ? List.of() : memberIds.stream().distinct().sorted().toList();
        for (UUID memberId : distinct) {
            var memberRows = jdbc.queryForList("""
                    SELECT position_code FROM "SupplierWorkforceMember"
                    WHERE member_id=? AND supplier_id=?
                    """, memberId, supplierId);
            if (memberRows.isEmpty()) {
                throw invalid("WORKFORCE_MEMBER_SUPPLIER_MISMATCH",
                        "Thành viên " + memberId + " không thuộc nhà cung cấp này.");
            }
            String pos = normalize(String.valueOf(memberRows.getFirst().get("position_code")));
            if (!positionMatchesTeamType(pos, teamType)) {
                throw invalid("WORKFORCE_MEMBER_POSITION_MISMATCH",
                        "Chức danh " + pos + " không phù hợp với loại đội ngũ " + teamType + ".");
            }
        }
        jdbc.update("DELETE FROM \"SupplierWorkforceTeamMember\" WHERE team_id=?", teamId);
        for (UUID memberId : distinct) {
            jdbc.update("INSERT INTO \"SupplierWorkforceTeamMember\" (team_id, member_id) VALUES (?, ?)", teamId, memberId);
        }
        jdbc.update("UPDATE \"SupplierWorkforceTeam\" SET revision=revision+1 WHERE team_id=?", teamId);
        if ("ACTIVE".equals(status)) {
            validateActivationRequirements(supplierId, teamId);
        }
        return readTeam(supplierId, teamId);
    }

    @Transactional
    public TeamView activateTeam(UUID supplierId, UUID teamId, Long expectedRevision) {
        requireSupplierExists(supplierId);
        var row = lockTeamRow(supplierId, teamId);
        long currentRev = ((Number) row.get("revision")).longValue();
        String status = String.valueOf(row.get("status"));
        if ("RETIRED".equals(status)) {
            throw conflict("WORKFORCE_TEAM_RETIRED", "Không thể kích hoạt đội ngũ đã RETIRED.");
        }
        if (expectedRevision != null && expectedRevision != currentRev) {
            throw conflict("WORKFORCE_TEAM_REVISION_STALE", "Phiên bản đội ngũ đã thay đổi; vui lòng tải lại.");
        }
        validateActivationRequirements(supplierId, teamId);
        jdbc.update("UPDATE \"SupplierWorkforceTeam\" SET status='ACTIVE', revision=revision+1 WHERE team_id=?", teamId);
        return readTeam(supplierId, teamId);
    }

    @Transactional
    public TeamView retireTeam(UUID supplierId, UUID teamId) {
        requireSupplierExists(supplierId);
        lockTeamRow(supplierId, teamId);
        jdbc.update("UPDATE \"SupplierWorkforceTeam\" SET status='RETIRED', revision=revision+1 WHERE team_id=?", teamId);
        return readTeam(supplierId, teamId);
    }

    // ---- ShipWorkforceRequirement OPS APIs ----

    @Transactional(readOnly = true)
    public List<RequirementView> listRequirements(UUID shipId, UUID shipTypeId, String status) {
        StringBuilder sql = new StringBuilder("""
                SELECT requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope,
                       max_service_passengers, min_crew, min_housekeeping, minimum_role_counts::text,
                       credential_requirements::text, evidence, effective_from, effective_to,
                       status, approved_by, approved_at, predecessor_id, business_version
                FROM "ShipWorkforceRequirement"
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (shipId != null) {
            sql.append(" AND ship_id=?");
            params.add(shipId);
        }
        if (shipTypeId != null) {
            sql.append(" AND ship_type_id=?");
            params.add(shipTypeId);
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status=?");
            params.add(normalize(status));
        }
        sql.append(" ORDER BY requirement_code, revision DESC");
        return jdbc.query(sql.toString(), (rs, i) -> mapRequirement(rs), params.toArray());
    }

    @Transactional(readOnly = true)
    public RequirementView getRequirement(UUID requirementId) {
        return readRequirement(requirementId);
    }

    @Transactional
    public RequirementView saveRequirement(UUID requirementId, RequirementInput input, SaveIntent intent,
                                           CasmsPrincipal actor) {
        if (intent == SaveIntent.SAVE_AND_APPLY) {
            jdbc.execute("LOCK TABLE \"ShipWorkforceRequirement\" IN SHARE ROW EXCLUSIVE MODE");
            if (requirementId != null && input.expectedRevision() == null) {
                throw conflict("WORKFORCE_REQUIREMENT_REVISION_STALE", "Cần phiên bản định biên hiện hành để lưu và áp dụng.");
            }
        }
        RequirementView saved = requirementId == null ? createRequirement(input) : updateRequirement(requirementId, input);
        return intent == SaveIntent.SAVE_AND_APPLY
                ? approveRequirement(saved.requirementId(), saved.revision(), actor) : saved;
    }

    @Transactional
    public RequirementView createSuccessor(UUID predecessorId, RequirementInput input, SaveIntent intent,
                                            CasmsPrincipal actor) {
        jdbc.execute("LOCK TABLE \"ShipWorkforceRequirement\" IN SHARE ROW EXCLUSIVE MODE");
        var previous = lockRequirementRow(predecessorId);
        if (!"APPROVED".equals(previous.get("status"))) {
            throw conflict("WORKFORCE_REQUIREMENT_SUCCESSOR_SOURCE_INVALID", "Chỉ tạo phiên bản mới từ định biên đã xác nhận áp dụng.");
        }
        if (input.expectedRevision() == null || input.expectedRevision() != ((Number) previous.get("revision")).longValue()) {
            throw conflict("WORKFORCE_REQUIREMENT_REVISION_STALE", "Định biên nguồn đã thay đổi; vui lòng tải lại.");
        }
        RequirementView saved = createRequirement(input);
        jdbc.update("""
                UPDATE "ShipWorkforceRequirement" SET predecessor_id=?, business_version=? WHERE requirement_id=?
                """, predecessorId, ((Number) previous.get("business_version")).intValue() + 1, saved.requirementId());
        // The old effective interval is deliberately immutable. Activation uses the same overlap gate.
        return intent == SaveIntent.SAVE_AND_APPLY
                ? approveRequirement(saved.requirementId(), saved.revision(), actor) : readRequirement(saved.requirementId());
    }

    @Transactional
    public RequirementView createRequirement(RequirementInput input) {
        jdbc.execute("LOCK TABLE \"ShipWorkforceRequirement\" IN SHARE ROW EXCLUSIVE MODE");
        validateRequirementInput(input);
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "ShipWorkforceRequirement" WHERE requirement_code=?)
                """, Boolean.class, input.requirementCode().trim()))) {
            throw conflict("WORKFORCE_REQUIREMENT_DUPLICATE", "Mã định biên đã tồn tại. Chọn mã khác cho phiên bản mới.");
        }
        UUID reqId = UUID.randomUUID();
        try {
            jdbc.update("""
                    INSERT INTO "ShipWorkforceRequirement" (
                        requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope,
                        max_service_passengers, min_crew, min_housekeeping, minimum_role_counts,
                        credential_requirements, evidence, effective_from, effective_to, status
                    ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, 'DRAFT')
                    """,
                    reqId, input.requirementCode().trim(), input.shipTypeId(), input.shipId(),
                    normalize(input.trafficScope()), input.maxServicePassengers(),
                    input.minCrew(), input.minHousekeeping(),
                    writeJson(normalizeRoleCounts(input.minimumRoleCounts())),
                    writeJson(input.credentialRequirements() == null ? Map.of() : input.credentialRequirements()),
                    input.evidence().trim(),
                    Date.valueOf(input.effectiveFrom()),
                    input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()));
        } catch (DataIntegrityViolationException e) {
            throw conflict("WORKFORCE_REQUIREMENT_DUPLICATE", "Mã định mức đội ngũ đã tồn tại.");
        }
        return readRequirement(reqId);
    }

    @Transactional
    public RequirementView updateRequirement(UUID requirementId, RequirementInput input) {
        jdbc.execute("LOCK TABLE \"ShipWorkforceRequirement\" IN SHARE ROW EXCLUSIVE MODE");
        validateRequirementInput(input);
        var row = lockRequirementRow(requirementId);
        String status = String.valueOf(row.get("status"));
        long currentRev = ((Number) row.get("revision")).longValue();
        if ("APPROVED".equals(status) || "RETIRED".equals(status)) {
            throw conflict("WORKFORCE_REQUIREMENT_IMMUTABLE", "Định mức đã duyệt hoặc ngừng sử dụng không thể sửa trực tiếp.");
        }
        if (input.expectedRevision() != null && input.expectedRevision() != currentRev) {
            throw conflict("WORKFORCE_REQUIREMENT_REVISION_STALE", "Phiên bản định mức đã thay đổi.");
        }
        jdbc.update("""
                UPDATE "ShipWorkforceRequirement"
                SET ship_type_id=?, ship_id=?, traffic_scope=?, max_service_passengers=?,
                    min_crew=?, min_housekeeping=?, minimum_role_counts=?::jsonb,
                    credential_requirements=?::jsonb, evidence=?, effective_from=?, effective_to=?,
                    status='DRAFT', revision=revision+1
                WHERE requirement_id=?
                """,
                input.shipTypeId(), input.shipId(), normalize(input.trafficScope()),
                input.maxServicePassengers(), input.minCrew(), input.minHousekeeping(),
                writeJson(normalizeRoleCounts(input.minimumRoleCounts())),
                writeJson(input.credentialRequirements() == null ? Map.of() : input.credentialRequirements()),
                input.evidence().trim(),
                Date.valueOf(input.effectiveFrom()),
                input.effectiveTo() == null ? null : Date.valueOf(input.effectiveTo()),
                requirementId);
        return readRequirement(requirementId);
    }

    @Transactional
    public RequirementView approveRequirement(UUID requirementId, Long expectedRevision, CasmsPrincipal actor) {
        // Serialize catalog activation, including concurrent requests for different requirement IDs.
        jdbc.execute("LOCK TABLE \"ShipWorkforceRequirement\" IN SHARE ROW EXCLUSIVE MODE");
        var row = lockRequirementRow(requirementId);
        String status = String.valueOf(row.get("status"));
        long currentRev = ((Number) row.get("revision")).longValue();
        if ("RETIRED".equals(status)) {
            throw conflict("WORKFORCE_REQUIREMENT_RETIRED", "Không thể duyệt định mức đã RETIRED.");
        }
        if ("APPROVED".equals(status)) {
            throw conflict("WORKFORCE_REQUIREMENT_ALREADY_APPROVED", "Định mức đã được phê duyệt và không thể duyệt lại.");
        }
        if (expectedRevision != null && expectedRevision != currentRev) {
            throw conflict("WORKFORCE_REQUIREMENT_REVISION_STALE", "Phiên bản định mức đã thay đổi.");
        }
        UUID shipId = (UUID) row.get("ship_id");
        UUID shipTypeId = (UUID) row.get("ship_type_id");
        String trafficScope = row.get("traffic_scope") == null ? null : String.valueOf(row.get("traffic_scope"));
        int maxPax = ((Number) row.get("max_service_passengers")).intValue();
        int minCrew = ((Number) row.get("min_crew")).intValue();
        int minHk = ((Number) row.get("min_housekeeping")).intValue();
        Map<String, Integer> roleCounts = parseRoleCounts(row.get("minimum_role_counts_json") == null ? null : String.valueOf(row.get("minimum_role_counts_json")));
        String evidence = row.get("evidence") == null ? null : String.valueOf(row.get("evidence"));
        LocalDate effectiveFrom = toLocalDate(row.get("effective_from"));
        LocalDate effectiveTo = toLocalDate(row.get("effective_to"));

        List<String> blockers = evaluateRequirementApprovalBlockers(
                requirementId, shipId, shipTypeId, trafficScope, maxPax, minCrew, minHk,
                roleCounts, evidence, effectiveFrom, effectiveTo, status);
        if (!blockers.isEmpty()) {
            String primary = blockers.getFirst();
            if ("WORKFORCE_REQUIREMENT_SCOPE_OVERLAP".equals(primary)) {
                throw new BusinessException(HttpStatus.CONFLICT, primary,
                        "Đã tồn tại định mức APPROVED trùng phạm vi tàu/loại tàu, tuyến và khoảng thời gian hiệu lực.",
                        Map.of("blockers", blockers));
            }
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, primary,
                    requirementBlockerMessage(primary),
                    Map.of("blockers", blockers));
        }
        jdbc.update("""
                UPDATE "ShipWorkforceRequirement"
                SET status='APPROVED', approved_by=?, approved_at=now(), revision=revision+1
                WHERE requirement_id=?
                """, actor.getUserId(), requirementId);
        return readRequirement(requirementId);
    }

    @Transactional
    public RequirementView retireRequirement(UUID requirementId) {
        jdbc.execute("LOCK TABLE \"ShipWorkforceRequirement\" IN SHARE ROW EXCLUSIVE MODE");
        lockRequirementRow(requirementId);
        jdbc.update("UPDATE \"ShipWorkforceRequirement\" SET status='RETIRED', revision=revision+1 WHERE requirement_id=?",
                requirementId);
        return readRequirement(requirementId);
    }

    // ---- Internal helpers ----

    private void validateActivationRequirements(UUID supplierId, UUID teamId) {
        var row = jdbc.queryForMap("""
                SELECT t.team_type, t.offering_id, t.planned_headcount, t.role_counts::text AS role_counts_json,
                       s.status AS supplier_status, s.verification_status, COALESCE(s.supplier_type,'') AS supplier_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) AS is_internal_ship,
                       EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id
                           AND c.capability=CASE WHEN t.team_type='HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END) AS has_cap
                FROM "SupplierWorkforceTeam" t
                JOIN "Supplier" s ON s.supplier_id=t.supplier_id
                WHERE t.supplier_id=? AND t.team_id=?
                """, supplierId, teamId);
        if (!"ACTIVE".equals(row.get("supplier_status")) || !"VERIFIED".equals(row.get("verification_status"))
                || Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                        .contains(String.valueOf(row.get("supplier_type")))
                || Boolean.TRUE.equals(row.get("is_internal_ship"))
                || !Boolean.TRUE.equals(row.get("has_cap"))) {
            throw invalid("WORKFORCE_TEAM_SUPPLIER_NOT_VERIFIED",
                    "Chỉ kích hoạt đội ngũ khi nhà cung cấp ACTIVE, VERIFIED và có đúng năng lực cung ứng.");
        }
        UUID offeringId = (UUID) row.get("offering_id");
        if (offeringId == null) {
            throw invalid("WORKFORCE_TEAM_OFFERING_REQUIRED",
                    "Đội ngũ phải gắn với offering hợp đồng ACTIVE trước khi kích hoạt.");
        }
        String teamType = String.valueOf(row.get("team_type"));
        validateOfferingBelongsToSupplier(supplierId, offeringId, teamType, true);
        int plannedHeadcount = ((Number) row.get("planned_headcount")).intValue();
        Map<String, Integer> expectedRoles = parseRoleCounts(String.valueOf(row.get("role_counts_json")));
        int roleSum = expectedRoles.values().stream().mapToInt(Integer::intValue).sum();
        if (plannedHeadcount <= 0 || expectedRoles.isEmpty() || roleSum != plannedHeadcount) {
            throw invalid("WORKFORCE_PACKAGE_COMPOSITION_INVALID",
                    "Tổng số lượng theo cơ cấu chức danh (" + roleSum + ") phải bằng số người/gói (" + plannedHeadcount + ").");
        }
        for (String roleKey : expectedRoles.keySet()) {
            if (!positionMatchesTeamType(normalize(roleKey), teamType)) {
                throw invalid("WORKFORCE_PACKAGE_ROLE_GROUP_MISMATCH",
                        "Chức danh " + roleKey + " không thuộc nhóm cung ứng " + teamType + ".");
            }
        }
        int captainCount = expectedRoles.getOrDefault("CAPTAIN", 0);
        if ("SHIP_CREW".equals(teamType) && captainCount > 1) {
            throw invalid("WORKFORCE_PACKAGE_CAPTAIN_LIMIT_EXCEEDED",
                    "Mỗi gói vận hành tàu (SHIP_CREW) chỉ được cấu hình tối đa 1 thuyền trưởng (CAPTAIN).");
        }
        // Sync canonical offering package metadata on activation (no roster required — WF-R02)
        jdbc.update("""
                UPDATE "SupplierContractOffering"
                SET workforce_group = ?,
                    headcount_per_package = ?,
                    role_counts = CAST(? AS jsonb),
                    package_status = 'ACTIVE',
                    package_revision = package_revision + 1
                WHERE offering_id = ?
                """, teamType, plannedHeadcount, String.valueOf(row.get("role_counts_json")), offeringId);
    }

    private void requireTeamCapability(UUID supplierId, String teamType) {
        String requiredCap = "HOUSEKEEPING".equals(teamType) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
        boolean hasCap = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "SupplierCapability"
                    WHERE supplier_id=? AND capability=?
                )
                """, Boolean.class, supplierId, requiredCap));
        if (!hasCap) {
            throw invalid("WORKFORCE_TEAM_CAPABILITY_MISSING",
                    "Nhà cung cấp không có năng lực " + requiredCap + " để quản lý đội ngũ " + teamType + ".");
        }
    }

    private boolean positionMatchesTeamType(String positionCode, String teamType) {
        boolean isHk = HOUSEKEEPING_POSITIONS.contains(positionCode);
        return "HOUSEKEEPING".equals(teamType) ? isHk : !isHk;
    }

    private void validateOfferingBelongsToSupplier(UUID supplierId, UUID offeringId, String teamType, boolean requireActiveContract) {
        var rows = jdbc.queryForList("""
                SELECT k.supplier_id, k.status AS contract_status, o.workforce_position, o.area_id, o.cost_component, o.retired_at
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE o.offering_id=?
                """, offeringId);
        if (rows.isEmpty()) {
            throw invalid("WORKFORCE_OFFERING_NOT_FOUND", "Không tìm thấy offering hợp đồng.");
        }
        var o = rows.getFirst();
        if (!supplierId.equals(o.get("supplier_id"))) {
            throw invalid("WORKFORCE_OFFERING_SUPPLIER_MISMATCH", "Offering không thuộc nhà cung cấp này.");
        }
        if (o.get("retired_at") != null) {
            throw invalid("WORKFORCE_OFFERING_RETIRED", "Offering đã ngừng áp dụng, không thể chọn mới.");
        }
        if (o.get("workforce_position") == null || o.get("area_id") != null || o.get("cost_component") == null) {
            throw invalid("WORKFORCE_OFFERING_INVALID", "Offering phải là offering cung ứng nhân sự hợp lệ.");
        }
        String wp = normalize(String.valueOf(o.get("workforce_position")));
        if (teamType != null && !positionMatchesTeamType(wp, teamType)) {
            throw invalid("WORKFORCE_OFFERING_GROUP_MISMATCH",
                    "Offering vị trí " + wp + " không phù hợp với loại đội ngũ " + teamType + ".");
        }
        if (requireActiveContract && !"ACTIVE".equals(o.get("contract_status"))) {
            throw invalid("WORKFORCE_CONTRACT_NOT_ACTIVE", "Hợp đồng của offering phải ở trạng thái ACTIVE.");
        }
    }

    private void validateTeamInput(TeamInput input, boolean creating) {
        if (input == null) throw invalid("WORKFORCE_TEAM_INVALID", "Thiếu thông tin đội ngũ.");
        if (creating && (input.teamCode() == null || input.teamCode().isBlank())) {
            throw invalid("WORKFORCE_TEAM_CODE_REQUIRED", "Mã đội ngũ không được để trống.");
        }
        if (input.teamName() == null || input.teamName().isBlank()) {
            throw invalid("WORKFORCE_TEAM_NAME_REQUIRED", "Tên đội ngũ không được để trống.");
        }
        String teamType = normalize(input.teamType());
        if (!TEAM_TYPES.contains(teamType)) {
            throw invalid("WORKFORCE_TEAM_TYPE_INVALID", "teamType phải là SHIP_CREW hoặc HOUSEKEEPING.");
        }
        if (!TRAFFIC_SCOPES.contains(normalize(input.trafficScope()))) {
            throw invalid("WORKFORCE_TRAFFIC_SCOPE_INVALID", "trafficScope phải là DOMESTIC, INTERNATIONAL hoặc ALL.");
        }
        if (!PRICING_UNITS.contains(normalize(input.pricingUnit()))) {
            throw invalid("WORKFORCE_PRICING_UNIT_INVALID", "pricingUnit phải là TEAM_TRIP, TEAM_DAY, PERSON_TRIP hoặc PERSON_DAY.");
        }
        if (input.costComponent() != null && !COST_COMPONENTS.contains(normalize(input.costComponent()))) {
            throw invalid("WORKFORCE_COST_COMPONENT_INVALID", "costComponent phải là ALL_IN hoặc DIRECT_NON_LABOR.");
        }
        if (input.minPassengers() < 0 || input.maxPassengers() <= 0 || input.maxPassengers() < input.minPassengers()) {
            throw invalid("WORKFORCE_PASSENGER_RANGE_INVALID", "Khoảng số hành khách không hợp lệ.");
        }
        if (input.maxCabins() != null && input.maxCabins() <= 0) {
            throw invalid("WORKFORCE_CABIN_LIMIT_INVALID", "Số cabin tối đa phải > 0.");
        }
        if (input.minTripDays() <= 0 || input.maxTripDays() < input.minTripDays()) {
            throw invalid("WORKFORCE_TRIP_DAYS_INVALID", "Khoảng số ngày chuyến không hợp lệ.");
        }
        if (input.plannedHeadcount() <= 0 || input.referenceUnitCostVnd() == null || input.referenceUnitCostVnd().signum() <= 0) {
            throw invalid("WORKFORCE_HEADCOUNT_OR_COST_INVALID", "Số nhân sự dự kiến và đơn giá tham chiếu phải > 0.");
        }
        if (input.evidence() == null || input.evidence().isBlank()) {
            throw invalid("WORKFORCE_EVIDENCE_REQUIRED", "Cần ghi rõ căn cứ/chứng cứ cấu hình đội ngũ.");
        }
        Map<String, Integer> roles = normalizeRoleCounts(input.roleCounts());
        for (String pos : roles.keySet()) {
            if (!positionMatchesTeamType(pos, teamType)) {
                throw invalid("WORKFORCE_TEAM_POSITION_GROUP_MISMATCH",
                        "Chức danh " + pos + " không thuộc nhóm đội ngũ " + teamType + ".");
            }
        }
        int sum = roles.values().stream().mapToInt(Integer::intValue).sum();
        if (roles.isEmpty() || sum != input.plannedHeadcount()) {
            throw invalid("WORKFORCE_ROLE_COUNT_MISMATCH",
                    "Tổng số người theo chức danh (" + sum + ") phải khớp plannedHeadcount (" + input.plannedHeadcount() + ").");
        }
        if ("SHIP_CREW".equals(teamType) && roles.getOrDefault("CAPTAIN", 0) != 1) {
            throw invalid("WORKFORCE_TEAM_CAPTAIN_REQUIRED",
                    "Đội tàu (SHIP_CREW) phải có đúng 1 CAPTAIN trong roleCounts.");
        }
    }

    private void validateRequirementInput(RequirementInput input) {
        if (input == null || input.requirementCode() == null || input.requirementCode().isBlank()) {
            throw invalid("WORKFORCE_REQUIREMENT_CODE_REQUIRED", "Mã định mức không được để trống.");
        }
        if (!TRAFFIC_SCOPES.contains(normalize(input.trafficScope()))) {
            throw invalid("WORKFORCE_TRAFFIC_SCOPE_INVALID", "trafficScope không hợp lệ.");
        }
        if (input.maxServicePassengers() <= 0 || input.minCrew() <= 0 || input.minHousekeeping() <= 0) {
            throw invalid("WORKFORCE_REQUIREMENT_NUMBERS_INVALID", "Sức chứa và định biên tối thiểu phải > 0.");
        }
        if (input.evidence() == null || input.evidence().isBlank()) {
            throw invalid("WORKFORCE_REQUIREMENT_EVIDENCE_REQUIRED", "Cần ghi rõ căn cứ định biên.");
        }
        if (input.effectiveFrom() == null || (input.effectiveTo() != null && !input.effectiveTo().isAfter(input.effectiveFrom()))) {
            throw invalid("WORKFORCE_REQUIREMENT_DATES_INVALID", "Ngày hiệu lực định mức không hợp lệ.");
        }
        if (normalizeRoleCounts(input.minimumRoleCounts()).isEmpty()) {
            throw invalid("WORKFORCE_REQUIREMENT_ROLES_REQUIRED", "minimumRoleCounts không được rỗng.");
        }
        if (input.shipId() != null && !shipExists(input.shipId())) {
            throw invalid("WORKFORCE_REQUIREMENT_SHIP_NOT_FOUND", "Tàu được chọn không tồn tại.");
        }
        if (input.shipTypeId() != null && !shipTypeExists(input.shipTypeId())) {
            throw invalid("WORKFORCE_REQUIREMENT_SHIP_TYPE_NOT_FOUND", "Loại tàu được chọn không tồn tại.");
        }
    }

    private Map<String, Object> lockTeamRow(UUID supplierId, UUID teamId) {
        var rows = jdbc.queryForList("""
                SELECT team_id, status, revision FROM "SupplierWorkforceTeam"
                WHERE supplier_id=? AND team_id=? FOR UPDATE
                """, supplierId, teamId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("SupplierWorkforceTeam", teamId);
        return rows.getFirst();
    }

    private Map<String, Object> lockRequirementRow(UUID requirementId) {
        var rows = jdbc.queryForList("""
                SELECT requirement_id, status, revision, ship_id, ship_type_id, traffic_scope,
                       max_service_passengers, min_crew, min_housekeeping,
                       minimum_role_counts::text AS minimum_role_counts_json,
                       evidence, effective_from, effective_to, business_version
                FROM "ShipWorkforceRequirement"
                WHERE requirement_id=? FOR UPDATE
                """, requirementId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("ShipWorkforceRequirement", requirementId);
        return rows.getFirst();
    }

    private TeamView readTeam(UUID supplierId, UUID teamId) {
        List<TeamMemberView> members = readTeamMembers(teamId);
        return jdbc.query("""
                SELECT t.team_id, t.supplier_id, s.supplier_name, t.team_code, t.team_name, t.team_type,
                       t.offering_id, t.ship_type_id, t.ship_id, t.traffic_scope,
                       t.min_passengers, t.max_passengers, t.max_cabins,
                       t.min_trip_days, t.max_trip_days, t.planned_headcount, t.role_counts::text,
                       t.pricing_unit, t.reference_unit_cost_vnd, o.unit_cost, t.cost_component,
                       t.status, t.evidence, t.source_url, t.revision,
                       EXISTS (
                           SELECT 1 FROM "MasterDataSourceEvidence" e
                           WHERE e.entity_kind='PLAN_TEAM' AND e.source_kind='ESTIMATE' AND e.entity_code=t.team_code
                       ) AS has_plan_marker
                FROM "SupplierWorkforceTeam" t
                JOIN "Supplier" s ON s.supplier_id=t.supplier_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=t.offering_id
                WHERE t.supplier_id=? AND t.team_id=?
                """, (rs, i) -> {
            String teamCode = rs.getString(4);
            UUID offId = rs.getObject(7, UUID.class);
            int plannedHc = rs.getInt(16);
            String st = rs.getString(22);
            List<PlanningSlotView> slots = readPlanningSlots(teamCode);
            boolean opReady = "ACTIVE".equals(st);
            boolean planReady = opReady || (rs.getBoolean(26) && offId != null && slots.size() == plannedHc);
            List<String> blockers = new ArrayList<>();
            if (!opReady) {
                blockers.add("TEAM_STATUS_" + st);
                if (members.size() < plannedHc) blockers.add("WORKFORCE_ROSTER_MISSING");
            }
            return new TeamView(
                    rs.getObject(1, UUID.class),
                    rs.getObject(2, UUID.class),
                    rs.getString(3),
                    teamCode,
                    rs.getString(5),
                    rs.getString(6),
                    offId,
                    rs.getObject(8, UUID.class),
                    rs.getObject(9, UUID.class),
                    rs.getString(10),
                    rs.getInt(11),
                    rs.getInt(12),
                    rs.getObject(13, Integer.class),
                    rs.getInt(14),
                    rs.getInt(15),
                    plannedHc,
                    members.size(),
                    parseRoleCounts(rs.getString(17)),
                    rs.getString(18),
                    rs.getBigDecimal(19),
                    rs.getBigDecimal(20),
                    rs.getString(21),
                    st,
                    rs.getString(23),
                    rs.getString(24),
                    rs.getLong(25),
                    members,
                    planReady, opReady, "ESTIMATE".equals(st) ? "ESTIMATE" : "OPERATIONAL",
                    List.copyOf(blockers), slots);
        }, supplierId, teamId).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("SupplierWorkforceTeam", teamId));
    }

    private List<PlanningSlotView> readPlanningSlots(String teamCode) {
        return jdbc.query("""
                SELECT split_part(entity_code, ':', 2) AS slot_code,
                       assumption::jsonb->>'positionCode' AS pos_code,
                       assumption::jsonb->>'displayName' AS display_name
                FROM "MasterDataSourceEvidence"
                WHERE entity_kind='WORKFORCE_PLAN_SLOT' AND source_kind='ESTIMATE'
                  AND split_part(entity_code, ':', 1)=?
                ORDER BY entity_code
                """, (rs, i) -> new PlanningSlotView(
                rs.getString(1), rs.getString(2), rs.getString(3), false), teamCode);
    }

    private List<TeamMemberView> readTeamMembers(UUID teamId) {
        return jdbc.query("""
                SELECT m.member_id, m.member_code, m.full_name, m.position_code,
                       m.credential_type, m.credential_reference, m.credential_valid_until, m.status
                FROM "SupplierWorkforceTeamMember" tm
                JOIN "SupplierWorkforceMember" m ON m.member_id=tm.member_id
                WHERE tm.team_id=?
                ORDER BY m.position_code, m.member_code, m.member_id
                """, (rs, i) -> new TeamMemberView(
                rs.getObject(1, UUID.class),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                rs.getString(6),
                rs.getObject(7, LocalDate.class),
                rs.getString(8)
        ), teamId);
    }

    private RequirementView readRequirement(UUID requirementId) {
        return jdbc.query("""
                SELECT requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope,
                       max_service_passengers, min_crew, min_housekeeping, minimum_role_counts::text,
                       credential_requirements::text, evidence, effective_from, effective_to,
                       status, approved_by, approved_at, predecessor_id, business_version
                FROM "ShipWorkforceRequirement"
                WHERE requirement_id=?
                """, (rs, i) -> mapRequirement(rs), requirementId).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("ShipWorkforceRequirement", requirementId));
    }

    private RequirementView mapRequirement(java.sql.ResultSet rs) throws java.sql.SQLException {
        UUID requirementId = rs.getObject(1, UUID.class);
        var approvedTs = rs.getTimestamp(17);
        String code = rs.getString(2);
        UUID shipTypeId = rs.getObject(4, UUID.class);
        UUID shipId = rs.getObject(5, UUID.class);
        String trafficScope = rs.getString(6);
        int maxPax = rs.getInt(7);
        int minCrew = rs.getInt(8);
        int minHk = rs.getInt(9);
        Map<String, Integer> roleCounts = parseRoleCounts(rs.getString(10));
        String evidence = rs.getString(12);
        LocalDate effectiveFrom = rs.getObject(13, LocalDate.class);
        LocalDate effectiveTo = rs.getObject(14, LocalDate.class);
        String st = rs.getString(15);
        String effectiveStatus = effectiveStatus(st, effectiveFrom, effectiveTo, LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")));
        boolean opReady = "EFFECTIVE".equals(effectiveStatus);
        boolean planReady = opReady || ("ESTIMATE".equals(st) && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "MasterDataSourceEvidence"
                    WHERE entity_kind='PLAN_REQUIREMENT' AND source_kind='ESTIMATE' AND entity_code=?
                )
                """, Boolean.class, code)));
        boolean canEdit = "ESTIMATE".equals(st) || "DRAFT".equals(st);
        List<String> blockers = canEdit
                ? evaluateRequirementApprovalBlockers(
                        requirementId, shipId, shipTypeId, trafficScope, maxPax, minCrew, minHk,
                        roleCounts, evidence, effectiveFrom, effectiveTo, st)
                : List.of();
        boolean canApprove = canEdit && blockers.isEmpty();
        return new RequirementView(
                requirementId,
                code,
                rs.getLong(3),
                shipTypeId,
                shipId,
                trafficScope,
                maxPax,
                minCrew,
                minHk,
                roleCounts,
                parseGenericMap(rs.getString(11)),
                evidence,
                effectiveFrom,
                effectiveTo,
                st,
                rs.getObject(16, UUID.class),
                approvedTs == null ? null : approvedTs.toInstant(),
                planReady, opReady, "ESTIMATE".equals(st) ? "ESTIMATE" : "OPERATIONAL",
                canEdit, canApprove, blockers, rs.getObject(18, UUID.class), rs.getInt(19), effectiveStatus);
    }

    static String effectiveStatus(String status, LocalDate from, LocalDate to, LocalDate today) {
        if ("ESTIMATE".equals(status)) return "ESTIMATE";
        if ("DRAFT".equals(status)) return "DRAFT";
        if ("RETIRED".equals(status)) return "RETIRED";
        if (!"APPROVED".equals(status) || from == null) return "UNKNOWN";
        if (today.isBefore(from)) return "SCHEDULED";
        if (to != null && !today.isBefore(to)) return "EXPIRED";
        return "EFFECTIVE";
    }

    private List<String> evaluateRequirementApprovalBlockers(
            UUID requirementId, UUID shipId, UUID shipTypeId, String trafficScope,
            int maxServicePassengers, int minCrew, int minHousekeeping,
            Map<String, Integer> minimumRoleCounts, String evidence,
            LocalDate effectiveFrom, LocalDate effectiveTo, String status) {
        List<String> blockers = new ArrayList<>();
        if (shipId == null && shipTypeId == null) {
            blockers.add("WORKFORCE_REQUIREMENT_TARGET_REQUIRED");
        } else {
            if (shipId != null && !shipExists(shipId)) {
                blockers.add("WORKFORCE_REQUIREMENT_SHIP_NOT_FOUND");
            }
            if (shipTypeId != null && !shipTypeExists(shipTypeId)) {
                blockers.add("WORKFORCE_REQUIREMENT_SHIP_TYPE_NOT_FOUND");
            }
        }
        if (!TRAFFIC_SCOPES.contains(normalize(trafficScope))) {
            blockers.add("WORKFORCE_TRAFFIC_SCOPE_INVALID");
        }
        if (maxServicePassengers <= 0 || minCrew <= 0 || minHousekeeping <= 0) {
            blockers.add("WORKFORCE_REQUIREMENT_NUMBERS_INVALID");
        }
        if (evidence == null || evidence.isBlank()) {
            blockers.add("WORKFORCE_REQUIREMENT_EVIDENCE_REQUIRED");
        }
        if (minimumRoleCounts == null || minimumRoleCounts.isEmpty()) {
            blockers.add("WORKFORCE_REQUIREMENT_ROLES_REQUIRED");
        }
        if (effectiveFrom == null || (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom))) {
            blockers.add("WORKFORCE_REQUIREMENT_DATES_INVALID");
        }
        if (blockers.isEmpty() && ("DRAFT".equals(status) || "ESTIMATE".equals(status))) {
            Boolean overlaps = jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "ShipWorkforceRequirement" r
                        WHERE r.status = 'APPROVED'
                          AND r.requirement_id <> ?
                          AND r.ship_id IS NOT DISTINCT FROM ?
                          AND r.ship_type_id IS NOT DISTINCT FROM ?
                          AND r.traffic_scope = ?
                          AND r.max_service_passengers = ?
                          AND r.effective_from < COALESCE(?::date, 'infinity'::date)
                          AND COALESCE(r.effective_to, 'infinity'::date) > ?::date
                    )
                    """, Boolean.class,
                    requirementId, shipId, shipTypeId, normalize(trafficScope), maxServicePassengers,
                    effectiveTo == null ? null : Date.valueOf(effectiveTo),
                    Date.valueOf(effectiveFrom));
            if (Boolean.TRUE.equals(overlaps)) {
                blockers.add("WORKFORCE_REQUIREMENT_SCOPE_OVERLAP");
            }
        }
        return List.copyOf(blockers);
    }

    private boolean shipExists(UUID shipId) {
        return !jdbc.queryForList("SELECT ship_id FROM \"Ship\" WHERE ship_id=?", UUID.class, shipId).isEmpty();
    }

    private boolean shipTypeExists(UUID shipTypeId) {
        return !jdbc.queryForList("SELECT ship_type_id FROM \"ShipType\" WHERE ship_type_id=?", UUID.class, shipTypeId).isEmpty();
    }

    private static LocalDate toLocalDate(Object val) {
        if (val == null) return null;
        if (val instanceof LocalDate ld) return ld;
        if (val instanceof Date d) return d.toLocalDate();
        return LocalDate.parse(String.valueOf(val));
    }

    private static String requirementBlockerMessage(String code) {
        return switch (code) {
            case "WORKFORCE_REQUIREMENT_TARGET_REQUIRED" ->
                    "Định mức APPROVED bắt buộc gắn với tàu cụ thể (shipId) hoặc loại tàu (shipTypeId).";
            case "WORKFORCE_REQUIREMENT_SHIP_NOT_FOUND" -> "Tàu được gắn trong định mức không tồn tại.";
            case "WORKFORCE_REQUIREMENT_SHIP_TYPE_NOT_FOUND" -> "Loại tàu được gắn trong định mức không tồn tại.";
            case "WORKFORCE_REQUIREMENT_EVIDENCE_REQUIRED" -> "Thiếu căn cứ định biên (evidence).";
            case "WORKFORCE_REQUIREMENT_ROLES_REQUIRED" -> "Thiếu danh sách chức danh tối thiểu (minimumRoleCounts).";
            case "WORKFORCE_REQUIREMENT_NUMBERS_INVALID" -> "Sức chứa và định biên tối thiểu phải > 0.";
            case "WORKFORCE_REQUIREMENT_DATES_INVALID" -> "Khoảng ngày hiệu lực định mức không hợp lệ.";
            case "WORKFORCE_TRAFFIC_SCOPE_INVALID" -> "Phạm vi tuyến (trafficScope) không hợp lệ.";
            default -> "Định mức chưa đủ điều kiện phê duyệt: " + code;
        };
    }

    private void requireSupplierExists(UUID supplierId) {
        if (jdbc.queryForList("SELECT supplier_id FROM \"Supplier\" WHERE supplier_id=?", UUID.class, supplierId).isEmpty()) {
            throw new ResourceNotFoundException("Supplier", supplierId);
        }
    }

    private void requireSupplierForUpdate(UUID supplierId) {
        if (jdbc.queryForList("SELECT supplier_id FROM \"Supplier\" WHERE supplier_id=? FOR UPDATE", UUID.class, supplierId).isEmpty()) {
            throw new ResourceNotFoundException("Supplier", supplierId);
        }
    }

    private Map<String, Integer> normalizeRoleCounts(Map<String, Integer> raw) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (raw == null) return out;
        for (var e : raw.entrySet()) {
            if (e.getKey() == null || e.getKey().isBlank() || e.getValue() == null || e.getValue() <= 0) {
                throw invalid("WORKFORCE_ROLE_COUNT_INVALID", "Chức danh và số lượng trong roleCounts phải hợp lệ (> 0).");
            }
            out.merge(normalize(e.getKey()), e.getValue(), Integer::sum);
        }
        return out;
    }

    private Map<String, Integer> parseRoleCounts(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, Integer> parsed = mapper.readValue(json, new TypeReference<>() {});
            Map<String, Integer> out = new LinkedHashMap<>();
            parsed.forEach((k, v) -> { if (k != null && v != null) out.put(normalize(k), v); });
            return out;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private Map<String, Object> parseGenericMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String writeJson(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static BusinessException invalid(String code, String msg) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, msg);
    }

    private static BusinessException conflict(String code, String msg) {
        return new BusinessException(HttpStatus.CONFLICT, code, msg);
    }
}
