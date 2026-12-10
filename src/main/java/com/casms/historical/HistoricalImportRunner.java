package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Opt-in CLI runner for Historical Operations V4.1 import (preflight | backup | plan | apply | verify).
 * Strictly separates QA ('historical-import') and deployed ('historical-deploy') profiles (BE-P0-11),
 * enforces preflight & collision guards (BE-P0-12), session-bound advisory lock (BE-P0-08),
 * revalidates planHash under lock before apply (BE-P0-05/13), and exits cleanly (BE-P0-07).
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@ConditionalOnProperty(prefix = "casms.historical.import", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class HistoricalImportRunner implements ApplicationRunner {

    private final ConfigurableApplicationContext appContext;
    private final Environment environment;
    private final HistoricalImportConfig config;
    private final HistoricalPreflightGuard preflightGuard;
    private final HistoricalImportJournal journal;
    private final HistoricalResolutionPlanner planner;
    private final HistoricalVoyageImporter voyageImporter;
    private final HistoricalBookingImporter bookingImporter;
    private final HistoricalOnboardImporter onboardImporter;
    private final HistoricalFinanceImporter financeImporter;
    private final HistoricalImportVerifier verifier;
    private final HistoricalIntegrityRepairService repairService;

    @Value("${spring.datasource.url:}")
    private String datasourceUrl;

    @Override
    public void run(ApplicationArguments args) {
        boolean qaProfile = environment.acceptsProfiles(Profiles.of("historical-import"));
        boolean deployProfile = environment.acceptsProfiles(Profiles.of("historical-deploy"));
        if (qaProfile && deployProfile) {
            throw new IllegalStateException("BLOCKED: Cannot activate both 'historical-import' and 'historical-deploy' profiles simultaneously.");
        }

        String datasetId = config.getDatasetId();
        String mode = config.getMode() == null ? "plan" : config.getMode().trim().toLowerCase();

        if (deployProfile) {
            config.assertSafeDeployedTarget(datasourceUrl, mode);
        } else {
            config.assertSafeQaTarget(datasourceUrl);
        }

        if ("preflight".equals(mode)) {
            var report = preflightGuard.inspect(config, deployProfile);
            log.info("HISTORICAL_PREFLIGHT dataset={} db={} user={} superuser={} lineage={} counts={} collisions={} passed={} blockers={}",
                    report.datasetId(), report.dbName(), report.dbUser(), report.isSuperuser(),
                    report.flywayLineage(), report.existingDomainCounts(), report.collisions(),
                    report.passed(), report.blockers());
            if (!report.passed()) {
                throw new IllegalStateException("Historical preflight NO-GO: " + report.blockers());
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        if ("backup".equals(mode)) {
            preflightGuard.verifyBackupManifest(config);
            var report = preflightGuard.inspect(config, deployProfile);
            log.info("HISTORICAL_BACKUP_VERIFY dataset={} db={} lineage={} counts={} preflightPassed={}",
                    datasetId, report.dbName(), report.flywayLineage(),
                    report.existingDomainCounts(), report.passed());
            if (!report.passed()) {
                throw new IllegalStateException("Backup stage blocked by preflight failures: " + report.blockers());
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        // RELEASE-09B: Read-only modes (plan, verify) NEVER create/modify control tables or mutate DB state
        if ("plan".equals(mode)) {
            var preflight = preflightGuard.inspect(config, deployProfile);
            if (!preflight.passed()) {
                throw new IllegalStateException("Refusing PLAN due to preflight blockers: " + preflight.blockers());
            }
            var plan = planner.buildDryRunPlan(datasetId);
            log.info("HISTORICAL_PLAN dataset={} fixtureSha={} workforceFixtureSha={} lineage={} lineageChecksums={} planHash={} goForApply={} resolvedReqs={}/{} resolvedAllocs={} resolvedSafety={}/{} resolvedStaff={}/{} blockers={} wfBlockers={}",
                    plan.datasetId(), plan.fixtureSha256(), plan.workforceFixtureSha256(), plan.flywayLineage(), plan.lineageChecksums(),
                    plan.planHash(), plan.goForApply(),
                    plan.workforceReport().resolvedRequirements().size(), plan.workforceReport().totalRequirementRows(),
                    plan.workforceReport().resolvedAllocations().size(),
                    plan.workforceReport().resolvedSafetyEvidence().size(), plan.workforceReport().totalSafetyRows(),
                    plan.workforceReport().resolvedInternalStaff().size(), plan.workforceReport().totalInternalStaffRows(),
                    plan.blockers(), plan.workforceReport().blockers());
            if (!plan.goForApply()) {
                throw new IllegalStateException("Dry-run plan NO-GO: unresolved blockers present.");
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        if ("verify".equals(mode)) {
            if (deployProfile) {
                var preflight = preflightGuard.inspect(config, true);
                if (!preflight.passed()) {
                    throw new IllegalStateException("Refusing deployed VERIFY due to target/preflight blockers: " + preflight.blockers());
                }
            }
            var report = verifier.verify(datasetId);
            log.info("HISTORICAL_VERIFY dataset={} passed={} counts={} totals={} failedGates={}",
                    report.datasetId(), report.passed(), report.domainCounts(),
                    report.financialTotals(), report.failedGates());
            if (!report.passed()) {
                throw new IllegalStateException("Historical verification NO-GO: " + report.failedGates());
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        if ("repair-r1-plan".equals(mode)) {
            var repairPlan = repairService.buildRepairPlan(datasetId);
            log.info("HISTORICAL_REPAIR_R1_PLAN repairId={} dataset={} targetId={} commitSha={} manifestSha={} budgetSha={} sqlSha={} beforeFp={} nonHistFp={} repairPlanHash={} goForApply={} findings={} blockers={}",
                    repairPlan.repairId(), repairPlan.datasetId(), repairPlan.targetId(), repairPlan.commitSha(),
                    repairPlan.manifestSha256(), repairPlan.budgetCsvSha256(), repairPlan.sqlGuardSha256(),
                    repairPlan.beforeStateFingerprint(), repairPlan.nonHistoricalBaselineFingerprint(),
                    repairPlan.repairPlanHash(), repairPlan.goForApply(), repairPlan.preRepairFindings(), repairPlan.blockers());
            if (!repairPlan.goForApply()) {
                throw new IllegalStateException("Repair R1 PLAN NO-GO: " + repairPlan.blockers());
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        if ("repair-r1-verify".equals(mode)) {
            var report = repairService.verifyRepair(datasetId);
            log.info("HISTORICAL_REPAIR_R1_VERIFY repairId={} dataset={} passed={} findings={} financials={} failedChecks={}",
                    report.repairId(), report.datasetId(), report.passed(), report.remainingFindings(),
                    report.financialReconciliation(), report.failedChecks());
            if (!report.passed()) {
                throw new IllegalStateException("Repair R1 VERIFY NO-GO: " + report.failedChecks());
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        if ("repair-r1-apply".equals(mode)) {
            if (!HistoricalImportConfig.REQUIRED_REPAIR_R1_CONFIRMATION.equals(config.getConfirmation() == null ? "" : config.getConfirmation().trim())) {
                throw new IllegalStateException("BLOCKED: Repair R1 APPLY requires exact confirmation='" + HistoricalImportConfig.REQUIRED_REPAIR_R1_CONFIRMATION + "'.");
            }
            try (HistoricalImportJournal.DatasetLockHandle lockHandle = journal.acquireDatasetLock(datasetId)) {
                var repairPlan = repairService.buildRepairPlan(datasetId);
                if (!repairPlan.goForApply()) {
                    throw new IllegalStateException("Refusing repair-r1-apply: " + repairPlan.blockers());
                }
                String approvedR1 = config.getApprovedRepairPlanHash();
                if (approvedR1 == null || !approvedR1.trim().equalsIgnoreCase(repairPlan.repairPlanHash())) {
                    throw new IllegalStateException("Refusing repair-r1-apply: approvedRepairPlanHash does not match current repairPlanHash=" + repairPlan.repairPlanHash());
                }
                lockHandle.assertLockStillHeld();
                var summary = repairService.applyRepair(repairPlan, config.getRepairActor());
                var verify = repairService.verifyRepair(datasetId);
                log.info("HISTORICAL_REPAIR_R1_DONE repairId={} noop={} actions={} verifyPassed={} failedChecks={}",
                        summary.repairId(), summary.noop(), summary.actionCounts(), verify.passed(), verify.failedChecks());
                if (!verify.passed()) {
                    throw new IllegalStateException("Repair R1 post-apply VERIFY failed: " + verify.failedChecks());
                }
            }
            int exitCode = SpringApplication.exit(appContext, () -> 0);
            System.exit(exitCode);
            return;
        }

        if (!"apply".equals(mode)) {
            throw new IllegalArgumentException("Unsupported historical import mode: " + mode);
        }

        try (HistoricalImportJournal.DatasetLockHandle lockHandle = journal.acquireDatasetLock(datasetId)) {
            if (deployProfile) {
                preflightGuard.verifyBackupManifest(config);
            }
            var preflight = preflightGuard.inspect(config, deployProfile);
            if (!preflight.passed()) {
                throw new IllegalStateException("Refusing APPLY due to preflight/collision blockers: " + preflight.blockers());
            }
            journal.ensureControlTables();
            lockHandle.assertLockStillHeld();

            // Revalidate resolved plan & hash INSIDE the session-bound target + dataset advisory locks (BE-P0-05/13)
            var plan = planner.buildDryRunPlan(datasetId);
            if (!plan.goForApply()) {
                throw new IllegalStateException("Refusing apply: dry-run plan has unresolved blockers.");
            }
            String approved = config.getApprovedPlanHash();
            if (approved == null || !approved.trim().equalsIgnoreCase(plan.planHash())) {
                throw new IllegalStateException(
                        "Refusing apply: approvedPlanHash does not match current planHash=" + plan.planHash());
            }

            // R08 / RELEASE-09D: Idempotent retry short-circuit — if already VERIFIED and passes full VERIFY, clean NOOP
            var existingVerify = verifier.verify(datasetId);
            if (existingVerify.passed()) {
                journal.recordCheckpoint(datasetId, "STATE_VERIFIED", plan.planHash(), "COMPLETED", "Idempotent verified retry");
                log.info("HISTORICAL_APPLY_IDEMPOTENT_NOOP dataset={} planHash={} counts={} totals={}",
                        datasetId, plan.planHash(), existingVerify.domainCounts(), existingVerify.financialTotals());
            } else {
                // RELEASE-09D: Durable phase state machine with planHash conflict check & session lock verification per phase
                List<String> committedPhases = new ArrayList<>();
                String currentPhase = "PHASE_A_VOYAGES";
                try {
                    journal.assertPhasePlanConsistent(datasetId, "PHASE_A_VOYAGES", plan.planHash());
                    lockHandle.assertLockStillHeld();
                    voyageImporter.applyVoyagePhase(plan);
                    committedPhases.add("VOYAGE_COMPLETE");

                    currentPhase = "PHASE_B_BOOKINGS";
                    journal.assertPhasePlanConsistent(datasetId, "PHASE_B_BOOKINGS", plan.planHash());
                    lockHandle.assertLockStillHeld();
                    bookingImporter.applyBookingPhase(plan);
                    committedPhases.add("BOOKING_COMPLETE");

                    currentPhase = "PHASE_C_ONBOARD";
                    journal.assertPhasePlanConsistent(datasetId, "PHASE_C_ONBOARD", plan.planHash());
                    lockHandle.assertLockStillHeld();
                    onboardImporter.applyOnboardPhase(plan);
                    committedPhases.add("ONBOARD_COMPLETE");

                    currentPhase = "PHASE_D_FINANCE";
                    journal.assertPhasePlanConsistent(datasetId, "PHASE_D_FINANCE", plan.planHash());
                    lockHandle.assertLockStillHeld();
                    financeImporter.applyFinancePhase(plan);
                    committedPhases.add("FINANCE_COMPLETE");
                } catch (RuntimeException ex) {
                    try {
                        journal.recordCheckpoint(datasetId, currentPhase, plan.planHash(), "FAILED", ex.getMessage());
                    } catch (Exception ignored) {}
                    log.error("HISTORICAL_APPLY_FAILED dataset={} failedPhase={} committedPhases={} error={}",
                            datasetId, currentPhase, committedPhases, ex.getMessage());
                    throw new IllegalStateException(
                            "Apply stopped at " + currentPhase + " after committedPhases=" + committedPhases
                                    + " (previous committed checkpoints preserved; current phase rolled back): "
                                    + ex.getMessage(), ex);
                }
                var verifyReport = verifier.verify(datasetId);
                if (!verifyReport.passed()) {
                    journal.recordCheckpoint(datasetId, "STATE_VERIFIED", plan.planHash(), "FAILED", String.valueOf(verifyReport.failedGates()));
                    throw new IllegalStateException("Post-apply verification failed: " + verifyReport.failedGates());
                }
                journal.recordCheckpoint(datasetId, "STATE_VERIFIED", plan.planHash(), "COMPLETED", "All verification gates passed");
            }
        }
        int exitCode = SpringApplication.exit(appContext, () -> 0);
        System.exit(exitCode);
    }
}
