package com.casms.ship.service;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class DepartureSaleTermsService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AuditRepository audit;
    private final DepartureChargeResolver resolver;

    public DepartureSaleTermsService(JdbcTemplate jdbc, ObjectMapper mapper, AuditRepository audit,
                                     DepartureChargeResolver resolver) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.audit = audit;
        this.resolver = resolver;
    }

    public enum Applicability { APPLICABLE, NOT_APPLICABLE }
    public record Charge(@NotNull Applicability applicability, BigDecimal value, String reason, String evidence) {}
    public record Terms(
            @Schema(description = "Tax rate as a fraction from 0 to 1 when applicable")
            @NotNull @Valid Charge tax,
            @Schema(description = "Port fee per passenger in the departure sale currency")
            @NotNull @Valid Charge portFee) {}
    public record Write(@NotNull Long expectedRevision, @NotNull @Valid Terms terms) {}
    public record Review(@NotNull Long expectedRevision, String reason) {}
    public record View(long revision, String status, Terms terms, String submittedHash,
                       UUID submittedBy, OffsetDateTime submittedAt, UUID reviewedBy, OffsetDateTime reviewedAt,
                       String planStatus, String currency, DepartureChargeResolver.Resolution catalog) {
        public View(long revision, String status, Terms terms, String submittedHash,
               UUID submittedBy, OffsetDateTime submittedAt, UUID reviewedBy, OffsetDateTime reviewedAt,
               String planStatus, String currency) {
            this(revision,status,terms,submittedHash,submittedBy,submittedAt,reviewedBy,reviewedAt,planStatus,currency,null);
        }
    }
    public record SetupRequest(UUID cruiseId, String cruiseCode, String cruiseName,
                               String departurePort, String returnPort, List<String> ports,
                               UUID shipId, String shipName, Instant departureDatetime) {}

    public boolean requestSetup(UUID id, UUID actor) { throw retired(); }

    public boolean pendingSetup(UUID id) { throw retired(); }

    public List<SetupRequest> setupRequests() { throw retired(); }

    @Transactional(readOnly=true)
    public View read(UUID id) {
        requirePackage(id);
        View row = current(id);
        if (useFrozen(id,row)) return row;
        var resolution = resolver.resolve(id);
        return new View(row.revision(), resolution.ready() ? "READY" : "MISSING", terms(resolution), null,
                null, null, null, null, row.planStatus(), resolution.currency(), resolution);
    }

    private boolean useFrozen(UUID id, View row) {
        return "APPROVED".equals(row.status()) && ("APPROVED".equals(row.planStatus())
                || Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT opened_for_sale_at IS NOT NULL OR status IN ('PUBLISHED','IN_PROGRESS','COMPLETED')
                    FROM "Cruise" WHERE cruise_id=?
                    """, Boolean.class, id)));
    }

    public void lockCatalogForApproval() {
        jdbc.execute("LOCK TABLE \"TaxRateCatalog\", \"PortPassengerFeeCatalog\" IN SHARE MODE");
    }

    /** Called after the submitted dossier fingerprint was verified under the cruise/catalog locks. */
    @Transactional
    public void ensureApprovedForPlan(UUID id, UUID actor) {
        requirePackage(id);
        var resolution = resolver.resolve(id);
        if (!resolution.ready()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "COMMERCIAL_CATALOG_CONFIGURATION_REQUIRED",
                    "Thiếu cấu hình thuế/phí hợp lệ.", Map.of("blockers",resolution.blockers()));
        }
        var terms = terms(resolution);
        var evidence = encode(resolution);
        var fingerprint = CruiseMainflowService.hash(evidence);
        jdbc.update("""
                INSERT INTO "DepartureSaleTerms" (cruise_id,revision,status,terms,catalog_snapshot,submitted_hash,
                    reviewed_by,reviewed_at,maker_ids)
                VALUES (?,1,'APPROVED',?,?::jsonb,?,?,now(),ARRAY[]::uuid[])
                ON CONFLICT (cruise_id) DO UPDATE SET revision="DepartureSaleTerms".revision+1,
                    status='APPROVED',terms=excluded.terms,catalog_snapshot=excluded.catalog_snapshot,
                    submitted_hash=excluded.submitted_hash,reviewed_by=excluded.reviewed_by,reviewed_at=excluded.reviewed_at
                """,id,encode(terms),evidence,fingerprint,actor);
        record(id,actor,"FREEZE_CATALOG_WITH_PLAN",null);
    }

    private Terms terms(DepartureChargeResolver.Resolution resolution) {
        var tax = resolution.tax();
        return new Terms(tax == null ? null : new Charge(Applicability.APPLICABLE,tax.data().rate(),
                tax.data().applicabilityNote(),tax.data().sourceRef()),
                resolution.totalFeePerPassenger() == null ? null
                        : new Charge(Applicability.APPLICABLE,resolution.totalFeePerPassenger(),
                            "Tổng phí theo lượt đã đối chiếu", "PortPassengerFeeCatalog"));
    }

    private View current(UUID id) {
        String currency = jdbc.queryForObject("SELECT sale_currency FROM \"Cruise\" WHERE cruise_id=?", String.class, id);
        String planStatus = jdbc.query("SELECT status FROM \"CruisePlanReview\" WHERE cruise_id=?",
                (row,n) -> row.getString(1), id).stream().findFirst().orElse("DRAFT");
        return jdbc.query("""
            SELECT revision,status,terms,submitted_hash,submitted_by,submitted_at,reviewed_by,reviewed_at,catalog_snapshot
            FROM "DepartureSaleTerms" WHERE cruise_id=?
            """, (r,n) -> new View(r.getLong(1),r.getString(2),decode(r.getString(3)),r.getString(4),
                r.getObject(5,UUID.class),r.getObject(6,OffsetDateTime.class),
                r.getObject(7,UUID.class),r.getObject(8,OffsetDateTime.class),planStatus,currency,decodeCatalog(r.getString(9))), id)
                .stream().findFirst().orElse(new View(0,"MISSING",null,null,null,null,null,null,planStatus,currency));
    }

    static final String PACKAGE_MANAGED_SQL = """
        SELECT EXISTS(SELECT 1 FROM "Cruise" c WHERE cruise_id=? AND
          (source_version_id IS NOT NULL
           OR EXISTS(SELECT 1 FROM "DepartureFarePackage" f WHERE f.cruise_id=c.cruise_id)
           OR EXISTS(SELECT 1 FROM "CruiseRoomPriceProposal" rp WHERE rp.cruise_id=c.cruise_id)
           OR EXISTS(SELECT 1 FROM "StaffingRequest" sr WHERE sr.cruise_id=c.cruise_id AND sr.workflow_version='V3')))
        """;

    private void requirePackage(UUID id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject(PACKAGE_MANAGED_SQL, Boolean.class, id)))
            throw conflict("CRUISE_PACKAGE_PRICING_REQUIRED");
    }

    public record HistoryEntry(UUID actorId, String action, Instant recordedAt,
                               JsonNode evidence) {}

    public List<HistoryEntry> history(UUID id) {
        requirePackage(id);
        return jdbc.query("""
            SELECT actor_user_id,action,occurred_at,detail FROM audit_log
            WHERE entity_type='DepartureSaleTerms' AND entity_id=?
            ORDER BY occurred_at DESC,audit_id DESC
            """,(row,index)->new HistoryEntry(row.getObject(1,UUID.class),row.getString(2),
                row.getObject(3,OffsetDateTime.class).toInstant(),decodeEvidence(row.getString(4))),id);
    }

    private JsonNode decodeEvidence(String value) {
        try { return mapper.readTree(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Cannot decode sale terms evidence",ex); }
    }

    public View save(UUID id, Write input, UUID actor) { throw retired(); }

    public View review(UUID id, String action, Review input, UUID actor) { throw retired(); }

    private static BusinessException retired() {
        return new BusinessException(HttpStatus.GONE, "SALE_TERMS_SETUP_RETIRED",
                "Thuế và phí cảng được lấy từ danh mục dùng chung và chốt cùng hồ sơ chuyến.");
    }

    public String approvedFingerprint(UUID id) {
        return approvedFingerprint(current(id));
    }

    public View approvedForBooking(UUID id) {
        View row = current(id);
        if (approvedFingerprint(row) == null) throw conflict("COMMERCIAL_CATALOG_SNAPSHOT_REQUIRED");
        if (row.catalog()!=null) {
            LocalDate now=LocalDate.now(DepartureChargeResolver.VIETNAM);
            if (!taxEffective(row.catalog().tax(),now) || row.catalog().internalFeeTax()!=null
                    && !taxEffective(row.catalog().internalFeeTax(),now)) {
                throw conflict("CLOSED_TAX_POLICY_NOT_EFFECTIVE");
            }
        }
        validate(row.terms().tax(), true);
        validate(row.terms().portFee(), false);
        return row;
    }

    private static boolean taxEffective(PassengerChargeCatalogService.Tax tax, LocalDate date) {
        var policy=tax.data();
        return !date.isBefore(policy.effectiveFrom()) && (policy.effectiveTo()==null || date.isBefore(policy.effectiveTo()));
    }

    private String approvedFingerprint(View row) {
        if (row.catalog()!=null) {
            if (!"APPROVED".equals(row.status()) || row.reviewedBy()==null || row.reviewedAt()==null
                    || !row.catalog().ready() || row.catalog().tax()==null || row.terms()==null
                    || !Objects.equals(row.terms(),terms(row.catalog()))
                    || !Objects.equals(row.submittedHash(),CruiseMainflowService.hash(encode(row.catalog())))) return null;
            return row.revision()+":"+row.submittedHash();
        }
        if (!"APPROVED".equals(row.status()) || row.submittedBy()==null || row.submittedAt()==null
                || row.reviewedBy()==null || row.reviewedAt()==null || row.submittedBy().equals(row.reviewedBy())
                || row.terms()==null || row.terms().tax()==null || row.terms().portFee()==null
                || !Objects.equals(row.submittedHash(),hash(row.terms()))) return null;
        return row.revision()+":"+row.submittedHash();
    }

    private View record(UUID id, UUID actor, String action, String reason) {
        View view = current(id);
        var event = new AuditLog();
        event.setActorUserId(actor);
        event.setEntityType("DepartureSaleTerms");
        event.setEntityId(id);
        event.setAction(action);
        event.setResult("SUCCESS");
        event.setDetail(encode(Map.of("snapshot",view,"reason",Objects.toString(reason,""))));
        audit.save(event);
        return view;
    }

    private void validate(Charge charge, boolean tax) {
        if (charge == null) throw conflict(tax ? "INVALID_TAX_APPLICABILITY" : "INVALID_PORT_FEE_APPLICABILITY");
        boolean valid = charge.applicability()==Applicability.APPLICABLE
                ? charge.value()!=null && charge.evidence()!=null && !charge.evidence().isBlank() && charge.value().signum()>=0 && (!tax || charge.value().compareTo(BigDecimal.ONE)<=0)
                : charge.applicability()==Applicability.NOT_APPLICABLE && charge.value()==null
                    && charge.reason()!=null && !charge.reason().isBlank();
        if (!valid) throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                tax?"INVALID_TAX_APPLICABILITY":"INVALID_PORT_FEE_APPLICABILITY",
                "Configure the applicable value or explicitly document why the charge does not apply");
    }

    private String hash(Terms terms) { return CruiseMainflowService.hash(encode(terms)); }

    private String encode(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Cannot encode sale terms",ex); }
    }

    private DepartureChargeResolver.Resolution decodeCatalog(String value) {
        if (value==null) return null;
        try { return mapper.readValue(value,DepartureChargeResolver.Resolution.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Cannot decode catalog snapshot",ex); }
    }

    private Terms decode(String value) {
        try { return mapper.readValue(value,Terms.class); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Cannot decode sale terms",ex); }
    }

    private BusinessException conflict(String code) {
        return new BusinessException(HttpStatus.CONFLICT,code,code);
    }
}
