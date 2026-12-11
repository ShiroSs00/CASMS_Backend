package com.casms.historical;

import com.casms.ship.dto.PortWindowContract;
import com.casms.ship.dto.request.ShipOperationalProfile;
import com.casms.ship.enums.ItineraryType;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.DepartureChargeResolver;
import com.casms.ship.service.DepartureSaleTermsService;
import com.casms.ship.service.ShipTypeService;
import com.casms.trip.enums.TripDurationGroup;
import com.casms.trip.enums.TripStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * CASMS — Live-Linked In-Place Historical Reconstruction Service (12 COMPLETED cruises, 13 dossier tabs).
 * Repairs CASMS-HIST-2026-06-11 in place without creating duplicate cruises or resetting the database.
 */
@Slf4j
@Service
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalIntegrityRepairService {

    public static final String REPAIR_ID = "CASMS-HIST-2026-06-11-LIVE-RECONSTRUCTION-V1";
    private static final String PROVENANCE_TAG = "SYNTHETIC_HISTORICAL_RECONSTRUCTION:" + REPAIR_ID;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final JdbcTemplate jdbc;
    private final HistoricalImportConfig config;
    private final HistoricalImportJournal journal;
    private final ObjectMapper objectMapper;
    private final ShipTypeService shipTypeService;
    private final CruiseMainflowService cruiseMainflowService;
    private final DepartureChargeResolver departureChargeResolver;
    private final jakarta.persistence.EntityManager entityManager;
    private final PasswordEncoder passwordEncoder;

    public record RepairPlan(
            String repairId,
            String datasetId,
            String targetId,
            String commitSha,
            String manifestSha256,
            String budgetCsvSha256,
            String sqlGuardSha256,
            String beforeStateFingerprint,
            String nonHistoricalBaselineFingerprint,
            String repairPlanHash,
            Map<String, Long> preRepairFindings,
            List<String> blockers,
            boolean goForApply
    ) {}

    public record RepairApplySummary(
            String repairId,
            String datasetId,
            String repairPlanHash,
            boolean noop,
            Map<String, Long> actionCounts,
            String afterStateFingerprint
    ) {}

    public record RepairVerifyReport(
            String repairId,
            String datasetId,
            boolean passed,
            Map<String, Long> remainingFindings,
            Map<String, Object> financialReconciliation,
            List<String> failedChecks
    ) {}

    private record BudgetRow(
            String voyageKey, String category, String costKey, BigDecimal quantity,
            String unit, BigDecimal unitCostVnd, BigDecimal proposedBudgetVnd,
            String source, String note
    ) {}

    // =========================================================================
    // 1. READ-ONLY PLAN (FIX-05 row-content fingerprints + 3-artifact SHA-256)
    // =========================================================================
    @Transactional(readOnly = true)
    public RepairPlan buildRepairPlan(String datasetId) {
        List<String> blockers = new ArrayList<>();
        String manifestSha = hashConfiguredFile(config.getRepairOverlayPath(), config.getExpectedRepairOverlaySha256(), "manifest", blockers);
        String budgetSha = hashConfiguredFile(config.getRepairBudgetCsvPath(), config.getExpectedRepairBudgetCsvSha256(), "budget_csv", blockers);
        String sqlSha = hashConfiguredFile(config.getRepairSqlPath(), config.getExpectedRepairSqlSha256(), "repair_sql", blockers);

        long histCruises = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND c.status::text='COMPLETED'
                """, datasetId);
        if (histCruises != 12) {
            blockers.add("Expected 12 existing COMPLETED historical cruises in place, found " + histCruises);
        }

        String targetId = jdbc.query("""
                SELECT target_database_id FROM public.casms_target_identity LIMIT 1
                """, rs -> rs.next() ? rs.getString(1) : "UNPROVISIONED");
        String commitSha = config.getExpectedCommitSha() == null ? "DEV" : config.getExpectedCommitSha().trim();

        Map<String, Long> preFindings = collectDqFindings(datasetId);
        String beforeStateFp = computeDatasetRowFingerprint(datasetId);
        String nonHistFp = computeNonHistoricalRowFingerprint(datasetId);

        String planHash = HistoricalImportJournal.sha256(
                "repairId=" + REPAIR_ID
                        + "|datasetId=" + datasetId
                        + "|targetId=" + targetId
                        + "|commitSha=" + commitSha
                        + "|manifestSha=" + manifestSha
                        + "|budgetSha=" + budgetSha
                        + "|sqlSha=" + sqlSha
                        + "|beforeStateFp=" + beforeStateFp
                        + "|nonHistoricalFp=" + nonHistFp);

        return new RepairPlan(
                REPAIR_ID, datasetId, targetId, commitSha,
                manifestSha, budgetSha, sqlSha,
                beforeStateFp, nonHistFp, planHash,
                preFindings, blockers, blockers.isEmpty()
        );
    }

    // =========================================================================
    // 2. ATOMIC IN-PLACE APPLY + IN-TRANSACTION VERIFY (FIX-05)
    // =========================================================================
    @Transactional
    public RepairApplySummary applyRepair(RepairPlan plan, String actor) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Repair plan has blockers: " + plan.blockers());
        }
        String datasetId = plan.datasetId();
        ensureRepairJournalTable();

        // Idempotent NOOP check: if this exact repairId + manifest/budget/sql hashes already completed & verified
        long completedRuns = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.live_reconstruction_journal
                WHERE repair_id=? AND dataset_id=? AND step_key='COMPLETE_RECONSTRUCTION'
                  AND status='COMPLETED'
                  AND after_json->>'manifestSha256'=?
                  AND after_json->>'budgetCsvSha256'=?
                  AND after_json->>'sqlGuardSha256'=?
                """, REPAIR_ID, datasetId, plan.manifestSha256(), plan.budgetCsvSha256(), plan.sqlGuardSha256());
        if (completedRuns > 0) {
            RepairVerifyReport check = verifyRepair(datasetId);
            if (check.passed()) {
                log.info("In-place reconstruction {} already completed and verified — genuine NOOP.", REPAIR_ID);
                return new RepairApplySummary(REPAIR_ID, datasetId, plan.repairPlanHash(), true,
                        Map.of("noop", 1L), computeDatasetRowFingerprint(datasetId));
            }
        }

        // Load manifest + budget CSV once (verified against plan SHA-256)
        byte[] manifestBytes = readAndVerifyBytes(config.getRepairOverlayPath(), plan.manifestSha256(), "manifest");
        byte[] budgetBytes = readAndVerifyBytes(config.getRepairBudgetCsvPath(), plan.budgetCsvSha256(), "budget_csv");
        readAndVerifyBytes(config.getRepairSqlPath(), plan.sqlGuardSha256(), "repair_sql");

        JsonNode manifest;
        try {
            manifest = objectMapper.readTree(manifestBytes);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse scenario manifest JSON", e);
        }
        Map<String, List<BudgetRow>> budgetsByVoyage = parseBudgetCsv(new String(budgetBytes, StandardCharsets.UTF_8));
        Map<String, Long> counts = new LinkedHashMap<>();

        // Resolve real active company manager user IDs
        UUID crmUserId = resolveActiveUserByRole("CRUISE_MANAGER");
        UUID opsUserId = resolveActiveUserByRole("OPERATIONS_MANAGER");
        UUID shipUserId = resolveActiveUserByRole("SHIP_MANAGER");
        UUID asmUserId = resolveActiveUserByRole("ACTIVITY_SERVICE_MANAGER");
        UUID bookingUserId = resolveActiveUserByRole("BOOKING_AGENT");
        UUID financeUserId = resolveActiveUserByRole("FINANCE_OFFICER");
        UUID hrUserId = resolveActiveUserByRole("HR_MANAGER");

        // STEP A: Ensure active Employee profiles for the 6 company management/support accounts
        long empCreated = ensureCompanyManagerEmployees(
                Map.of(
                        "CRUISE_MANAGER", crmUserId,
                        "OPERATIONS_MANAGER", opsUserId,
                        "SHIP_MANAGER", shipUserId,
                        "ACTIVITY_SERVICE_MANAGER", asmUserId,
                        "BOOKING_AGENT", bookingUserId,
                        "FINANCE_OFFICER", financeUserId
                ), hrUserId, datasetId);
        counts.put("company_manager_employees_ensured", empCreated);

        // STEP B: Provision second Conquest vessel via real ShipTypeService.provisionForHistoricalReconstruction
        UUID cenLaViShipId = UUID.fromString("d70766e1-1922-47d2-9705-03286e7fefb3");
        UUID cenLaViModelId = UUID.fromString("b96b4105-89eb-4941-9b36-868db5634a75");
        UUID conquestTypeId = UUID.fromString(manifest.path("new_vessel_proposal").path("ship_type_id").asText());
        UUID ship2Id = ensureSecondVessel(datasetId, conquestTypeId, shipUserId, actor);
        UUID ship2ModelId = jdbc.queryForObject("""
                SELECT ship_model_id FROM public."ShipModel" WHERE ship_id=? AND status='READY' LIMIT 1
                """, UUID.class, ship2Id);
        counts.put("second_vessel_provisioned", 1L);

        // Ensure physical areas & POS terminals on BOTH ships (CenLaVi + OceVie Heritage)
        Map<String, UUID> ship1ActivityAreas = configureShipAreasAndPos(cenLaViShipId, cenLaViModelId, datasetId);
        Map<String, UUID> ship2ActivityAreas = configureShipAreasAndPos(ship2Id, ship2ModelId, datasetId);
        UUID ship1TerminalId = resolveEnabledPosTerminal(cenLaViShipId);
        UUID ship2TerminalId = resolveEnabledPosTerminal(ship2Id);
        Map<String, UUID> ship1ServiceAreas = resolveServiceAreasByRole(cenLaViShipId, cenLaViModelId);
        Map<String, UUID> ship2ServiceAreas = resolveServiceAreasByRole(ship2Id, ship2ModelId);
        ensureShipCabinMappings(cenLaViShipId, shipUserId);
        ensureShipCabinMappings(ship2Id, shipUserId);

        // STEP C: Segregated DEMO-only synthetic historical catalogs (effective 2026-06-01..2026-12-01, zero overlap with live Dec 4+)
        ensureSyntheticHistoricalTaxAndPortFees(manifest, datasetId);
        Map<String, UUID> simRegDocIds = ensureSyntheticHistoricalRegulations(opsUserId, datasetId);
        Map<String, UUID> simInsuranceSuppliers = ensureSyntheticHistoricalInsurancePlans(datasetId);
        Map<String, UUID> simSupplyOfferings = ensureSyntheticHistoricalSupplyContracts(manifest, opsUserId, datasetId);

        // STEP D: Reconstruct each of the 12 existing COMPLETED cruises IN PLACE
        long voyagesReconstructed = 0;
        long reviewsSnapshotted = 0;
        for (JsonNode v : manifest.path("voyages")) {
            String voyageKey = v.path("voyage_key").asText();
            UUID cruiseId = UUID.fromString(v.path("cruise_id").asText());
            boolean useShip2 = v.path("new_ship_provisioning_required").asBoolean(false);
            UUID targetShipId = useShip2 ? ship2Id : cenLaViShipId;
            UUID targetModelId = useShip2 ? ship2ModelId : cenLaViModelId;
            UUID targetTerminalId = useShip2 ? ship2TerminalId : ship1TerminalId;
            Map<String, UUID> actAreas = useShip2 ? ship2ActivityAreas : ship1ActivityAreas;
            Map<String, UUID> svcAreas = useShip2 ? ship2ServiceAreas : ship1ServiceAreas;

            // D1. Create/update scenario-specific Trip + TripScheduleVersion + TripPlanDay + TripPlanStop
            TripRouteRefs routeRefs = ensureScenarioTripVersion(v, opsUserId, crmUserId, datasetId);

            // D2. Remap ship & cabins atomically if assigned to Ship 2 (preserving exact cabin types & booking fares!)
            UUID currentShipId = jdbc.queryForObject("SELECT ship_id FROM public.\"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId);
            if (!targetShipId.equals(currentShipId)) {
                remapCruiseCabinsToShip(cruiseId, targetShipId);
            }

            // D3. Update Cruise in place (name, ship, source trip/version, scope, ports, actuals, commercial/guidance windows, private reg)
            updateCruiseInPlace(cruiseId, v, targetShipId, routeRefs, crmUserId, opsUserId);

            // D4. Rebuild Itinerary, ItineraryDay, CruiseStop, CruiseDestinationVisit from routeRefs
            Map<Integer, UUID> stopIdsByOrder = rebuildItineraryAndStops(cruiseId, v, routeRefs);
            UUID transitStopId = stopIdsByOrder.get(2);

            // D5. Pin StaffingShipModel, V3 StaffingRequest, CruiseStaff (managers + internal support), Handoffs, PreparationSections
            UUID staffingRequestId = reconstructStaffingAndGovernance(
                    cruiseId, v, targetShipId, targetModelId, targetTerminalId, svcAreas,
                    crmUserId, opsUserId, shipUserId, asmUserId, bookingUserId, financeUserId);

            // D6. Reconstruct Program: OperationalWindows, OnboardActivities (fix existing 32 + add 2 free), ShoreExcursion + TourGroup, SupplyAssignments, POS Menu
            reconstructProgramSupplyAndPos(
                    cruiseId, v, targetShipId, targetModelId, targetTerminalId,
                    transitStopId, staffingRequestId, actAreas, svcAreas, simSupplyOfferings,
                    crmUserId, asmUserId, datasetId);

            // D7. Reconstruct Commercial Tab 10: FarePackages, Prices, Benefits, PackageSelection, RoomPriceProposals, DepartureSaleTerms
            reconstructCommercialAndPackages(cruiseId, v, targetShipId, crmUserId, opsUserId, financeUserId);

            // D8. Reconstruct Insurance Tab 5: CruiseInsuranceSelection (CONFIRMED, BASELINE)
            reconstructInsurance(cruiseId, v, simInsuranceSuppliers, financeUserId);

            // D9. Reconstruct Regulations Tab 12: CruiseRegulationDocument (3 pinned synthetic historical docs)
            reconstructRegulations(cruiseId, simRegDocIds);

            // D10. Reconstruct Guidance Tab 11: GuidanceSession (3-5 groups of 100) + GuidanceSessionParticipant
            reconstructGuidanceSessions(cruiseId, v, bookingUserId);

            // D11. Reconstruct Economics Tab 2: 10-category CruiseCostLine (preserving existing WORKFORCE lines!) + CruiseOperatingBudgetReview
            reconstructEconomics(cruiseId, v, routeRefs.versionId(), budgetsByVoyage.getOrDefault(voyageKey, List.of()), crmUserId, opsUserId);

            // D12. Reconstruct Tab 13: Canonical CruisePlanReview snapshot + fingerprint + CruisePlanEvent history
            // MUST run LAST after all 12 tabs are reconstructed!
            String canonicalSnapshot = cruiseMainflowService.planSnapshotForArchival(cruiseId);
            String canonicalFingerprint = cruiseMainflowService.snapshotFingerprint(canonicalSnapshot);
            persistCanonicalPlanReviewAndEvents(cruiseId, v, canonicalSnapshot, canonicalFingerprint, crmUserId, opsUserId);

            voyagesReconstructed++;
            reviewsSnapshotted++;
        }
        counts.put("voyages_reconstructed", voyagesReconstructed);
        counts.put("canonical_reviews_snapshotted", reviewsSnapshotted);

        // STEP E: Mandatory IN-TRANSACTION VERIFY before commit (FIX-05)!
        RepairVerifyReport verifyReport = verifyRepair(datasetId);
        if (!verifyReport.passed()) {
            throw new IllegalStateException("IN-TRANSACTION VERIFY FAILED — ROLLING BACK: " + verifyReport.failedChecks());
        }

        // Record immutable completion checkpoint in repair_journal
        String afterStateFp = computeDatasetRowFingerprint(datasetId);
        jdbc.update("""
                INSERT INTO casms_history_input.live_reconstruction_journal(
                    repair_id, dataset_id, step_key, entity_type, source_key, domain_id,
                    status, actor, before_json, after_json, applied_at
                ) VALUES (?,?, 'COMPLETE_RECONSTRUCTION', 'DATASET', ?, NULL, 'COMPLETED', ?, ?::jsonb, ?::jsonb, NOW())
                ON CONFLICT (repair_id, dataset_id, step_key, entity_type, source_key)
                DO UPDATE SET status='COMPLETED', actor=EXCLUDED.actor, after_json=EXCLUDED.after_json, applied_at=NOW()
                """,
                REPAIR_ID, datasetId, datasetId, actor,
                toJson(Map.of("beforeStateFingerprint", plan.beforeStateFingerprint())),
                toJson(Map.of(
                        "repairPlanHash", plan.repairPlanHash(),
                        "manifestSha256", plan.manifestSha256(),
                        "budgetCsvSha256", plan.budgetCsvSha256(),
                        "sqlGuardSha256", plan.sqlGuardSha256(),
                        "afterStateFingerprint", afterStateFp,
                        "voyagesReconstructed", voyagesReconstructed
                )));

        return new RepairApplySummary(REPAIR_ID, datasetId, plan.repairPlanHash(), false, counts, afterStateFp);
    }

    // =========================================================================
    // 3. COMPREHENSIVE 13-TAB & FINANCIAL VERIFICATION (NO FALSE GREEN)
    // =========================================================================
    @Transactional(readOnly = true)
    public RepairVerifyReport verifyRepair(String datasetId) {
        Map<String, Long> findings = collectDqFindings(datasetId);
        List<String> failed = new ArrayList<>();
        for (var e : findings.entrySet()) {
            if (e.getValue() > 0) {
                failed.add(e.getKey() + "=" + e.getValue());
            }
        }

        // Canonical financial baseline MUST remain exact
        BigDecimal grossFare = jdbc.queryForObject("""
                SELECT COALESCE(SUM(b.agreed_fare_amount), 0)
                FROM casms_history_input.import_journal j
                JOIN public."Booking" b ON b.booking_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND b.booking_status='Confirmed'
                """, BigDecimal.class, datasetId);
        BigDecimal onboardNet = jdbc.queryForObject("""
                SELECT COALESCE(SUM(CASE WHEN t.transaction_type='CHARGE' THEN t.amount ELSE -t.amount END), 0)
                FROM casms_history_input.import_journal j
                JOIN public."OnboardTransaction" t ON t.transaction_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ONBOARD_TX'
                """, BigDecimal.class, datasetId);
        BigDecimal wfCost = jdbc.queryForObject("""
                SELECT COALESCE(SUM(cl.estimated_vnd), 0)
                FROM casms_history_input.import_journal j
                JOIN public."CruiseCostLine" cl ON cl.cost_line_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='WORKFORCE_COST_LINE'
                """, BigDecimal.class, datasetId);

        if (grossFare == null || grossFare.compareTo(new BigDecimal("7068000000")) != 0) {
            failed.add("GROSS_FARE_MISMATCH=" + grossFare);
        }
        if (onboardNet == null || onboardNet.compareTo(new BigDecimal("214495000")) != 0) {
            failed.add("ONBOARD_NET_MISMATCH=" + onboardNet);
        }
        if (wfCost == null || wfCost.compareTo(new BigDecimal("1160800000")) != 0) {
            failed.add("WORKFORCE_COST_MISMATCH=" + wfCost);
        }

        // Route diversity check: must have >= 4 distinct route signatures (we have 12!)
        long distinctRoutes = queryLong("""
                SELECT COUNT(DISTINCT dp.port_code || '>' ||
                    COALESCE((SELECT string_agg(p.port_code, '>' ORDER BY s.stop_order)
                              FROM public."CruiseStop" s JOIN public."Itinerary" i USING(itinerary_id)
                              JOIN public."Port" p USING(port_id)
                              WHERE i.cruise_id=c.cruise_id AND s.status NOT IN ('OMITTED','SUBSTITUTED')), '') || '>' || rp.port_code)
                FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                JOIN public."Port" dp ON dp.port_id = c.departure_port_id
                JOIN public."Port" rp ON rp.port_id = c.return_port_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                """, datasetId);
        if (distinctRoutes < 4) {
            failed.add("INSUFFICIENT_ROUTE_DIVERSITY=" + distinctRoutes);
        }

        // Multi-vessel check: must use 2 distinct Conquest ships
        long distinctShips = queryLong("""
                SELECT COUNT(DISTINCT c.ship_id)
                FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                """, datasetId);
        if (distinctShips < 2) {
            failed.add("INSUFFICIENT_SHIP_DIVERSITY=" + distinctShips);
        }

        Map<String, Object> fin = new LinkedHashMap<>();
        fin.put("confirmedGrossFareVnd", grossFare);
        fin.put("onboardNetOfVoidVnd", onboardNet);
        fin.put("workforceCostVnd", wfCost);
        fin.put("distinctRoutes", distinctRoutes);
        fin.put("distinctShips", distinctShips);

        return new RepairVerifyReport(REPAIR_ID, datasetId, failed.isEmpty(), findings, fin, failed);
    }

    public Map<String, Long> collectDqFindings(String datasetId) {
        Map<String, Long> f = new LinkedHashMap<>();

        // Tab 1 (Summary): source trip/version, scope, actual departure/return, completed status
        f.put("TAB01_missing_source_or_scope_or_actuals", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (c.source_trip_id IS NULL OR c.source_version_id IS NULL
                       OR c.planned_scope IS NULL OR c.actual_departure_datetime IS NULL
                       OR c.actual_return_datetime IS NULL OR c.status::text <> 'COMPLETED'
                       OR c.preparation_coordinator_id IS NULL)
                """, datasetId));

        // Tab 2 (Economics): all 12 voyages have >= 10 cost categories & APPROVED budget review
        f.put("TAB02_missing_economics_or_budget_review", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (
                    (SELECT COUNT(DISTINCT cl.category) FROM public."CruiseCostLine" cl
                     WHERE cl.cruise_id = j.domain_id AND cl.status = 'APPROVED') < 10
                    OR NOT EXISTS (SELECT 1 FROM public."CruiseOperatingBudgetReview" br
                                   WHERE br.cruise_id = j.domain_id AND br.status = 'APPROVED')
                  )
                """, datasetId));

        // Tab 3 (Workforce & Progress): V3 OPS_APPROVED StaffingRequest, 4 CONFIRMED prep sections, 2 COMPLETED handoffs
        f.put("TAB03_missing_v3_staffing_or_sections_or_handoffs", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (
                    NOT EXISTS (SELECT 1 FROM public."StaffingRequest" sr
                                WHERE sr.cruise_id = j.domain_id AND sr.workflow_version='V3' AND sr.status='OPS_APPROVED')
                    OR (SELECT COUNT(*) FROM public."CruisePreparationSection" ps
                        WHERE ps.cruise_id = j.domain_id AND ps.status='CONFIRMED') < 4
                    OR (SELECT COUNT(*) FROM public."CruiseWorkHandoff" wh
                        WHERE wh.cruise_id = j.domain_id AND wh.status='COMPLETED') < 2
                  )
                """, datasetId));

        // Tab 4 (Supply): confirmed supply assignments for services, activities, excursions, workforce
        f.put("TAB04_missing_confirmed_supply", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (SELECT COUNT(*) FROM public."CruiseSupplyAssignment" csa
                       WHERE csa.cruise_id = j.domain_id AND csa.status = 'CONFIRMED') < 6
                """, datasetId));

        // Tab 5 (Insurance): CONFIRMED BASELINE CruiseInsuranceSelection
        f.put("TAB05_missing_confirmed_insurance", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND NOT EXISTS (SELECT 1 FROM public."CruiseInsuranceSelection" ins
                                  WHERE ins.cruise_id = j.domain_id AND ins.status='CONFIRMED' AND ins.coverage_kind='BASELINE')
                """, datasetId));

        // Tab 6 (Placement & POS): exact StaffingShipModel + zero ACTIVITY_AREA_MODEL_MISMATCH
        f.put("TAB06_activity_area_model_mismatch", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                JOIN public."OnboardActivity" a ON a.cruise_id = c.cruise_id AND NOT a.catalog_entry AND a.status <> 'CANCELLED'
                LEFT JOIN public."StaffingShipModel" m ON m.cruise_id = c.cruise_id
                LEFT JOIN public."ShipModelObject" o ON o.ship_model_object_id = a.area_object_id
                LEFT JOIN public."Deck" d ON d.deck_id = o.deck_id
                LEFT JOIN public."ShipModel" sm ON sm.ship_model_id = o.ship_model_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (m.ship_model_id IS NULL OR m.ship_id IS DISTINCT FROM c.ship_id
                       OR o.ship_model_id IS DISTINCT FROM m.ship_model_id
                       OR d.ship_id IS DISTINCT FROM c.ship_id
                       OR sm.status IS DISTINCT FROM 'READY'
                       OR o.object_type IS DISTINCT FROM 'FACILITY'
                       OR o.area_usage IS DISTINCT FROM 'ACTIVITY_SPACE'
                       OR o.cabin_id IS NOT NULL)
                """, datasetId));

        // Tab 7 (Schedule): 3 source-linked stops + 1 destination visit + valid stop times
        f.put("TAB07_schedule_or_destination_visit_defect", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                JOIN public."Itinerary" i ON i.cruise_id = c.cruise_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (
                    (SELECT COUNT(*) FROM public."CruiseStop" s
                     JOIN public."TripPlanStop" ts ON ts.stop_id = s.source_stop_id
                     WHERE s.itinerary_id = i.itinerary_id AND ts.version_id = c.source_version_id
                       AND ts.port_id = s.port_id AND s.planned_departure > s.planned_arrival) < 3
                    OR NOT EXISTS (SELECT 1 FROM public."CruiseDestinationVisit" v
                                   JOIN public."CruiseStop" s ON s.cruise_stop_id = v.cruise_stop_id
                                   WHERE s.itinerary_id = i.itinerary_id)
                  )
                """, datasetId));

        // Tab 8 (Program): operational windows, completed onboard activities, shore excursions linked to stop+destination
        f.put("TAB08_program_or_excursion_defect", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Itinerary" i ON i.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (
                    (SELECT COUNT(*) FROM public."CruiseServiceOperationalWindow" ow
                     WHERE ow.cruise_id = j.domain_id AND ow.status='ACTIVE') < 5
                    OR NOT EXISTS (SELECT 1 FROM public."ShoreExcursion" e
                                   JOIN public."CruiseStop" s ON s.cruise_stop_id = e.cruise_stop_id
                                   JOIN public."CruiseDestinationVisit" v ON v.cruise_stop_id = s.cruise_stop_id AND v.destination_id = e.destination_id
                                   WHERE s.itinerary_id = i.itinerary_id AND e.status <> 'CANCELLED')
                  )
                """, datasetId));

        // Tab 9 (Menu & Prices): zero POS menu cost=sale fallback
        f.put("TAB09_pos_menu_cost_mismatch", queryLong("""
                SELECT COUNT(*) FROM public."CruiseSupplierMenuItem" cmi
                JOIN public."CruiseSupplyAssignment" csa ON csa.assignment_id = cmi.supply_assignment_id
                JOIN casms_history_input.import_journal jc ON jc.dataset_id=? AND jc.entity_type='CRUISE' AND jc.domain_id=csa.cruise_id
                WHERE cmi.unit_cost_snapshot_vnd <= 0 OR cmi.unit_cost_snapshot_vnd >= cmi.proposed_sale_amount_vnd
                """, datasetId));

        // Tab 10 (Packages, Room Rates & Fees): DepartureFarePackage, SelectionItems, RoomPriceProposal, APPROVED DepartureSaleTerms
        f.put("TAB10_missing_fare_packages_or_sale_terms", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (
                    (SELECT COUNT(*) FROM public."DepartureFarePackage" dfp
                     WHERE dfp.cruise_id = j.domain_id AND dfp.status='PUBLISHED') < 4
                    OR (SELECT COUNT(*) FROM public."CruisePlanPackageSelectionItem" psi
                        WHERE psi.cruise_id = j.domain_id) < 4
                    OR NOT EXISTS (SELECT 1 FROM public."DepartureSaleTerms" dst
                                   WHERE dst.cruise_id = j.domain_id AND dst.status='APPROVED' AND dst.catalog_snapshot IS NOT NULL)
                  )
                """, datasetId));

        // Tab 11 (Booking & Guidance): chronological windows + >= 3 GuidanceSession rows
        f.put("TAB11_missing_booking_or_guidance_sessions", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (
                    c.booking_opens_at IS NULL OR c.booking_closes_at IS NULL
                    OR c.guidance_opens_at IS NULL OR c.guidance_closes_at IS NULL
                    OR NOT (c.booking_opens_at < c.booking_closes_at AND c.booking_closes_at <= c.guidance_opens_at
                            AND c.guidance_opens_at < c.guidance_closes_at AND c.guidance_closes_at <= c.departure_datetime)
                    OR (SELECT COUNT(*) FROM public."GuidanceSession" gs WHERE gs.cruise_id = c.cruise_id) < 3
                  )
                """, datasetId));

        // Tab 12 (Regulations): 3 pinned CruiseRegulationDocument rows
        f.put("TAB12_missing_pinned_regulation_documents", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (SELECT COUNT(*) FROM public."CruiseRegulationDocument" rd WHERE rd.cruise_id = j.domain_id) < 3
                """, datasetId));

        // Tab 13 (Review History): APPROVED CruisePlanReview with non-empty snapshot, fingerprint, and SUBMIT/APPROVE events
        f.put("TAB13_missing_canonical_review_snapshot", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                LEFT JOIN public."CruisePlanReview" r ON r.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND (r.status IS DISTINCT FROM 'APPROVED'
                       OR r.snapshot IS NULL OR r.snapshot = '{}'::jsonb
                       OR r.fingerprint IS NULL OR length(r.fingerprint) < 64
                       OR NOT jsonb_exists(r.snapshot, 'roomRatesV3')
                       OR NOT jsonb_exists(r.snapshot, 'regulationDocumentsSnapshot')
                       OR NOT jsonb_exists(r.snapshot, 'stops')
                       OR NOT EXISTS (SELECT 1 FROM public."CruisePlanEvent" e WHERE e.cruise_id=j.domain_id AND e.action='SUBMIT'))
                """, datasetId));

        // Invoices & open duties sanity
        f.put("FIN_invoices_without_lines_or_mismatch", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN public."Invoice" i ON i.invoice_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INVOICE'
                  AND (NOT EXISTS (SELECT 1 FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id)
                       OR COALESCE((SELECT SUM(il.total_amount_snapshot) FROM public."InvoiceLine" il WHERE il.invoice_id = i.invoice_id), 0) <> i.snapshot_total_amount)
                """, datasetId));

        f.put("OPS_open_activities_or_duties_on_completed_cruise", queryLong("""
                SELECT (
                    (SELECT COUNT(*) FROM public."OnboardActivity" a
                     JOIN casms_history_input.import_journal jc ON jc.dataset_id=? AND jc.entity_type='CRUISE' AND jc.domain_id=a.cruise_id
                     WHERE NOT a.catalog_entry AND a.status NOT IN ('COMPLETED','CANCELLED'))
                    +
                    (SELECT COUNT(*) FROM public."CruiseStaffDuty" d
                     JOIN public."CruiseStaff" cs ON cs.cruise_staff_id = d.cruise_staff_id
                     JOIN casms_history_input.import_journal jc ON jc.dataset_id=? AND jc.entity_type='CRUISE' AND jc.domain_id=cs.cruise_id
                     WHERE d.ended_at IS NULL)
                )
                """, datasetId, datasetId));

        // HF-04: Canonical Trip enums & canonical CruiseStop.port_window_evidence check
        f.put("HF04_invalid_trip_enums_or_stop_evidence", queryLong("""
                SELECT (
                    (SELECT COUNT(*) FROM public."Trip"
                     WHERE duration_group NOT IN ('SHORT','LONG')
                        OR (trip_type IS NOT NULL AND trip_type NOT IN ('ROUND_TRIP','ONE_WAY'))
                        OR status NOT IN ('DRAFT','READY','ARCHIVED'))
                    +
                    (SELECT COUNT(*) FROM public."CruiseStop" s
                     WHERE s.port_window_evidence IS NOT NULL
                       AND EXISTS (
                           SELECT 1 FROM jsonb_array_elements(s.port_window_evidence) el
                           WHERE jsonb_exists(el, 'purpose') OR jsonb_exists(el, 'portCode') OR jsonb_exists(el, 'source')
                       ))
                )
                """));

        // Ownership & POS security gates
        f.put("OWN_active_internal_captain_or_tour_guide", queryLong("""
                SELECT COUNT(*) FROM public."CruiseStaff"
                WHERE status='ACTIVE' AND upper(role_in_cruise) IN ('CAPTAIN','TOUR_GUIDE')
                """));
        f.put("OWN_ship_crew_captain_coverage_mismatch", queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                  AND COALESCE((
                      SELECT SUM(COALESCE((csa.workforce_role_counts_snapshot->>'CAPTAIN')::int, 0) * COALESCE(csa.workforce_ordered_quantity, 1))
                      FROM public."CruiseSupplyAssignment" csa
                      WHERE csa.cruise_id = j.domain_id AND csa.status = 'CONFIRMED'
                        AND csa.workforce_group_snapshot = 'SHIP_CREW'
                  ), 0) <> 1
                """, datasetId));
        f.put("SEC_pos_terminal_noop_secret", queryLong("""
                SELECT COUNT(*) FROM public."PosTerminal" WHERE secret_hash LIKE '{noop}%'
                """));

        return f;
    }

    // =========================================================================
    // FIX-05: ROW-CONTENT FINGERPRINTS (NOT COUNTS!)
    // =========================================================================
    public String computeNonHistoricalBaselineFingerprint(String datasetId) {
        return computeNonHistoricalRowFingerprint(datasetId);
    }

    private String computeNonHistoricalRowFingerprint(String datasetId) {
        String nonHistCruises = jdbc.queryForObject("""
                SELECT COALESCE(string_agg(
                    c.cruise_id::text || ':' || COALESCE(c.cruise_code,'') || ':' || COALESCE(c.status::text,'') || ':' || COALESCE(c.ship_id::text,''),
                    '|' ORDER BY c.cruise_id
                ), 'NONE')
                FROM public."Cruise" c
                WHERE NOT EXISTS (
                    SELECT 1 FROM casms_history_input.import_journal j
                    WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND j.domain_id=c.cruise_id
                )
                """, String.class, datasetId);
        String nonHistBookings = jdbc.queryForObject("""
                SELECT COALESCE(string_agg(
                    b.booking_id::text || ':' || COALESCE(b.booking_status,'') || ':' || COALESCE(b.agreed_fare_amount::text,'0'),
                    '|' ORDER BY b.booking_id
                ), 'NONE')
                FROM public."Booking" b
                WHERE NOT EXISTS (
                    SELECT 1 FROM casms_history_input.import_journal j
                    WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND j.domain_id=b.booking_id
                )
                """, String.class, datasetId);
        return HistoricalImportJournal.sha256("nonHistCruises=" + nonHistCruises + "|nonHistBookings=" + nonHistBookings);
    }

    private String computeDatasetRowFingerprint(String datasetId) {
        String cruiseRows = jdbc.queryForObject("""
                SELECT COALESCE(string_agg(
                    j.source_key || ':' || c.cruise_id::text || ':' || COALESCE(c.ship_id::text,'')
                    || ':' || COALESCE(c.source_version_id::text,'')
                    || ':' || COALESCE(c.planned_scope,'')
                    || ':' || COALESCE(r.fingerprint,'NONE'),
                    '|' ORDER BY j.source_key
                ), 'NONE')
                FROM casms_history_input.import_journal j
                JOIN public."Cruise" c ON c.cruise_id = j.domain_id
                LEFT JOIN public."CruisePlanReview" r ON r.cruise_id = c.cruise_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                """, String.class, datasetId);
        return HistoricalImportJournal.sha256("dataset=" + datasetId + "|rows=" + cruiseRows + "|dq=" + collectDqFindings(datasetId));
    }

    // =========================================================================
    // STEP A–D DOMAIN MATERIALIZATION HELPERS
    // =========================================================================
    private UUID resolveActiveUserByRole(String role) {
        return jdbc.queryForObject("""
                SELECT u.user_id FROM public."User" u
                JOIN public."UserRole" ur ON ur.user_id = u.user_id
                WHERE u.status::text = 'ACTIVE' AND ur.role::text = ?
                  AND NOT EXISTS (SELECT 1 FROM public."UserRole" a WHERE a.user_id = u.user_id AND a.role::text = 'ADMIN')
                ORDER BY u.username ASC LIMIT 1
                """, UUID.class, role);
    }

    private long ensureCompanyManagerEmployees(Map<String, UUID> roleUsers, UUID hrUserId, String datasetId) {
        long created = 0;
        for (var e : roleUsers.entrySet()) {
            String role = e.getKey();
            UUID userId = e.getValue();
            long exists = queryLong("SELECT COUNT(*) FROM public.\"Employee\" WHERE user_id=? AND status='ACTIVE'", userId);
            if (exists == 0) {
                String username = jdbc.queryForObject("SELECT username FROM public.\"User\" WHERE user_id=?", String.class, userId);
                String fullName = username + " (" + role + ")";
                String empCode = "EMP-SYN-" + role.substring(0, Math.min(4, role.length())) + "-" + username.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
                if (empCode.length() > 30) empCode = empCode.substring(0, 30);
                UUID empId = deterministicUuid("EMPLOYEE:" + datasetId + ":" + userId);
                jdbc.update("""
                        INSERT INTO public."Employee"(
                            employee_id, user_id, employee_code, full_name, department, position,
                            status, created_by, created_at, updated_at, captain_profile_verified
                        ) VALUES (?,?,?,?, 'Operations', ?, 'ACTIVE', ?, NOW(), NOW(), false)
                        ON CONFLICT (user_id) DO UPDATE SET status='ACTIVE', updated_at=NOW()
                        """, empId, userId, empCode, fullName, role, hrUserId);
                created++;
            }
        }
        return created;
    }

    private UUID ensureSecondVessel(String datasetId, UUID conquestTypeId, UUID shipManagerId, String actor) {
        List<UUID> existing = jdbc.query("""
                SELECT domain_id FROM casms_history_input.live_reconstruction_journal
                WHERE repair_id=? AND dataset_id=? AND step_key='PROVISION_SHIP_02' AND entity_type='SHIP' AND source_key='HIST-SHIP-02-PROVISION'
                """, (rs, i) -> rs.getObject(1, UUID.class), REPAIR_ID, datasetId);
        if (!existing.isEmpty()) {
            UUID id = existing.getFirst();
            if (queryLong("SELECT COUNT(*) FROM public.\"Ship\" WHERE ship_id=?", id) > 0) {
                return id;
            }
        }
        // Check if already provisioned by name in a prior run
        List<UUID> byName = jdbc.query("""
                SELECT ship_id FROM public."Ship" WHERE ship_name='OceVie Heritage' AND ship_type_id=? LIMIT 1
                """, (rs, i) -> rs.getObject(1, UUID.class), conquestTypeId);
        UUID ship2Id;
        if (!byName.isEmpty()) {
            ship2Id = byName.getFirst();
        } else {
            // Provision via REAL domain ShipTypeService.provisionForHistoricalReconstruction!
            ShipOperationalProfile profile = new ShipOperationalProfile(
                    "SYN-CONQUEST-02",
                    "9900007", // valid IMO checksum: (9*7+9*6)%10 = 7
                    "CASMS Synthetic Fleet Yard (Demo)",
                    "VN",
                    2024,
                    LocalDate.of(2024, 6, 1),
                    "VN",
                    "VN-SYN-HIST-02",
                    "VR-SYNTHETIC-DEMO",
                    LocalDate.of(2026, 1, 15),
                    LocalDate.of(2028, 1, 15),
                    List.of("SYN-CERT-HIST-SHIP-02"),
                    List.of("SYN-WARR-HIST-SHIP-02"),
                    List.of("SYN-MAINT-HIST-SHIP-02")
            );
            var response = shipTypeService.provisionForHistoricalReconstruction(
                    conquestTypeId, "OceVie Heritage", profile, actor, shipManagerId);
            entityManager.flush();
            ship2Id = response.getShipId();
        }
        jdbc.update("""
                INSERT INTO casms_history_input.live_reconstruction_journal(
                    repair_id, dataset_id, step_key, entity_type, source_key, domain_id, status, actor, applied_at
                ) VALUES (?,?, 'PROVISION_SHIP_02', 'SHIP', 'HIST-SHIP-02-PROVISION', ?, 'COMPLETED', ?, NOW())
                ON CONFLICT (repair_id, dataset_id, step_key, entity_type, source_key)
                DO UPDATE SET domain_id=EXCLUDED.domain_id, status='COMPLETED', applied_at=NOW()
                """, REPAIR_ID, datasetId, ship2Id, actor);
        return ship2Id;
    }

    private Map<String, UUID> configureShipAreasAndPos(UUID shipId, UUID modelId, String datasetId) {
        // HF-04 / R07: Determine whether this ship is shared with any non-historical cruise (e.g., live CenLaVi).
        // Never mutate ShipModelObject.area_usage, AreaServiceAssignment, or PosTerminalArea on shared live ships.
        boolean sharedLiveShip = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM public."Cruise" oc
                    WHERE oc.ship_id = ?
                      AND NOT EXISTS (
                          SELECT 1 FROM casms_history_input.import_journal j
                          WHERE j.dataset_id = ? AND j.entity_type = 'CRUISE' AND j.domain_id = oc.cruise_id
                      )
                )
                """, Boolean.class, shipId, datasetId));

        // 1. Valid ACTIVITY_SPACE facility names (never restrooms, stores, or bars!)
        Map<String, String> activityNameByRole = Map.of(
                "GAMES_LOUNGE", "D02 Games Lounge 07",
                "ARTISTS_LOBBY", "The Artists Lobby",
                "PASSENGER_LOUNGE", "D01 Passenger Lounge 01"
        );
        Map<String, UUID> actAreas = new LinkedHashMap<>();
        for (var e : activityNameByRole.entrySet()) {
            UUID objId = jdbc.query("""
                    SELECT ship_model_object_id FROM public."ShipModelObject"
                    WHERE ship_model_id=? AND object_type='FACILITY' AND cabin_id IS NULL
                      AND lower(display_name) = lower(?)
                    LIMIT 1
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, modelId, e.getValue());
            if (objId == null) {
                throw new IllegalStateException("Missing activity area facility '" + e.getValue() + "' on model " + modelId);
            }
            if (!sharedLiveShip) {
                jdbc.update("""
                        UPDATE public."ShipModelObject" SET area_usage='ACTIVITY_SPACE'
                        WHERE ship_model_object_id=? AND area_usage IS DISTINCT FROM 'ACTIVITY_SPACE'
                        """, objId);
                jdbc.update("""
                        UPDATE public."AreaServiceAssignment" asa SET enabled=false
                        WHERE asa.area_object_id=? AND asa.enabled
                        """, objId);
                jdbc.update("""
                        UPDATE public."PosTerminalArea" pta SET enabled=false
                        WHERE pta.area_object_id=? AND pta.enabled
                        """, objId);
            }
            actAreas.put(e.getKey(), objId);
        }

        // 2. Service areas (Restaurant, Bar, Cafe, Guest Services)
        Map<String, UUID> svcAreas = resolveServiceAreasByRole(shipId, modelId);
        if (!sharedLiveShip) {
            for (UUID areaId : svcAreas.values()) {
                jdbc.update("""
                        UPDATE public."ShipModelObject" SET area_usage='SERVICE'
                        WHERE ship_model_object_id=? AND area_usage = 'OTHER'
                        """, areaId);
            }
        }

        // 3. HF-03 / R07: Never create an enabled runtime PosTerminal with weak/noop credentials for historical reconstruction.
        // If no existing PosTerminal is present on a dedicated historical ship, insert a disabled terminal with a random
        // non-recoverable PasswordEncoder-encoded secret and never auto re-enable on conflict.
        UUID terminalId = resolveEnabledPosTerminal(shipId);
        if (terminalId == null && !sharedLiveShip) {
            terminalId = deterministicUuid("POS_TERMINAL:" + datasetId + ":" + shipId);
            UUID diningArea = svcAreas.get("DINING");
            String shipCode = jdbc.queryForObject("SELECT ship_code FROM public.\"Ship\" WHERE ship_id=?", String.class, shipId);
            byte[] randomBytes = new byte[32];
            new SecureRandom().nextBytes(randomBytes);
            String encodedSecret = passwordEncoder.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes));
            jdbc.update("""
                    INSERT INTO public."PosTerminal"(
                        terminal_id, ship_id, area_object_id, terminal_code, terminal_name,
                        secret_hash, permissions, enabled
                    ) VALUES (?,?,?,?,?, ?, ARRAY['SERVICE_READ','SERVICE_REQUEST_READ','SERVICE_REQUEST_ASSIGN','SERVICE_REQUEST_EXECUTE','SERVICE_SALE'], false)
                    ON CONFLICT (terminal_id) DO NOTHING
                    """, terminalId, shipId, diningArea, "HIST-POS-" + shipCode + "-01", "POS Lịch sử " + shipCode, encodedSecret);
        }
        if (terminalId != null && !sharedLiveShip) {
            for (UUID areaId : svcAreas.values()) {
                jdbc.update("""
                        INSERT INTO public."PosTerminalArea"(terminal_id, area_object_id, enabled)
                        VALUES (?,?, false)
                        ON CONFLICT (terminal_id, area_object_id) DO NOTHING
                        """, terminalId, areaId);
            }
        }
        return actAreas;
    }

    private Map<String, UUID> resolveServiceAreasByRole(UUID shipId, UUID modelId) {
        Map<String, String> svcNameByRole = Map.of(
                "DINING", "Restaurant Cezanne & Grand Buffet",
                "BAR", "Alchemy Bar",
                "CAFE", "Internet Cafe",
                "RECEPTION", "Artists Lobby & Guest Services"
        );
        Map<String, UUID> result = new LinkedHashMap<>();
        for (var e : svcNameByRole.entrySet()) {
            UUID objId = jdbc.query("""
                    SELECT ship_model_object_id FROM public."ShipModelObject"
                    WHERE ship_model_id=? AND object_type='FACILITY' AND cabin_id IS NULL
                      AND lower(display_name) = lower(?)
                    LIMIT 1
                    """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, modelId, e.getValue());
            if (objId != null) {
                result.put(e.getKey(), objId);
            }
        }
        return result;
    }

    private UUID resolveEnabledPosTerminal(UUID shipId) {
        return jdbc.query("""
                SELECT terminal_id FROM public."PosTerminal"
                WHERE ship_id=? AND enabled ORDER BY terminal_code LIMIT 1
                """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, shipId);
    }

    private void ensureShipCabinMappings(UUID shipId, UUID shipManagerId) {
        long existing = queryLong("SELECT COUNT(*) FROM public.\"ShipCruisePackageCabinMapping\" WHERE ship_id=?", shipId);
        if (existing > 0) return;
        UUID mappingId = deterministicUuid("CABIN_MAPPING:" + shipId);
        String fp = HistoricalImportJournal.sha256("SHIP_CABINS:" + shipId);
        jdbc.update("""
                INSERT INTO public."ShipCruisePackageCabinMapping"(
                    mapping_id, ship_id, mapping_revision, structure_fingerprint, confirmed_by, confirmed_at
                ) VALUES (?,?, 1, ?, ?, NOW())
                ON CONFLICT DO NOTHING
                """, mappingId, shipId, fp, shipManagerId);
        jdbc.update("""
                INSERT INTO public."ShipCruisePackageCabinMappingItem"(mapping_id, logical_category_id, cabin_id, cabin_id_snapshot)
                SELECT ?, lc.logical_category_id, c.cabin_id, c.cabin_id
                FROM public."Cabin" c
                JOIN public."CruisePackageLogicalCategory" lc ON lc.source_cabin_type = c.cabin_type
                WHERE c.ship_id = ?
                ON CONFLICT DO NOTHING
                """, mappingId, shipId);
    }

    private void remapCruiseCabinsToShip(UUID cruiseId, UUID targetShipId) {
        // 1-to-1 deterministic remap of CabinAssignment by exact cabin_type + cabin_number (zero repricing!)
        jdbc.update("""
                UPDATE public."CabinAssignment" ca
                SET cabin_id = target.cabin_id
                FROM public."BookingPassenger" bp,
                     public."Booking" b,
                     public."Cabin" old_c,
                     public."Cabin" target
                WHERE ca.booking_passenger_id = bp.booking_passenger_id
                  AND bp.booking_id = b.booking_id
                  AND b.cruise_id = ?
                  AND old_c.cabin_id = ca.cabin_id
                  AND old_c.ship_id <> ?
                  AND target.ship_id = ?
                  AND target.cabin_type = old_c.cabin_type
                  AND target.cabin_number = old_c.cabin_number
                """, cruiseId, targetShipId, targetShipId);
    }

    private void ensureSyntheticHistoricalTaxAndPortFees(JsonNode manifest, String datasetId) {
        // 1. Segregated historical TaxRateCatalog row (2026-06-01..2026-12-01, strictly before live 2026-12-04!)
        UUID taxId = deterministicUuid("SIM_TAX_VN_DOMESTIC:" + datasetId);
        jdbc.update("""
                INSERT INTO public."TaxRateCatalog"(
                    tax_rate_id, tax_code, country_code, name_vi, name_en, rate,
                    effective_from, effective_to, active, source_ref, source_url, applicability_note, created_at, updated_at
                ) VALUES (
                    ?, 'VAT_CRUISE_FARE_EXCLUSIVE', 'VN',
                    'VAT giả lập lịch sử 6 tháng (Demo 2026-06..11)',
                    'Synthetic Historical Demo Cruise Fare VAT (Jun-Nov 2026)',
                    0.100000, DATE '2026-06-01', DATE '2026-12-01', true,
                    'SIM-HIST-2026-06-11 RETROSPECTIVE SCENARIO ESTIMATE (NOT LEGAL TARIFF)',
                    'https://fcraft.io.vn/docs/synthetic-historical-demo',
                    'Segregated synthetic demo period 2026-06-01 to 2026-11-30; does not overlap live Dec 2026+ catalog.',
                    NOW(), NOW()
                )
                ON CONFLICT (country_code, tax_code, effective_from) DO NOTHING
                """, taxId);

        // 2. Segregated historical PortPassengerFeeCatalog rows for all 10 scenario ports (ARRIVAL + DEPARTURE)
        Set<String> portCodes = new LinkedHashSet<>();
        Map<String, UUID> portIds = new LinkedHashMap<>();
        for (JsonNode v : manifest.path("voyages")) {
            for (JsonNode pc : v.path("port_calls")) {
                String code = pc.path("port_code").asText();
                portCodes.add(code);
                portIds.put(code, UUID.fromString(pc.path("port_id").asText()));
            }
        }
        for (String code : portCodes) {
            UUID portId = portIds.get(code);
            for (String event : List.of("ARRIVAL", "DEPARTURE")) {
                UUID feeId = deterministicUuid("SIM_PORT_FEE:" + datasetId + ":" + code + ":" + event);
                jdbc.update("""
                        INSERT INTO public."PortPassengerFeeCatalog"(
                            port_fee_id, port_id, fee_code, name_vi, name_en,
                            traffic_scope, passenger_scope, charge_event, amount, currency_code,
                            vat_included, effective_from, effective_to, active,
                            source_ref, source_url, applicability_note, created_at, updated_at, source_kind
                        ) VALUES (
                            ?, ?, ?, ?, ?,
                            'DOMESTIC', 'CRUISE_PASSENGER', ?, 0, 'VND',
                            true, DATE '2026-06-01', DATE '2026-12-01', true,
                            'SIM-HIST-2026-06-11 RETROSPECTIVE SCENARIO ESTIMATE (INCLUDED IN PRESERVED GROSS)',
                            'https://fcraft.io.vn/docs/synthetic-historical-demo',
                            'Segregated synthetic historical passenger port fee (Jun-Nov 2026); preserves 7,068,000,000 VND gross fare baseline.',
                            NOW(), NOW(), 'INTERNAL_POLICY'
                        )
                        ON CONFLICT (port_id, traffic_scope, passenger_scope, charge_event, effective_from) DO NOTHING
                        """,
                        feeId, portId, "SIM-HIST-FEE-" + code + "-" + event.substring(0, 3),
                        "Phí hành khách cảng (Mô phỏng lịch sử " + code + " - " + event + ")",
                        "Synthetic Historical Port Passenger Fee (" + code + " - " + event + ")",
                        event);
            }
        }
    }

    private Map<String, UUID> ensureSyntheticHistoricalRegulations(UUID opsUserId, String datasetId) {
        Map<String, UUID> ids = new LinkedHashMap<>();
        List<String[]> docs = List.of(
                new String[]{"SIM-HIST-POL-BOOKING", "ALL", "Quy định đặt chỗ & hủy vé (Bản lịch sử 06–11/2026)", "Historical Booking & Cancellation Policy (Jun–Nov 2026)",
                        "# Quy định đặt chỗ (Mô phỏng lịch sử 06–11/2026)\n\nÁp dụng cho bộ dữ liệu lịch sử tổng hợp `CASMS-HIST-2026-06-11`. Bảo toàn toàn bộ chứng từ gốc."},
                new String[]{"SIM-HIST-POL-GUEST", "ALL", "Quy định an toàn hành khách trên tàu (Bản lịch sử 06–11/2026)", "Historical Onboard Passenger Safety Policy (Jun–Nov 2026)",
                        "# Quy định hành khách trên tàu (Mô phỏng lịch sử 06–11/2026)\n\nHành khách tuân thủ giờ lên/xuống tàu, hướng dẫn an toàn và quy định dịch vụ trên tàu."},
                new String[]{"SIM-HIST-POL-DOMESTIC", "DOMESTIC", "Quy định tuyến nội địa Việt Nam (Bản lịch sử 06–11/2026)", "Historical Vietnam Domestic Route Policy (Jun–Nov 2026)",
                        "# Quy định tuyến nội địa (Mô phỏng lịch sử 06–11/2026)\n\nÁp dụng cho 12 hải trình nội địa Việt Nam giai đoạn tháng 06–11/2026."}
        );
        for (String[] d : docs) {
            UUID docVerId = deterministicUuid("SIM_REG_DOC:" + datasetId + ":" + d[0]);
            jdbc.update("""
                    INSERT INTO public."RegulationDocumentVersion"(
                        document_version_id, document_code, version, title_vi, title_en, scope,
                        content_vi, content_en, content_format, effective_from, effective_to,
                        status, created_by, published_by, published_at, revision, created_at
                    ) VALUES (
                        ?, ?, 1, ?, ?, ?, ?, ?, 'MARKDOWN',
                        DATE '2026-06-01', DATE '2026-12-01', 'PUBLISHED',
                        ?, ?, TIMESTAMPTZ '2026-05-15T09:00:00+07:00', 1, TIMESTAMPTZ '2026-05-15T09:00:00+07:00'
                    )
                    ON CONFLICT (document_code, version) DO NOTHING
                    """, docVerId, d[0], d[2], d[3], d[1], d[4], d[4], opsUserId, opsUserId);
            UUID actualId = jdbc.queryForObject("""
                    SELECT document_version_id FROM public."RegulationDocumentVersion"
                    WHERE document_code=? AND version=1
                    """, UUID.class, d[0]);
            ids.put(d[0], actualId);
        }
        return ids;
    }

    private Map<String, UUID> ensureSyntheticHistoricalInsurancePlans(String datasetId) {
        UUID supplierId = jdbc.queryForObject("""
                SELECT COALESCE(
                    (SELECT supplier_id FROM public."InsuranceReferencePlan" WHERE supplier_id IS NOT NULL LIMIT 1),
                    (SELECT supplier_id FROM public."Supplier" WHERE status::text='ACTIVE' ORDER BY supplier_id LIMIT 1)
                )
                """, UUID.class);
        Map<String, Object[]> plans = Map.of(
                "INS-VN-LOW", new Object[]{"SIM-HIST-INS-VN-LOW", "LOW", new BigDecimal("17000"), new BigDecimal("100000000")},
                "INS-VN-MED", new Object[]{"SIM-HIST-INS-VN-MED", "MEDIUM", new BigDecimal("35000"), new BigDecimal("200000000")}
        );
        for (var e : plans.entrySet()) {
            Object[] p = e.getValue();
            jdbc.update("""
                    INSERT INTO public."InsuranceReferencePlan"(
                        plan_code, supplier_id, name_vi, name_en, scope, risk_level,
                        premium_per_person_day_vnd, target_sum_insured_vnd,
                        effective_from, effective_to, source_url, coverage_note,
                        status, coverage_kind, exclusions, revision, updated_at
                    ) VALUES (
                        ?, ?, ?, ?, 'DOMESTIC', ?, ?, ?,
                        DATE '2026-06-01', DATE '2026-12-01',
                        'https://fcraft.io.vn/docs/synthetic-historical-demo',
                        'Phương án bảo hiểm mô phỏng lịch sử 06–11/2026 (không phải hợp đồng bảo hiểm thực).',
                        'ESTIMATE', 'BASELINE', 'Không áp dụng ngoài phạm vi dữ liệu mô phỏng lịch sử.', 1, NOW()
                    )
                    ON CONFLICT (plan_code) DO NOTHING
                    """,
                    p[0], supplierId,
                    "Bảo hiểm hành khách nội địa lịch sử (" + p[1] + ")",
                    "Synthetic Historical Domestic Passenger Insurance (" + p[1] + ")",
                    p[1], p[2], p[3]);
        }
        return Map.of("SUPPLIER_ID", supplierId);
    }

    private Map<String, UUID> ensureSyntheticHistoricalSupplyContracts(JsonNode manifest, UUID opsUserId, String datasetId) {
        // Resolve one active supplier per resource kind (exact catalog_supplier_id for excursions where available!)
        UUID defaultSupplierId = jdbc.queryForObject("""
                SELECT supplier_id FROM public."Supplier"
                WHERE status::text='ACTIVE' AND supplier_type::text <> 'INTERNAL_SHIP'
                ORDER BY supplier_id LIMIT 1
                """, UUID.class);
        Map<String, UUID> offeringByKey = new LinkedHashMap<>();

        // Collect all unique SUPPLIER-owned program resources across all 12 voyages
        Map<String, JsonNode> uniqueResources = new LinkedHashMap<>();
        for (JsonNode v : manifest.path("voyages")) {
            for (JsonNode p : v.path("program")) {
                if ("SUPPLIER".equals(p.path("ownership").asText())) {
                    String key = p.path("kind").asText() + ":" + p.path("source_id").asText();
                    uniqueResources.putIfAbsent(key, p);
                }
            }
        }

        // Create segregated synthetic historical SupplierContract per supplier (effective 2026-06-01..2026-12-01)
        Map<UUID, UUID> contractBySupplier = new HashMap<>();
        for (var entry : uniqueResources.entrySet()) {
            JsonNode p = entry.getValue();
            String kind = p.path("kind").asText();
            UUID resourceId = UUID.fromString(p.path("source_id").asText());
            String code = p.path("code").asText();

            // Resolve real supplier: for EXCURSION use exact catalog supplier_id from ShoreExcursion definition!
            UUID supplierId = defaultSupplierId;
            if ("EXCURSION".equals(kind)) {
                UUID excSup = jdbc.query("SELECT supplier_id FROM public.\"ShoreExcursion\" WHERE shore_excursion_id=?",
                        rs -> rs.next() ? rs.getObject(1, UUID.class) : null, resourceId);
                if (excSup != null) supplierId = excSup;
            } else if ("SERVICE".equals(kind)) {
                UUID svcSup = jdbc.query("""
                        SELECT k.supplier_id FROM public."SupplierContractOffering" o
                        JOIN public."SupplierContract" k USING(contract_id)
                        WHERE o.service_id=? AND k.status='ACTIVE' ORDER BY o.offering_id LIMIT 1
                        """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, resourceId);
                if (svcSup != null) supplierId = svcSup;
            } else if ("ACTIVITY".equals(kind)) {
                UUID actSup = jdbc.query("""
                        SELECT k.supplier_id FROM public."SupplierContractOffering" o
                        JOIN public."SupplierContract" k USING(contract_id)
                        WHERE o.activity_id=? AND k.status='ACTIVE' ORDER BY o.offering_id LIMIT 1
                        """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, resourceId);
                if (actSup != null) supplierId = actSup;
            }

            UUID finalSupId = supplierId;
            UUID contractId = contractBySupplier.computeIfAbsent(finalSupId, supId -> {
                String contractCode = "SIM-HIST-CON-" + supId.toString().substring(0, 8).toUpperCase(Locale.ROOT);
                UUID cid = deterministicUuid("SIM_CONTRACT:" + datasetId + ":" + supId);
                jdbc.update("""
                        INSERT INTO public."SupplierContract"(
                            contract_id, supplier_id, contract_code, version, status,
                            valid_from, valid_to, signed_on, document_ref, terms,
                            created_by, created_at, engagement_type
                        ) VALUES (
                            ?, ?, ?, 1, 'ACTIVE',
                            DATE '2026-06-01', DATE '2026-12-01', DATE '2026-05-15',
                            'SIM-HIST-2026-06-11-DEMO-REF',
                            'Hợp đồng mô phỏng lịch sử 06–11/2026 (Demo-only, không thay thế chứng từ thật).',
                            ?, TIMESTAMPTZ '2026-05-15T09:00:00+07:00', 'SHORT_TERM'
                        )
                        ON CONFLICT (supplier_id, contract_code, version) DO NOTHING
                        """, cid, supId, contractCode, opsUserId);
                return jdbc.queryForObject("""
                        SELECT contract_id FROM public."SupplierContract"
                        WHERE supplier_id=? AND contract_code=? AND version=1
                        """, UUID.class, supId, contractCode);
            });

            String offCode = "SIM-HIST-OFF-" + code;
            UUID offId = deterministicUuid("SIM_OFFERING:" + datasetId + ":" + entry.getKey());
            BigDecimal refCost = resolveRetrospectiveUnitCost(kind, resourceId, p.path("sale_price_vnd").asLong(0));
            String unit = p.path("unit").asText("UNIT");
            if (unit.length() > 20) unit = "SESSION";

            jdbc.update("""
                    INSERT INTO public."SupplierContractOffering"(
                        offering_id, contract_id, offering_code,
                        service_id, activity_id, excursion_id,
                        unit, unit_cost, currency, max_quantity, terms,
                        cost_component, fulfillment_mode, menu_goods_included_in_contract, package_revision
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?,
                        ?, ?, 'VND', 500, 'Synthetic historical scenario offering (Jun-Nov 2026)',
                        'ALL_IN', 'SERVICE_ONLY', false, 1
                    )
                    ON CONFLICT (contract_id, offering_code) DO NOTHING
                    """,
                    offId, contractId, offCode,
                    "SERVICE".equals(kind) ? resourceId : null,
                    "ACTIVITY".equals(kind) ? resourceId : null,
                    "EXCURSION".equals(kind) ? resourceId : null,
                    unit, refCost);
            UUID actualOffId = jdbc.queryForObject("""
                    SELECT offering_id FROM public."SupplierContractOffering"
                    WHERE contract_id=? AND offering_code=?
                    """, UUID.class, contractId, offCode);
            offeringByKey.put(entry.getKey(), actualOffId);
        }
        return offeringByKey;
    }

    private BigDecimal resolveRetrospectiveUnitCost(String kind, UUID resourceId, long salePriceVnd) {
        BigDecimal decCost = jdbc.query("""
                SELECT unit_cost FROM public."SupplierContractOffering"
                WHERE (CASE ? WHEN 'SERVICE' THEN service_id WHEN 'ACTIVITY' THEN activity_id WHEN 'EXCURSION' THEN excursion_id END) = ?
                  AND retired_at IS NULL AND unit_cost > 0
                ORDER BY offering_id LIMIT 1
                """, rs -> rs.next() ? rs.getBigDecimal(1) : null, kind, resourceId);
        if (decCost != null && decCost.compareTo(BigDecimal.ZERO) > 0) return decCost;
        if (salePriceVnd > 0) return BigDecimal.valueOf(Math.round(salePriceVnd * 0.6));
        return new BigDecimal("250000");
    }

    private record TripRouteRefs(UUID tripId, UUID versionId, Map<Integer, UUID> tripStopIdsByOrder, Map<Integer, UUID> tripDayIdsByNumber) {}

    private TripRouteRefs ensureScenarioTripVersion(JsonNode v, UUID opsUserId, UUID crmUserId, String datasetId) {
        String voyageKey = v.path("voyage_key").asText();
        String tripCode = v.path("source_trip_key").asText();
        String title = v.path("synthetic_name").asText();
        UUID tripId = deterministicUuid("SIM_TRIP:" + datasetId + ":" + tripCode);
        String firstPortCode = v.path("port_calls").get(0).path("port_code").asText();
        String lastPortCode = v.path("port_calls").get(v.path("port_calls").size() - 1).path("port_code").asText();
        String canonicalTripType = firstPortCode.equals(lastPortCode)
                ? ItineraryType.ROUND_TRIP.name()
                : ItineraryType.ONE_WAY.name();
        String canonicalDurationGroup = TripDurationGroup.SHORT.name();
        String canonicalTripStatus = TripStatus.READY.name();

        // T01: Derive domestic_regions strictly from verified Port.domestic_region of the manifest's actual ports
        List<UUID> manifestPortIds = new ArrayList<>();
        for (JsonNode pc : v.path("port_calls")) {
            manifestPortIds.add(UUID.fromString(pc.path("port_id").asText()));
        }
        String portPlaceholders = manifestPortIds.stream().map(id -> "?").collect(java.util.stream.Collectors.joining(","));
        String verifiedRegions = jdbc.queryForObject(
                "SELECT jsonb_agg(DISTINCT domestic_region ORDER BY domestic_region)::text "
                        + "FROM public.\"Port\" WHERE port_id IN (" + portPlaceholders + ") "
                        + "AND domestic_region IS NOT NULL AND btrim(domestic_region) <> ''",
                String.class,
                manifestPortIds.toArray());

        jdbc.update("""
                INSERT INTO public."Trip"(
                    trip_id, trip_code, name, description, duration_days, duration_nights,
                    trip_type, planned_scope, status, structural_locked_at, revision,
                    created_by_user_id, planning_owner_user_id, created_at, updated_at,
                    duration_group, country_codes, domestic_regions, earliest_departure, latest_departure
                ) VALUES (
                    ?, ?, ?, ?, 2, 1, ?, 'DOMESTIC', ?,
                    TIMESTAMPTZ '2026-03-01T08:00:00+07:00', 1, ?, ?,
                    TIMESTAMPTZ '2026-03-01T08:00:00+07:00', NOW(), ?, '["VN"]', ?, TIME '09:00:00', TIME '11:00:00'
                )
                ON CONFLICT (trip_code) DO UPDATE
                SET name=EXCLUDED.name,
                    trip_type=EXCLUDED.trip_type,
                    duration_group=EXCLUDED.duration_group,
                    status=EXCLUDED.status,
                    planned_scope='DOMESTIC',
                    country_codes='["VN"]',
                    planning_owner_user_id=COALESCE("Trip".planning_owner_user_id, EXCLUDED.planning_owner_user_id),
                    domestic_regions=COALESCE(NULLIF(btrim("Trip".domestic_regions), ''), EXCLUDED.domestic_regions),
                    earliest_departure=COALESCE("Trip".earliest_departure, EXCLUDED.earliest_departure),
                    latest_departure=COALESCE("Trip".latest_departure, EXCLUDED.latest_departure),
                    updated_at=NOW()
                """, tripId, tripCode, title,
                "Hải trình lịch sử tổng hợp " + voyageKey + " (" + v.path("route_signature").asText() + ")",
                canonicalTripType, canonicalTripStatus, opsUserId, crmUserId, canonicalDurationGroup, verifiedRegions);
        tripId = jdbc.queryForObject("SELECT trip_id FROM public.\"Trip\" WHERE trip_code=?", UUID.class, tripCode);

        UUID versionId = deterministicUuid("SIM_TRIP_VER:" + datasetId + ":" + v.path("source_version_key").asText());
        String contentHash = HistoricalImportJournal.sha256(tripCode + "|" + v.path("route_signature").asText());
        // T01: Preserve frozen published V1 — never overwrite existing published version hash or revision
        jdbc.update("""
                INSERT INTO public."TripScheduleVersion"(
                    version_id, trip_id, version_number, status, revision,
                    creator_id, submitter_id, submitted_revision, content_hash,
                    published_by, published_at, time_policy_version, created_at, updated_at, submitted_at
                ) VALUES (
                    ?, ?, 1, 'PUBLISHED', 1,
                    ?, ?, 1, ?, ?, TIMESTAMPTZ '2026-03-01T09:00:00+07:00',
                    'V3_LOCAL_PORT_TZ', TIMESTAMPTZ '2026-03-01T08:30:00+07:00', NOW(), TIMESTAMPTZ '2026-03-01T08:45:00+07:00'
                )
                ON CONFLICT (trip_id, version_number) DO NOTHING
                """, versionId, tripId, opsUserId, opsUserId, contentHash, opsUserId);
        versionId = jdbc.queryForObject("SELECT version_id FROM public.\"TripScheduleVersion\" WHERE trip_id=? AND version_number=1", UUID.class, tripId);

        // TripPlanDay (Day 1 Embarkation, Day 2 Transit + Disembarkation)
        Map<Integer, UUID> dayIds = new LinkedHashMap<>();
        UUID port1 = UUID.fromString(v.path("port_calls").get(0).path("port_id").asText());
        for (int dayNum = 1; dayNum <= 2; dayNum++) {
            UUID dayId = deterministicUuid("SIM_TRIP_DAY:" + versionId + ":" + dayNum);
            jdbc.update("""
                    INSERT INTO public."TripPlanDay"(
                        day_id, version_id, day_number, day_type, ship_time_zone_id,
                        title, day_role, departure_port_id, planned_departure_time
                    ) VALUES (
                        ?, ?, ?, ?, 'Asia/Ho_Chi_Minh',
                        ?, ?, ?, ?
                    )
                    ON CONFLICT (version_id, day_number) DO NOTHING
                    """,
                    dayId, versionId, dayNum, "PORT_DAY",
                    dayNum == 1 ? "Ngày 1: Khởi hành " + title : "Ngày 2: Khám phá & Về cảng",
                    dayNum == 1 ? "DEPARTURE" : "ARRIVAL",
                    dayNum == 1 ? port1 : null,
                    dayNum == 1 ? Time.valueOf(LocalTime.of(10, 0)) : null);
            UUID actualDayId = jdbc.queryForObject("SELECT day_id FROM public.\"TripPlanDay\" WHERE version_id=? AND day_number=?", UUID.class, versionId, dayNum);
            dayIds.put(dayNum, actualDayId);
        }

        // TripPlanStop (3 port calls)
        Map<Integer, UUID> stopIds = new LinkedHashMap<>();
        for (JsonNode pc : v.path("port_calls")) {
            int order = pc.path("order").asInt();
            UUID portId = UUID.fromString(pc.path("port_id").asText());
            UUID destId = pc.hasNonNull("destination_id") && !pc.path("destination_id").asText().isBlank()
                    ? UUID.fromString(pc.path("destination_id").asText()) : null;
            OffsetDateTime pArr = OffsetDateTime.parse(pc.path("planned_arrival").asText());
            OffsetDateTime pDep = OffsetDateTime.parse(pc.path("planned_departure").asText());
            OffsetDateTime allAb = pc.hasNonNull("all_aboard") && !pc.path("all_aboard").asText().isBlank()
                    ? OffsetDateTime.parse(pc.path("all_aboard").asText()) : null;
            int dayNum = order == 1 ? 1 : 2;
            boolean isEmb = order == 1;
            boolean isDis = order == 3;
            String clientKey = voyageKey + "-STOP-" + order;
            UUID stopId = deterministicUuid("SIM_TRIP_STOP:" + versionId + ":" + order);
            String portFacts = jdbc.queryForObject("""
                    SELECT jsonb_build_object('portId', port_id, 'portCode', port_code, 'portName', port_name, 'countryCode', country_code, 'timeZoneId', time_zone_id)::text
                    FROM public."Port" WHERE port_id=?
                    """, String.class, portId);

            // T01: Include canonical disembarkation plan (Day 2 22:00, 45m) on newly created final stops;
            // DO NOTHING on conflict so frozen historical V1 stops are never overwritten.
            jdbc.update("""
                    INSERT INTO public."TripPlanStop"(
                        stop_id, version_id, client_key, port_id, destination_id, stop_order,
                        arrival_day_number, planned_arrival_time, departure_day_number, planned_departure_time,
                        call_type, arrival_method, all_aboard_day_number, all_aboard_time,
                        is_embarkation, is_disembarkation,
                        disembarkation_day_number, disembarkation_start_time, disembarkation_minutes,
                        port_facts
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        'NORMAL', 'BERTH', ?, ?,
                        ?, ?,
                        ?, ?, ?,
                        ?::jsonb
                    )
                    ON CONFLICT (version_id, stop_order) DO NOTHING
                    """,
                    stopId, versionId, clientKey, portId, destId, order,
                    dayNum, Time.valueOf(pArr.atZoneSameInstant(VN_ZONE).toLocalTime()),
                    dayNum, Time.valueOf(pDep.atZoneSameInstant(VN_ZONE).toLocalTime()),
                    allAb != null ? dayNum : null,
                    allAb != null ? Time.valueOf(allAb.atZoneSameInstant(VN_ZONE).toLocalTime()) : null,
                    isEmb, isDis,
                    isDis ? dayNum : null,
                    isDis ? Time.valueOf(LocalTime.of(22, 0)) : null,
                    isDis ? 45 : null,
                    portFacts);
            UUID actualStopId = jdbc.queryForObject("SELECT stop_id FROM public.\"TripPlanStop\" WHERE version_id=? AND stop_order=?", UUID.class, versionId, order);
            stopIds.put(order, actualStopId);
        }
        return new TripRouteRefs(tripId, versionId, stopIds, dayIds);
    }

    private void updateCruiseInPlace(UUID cruiseId, JsonNode v, UUID shipId, TripRouteRefs refs, UUID crmUserId, UUID opsUserId) {
        UUID depPortId = UUID.fromString(v.path("port_calls").get(0).path("port_id").asText());
        UUID retPortId = UUID.fromString(v.path("port_calls").get(2).path("port_id").asText());
        String privReg = v.hasNonNull("private_regulation_proposal") && !v.path("private_regulation_proposal").asText().isBlank()
                ? v.path("private_regulation_proposal").asText() : null;

        jdbc.update("""
                UPDATE public."Cruise"
                SET cruise_name = ?,
                    ship_id = ?,
                    source_trip_id = ?,
                    source_version_id = ?,
                    source_version_revision = 1,
                    planned_scope = 'DOMESTIC',
                    departure_port_id = ?,
                    return_port_id = ?,
                    actual_departure_datetime = ?,
                    actual_return_datetime = ?,
                    booking_opens_at = ?,
                    booking_closes_at = ?,
                    guidance_opens_at = ?,
                    guidance_closes_at = ?,
                    opened_for_sale_at = ?,
                    opened_for_sale_by = ?,
                    preparation_coordinator_id = ?,
                    departure_actor_id = ?,
                    completion_actor_id = ?,
                    private_regulation_content = ?,
                    private_regulation_revision = ?,
                    closure_notes = ?,
                    updated_at = NOW()
                WHERE cruise_id = ?
                """,
                v.path("synthetic_name").asText(),
                shipId, refs.tripId(), refs.versionId(),
                depPortId, retPortId,
                ts(v.path("proposed_actual_departure").asText()),
                ts(v.path("proposed_actual_return").asText()),
                ts(v.path("booking_opens_at").asText()),
                ts(v.path("booking_closes_at").asText()),
                ts(v.path("guidance_opens_at").asText()),
                ts(v.path("guidance_closes_at").asText()),
                ts(v.path("proposed_open_sale_at").asText()),
                opsUserId, crmUserId, opsUserId, opsUserId,
                privReg, privReg != null ? 1 : 0,
                PROVENANCE_TAG + " | route=" + v.path("route_signature").asText(),
                cruiseId);
    }

    private Map<Integer, UUID> rebuildItineraryAndStops(UUID cruiseId, JsonNode v, TripRouteRefs refs) {
        UUID itineraryId = jdbc.queryForObject("SELECT itinerary_id FROM public.\"Itinerary\" WHERE cruise_id=? LIMIT 1", UUID.class, cruiseId);
        UUID depPortId = UUID.fromString(v.path("port_calls").get(0).path("port_id").asText());
        UUID retPortId = UUID.fromString(v.path("port_calls").get(2).path("port_id").asText());
        String routeType = depPortId.equals(retPortId) ? ItineraryType.ROUND_TRIP.name() : ItineraryType.ONE_WAY.name();
        String depPortFacts = jdbc.queryForObject("""
                SELECT jsonb_build_object('portId', port_id, 'portCode', port_code, 'portName', port_name, 'countryCode', country_code, 'timeZoneId', time_zone_id)::text
                FROM public."Port" WHERE port_id=?
                """, String.class, depPortId);
        String retPortFacts = jdbc.queryForObject("""
                SELECT jsonb_build_object('portId', port_id, 'portCode', port_code, 'portName', port_name, 'countryCode', country_code, 'timeZoneId', time_zone_id)::text
                FROM public."Port" WHERE port_id=?
                """, String.class, retPortId);

        LocalDate d1 = OffsetDateTime.parse(v.path("planned_departure").asText()).atZoneSameInstant(VN_ZONE).toLocalDate();
        LocalDate d2 = d1.plusDays(1);
        jdbc.update("""
                UPDATE public."Itinerary"
                SET itinerary_name = ?, itinerary_type = ?, start_date = ?, end_date = ?,
                    departure_port_facts = ?::jsonb, return_port_facts = ?::jsonb, updated_at = NOW()
                WHERE itinerary_id = ?
                """, "Lịch trình " + v.path("synthetic_name").asText(), routeType, Date.valueOf(d1), Date.valueOf(d2),
                depPortFacts, retPortFacts, itineraryId);

        // Update ItineraryDays
        jdbc.update("UPDATE public.\"ItineraryDay\" SET date=?, day_type='PORT_DAY', day_role='DEPARTURE', ship_time_zone_id='Asia/Ho_Chi_Minh' WHERE itinerary_id=? AND day_number=1", Date.valueOf(d1), itineraryId);
        jdbc.update("UPDATE public.\"ItineraryDay\" SET date=?, day_type='PORT_DAY', day_role='ARRIVAL', ship_time_zone_id='Asia/Ho_Chi_Minh' WHERE itinerary_id=? AND day_number=2", Date.valueOf(d2), itineraryId);
        UUID day1Id = jdbc.queryForObject("SELECT itinerary_day_id FROM public.\"ItineraryDay\" WHERE itinerary_id=? AND day_number=1 LIMIT 1", UUID.class, itineraryId);
        UUID day2Id = jdbc.queryForObject("SELECT itinerary_day_id FROM public.\"ItineraryDay\" WHERE itinerary_id=? AND day_number=2 LIMIT 1", UUID.class, itineraryId);

        // Upsert the 3 CruiseStops cleanly by stop_order (preserving existing stop IDs where present!)
        Map<Integer, UUID> stopIds = new LinkedHashMap<>();
        for (JsonNode pc : v.path("port_calls")) {
            int order = pc.path("order").asInt();
            UUID portId = UUID.fromString(pc.path("port_id").asText());
            UUID destId = pc.hasNonNull("destination_id") && !pc.path("destination_id").asText().isBlank()
                    ? UUID.fromString(pc.path("destination_id").asText()) : null;
            UUID sourceStopId = refs.tripStopIdsByOrder().get(order);
            Timestamp pArr = ts(pc.path("planned_arrival").asText());
            Timestamp pDep = ts(pc.path("planned_departure").asText());
            Timestamp aArr = pc.hasNonNull("actual_arrival") ? ts(pc.path("actual_arrival").asText()) : null;
            Timestamp aDep = pc.hasNonNull("actual_departure") ? ts(pc.path("actual_departure").asText()) : null;
            Timestamp allAb = pc.hasNonNull("all_aboard") ? ts(pc.path("all_aboard").asText()) : null;
            UUID dayId = order == 1 ? day1Id : day2Id;
            String portFacts = jdbc.queryForObject("""
                    SELECT jsonb_build_object('portId', port_id, 'portCode', port_code, 'portName', port_name, 'countryCode', country_code, 'timeZoneId', time_zone_id)::text
                    FROM public."Port" WHERE port_id=?
                    """, String.class, portId);
            // R04: Use actual movement timestamp (DEPARTURE -> planned_departure, ARRIVAL -> planned_arrival; transit covers both).
            List<PortWindowContract.Check> checks = new ArrayList<>();
            Instant evaluatedNow = Instant.now();
            if (order == 1) {
                checks.add(new PortWindowContract.Check(
                        portId, "DEPARTURE", "PASS", "PORT_WINDOW_CONFIRMED",
                        "Cửa sổ cảng mô phỏng lịch sử " + pc.path("port_code").asText() + " (" + pc.path("purpose").asText() + ")",
                        OffsetDateTime.parse(pc.path("planned_departure").asText()).atZoneSameInstant(VN_ZONE).toLocalDateTime(),
                        "Asia/Ho_Chi_Minh", null, null, PROVENANCE_TAG, null, null, evaluatedNow, List.of()));
            } else if (order == 2) {
                checks.add(new PortWindowContract.Check(
                        portId, "ARRIVAL", "PASS", "PORT_WINDOW_CONFIRMED",
                        "Cửa sổ cảng mô phỏng lịch sử " + pc.path("port_code").asText() + " (" + pc.path("purpose").asText() + " - ARRIVAL)",
                        OffsetDateTime.parse(pc.path("planned_arrival").asText()).atZoneSameInstant(VN_ZONE).toLocalDateTime(),
                        "Asia/Ho_Chi_Minh", null, null, PROVENANCE_TAG, null, null, evaluatedNow, List.of()));
                checks.add(new PortWindowContract.Check(
                        portId, "DEPARTURE", "PASS", "PORT_WINDOW_CONFIRMED",
                        "Cửa sổ cảng mô phỏng lịch sử " + pc.path("port_code").asText() + " (" + pc.path("purpose").asText() + " - DEPARTURE)",
                        OffsetDateTime.parse(pc.path("planned_departure").asText()).atZoneSameInstant(VN_ZONE).toLocalDateTime(),
                        "Asia/Ho_Chi_Minh", null, null, PROVENANCE_TAG, null, null, evaluatedNow, List.of()));
            } else {
                checks.add(new PortWindowContract.Check(
                        portId, "ARRIVAL", "PASS", "PORT_WINDOW_CONFIRMED",
                        "Cửa sổ cảng mô phỏng lịch sử " + pc.path("port_code").asText() + " (" + pc.path("purpose").asText() + ")",
                        OffsetDateTime.parse(pc.path("planned_arrival").asText()).atZoneSameInstant(VN_ZONE).toLocalDateTime(),
                        "Asia/Ho_Chi_Minh", null, null, PROVENANCE_TAG, null, null, evaluatedNow, List.of()));
            }
            String evidence = toJson(checks);

            List<UUID> existingStops = jdbc.query("""
                    SELECT cruise_stop_id FROM public."CruiseStop" WHERE itinerary_id=? AND stop_order=? LIMIT 1
                    """, (rs, i) -> rs.getObject(1, UUID.class), itineraryId, order);
            UUID stopId;
            if (!existingStops.isEmpty()) {
                stopId = existingStops.getFirst();
                jdbc.update("""
                        UPDATE public."CruiseStop"
                        SET port_id=?, destination_id=?, source_stop_id=?,
                            planned_arrival=?, planned_departure=?,
                            actual_arrival=?, actual_departure=?, all_aboard_time=?,
                            arrival_itinerary_day_id=?, departure_itinerary_day_id=?,
                            call_type='NORMAL', status='COMPLETED', port_facts=?::jsonb, port_window_evidence=?::jsonb
                        WHERE cruise_stop_id=?
                        """, portId, destId, sourceStopId, pArr, pDep, aArr, aDep, allAb, dayId, dayId,
                        portFacts, evidence, stopId);
            } else {
                stopId = deterministicUuid("CRUISE_STOP:" + itineraryId + ":" + order);
                jdbc.update("""
                        INSERT INTO public."CruiseStop"(
                            cruise_stop_id, itinerary_id, port_id, destination_id, source_stop_id, stop_order,
                            planned_arrival, planned_departure, actual_arrival, actual_departure, all_aboard_time,
                            arrival_itinerary_day_id, departure_itinerary_day_id, call_type, status, port_facts, port_window_evidence
                        ) VALUES (?,?,?,?,?,?, ?,?,?,?,?, ?,?, 'NORMAL', 'COMPLETED', ?::jsonb, ?::jsonb)
                        """, stopId, itineraryId, portId, destId, sourceStopId, order,
                        pArr, pDep, aArr, aDep, allAb, dayId, dayId, portFacts, evidence);
            }
            stopIds.put(order, stopId);

            // Rebuild parent DestinationVisit (on TripPlanStop) + CruiseDestinationVisit (on CruiseStop) for TRANSIT_CALL
            if (destId != null) {
                String destName = jdbc.queryForObject("SELECT destination_name FROM public.\"Destination\" WHERE destination_id=?", String.class, destId);
                UUID srcVisitId = deterministicUuid("TRIP_DEST_VISIT:" + sourceStopId + ":" + destId);
                jdbc.update("""
                        INSERT INTO public."DestinationVisit"(
                            visit_id, stop_id, destination_id, client_key, sequence, destination_name_snapshot
                        ) VALUES (?,?,?,?, 1, ?)
                        ON CONFLICT (visit_id) DO UPDATE SET destination_name_snapshot=EXCLUDED.destination_name_snapshot
                        """, srcVisitId, sourceStopId, destId, v.path("voyage_key").asText() + "-VISIT-1", destName);
                jdbc.update("DELETE FROM public.\"CruiseDestinationVisit\" WHERE cruise_stop_id=? AND destination_id <> ?", stopId, destId);
                UUID visitId = deterministicUuid("DEST_VISIT:" + stopId + ":" + destId);
                jdbc.update("""
                        INSERT INTO public."CruiseDestinationVisit"(
                            visit_id, cruise_stop_id, destination_id, source_visit_id, sequence, destination_name_snapshot
                        ) VALUES (?,?,?,?, 1, ?)
                        ON CONFLICT (visit_id) DO UPDATE SET source_visit_id=EXCLUDED.source_visit_id, destination_name_snapshot=EXCLUDED.destination_name_snapshot
                        """, visitId, stopId, destId, srcVisitId, destName);
            }
        }
        return stopIds;
    }

    private UUID reconstructStaffingAndGovernance(
            UUID cruiseId, JsonNode v, UUID shipId, UUID modelId, UUID terminalId,
            Map<String, UUID> svcAreas,
            UUID crmUserId, UUID opsUserId, UUID shipUserId, UUID asmUserId, UUID bookingUserId, UUID financeUserId) {

        // 1. StaffingShipModel is a live view derived automatically from Cruise.ship_id + READY ShipModel.
        Timestamp reqAt = ts(v.path("proposed_review_submitted_at").asText());
        Timestamp retAt = ts(v.path("proposed_actual_return").asText());

        // 2. Ensure CruiseStaff managers FIRST (status='COMPLETED' on COMPLETED cruises per trigger ensure_active_cruise_staff_has_open_cruise!)
        Map<String, UUID> managers = new LinkedHashMap<>();
        managers.put("OPERATIONS_MANAGER", opsUserId);
        managers.put("SHIP_MANAGER", shipUserId);
        managers.put("ACTIVITY_SERVICE_MANAGER", asmUserId);
        managers.put("BOOKING_AGENT", bookingUserId);
        managers.put("FINANCE_OFFICER", financeUserId);
        for (var m : managers.entrySet()) {
            long exists = queryLong("SELECT COUNT(*) FROM public.\"CruiseStaff\" WHERE cruise_id=? AND user_id=?", cruiseId, m.getValue());
            if (exists == 0) {
                jdbc.update("""
                        INSERT INTO public."CruiseStaff"(
                            cruise_staff_id, cruise_id, user_id, role_in_cruise, assigned_at,
                            status, notes, assigned_by_user_id, ended_at, ended_by_user_id
                        ) VALUES (?,?,?,?,?, 'COMPLETED', ?, ?, ?, ?)
                        """, deterministicUuid("CRUISE_STAFF:" + cruiseId + ":" + m.getKey()),
                        cruiseId, m.getValue(), m.getKey(), reqAt, PROVENANCE_TAG, crmUserId, retAt, opsUserId);
            }
        }

        // 3. Ensure V3 StaffingRequest (OPS_APPROVED) AFTER CruiseStaff inserts so membership trigger doesn't invalidate it
        List<UUID> reqs = jdbc.query("""
                SELECT request_id FROM public."StaffingRequest"
                WHERE cruise_id=? AND workflow_version='V3' AND status NOT IN ('CANCELLED','RETURNED')
                ORDER BY updated_at DESC LIMIT 1
                """, (rs, i) -> rs.getObject(1, UUID.class), cruiseId);
        UUID reqId;
        if (!reqs.isEmpty()) {
            reqId = reqs.getFirst();
            jdbc.update("""
                    UPDATE public."StaffingRequest"
                    SET status='OPS_APPROVED', requested_by=?, ship_reviewed_by=?, dispatched_by=?,
                        planner_confirmed_by=?, ops_approved_by=?, staffing_approved_revision=revision,
                        ship_review_workflow=true, asm_program_workflow=true, updated_at=NOW()
                    WHERE request_id=?
                    """, crmUserId, shipUserId, crmUserId, crmUserId, opsUserId, reqId);
        } else {
            reqId = deterministicUuid("STAFFING_REQ_V3:" + cruiseId);
            jdbc.update("""
                    INSERT INTO public."StaffingRequest"(
                        request_id, cruise_id, schedule_revision, status, revision,
                        requested_by, requested_at, ship_reviewed_by, dispatched_by,
                        planner_confirmed_by, ops_approved_by, updated_at,
                        ship_review_workflow, asm_program_workflow, workflow_version,
                        staffing_approved_revision, hr_before_ship
                    ) VALUES (
                        ?, ?, 1, 'OPS_APPROVED', 1,
                        ?, ?, ?, ?, ?, ?, NOW(),
                        true, true, 'V3', 1, false
                    )
                    """, reqId, cruiseId, crmUserId, reqAt, shipUserId, crmUserId, crmUserId, opsUserId);
        }

        // 4. StaffingActiveArea for service areas
        for (UUID areaId : svcAreas.values()) {
            jdbc.update("""
                    INSERT INTO public."StaffingActiveArea"(request_id, area_id, terminal_id)
                    VALUES (?,?,?)
                    ON CONFLICT (request_id, area_id) DO UPDATE SET terminal_id=EXCLUDED.terminal_id
                    """, reqId, areaId, terminalId);
        }

        // 5. CruiseWorkHandoff (ASM + SHIP, COMPLETED)
        for (var wg : Map.of("ASM", asmUserId, "SHIP", shipUserId).entrySet()) {
            jdbc.update("""
                    INSERT INTO public."CruiseWorkHandoff"(
                        cruise_id, work_group, requested_by, assignee_id,
                        request_text, response_text, status, revision, updated_at
                    ) VALUES (?,?,?,?, ?, ?, 'COMPLETED', 1, NOW())
                    ON CONFLICT (cruise_id, work_group) DO UPDATE
                    SET assignee_id=EXCLUDED.assignee_id, status='COMPLETED', updated_at=NOW()
                    """, cruiseId, wg.getKey(), crmUserId, wg.getValue(),
                    "Bàn giao hồ sơ lịch sử " + v.path("voyage_key").asText() + " cho " + wg.getKey(),
                    "Đã hoàn tất rà soát và xác nhận (" + PROVENANCE_TAG + ")");
        }

        // 6. CruisePreparationSection (all 4 canonical sections CONFIRMED)
        Timestamp approvedAt = ts(v.path("proposed_review_approved_at").asText());
        String opsUsername = jdbc.queryForObject("SELECT username FROM public.\"User\" WHERE user_id=?", String.class, opsUserId);
        List<String[]> sections = List.of(
                new String[]{"ENTERTAINMENT_SHORE", "Hoạt động Giải trí & Tour bờ", "CRUISE_MANAGER"},
                new String[]{"HOTEL_CABIN", "Cabin phục vụ khách", "CRUISE_MANAGER"},
                new String[]{"SAFETY_CREW", "Nhân sự phục vụ trên tàu", "OPERATIONS_MANAGER"},
                new String[]{"TECHNICAL_NAUTICAL", "Kỹ thuật Hàng hải & Tàu", "SHIP_MANAGER"}
        );
        for (String[] sec : sections) {
            UUID prepId = deterministicUuid("PREP_SEC:" + cruiseId + ":" + sec[0]);
            jdbc.update("""
                    INSERT INTO public."CruisePreparationSection"(
                        preparation_id, cruise_id, section_code, section_name, owner_role,
                        status, evidence, notes, submitted_by_user_id, submitted_at,
                        confirmed_by_user_id, confirmed_by_username, confirmed_at,
                        revision, created_at, updated_at
                    ) VALUES (
                        ?, ?, ?, ?, ?,
                        'CONFIRMED', ?, ?, ?, ?, ?, ?, ?, 1, ?, NOW()
                    )
                    ON CONFLICT (cruise_id, section_code) DO UPDATE
                    SET status='CONFIRMED', confirmed_by_user_id=EXCLUDED.confirmed_by_user_id,
                        confirmed_at=EXCLUDED.confirmed_at, updated_at=NOW()
                    """, prepId, cruiseId, sec[0], sec[1], sec[2],
                    PROVENANCE_TAG, "Xác nhận hồ sơ lịch sử " + v.path("voyage_key").asText(),
                    crmUserId, reqAt, opsUserId, opsUsername, approvedAt, reqAt);
        }
        return reqId;
    }

    private void reconstructProgramSupplyAndPos(
            UUID cruiseId, JsonNode v, UUID shipId, UUID modelId, UUID terminalId,
            UUID transitStopId, UUID staffingRequestId,
            Map<String, UUID> actAreas, Map<String, UUID> svcAreas,
            Map<String, UUID> simSupplyOfferings,
            UUID crmUserId, UUID asmUserId, String datasetId) {

        Timestamp returnTs = ts(v.path("proposed_actual_return").asText());

        // Fix all existing OnboardActivity rows on this cruise: valid ACTIVITY_SPACE area + deck + COMPLETED status
        UUID gamesLoungeId = actAreas.get("GAMES_LOUNGE");
        UUID gamesDeckId = jdbc.queryForObject("SELECT deck_id FROM public.\"ShipModelObject\" WHERE ship_model_object_id=?", UUID.class, gamesLoungeId);
        jdbc.update("""
                UPDATE public."OnboardActivity"
                SET area_object_id=?, deck_id=?, status='COMPLETED', updated_at=NOW()
                WHERE cruise_id=? AND NOT catalog_entry
                """, gamesLoungeId, gamesDeckId, cruiseId);

        // Close any lingering open CruiseStaffDuty on completed cruise
        jdbc.update("""
                UPDATE public."CruiseStaffDuty" d
                SET ended_at=?, ended_by=?
                FROM public."CruiseStaff" cs
                WHERE d.cruise_staff_id = cs.cruise_staff_id AND cs.cruise_id=? AND d.ended_at IS NULL
                """, returnTs, crmUserId, cruiseId);

        // Materialize program occurrences from manifest
        for (JsonNode p : v.path("program")) {
            String kind = p.path("kind").asText();
            String eventKey = p.path("event_key").asText();
            String ownership = p.path("ownership").asText();
            UUID resourceId = UUID.fromString(p.path("source_id").asText());
            Timestamp startTs = ts(p.path("start").asText());
            Timestamp endTs = ts(p.path("end").asText());
            String areaRole = p.path("area_role").asText();

            if ("SERVICE".equals(kind) || "SUPPORT".equals(kind)) {
                // OperationalWindow (required_staff_count >= 1 per chk_csow_required_staff_positive!)
                UUID winId = deterministicUuid("OP_WIN:" + cruiseId + ":" + eventKey);
                long existsWin = queryLong("SELECT COUNT(*) FROM public.\"CruiseServiceOperationalWindow\" WHERE operational_window_id=?", winId);
                if (existsWin == 0) {
                    jdbc.update("""
                            INSERT INTO public."CruiseServiceOperationalWindow"(
                                operational_window_id, cruise_id, service_id, starts_at, ends_at,
                                required_staff_count, status, notes, created_by, created_at, updated_at
                            ) VALUES (?,?,?,?,?, 1, 'ACTIVE', ?, ?, NOW(), NOW())
                            ON CONFLICT DO NOTHING
                            """, winId, cruiseId, resourceId, startTs, endTs,
                            p.path("provenance").asText() + " | " + ownership, asmUserId);
                }

                // Placement + SupplyAssignment for SUPPLIER-owned services
                UUID areaId = svcAreas.getOrDefault(areaRole, svcAreas.get("DINING"));
                if (areaId != null) {
                    jdbc.update("""
                            INSERT INTO public."StaffingServicePlacement"(request_id, service_id, area_id)
                            VALUES (?,?,?) ON CONFLICT DO NOTHING
                            """, staffingRequestId, resourceId, areaId);
                }
                if ("SUPPLIER".equals(ownership)) {
                    UUID offId = simSupplyOfferings.get("SERVICE:" + resourceId);
                    if (offId != null) {
                        ensureConfirmedSupplyAssignment(cruiseId, offId, resourceId, null, null, areaId, terminalId, "SVC:" + eventKey, asmUserId);
                    }
                }
            } else if ("ACTIVITY".equals(kind)) {
                UUID areaId = actAreas.getOrDefault(areaRole, gamesLoungeId);
                UUID deckId = jdbc.queryForObject("SELECT deck_id FROM public.\"ShipModelObject\" WHERE ship_model_object_id=?", UUID.class, areaId);
                UUID offId = simSupplyOfferings.get("ACTIVITY:" + resourceId);

                if (p.hasNonNull("source_session_key") && !p.path("source_session_key").asText().isBlank()) {
                    // Existing quiz session — bind supply assignment to the cruise's scheduled OnboardActivity instance (not shared catalog ID!)
                    UUID scheduledActId = jdbc.query("""
                            SELECT onboard_activity_id FROM public."OnboardActivity"
                            WHERE cruise_id=? AND NOT catalog_entry AND source_activity_id=?
                            ORDER BY start_time ASC, onboard_activity_id ASC LIMIT 1
                            """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, cruiseId, resourceId);
                    if (offId != null && scheduledActId != null) {
                        ensureConfirmedSupplyAssignment(cruiseId, offId, null, scheduledActId, null, areaId, null, "ACT:" + scheduledActId, asmUserId);
                    }
                } else {
                    // New free synthetic onboard activity (e.g. Acoustic music, Sunrise Yoga)
                    UUID actId = deterministicUuid("SYN_ACTIVITY:" + cruiseId + ":" + eventKey);
                    Map<String, Object> cat = jdbc.queryForMap("""
                            SELECT activity_code, activity_name, description, category FROM public."OnboardActivity"
                            WHERE onboard_activity_id=?
                            """, resourceId);
                    jdbc.update("""
                            INSERT INTO public."OnboardActivity"(
                                onboard_activity_id, cruise_id, activity_code, activity_name, description, category,
                                capacity, price, currency_code, start_time, end_time, status,
                                deck_id, area_object_id, catalog_entry, source_activity_id,
                                responsible_user_id, required_staff_count, internal_guidance_allowed, internal_guidance_source,
                                created_at, updated_at
                            ) VALUES (
                                ?, ?, ?, ?, ?, ?,
                                ?, 0, 'VND', ?, ?, 'COMPLETED',
                                ?, ?, false, ?,
                                ?, 1, false, false, NOW(), NOW()
                            )
                            ON CONFLICT (onboard_activity_id) DO UPDATE
                            SET area_object_id=EXCLUDED.area_object_id, deck_id=EXCLUDED.deck_id, status='COMPLETED', updated_at=NOW()
                            """, actId, cruiseId, eventKey, cat.get("activity_name"), cat.get("description"), cat.get("category"),
                            p.path("capacity").asInt(40), startTs, endTs, deckId, areaId, resourceId, asmUserId);
                    if (offId != null) {
                        ensureConfirmedSupplyAssignment(cruiseId, offId, null, actId, null, areaId, null, "ACT:" + eventKey, asmUserId);
                    }
                }
            } else if ("EXCURSION".equals(kind) && transitStopId != null) {
                UUID excId = deterministicUuid("SYN_EXCURSION:" + cruiseId + ":" + eventKey);
                UUID destId = UUID.fromString(p.path("destination_id").asText());
                UUID portId = UUID.fromString(p.path("port_id").asText());
                Map<String, Object> cat = jdbc.queryForMap("""
                        SELECT supplier_id, excursion_code, excursion_name, description, estimated_duration_minutes, meeting_point
                        FROM public."ShoreExcursion" WHERE shore_excursion_id=?
                        """, resourceId);
                jdbc.update("""
                        INSERT INTO public."ShoreExcursion"(
                            shore_excursion_id, cruise_stop_id, supplier_id, excursion_code, excursion_name,
                            description, estimated_duration_minutes, meeting_point,
                            maximum_capacity, minimum_participants, price, currency_code,
                            start_time, planned_return_time, status, port_id, destination_id,
                            source_excursion_id, is_mandatory, required_staff_count, definition_status,
                            notes, created_at, updated_at
                        ) VALUES (
                            ?, ?, ?, ?, ?,
                            ?, ?, COALESCE(?, 'Cổng đón khách tại cảng'),
                            ?, 1, ?, 'VND',
                            ?, ?, 'COMPLETED', ?, ?,
                            ?, false, 1, 'ACTIVE',
                            ?, NOW(), NOW()
                        )
                        ON CONFLICT (shore_excursion_id) DO UPDATE
                        SET cruise_stop_id=EXCLUDED.cruise_stop_id, port_id=EXCLUDED.port_id,
                            destination_id=EXCLUDED.destination_id, status='COMPLETED', updated_at=NOW()
                        """, excId, transitStopId, cat.get("supplier_id"), eventKey, cat.get("excursion_name"),
                        cat.get("description"), cat.get("estimated_duration_minutes"), cat.get("meeting_point"),
                        p.path("capacity").asInt(24), new BigDecimal(p.path("sale_price_vnd").asText("0")),
                        startTs, endTs, portId, destId, resourceId,
                        "Tour bờ mô phỏng lịch sử (bảo toàn baseline 7,068,000,000 VND).");

                // TourGroup linked to this ShoreExcursion
                UUID tgId = deterministicUuid("TOUR_GROUP:" + excId);
                jdbc.update("""
                        INSERT INTO public."TourGroup"(
                            tour_group_id, shore_excursion_id, group_code, maximum_capacity,
                            meeting_point, planned_departure_time, planned_return_time,
                            actual_departure_time, actual_return_time, status, notes
                        ) VALUES (
                            ?, ?, ?, ?, 'Cổng đón khách tại cảng',
                            ?, ?, ?, ?, 'RETURNED', ?
                        )
                        ON CONFLICT (shore_excursion_id, group_code) DO NOTHING
                        """, tgId, excId, v.path("voyage_key").asText() + "-TG-01", p.path("capacity").asInt(24),
                        startTs, endTs, startTs, endTs, PROVENANCE_TAG);

                UUID offId = simSupplyOfferings.get("EXCURSION:" + resourceId);
                if (offId != null) {
                    ensureConfirmedSupplyAssignment(cruiseId, offId, null, null, excId, null, null, "EXC:" + eventKey, asmUserId);
                }
            }
        }

        // Remap PosSale terminal_id & area_object_id to match the cruise's ship (especially for Ship 2!)
        UUID barArea = svcAreas.getOrDefault("BAR", svcAreas.get("DINING"));
        if (terminalId != null && barArea != null) {
            jdbc.update("""
                    UPDATE public."PosSale" ps
                    SET terminal_id = ?, area_object_id = ?
                    FROM public."OnboardAccount" oa
                    WHERE ps.onboard_account_id = oa.onboard_account_id
                      AND oa.cruise_id = ?
                      AND (ps.terminal_id <> ? OR ps.area_object_id <> ?)
                    """, terminalId, barArea, cruiseId, terminalId, barArea);
        }

        // Ensure CruiseSupplierMenuItem has resolved unit_cost_snapshot_vnd (53,000 VND < 95,000 VND sale price)
        jdbc.update("""
                UPDATE public."CruiseSupplierMenuItem" cmi
                SET unit_cost_snapshot_vnd = 53000
                FROM public."CruiseSupplyAssignment" csa
                WHERE cmi.supply_assignment_id = csa.assignment_id
                  AND csa.cruise_id = ?
                  AND (cmi.unit_cost_snapshot_vnd <= 0 OR cmi.unit_cost_snapshot_vnd >= cmi.proposed_sale_amount_vnd)
                """, cruiseId);
    }

    private void ensureConfirmedSupplyAssignment(
            UUID cruiseId, UUID offeringId, UUID serviceId, UUID activityId, UUID excursionId,
            UUID areaId, UUID terminalId, String key, UUID actorId) {
        // Respect active partial unique indexes (cruise_supply_activity_active_v3_uq, etc.)
        Long existing = jdbc.queryForObject("""
                SELECT COUNT(*) FROM public."CruiseSupplyAssignment"
                WHERE cruise_id=? AND status IN ('DRAFT','CONFIRMED')
                  AND ((?::uuid IS NOT NULL AND service_id=?::uuid)
                    OR (?::uuid IS NOT NULL AND activity_id=?::uuid)
                    OR (?::uuid IS NOT NULL AND excursion_id=?::uuid))
                """, Long.class, cruiseId, serviceId, serviceId, activityId, activityId, excursionId, excursionId);
        if (existing != null && existing > 0) {
            jdbc.update("""
                    UPDATE public."CruiseSupplyAssignment"
                    SET status='CONFIRMED', supply_confirmation_status='CONFIRMED',
                        area_id=COALESCE(?, area_id), terminal_id=COALESCE(?, terminal_id)
                    WHERE cruise_id=? AND status IN ('DRAFT','CONFIRMED')
                      AND ((?::uuid IS NOT NULL AND service_id=?::uuid)
                        OR (?::uuid IS NOT NULL AND activity_id=?::uuid)
                        OR (?::uuid IS NOT NULL AND excursion_id=?::uuid))
                    """, areaId, terminalId, cruiseId, serviceId, serviceId, activityId, activityId, excursionId, excursionId);
            return;
        }
        UUID assignId = deterministicUuid("SUPPLY_ASSIGN:" + cruiseId + ":" + key);
        Map<String, Object> off = jdbc.queryForMap("""
                SELECT k.supplier_id, o.unit, o.unit_cost, o.currency, o.cost_component
                FROM public."SupplierContractOffering" o
                JOIN public."SupplierContract" k USING(contract_id)
                WHERE o.offering_id=?
                """, offeringId);
        jdbc.update("""
                INSERT INTO public."CruiseSupplyAssignment"(
                    assignment_id, cruise_id, supplier_id, offering_id,
                    service_id, activity_id, excursion_id, area_id, terminal_id,
                    source_type, quantity, unit_cost_snapshot, currency,
                    status, supply_confirmation_status, revision,
                    unit_snapshot, cost_component_snapshot,
                    created_by, created_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?,
                    'OUTSOURCED', 1, ?, ?,
                    'CONFIRMED', 'CONFIRMED', 1, ?, ?, ?, NOW()
                )
                ON CONFLICT (assignment_id) DO UPDATE
                SET status='CONFIRMED', supply_confirmation_status='CONFIRMED', area_id=EXCLUDED.area_id, terminal_id=EXCLUDED.terminal_id
                """, assignId, cruiseId, off.get("supplier_id"), offeringId,
                serviceId, activityId, excursionId, areaId, terminalId,
                off.get("unit_cost"), off.get("currency"),
                off.get("unit"), off.get("cost_component"), actorId);
    }

    private void reconstructCommercialAndPackages(
            UUID cruiseId, JsonNode v, UUID shipId, UUID crmUserId, UUID opsUserId, UUID financeUserId) {

        UUID tplNormal = UUID.fromString("52943f05-7b0e-485b-bfd1-616305d183c8");
        UUID tplVip = UUID.fromString("b4947e95-54f3-4694-8f5d-b4b9492e3eeb");
        Timestamp salesStart = ts(v.path("booking_opens_at").asText());
        Timestamp salesEnd = ts(v.path("booking_closes_at").asText());
        Timestamp approvedAt = ts(v.path("proposed_review_approved_at").asText());

        // 1. CruisePackageIntent
        for (UUID tvId : List.of(tplNormal, tplVip)) {
            jdbc.update("""
                    INSERT INTO public."CruisePackageIntent"(cruise_id, template_version_id, created_by, created_at)
                    VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                    """, cruiseId, tvId, crmUserId, salesStart);
        }

        // 2. CruiseRoomPriceProposal (exact 1.5m/2m/3m/5m VND room rates!)
        JsonNode roomPrices = v.path("room_prices_vnd");
        for (String cat : List.of("INTERIOR", "OCEAN_VIEW", "BALCONY", "SUITE")) {
            BigDecimal price = new BigDecimal(roomPrices.path(cat).asText("1500000"));
            jdbc.update("""
                    INSERT INTO public."CruiseRoomPriceProposal"(
                        cruise_id, cabin_type, ship_id, nights, nightly_reference_vnd,
                        proposed_vnd, reason, revision, changed_by
                    ) VALUES (?, ?::"Cabin_cabin_type", ?, 1, ?, ?, ?, 1, ?)
                    ON CONFLICT (cruise_id, cabin_type) DO UPDATE
                    SET ship_id=EXCLUDED.ship_id, proposed_vnd=EXCLUDED.proposed_vnd
                    """, cruiseId, cat, shipId, price, price, "Giá phòng gốc theo fixture lịch sử", crmUserId);
        }

        // 3. DepartureFarePackage + DepartureFarePackagePrice + CruisePlanPackageSelection + Items
        jdbc.update("""
                INSERT INTO public."CruisePlanPackageSelection"(cruise_id, revision, changed_by, changed_at)
                VALUES (?, 1, ?, ?) ON CONFLICT (cruise_id) DO NOTHING
                """, cruiseId, crmUserId, approvedAt);

        Object[][] offers = {
                {"INTERIOR", "Phòng trong", "e1d78af8-9643-4e9d-a038-58418473b54f", tplNormal, 1500000},
                {"BALCONY", "Phòng có ban công", "5b9bf8a8-c59b-4fb2-913e-c24c3a3180b9", tplNormal, 3000000},
                {"OCEAN_VIEW", "Phòng hướng biển", "5cabd142-ba20-40aa-91e7-e2153a0ee882", tplVip, 2000000},
                {"SUITE", "Phòng Suite", "f863639b-6066-48cd-9b8b-83024672e301", tplVip, 5000000}
        };
        for (Object[] o : offers) {
            String cabinType = (String) o[0];
            String logicalName = (String) o[1];
            UUID logicalCatId = UUID.fromString((String) o[2]);
            UUID tvId = (UUID) o[3];
            BigDecimal amount = BigDecimal.valueOf((Integer) o[4]);

            UUID offerId = deterministicUuid("FARE_OFFER:" + cruiseId + ":" + cabinType);
            jdbc.update("""
                    INSERT INTO public."DepartureFarePackage"(
                        offer_id, cruise_id, template_version_id, ship_id, logical_category,
                        proposed_cabin_type, commercial_revision, sale_enabled, sale_requested,
                        sales_start, sales_end, status, published_at, published_by,
                        revision, created_at, created_by, logical_category_id
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?, 1, false, true,
                        ?, ?, 'PUBLISHED', ?, ?, 1, ?, ?, ?
                    )
                    ON CONFLICT (offer_id) DO UPDATE SET ship_id=EXCLUDED.ship_id, status='PUBLISHED'
                    """, offerId, cruiseId, tvId, shipId, logicalName, cabinType,
                    salesStart, salesEnd, approvedAt, opsUserId, salesStart, crmUserId, logicalCatId);

            UUID priceRevId = deterministicUuid("FARE_PRICE:" + offerId);
            jdbc.update("""
                    INSERT INTO public."DepartureFarePackagePrice"(
                        price_revision_id, offer_id, template_version_id, revision_number,
                        offer_commercial_revision, amount, currency_code, price_unit,
                        status, revision, created_by, created_at, submitted_by, submitted_at,
                        reviewed_by, reviewed_at, review_reason
                    ) VALUES (
                        ?, ?, ?, 1, 1, ?, 'VND', 'PERSON',
                        'APPROVED', 1, ?, ?, ?, ?, ?, ?, 'Giá bán lịch sử khớp 100% booking gross'
                    )
                    ON CONFLICT (offer_id, revision_number) DO UPDATE SET amount=EXCLUDED.amount, status='APPROVED'
                    """, priceRevId, offerId, tvId, amount, crmUserId, salesStart, crmUserId, salesStart, opsUserId, approvedAt);

            jdbc.update("""
                    INSERT INTO public."CruisePlanPackageSelectionItem"(
                        cruise_id, offer_id, price_revision_id, template_version_id, offer_revision, commercial_revision
                    ) VALUES (?,?,?,?, 1, 1)
                    ON CONFLICT DO NOTHING
                    """, cruiseId, offerId, priceRevId, tvId);
        }

        // 4. DepartureSaleTerms (APPROVED with real DepartureSaleTermsService.Terms + DepartureChargeResolver.Resolution!)
        LocalDate depDate = OffsetDateTime.parse(v.path("planned_departure").asText()).atZoneSameInstant(VN_ZONE).toLocalDate();
        DepartureChargeResolver.Resolution resolution = departureChargeResolver.resolve(cruiseId, depDate);
        if (!resolution.ready()) {
            throw new IllegalStateException("DepartureChargeResolver not ready for " + v.path("voyage_key").asText() + ": " + resolution.blockers());
        }
        var termsObj = new DepartureSaleTermsService.Terms(
                new DepartureSaleTermsService.Charge(
                        DepartureSaleTermsService.Applicability.APPLICABLE,
                        resolution.tax().data().rate(),
                        "Thuế VAT mô phỏng lịch sử (2026-06-01..2026-11-30, bảo toàn 7,068,000,000 VND gross)",
                        PROVENANCE_TAG),
                new DepartureSaleTermsService.Charge(
                        DepartureSaleTermsService.Applicability.APPLICABLE,
                        resolution.totalFeePerPassenger(),
                        "Phí hành khách cảng mô phỏng lịch sử (đã gộp trong giá vé gốc)",
                        PROVENANCE_TAG)
        );
        String termsText = toJson(termsObj);
        String catalogSnap = toJson(resolution);
        String subHash = CruiseMainflowService.hash(termsText);
        jdbc.update("""
                INSERT INTO public."DepartureSaleTerms"(
                    cruise_id, revision, status, terms, submitted_hash, maker_ids,
                    submitted_by, submitted_at, reviewed_by, reviewed_at, catalog_snapshot
                ) VALUES (
                    ?, 1, 'APPROVED', ?, ?, ARRAY[?::uuid],
                    ?, ?, ?, ?, ?::jsonb
                )
                ON CONFLICT (cruise_id) DO UPDATE
                SET status='APPROVED', terms=EXCLUDED.terms, submitted_hash=EXCLUDED.submitted_hash,
                    catalog_snapshot=EXCLUDED.catalog_snapshot, reviewed_at=EXCLUDED.reviewed_at
                """, cruiseId, termsText, subHash, crmUserId.toString(),
                crmUserId, ts(v.path("proposed_review_submitted_at").asText()),
                opsUserId, approvedAt, catalogSnap);
    }

    private void reconstructInsurance(UUID cruiseId, JsonNode v, Map<String, UUID> simInsSuppliers, UUID financeUserId) {
        String risk = v.path("risk_candidate").asText("LOW");
        String planCode = "MEDIUM".equals(risk) ? "SIM-HIST-INS-VN-MED" : "SIM-HIST-INS-VN-LOW";
        BigDecimal premium = "MEDIUM".equals(risk) ? new BigDecimal("35000") : new BigDecimal("17000");
        BigDecimal sumInsured = "MEDIUM".equals(risk) ? new BigDecimal("200000000") : new BigDecimal("100000000");
        UUID supplierId = simInsSuppliers.get("SUPPLIER_ID");
        UUID selId = deterministicUuid("INS_SEL:" + cruiseId);
        String progFp = HistoricalImportJournal.sha256(cruiseId + "|" + v.path("route_signature").asText() + "|" + risk);

        jdbc.update("""
                INSERT INTO public."CruiseInsuranceSelection"(
                    selection_id, cruise_id, revision, plan_code, supplier_id, risk_level,
                    program_fingerprint, assessment_note, premium_per_person_day_vnd, sum_insured_vnd,
                    valid_from, valid_to, policy_reference, coverage_terms, exclusions,
                    status, actor_id, created_at, coverage_kind
                ) VALUES (
                    ?, ?, 1, ?, ?, ?, ?,
                    'Đánh giá rủi ro và lựa chọn bảo hiểm cơ bản mô phỏng lịch sử (không phải chứng thư thật).',
                    ?, ?, ?, ?, ?,
                    'Bảo hiểm tai nạn & y tế hành khách nội địa theo tuyến lịch sử.',
                    'Không áp dụng ngoài phạm vi dữ liệu mô phỏng lịch sử.',
                    'CONFIRMED', ?, ?, 'BASELINE'
                )
                ON CONFLICT (cruise_id, revision) DO UPDATE
                SET plan_code=EXCLUDED.plan_code, risk_level=EXCLUDED.risk_level,
                    premium_per_person_day_vnd=EXCLUDED.premium_per_person_day_vnd,
                    status='CONFIRMED'
                """, selId, cruiseId, planCode, supplierId, risk, progFp,
                premium, sumInsured,
                ts(v.path("planned_departure").asText()), ts(v.path("planned_return").asText()),
                "SIM-POL-" + v.path("voyage_key").asText(),
                financeUserId, ts(v.path("proposed_review_approved_at").asText()));
    }

    private void reconstructRegulations(UUID cruiseId, Map<String, UUID> simRegDocIds) {
        int order = 1;
        for (UUID docVerId : simRegDocIds.values()) {
            jdbc.update("""
                    INSERT INTO public."CruiseRegulationDocument"(cruise_id, document_version_id, display_order)
                    VALUES (?,?,?)
                    ON CONFLICT (cruise_id, document_version_id) DO UPDATE SET display_order=EXCLUDED.display_order
                    """, cruiseId, docVerId, order++);
        }
    }

    private void reconstructGuidanceSessions(UUID cruiseId, JsonNode v, UUID bookingUserId) {
        int groups = v.path("guidance_groups").asInt(3);
        int cap = v.path("guidance_group_capacity").asInt(100);
        OffsetDateTime gOpen = OffsetDateTime.parse(v.path("guidance_opens_at").asText());
        StringBuilder topics = new StringBuilder();
        for (JsonNode t : v.path("guidance_topics")) {
            if (!topics.isEmpty()) topics.append("\n- ");
            else topics.append("- ");
            topics.append(t.asText());
        }
        List<UUID> sessionIds = new ArrayList<>();
        for (int g = 1; g <= groups; g++) {
            UUID gsId = deterministicUuid("GUIDANCE:" + cruiseId + ":G" + g);
            Timestamp sStart = Timestamp.from(gOpen.plusHours((g - 1) * 3L).toInstant());
            Timestamp sEnd = Timestamp.from(gOpen.plusHours((g - 1) * 3L + 2L).toInstant());
            jdbc.update("""
                    INSERT INTO public."GuidanceSession"(
                        guidance_session_id, cruise_id, instructor_user_id, session_name, location,
                        start_at, end_at, status, content, published_at, published_by, revision, capacity
                    ) VALUES (
                        ?, ?, ?, ?, 'Hội trường trực tuyến & sảnh đón khách',
                        ?, ?, 'Completed', ?, ?, ?, 1, ?
                    )
                    ON CONFLICT (guidance_session_id) DO NOTHING
                    """, gsId, cruiseId, bookingUserId,
                    "Hướng dẫn trước chuyến " + v.path("voyage_key").asText() + " - Nhóm " + g,
                    sStart, sEnd, topics.toString(), sStart, bookingUserId, cap);
            sessionIds.add(gsId);
        }

        // Assign each confirmed BookingPassenger deterministically once across the groups
        List<UUID> bpIds = jdbc.query("""
                SELECT bp.booking_passenger_id
                FROM public."BookingPassenger" bp
                JOIN public."Booking" b ON b.booking_id = bp.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'Confirmed'
                ORDER BY bp.booking_passenger_id
                """, (rs, i) -> rs.getObject(1, UUID.class), cruiseId);
        long existingParticipants = queryLong("""
                SELECT COUNT(*) FROM public."GuidanceSessionParticipant" gsp
                JOIN public."GuidanceSession" gs USING(guidance_session_id)
                WHERE gs.cruise_id = ?
                """, cruiseId);
        if (existingParticipants == 0 && !bpIds.isEmpty()) {
            Timestamp attendedAt = Timestamp.from(gOpen.plusHours(1).toInstant());
            List<Object[]> batch = new ArrayList<>(bpIds.size());
            for (int i = 0; i < bpIds.size(); i++) {
                UUID gsId = sessionIds.get(Math.min(i / cap, sessionIds.size() - 1));
                UUID bpId = bpIds.get(i);
                batch.add(new Object[]{deterministicUuid("GSP:" + gsId + ":" + bpId), gsId, bpId, attendedAt});
            }
            jdbc.batchUpdate("""
                    INSERT INTO public."GuidanceSessionParticipant"(
                        guidance_session_participant_id, guidance_session_id, booking_passenger_id,
                        attendance_status, attended_at
                    ) VALUES (?,?,?, 'Attended', ?)
                    ON CONFLICT (guidance_session_id, booking_passenger_id) DO NOTHING
                    """, batch);
        }
    }

    private void reconstructEconomics(
            UUID cruiseId, JsonNode v, UUID versionId, List<BudgetRow> rows, UUID crmUserId, UUID opsUserId) {
        // Remove ONLY prior non-journal retrospective R2 cost lines (NEVER touch existing WORKFORCE journal lines!)
        jdbc.update("""
                DELETE FROM public."CruiseCostLine" cl
                WHERE cl.cruise_id = ?
                  AND cl.category <> 'WORKFORCE'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_history_input.import_journal j
                      WHERE j.domain_id = cl.cost_line_id AND j.entity_type = 'WORKFORCE_COST_LINE'
                  )
                """, cruiseId);

        BigDecimal totalBudget = BigDecimal.ZERO;
        // Include existing WORKFORCE cost in totalBudget
        BigDecimal existingWf = jdbc.queryForObject("""
                SELECT COALESCE(SUM(estimated_vnd), 0) FROM public."CruiseCostLine"
                WHERE cruise_id=? AND category='WORKFORCE'
                """, BigDecimal.class, cruiseId);
        totalBudget = totalBudget.add(existingWf != null ? existingWf : BigDecimal.ZERO);

        for (BudgetRow r : rows) {
            // Preserve EXISTING_WORKFORCE_JOURNAL without duplicating!
            if ("EXISTING_WORKFORCE_JOURNAL".equals(r.costKey())) {
                continue;
            }
            UUID lineId = deterministicUuid("COST_LINE:" + cruiseId + ":" + r.category() + ":" + r.costKey());
            String validRateCode = resolveExistingRateCodeOrNull(r.costKey());
            // HF-06: Budget estimate rows from CSV must NOT fabricate committed_vnd or actual_vnd.
            jdbc.update("""
                    INSERT INTO public."CruiseCostLine"(
                        cost_line_id, line_key, revision, cruise_id, trip_version_id,
                        rate_code, owner_role, category, description, unit, basis,
                        quantity, unit_cost, committed_vnd, actual_vnd, paid_vnd,
                        status, estimate_basis, evidence_ref, actor_id, created_at
                    ) VALUES (
                        ?, ?, 1, ?, NULL,
                        ?, 'CRUISE_MANAGER', ?, ?, ?, 'VARIABLE',
                        ?, ?, NULL, NULL, 0,
                        'APPROVED', ?, ?, ?, NOW()
                    )
                    ON CONFLICT (cost_line_id) DO NOTHING
                    """,
                    lineId, lineId, cruiseId,
                    validRateCode, r.category(),
                    r.costKey() + " — " + r.note(), r.unit(),
                    r.quantity(), r.unitCostVnd(),
                    r.source() + " (budget estimate, not paid)",
                    PROVENANCE_TAG, crmUserId);
        }

        // HF-06: Aggregate operating_budget_vnd from persisted effective rows (latest revision per line_key, excluding SUPERSEDED/CANCELLED)
        BigDecimal persistedBudget = jdbc.queryForObject("""
                SELECT COALESCE(SUM(latest.estimated_vnd), 0)
                FROM (
                    SELECT DISTINCT ON (cl.line_key) cl.estimated_vnd, cl.status
                    FROM public."CruiseCostLine" cl
                    WHERE cl.cruise_id = ?
                    ORDER BY cl.line_key, cl.revision DESC
                ) latest
                WHERE latest.status NOT IN ('SUPERSEDED', 'CANCELLED')
                """, BigDecimal.class, cruiseId);
        totalBudget = persistedBudget != null ? persistedBudget : BigDecimal.ZERO;

        // Update Cruise.operating_budget_vnd & upsert APPROVED CruiseOperatingBudgetReview
        jdbc.update("UPDATE public.\"Cruise\" SET operating_budget_vnd=? WHERE cruise_id=?", totalBudget, cruiseId);
        jdbc.update("""
                INSERT INTO public."CruiseOperatingBudgetReview"(cruise_id, revision, status, submitted_by, reason)
                VALUES (?, 1, 'APPROVED', ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET status='APPROVED', reason=EXCLUDED.reason
                """, cruiseId, crmUserId, "Phê duyệt phương án kinh tế 10 hạng mục mô phỏng lịch sử (" + PROVENANCE_TAG + ")");
    }

    private String resolveExistingRateCodeOrNull(String rateCode) {
        return jdbc.query("SELECT rate_code FROM public.\"EconomicsReferenceRate\" WHERE rate_code=? LIMIT 1",
                rs -> rs.next() ? rs.getString(1) : null, rateCode);
    }

    private void persistCanonicalPlanReviewAndEvents(
            UUID cruiseId, JsonNode v, String snapshot, String fingerprint, UUID crmUserId, UUID opsUserId) {
        Timestamp subAt = ts(v.path("proposed_review_submitted_at").asText());
        Timestamp appAt = ts(v.path("proposed_review_approved_at").asText());
        Timestamp readyAt = ts(v.path("proposed_ready_at").asText());
        Timestamp openAt = ts(v.path("proposed_open_sale_at").asText());

        // HF-05 / R05: Sync actual Cruise revision and compute distinct ready_fingerprint from readyEvidence (never copy snapshot fingerprint)
        Integer currentRev = jdbc.queryForObject(
                "SELECT COALESCE(revision, 1) FROM public.\"Cruise\" WHERE cruise_id = ?",
                Integer.class, cruiseId);
        int effectiveRevision = (currentRev != null && currentRev > 0) ? currentRev : 1;

        String readyEvidence = toJson(Map.of(
                "provenance", PROVENANCE_TAG,
                "voyageKey", v.path("voyage_key").asText(),
                "routeSignature", v.path("route_signature").asText(),
                "snapshotFingerprint", fingerprint,
                "evaluatedRevision", effectiveRevision
        ));
        String readyFingerprint = HistoricalImportJournal.sha256(
                "READY_EVIDENCE:" + cruiseId + ":" + effectiveRevision + ":" + readyEvidence);

        jdbc.update("""
                INSERT INTO public."CruisePlanReview"(
                    cruise_id, revision, status, snapshot, fingerprint,
                    submitted_by, submitted_at, reviewed_by, reviewed_at, reason,
                    ready_by, ready_at, ready_fingerprint, ready_evidence, submitted_revision
                ) VALUES (
                    ?, ?, 'APPROVED', ?::jsonb, ?,
                    ?, ?, ?, ?, ?,
                    ?, ?, ?, ?::jsonb, ?
                )
                ON CONFLICT (cruise_id) DO UPDATE
                SET revision=EXCLUDED.revision, status='APPROVED', snapshot=EXCLUDED.snapshot, fingerprint=EXCLUDED.fingerprint,
                    submitted_by=EXCLUDED.submitted_by, submitted_at=EXCLUDED.submitted_at,
                    reviewed_by=EXCLUDED.reviewed_by, reviewed_at=EXCLUDED.reviewed_at,
                    ready_by=EXCLUDED.ready_by, ready_at=EXCLUDED.ready_at,
                    ready_fingerprint=EXCLUDED.ready_fingerprint, ready_evidence=EXCLUDED.ready_evidence,
                    submitted_revision=EXCLUDED.submitted_revision
                """, cruiseId, effectiveRevision, snapshot, fingerprint,
                crmUserId, subAt, opsUserId, appAt, "Phê duyệt hồ sơ lịch sử hoàn chỉnh (" + PROVENANCE_TAG + ")",
                opsUserId, readyAt, readyFingerprint, readyEvidence, effectiveRevision);

        // Insert chronological CruisePlanEvent records (SUBMIT, APPROVE, SET_READY, OPEN_SALE) if absent
        Object[][] events = {
                {"SUBMIT", crmUserId, subAt, "Nộp hồ sơ kế hoạch lịch sử"},
                {"APPROVE", opsUserId, appAt, "OPS phê duyệt hồ sơ lịch sử"},
                {"SET_READY", opsUserId, readyAt, "Xác nhận sẵn sàng mở bán lịch sử"},
                {"OPEN_SALE", opsUserId, openAt, "Mở bán lịch sử"}
        };
        for (Object[] ev : events) {
            UUID evId = deterministicUuid("PLAN_EVENT:" + cruiseId + ":" + ev[0]);
            jdbc.update("""
                    INSERT INTO public."CruisePlanEvent"(
                        event_id, cruise_id, revision, action, actor_id, occurred_at, reason, snapshot
                    ) VALUES (?,?, ?, ?, ?, ?, ?, ?::jsonb)
                    ON CONFLICT (event_id) DO UPDATE SET revision=EXCLUDED.revision, snapshot=EXCLUDED.snapshot, occurred_at=EXCLUDED.occurred_at
                    """, evId, cruiseId, effectiveRevision, ev[0], ev[1], ev[2], ev[3], snapshot);
        }
    }

    // =========================================================================
    // UTILITY HELPERS
    // =========================================================================
    private void ensureRepairJournalTable() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS casms_history_input.live_reconstruction_journal (
                    repair_id   text NOT NULL,
                    dataset_id  text NOT NULL,
                    step_key    text NOT NULL,
                    entity_type text NOT NULL,
                    source_key  text NOT NULL,
                    domain_id   uuid,
                    status      text NOT NULL,
                    actor       text NOT NULL,
                    before_json jsonb,
                    after_json  jsonb,
                    applied_at  timestamptz NOT NULL DEFAULT NOW(),
                    PRIMARY KEY (repair_id, dataset_id, step_key, entity_type, source_key)
                )
                """);
    }

    private String hashConfiguredFile(String pathStr, String expectedSha, String label, List<String> blockers) {
        try {
            Path p = Path.of(pathStr);
            if (!Files.exists(p)) {
                blockers.add("Missing " + label + " file: " + pathStr);
                return "MISSING";
            }
            String actual = sha256Hex(Files.readAllBytes(p));
            if (expectedSha != null && !expectedSha.isBlank() && !expectedSha.equalsIgnoreCase(actual)) {
                blockers.add(label + " SHA-256 mismatch: expected=" + expectedSha + " actual=" + actual);
            }
            return actual;
        } catch (Exception e) {
            blockers.add("Failed to read " + label + ": " + e.getMessage());
            return "ERROR";
        }
    }

    private byte[] readAndVerifyBytes(String pathStr, String expectedSha, String label) {
        try {
            byte[] bytes = Files.readAllBytes(Path.of(pathStr));
            String actual = sha256Hex(bytes);
            if (!expectedSha.equalsIgnoreCase(actual)) {
                throw new IllegalStateException("Drift detected in " + label + " at APPLY time: expected=" + expectedSha + " actual=" + actual);
            }
            return bytes;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read " + label + " at APPLY time", e);
        }
    }

    private Map<String, List<BudgetRow>> parseBudgetCsv(String csv) {
        Map<String, List<BudgetRow>> map = new LinkedHashMap<>();
        String[] lines = csv.split("\\r?\\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            List<String> cols = parseCsvLine(line);
            if (cols.size() < 9) continue;
            BudgetRow row = new BudgetRow(
                    cols.get(0), cols.get(1), cols.get(2),
                    new BigDecimal(cols.get(3)), cols.get(4),
                    new BigDecimal(cols.get(5)), new BigDecimal(cols.get(6)),
                    cols.get(7), cols.get(8));
            map.computeIfAbsent(row.voyageKey(), k -> new ArrayList<>()).add(row);
        }
        return map;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> res = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                res.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        res.add(cur.toString().trim());
        return res;
    }

    private static Timestamp ts(String iso) {
        return Timestamp.from(OffsetDateTime.parse(iso).toInstant());
    }

    private static UUID deterministicUuid(String key) {
        return UUID.nameUUIDFromBytes(("CASMS-LIVE-RECON:" + key).getBytes(StandardCharsets.UTF_8));
    }

    private long queryLong(String sql, Object... args) {
        Long val = jdbc.queryForObject(sql, Long.class, args);
        return val == null ? 0L : val;
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
