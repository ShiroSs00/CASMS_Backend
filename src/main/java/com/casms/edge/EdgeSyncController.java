package com.casms.edge;

import com.casms.common.exception.BusinessException;
import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Edge-Cloud Sync & Handover REST API.
 * Mapped at /edge (resolved under server.servlet.context-path=/api -> /api/edge/*).
 * Server-to-server endpoints require dedicated X-Edge-Node-Id + X-Edge-Sync-Token credentials
 * (never accepting regular user JWTs in place of node credentials).
 */
@RestController
@RequestMapping("/edge")
@RequiredArgsConstructor
public class EdgeSyncController {

    private final EdgeModeProperties props;
    private final EdgeOwnershipService ownershipService;
    private final EdgeSyncService syncService;
    private final EdgeSyncWorker syncWorker;
    private final BootstrapService bootstrapService;

    @Operation(
            summary = "Kiểm tra tình trạng sẵn sàng của nút Edge/Cloud",
            description = "Trả thông tin tối thiểu về chế độ triển khai, mã nút và trạng thái sẵn sàng phục vụ (không lộ DB/secrets).")
    @GetMapping("/health")
    public ApiResponse<EdgeSyncDtos.EdgeHealthResponse> health() {
        return ApiResponse.success(new EdgeSyncDtos.EdgeHealthResponse(
                "UP",
                props.getDeploymentMode(),
                props.getNodeId(),
                props.isSyncEnabled(),
                Instant.now()));
    }

    @Operation(
            summary = "Xác nhận bàn giao quyền vận hành chuyến cho nút Edge",
            description = "Cloud khóa mutation xung đột và cấp quyền vận hành theo nodeId + epoch (hỗ trợ khôi phục idempotent khi mất ACK).")
    @PostMapping("/claim")
    public ApiResponse<EdgeSyncDtos.OwnershipView> claim(
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken,
            @Valid @RequestBody EdgeSyncDtos.ClaimOwnershipRequest request) {
        requireEdgeNodeCredential(nodeIdHeader, syncToken, request.nodeId());
        return ApiResponse.success(ownershipService.claimOwnership(request));
    }

    @Operation(
            summary = "Bàn giao ngược quyền vận hành chuyến từ Edge về Cloud",
            description = "Chỉ cho phép hoàn trả quyền về Cloud khi Edge đã đồng bộ xong 0 pending event và không còn xung đột chưa xử lý.")
    @PostMapping("/ownership/return")
    public ApiResponse<EdgeSyncDtos.OwnershipView> returnOwnership(
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken,
            @Valid @RequestBody EdgeSyncDtos.ReturnOwnershipRequest request) {
        requireEdgeNodeCredential(nodeIdHeader, syncToken, request.nodeId());
        return ApiResponse.success(ownershipService.returnOwnership(request));
    }

    @Operation(
            summary = "Tải gói dữ liệu bootstrap theo phạm vi chuyến cho nút Edge",
            description = "Xuất dữ liệu trong phạm vi cruiseId kèm manifest và SHA-256 checksum (không xuất secrets hay dữ liệu chuyến khác).")
    @GetMapping("/bootstrap/{cruiseId}")
    public ApiResponse<EdgeSyncDtos.BootstrapBundle> bootstrap(
            @PathVariable UUID cruiseId,
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken) {
        requireEdgeNodeCredential(nodeIdHeader, syncToken, nodeIdHeader);
        return ApiResponse.success(bootstrapService.exportCruiseBootstrap(cruiseId, nodeIdHeader.trim()));
    }

    @Operation(
            summary = "Nhận lô sự kiện đồng bộ từ Edge lên Cloud",
            description = "Áp dụng từng sự kiện trong transaction kèm SyncInbox idempotency và trả ACK chi tiết theo từng eventId.")
    @PostMapping("/sync/push")
    public ApiResponse<EdgeSyncDtos.SyncPushResponse> push(
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken,
            @Valid @RequestBody EdgeSyncDtos.SyncPushRequest request) {
        requireEdgeNodeCredential(nodeIdHeader, syncToken, request.nodeId());
        return ApiResponse.success(syncService.receivePushBatch(request));
    }

    @Operation(
            summary = "Kéo lô sự kiện đồng bộ ngược từ Cloud xuống Edge",
            description = "Trả danh sách sự kiện CLOUD_TO_EDGE theo cursor sequence_no tăng dần, không bỏ qua khoảng trống.")
    @GetMapping("/sync/pull")
    public ApiResponse<EdgeSyncDtos.SyncPullResponse> pull(
            @RequestParam UUID cruiseId,
            @RequestParam(defaultValue = "0") long afterSequence,
            @RequestParam(defaultValue = "50") int limit,
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken) {
        requireEdgeNodeCredential(nodeIdHeader, syncToken, nodeIdHeader);
        return ApiResponse.success(syncService.pullCloudEvents(nodeIdHeader.trim(), cruiseId, afterSequence, limit));
    }

    @Operation(
            summary = "Gửi xác nhận (ACK) cho lô sự kiện Cloud-to-Edge đã áp dụng tại Edge",
            description = "Cập nhật trạng thái SYNCED/CONFLICT cho outbox CLOUD_TO_EDGE sau khi Edge đã commit cục bộ.")
    @PostMapping("/sync/ack")
    public ApiResponse<Void> ack(
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken,
            @Valid @RequestBody EdgeSyncDtos.SyncAckRequest request) {
        requireEdgeNodeCredential(nodeIdHeader, syncToken, request.nodeId());
        syncService.ackCloudEvents(request);
        return ApiResponse.success("Acknowledged", null);
    }

    @Operation(
            summary = "Xem trạng thái đồng bộ Edge-Cloud của chuyến",
            description = "Phục vụ cả Admin Portal (OPS/SHIP_MANAGER/ADMIN) và script kiểm tra nút Edge: ownership, pending, applied, conflict và đề xuất lịch trình.")
    @GetMapping("/sync/status")
    public ApiResponse<EdgeSyncDtos.SyncStatusView> status(
            @RequestParam(required = false) UUID cruiseId,
            @RequestHeader(value = EdgeSyncWorker.HEADER_NODE_ID, required = false) String nodeIdHeader,
            @RequestHeader(value = EdgeSyncWorker.HEADER_SYNC_TOKEN, required = false) String syncToken,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        boolean validNode = isValidNodeCredential(nodeIdHeader, syncToken);
        boolean validAdmin = actor != null && (actor.hasRole(com.casms.identity.enums.Role.ADMIN)
                || actor.hasRole(com.casms.identity.enums.Role.OPERATIONS_MANAGER)
                || actor.hasRole(com.casms.identity.enums.Role.SHIP_MANAGER)
                || actor.hasRole(com.casms.identity.enums.Role.CRUISE_MANAGER));
        if (!validNode && !validAdmin) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "EDGE_SYNC_AUTH_REQUIRED",
                    "Yêu cầu thông tin xác thực Edge Node hoặc vai trò quản trị chuyến.");
        }
        return ApiResponse.success(syncService.getSyncStatus(cruiseId));
    }

    @Operation(
            summary = "Kích hoạt chu kỳ đồng bộ Edge-Cloud ngay lập tức",
            description = "Dành cho quản trị viên/OPS/SHIP_MANAGER kích hoạt EdgeSyncWorker đẩy lô outbox hiện có lên Cloud.")
    @PostMapping("/sync/trigger")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER', 'SHIP_MANAGER', 'ADMIN') and !hasRole('POS')")
    public ApiResponse<EdgeSyncWorker.SyncRunSummary> trigger(
            @RequestParam(defaultValue = "50") int batchSize) {
        return ApiResponse.success(syncWorker.triggerSyncNow(batchSize));
    }

    // -------------------------------------------------------------------------
    // In-Cruise Schedule Change Proposals (Section 9)
    // -------------------------------------------------------------------------
    @Operation(
            summary = "Tạo đề xuất thay đổi cảng/lịch trình trong chuyến (Edge/Cloud)",
            description = "Nhân viên có quyền tạo đề xuất đổi ETA/ETD, bỏ điểm dừng hoặc đổi cảng; lưu cục bộ và đưa vào SyncOutbox.")
    @PostMapping("/cruises/{cruiseId}/schedule-change-proposals")
    @PreAuthorize("hasAnyRole('SHIP_MANAGER', 'OPERATIONS_MANAGER', 'CRUISE_MANAGER', 'ADMIN') and !hasRole('POS')")
    public ApiResponse<EdgeSyncDtos.ScheduleChangeProposalView> createProposal(
            @PathVariable UUID cruiseId,
            @Valid @RequestBody EdgeSyncDtos.CreateScheduleChangeProposalRequest request,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(syncService.createScheduleChangeProposal(cruiseId, request, actor.getUserId()));
    }

    @Operation(
            summary = "Danh sách đề xuất thay đổi cảng/lịch trình của chuyến",
            description = "Trả danh sách các đề xuất thay đổi cảng/lịch trình và trạng thái phê duyệt/áp dụng.")
    @GetMapping("/cruises/{cruiseId}/schedule-change-proposals")
    @PreAuthorize("hasAnyRole('SHIP_MANAGER', 'OPERATIONS_MANAGER', 'CRUISE_MANAGER', 'ADMIN') and !hasRole('POS')")
    public ApiResponse<List<EdgeSyncDtos.ScheduleChangeProposalView>> listProposals(
            @PathVariable UUID cruiseId) {
        return ApiResponse.success(syncService.listScheduleChangeProposals(cruiseId));
    }

    @Operation(
            summary = "Phê duyệt hoặc từ chối đề xuất thay đổi cảng/lịch trình trên Cloud",
            description = "Chỉ thực hiện trên Cloud bởi người có thẩm quyền (OPERATIONS_MANAGER / CRUISE_MANAGER / ADMIN); ghi Outbox CLOUD_TO_EDGE để Edge kéo về.")
    @PostMapping("/schedule-change-proposals/{requestId}/decision")
    @PreAuthorize("hasAnyRole('OPERATIONS_MANAGER', 'CRUISE_MANAGER', 'ADMIN') and !hasRole('POS')")
    public ApiResponse<EdgeSyncDtos.ScheduleChangeProposalView> decideProposal(
            @PathVariable UUID requestId,
            @Valid @RequestBody EdgeSyncDtos.DecideScheduleChangeProposalRequest request,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        return ApiResponse.success(syncService.decideScheduleChangeProposal(requestId, request, actor.getUserId()));
    }

    private void requireEdgeNodeCredential(String nodeIdHeader, String syncToken, String bodyNodeId) {
        if (!isValidNodeCredential(nodeIdHeader, syncToken)) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "EDGE_NODE_AUTH_INVALID",
                    "Thiếu hoặc sai thông tin xác thực máy chủ đồng bộ Edge (X-Edge-Node-Id / X-Edge-Sync-Token).");
        }
        if (bodyNodeId != null && !bodyNodeId.trim().equals(nodeIdHeader.trim())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "EDGE_NODE_ID_MISMATCH",
                    "Header X-Edge-Node-Id không khớp nodeId trong yêu cầu.");
        }
    }

    private boolean isValidNodeCredential(String nodeIdHeader, String syncToken) {
        String configured = props.getSyncToken();
        if (configured == null || configured.isBlank()
                || nodeIdHeader == null || nodeIdHeader.isBlank()
                || syncToken == null || syncToken.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                configured.getBytes(StandardCharsets.UTF_8),
                syncToken.getBytes(StandardCharsets.UTF_8));
    }
}
