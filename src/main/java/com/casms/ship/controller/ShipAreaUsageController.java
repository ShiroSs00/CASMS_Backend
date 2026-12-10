package com.casms.ship.controller;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.repository.ShipModelRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@RestController
@RequestMapping("/ships/{shipId}/areas")
@RequiredArgsConstructor
public class ShipAreaUsageController {
    private final JdbcTemplate jdbc;
    private final ShipModelRepository models;
    public enum Usage { OTHER, SERVICE, ACTIVITY_SPACE }
    public record UsageRequest(@NotNull Usage usage) {}

    @GetMapping("/usages")
    @PreAuthorize("hasAuthority('SHIP_CONFIGURATION_READ') or (hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_UPDATE_DRAFT'))")
    @Transactional(readOnly=true)
    public ApiResponse<List<Map<String,Object>>> list(@PathVariable UUID shipId,
                                                    @RequestParam(required=false) UUID shipModelId) {
        if (shipModelId != null) {
            if (!models.existsByShipModelIdAndShip_ShipId(shipModelId, shipId)) {
                throw new ResourceNotFoundException("Ship model", shipModelId);
            }
            return ApiResponse.success(jdbc.queryForList("""
                    SELECT o.ship_model_object_id AS id,o.display_name,o.area_usage,o.deck_id,o.cabin_id,m.status AS model_status,
                      EXISTS(SELECT 1 FROM "AreaServiceAssignment" a WHERE a.area_object_id=o.ship_model_object_id AND a.enabled) AS has_services
                    FROM "ShipModelObject" o JOIN "ShipModel" m USING(ship_model_id)
                    WHERE m.ship_id=? AND o.object_type='FACILITY' AND m.ship_model_id=? ORDER BY o.display_name,o.ship_model_object_id
                    """, shipId, shipModelId));
        }
        return ApiResponse.success(jdbc.queryForList("""
                SELECT o.ship_model_object_id AS id,o.display_name,o.area_usage,o.deck_id,o.cabin_id,m.status AS model_status,
                  EXISTS(SELECT 1 FROM "AreaServiceAssignment" a WHERE a.area_object_id=o.ship_model_object_id AND a.enabled) AS has_services
                FROM "ShipModelObject" o JOIN "ShipModel" m USING(ship_model_id)
                WHERE m.ship_id=? AND o.object_type='FACILITY' ORDER BY o.display_name,o.ship_model_object_id
                """, shipId));
    }

    @PutMapping("/{areaId}/usage")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('SHIP_MODEL_OBJECT_UPDATE')")
    @Transactional
    public ApiResponse<Void> update(@PathVariable UUID shipId, @PathVariable UUID areaId,
                                    @RequestBody @Valid UsageRequest input) {
        // UX06-DEC-07 / OPEN-02 / OPEN-10: manual classification is a DRAFT design operation with
        // dependency checks and synchronous transactional audit.
        models.lockShip(shipId).orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        var rows = jdbc.queryForList("""
                SELECT o.ship_model_object_id,o.ship_model_id,o.area_usage,m.status AS model_status
                FROM "ShipModelObject" o JOIN "ShipModel" m USING(ship_model_id)
                WHERE o.ship_model_object_id=? AND m.ship_id=? AND o.object_type='FACILITY' AND o.cabin_id IS NULL FOR UPDATE OF m,o
                """, areaId, shipId);
        if (rows.isEmpty()) throw new ResourceNotFoundException("Ship area", areaId);
        if (!"DRAFT".equals(rows.get(0).get("model_status")))
            throw new BusinessException(HttpStatus.CONFLICT, "SHIP_MODEL_NOT_DRAFT",
                    "Chỉ được sửa phân loại thủ công trên mô hình nháp. Mô hình Sẵn sàng chỉ được xem; gắn hoạt động theo chuyến dùng luồng riêng.");
        String beforeUsage = String.valueOf(rows.get(0).get("area_usage"));
        UUID shipModelId = (UUID) rows.get(0).get("ship_model_id");
        if ("ACTIVITY_SPACE".equals(beforeUsage) && input.usage() != Usage.ACTIVITY_SPACE
                && Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM \"OnboardActivity\" WHERE area_object_id=?)", Boolean.class, areaId)))
            throw new BusinessException(HttpStatus.CONFLICT, "AREA_HAS_ACTIVITY_PLACEMENTS",
                    "Khu vực đã được dùng trong lịch hoạt động. Không đổi phân loại làm mất tính hợp lệ của lịch; cần rà soát các hoạt động liên quan trước.");
        boolean leavingService = "SERVICE".equals(beforeUsage) && input.usage() != Usage.SERVICE;
        boolean leavingActivitySpace = "ACTIVITY_SPACE".equals(beforeUsage) && input.usage() != Usage.ACTIVITY_SPACE;
        if (input.usage() == Usage.ACTIVITY_SPACE || leavingService || leavingActivitySpace) {
            if ((input.usage() == Usage.ACTIVITY_SPACE || leavingService) && Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM \"AreaServiceAssignment\" WHERE area_object_id=? AND enabled)",
                    Boolean.class, areaId)))
                throw new BusinessException(HttpStatus.CONFLICT, "AREA_HAS_SERVICES",
                        "Cần gỡ toàn bộ dịch vụ đang hoạt động khỏi khu vực trước khi đổi phân loại.");
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM \"PosTerminalArea\" WHERE area_object_id=? AND enabled)",
                    Boolean.class, areaId)))
                throw new BusinessException(HttpStatus.CONFLICT, "AREA_HAS_POS_TERMINALS",
                        "Cần gỡ thiết bị POS đang gắn với khu vực trước khi đổi phân loại.");
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM \"AreaStaffAssignment\" WHERE area_object_id=? AND enabled)",
                    Boolean.class, areaId)))
                throw new BusinessException(HttpStatus.CONFLICT, "AREA_HAS_STAFF_ASSIGNMENTS",
                        "Cần gỡ phân công nhân sự dịch vụ đang hiệu lực tại khu vực trước khi đổi phân loại.");
        }
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage=? WHERE ship_model_object_id=?", input.usage().name(), areaId);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        UUID actorId = auth != null && auth.getPrincipal() instanceof CasmsPrincipal p ? p.getUserId() : null;
        String detail = "shipId=" + shipId + "|shipModelId=" + shipModelId
                + "|before=" + beforeUsage + "|after=" + input.usage().name();
        jdbc.update("""
                INSERT INTO audit_log (audit_id, actor_user_id, action, entity_type, entity_id, result, detail, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), actorId, "SHIP_AREA_USAGE_UPDATED", "ShipModelObject", areaId,
                "SUCCESS", detail, Timestamp.from(Instant.now()));
        return ApiResponse.success(null);
    }
}
