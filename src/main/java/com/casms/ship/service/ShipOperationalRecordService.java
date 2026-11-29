package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.repository.ShipRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.sql.Date;
import java.sql.Timestamp;

@Service
@RequiredArgsConstructor
public class ShipOperationalRecordService {
    private final ShipRepository ships;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public record MaintenanceRequest(@NotBlank @Size(max=200) String work,
            @NotNull @PastOrPresent LocalDate performedOn,
            @NotBlank @Size(max=2000) String result, @Size(max=4000) String notes,
            @Size(max=100) List<@NotBlank @Size(max=255) String> documentReferences) {
        public MaintenanceRequest {
            work = work == null ? null : work.strip();
            result = result == null ? null : result.strip();
            notes = notes == null ? null : notes.strip();
            documentReferences = documentReferences == null ? List.of()
                    : documentReferences.stream().map(v -> v == null ? "" : v.strip()).toList();
        }
    }
    public record Maintenance(UUID recordId, MaintenanceRequest data, Instant recordedAt, UUID recordedBy) {}
    public record ProfileChange(long revision, ShipOperationalProfile previousProfile,
            ShipOperationalProfile profile, Instant changedAt, UUID changedBy) {}

    private UUID requireScope(UUID shipId) {
        UUID actor = CruisePlanOperationsAccess.currentShipManager();
        if (actor == null || !ships.isManagedBy(shipId, actor))
            throw new AccessDeniedException("Tàu này chưa được phân công cho bạn.");
        return actor;
    }

    @Transactional(readOnly=true)
    public List<ProfileChange> history(UUID shipId, long before) {
        requireScope(shipId);
        return jdbc.query("""
                SELECT * FROM ship_operational_profile_history
                WHERE ship_id=? AND history_id < ? ORDER BY history_id DESC LIMIT 20
                """, (r,n) -> new ProfileChange(r.getLong("history_id"),
                read(r.getString("previous_profile"), ShipOperationalProfile.class),
                read(r.getString("profile"), ShipOperationalProfile.class),
                r.getTimestamp("changed_at").toInstant(), (UUID)r.getObject("changed_by")), shipId, before);
    }

    @Transactional(readOnly=true)
    public List<Maintenance> maintenance(UUID shipId, Instant before) {
        requireScope(shipId);
        return jdbc.query("""
                SELECT * FROM ship_maintenance_record WHERE ship_id=? AND recorded_at < ?
                ORDER BY recorded_at DESC,record_id DESC LIMIT 20
                """, (r,n) -> new Maintenance((UUID)r.getObject("record_id"), new MaintenanceRequest(
                r.getString("work"),r.getObject("performed_on",LocalDate.class),r.getString("result"),
                r.getString("notes"), readReferences(r.getString("document_references"))),
                r.getTimestamp("recorded_at").toInstant(),(UUID)r.getObject("recorded_by")),
                shipId, Timestamp.from(before));
    }

    /** Immutable, idempotent record: retrying a PUT never creates another maintenance event. */
    @Transactional
    public Maintenance record(UUID shipId, UUID recordId, MaintenanceRequest request) {
        UUID actor = requireScope(shipId);
        var ship = ships.findByIdForUpdate(shipId)
                .orElseThrow(() -> new ResourceNotFoundException("Ship",shipId));
        ShipArchiveService.requireUnarchived(ship);
        if (request.documentReferences().stream().map(String::toLowerCase).distinct().count()
                != request.documentReferences().size())
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"SHIP_MAINTENANCE_INVALID",
                    "Tham chiếu tài liệu không được trùng lặp.");
        jdbc.update("""
                INSERT INTO ship_maintenance_record(record_id,ship_id,work,performed_on,result,notes,document_references,recorded_by)
                VALUES(?,?,?,?,?,?,?::jsonb,?) ON CONFLICT(record_id) DO NOTHING
                """,recordId,shipId,request.work(),request.performedOn(),request.result(),request.notes(),
                write(request.documentReferences()),actor);
        var records = jdbc.queryForList("SELECT * FROM ship_maintenance_record WHERE record_id=? AND ship_id=?",
                recordId,shipId);
        if (records.isEmpty()) throw conflict();
        Map<String,Object> saved = records.getFirst();
        var data = new MaintenanceRequest((String)saved.get("work"), ((Date)saved.get("performed_on")).toLocalDate(),
                (String)saved.get("result"),(String)saved.get("notes"),readReferences(saved.get("document_references").toString()));
        if (!request.equals(data)) throw conflict();
        return new Maintenance(recordId,data,((Timestamp)saved.get("recorded_at")).toInstant(),
                (UUID)saved.get("recorded_by"));
    }
    private BusinessException conflict() {
        return new BusinessException(HttpStatus.CONFLICT,"IDEMPOTENCY_CONFLICT","Mã ghi nhận đã được dùng cho nội dung khác.");
    }
    private <T> T read(String json,Class<T> type) {
        if (json == null) return null;
        try { return mapper.readValue(json,type); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot read ship operational record",e); }
    }
    private List<String> readReferences(String json) {
        return List.of(read(json,String[].class));
    }
    private String write(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot serialize ship operational record",e); }
    }
}
