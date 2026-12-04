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

    public record CruiseDocuments(long privateRevision, String privateContent, List<Document> documents) {}

    @Transactional(readOnly=true)
    public CruiseDocuments cruiseDocuments(UUID cruise) {
        return jdbc.query("""
                SELECT private_regulation_revision,private_regulation_content
                FROM "Cruise" WHERE cruise_id=?
                """, (rs,row) -> new CruiseDocuments(rs.getLong(1),rs.getString(2),jdbc.query("""
                        SELECT v.* FROM "CruiseRegulationDocument" l
                        JOIN "RegulationDocumentVersion" v USING(document_version_id)
                        WHERE l.cruise_id=? ORDER BY l.display_order
                        """, ROW, cruise)), cruise).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Cruise",cruise));
    }

    public CruiseDocuments saveCruiseDocuments(UUID cruise, long revision, String privateContent,
            com.casms.security.principal.CasmsPrincipal actor) {
        var scope = jdbc.query("""
                SELECT planned_scope FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, (rs,row) -> java.util.Optional.ofNullable(rs.getString(1)), cruise).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Cruise",cruise));
        if (!handoffs.coordinator(cruise,actor) || !handoffs.canChange(cruise)) {
            throw new BusinessException(HttpStatus.FORBIDDEN,"CRUISE_REGULATION_SCOPE_FORBIDDEN",
                    "Chỉ người phụ trách được sửa quy định của chuyến đang chuẩn bị.");
        }
        if (!safeMarkdown(privateContent)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"REGULATION_DOCUMENT_CONTENT_UNSAFE",
                    "Quy định riêng chỉ hỗ trợ Markdown văn bản.");
        }
        if (jdbc.update("""
                UPDATE "Cruise" SET private_regulation_content=?,private_regulation_revision=private_regulation_revision+1
                WHERE cruise_id=? AND private_regulation_revision=?
                """, privateContent, cruise, revision)!=1) throw conflict("STALE_REVISION");
        jdbc.update("""
                DELETE FROM "CruiseRegulationDocument" WHERE cruise_id=?
                """, cruise);
        var date=LocalDate.now(BUSINESS_ZONE);
        jdbc.update("""
                INSERT INTO "CruiseRegulationDocument" (cruise_id,document_version_id,display_order)
                SELECT ?,document_version_id,row_number() OVER (ORDER BY scope<>'ALL',document_code,version)
                FROM "RegulationDocumentVersion"
                WHERE status='PUBLISHED' AND (scope='ALL' OR scope=?)
                  AND effective_from<=? AND (effective_to IS NULL OR effective_to>?)
                """, cruise, scope.orElse(null), date, date);
        audit(cruise,actor.getUserId(),"CRUISE_REGULATION_DOCUMENTS_SAVED");
        return cruiseDocuments(cruise);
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
