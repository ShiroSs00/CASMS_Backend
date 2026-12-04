package com.casms.pos;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.enums.Permission;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * Employee assignments gate access; operation capabilities remain scoped to device, area and
 * service.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PosAccessService {
    private final JdbcTemplate jdbc;
    private final PosRepository repository;
    private final UserRepository users;
    private final RolePermissionRepository roles;
    private static final String STAFF_SELECT =
            "SELECT a.*,cs.user_id,cs.cruise_id FROM \"AreaStaffAssignment\" a JOIN \"CruiseStaff\""
                + " cs ON cs.cruise_staff_id=a.cruise_staff_id JOIN \"Cruise\" c ON"
                + " c.cruise_id=cs.cruise_id ";
    private static final RowMapper<PosDtos.AreaStaff> STAFF =
            (r, n) ->
                    new PosDtos.AreaStaff(
                            PosRepository.uuid(r, "assignment_id"),
                            PosRepository.uuid(r, "area_object_id"),
                            PosRepository.uuid(r, "user_id"),
                            PosRepository.uuid(r, "cruise_staff_id"),
                            PosRepository.uuid(r, "cruise_id"),
                            r.getBoolean("enabled"),
                            PosRepository.instant(r, "starts_at"),
                            PosRepository.instant(r, "ends_at"));
    private static final String QUALIFIED =
            " AND a.enabled AND a.starts_at<=clock_timestamp() AND (a.ends_at IS NULL OR"
                + " a.ends_at>clock_timestamp()) AND cs.status='ACTIVE' AND c.ship_id=? AND"
                + " c.status IN ('PUBLISHED','IN_PROGRESS','COMPLETED')";

    public List<PosDtos.AreaStaff> staff(UUID ship, UUID area) {
        area(ship, area, false, false);
        return jdbc.query(
                STAFF_SELECT + "WHERE a.area_object_id=? ORDER BY cs.cruise_id,cs.user_id",
                STAFF,
                area);
    }

    public PosDtos.AreaStaff assignStaff(
            UUID ship, UUID area, UUID userId, PosDtos.AreaStaffInput input, CasmsPrincipal actor) {
        lockCruise(input.cruiseId(), ship);
        area(ship, area, true, input.enabled());
        var user =
                users.findById(userId)
                        .orElseThrow(() -> new ResourceNotFoundException("Employee", userId));
        var principal = new CasmsPrincipal(user, roles);
        if (input.enabled()
                && (!principal.isStaff()
                        || !principal.isEnabled()
                        || !principal.isAccountNonLocked()
                        || !principal.hasPermission(Permission.POS_ACCESS)))
            throw invalid("POS_STAFF_NOT_ELIGIBLE", "Assign an active employee with POS_ACCESS");
        var crew =
                jdbc.queryForList(
                        "SELECT cs.cruise_staff_id FROM \"CruiseStaff\" cs JOIN \"Cruise\" c ON"
                            + " c.cruise_id=cs.cruise_id WHERE cs.user_id=? AND cs.cruise_id=? AND"
                            + " cs.status='ACTIVE' AND c.ship_id=? AND c.status IN"
                            + " ('DRAFT','PUBLISHED','IN_PROGRESS') ORDER BY cs.assigned_at DESC"
                            + " FOR SHARE OF cs",
                        UUID.class,
                        userId,
                        input.cruiseId(),
                        ship);
        if (crew.isEmpty())
            throw invalid(
                    "POS_CRUISE_STAFF_REQUIRED",
                    "Assign the employee to an eligible cruise on this ship first");
        Instant start = input.startsAt() == null ? Instant.now() : input.startsAt(),
                end = input.endsAt();
        if (end != null && !end.isAfter(start))
            throw invalid(
                    "POS_INVALID_ASSIGNMENT_WINDOW", "Assignment end must be after its start");
        UUID crewId = crew.getFirst();
        jdbc.update(
                "INSERT INTO \"AreaStaffAssignment\""
                    + " (assignment_id,area_object_id,cruise_staff_id,enabled,starts_at,ends_at,assigned_by_user_id,assigned_at,updated_at)"
                    + " VALUES (?,?,?,?,?,?,?,now(),now()) ON CONFLICT"
                    + " (area_object_id,cruise_staff_id) DO UPDATE SET enabled=excluded.enabled,"
                    + "starts_at=excluded.starts_at,ends_at=excluded.ends_at,assigned_by_user_id=excluded.assigned_by_user_id,updated_at=now()",
                UUID.randomUUID(),
                area,
                crewId,
                input.enabled(),
                Timestamp.from(start),
                end == null ? null : Timestamp.from(end),
                actor.getUserId());
        var result =
                jdbc.query(
                                STAFF_SELECT + "WHERE a.area_object_id=? AND a.cruise_staff_id=?",
                                STAFF,
                                area,
                                crewId)
                        .getFirst();
        revokeAssignment(result.assignmentId());
        return result;
    }

    public void unassignStaff(UUID ship, UUID area, UUID userId, UUID cruiseId) {
        lockCruise(cruiseId, ship);
        area(ship, area, true, false);
        var ids =
                jdbc.queryForList(
                        "SELECT a.assignment_id FROM \"AreaStaffAssignment\" a JOIN \"CruiseStaff\""
                            + " cs ON cs.cruise_staff_id=a.cruise_staff_id WHERE a.area_object_id=?"
                            + " AND cs.user_id=? AND cs.cruise_id=?",
                        UUID.class,
                        area,
                        userId,
                        cruiseId);
        for (UUID id : ids) {
            jdbc.update(
                    "UPDATE \"AreaStaffAssignment\" SET enabled=false,updated_at=now() WHERE"
                        + " assignment_id=?",
                    id);
            revokeAssignment(id);
        }
    }

    private void lockCruise(UUID cruiseId, UUID shipId) {
        // Staffing sign-off and membership edits lock the cruise before crew or area assignments.
        jdbc.queryForList("""
                SELECT cruise_id FROM "Cruise" WHERE cruise_id=? AND ship_id=? FOR NO KEY UPDATE
                """, UUID.class, cruiseId, shipId);
    }

    private void revokeAssignment(UUID id) {
        jdbc.update(
                "UPDATE \"PosSession\" SET revoked_at=now() WHERE area_staff_assignment_id=? AND"
                    + " revoked_at IS NULL",
                id);
    }

    public List<PosDtos.TerminalArea> areas(UUID terminal) {
        PosService.requireCatalogOperator();
        device(terminal);
        return jdbc.query(
                "SELECT * FROM \"PosTerminalArea\" WHERE terminal_id=? ORDER BY area_object_id",
                (r, n) ->
                        new PosDtos.TerminalArea(
                                terminal,
                                PosRepository.uuid(r, "area_object_id"),
                                r.getBoolean("enabled")),
                terminal);
    }

    public PosDtos.TerminalArea linkArea(UUID terminal, UUID area, boolean enabled) {
        PosService.requireCatalogOperator();
        var device = device(terminal);
        area(device.shipId(),area,true,enabled);
        if (enabled) {
            if (device.areaId()!=null && !device.areaId().equals(area)) throw moveRequired(device.areaId());
            if (device.areaId()==null || !areaLinkEnabled(terminal,area).orElse(false)) {
                repository.relocateDevice(terminal,area);
            }
        } else if (area.equals(device.areaId())) {
            requireNoBlockingUsage(terminal,null);
            repository.relocateDevice(terminal,null);
        } else if (areaLinkEnabled(terminal,area).orElse(false)) {
            writeAreaLink(terminal,area,false);
        }
        return new PosDtos.TerminalArea(terminal,area,enabled);
    }

    public void ensureAreaLinkForPlacement(UUID terminal, UUID area) {
        ensureAreaLinkForPlacement(terminal,area,null,false,null);
    }

    public void ensureAreaLinkForPlacement(UUID terminal, UUID area, UUID cruiseId,
            boolean confirmMove, UUID expectedCurrentAreaId) {
        var device = device(terminal);
        if (!device.enabled()) throw invalid("POS_TERMINAL_DISABLED", "Select an enabled POS terminal");
        area(device.shipId(),area,true,true);
        var current = device.areaId();
        if (confirmMove && !Objects.equals(current,expectedCurrentAreaId)) {
            throw new BusinessException(HttpStatus.CONFLICT,"POS_MOVE_STALE",
                    "Vị trí của POS đã thay đổi. Tải lại trước khi lưu.");
        }
        if (Objects.equals(current,area) && areaLinkEnabled(terminal,area).orElse(false)) return;
        if (current!=null && !current.equals(area)) {
            if (!confirmMove) throw moveRequired(current);
            requireNoBlockingUsage(terminal,cruiseId);
        } else if (!confirmMove && areaLinkEnabled(terminal,area).filter(enabled -> !enabled).isPresent()) {
            throw new BusinessException(HttpStatus.CONFLICT,"POS_AREA_LINK_DISABLED",
                    "The POS-area link is disabled or no longer available");
        }
        repository.relocateDevice(terminal,area);
    }

    public void detachAreaForPlacement(UUID terminal, UUID expectedAreaId, UUID cruiseId) {
        var device = device(terminal);
        if (device.areaId()==null) return;
        if (!Objects.equals(device.areaId(),expectedAreaId)) {
            throw new BusinessException(HttpStatus.CONFLICT,"POS_MOVE_STALE",
                    "Vị trí của POS đã thay đổi. Tải lại trước khi lưu.");
        }
        requireNoBlockingUsage(terminal,cruiseId);
        repository.relocateDevice(terminal,null);
    }

    private static BusinessException moveRequired(UUID currentAreaId) {
        return new BusinessException(HttpStatus.CONFLICT,"POS_MOVE_CONFIRMATION_REQUIRED",
                "Máy POS đã ở khu vực khác. Xác nhận di chuyển trước khi lưu.",
                Map.of("currentAreaId",currentAreaId));
    }

    void requireNoBlockingUsage(UUID terminal, UUID currentCruiseId) {
        if (repository.hasBlockingCruiseUsage(terminal,currentCruiseId)) {
            throw new BusinessException(HttpStatus.CONFLICT,"POS_MOVE_CRUISE_CONFLICT",
                    "Máy POS đang phục vụ chuyến mở bán, vận hành hoặc trùng lịch với phương án đã duyệt.");
        }
    }

    private Optional<Boolean> areaLinkEnabled(UUID terminal, UUID area) {
        return jdbc.queryForList("""
                SELECT enabled FROM "PosTerminalArea" WHERE terminal_id=? AND area_object_id=?
                """, Boolean.class, terminal, area).stream().findFirst();
    }

    private PosDtos.TerminalArea writeAreaLink(UUID terminal, UUID area, boolean enabled) {
        jdbc.update(
                "INSERT INTO \"PosTerminalArea\" (terminal_id,area_object_id,enabled) VALUES"
                    + " (?,?,?) ON CONFLICT (terminal_id,area_object_id) DO UPDATE SET"
                    + " enabled=excluded.enabled",
                terminal,
                area,
                enabled);
        revokeAreaSessions(terminal, area);
        return new PosDtos.TerminalArea(terminal, area, enabled);
    }

    private void revokeAreaSessions(UUID terminal, UUID area) {
        jdbc.update(
                "UPDATE \"PosSession\" SET revoked_at=now() WHERE terminal_id=? AND revoked_at IS"
                    + " NULL AND area_staff_assignment_id IN (SELECT assignment_id FROM"
                    + " \"AreaStaffAssignment\" WHERE area_object_id=?)",
                terminal,
                area);
    }

    public List<PosDtos.TerminalService> policies(UUID terminal, UUID area) {
        var d = device(terminal);
        area(d.shipId(), area, true, false);
        var sources = repository.assignments(area);
        return jdbc.query(
                "SELECT a.service_id,p.permissions,COALESCE(p.enabled,true) AS"
                    + " enabled,(p.service_id IS NULL OR p.inherit_permissions) AS inherited FROM"
                    + " \"AreaServiceAssignment\" a LEFT JOIN \"PosAreaServicePermission\" p ON"
                    + " p.area_object_id=a.area_object_id AND p.service_id=a.service_id AND"
                    + " p.terminal_id=? WHERE a.area_object_id=? ORDER BY a.service_id",
                (r, n) -> {
                    UUID id = PosRepository.uuid(r, "service_id");
                    boolean inherit = r.getBoolean("inherited");
                    var effective = EnumSet.noneOf(PosPermission.class);
                    sources.stream()
                            .filter(s -> s.serviceId().equals(id))
                            .findFirst()
                            .ifPresent(s -> effective.addAll(s.permissions()));
                    effective.retainAll(d.permissions());
                    if (!inherit) effective.retainAll(PosRepository.permissions(r, "permissions"));
                    return new PosDtos.TerminalService(
                            terminal,
                            area,
                            id,
                            Set.copyOf(effective),
                            r.getBoolean("enabled"),
                            inherit);
                },
                terminal,
                area);
    }

    public PosDtos.TerminalService policy(
            UUID terminal, UUID area, UUID service, PosDtos.AssignmentInput input) {
        var d = device(terminal);
        area(d.shipId(), area, true, input.enabled());
        requireAreaLink(d, area);
        var source =
                repository.assignments(area).stream()
                        .filter(a -> a.serviceId().equals(service))
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        invalid(
                                                "POS_AREA_SERVICE_REQUIRED",
                                                "Assign this service to the selected area first"));
        ResourceOperationService.validate(
                PosPermission.ResourceType.SERVICE, input.permissions(), source.permissions());
        if (input.permissions() != null && !d.permissions().containsAll(input.permissions()))
            throw invalid(
                    "POS_PERMISSION_OUTSIDE_PARENT_SCOPE",
                    "POS service permissions must be within area and terminal permissions");
        jdbc.update(
                "INSERT INTO \"PosAreaServicePermission\""
                    + " (terminal_id,area_object_id,service_id,permissions,enabled,inherit_permissions)"
                    + " VALUES (?,?,?,string_to_array(?,','),?,?) ON CONFLICT"
                    + " (terminal_id,area_object_id,service_id) DO UPDATE SET"
                    + " permissions=excluded.permissions,enabled=excluded.enabled,inherit_permissions=excluded.inherit_permissions",
                terminal,
                area,
                service,
                PosRepository.csv(input.permissions()),
                input.enabled(),
                input.permissions() == null);
        return policies(terminal, area).stream()
                .filter(p -> p.serviceId().equals(service))
                .findFirst()
                .orElseThrow();
    }

    public void removePolicy(UUID terminal, UUID area, UUID service) {
        var d = device(terminal);
        area(d.shipId(), area, true, false);
        // Retain an explicit denial: absence now means inheritance for new links.
        policy(terminal, area, service, new PosDtos.AssignmentInput(null, false));
    }

    @Transactional(readOnly = true)
    public List<PosDtos.TerminalChoice> discoverTerminals(CasmsPrincipal employee) {
        if (employee == null || !employee.isStaff() || !employee.isEnabled()
                || !employee.isAccountNonLocked() || !employee.hasPermission(Permission.POS_ACCESS))
            throw new AccessDeniedException("An active employee with POS_ACCESS is required");
        boolean manager = PosStaffResourceService.manager(employee);
        String assignments = manager ? "" : """
                AND EXISTS (
                    SELECT 1 FROM "AreaStaffAssignment" a
                    JOIN "CruiseStaff" cs ON cs.cruise_staff_id = a.cruise_staff_id
                    WHERE a.area_object_id = o.ship_model_object_id AND a.enabled
                      AND a.starts_at <= clock_timestamp()
                      AND (a.ends_at IS NULL OR a.ends_at > clock_timestamp())
                      AND cs.status = 'ACTIVE' AND cs.user_id = ? AND cs.cruise_id = c.cruise_id
                )
                """;
        return jdbc.query("""
                SELECT t.terminal_id, t.ship_id, o.ship_model_object_id, c.cruise_id,
                       t.terminal_code, t.terminal_name
                FROM "PosTerminal" t
                JOIN "PosTerminalArea" l ON l.terminal_id = t.terminal_id
                    AND l.area_object_id = t.area_object_id AND l.enabled
                JOIN "ShipModelObject" o ON o.ship_model_object_id = l.area_object_id
                JOIN "ShipModel" m ON m.ship_model_id = o.ship_model_id
                JOIN "Deck" d ON d.deck_id = o.deck_id AND d.ship_id = t.ship_id
                JOIN "Cruise" c ON c.ship_id = t.ship_id
                WHERE t.enabled AND t.area_object_id IS NOT NULL AND m.ship_id = t.ship_id AND m.status = 'READY'
                  AND o.object_type = 'FACILITY' AND o.cabin_id IS NULL
                  AND c.status IN ('PUBLISHED','IN_PROGRESS','COMPLETED')
                """ + assignments + " ORDER BY t.terminal_code, c.cruise_id, o.ship_model_object_id",
                (r, n) -> new PosDtos.TerminalChoice(
                        r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                        r.getObject(3, UUID.class), r.getObject(4, UUID.class), r.getString(5), r.getString(6)),
                manager ? new Object[0] : new Object[] {employee.getUserId()});
    }

    public PosDtos.AreaStaff login(
            PosDtos.Terminal terminal, PosDtos.LoginInput input, CasmsPrincipal employee) {
        UUID user = employee.getUserId();
        UUID areaId = input.areaId() == null ? terminal.areaId() : input.areaId();
        if (PosStaffResourceService.manager(employee))
            return managerContext(terminal, areaId, input.cruiseId(), user);
        area(terminal.shipId(), areaId, true, true);
        requireAreaLink(terminal, areaId);
        List<PosDtos.AreaStaff> candidates;
        if (input.cruiseId() == null)
            candidates =
                    jdbc.query(
                            STAFF_SELECT + "WHERE a.area_object_id=? AND cs.user_id=?" + QUALIFIED,
                            STAFF,
                            areaId,
                            user,
                            terminal.shipId());
        else
            candidates =
                    jdbc.query(
                            STAFF_SELECT
                                    + "WHERE a.area_object_id=? AND cs.user_id=? AND cs.cruise_id=?"
                                    + QUALIFIED,
                            STAFF,
                            areaId,
                            user,
                            input.cruiseId(),
                            terminal.shipId());
        if (candidates.isEmpty())
            throw new AccessDeniedException(
                    "No active employee assignment for this POS area and cruise");
        if (candidates.size() != 1)
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "POS_CRUISE_SELECTION_REQUIRED",
                    "Select exactly one assigned cruise for this POS session");
        return candidates.getFirst();
    }

    public PosDtos.AreaStaff sessionAssignment(
            UUID assignment, PosDtos.Terminal terminal, UUID user) {
        if (assignment == null)
            throw new AccessDeniedException("POS session has no area assignment; log in again");
        var found =
                jdbc.query(
                        STAFF_SELECT + "WHERE a.assignment_id=? AND cs.user_id=?",
                        STAFF,
                        assignment,
                        user);
        if (found.isEmpty())
            throw new AccessDeniedException(
                    "POS area assignment belongs to another employee or no longer exists");
        var result = found.getFirst();
        area(terminal.shipId(), result.areaId(), true, true);
        requireAreaLink(terminal, result.areaId());
        var active =
                jdbc.query(
                        STAFF_SELECT + "WHERE a.assignment_id=? AND cs.user_id=?" + QUALIFIED,
                        STAFF,
                        assignment,
                        user,
                        terminal.shipId());
        if (active.isEmpty())
            throw new AccessDeniedException(
                    "Employee area/cruise assignment is inactive, expired or revoked");
        return active.getFirst();
    }

    PosDtos.AreaStaff managerContext(
            PosDtos.Terminal terminal, UUID areaId, UUID cruiseId, UUID user) {
        if (areaId == null) throw new AccessDeniedException("POS session has no selected area");
        area(terminal.shipId(), areaId, true, true);
        requireAreaLink(terminal, areaId);
        String sql =
                "SELECT cruise_id FROM \"Cruise\" WHERE ship_id=? AND status IN"
                    + " ('PUBLISHED','IN_PROGRESS','COMPLETED')";
        List<UUID> ids =
                cruiseId == null
                        ? jdbc.queryForList(sql, UUID.class, terminal.shipId())
                        : jdbc.queryForList(
                                sql + " AND cruise_id=?", UUID.class, terminal.shipId(), cruiseId);
        if (ids.size() != 1)
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "POS_CRUISE_SELECTION_REQUIRED",
                    "Select one eligible cruise on this POS ship");
        return new PosDtos.AreaStaff(
                null, areaId, user, null, ids.getFirst(), true, Instant.EPOCH, null);
    }

    private PosDtos.Terminal device(UUID id) {
        return repository
                .device(id, true)
                .orElseThrow(() -> new ResourceNotFoundException("POS terminal", id))
                .terminal();
    }

    private void requireAreaLink(PosDtos.Terminal terminal, UUID area) {
        if (terminal.areaId() == null || !terminal.areaId().equals(area) || !Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"PosTerminalArea\" WHERE terminal_id=? AND"
                            + " area_object_id=? AND enabled)",
                        Boolean.class,
                        terminal.terminalId(),
                        area)))
            throw new AccessDeniedException("Area is not enabled on this POS terminal");
    }

    private void area(UUID ship, UUID area, boolean lock, boolean published) {
        var row =
                repository
                        .area(ship, area, lock)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Physical area in ship", area));
        if (published && !"READY".equals(row.modelStatus()))
            throw invalid(
                    "POS_AREA_NOT_PUBLISHED", "POS requires a physical area in a READY model");
        if (published && !Set.of("SERVICE", "ACTIVITY_SPACE").contains(row.areaUsage()))
            throw invalid("POS_AREA_CLASSIFICATION_REQUIRED",
                    "Khu vực chưa được phân loại để sử dụng POS. Cần hoàn tất phân loại trên mô hình nháp và kiểm tra sẵn sàng.");
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(code, message);
    }
}
