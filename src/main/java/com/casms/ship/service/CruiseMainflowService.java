package com.casms.ship.service;

import com.casms.ship.enums.CabinType;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.cruisepackage.service.CruisePackageCabinMappingService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.PortWindowContract;
import com.casms.ship.dto.response.ShipAssignmentSafetyResponse;
import com.casms.ship.enums.ReadinessStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.stream.Collectors;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Authoritative whole-plan review and FN-042 evidence, independent from template/pricing/lifecycle.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CruiseMainflowService {
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private RegulationDocumentService regulationDocumentService;
    private final ObjectMapper mapper;
    private final PortWindowEvaluator portWindowEvaluator;
    private final ObjectProvider<CruiseService> cruiseServices;
    private final ItineraryProgramPolicy programPolicy;

    @Autowired
    private ObjectProvider<CruisePricingPolicyService>
            pricingServices;

    @Autowired
    private ObjectProvider<CruisePreparationService>
            preparationServices;

    @Autowired
    private ObjectProvider<CruisePlanPackageSelectionService> packageSelections;

    @Autowired
    private ObjectProvider<DepartureSaleTermsService> saleTermsServices;

    @Autowired
    private ObjectProvider<com.casms.cruisepackage.service.CruisePackageService> cruisePackageServices;

    @Autowired
    private ObjectProvider<CruisePackageCabinMappingService> cabinMappings;

    @Autowired
    private ObjectProvider<CruiseShipAssignmentPolicy> shipAssignmentPolicies;

    @Autowired
    private ObjectProvider<com.casms.staffing.StaffingWorkflowService> staffingWorkflowServices;

    private CruiseShipAssignmentPolicy shipAssignmentPolicy() {
        CruiseShipAssignmentPolicy provided =
                shipAssignmentPolicies == null ? null : shipAssignmentPolicies.getIfAvailable();
        return provided != null ? provided : new CruiseShipAssignmentPolicy(jdbc);
    }

    public boolean usesUnifiedPackages(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "Cruise" c LEFT JOIN "CruisePlanReview" r USING(cruise_id)
                WHERE c.cruise_id=? AND (
                    (r.snapshot IS NOT NULL AND jsonb_exists(r.snapshot,'packageEvidence'))
                    OR EXISTS(SELECT 1 FROM "DepartureFarePackage" f WHERE f.cruise_id=c.cruise_id)
                    OR EXISTS(SELECT 1 FROM "CruisePlanPackageSelectionItem" s WHERE s.cruise_id=c.cruise_id)
                    OR c.status='DRAFT'
                    OR NOT EXISTS(SELECT 1 FROM "CruisePricingPolicy" p WHERE p.cruise_id=c.cruise_id AND p.status='APPROVED')
                ))
                """, Boolean.class, id));
    }

    public boolean usesAssignedPlanRecipients(UUID cruiseId) {
        var staffing = staffingWorkflowServices == null ? null : staffingWorkflowServices.getIfAvailable();
        return staffing != null && staffing.usesAssignedPlanRecipients(cruiseId);
    }

    public record Action(
            Long expectedRevision,
            String reason,
            String fingerprint,
            String preparationEvidence,
            Map<String, Long> preparationRevisions,
            Boolean recallPackages,
            Boolean recallSaleTerms,
            String saleScope) {
        public Action(Long expectedRevision, String reason, String fingerprint, String preparationEvidence,
                Map<String, Long> preparationRevisions, Boolean recallPackages, Boolean recallSaleTerms) {
            this(expectedRevision, reason, fingerprint, preparationEvidence, preparationRevisions,
                    recallPackages, recallSaleTerms, null);
        }
        public Action(Long expectedRevision, String reason, String fingerprint) {
            this(expectedRevision, reason, fingerprint, null, null, null, null);
        }

        public Action(
                Long expectedRevision,
                String reason,
                String fingerprint,
                String preparationEvidence,
                Map<String, Long> preparationRevisions) {
            this(expectedRevision, reason, fingerprint, preparationEvidence, preparationRevisions, null, null);
        }
    }

    public record Windows(
            Long expectedRevision,
            Instant bookingOpensAt,
            Instant bookingClosesAt,
            Instant guidanceOpensAt,
            Instant guidanceClosesAt) {}

    @JsonInclude(
            JsonInclude.Include.ALWAYS)
    public record AssignmentAction(boolean allowed, String reason) {}

    @JsonInclude(
            JsonInclude.Include.ALWAYS)
    public record AssignmentContext(
            UUID cruiseId,
            long cruiseRevision,
            boolean hasBookings,
            boolean editablePlan,
            UUID shipId,
            String shipName,
            String shipCode,
            String assignmentStatus,
            Map<String, AssignmentAction> allowedActions,
            boolean requiresImpactWorkflow,
            List<String> impactBlockers,
            ShipAssignmentSafetyResponse changeSafety,
            ShipAssignmentSafetyResponse unassignSafety) {}

    /** Minimal safety fact for CRM ship assignment; never exposes the passenger manifest. */
    public AssignmentContext assignmentContext(UUID id) {
        Map<String, Object> c = cruise(id, false);
        boolean editablePlan =
                Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(status(row(id)));
        boolean editable = "DRAFT".equals(c.get("status")) && editablePlan;
        boolean hasBookings =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"Booking\" WHERE cruise_id=?)",
                                Boolean.class,
                                id));
        UUID shipId = (UUID) c.get("ship_id");
        Map<String, Object> ship =
                shipId == null
                        ? Map.of()
                        : jdbc.queryForMap(
                                "SELECT ship_name,ship_code FROM \"Ship\" WHERE ship_id=?", shipId);
        CruiseShipAssignmentPolicy policy = shipAssignmentPolicy();
        var assignSafety = policy.assess(id, null, "ASSIGN");
        var changeSafety = policy.assess(id, null, "CHANGE");
        var unassignSafety = policy.assess(id, null, "UNASSIGN");
        var blockers = changeSafety.blockers();
        boolean impact = "PUBLISHED".equals(c.get("status")) || policy.requiresImpact(id);
        String baseReason =
                !editablePlan
                        ? "Kế hoạch đang bị khóa; cần thu hồi hoặc yêu cầu sửa đổi trước."
                        : !Set.of("DRAFT", "PUBLISHED").contains(c.get("status"))
                                ? "Trạng thái chuyến không cho phép thay đổi phân công."
                                : null;
        String assignReason =
                !policy.canMutate("ASSIGN")
                        ? CruiseShipAssignmentPolicy.unauthorizedMessageFor("ASSIGN")
                        : baseReason;
        String changeReason =
                !policy.canMutate("CHANGE")
                        ? CruiseShipAssignmentPolicy.unauthorizedMessageFor("CHANGE")
                        : baseReason;
        String unassignReason =
                !policy.canMutate("UNASSIGN")
                        ? CruiseShipAssignmentPolicy.unauthorizedMessageFor("UNASSIGN")
                        : baseReason;
        String downstream = blockers.isEmpty() ? null : String.join(" ", blockers);
        Map<String, AssignmentAction> actions =
                Map.of(
                        "assign",
                        new AssignmentAction(
                                assignReason == null && shipId == null && assignSafety.canProceed(),
                                assignReason != null
                                        ? assignReason
                                        : shipId != null
                                                ? "Chuyến đã có tàu."
                                                : String.join(" ", assignSafety.blockers())),
                        "change",
                        new AssignmentAction(
                                changeReason == null && shipId != null && changeSafety.canProceed(),
                                changeReason != null
                                        ? changeReason
                                        : shipId == null ? "Chuyến chưa có tàu để đổi." : downstream),
                        "unassign",
                        new AssignmentAction(
                                unassignReason == null && shipId != null && unassignSafety.canProceed(),
                                unassignReason != null
                                        ? unassignReason
                                        : shipId == null
                                                ? "Chuyến chưa có tàu để gỡ."
                                                : String.join(" ", unassignSafety.blockers())));
        return new AssignmentContext(
                id,
                ((Number) c.get("revision")).longValue(),
                hasBookings,
                editable,
                shipId,
                (String) ship.get("ship_name"),
                (String) ship.get("ship_code"),
                shipId == null ? "UNASSIGNED" : "ASSIGNED",
                actions,
                impact,
                blockers,
                changeSafety,
                unassignSafety);
    }

    public record DecisionEvent(
            UUID eventId,
            long revision,
            String action,
            UUID actorId,
            String reason,
            Instant occurredAt) {}

    public record StaffingApprovalSummary(
            UUID requestId,
            String status,
            Long revision,
            String workflowVersion) {}

    public record View(
            UUID cruiseId,
            long revision,
            String planStatus,
            Long submittedRevision,
            String cruiseCode,
            String submittedByName,
            UUID submittedBy,
            Instant submittedAt,
            UUID reviewedBy,
            Instant reviewedAt,
            String reason,
            JsonNode submittedSnapshot,
            String fingerprint,
            String readyStatus,
            UUID readyBy,
            Instant readyAt,
            List<String> planBlockers,
            List<String> readyBlockers,
            List<String> allowedActions,
            Windows windows,
            List<ProgramIssue> programIssues,
            List<PortWindowContract.Check> portWindowChecks,
            boolean cruisePackagePricing,
            boolean unifiedPackageReview,
            boolean readyNeedsRefresh,
            String cruiseName,
            UUID shipId,
            String shipName,
            Instant departureDatetime,
            List<DecisionEvent> recentEvents,
            StaffingApprovalSummary staffingApproval) {
        public View(
                UUID cruiseId,
                long revision,
                String planStatus,
                Long submittedRevision,
                String cruiseCode,
                String submittedByName,
                UUID submittedBy,
                Instant submittedAt,
                UUID reviewedBy,
                Instant reviewedAt,
                String reason,
                JsonNode submittedSnapshot,
                String fingerprint,
                String readyStatus,
                UUID readyBy,
                Instant readyAt,
                List<String> planBlockers,
                List<String> readyBlockers,
                List<String> allowedActions,
                Windows windows,
                List<ProgramIssue> programIssues,
                List<PortWindowContract.Check> portWindowChecks,
                boolean cruisePackagePricing,
                boolean unifiedPackageReview,
                boolean readyNeedsRefresh,
                String cruiseName,
                UUID shipId,
                String shipName,
                Instant departureDatetime,
                List<DecisionEvent> recentEvents) {
            this(
                    cruiseId,
                    revision,
                    planStatus,
                    submittedRevision,
                    cruiseCode,
                    submittedByName,
                    submittedBy,
                    submittedAt,
                    reviewedBy,
                    reviewedAt,
                    reason,
                    submittedSnapshot,
                    fingerprint,
                    readyStatus,
                    readyBy,
                    readyAt,
                    planBlockers,
                    readyBlockers,
                    allowedActions,
                    windows,
                    programIssues,
                    portWindowChecks,
                    cruisePackagePricing,
                    unifiedPackageReview,
                    readyNeedsRefresh,
                    cruiseName,
                    shipId,
                    shipName,
                    departureDatetime,
                    recentEvents,
                    null);
        }
    }

    public record ProgramIssue(
            String code,
            String kind,
            UUID itemId,
            String name,
            Instant startsAt,
            Instant endsAt,
            Instant earliestStart,
            Instant latestEnd,
            String timeZoneId) {}

    private Map<String, Object> cruise(UUID id, boolean lock) {
        List<Map<String, Object>> found =
                jdbc.queryForList(
                        "SELECT * FROM \"Cruise\" WHERE cruise_id=?" + (lock ? " FOR UPDATE" : ""),
                        id);
        if (found.isEmpty()) throw new ResourceNotFoundException("Cruise", id);
        return found.getFirst();
    }

    private Map<String, Object> row(UUID id) {
        List<Map<String, Object>> found =
                jdbc.queryForList("SELECT * FROM \"CruisePlanReview\" WHERE cruise_id=?", id);
        return found.isEmpty() ? Map.of() : found.getFirst();
    }

    private long revision(Map<String, Object> r) {
        return r.isEmpty() ? 0 : ((Number) r.get("revision")).longValue();
    }

    private String status(Map<String, Object> r) {
        return (String) r.getOrDefault("status", "DRAFT");
    }

    private Instant time(Object t) {
        return t instanceof Timestamp x
                ? x.toInstant()
                : t instanceof OffsetDateTime x ? x.toInstant() : null;
    }

    public static Windows defaultWindowsForDeparture(long revision, Instant departure, Instant referenceTime) {
        if (departure == null) {
            return new Windows(revision, null, null, null, null);
        }
        Instant ref = (referenceTime != null ? referenceTime : Instant.now())
                .truncatedTo(ChronoUnit.MINUTES);
        Duration lead = Duration.between(ref, departure);
        Instant bookingClosesAt;
        if (lead.compareTo(Duration.ofDays(8)) >= 0) {
            bookingClosesAt = departure.minus(Duration.ofDays(7)).truncatedTo(ChronoUnit.MINUTES);
        } else if (lead.compareTo(Duration.ofHours(24)) >= 0) {
            bookingClosesAt = departure.minus(Duration.ofHours(12)).truncatedTo(ChronoUnit.MINUTES);
        } else {
            bookingClosesAt = departure.minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MINUTES);
        }
        Instant thirtyDaysBefore = departure.minus(Duration.ofDays(30)).truncatedTo(ChronoUnit.MINUTES);
        Instant bookingOpensAt = ref.isAfter(thirtyDaysBefore) ? ref : thirtyDaysBefore;
        if (!bookingOpensAt.isBefore(bookingClosesAt)) {
            bookingOpensAt = bookingClosesAt.minus(Duration.ofHours(1));
        }
        Instant guidanceOpensAt = bookingClosesAt;
        Instant guidanceClosesAt = departure.truncatedTo(ChronoUnit.MINUTES);
        return new Windows(revision, bookingOpensAt, bookingClosesAt, guidanceOpensAt, guidanceClosesAt);
    }

    private Windows resolveWindows(Map<String, Object> c) {
        long rev = ((Number) c.get("revision")).longValue();
        Instant bOpen = time(c.get("booking_opens_at"));
        Instant bClose = time(c.get("booking_closes_at"));
        Instant gOpen = time(c.get("guidance_opens_at"));
        Instant gClose = time(c.get("guidance_closes_at"));
        if (bOpen != null && bClose != null && gOpen != null && gClose != null) {
            return new Windows(rev, bOpen, bClose, gOpen, gClose);
        }
        Windows defaults = defaultWindowsForDeparture(rev, time(c.get("departure_datetime")), time(c.get("created_at")));
        return new Windows(
                rev,
                bOpen != null ? bOpen : defaults.bookingOpensAt(),
                bClose != null ? bClose : defaults.bookingClosesAt(),
                gOpen != null ? gOpen : defaults.guidanceOpensAt(),
                gClose != null ? gClose : defaults.guidanceClosesAt());
    }

    private JsonNode json(Object value) {
        try {
            return value == null ? null : mapper.readTree(value.toString());
        } catch (Exception ex) {
            throw new IllegalStateException("Persisted mainflow evidence is invalid", ex);
        }
    }

    private String aggregate(String sql, UUID id) {
        return jdbc.queryForObject(
                "SELECT COALESCE(jsonb_agg(v ORDER BY v::text),'[]'::jsonb)::text FROM ("
                        + sql
                        + ") q(v)",
                String.class,
                id);
    }

    /** Only CRM-owned inputs: staff, preparations and attendance do not gate plan submission. */
    public String planSnapshot(UUID id) {
        return planSnapshot(id, cabinOnlyDossier(row(id)), false);
    }

    /**
     * Full canonical snapshot for controlled archival/historical reconstruction.
     * Ensures V3 program/menu/workforce sections are always included even when updating
     * an existing APPROVED review header.
     */
    public String planSnapshotForArchival(UUID id) {
        return planSnapshot(id, cabinOnlyDossier(row(id)), true);
    }

    public String snapshotFingerprint(String snapshot) {
        return hash(snapshot);
    }

    private String planSnapshot(UUID id, boolean cabinOnly) {
        return planSnapshot(id, cabinOnly, false);
    }

    private String planSnapshot(UUID id, boolean cabinOnly, boolean includeAllV3Keys) {
        Map<String, Object> out = new TreeMap<>();
        var review = row(id);
        var submitted = json(review.get("snapshot"));
        if (cabinOnly) out.put("plannedSaleScope", "CABIN_ONLY");
        String c =
                jdbc.queryForObject(
                        "SELECT"
                            + " (to_jsonb(c)-ARRAY['status','revision','created_at','updated_at','opened_for_sale_at','opened_for_sale_by','sale_event_identity','sale_scope','stopped_at','stopped_by','stop_reason','stop_evidence','stop_scope','stop_event_identity','actual_departure_datetime','actual_return_datetime','departure_actor_id','completion_actor_id','closure_notes','preparation_coordinator_id','private_regulation_content','private_regulation_revision'])::text"
                            + " FROM \"Cruise\" c WHERE cruise_id=?",
                        String.class,
                        id);
        var cruiseContent = json(c);
        if (cruiseContent instanceof ObjectNode object
                && object.hasNonNull("operating_budget_vnd"))
            object.put("operating_budget_vnd", object.get("operating_budget_vnd").decimalValue().toPlainString());
        if (!includeAllV3Keys && Set.of("SUBMITTED", "APPROVED").contains(status(review)) && submitted != null) {
            cruiseContent = preserveLegacyBudgetSnapshotShape(cruiseContent, submitted.get("cruise"));
        }
        var roomPrices = roomPriceProposals(id);
        if (!roomPrices.isEmpty()) out.put("roomPriceProposals", roomPrices);
        if (usesV3Staffing(id)) out.put("roomRatesV3", currentV3RoomRates(id));
        if (usesV3Staffing(id)) {
            if (includeAllV3Keys
                    || !Set.of("SUBMITTED", "APPROVED").contains(status(review))
                    || submitted != null && submitted.has("programSalePricesV3")) {
                out.put("programSalePricesV3", programPolicy.v3ProgramSalePrices(id));
            }
            var menuPrices = currentV3MenuPrices(id);
            if (includeAllV3Keys || !menuPrices.isEmpty() || (submitted != null && submitted.has("menuPricesV3"))) {
                out.put("menuPricesV3", menuPrices);
            }
            var wfTeams = currentV3WorkforceTeams(id);
            if (includeAllV3Keys || !wfTeams.isEmpty() || (submitted != null && submitted.has("workforceTeamsV3"))) {
                out.put("workforceTeamsV3", wfTeams);
            }
            var wfReq = CruiseSupplierWorkforceService.resolveEffectiveRequirementForCruise(jdbc, id);
            if (includeAllV3Keys || wfReq != null || (submitted != null && submitted.has("workforceRequirementV3"))) {
                com.fasterxml.jackson.databind.JsonNode requirementNode = mapper.valueToTree(wfReq);
                if (Set.of("SUBMITTED", "APPROVED").contains(status(review)) && submitted != null) {
                    requirementNode = preserveRequirementSnapshotShape(requirementNode, submitted.get("workforceRequirementV3"));
                }
                out.put("workforceRequirementV3", requirementNode);
            }
            if (preparationService != null
                    && (!Set.of("SUBMITTED", "APPROVED").contains(status(review))
                            || (submitted != null && submitted.has("economicsSnapshotV3")))) {
                var econSnap = preparationService.economicsSnapshotForPlan(id);
                if (econSnap != null) {
                    out.put("economicsSnapshotV3", econSnap);
                }
            }
        }
        var privateRegulation = jdbc.queryForList("""
                SELECT private_regulation_revision,private_regulation_content FROM "Cruise"
                WHERE cruise_id=? AND private_regulation_revision>0
                """, id);
        if (!privateRegulation.isEmpty()) out.put("privateRegulation", privateRegulation.getFirst());
        var documentVersions = jdbc.queryForList("""
                SELECT document_version_id FROM "CruiseRegulationDocument"
                WHERE cruise_id=? ORDER BY display_order
                """, UUID.class, id);
        if (documentVersions.isEmpty() && regulationDocumentService != null) {
            var regView = regulationDocumentService.cruiseDocuments(id);
            documentVersions = regView.documents().stream().map(RegulationDocumentService.Document::id).toList();
        }
        if (!documentVersions.isEmpty()) {
            out.put("regulationDocumentVersions", documentVersions);
            out.put("regulationDocumentsSnapshot", jdbc.queryForList("""
                    SELECT v.document_version_id AS "documentVersionId",
                           v.document_code AS "documentCode",
                           v.version,
                           v.title_vi AS "titleVi",
                           v.title_en AS "titleEn",
                           v.scope,
                           v.effective_from AS "effectiveFrom",
                           v.effective_to AS "effectiveTo",
                           v.content_vi AS "contentVi",
                           v.content_en AS "contentEn",
                           v.content_format AS "contentFormat"
                    FROM "RegulationDocumentVersion" v
                    WHERE v.document_version_id = ANY(?::uuid[])
                    ORDER BY v.scope <> 'ALL', v.document_code, v.version
                    """, (Object) documentVersions.toArray(UUID[]::new)));
        }
        out.put("cruise", cruiseContent);
        out.put("regulations", json(aggregate("""
                SELECT to_jsonb(r)-'updated_at' FROM "OperationalRegulation" r CROSS JOIN "Cruise" c
                WHERE c.cruise_id=? AND (r.scope='GLOBAL'
                    OR EXISTS(SELECT 1 FROM "CruiseRegulation" a WHERE a.regulation_id=r.regulation_id AND a.cruise_id=c.cruise_id)
                    OR EXISTS(SELECT 1 FROM "ShipRegulation" a WHERE a.regulation_id=r.regulation_id AND a.ship_id=c.ship_id))
                """, id)));

        out.put(
                "itinerary",
                json(
                        aggregate(
                                "SELECT"
                                    + " to_jsonb(i)-ARRAY['status','approval_inherited','approved_at','approved_by_user_id','content_modified_after_materialization','created_at','updated_at']-(CASE"
                                    + " WHEN i.departure_port_facts IS NULL AND i.return_port_facts"
                                    + " IS NULL THEN"
                                    + " ARRAY['departure_port_facts','return_port_facts'] ELSE"
                                    + " ARRAY[]::text[] END) FROM \"Itinerary\" i WHERE"
                                    + " cruise_id=?",
                                id)));
        out.put(
                "days",
                json(
                        aggregate(
                                "SELECT to_jsonb(d) FROM \"ItineraryDay\" d JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE i.cruise_id=?",
                                id)));
        out.put(
                "stops",
                json(
                        aggregate(
                                "SELECT"
                                    + " to_jsonb(s)-ARRAY['actual_arrival','actual_departure','updated_at']-(CASE"
                                    + " WHEN s.port_facts IS NULL AND s.source_stop_id IS NULL AND"
                                    + " s.port_window_evidence IS NULL THEN"
                                    + " ARRAY['port_facts','source_stop_id','port_window_evidence']"
                                    + " ELSE ARRAY[]::text[] END) FROM \"CruiseStop\" s JOIN"
                                    + " \"Itinerary\" i USING(itinerary_id) WHERE i.cruise_id=?",
                                id)));
        String visits =
                aggregate(
                        "SELECT to_jsonb(v) FROM \"CruiseDestinationVisit\" v JOIN \"CruiseStop\" s"
                            + " USING(cruise_stop_id) JOIN \"Itinerary\" i USING(itinerary_id)"
                            + " WHERE i.cruise_id=?",
                        id);
        if (!"[]".equals(visits)) out.put("destinationVisits", json(visits));
        out.put(
                "activities",
                json(
                        aggregate(
                                "SELECT to_jsonb(a)-ARRAY['updated_at','status'] FROM"
                                    + " \"OnboardActivity\" a WHERE cruise_id=?",
                                id)));
        out.put(
                "excursions",
                json(
                        aggregate(
                                "SELECT to_jsonb(e)-ARRAY['updated_at','status'] FROM"
                                    + " \"ShoreExcursion\" e JOIN \"CruiseStop\" s"
                                    + " USING(cruise_stop_id) JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE i.cruise_id=?",
                                id)));
        out.put(
                "policy",
                json(
                        aggregate(
                                "SELECT"
                                    + " to_jsonb(p)-ARRAY['status','approved_at','approved_by','created_at','updated_at','revision','submitted_by','submitted_at','reviewed_by','reviewed_at','decision_reason','submitted_snapshot','snapshot_hash']"
                                    + " FROM \"CruisePricingPolicy\" p WHERE cruise_id=? AND"
                                    + " policy_number=(SELECT max(policy_number) FROM"
                                    + " \"CruisePricingPolicy\" WHERE cruise_id=p.cruise_id)",
                                id)));
        out.put(
                "packages",
                json(
                        aggregate(
                                "SELECT"
                                    + " jsonb_build_object('assignment',to_jsonb(c)-'is_active','package',to_jsonb(p))"
                                    + " FROM \"CruiseTourPackage\" c JOIN \"TourPackage\" p"
                                    + " USING(tour_package_id) WHERE cruise_id=?",
                                id)));
        for (String table :
                List.of("TourPackageService", "TourPackageActivity", "TourPackageExcursion"))
            out.put(
                    table,
                    json(
                            aggregate(
                                    "SELECT to_jsonb(t) FROM \""
                                            + table
                                            + "\" t JOIN \"CruiseTourPackage\" c"
                                            + " USING(tour_package_id) WHERE c.cruise_id=?",
                                    id)));
        out.put(
                "servingWindows",
                json(
                        aggregate(
                                "SELECT to_jsonb(s)-ARRAY['created_at','updated_at'] FROM"
                                    + " \"ServiceSchedule\" s WHERE cruise_id=?",
                                id)));
        out.put(
                "services",
                json(
                        aggregate(
                                "SELECT to_jsonb(s)-ARRAY['created_at','updated_at'] FROM"
                                    + " \"Service\" s WHERE EXISTS(SELECT 1 FROM"
                                    + " \"ServiceSchedule\" w WHERE w.service_id=s.service_id AND"
                                    + " w.cruise_id=?)",
                                id)));
        out.put(
                "ports",
                json(
                        aggregate(
                                "SELECT to_jsonb(p)-ARRAY['created_at','updated_at'] FROM \"Port\""
                                    + " p WHERE EXISTS(SELECT 1 FROM \"CruiseStop\" s JOIN"
                                    + " \"Itinerary\" i USING(itinerary_id) WHERE"
                                    + " s.port_id=p.port_id AND i.cruise_id=?)",
                                id)));
        out.put(
                "suppliers",
                json(
                        aggregate(
                                "SELECT to_jsonb(p)-ARRAY['created_at','updated_at'] FROM"
                                    + " \"Supplier\" p WHERE p.supplier_id IN (SELECT e.supplier_id"
                                    + " FROM \"ShoreExcursion\" e JOIN \"CruiseStop\" s"
                                    + " USING(cruise_stop_id) JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE i.cruise_id=?)",
                                id)));
        if (usesUnifiedPackages(id)) {
            for (String legacy : List.of("policy", "packages", "TourPackageService", "TourPackageActivity", "TourPackageExcursion"))
                out.remove(legacy);
            out.put("packageEvidence", json(aggregate("""
                    SELECT jsonb_build_object(
                        'offer',(to_jsonb(f)-ARRAY['status','revision','published_at','published_by','sale_enabled','sale_requested',
                            'max_sale_quantity','max_cabins']) || CASE WHEN f.max_sale_quantity IS NULL THEN '{}'::jsonb
                            ELSE jsonb_build_object('max_sale_quantity',f.max_sale_quantity,'max_cabins',f.max_cabins) END,
                        'price',to_jsonb(p)-ARRAY['status','revision','reviewed_at','reviewed_by','review_reason'],
                        'template',to_jsonb(t)-ARRAY['status','revision','superseded_at'],
                        'benefits',COALESCE((SELECT jsonb_agg(to_jsonb(b) ORDER BY b.benefit_id)
                            FROM "FarePackageBenefit" b WHERE b.template_version_id=t.template_version_id),'[]'::jsonb),
                        'bindings',COALESCE((SELECT jsonb_agg(to_jsonb(b) ORDER BY to_jsonb(b)::text)
                            FROM "DepartureFarePackageBenefit" b WHERE b.offer_id=f.offer_id),'[]'::jsonb))
                    FROM "CruisePlanPackageSelectionItem" x
                    JOIN "DepartureFarePackage" f ON f.offer_id=x.offer_id AND f.cruise_id=x.cruise_id
                    JOIN "DepartureFarePackagePrice" p ON p.price_revision_id=x.price_revision_id
                    JOIN "FarePackageTemplateVersion" t ON t.template_version_id=x.template_version_id
                    WHERE x.cruise_id=?
                    """, id)));
            var terms = saleTermsServices.getObject().read(id);
            out.put("saleTerms", terms.terms());
            if (terms.catalog()!=null) {
                out.put("saleTermsCatalog",terms.catalog());
            } else {
                out.put("saleTermsMakerIds", json(jdbc.queryForObject("""
                        SELECT COALESCE((SELECT to_jsonb(maker_ids) FROM "DepartureSaleTerms"
                            WHERE cruise_id=?),'[]'::jsonb)::text
                        """, String.class, id)));
            }
            UUID shipId = (UUID) cruise(id, false).get("ship_id");
            out.put("cabinMappingEvidence", shipId == null ? "NONE" : cabinMappings.getObject().evidence(shipId));
        }
        try {
            return mapper.writeValueAsString(out);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public void recordOperationalEvent(UUID id, String action, UUID actor) {
        Map<String, Object> evidence = new TreeMap<>();
        evidence.put("plan", json(planSnapshot(id)));
        evidence.put("regulations", json(aggregate("SELECT to_jsonb(r) FROM \"OperationalRegulation\" r JOIN \"CruiseRegulation\" a USING(regulation_id) WHERE a.cruise_id=?", id)));
        for (String table : List.of("CruisePreparationSection", "CruiseStaff", "GuidanceSession"))
            evidence.put(
                    table,
                    json(
                            aggregate(
                                    "SELECT to_jsonb(t) FROM \"" + table + "\" t WHERE cruise_id=?",
                                    id)));
        try {
            event(id, action, actor, null, mapper.writeValueAsString(evidence));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static String hash(String input) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String readinessFingerprint(UUID id) {
        return readinessFingerprint(id, "[]");
    }

    private String readinessFingerprint(UUID id, String staffingEvidence) {
        StringBuilder evidence = new StringBuilder(planSnapshot(id, cabinOnlyDossier(row(id))));
        evidence.append(staffingEvidence);
        for (String table : List.of("CruiseRegulation"))
            evidence.append(
                    aggregate(
                            "SELECT to_jsonb(t)-ARRAY['updated_at'] FROM \""
                                    + table
                                    + "\" t WHERE cruise_id=?",
                            id));
        evidence.append(
                aggregate(
                        "SELECT to_jsonb(s) FROM \"Ship\" s JOIN \"Cruise\" c USING(ship_id) WHERE"
                            + " c.cruise_id=?",
                        id));
        for (String table : List.of("Cabin", "Deck", "ShipRegulation"))
            evidence.append(
                    aggregate(
                            "SELECT to_jsonb(t)-ARRAY['updated_at'] FROM \""
                                    + table
                                    + "\" t JOIN \"Cruise\" c USING(ship_id) WHERE c.cruise_id=?",
                            id));
        evidence.append(
                aggregate(
                        "SELECT to_jsonb(r)-ARRAY['updated_at'] FROM \"OperationalRegulation\" r"
                            + " CROSS JOIN \"Cruise\" c WHERE c.cruise_id=? AND (EXISTS(SELECT 1"
                            + " FROM \"CruiseRegulation\" a WHERE a.regulation_id=r.regulation_id"
                            + " AND a.cruise_id=c.cruise_id) OR EXISTS(SELECT 1 FROM"
                            + " \"ShipRegulation\" s WHERE s.regulation_id=r.regulation_id AND"
                            + " s.ship_id=c.ship_id))",
                        id));
        return hash(evidence.toString());
    }

    private boolean usesV3Staffing(UUID cruiseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3'
                    AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId));
    }

    private List<Map<String, Object>> currentV3RoomRates(UUID cruiseId) {
        return jdbc.queryForList("""
                WITH calc AS (
                    SELECT types.cabin_type::text AS cabin_type,
                        CASE
                            WHEN i.start_date IS NOT NULL AND i.end_date IS NOT NULL AND i.end_date > i.start_date
                                THEN (i.end_date - i.start_date)::int
                            WHEN c.departure_datetime IS NOT NULL AND c.return_datetime IS NOT NULL
                                 AND (c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                     > (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                THEN ((c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                      - (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::int
                            ELSE NULL
                        END AS nights,
                        r.amount_vnd AS nightly_reference_vnd,
                        p.revision AS proposal_revision, p.reason, p.proposed_vnd,
                        p.ship_id AS prop_ship_id, c.ship_id AS cur_ship_id,
                        p.nights AS prop_nights, p.nightly_reference_vnd AS prop_ref_vnd
                    FROM "Cruise" c
                    JOIN LATERAL (SELECT DISTINCT b.cabin_type::text AS cabin_type FROM "Cabin" b WHERE b.ship_id=c.ship_id) types ON true
                    LEFT JOIN "Itinerary" i ON i.cruise_id=c.cruise_id
                    LEFT JOIN "CabinNightlyBaseRate" r ON r.cabin_type::text=types.cabin_type
                    LEFT JOIN "CruiseRoomPriceProposal" p ON p.cruise_id=c.cruise_id AND p.cabin_type::text=types.cabin_type
                    WHERE c.cruise_id=?
                ), basis AS (
                    SELECT cabin_type, nights, nightly_reference_vnd, proposal_revision, reason, proposed_vnd,
                        proposal_revision IS NOT NULL AND (prop_ship_id IS DISTINCT FROM cur_ship_id
                            OR prop_nights IS DISTINCT FROM nights
                            OR prop_ref_vnd IS DISTINCT FROM nightly_reference_vnd) AS stale
                    FROM calc
                )
                SELECT cabin_type,nights,nightly_reference_vnd,proposal_revision,reason,stale,
                    CASE WHEN nights IS NOT NULL AND nights>0 AND nightly_reference_vnd IS NOT NULL AND nightly_reference_vnd>0 AND NOT stale
                        THEN COALESCE(proposed_vnd,nightly_reference_vnd*nights) END AS room_amount_vnd,
                    CASE WHEN proposal_revision IS NULL THEN 'REFERENCE' ELSE 'PROPOSAL' END AS rate_source
                FROM basis ORDER BY cabin_type
                """, cruiseId);
    }

    public record ApprovedRoomRate(BigDecimal roomAmountVnd, long approvedRevision) {}

    /** The approved departure snapshot owns this read. Never reprice from the live catalogue here. */
    public Map<CabinType, ApprovedRoomRate> approvedRoomRates(UUID cruiseId) {
        return jdbc.query("""
                SELECT rate->>'cabin_type' AS cabin_type, r.submitted_revision,
                       CASE WHEN jsonb_typeof(rate->'room_amount_vnd') = 'number'
                            THEN (rate->>'room_amount_vnd')::numeric END AS amount_vnd,
                       rate->'stale' = 'false'::jsonb AS current_when_submitted
                FROM "CruisePlanReview" r JOIN "Cruise" c USING (cruise_id)
                CROSS JOIN LATERAL jsonb_array_elements(
                    CASE WHEN jsonb_typeof(r.snapshot->'roomRatesV3') = 'array'
                         THEN r.snapshot->'roomRatesV3' ELSE '[]'::jsonb END) AS rates(rate)
                WHERE r.cruise_id = ? AND r.status = 'APPROVED'
                  AND r.reviewed_at IS NOT NULL AND r.reviewed_by IS NOT NULL
                  AND r.submitted_revision > 0 AND r.revision > r.submitted_revision
                  AND c.sale_currency = 'VND'
                  AND r.snapshot->'cruise'->>'sale_currency' = 'VND'
                  AND r.snapshot->'cruise'->>'ship_id' = c.ship_id::text
                """, rs -> {
                    Map<CabinType, ApprovedRoomRate> rates = new java.util.EnumMap<>(CabinType.class);
                    while (rs.next()) {
                        BigDecimal amount = rs.getBigDecimal("amount_vnd");
                        String code = rs.getString("cabin_type");
                        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0
                                || !rs.getBoolean("current_when_submitted") || code == null) {
                            return Map.<CabinType, ApprovedRoomRate>of();
                        }
                        CabinType type;
                        try {
                            type = CabinType.valueOf(code);
                        } catch (IllegalArgumentException invalidType) {
                            return Map.<CabinType, ApprovedRoomRate>of();
                        }
                        if (rates.putIfAbsent(type, new ApprovedRoomRate(amount, rs.getLong("submitted_revision"))) != null) {
                            return Map.<CabinType, ApprovedRoomRate>of();
                        }
                    }
                    return Map.copyOf(rates);
                }, cruiseId);
    }

    private List<Map<String, Object>> roomPriceProposals(UUID id) {
        return jdbc.queryForList("""
                WITH calc AS (
                    SELECT p.cabin_type::text AS cabin_type, p.ship_id, p.nights, p.nightly_reference_vnd,
                           p.proposed_vnd, p.reason, p.revision, c.ship_id AS cur_ship_id, r.amount_vnd,
                           CASE
                               WHEN i.start_date IS NOT NULL AND i.end_date IS NOT NULL AND i.end_date > i.start_date
                                   THEN (i.end_date - i.start_date)::int
                               WHEN c.departure_datetime IS NOT NULL AND c.return_datetime IS NOT NULL
                                    AND (c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                        > (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                   THEN ((c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                         - (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::int
                               ELSE NULL
                           END AS cur_nights
                    FROM "CruiseRoomPriceProposal" p
                    JOIN "Cruise" c ON c.cruise_id = p.cruise_id
                    LEFT JOIN "Itinerary" i ON i.cruise_id = c.cruise_id
                    LEFT JOIN "CabinNightlyBaseRate" r ON r.cabin_type::text = p.cabin_type::text
                    WHERE p.cruise_id = ?
                      AND EXISTS (SELECT 1 FROM "Cabin" b
                                  WHERE b.ship_id = c.ship_id AND b.cabin_type::text = p.cabin_type::text)
                )
                SELECT cabin_type, ship_id, nights, nightly_reference_vnd,
                       proposed_vnd, reason, revision,
                       CASE WHEN nightly_reference_vnd IS NOT NULL AND nightly_reference_vnd > 0
                                 AND nights IS NOT NULL AND nights > 0
                            THEN round(100 * (proposed_vnd - nightly_reference_vnd * nights)
                                       / NULLIF(nightly_reference_vnd * nights, 0), 2)
                       END AS adjustment_percent,
                       ship_id IS DISTINCT FROM cur_ship_id
                         OR nights IS DISTINCT FROM cur_nights
                         OR nightly_reference_vnd IS DISTINCT FROM amount_vnd AS stale
                FROM calc
                ORDER BY cabin_type
                """, id);
    }

    @Autowired(required = false)
    private CruisePreparationService preparationService;

    private List<String> planBlockers(UUID id, Map<String, Object> c, List<ProgramIssue> issues, boolean cabinOnly) {
        List<String> b = new ArrayList<>();
        if (roomPriceProposals(id).stream().anyMatch(row -> Boolean.TRUE.equals(row.get("stale"))))
            b.add("CABIN_RATE_PROPOSAL_STALE");
        if (preparationService != null && !preparationService.economicsConsistencyBlockers(id).isEmpty()) {
            b.add("ECONOMICS_FORECAST_INVALID");
        }
        if (usesV3Staffing(id)) {
            var rates = currentV3RoomRates(id);
            if (rates.isEmpty() || rates.stream().anyMatch(rate -> rate.get("room_amount_vnd")==null
                    && !Boolean.TRUE.equals(rate.get("stale")))) {
                b.add("CABIN_RATE_BASIS_MISSING");
            }
            b.addAll(menuReadinessBlockers(id));
        }

        Object budget = c.get("operating_budget_vnd");
        BigDecimal effectiveBudget = budget instanceof BigDecimal amount ? amount : null;
        if ((effectiveBudget == null || effectiveBudget.signum() <= 0) && preparationService != null) {
            String budgetMode = Objects.toString(c.get("operating_budget_mode"), "AUTO");
            if (!"MANUAL".equalsIgnoreCase(budgetMode)) {
                effectiveBudget = preparationService.effectiveOperatingBudgetVnd(id);
            }
        }
        if (effectiveBudget == null || effectiveBudget.signum() <= 0
                || effectiveBudget.stripTrailingZeros().scale() > 0
                || effectiveBudget.precision() - effectiveBudget.scale() > 18)
            b.add("PREPARATION_BUDGET_REQUIRED");
        b.addAll(jdbc.queryForList("""
                SELECT CASE work_group WHEN 'ASM' THEN 'ASM_HANDOFF_PENDING' ELSE 'SHIP_HANDOFF_PENDING' END
                FROM "CruiseWorkHandoff"
                WHERE cruise_id=? AND status<>'COMPLETED'
                ORDER BY work_group
                """, String.class, id));
        programPolicy.issues(id).stream()
                .map(ItineraryProgramPolicy.Issue::code).distinct().forEach(b::add);
        var windowChecks = portWindowEvaluator.cruise(id);
        windowChecks.stream()
                .filter(check -> !"PASS".equals(check.status()))
                .map(PortWindowContract.Check::code)
                .distinct()
                .forEach(b::add);
        if (c.get("ship_id") == null) b.add("SHIP_REQUIRED");
        // Source-less legacy Cruises keep their actual schedule; never invent a template link.
        if (c.get("source_trip_id") != null && c.get("source_version_id") == null)
            b.add("SOURCE_VERSION_REQUIRED");
        if (!Set.of("DOMESTIC", "INTERNATIONAL")
                .contains(Objects.toString(c.get("planned_scope"), "")))
            b.add("SCOPE_COUNTRY_REQUIRED");
        Windows resolvedWindows = resolveWindows(c);
        if (resolvedWindows.bookingOpensAt() == null || resolvedWindows.bookingClosesAt() == null)
            b.add("BOOKING_WINDOW_REQUIRED");
        if (resolvedWindows.guidanceOpensAt() == null || resolvedWindows.guidanceClosesAt() == null)
            b.add("GUIDANCE_WINDOW_REQUIRED");
        Instant bookingClose = resolvedWindows.bookingClosesAt(),
                guidanceStart = resolvedWindows.guidanceOpensAt();
        if (bookingClose != null && guidanceStart != null && guidanceStart.isBefore(bookingClose))
            b.add("GUIDANCE_BEFORE_BOOKING_CLOSE");
        if (Boolean.FALSE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"ItineraryDay\" d JOIN \"Itinerary\" i"
                            + " USING(itinerary_id) WHERE cruise_id=?)",
                        Boolean.class,
                        id))) b.add("ITINERARY_REQUIRED");
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"Itinerary\" i JOIN \"Cruise\" c"
                            + " USING(cruise_id) WHERE c.cruise_id=? AND"
                            + " (i.start_date<>(c.departure_datetime AT TIME ZONE"
                            + " 'Asia/Ho_Chi_Minh')::date OR i.end_date<>(c.return_datetime AT TIME"
                            + " ZONE 'Asia/Ho_Chi_Minh')::date))",
                        Boolean.class,
                        id))) b.add("ITINERARY_CRUISE_DATES_MISMATCH");
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"Itinerary\" i WHERE i.cruise_id=? AND"
                            + " ((SELECT count(*) FROM \"ItineraryDay\" d WHERE"
                            + " d.itinerary_id=i.itinerary_id)<>i.end_date-i.start_date+1 OR"
                            + " EXISTS(SELECT 1 FROM \"ItineraryDay\" d WHERE"
                            + " d.itinerary_id=i.itinerary_id AND"
                            + " d.date<>i.start_date+d.day_number-1)))",
                        Boolean.class,
                        id))) b.add("ITINERARY_DAY_DATE_MISMATCH");
        if (usesUnifiedPackages(id)) {
            if (cabinOnly) {
                if (!"VND".equals(c.get("sale_currency")))
                    b.add("CABIN_ONLY_V3_VND_REQUIRED");
                if (!packageSelections.getObject().selections(id).isEmpty())
                    b.add("CABIN_ONLY_FARE_SELECTION_NOT_ALLOWED");
            } else {
                b.addAll(packageSelections.getObject().blockers(id));
            }
            var terms = saleTermsServices.getObject().read(id);
            if (terms.catalog()!=null)
                terms.catalog().blockers().stream().map(DepartureChargeResolver.Blocker::code).distinct().forEach(b::add);
            else if (!"APPROVED".equals(terms.status()))
                b.add("COMMERCIAL_CATALOG_CONFIGURATION_REQUIRED");
        } else if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"CruisePricingPolicy\" WHERE cruise_id=?)",
                        Boolean.class,
                        id))
                && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
SELECT EXISTS(SELECT 1 FROM "CruisePricingPolicy" p JOIN "Cruise" c USING(cruise_id)
  WHERE p.cruise_id=? AND p.policy_number=(SELECT max(policy_number) FROM "CruisePricingPolicy" WHERE cruise_id=p.cruise_id)
    AND p.currency=c.sale_currency AND p.deposit_percentage BETWEEN 0 AND 1
    AND NOT EXISTS(SELECT 1 FROM "Cabin" room WHERE room.ship_id=c.ship_id
      AND CASE room.cabin_type::text WHEN 'INTERIOR' THEN p.interior_base_fare
        WHEN 'OCEAN_VIEW' THEN p.ocean_view_base_fare WHEN 'BALCONY' THEN p.balcony_base_fare
        WHEN 'SUITE' THEN p.suite_base_fare END IS NULL))
""",
                                Boolean.class,
                                id))) b.add("PRICING_POLICY_CONFIGURATION_REQUIRED");
        issues.stream().map(ProgramIssue::code).distinct().forEach(b::add);
        return b;
    }

    private List<ProgramIssue> programIssues(UUID id) {
        List<ProgramIssue> issues = new ArrayList<>();
        var activities =
                jdbc.queryForList(
                        "SELECT a.onboard_activity_id AS id,a.activity_name AS"
                            + " name,a.capacity,a.price,a.currency_code,a.start_time,a.end_time,c.departure_datetime"
                            + " AS earliest,c.return_datetime AS latest,'Asia/Ho_Chi_Minh' AS zone"
                            + " FROM \"OnboardActivity\" a JOIN \"Cruise\" c USING(cruise_id) WHERE"
                            + " a.cruise_id=? AND a.status<>'CANCELLED' ORDER BY"
                            + " a.start_time,a.onboard_activity_id",
                        id);
        for (var row : activities) collectProgramIssues(issues, row, "ACTIVITY");
        var excursions =
                jdbc.queryForList(
                        "SELECT e.shore_excursion_id AS id,e.excursion_name AS"
                            + " name,e.maximum_capacity AS"
                            + " capacity,e.price,e.currency_code,e.start_time,e.planned_return_time"
                            + " AS end_time,s.planned_arrival AS"
                            + " earliest,LEAST(s.planned_departure,COALESCE(s.all_aboard_time,s.planned_departure))"
                            + " AS latest,p.time_zone_id AS zone FROM \"ShoreExcursion\" e JOIN"
                            + " \"CruiseStop\" s USING(cruise_stop_id) JOIN \"Port\" p ON"
                            + " p.port_id=s.port_id JOIN \"Itinerary\" i USING(itinerary_id) WHERE"
                            + " i.cruise_id=? AND e.status<>'CANCELLED' ORDER BY"
                            + " e.start_time,e.shore_excursion_id",
                        id);
        for (var row : excursions) collectProgramIssues(issues, row, "EXCURSION");
        return issues;
    }

    private void collectProgramIssues(
            List<ProgramIssue> issues, Map<String, Object> row, String kind) {
        List<String> codes = new ArrayList<>();
        if (!(row.get("capacity") instanceof Number n) || n.longValue() < 1)
            codes.add(kind + "_CAPACITY_REQUIRED");
        if (row.get("price") instanceof Number n
                && new BigDecimal(n.toString()).signum() < 0)
            codes.add(kind + "_PRICE_REQUIRED");
        if (row.get("currency_code") instanceof String currency
                && !currency.isBlank()
                && !currency.trim().matches("[A-Z]{3}"))
            codes.add(kind + "_CURRENCY_REQUIRED");
        Instant start = time(row.get("start_time")),
                end = time(row.get("end_time")),
                earliest = time(row.get("earliest")),
                latest = time(row.get("latest"));
        if (start == null
                || end == null
                || earliest == null
                || latest == null
                || !end.isAfter(start)
                || start.isBefore(earliest)
                || end.isAfter(latest))
            codes.add(
                    kind.equals("ACTIVITY")
                            ? "ACTIVITY_OUTSIDE_CRUISE"
                            : "EXCURSION_OUTSIDE_PORT_CALL");
        for (String code : codes)
            issues.add(
                    new ProgramIssue(
                            code,
                            kind,
                            (UUID) row.get("id"),
                            (String) row.get("name"),
                            start,
                            end,
                            earliest,
                            latest,
                            (String) row.get("zone")));
    }

    private boolean cabinOnlyDossier(Map<String, Object> review) {
        if (!Set.of("SUBMITTED", "APPROVED").contains(status(review))) return false;
        var submitted = json(review.get("snapshot"));
        return submitted != null && "CABIN_ONLY".equals(submitted.path("plannedSaleScope").asText());
    }

    public boolean isApprovedCabinOnly(UUID id) {
        var review = row(id);
        return "APPROVED".equals(status(review)) && cabinOnlyDossier(review);
    }

    private boolean matchesSubmittedPlan(Map<String, Object> review, String currentSnapshot) {
        if (Objects.equals(review.get("fingerprint"), hash(currentSnapshot))) return true;
        var submitted = json(review.get("snapshot"));
        var current = json(currentSnapshot);
        // Older immutable dossiers predate regulation snapshots; readiness still fingerprints their regulations.
        if (submitted != null && current instanceof ObjectNode object && !submitted.has("regulations")) {
            object.remove("regulations");
        }
        return submitted != null && crmPlanContent(submitted).equals(crmPlanContent(current));
    }

    private JsonNode crmPlanContent(JsonNode snapshot) {
        if (!(snapshot instanceof ObjectNode input)) return snapshot;
        var copy = input.deepCopy();
        if (copy.path("cruise") instanceof ObjectNode cruise
                && cruise.hasNonNull("operating_budget_vnd") && cruise.get("operating_budget_vnd").isNumber())
            cruise.put("operating_budget_vnd", cruise.get("operating_budget_vnd").decimalValue().toPlainString());
        var stops = new ArrayList<ObjectNode>();
        for (var stop : copy.path("stops")) {
            if (!(stop instanceof ObjectNode portCall)) return snapshot;
            portCall.remove(List.of("disembarkation_starts_at", "disembarkation_minutes",
                    "disembarkation_planned_arrival", "disembarkation_revision"));
            stops.add(portCall);
        }
        if (copy.path("stops").isArray()) {
            var ordered = copy.putArray("stops");
            stops.stream().sorted(Comparator.comparing(stop -> stop.path("cruise_stop_id").asText()))
                    .forEach(ordered::add);
        }
        return copy;
    }

    private boolean approved(UUID id, Map<String, Object> r) {
        return "APPROVED".equals(status(r)) && matchesSubmittedPlan(r, planSnapshot(id));
    }

    public boolean isPlanApproved(UUID id) {
        return approved(id, row(id));
    }

    public View get(UUID id) {
        Map<String, Object> c = cruise(id, false), r = row(id);
        Windows resolvedWindows = resolveWindows(c);
        Long submittedRevision = r.get("submitted_revision") instanceof Number n ? n.longValue() : null;
        List<String> submitterNames =
                r.get("submitted_by") == null
                        ? List.of()
                        : jdbc.queryForList(
                                "SELECT COALESCE(NULLIF(e.full_name,''),u.username) FROM \"User\" u"
                                    + " LEFT JOIN \"Employee\" e ON e.user_id=u.user_id WHERE u.user_id=?",
                                String.class,
                                r.get("submitted_by"));
        UUID shipId = (UUID) c.get("ship_id");
        String shipName =
                shipId == null
                        ? null
                        : jdbc.queryForList(
                                        "SELECT ship_name FROM \"Ship\" WHERE ship_id=?",
                                        String.class,
                                        shipId)
                                .stream()
                                .findFirst()
                                .orElse(null);

        // R05: Separate archived COMPLETED/CANCELLED read model from live readiness & action eligibility.
        // Uses persisted review/evidence only; never evaluates live operational readiness to VIEW,
        // never exposes live mutation actions, and never hardcodes current readiness as READY.
        String cruiseStatus = c.get("status") == null ? "" : String.valueOf(c.get("status"));
        if ("COMPLETED".equals(cruiseStatus) || "CANCELLED".equals(cruiseStatus)) {
            boolean archivedReadyRecorded = r.get("ready_at") != null && r.get("ready_fingerprint") != null;
            String archivedReadyStatus = archivedReadyRecorded ? "ARCHIVED" : "NOT_READY";
            String persistedFingerprint = r.get("fingerprint") == null ? null : String.valueOf(r.get("fingerprint"));
            return new View(
                    id,
                    revision(r),
                    r.isEmpty() ? null : status(r),
                    submittedRevision,
                    (String) c.get("cruise_code"),
                    submitterNames.isEmpty() ? null : submitterNames.getFirst(),
                    (UUID) r.get("submitted_by"),
                    time(r.get("submitted_at")),
                    (UUID) r.get("reviewed_by"),
                    time(r.get("reviewed_at")),
                    (String) r.get("reason"),
                    visibleSubmittedSnapshot(id, r.get("snapshot")),
                    persistedFingerprint,
                    archivedReadyStatus,
                    (UUID) r.get("ready_by"),
                    time(r.get("ready_at")),
                    List.of(),
                    List.of(),
                    List.of(),
                    resolvedWindows,
                    List.of(),
                    List.of(),
                    usesUnifiedPackages(id),
                    usesUnifiedPackages(id),
                    false,
                    (String) c.get("cruise_name"),
                    shipId,
                    shipName,
                    time(c.get("departure_datetime")),
                    recentEvents(id),
                    staffingApprovalSummary(id));
        }

        String fingerprint = readinessFingerprint(id, "[]");
        List<ProgramIssue> issues = programIssues(id);
        List<String> planIssues = planBlockers(id, c, issues, cabinOnlyDossier(r) || r.get("submitted_snapshot") == null);
        List<String> b = new ArrayList<>(planIssues);
        if (!approved(id, r)) b.add("PLAN_APPROVAL_REQUIRED");
        if (usesUnifiedPackages(id)) b.addAll(commercialBlockers(id));
        // FN-038 checks booking consistency; no minimum bookings/check-in/attendance before sale.
        if (resolvedWindows.bookingOpensAt() == null || resolvedWindows.bookingClosesAt() == null)
            b.add("BOOKING_WINDOW_REQUIRED");
        {
            var operational = cruiseServices.getObject().validateOperationalReadiness(id);
            if (operational.getStatus() == ReadinessStatus.INDETERMINATE)
                b.add("DEPENDENCY_TIMEOUT");
            if (!operational.isReady())
                operational.getBlockers().stream()
                        .filter(code -> !Set.of(
                                "PLAN_APPROVAL_REQUIRED",
                                "PREPARATION_CONFIRMATION_REQUIRED",
                                "PREPARATION_SECTIONS_NOT_CONFIRMED",
                                "STAFFING_APPROVAL_REQUIRED",
                                "ONBOARD_STAFF_REQUIRED",
                                "MISSING_ONBOARD_STAFF",
                                "MISSING_CAPTAIN",
                                "STAFF_SCHEDULE_CONFLICT",
                                "GUIDANCE_PUBLICATION_REQUIRED",
                                "GUIDANCE_ATTENDANCE_REQUIRED"
                        ).contains(code))
                        .filter(code -> !b.contains(code))
                        .forEach(b::add);
        }
        boolean ready = r.get("ready_at") != null;
        Object savedFingerprint = r.get("ready_fingerprint");
        // Recognize still-valid old confirmations during rollout. New confirmations use
        // the commercial fingerprint; older records can be refreshed with SET_READY.
        boolean commerciallyReady = ready && b.isEmpty()
                && (Objects.equals(savedFingerprint, fingerprint)
                    || Objects.equals(savedFingerprint, readinessFingerprint(id, aggregate("""
                        SELECT jsonb_build_object('id', request_id, 'revision', revision, 'status', status)
                        FROM "StaffingRequest" WHERE cruise_id=? AND status NOT IN ('CANCELLED','RETURNED')
                        """, id))));
        String readyStatus =
                !ready
                        ? "NOT_READY"
                        : commerciallyReady
                                ? "READY"
                                : "INVALIDATED";
        List<String> actions = new ArrayList<>();
        if (Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(status(r)))
            actions.add("SUBMIT");
        if ("SUBMITTED".equals(status(r)))
            actions.addAll(List.of("WITHDRAW", "APPROVE", "REJECT", "REQUEST_REVISION"));
        if (Set.of("SUBMITTED", "APPROVED").contains(status(r))
                && matchesSubmittedPlan(r, planSnapshot(id))
                && preparationSubmissionPending(id)) actions.add("SUBMIT");
        if (!planIssues.isEmpty()) actions.remove("APPROVE");
        if ("APPROVED".equals(status(r)) && (usesUnifiedPackages(id) || !b.isEmpty() || pricingReturned(id)))
            actions.add("REQUEST_REVISION");
        if (b.isEmpty()) actions.add("SET_READY");
        return new View(
                id,
                revision(r),
                status(r),
                submittedRevision,
                (String) c.get("cruise_code"),
                submitterNames.isEmpty() ? null : submitterNames.getFirst(),
                (UUID) r.get("submitted_by"),
                time(r.get("submitted_at")),
                (UUID) r.get("reviewed_by"),
                time(r.get("reviewed_at")),
                (String) r.get("reason"),
                visibleSubmittedSnapshot(id, r.get("snapshot")),
                fingerprint,
                readyStatus,
                (UUID) r.get("ready_by"),
                time(r.get("ready_at")),
                planIssues,
                b,
                actions,
                resolvedWindows,
                issues,
                portWindowEvaluator.cruise(id),
                usesUnifiedPackages(id),
                usesUnifiedPackages(id),
                commerciallyReady && !Objects.equals(savedFingerprint, fingerprint),
                (String) c.get("cruise_name"),
                shipId,
                shipName,
                time(c.get("departure_datetime")),
                recentEvents(id),
                staffingApprovalSummary(id));
    }

    private StaffingApprovalSummary staffingApprovalSummary(UUID cruiseId) {
        List<StaffingApprovalSummary> rows = jdbc.query("""
                SELECT request_id, status, revision, workflow_version
                FROM "StaffingRequest"
                WHERE cruise_id=? AND status NOT IN ('CANCELLED','RETURNED')
                ORDER BY requested_at DESC, request_id DESC
                LIMIT 1
                """,
                (rs, i) -> new StaffingApprovalSummary(
                        rs.getObject("request_id", UUID.class),
                        rs.getString("status"),
                        rs.getLong("revision"),
                        rs.getString("workflow_version")),
                cruiseId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    /** V68/V218 added derived defaults; they must not invalidate unchanged pre-migration evidence. */
    static JsonNode preserveLegacyBudgetSnapshotShape(JsonNode current, JsonNode prior) {
        if (!(current instanceof ObjectNode object) || prior == null || !prior.isObject()) return current;
        ObjectNode compatible = object.deepCopy();
        String migratedMode = prior.hasNonNull("operating_budget_vnd") ? "MANUAL" : "AUTO";
        if (!prior.has("operating_budget_mode")
                && migratedMode.equals(compatible.path("operating_budget_mode").asText())) {
            compatible.remove("operating_budget_mode");
        }
        JsonNode contingency = compatible.get("operating_budget_contingency_pct");
        if (!prior.has("operating_budget_contingency_pct") && contingency != null && contingency.isNumber()
                && contingency.decimalValue().signum() == 0) {
            compatible.remove("operating_budget_contingency_pct");
        }
        return compatible;
    }

    static com.fasterxml.jackson.databind.JsonNode preserveRequirementSnapshotShape(
            com.fasterxml.jackson.databind.JsonNode current, com.fasterxml.jackson.databind.JsonNode prior) {
        if (current instanceof ObjectNode object && prior != null && prior.isObject()) {
            ObjectNode compatible = object.deepCopy();
            for (String additive : List.of("businessVersion", "predecessorId")) {
                if (!prior.has(additive)) compatible.remove(additive);
            }
            return compatible;
        }
        return current;
    }

    private List<DecisionEvent> recentEvents(UUID cruiseId) {
        return jdbc.query(
                """
                SELECT event_id, revision, action, actor_id, reason, occurred_at
                FROM "CruisePlanEvent"
                WHERE cruise_id = ?
                ORDER BY revision DESC, occurred_at DESC
                LIMIT 10
                """,
                (rs, rowNum) ->
                        new DecisionEvent(
                                rs.getObject("event_id", UUID.class),
                                rs.getLong("revision"),
                                rs.getString("action"),
                                rs.getObject("actor_id", UUID.class),
                                rs.getString("reason"),
                                time(rs.getObject("occurred_at"))),
                cruiseId);
    }

    private List<Map<String, Object>> currentV3MenuPrices(UUID cruiseId) {
        return jdbc.queryForList("""
                SELECT cmi.selection_id, cmi.supply_assignment_id AS assignment_id,
                       m.menu_id, m.menu_code, cmi.menu_version_snapshot AS menu_version,
                       cmi.menu_item_id, smi.product_id, p.product_code, smi.item_code,
                       smi.display_name, smi.portion_description, smi.unit_code,
                       a.supplier_id, s.supplier_name, a.offering_id,
                       a.service_schedule_id AS schedule_id, ss.service_id,
                       COALESCE(a.area_id, oa.area_object_id, st.area_id, single_pl.area_id) AS area_id,
                       COALESCE(a.terminal_id, oa.pos_terminal_id, st.terminal_id, single_pl.terminal_id) AS terminal_id,
                       smi.currency, cmi.unit_cost_snapshot_vnd AS unit_cost_vnd,
                       cmi.proposed_sale_amount_vnd AS sale_amount_vnd,
                       smi.tax_code, smi.tax_included,
                       cmi.planned_quantity, cmi.stock_limit, cmi.revision,
                       a.cost_component_snapshot AS cost_component,
                       o.menu_goods_included_in_contract
                FROM "CruiseSupplierMenuItem" cmi
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id=cmi.supply_assignment_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                LEFT JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                JOIN "SupplierMenuItem" smi ON smi.menu_item_id=cmi.menu_item_id
                JOIN "SupplierMenu" m ON m.menu_id=smi.menu_id
                JOIN "Product" p ON p.product_id=smi.product_id
                LEFT JOIN "SupplierServiceStation" st
                    ON st.offering_id=a.offering_id AND st.ship_id=c.ship_id AND st.active
                LEFT JOIN LATERAL (
                    SELECT sp.area_id, aa.terminal_id
                    FROM "StaffingRequest" sr
                    JOIN "StaffingServicePlacement" sp ON sp.request_id=sr.request_id AND sp.service_id=ss.service_id
                    JOIN "StaffingActiveArea" aa ON aa.request_id=sr.request_id AND aa.area_id=sp.area_id
                    WHERE sr.cruise_id=a.cruise_id AND sr.status NOT IN ('CANCELLED','RETURNED')
                      AND (SELECT count(*) FROM "CruiseSupplyAssignment" a2
                           JOIN "ServiceSchedule" ss2 ON ss2.service_schedule_id=a2.service_schedule_id
                           WHERE a2.cruise_id=a.cruise_id AND ss2.service_id=ss.service_id
                             AND a2.status IN ('DRAFT','CONFIRMED')) = 1
                    ORDER BY sr.requested_at DESC LIMIT 1
                ) single_pl ON a.area_id IS NULL AND oa.area_object_id IS NULL AND st.area_id IS NULL AND ss.service_id IS NOT NULL
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED') AND cmi.status<>'CANCELLED'
                ORDER BY cmi.selection_id
                """, cruiseId);
    }

    private List<Map<String, Object>> currentV3WorkforceTeams(UUID cruiseId) {
        return jdbc.queryForList("""
                SELECT a.assignment_id, a.offering_id, a.supplier_id,
                       a.workforce_team_id AS team_id,
                       COALESCE(a.workforce_package_code_snapshot, t.team_code, o.offering_code) AS team_code,
                       COALESCE(a.workforce_package_name_snapshot, t.team_name, o.workforce_package_name, o.offering_code) AS team_name,
                       COALESCE(a.workforce_group_snapshot, t.team_type, o.workforce_group) AS workforce_group,
                       COALESCE(a.workforce_team_revision_snapshot, o.package_revision, 1) AS team_revision,
                       COALESCE(a.workforce_ordered_quantity, 1) AS ordered_quantity,
                       COALESCE(a.workforce_headcount_per_package_snapshot, t.planned_headcount, o.headcount_per_package, 1) AS headcount_per_package,
                       COALESCE(a.workforce_headcount_snapshot, a.workforce_ordered_quantity * COALESCE(a.workforce_headcount_per_package_snapshot, 1), 1) AS headcount,
                       COALESCE(a.workforce_role_counts_snapshot, t.role_counts, o.role_counts) AS role_counts,
                       a.workforce_billable_days_snapshot AS billable_days,
                       COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS pricing_unit,
                       a.quantity, a.unit_cost_snapshot AS unit_cost,
                       (a.quantity * a.unit_cost_snapshot) AS total_cost,
                       a.currency,
                       COALESCE(a.workforce_cost_component_snapshot, a.cost_component_snapshot) AS cost_component,
                       a.workforce_requirement_evidence AS requirement_evidence,
                       a.supply_confirmation_status,
                       a.safety_evidence_ref
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "SupplierWorkforceTeam" t ON t.team_id=a.workforce_team_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                  AND (a.workforce_team_id IS NOT NULL OR a.workforce_position IS NOT NULL)
                ORDER BY a.assignment_id
                """, cruiseId);
    }

    private List<String> menuReadinessBlockers(UUID cruiseId) {
        List<String> blockers = new ArrayList<>();
        // 1. MENU_ONLY service assignments must have at least one active selected menu item
        long missingMenuOnly = jdbc.queryForObject("""
                SELECT count(*)
                FROM "CruiseSupplyAssignment" a
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                  AND (a.service_schedule_id IS NOT NULL OR a.activity_id IS NOT NULL)
                  AND o.fulfillment_mode='MENU_ONLY'
                  AND NOT EXISTS (
                      SELECT 1 FROM "CruiseSupplierMenuItem" cmi
                      WHERE cmi.supply_assignment_id=a.assignment_id AND cmi.status<>'CANCELLED'
                  )
                """, Long.class, cruiseId);
        if (missingMenuOnly > 0) blockers.add("MENU_SELECTION_REQUIRED");

        // 2. Active menu selections must reference ACTIVE menu, matching version, ACTIVE product,
        // valid contract, and exact per-assignment placement (area_id + terminal_id)
        long invalidItems = jdbc.queryForObject("""
                SELECT count(*)
                FROM "CruiseSupplierMenuItem" cmi
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id=cmi.supply_assignment_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                LEFT JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "SupplierMenuItem" smi ON smi.menu_item_id=cmi.menu_item_id
                JOIN "SupplierMenu" m ON m.menu_id=smi.menu_id
                JOIN "Product" p ON p.product_id=smi.product_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                LEFT JOIN "SupplierServiceStation" st
                    ON st.offering_id=a.offering_id AND st.ship_id=c.ship_id AND st.active
                LEFT JOIN LATERAL (
                    SELECT sp.area_id, aa.terminal_id
                    FROM "StaffingRequest" sr
                    JOIN "StaffingServicePlacement" sp ON sp.request_id=sr.request_id AND sp.service_id=ss.service_id
                    JOIN "StaffingActiveArea" aa ON aa.request_id=sr.request_id AND aa.area_id=sp.area_id
                    WHERE sr.cruise_id=a.cruise_id AND sr.status NOT IN ('CANCELLED','RETURNED')
                      AND (SELECT count(*) FROM "CruiseSupplyAssignment" a2
                           JOIN "ServiceSchedule" ss2 ON ss2.service_schedule_id=a2.service_schedule_id
                           WHERE a2.cruise_id=a.cruise_id AND ss2.service_id=ss.service_id
                             AND a2.status IN ('DRAFT','CONFIRMED')) = 1
                    ORDER BY sr.requested_at DESC LIMIT 1
                ) single_pl ON a.area_id IS NULL AND oa.area_object_id IS NULL AND st.area_id IS NULL AND ss.service_id IS NOT NULL
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED') AND cmi.status<>'CANCELLED'
                  AND (
                      m.status<>'ACTIVE'
                      OR m.version<>cmi.menu_version_snapshot
                      OR m.supplier_id<>a.supplier_id
                      OR (a.status='DRAFT' AND o.retired_at IS NOT NULL)
                      OR (m.offering_id<>a.offering_id AND NOT EXISTS (SELECT 1 FROM "SupplierMenuProgramItem" pi WHERE pi.menu_id=m.menu_id AND pi.offering_id=a.offering_id))
                      OR NOT smi.enabled
                      OR p.status<>'ACTIVE'
                      OR k.status<>'ACTIVE'
                      OR s.status<>'ACTIVE' OR s.verification_status<>'VERIFIED'
                      OR m.effective_from > (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                      OR (m.effective_to IS NOT NULL AND m.effective_to < ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
                      OR k.valid_from > (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                      OR k.valid_to < ((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                      OR COALESCE(a.area_id, oa.area_object_id, st.area_id, single_pl.area_id) IS NULL
                      OR COALESCE(a.terminal_id, oa.pos_terminal_id, st.terminal_id, single_pl.terminal_id) IS NULL
                      OR NOT EXISTS (
                          SELECT 1 FROM "ShipModel" sm
                          JOIN "ShipModelObject" mo ON mo.ship_model_id=sm.ship_model_id
                              AND mo.ship_model_object_id=COALESCE(a.area_id, oa.area_object_id, st.area_id, single_pl.area_id)
                              AND mo.cabin_id IS NULL
                          JOIN "PosTerminal" pt ON pt.terminal_id=COALESCE(a.terminal_id, oa.pos_terminal_id, st.terminal_id, single_pl.terminal_id)
                              AND pt.ship_id=c.ship_id AND pt.enabled
                              AND (pt.area_object_id=mo.ship_model_object_id OR EXISTS (
                                  SELECT 1 FROM "PosTerminalArea" pta
                                  WHERE pta.terminal_id=pt.terminal_id
                                    AND pta.area_object_id=mo.ship_model_object_id
                                    AND pta.enabled
                              ))
                              AND 'SERVICE_SALE'=ANY(pt.permissions)
                          WHERE sm.ship_id=c.ship_id AND sm.status='READY'
                      )
                  )
                """, Long.class, cruiseId);
        if (invalidItems > 0) blockers.add("MENU_ITEM_INVALID_OR_UNPLACED");
        return blockers;
    }

    private JsonNode visibleSubmittedSnapshot(UUID cruiseId, Object raw) {
        JsonNode result = json(raw);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal
                && principal.hasRole(Role.CRUISE_MANAGER) && !principal.hasRole(Role.OPERATIONS_MANAGER)
                && result != null) {
            UUID coordinatorId = jdbc.queryForList(
                    "SELECT preparation_coordinator_id FROM \"Cruise\" WHERE cruise_id=?",
                    UUID.class, cruiseId).stream().findFirst().orElse(null);
            // Assigned CRM coordinator (or legacy unassigned cruise) reads full dossier including
            // areas, decks, cabins, terminals, staff, and assignments.
            if (coordinatorId != null && !coordinatorId.equals(principal.getUserId())) {
                result = result.deepCopy();
                removePlacementFields(result);
            }
        }
        return result;
    }

    private void removePlacementFields(JsonNode node) {
        if (node instanceof com.fasterxml.jackson.databind.node.ObjectNode object) {
            object.remove(List.of("area_object_id", "deck_id", "cabin_id", "area_id", "terminal_id",
                    "staff_ids", "assigned_user_ids", "areaId", "areaObjectId", "deckId", "cabinId",
                    "terminalId", "staffIds", "assignedUserIds"));
        }
        node.forEach(this::removePlacementFields);
    }

    public View readForReview(UUID id, CasmsPrincipal actor) {
        if (actor.hasRole(Role.OPERATIONS_MANAGER)
                && !com.casms.staffing.AssignedCruiseManagers.mayReadReceivedDossier(jdbc, id, actor.getUserId())
                && usesAssignedPlanRecipients(id)) {
            throw new org.springframework.security.access.AccessDeniedException("Cruise dossier is outside assigned review scope");
        }
        if (actor.hasRole(Role.CRUISE_MANAGER) && !actor.hasRole(Role.OPERATIONS_MANAGER)) {
            UUID coordinatorId = jdbc.queryForList(
                    "SELECT preparation_coordinator_id FROM \"Cruise\" WHERE cruise_id=?",
                    UUID.class, id).stream().findFirst().orElse(null);
            if (coordinatorId != null && !coordinatorId.equals(actor.getUserId())) {
                throw new org.springframework.security.access.AccessDeniedException("Cruise dossier is outside assigned coordinator scope");
            }
        }
        return get(id);
    }

    public List<View> reviewQueue(boolean includeReviewed, CasmsPrincipal actor) {
        List<UUID> candidateIds = includeReviewed ? operationsWorkspaceCruiseIds() : queueCruiseIds();
        return candidateIds.stream()
                .filter(cruiseId -> !usesAssignedPlanRecipients(cruiseId)
                        || com.casms.staffing.AssignedCruiseManagers.mayReadReceivedDossier(
                                jdbc, cruiseId, actor.getUserId()))
                .map(this::get)
                .toList();
    }

    public List<View> queue() {
        return queueCruiseIds().stream()
                .map(this::get)
                .toList();
    }

    public List<View> operationsWorkspace() {
        return operationsWorkspaceCruiseIds().stream()
                .map(this::get)
                .toList();
    }

    private List<UUID> queueCruiseIds() {
        return jdbc.queryForList(
                "SELECT cruise_id FROM \"CruisePlanReview\" WHERE status='SUBMITTED' ORDER BY submitted_at",
                UUID.class);
    }

    private List<UUID> operationsWorkspaceCruiseIds() {
        return jdbc.queryForList(CruisePlanOperationsAccess.RECEIVED_PLANS + """
                ORDER BY CASE WHEN status='SUBMITTED' THEN 0 ELSE 1 END, submitted_at DESC
                """, UUID.class);
    }

    private void expected(Map<String, Object> r, Long expected) {
        if (expected == null || expected != revision(r))
            throw new BusinessException(
                    HttpStatus.CONFLICT, "STALE_REVISION", "Expected plan revision must match");
    }

    private boolean pricingReturned(UUID id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"CruisePricingPolicy\" p WHERE p.cruise_id=?"
                            + " AND p.status='RETURNED' AND p.policy_number=(SELECT"
                            + " max(policy_number) FROM \"CruisePricingPolicy\" WHERE"
                            + " cruise_id=p.cruise_id))",
                        Boolean.class,
                        id));
    }

    public boolean isEditable(UUID id) {
        return Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(status(row(id)));
    }

    @Transactional
    public void assertEditable(UUID id) {
        cruise(id, true);
        if (!Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(status(row(id))))
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "PLAN_FROZEN",
                    "Withdraw or request plan revision before editing");
    }

    @Transactional
    public View windows(UUID id, Windows w, UUID actor) {
        Map<String, Object> c = cruise(id, true);
        assertEditable(id);
        if (w.expectedRevision() == null
                || !Objects.equals(w.expectedRevision(), ((Number) c.get("revision")).longValue()))
            throw new BusinessException(
                    HttpStatus.CONFLICT, "STALE_REVISION", "Cruise revision changed");
        Instant departure = time(c.get("departure_datetime"));
        if (w.bookingOpensAt() == null
                || w.bookingClosesAt() == null
                || !w.bookingOpensAt().isBefore(w.bookingClosesAt())
                || !w.bookingClosesAt().isBefore(departure)
                || w.guidanceOpensAt() == null
                || w.guidanceClosesAt() == null
                || !w.guidanceOpensAt().isBefore(w.guidanceClosesAt())
                || w.guidanceClosesAt().isAfter(departure))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_WINDOWS",
                    "Invalid booking or guidance window");
        if (w.guidanceOpensAt().isBefore(w.bookingClosesAt()))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "GUIDANCE_BEFORE_BOOKING_CLOSE",
                    "Guidance must start after booking closes");
        jdbc.update(
                "UPDATE \"Cruise\" SET"
                    + " booking_opens_at=?,booking_closes_at=?,guidance_opens_at=?,guidance_closes_at=?,revision=revision+1"
                    + " WHERE cruise_id=?",
                Timestamp.from(w.bookingOpensAt()),
                Timestamp.from(w.bookingClosesAt()),
                Timestamp.from(w.guidanceOpensAt()),
                Timestamp.from(w.guidanceClosesAt()),
                id);
        event(id, "CONFIGURE_WINDOWS", actor, null, planSnapshot(id));
        return get(id);
    }

    private void event(UUID id, String action, UUID actor, String reason, String snapshot) {
        if (actor == null)
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication required");
        jdbc.update(
                "INSERT INTO \"CruisePlanEvent\""
                    + " (event_id,cruise_id,revision,action,actor_id,reason,snapshot)"
                    + " VALUES(?,?,?,?,?,?,?::jsonb)",
                UUID.randomUUID(),
                id,
                revision(row(id)),
                action,
                actor,
                reason,
                snapshot);
    }

    @Transactional
    public View transition(UUID id, String action, Action request, UUID actor) {
        Map<String, Object> c = cruise(id, true), r = row(id);
        expected(r, request.expectedRevision());
        String before = status(r), after;
        boolean unified = usesUnifiedPackages(id);
        if (unified && Set.of("SUBMIT","APPROVE").contains(action)) {
            saleTermsServices.getObject().lockCatalogForApproval();
        }
        boolean submittingNew = "SUBMIT".equals(action)
                && Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(before);
        boolean cabinOnly = cabinOnlyDossier(r);
        if (submittingNew) {
            if (request.saleScope() != null && !"CABIN_ONLY".equals(request.saleScope())) {
                if ("WHOLE_CRUISE".equals(request.saleScope())) {
                    throw new BusinessException(HttpStatus.GONE, "LEGACY_FARE_PACKAGE_RETIRED",
                            "Mô hình gói fare cũ (WHOLE_CRUISE) đã ngừng áp dụng. Sử dụng hồ sơ bán phòng và gói dịch vụ.");
                }
                throw new BusinessException(HttpStatus.BAD_REQUEST, "FARE_SALE_SCOPE_INVALID", "Phạm vi bán không hợp lệ.");
            }
            cabinOnly = true;
            if (!unified || !usesV3Staffing(id) || !"VND".equals(c.get("sale_currency")))
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CABIN_ONLY_V3_VND_REQUIRED",
                        "Hồ sơ bán phòng cần chuẩn bị đầy đủ quy trình và tiền tệ VND.");
        }
        String snapshot = planSnapshot(id, cabinOnly);
        if (unified && !Objects.equals(request.fingerprint(), readinessFingerprint(id)))
            throw new BusinessException(HttpStatus.CONFLICT, "READINESS_FINGERPRINT_STALE",
                    "Hồ sơ đã thay đổi. Tải lại để đối chiếu trước khi quyết định.");
        switch (action) {
            case "SUBMIT" -> {
                if (Set.of("SUBMITTED", "APPROVED").contains(before)) {
                    if (!matchesSubmittedPlan(r, snapshot)
                            || !preparationSubmissionPending(id)) throw conflict();
                    preparationServices
                            .getObject()
                            .submitDossier(
                                    id,
                                    request.preparationEvidence(),
                                    request.preparationRevisions(),
                                    actor);
                    jdbc.update(
                            "UPDATE \"CruisePlanReview\" SET revision=revision+1 WHERE cruise_id=?",
                            id);
                    event(id, "SUPPLEMENT_PREPARATION", actor, null, snapshot);
                    return get(id);
                }
                if (!Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(before))
                    throw conflict();
                List<String> blockers = planBlockers(id, c, programIssues(id), cabinOnly);
                if (!blockers.isEmpty())
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "PLAN_INCOMPLETE",
                            "Plan configuration incomplete",
                            Map.of("blockers", blockers));
                var staffing = staffingWorkflowServices == null ? null : staffingWorkflowServices.getIfAvailable();
                if (staffing == null && unified) throw new IllegalStateException("Staffing validation service unavailable");
                if (staffing != null) {
                    staffing.confirmForPlanSubmission(id, actor, unified);
                }
                if (!unified && Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"CruisePricingPolicy\" WHERE cruise_id=?)",
                                Boolean.class,
                                id))) {
                    var pricing = pricingServices.getObject();
                    var policy = pricing.getPricingPolicy(id);
                    if ("DRAFT".equals(policy.getStatus().name()))
                        pricing.review(
                                id,
                                "submit",
                                new CruisePricingPolicyService.Review(policy.getRevision(), null),
                                actor);
                    else if (!Set.of("PENDING_APPROVAL", "APPROVED")
                            .contains(policy.getStatus().name()))
                        throw new BusinessException(
                                HttpStatus.UNPROCESSABLE_ENTITY,
                                "PRICING_POLICY_CONFIGURATION_REQUIRED",
                                "Save pricing draft before submitting plan");
                }
                preparationServices
                        .getObject()
                        .submitDossier(
                                id,
                                request.preparationEvidence(),
                                request.preparationRevisions(),
                                actor);
                after = "SUBMITTED";
            }
            case "WITHDRAW" -> {
                if (!"SUBMITTED".equals(before)) throw conflict();
                if (!unified) pricingServices.getObject().recallForPlan(id, actor, false);
                after = "WITHDRAWN";
            }
            case "APPROVE", "REJECT", "REQUEST_REVISION" -> {
                var assignedStaffing = staffingWorkflowServices == null ? null : staffingWorkflowServices.getIfAvailable();
                if (assignedStaffing != null) assignedStaffing.requireSelectedPlanReviewer(id, actor);
                if ("APPROVE".equals(action)) portWindowEvaluator.requireCruise(id);
                boolean reopening =
                        "REQUEST_REVISION".equals(action)
                                && "APPROVED".equals(before)
                                && (unified || !get(id).readyBlockers().isEmpty() || pricingReturned(id));
                if (!"SUBMITTED".equals(before) && !reopening) throw conflict();
                if (Objects.equals(actor, r.get("submitted_by")))
                    throw new BusinessException(
                            HttpStatus.FORBIDDEN,
                            "SELF_APPROVAL_FORBIDDEN",
                            "Submitter cannot review its own plan");
                if (!reopening && (!unified || "APPROVE".equals(action))
                        && !matchesSubmittedPlan(r, snapshot))
                    throw new BusinessException(
                            HttpStatus.CONFLICT, "PLAN_SNAPSHOT_STALE", "Submitted source changed");
                if (!"APPROVE".equals(action)
                        && (request.reason() == null || request.reason().isBlank()))
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "REASON_REQUIRED",
                            "Reason or feedback required");
                if ("APPROVE".equals(action)) {
                    // Review CRM-owned plan inputs here; staffing, preparation and guidance belong
                    // to FN-042.
                    var blockers = planBlockers(id, c, programIssues(id), cabinOnly);
                    if (!blockers.isEmpty())
                        throw new BusinessException(
                                HttpStatus.UNPROCESSABLE_ENTITY,
                                "PLAN_APPROVAL_CHECK_FAILED",
                                "Plan approval checks incomplete",
                                Map.of("blockers", blockers));
                    if (unified) {
                        if (!cabinOnly) packageSelections.getObject().approve(id, actor);
                        var terms = saleTermsServices.getObject();
                        terms.ensureApprovedForPlan(id, actor);
                    } else if (Boolean.TRUE.equals(
                            jdbc.queryForObject(
                                    "SELECT EXISTS(SELECT 1 FROM \"CruisePricingPolicy\" WHERE cruise_id=?)",
                                    Boolean.class,
                                    id))) {
                        var pricing = pricingServices.getObject();
                        var policy = pricing.getPricingPolicy(id);
                        if (!"APPROVED".equals(policy.getStatus().name()))
                            pricing.review(id, "approve", new CruisePricingPolicyService.Review(policy.getRevision(), null), actor);
                    }
                    // FLOW-08 (OQ-11 Option A): Atomically approve linked StaffingRequest inside the same transaction.
                    // Any failure rolls back both StaffingRequest and CruisePlanReview.
                    // Never calls setReady() or openForSale() (APPROVED != SET_READY != OPEN_FOR_SALE).
                    var staffing = staffingWorkflowServices == null ? null : staffingWorkflowServices.getIfAvailable();
                    if (staffing == null && unified) throw new IllegalStateException("Staffing approval service unavailable");
                    if (staffing != null) {
                        UUID approvedRequest = staffing.approveForPlanReview(id, actor, request.reason());
                        if (unified && approvedRequest == null) throw new BusinessException(HttpStatus.CONFLICT,
                                "STAFFING_ASSIGNMENT_REQUIRED", "Thiếu hồ sơ chuẩn bị nhân lực bắt buộc.");
                    }
                } else if (!unified) {
                    pricingServices.getObject().recallForPlan(id, actor, true);
                }
                if (!"APPROVE".equals(action)) {
                    if ("REQUEST_REVISION".equals(action) && staffingWorkflowServices != null) {
                        var staffing = staffingWorkflowServices.getIfAvailable();
                        if (staffing != null) staffing.returnForPlanRevision(id, actor, request.reason());
                    }
                    jdbc.update(
                            """
                            UPDATE "CruisePreparationSection"
                            SET status = 'RETURNED',
                                returned_by_user_id = ?,
                                returned_at = now(),
                                return_reason = ?,
                                revision = revision + 1,
                                updated_at = now()
                            WHERE cruise_id = ?
                              AND status = 'SUBMITTED'
                            """,
                            actor,
                            request.reason(),
                            id);
                }
                after =
                        action.equals("APPROVE")
                                ? "APPROVED"
                                : action.equals("REJECT") ? "REJECTED" : "REVISION_REQUESTED";
            }
            default -> throw conflict();
        }
        jdbc.update(
                "INSERT INTO \"CruisePlanReview\"(cruise_id) VALUES(?) ON CONFLICT DO NOTHING", id);
        if (action.equals("SUBMIT")) {
            if (regulationDocumentService != null) {
                regulationDocumentService.syncCruiseGeneralDocuments(id);
            }
            jdbc.update(
                    "UPDATE \"CruisePlanReview\" SET"
                        + " status=?,submitted_revision=revision+1,revision=revision+1,snapshot=?::jsonb,fingerprint=?,submitted_by=?,submitted_at=now(),reviewed_by=NULL,reviewed_at=NULL,reason=NULL,ready_at=NULL,ready_fingerprint=NULL"
                        + " WHERE cruise_id=?",
                    after,
                    snapshot,
                    hash(snapshot),
                    actor,
                    id);
        } else if (action.equals("WITHDRAW"))
            jdbc.update(
                    "UPDATE \"CruisePlanReview\" SET"
                        + " status=?,revision=revision+1,reviewed_by=NULL,reviewed_at=NULL,reason=NULL,ready_at=NULL,ready_fingerprint=NULL"
                        + " WHERE cruise_id=?",
                    after,
                    id);
        else
            jdbc.update(
                    "UPDATE \"CruisePlanReview\" SET"
                        + " status=?,revision=revision+1,reviewed_by=?,reviewed_at=now(),reason=?,ready_at=NULL,ready_fingerprint=NULL"
                        + " WHERE cruise_id=?",
                    after,
                    actor,
                    request.reason(),
                    id);
        event(
                id,
                action,
                actor,
                request.reason(),
                action.equals("SUBMIT") ? snapshot : r.get("snapshot").toString());
        return get(id);
    }

    private BusinessException conflict() {
        return new BusinessException(
                HttpStatus.CONFLICT, "INVALID_PLAN_TRANSITION", "Invalid plan transition");
    }

    private boolean preparationSubmissionPending(UUID id) {
        Integer sent =
                jdbc.queryForObject(
                        "SELECT count(*) FROM \"CruisePreparationSection\" WHERE cruise_id=? AND"
                            + " section_code IN"
                            + " ('HOTEL_CABIN','ENTERTAINMENT_SHORE')"
                            + " AND status IN ('SUBMITTED','CONFIRMED')",
                        Integer.class,
                        id);
        return sent == null || sent != 2;
    }

    @Transactional
    public View setReady(UUID id, Action request, UUID actor) {
        var auth =
                SecurityContextHolder.getContext()
                        .getAuthentication();
        if (auth == null
                || !(auth.getPrincipal()
                        instanceof CasmsPrincipal principal)
                || !Objects.equals(actor, principal.getUserId())
                || !principal.hasRole(Role.OPERATIONS_MANAGER)
                || !principal.hasAuthority("CRUISE_VALIDATE"))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "READY_ACTION_FORBIDDEN",
                    "Only authenticated OPS may confirm Ready");
        cruise(id, true);
        expected(row(id), request.expectedRevision());
        portWindowEvaluator.requireCruise(id);
        View evaluated = get(id);
        if (!Objects.equals(request.fingerprint(), evaluated.fingerprint()))
            throw new BusinessException(
                    HttpStatus.CONFLICT, "READINESS_FINGERPRINT_STALE", "Readiness changed");
        if (!evaluated.readyBlockers().isEmpty())
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "READY_CHECK_FAILED",
                    "Readiness checks incomplete",
                    Map.of("blockers", evaluated.readyBlockers()));
        jdbc.update(
                "UPDATE \"CruisePlanReview\" SET"
                    + " ready_by=?,ready_at=now(),ready_fingerprint=?,ready_evidence=?::jsonb,revision=revision+1"
                    + " WHERE cruise_id=?",
                actor,
                evaluated.fingerprint(),
                planSnapshot(id),
                id);
        event(id, "SET_READY", actor, request.reason(), planSnapshot(id));
        return get(id);
    }

    @Transactional
    public void lockOperational(UUID id) {
        cruise(id, true);
    }

    public boolean isBookingWindowOpen(UUID id) {
        Map<String, Object> c = cruise(id, false);
        Windows w = resolveWindows(c);
        Instant opens = w.bookingOpensAt(), closes = w.bookingClosesAt();
        Instant now = Instant.now();
        return opens != null && closes != null && !now.isBefore(opens) && now.isBefore(closes);
    }

    /**
     * U-PRICE is an explicit unresolved business decision, never satisfied by a legacy
     * auto-approval.
     */
    public List<String> commercialBlockers(UUID id) {
        if (usesUnifiedPackages(id)) {
            var blockers = new ArrayList<String>();
            if (saleTermsServices.getObject().approvedFingerprint(id) == null)
                blockers.add("COMMERCIAL_CATALOG_SNAPSHOT_REQUIRED");
            if (isApprovedCabinOnly(id)) {
                if (approvedRoomRates(id).isEmpty()) blockers.add("CABIN_ROOM_RATE_NOT_APPROVED");
                return blockers;
            }
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM "CruisePlanPackageSelectionItem" WHERE cruise_id=?)
                    AND NOT EXISTS(
                        SELECT 1 FROM "CruisePlanPackageSelectionItem" x
                        JOIN "DepartureFarePackage" f ON f.offer_id=x.offer_id
                        JOIN "DepartureFarePackagePrice" p ON p.price_revision_id=x.price_revision_id
                        WHERE x.cruise_id=? AND (p.status<>'APPROVED' OR f.status<>'PUBLISHED'
                            OR f.template_version_id<>x.template_version_id
                            OR f.commercial_revision<>x.commercial_revision)
                    )
                    """, Boolean.class, id, id))) blockers.add("FARE_PLAN_PRICE_APPROVAL_REQUIRED");
            return blockers;
        }
        Boolean approved =
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"CruisePricingPolicy\" p WHERE cruise_id=?"
                            + " AND policy_number=(SELECT max(policy_number) FROM"
                            + " \"CruisePricingPolicy\" WHERE cruise_id=p.cruise_id) AND"
                            + " status='APPROVED' AND currency=(SELECT sale_currency FROM \"Cruise\" WHERE cruise_id=p.cruise_id) AND submitted_snapshot IS NOT"
                            + " NULL AND snapshot_hash IS NOT NULL AND reviewed_by IS NOT NULL AND"
                            + " approved_by=reviewed_by)",
                        Boolean.class,
                        id);
        return Boolean.TRUE.equals(approved)
                ? List.of()
                : List.of("PRICING_POLICY_APPROVAL_REQUIRED");
    }

    // Quote readback converts an expected sale rejection into the persisted quote's INVALIDATED view.
    @Transactional(readOnly = true, noRollbackFor = BusinessException.class)
    public void requireBookable(UUID id) {
        requireBookable(id, false);
    }

    @Transactional(readOnly = true, noRollbackFor = BusinessException.class)
    public void requireCabinOnlyBookable(UUID id) {
        requireBookable(id, true);
    }

    private void requireBookable(UUID id, boolean cabinOnly) {
        Map<String, Object> c = cruise(id, false);
        requireReady(id);
        var blockers = commercialBlockers(id);
        if (!blockers.isEmpty()) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    blockers.get(0),
                    "Điều kiện thương mại của chuyến chưa hoàn tất phê duyệt.");
        }
        boolean approvedCabinOnly = isApprovedCabinOnly(id);
        if (approvedCabinOnly && (!cabinOnly || !"CABIN_ONLY".equals(c.get("sale_scope")))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CABIN_ONLY_SCOPE_REQUIRED",
                    "Chuyến này cần mở bán đúng phạm vi phòng độc lập đã duyệt.");
        }
        if (!approvedCabinOnly && usesUnifiedPackages(id)) {
            boolean hasBookablePackage = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(
                        SELECT 1 FROM "CruisePlanPackageSelectionItem" x
                        JOIN "DepartureFarePackage" f ON f.offer_id=x.offer_id
                        JOIN "DepartureFarePackagePrice" p ON p.price_revision_id=x.price_revision_id
                        WHERE x.cruise_id=? AND f.cruise_id=x.cruise_id
                          AND f.status='PUBLISHED' AND f.sale_requested AND f.sale_enabled
                          AND p.status='APPROVED' AND p.offer_id=f.offer_id
                          AND p.template_version_id=f.template_version_id
                          AND p.offer_commercial_revision=f.commercial_revision
                          AND now() >= f.sales_start AND now() < f.sales_end
                    )
                    """, Boolean.class, id));
            if (!hasBookablePackage) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "FARE_PACKAGE_UNAVAILABLE",
                        "Chuyến khởi hành chưa có gói du thuyền nào sẵn sàng để mở bán.");
            }
        }
        if (c.get("opened_for_sale_at") == null
                || !"PUBLISHED".equals(c.get("status"))
                || c.get("stopped_at") != null
                || !isBookingWindowOpen(id)
                || !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"Itinerary\" WHERE cruise_id=? AND"
                                    + " status='OPEN_FOR_SALE')",
                                Boolean.class,
                                id)))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CRUISE_NOT_OPEN_FOR_SALE",
                    "Cruise is not currently bookable");
    }

    public Set<UUID> approvedOfferIds(UUID id) {
        if (!usesUnifiedPackages(id) || isApprovedCabinOnly(id) || !isPlanApproved(id) || !commercialBlockers(id).isEmpty())
            return Set.of();
        return packageSelections.getObject().selections(id).stream()
                .map(CruisePlanPackageSelectionService.Choice::offerId)
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isApprovedFareRevision(UUID cruiseId, UUID offerId, UUID priceId) {
        return approvedOfferIds(cruiseId).contains(offerId)
                && packageSelections.getObject().selections(cruiseId).stream()
                        .anyMatch(choice -> choice.offerId().equals(offerId)
                                && choice.priceRevisionId().equals(priceId));
    }

    public boolean isReady(UUID id) {
        return "READY".equals(get(id).readyStatus());
    }

    public void requireReady(UUID id) {
        if (!isReady(id))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "READY_CONFIRMATION_REQUIRED",
                    "Current persisted Ready required");
    }
}
