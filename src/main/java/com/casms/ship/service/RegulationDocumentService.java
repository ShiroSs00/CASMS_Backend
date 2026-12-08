package com.casms.ship.service;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class RegulationDocumentService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final RowMapper<Document> ROW = (r,n) -> new Document(
            r.getObject("document_version_id",UUID.class),r.getString("document_code"),r.getInt("version"),
            r.getLong("revision"),r.getString("title_vi"),r.getString("title_en"),
            Scope.valueOf(r.getString("scope")),r.getString("content_vi"),r.getString("content_en"),
            r.getString("content_format"),r.getObject("effective_from",LocalDate.class),
            r.getObject("effective_to",LocalDate.class),Status.valueOf(r.getString("status")),
            r.getObject("published_at",OffsetDateTime.class));

    private final JdbcTemplate jdbc;
    private final AuditRepository audit;
    private final CruiseWorkHandoffService handoffs;

    public enum Scope { ALL, DOMESTIC, INTERNATIONAL }
    public enum Status { DRAFT, PUBLISHED, RETIRED }
    public record Input(@NotBlank @Pattern(regexp="[A-Z0-9][A-Z0-9_.-]{0,59}") String documentCode,
            @NotBlank @Size(max=250) String titleVi, @Size(max=250) String titleEn, @NotNull Scope scope,
            @NotBlank @Size(max=100_000) String contentVi, @Size(max=100_000) String contentEn,
            @Pattern(regexp="MARKDOWN") String contentFormat, @NotNull LocalDate effectiveFrom, LocalDate effectiveTo) {}
    public record Document(UUID id, String documentCode, int version, long revision, String titleVi, String titleEn,
            Scope scope, String contentVi, String contentEn, String contentFormat, LocalDate effectiveFrom,
            LocalDate effectiveTo, Status status, OffsetDateTime publishedAt) {}

    @Transactional(readOnly=true)
    public List<Document> list(String code, Status status, int page, int size) {
        return jdbc.query("""
                SELECT * FROM "RegulationDocumentVersion"
                WHERE (?::text IS NULL OR document_code=?) AND (?::text IS NULL OR status=?)
                ORDER BY document_code,version DESC LIMIT ? OFFSET ?
                """,ROW,code,code,status==null?null:status.name(),status==null?null:status.name(),size,(long)page*size);
    }

    @Transactional(readOnly=true)
    public Document detail(UUID id) {
        return read(id,false);
    }

    public record CruiseDocuments(
            long privateRevision,
            String privateContent,
            List<Document> documents,
            String plannedScope,
            LocalDate effectiveDate,
            String planStatus,
            boolean editable,
            String readOnlyReason,
            boolean synced,
            List<String> blockers) {
        public CruiseDocuments(long privateRevision, String privateContent, List<Document> documents) {
            this(privateRevision, privateContent, documents, null, null, null, false, null, !documents.isEmpty(), List.of());
        }
    }

    private record CruiseRegBasis(
            long privateRevision,
            String privateContent,
            String plannedScope,
            LocalDate effectiveDate,
            String cruiseStatus,
            String reviewStatus) {}

    private CruiseRegBasis loadCruiseRegBasis(UUID cruise, boolean lock) {
        return jdbc.query("""
                SELECT c.private_regulation_revision,
                       c.private_regulation_content,
                       c.planned_scope,
                       COALESCE(
                           (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date,
                           i.start_date
                       ) AS effective_date,
                       c.status::text AS cruise_status,
                       COALESCE(r.status, 'DRAFT') AS review_status
                FROM "Cruise" c
                LEFT JOIN "Itinerary" i ON i.cruise_id = c.cruise_id
                LEFT JOIN "CruisePlanReview" r ON r.cruise_id = c.cruise_id
                WHERE c.cruise_id = ?
                """ + (lock ? " FOR UPDATE OF c" : ""),
                (rs, row) -> new CruiseRegBasis(
                        rs.getLong("private_regulation_revision"),
                        rs.getString("private_regulation_content"),
                        rs.getString("planned_scope"),
                        rs.getObject("effective_date", LocalDate.class),
                        rs.getString("cruise_status"),
                        rs.getString("review_status")),
                cruise).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruise));
    }

    private boolean isValidScope(String scope) {
        return "DOMESTIC".equals(scope) || "INTERNATIONAL".equals(scope);
    }

    private boolean isEditableLifecycle(CruiseRegBasis basis) {
        return "DRAFT".equals(basis.cruiseStatus())
                && !"SUBMITTED".equals(basis.reviewStatus())
                && !"APPROVED".equals(basis.reviewStatus());
    }

    @Transactional(readOnly = true)
    public List<Document> applicableGeneralDocuments(String plannedScope, LocalDate effectiveDate) {
        if (!isValidScope(plannedScope) || effectiveDate == null) {
            return List.of();
        }
        return jdbc.query("""
                SELECT * FROM "RegulationDocumentVersion"
                WHERE status = 'PUBLISHED'
                  AND (scope = 'ALL' OR scope = ?)
                  AND effective_from <= ?
                  AND (effective_to IS NULL OR effective_to > ?)
                ORDER BY scope <> 'ALL', document_code, version
                """, ROW, plannedScope, effectiveDate, effectiveDate);
    }

    /**
     * Write-only helper: synchronizes CruiseRegulationDocument for an editable DRAFT cruise
     * based on its planned_scope and departure date (Asia/Ho_Chi_Minh).
     * Never modifies SUBMITTED/APPROVED/non-DRAFT cruises.
     */
    public List<UUID> syncCruiseGeneralDocuments(UUID cruise) {
        CruiseRegBasis basis = loadCruiseRegBasis(cruise, true);
        if (!isEditableLifecycle(basis)) {
            return jdbc.queryForList(
                    "SELECT document_version_id FROM \"CruiseRegulationDocument\" WHERE cruise_id=? ORDER BY display_order",
                    UUID.class, cruise);
        }
        jdbc.update("DELETE FROM \"CruiseRegulationDocument\" WHERE cruise_id=?", cruise);
        if (!isValidScope(basis.plannedScope()) || basis.effectiveDate() == null) {
            return List.of();
        }
        jdbc.update("""
                INSERT INTO "CruiseRegulationDocument" (cruise_id, document_version_id, display_order)
                SELECT ?, document_version_id, row_number() OVER (ORDER BY scope <> 'ALL', document_code, version)
                FROM "RegulationDocumentVersion"
                WHERE status = 'PUBLISHED'
                  AND (scope = 'ALL' OR scope = ?)
                  AND effective_from <= ?
                  AND (effective_to IS NULL OR effective_to > ?)
                """, cruise, basis.plannedScope(), basis.effectiveDate(), basis.effectiveDate());
        return jdbc.queryForList(
                "SELECT document_version_id FROM \"CruiseRegulationDocument\" WHERE cruise_id=? ORDER BY display_order",
                UUID.class, cruise);
    }

    @Transactional(readOnly=true)
    public CruiseDocuments cruiseDocuments(UUID cruise) {
        return cruiseDocuments(cruise, null);
    }

    @Transactional(readOnly=true)
    public CruiseDocuments cruiseDocuments(UUID cruise, com.casms.security.principal.CasmsPrincipal actor) {
        CruiseRegBasis basis = loadCruiseRegBasis(cruise, false);
        List<Document> persisted = jdbc.query("""
                SELECT v.* FROM "CruiseRegulationDocument" l
                JOIN "RegulationDocumentVersion" v USING(document_version_id)
                WHERE l.cruise_id=? ORDER BY l.display_order
                """, ROW, cruise);

        boolean planEditable = isEditableLifecycle(basis);
        List<Document> docs;
        boolean synced;
        if (!planEditable) {
            // Locked/submitted/approved cruise: always read persisted snapshot links
            docs = persisted;
            synced = !persisted.isEmpty();
        } else {
            // Editable DRAFT cruise: compute live applicable general docs (zero DB writes on GET)
            List<Document> applicable = applicableGeneralDocuments(basis.plannedScope(), basis.effectiveDate());
            List<UUID> persistedIds = persisted.stream().map(Document::id).toList();
            List<UUID> applicableIds = applicable.stream().map(Document::id).toList();
            docs = applicable;
            synced = !applicableIds.isEmpty() && persistedIds.equals(applicableIds);
        }

        List<String> blockers = new java.util.ArrayList<>();
        if (!isValidScope(basis.plannedScope())) {
            blockers.add("CRUISE_SCOPE_REQUIRED");
        }
        if (basis.effectiveDate() == null) {
            blockers.add("CRUISE_DEPARTURE_DATE_REQUIRED");
        }
        if (blockers.isEmpty() && docs.isEmpty()) {
            blockers.add("GENERAL_REGULATION_DOCUMENTS_MISSING");
        }

        boolean actorCanEdit = false;
        String readOnlyReason = null;
        if (actor != null) {
            boolean isCoord = handoffs != null && handoffs.coordinator(cruise, actor);
            boolean canChange = handoffs != null && handoffs.canChange(cruise);
            if (!planEditable || !canChange) {
                readOnlyReason = "PLAN_LOCKED";
            } else if (!isCoord) {
                readOnlyReason = "NOT_COORDINATOR";
            } else {
                actorCanEdit = true;
            }
        } else if (!planEditable) {
            readOnlyReason = "PLAN_LOCKED";
        }

        return new CruiseDocuments(
                basis.privateRevision(),
                basis.privateContent(),
                docs,
                basis.plannedScope(),
                basis.effectiveDate(),
                basis.reviewStatus(),
                actorCanEdit,
                readOnlyReason,
                synced,
                List.copyOf(blockers));
    }

    @Transactional(readOnly = true)
    public Document cruiseDocumentVersion(UUID cruiseId, UUID documentVersionId) {
        // Verify this version belongs to the cruise (current link, submitted/approved snapshot, or booking acceptance snapshot)
        boolean referenced = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseRegulationDocument"
                    WHERE cruise_id = ? AND document_version_id = ?
                ) OR EXISTS (
                    SELECT 1 FROM "CruisePlanReview" r
                    WHERE r.cruise_id = ?
                      AND r.snapshot IS NOT NULL
                      AND (
                          (jsonb_typeof(r.snapshot->'regulationDocumentVersions') = 'array'
                           AND jsonb_exists(r.snapshot->'regulationDocumentVersions', ?::text))
                          OR (jsonb_typeof(r.snapshot->'regulationDocumentsSnapshot') = 'array'
                              AND EXISTS (
                                  SELECT 1 FROM jsonb_array_elements(r.snapshot->'regulationDocumentsSnapshot') elem
                                  WHERE elem->>'documentVersionId' = ?::text
                              ))
                      )
                ) OR EXISTS (
                    SELECT 1 FROM "BookingContract" bc
                    JOIN "Booking" b ON b.booking_id = bc.booking_id
                    WHERE b.cruise_id = ?
                      AND bc.regulation_snapshot IS NOT NULL
                      AND jsonb_typeof(bc.regulation_snapshot->'documents') = 'array'
                      AND EXISTS (
                          SELECT 1 FROM jsonb_array_elements(bc.regulation_snapshot->'documents') elem
                          WHERE elem->>'documentVersionId' = ?::text
                      )
                )
                """, Boolean.class,
                cruiseId, documentVersionId,
                cruiseId, documentVersionId.toString(), documentVersionId.toString(),
                cruiseId, documentVersionId.toString()));
        if (!referenced) {
            throw new ResourceNotFoundException("Cruise regulation document version", documentVersionId);
        }
        return read(documentVersionId, false);
    }

    public CruiseDocuments saveCruiseDocuments(UUID cruise, long revision, String privateContent,
            com.casms.security.principal.CasmsPrincipal actor) {
        loadCruiseRegBasis(cruise, true);
        if (!handoffs.coordinator(cruise,actor) || !handoffs.canChange(cruise)) {
            throw new BusinessException(HttpStatus.FORBIDDEN,"CRUISE_REGULATION_SCOPE_FORBIDDEN",
                    "Chỉ người phụ trách được sửa quy định của chuyến đang chuẩn bị.");
        }
        if (!safeMarkdown(privateContent)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"REGULATION_DOCUMENT_CONTENT_UNSAFE",
                    "Quy định riêng chỉ hỗ trợ Markdown văn bản.");
        }
        String normalizedContent = (privateContent == null || privateContent.isBlank()) ? null : privateContent;
        if (jdbc.update("""
                UPDATE "Cruise" SET private_regulation_content=?,private_regulation_revision=private_regulation_revision+1
                WHERE cruise_id=? AND private_regulation_revision=?
                """, normalizedContent, cruise, revision)!=1) throw conflict("STALE_REVISION");
        syncCruiseGeneralDocuments(cruise);
        audit(cruise,actor.getUserId(),"CRUISE_REGULATION_DOCUMENTS_SAVED");
        return cruiseDocuments(cruise, actor);
    }

    public Document create(Input input, UUID actor) {
        validate(input);
        // Serialize version number allocation per document family. Drafts can overlap until published.
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext('regulation document'),hashtext(?))",
                rs -> { },input.documentCode());
        int next = jdbc.queryForObject("""
                SELECT COALESCE(max(version),0)+1 FROM "RegulationDocumentVersion" WHERE document_code=?
                """,Integer.class,input.documentCode());
        UUID id = jdbc.queryForObject("""
                INSERT INTO "RegulationDocumentVersion" (document_code,version,title_vi,title_en,scope,content_vi,
                    content_en,content_format,effective_from,effective_to,created_by)
                VALUES (?,?,?,?,?,?,?,'MARKDOWN',?,?,?) RETURNING document_version_id
                """,UUID.class,input.documentCode(),next,input.titleVi().strip(),input.titleEn(),input.scope().name(),
                input.contentVi(),input.contentEn(),input.effectiveFrom(),input.effectiveTo(),actor);
        audit(id,actor,"REGULATION_DOCUMENT_DRAFT_CREATED");
        return detail(id);
    }

    public Document cloneVersion(UUID id, UUID actor) {
        var old=detail(id);
        return create(new Input(old.documentCode(),old.titleVi(),old.titleEn(),old.scope(),old.contentVi(),
                old.contentEn(),old.contentFormat(),old.effectiveFrom(),old.effectiveTo()),actor);
    }

    public Document update(UUID id, long revision, Input input, UUID actor) {
        var current=requireDraft(id,revision);
        validate(input);
        if (!current.documentCode().equals(input.documentCode())) throw conflict("REGULATION_DOCUMENT_CODE_IMMUTABLE");
        jdbc.update("""
                UPDATE "RegulationDocumentVersion" SET title_vi=?,title_en=?,scope=?,content_vi=?,content_en=?,
                    effective_from=?,effective_to=?,revision=revision+1 WHERE document_version_id=?
                """,input.titleVi().strip(),input.titleEn(),input.scope().name(),input.contentVi(),input.contentEn(),
                input.effectiveFrom(),input.effectiveTo(),id);
        audit(id,actor,"REGULATION_DOCUMENT_DRAFT_UPDATED");
        return detail(id);
    }

    public void delete(UUID id, long revision, UUID actor) {
        requireDraft(id,revision);
        jdbc.update("DELETE FROM \"RegulationDocumentVersion\" WHERE document_version_id=?",id);
        audit(id,actor,"REGULATION_DOCUMENT_DRAFT_DELETED");
    }

    public Document publish(UUID id, long revision, UUID actor) {
        var document=requireDraft(id,revision);
        validate(new Input(document.documentCode(),document.titleVi(),document.titleEn(),document.scope(),
                document.contentVi(),document.contentEn(),document.contentFormat(),document.effectiveFrom(),
                document.effectiveTo()));
        if (document.effectiveTo()!=null && !LocalDate.now(BUSINESS_ZONE).isBefore(document.effectiveTo())) {
            throw conflict("REGULATION_DOCUMENT_EXPIRED");
        }
        try {
            jdbc.update("""
                    UPDATE "RegulationDocumentVersion"
                    SET status='PUBLISHED',published_by=?,published_at=now(),revision=revision+1
                    WHERE document_version_id=?
                    """,actor,id);
        } catch (DataIntegrityViolationException failure) {
            if (failure.getMostSpecificCause() instanceof java.sql.SQLException sql
                    && "23P01".equals(sql.getSQLState())) throw conflict("REGULATION_DOCUMENT_PERIOD_OVERLAP");
            throw failure;
        }
        audit(id,actor,"REGULATION_DOCUMENT_PUBLISHED");
        return detail(id);
    }

    public Document retire(UUID id, long revision, UUID actor) {
        var document=read(id,true);
        requireRevision(document,revision);
        if (document.status()!=Status.PUBLISHED) throw conflict("REGULATION_DOCUMENT_NOT_PUBLISHED");
        jdbc.update("""
                UPDATE "RegulationDocumentVersion" SET status='RETIRED',revision=revision+1
                WHERE document_version_id=?
                """,id);
        audit(id,actor,"REGULATION_DOCUMENT_RETIRED");
        return detail(id);
    }

    private Document requireDraft(UUID id,long revision) {
        var doc=read(id,true);
        requireRevision(doc,revision);
        if (doc.status()!=Status.DRAFT) throw conflict("REGULATION_DOCUMENT_IMMUTABLE");
        return doc;
    }

    private static void requireRevision(Document doc,long revision) {
        if (doc.revision()!=revision) throw conflict("STALE_REVISION");
    }

    private Document read(UUID id,boolean lock) {
        return jdbc.query("SELECT * FROM \"RegulationDocumentVersion\" WHERE document_version_id=?"
                +(lock?" FOR UPDATE":""),ROW,id).stream().findFirst()
                .orElseThrow(()->new ResourceNotFoundException("Regulation document",id));
    }

    private static void validate(Input input) {
        if (input.effectiveTo()!=null && !input.effectiveFrom().isBefore(input.effectiveTo())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"REGULATION_DOCUMENT_INVALID_PERIOD",
                    "Ngày hết hiệu lực phải sau ngày bắt đầu.");
        }
        if (input.contentFormat()!=null && !"MARKDOWN".equals(input.contentFormat())
                || !safeMarkdown(input.titleVi()) || !safeMarkdown(input.titleEn())
                || !safeMarkdown(input.contentVi()) || !safeMarkdown(input.contentEn())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"REGULATION_DOCUMENT_UNSAFE_CONTENT",
                    "Chỉ hỗ trợ Markdown văn bản, không có mã HTML nhúng hoặc liên kết chủ động.");
        }
    }

    static boolean safeMarkdown(String text) {
        return text==null || text.codePoints().noneMatch(c -> c=='<' || c=='[' || c=='&'
                || Character.isISOControl(c) && c!='\n' && c!='\r' && c!='\t');
    }

    private static BusinessException conflict(String code) {
        return new BusinessException(HttpStatus.CONFLICT,code,"Không thể cập nhật phiên bản văn bản ở trạng thái hiện tại.");
    }

    private void audit(UUID id,UUID actor,String action) {
        var event=new AuditLog();
        event.setActorUserId(actor);
        event.setEntityType("RegulationDocumentVersion");
        event.setEntityId(id);
        event.setAction(action);
        event.setResult("SUCCESS");
        audit.save(event);
    }
}
