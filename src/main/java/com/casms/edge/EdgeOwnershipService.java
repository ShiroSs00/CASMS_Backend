package com.casms.edge;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class EdgeOwnershipService {

    private static final Set<String> CLOUD_BLOCKED_STATUSES = Set.of("HANDED_OVER", "EDGE_ACTIVE", "RETURNING");

    private final JdbcTemplate jdbc;
    private final EdgeModeProperties props;

    @Transactional(readOnly = true)
    public Optional<EdgeSyncDtos.OwnershipView> findOwnership(UUID cruiseId) {
        if (cruiseId == null || jdbc == null) return Optional.empty();
        List<EdgeSyncDtos.OwnershipView> rows = jdbc.query("""
                SELECT cruise_id, node_id, ownership_epoch, status, snapshot_watermark, manifest_checksum,
                       claimed_at, activated_at, returned_at, last_contact_at,
                       last_applied_sequence, last_reported_pending_count
                FROM "CruiseEdgeOwnership"
                WHERE cruise_id = ?
                """, (rs, i) -> new EdgeSyncDtos.OwnershipView(
                rs.getObject("cruise_id", UUID.class),
                rs.getString("node_id"),
                rs.getLong("ownership_epoch"),
                rs.getString("status"),
                toInstant(rs.getTimestamp("snapshot_watermark")),
                rs.getString("manifest_checksum"),
                toInstant(rs.getTimestamp("claimed_at")),
                toInstant(rs.getTimestamp("activated_at")),
                toInstant(rs.getTimestamp("returned_at")),
                toInstant(rs.getTimestamp("last_contact_at")),
                rs.getLong("last_applied_sequence"),
                rs.getInt("last_reported_pending_count")), cruiseId);
        return rows.stream().findFirst();
    }

    /**
     * Step 1 & 5 of handover: Cloud locks conflicting mutations, assigns node + epoch,
     * and supports idempotent retry/recovery on the same (nodeId, epoch) if ACK was lost.
     */
    @Transactional
    public EdgeSyncDtos.OwnershipView claimOwnership(EdgeSyncDtos.ClaimOwnershipRequest req) {
        Boolean cruiseExists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"Cruise\" WHERE cruise_id = ?)",
                Boolean.class, req.cruiseId());
        if (!Boolean.TRUE.equals(cruiseExists)) {
            throw new ResourceNotFoundException("Cruise", req.cruiseId());
        }

        // Lock Cruise row to serialize handover transitions
        jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id = ? FOR UPDATE", UUID.class, req.cruiseId());

        Optional<EdgeSyncDtos.OwnershipView> existingOpt = findOwnership(req.cruiseId());
        Instant now = Instant.now();

        if (existingOpt.isEmpty()) {
            long epoch = 1L;
            String initialStatus = req.confirmReady() ? "EDGE_ACTIVE" : "HANDED_OVER";
            jdbc.update("""
                    INSERT INTO "CruiseEdgeOwnership" (
                        cruise_id, node_id, ownership_epoch, status, snapshot_watermark,
                        manifest_checksum, claimed_at, activated_at, last_contact_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    req.cruiseId(), req.nodeId().trim(), epoch, initialStatus,
                    Timestamp.from(now), req.manifestChecksum(),
                    Timestamp.from(now), req.confirmReady() ? Timestamp.from(now) : null,
                    Timestamp.from(now), Timestamp.from(now));
            return findOwnership(req.cruiseId()).orElseThrow();
        }

        EdgeSyncDtos.OwnershipView cur = existingOpt.get();
        String requestedNode = req.nodeId().trim();

        // Prevent two nodes from owning the same cruise concurrently
        if (CLOUD_BLOCKED_STATUSES.contains(cur.status()) && !cur.nodeId().equals(requestedNode)) {
            throw new BusinessException(HttpStatus.CONFLICT, "EDGE_OWNERSHIP_CONFLICT",
                    "Chuyến đang thuộc quyền vận hành của node khác (" + cur.nodeId() + ", epoch=" + cur.ownershipEpoch() + ").");
        }

        // Idempotent recovery or activation on same node & epoch
        if (cur.nodeId().equals(requestedNode) && CLOUD_BLOCKED_STATUSES.contains(cur.status())) {
            if (req.expectedEpoch() != null && !req.expectedEpoch().equals(cur.ownershipEpoch())) {
                throw new BusinessException(HttpStatus.CONFLICT, "EDGE_EPOCH_MISMATCH",
                        "Epoch bàn giao không khớp (expected=" + req.expectedEpoch() + ", current=" + cur.ownershipEpoch() + ").");
            }
            if (req.confirmReady() && "HANDED_OVER".equals(cur.status())) {
                jdbc.update("""
                        UPDATE "CruiseEdgeOwnership"
                        SET status = 'EDGE_ACTIVE',
                            manifest_checksum = COALESCE(?, manifest_checksum),
                            activated_at = COALESCE(activated_at, ?),
                            last_contact_at = ?,
                            updated_at = ?
                        WHERE cruise_id = ?
                        """, req.manifestChecksum(), Timestamp.from(now), Timestamp.from(now), Timestamp.from(now), req.cruiseId());
            } else {
                jdbc.update("UPDATE \"CruiseEdgeOwnership\" SET last_contact_at = ?, updated_at = ? WHERE cruise_id = ?",
                        Timestamp.from(now), Timestamp.from(now), req.cruiseId());
            }
            return findOwnership(req.cruiseId()).orElseThrow();
        }

        // Re-handover after RETURNED -> increment epoch
        long nextEpoch = cur.ownershipEpoch() + 1;
        String nextStatus = req.confirmReady() ? "EDGE_ACTIVE" : "HANDED_OVER";
        jdbc.update("""
                UPDATE "CruiseEdgeOwnership"
                SET node_id = ?, ownership_epoch = ?, status = ?,
                    snapshot_watermark = ?, manifest_checksum = ?,
                    claimed_at = ?, activated_at = ?, returned_at = NULL,
                    last_contact_at = ?, updated_at = ?
                WHERE cruise_id = ?
                """,
                requestedNode, nextEpoch, nextStatus,
                Timestamp.from(now), req.manifestChecksum(),
                Timestamp.from(now), req.confirmReady() ? Timestamp.from(now) : null,
                Timestamp.from(now), Timestamp.from(now), req.cruiseId());
        return findOwnership(req.cruiseId()).orElseThrow();
    }

    /**
     * Local Edge activation: ONLY called after Cloud has granted ownership (epoch) and bootstrap passed.
     */
    @Transactional
    public EdgeSyncDtos.OwnershipView recordLocalActivation(
            UUID cruiseId, String nodeId, long epoch, Instant watermark, String manifestChecksum) {
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO "CruiseEdgeOwnership" (
                    cruise_id, node_id, ownership_epoch, status, snapshot_watermark,
                    manifest_checksum, claimed_at, activated_at, last_contact_at, updated_at
                ) VALUES (?, ?, ?, 'EDGE_ACTIVE', ?, ?, ?, ?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET
                    node_id = excluded.node_id,
                    ownership_epoch = excluded.ownership_epoch,
                    status = 'EDGE_ACTIVE',
                    snapshot_watermark = excluded.snapshot_watermark,
                    manifest_checksum = excluded.manifest_checksum,
                    activated_at = excluded.activated_at,
                    returned_at = NULL,
                    last_contact_at = excluded.last_contact_at,
                    updated_at = excluded.updated_at
                """,
                cruiseId, nodeId, epoch,
                watermark != null ? Timestamp.from(watermark) : Timestamp.from(now),
                manifestChecksum, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now), Timestamp.from(now));
        return findOwnership(cruiseId).orElseThrow();
    }

    /**
     * Hand ownership back to Cloud ONLY when Edge reports 0 pending events and Cloud has no unresolved conflicts.
     */
    @Transactional
    public EdgeSyncDtos.OwnershipView returnOwnership(EdgeSyncDtos.ReturnOwnershipRequest req) {
        jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id = ? FOR UPDATE", UUID.class, req.cruiseId());
        EdgeSyncDtos.OwnershipView cur = findOwnership(req.cruiseId())
                .orElseThrow(() -> new BusinessException(HttpStatus.CONFLICT, "EDGE_OWNERSHIP_NOT_FOUND",
                        "Chuyến chưa có bản ghi bàn giao Edge."));
        if (!cur.nodeId().equals(req.nodeId().trim()) || cur.ownershipEpoch() != req.ownershipEpoch()) {
            throw new BusinessException(HttpStatus.CONFLICT, "EDGE_EPOCH_MISMATCH",
                    "Node hoặc epoch hoàn trả quyền không khớp quyền sở hữu hiện tại.");
        }
        if (req.reportedPendingCount() > 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "EDGE_PENDING_SYNC_REMAINING",
                    "Edge vẫn còn " + req.reportedPendingCount() + " sự kiện chưa đồng bộ; không thể bàn giao ngược về Cloud.");
        }
        Long unresolvedConflicts = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "SyncInbox"
                WHERE cruise_id = ? AND direction = 'EDGE_TO_CLOUD' AND apply_status = 'CONFLICT'
                """, Long.class, req.cruiseId());
        if (unresolvedConflicts != null && unresolvedConflicts > 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "EDGE_UNRESOLVED_CONFLICTS",
                    "Còn " + unresolvedConflicts + " xung đột đồng bộ chưa xử lý; chưa thể hoàn tất bàn giao ngược.");
        }
        Instant now = Instant.now();
        jdbc.update("""
                UPDATE "CruiseEdgeOwnership"
                SET status = 'RETURNED', returned_at = ?, last_contact_at = ?,
                    last_reported_pending_count = 0, updated_at = ?
                WHERE cruise_id = ?
                """, Timestamp.from(now), Timestamp.from(now), Timestamp.from(now), req.cruiseId());
        return findOwnership(req.cruiseId()).orElseThrow();
    }

    /**
     * Enforces write ownership:
     * - On Cloud: rejects operational mutations when cruise is owned by an Edge node (unless applying remote Edge event).
     * - On Edge: rejects operational mutations unless THIS node actively holds EDGE_ACTIVE ownership (unless applying remote Cloud event).
     */
    public void requireWriteAllowed(UUID cruiseId) {
        if (cruiseId == null || EdgeSyncContext.isApplyingRemoteEvent() || jdbc == null) {
            return;
        }
        Optional<EdgeSyncDtos.OwnershipView> ownershipOpt = findOwnership(cruiseId);
        if (props.isEdgeMode()) {
            if (ownershipOpt.isEmpty()
                    || !"EDGE_ACTIVE".equals(ownershipOpt.get().status())
                    || !props.getNodeId().equals(ownershipOpt.get().nodeId())) {
                throw new BusinessException(HttpStatus.CONFLICT, "EDGE_OWNERSHIP_NOT_ACTIVE",
                        "Node Edge (" + props.getNodeId() + ") chưa được Cloud cấp quyền vận hành (EDGE_ACTIVE) cho chuyến này.");
            }
        } else {
            if (ownershipOpt.isPresent() && CLOUD_BLOCKED_STATUSES.contains(ownershipOpt.get().status())) {
                throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_OWNED_BY_EDGE",
                        "Chuyến đang thuộc quyền vận hành của Edge node " + ownershipOpt.get().nodeId()
                                + " (epoch=" + ownershipOpt.get().ownershipEpoch() + "); không được ghi xung đột trực tiếp trên Cloud.");
            }
        }
    }

    public long currentEpoch(UUID cruiseId) {
        return findOwnership(cruiseId).map(EdgeSyncDtos.OwnershipView::ownershipEpoch).orElse(0L);
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
