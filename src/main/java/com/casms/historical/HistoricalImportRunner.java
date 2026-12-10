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
import org.springframework.stereotype.Component;

/**
 * Opt-in CLI runner for QA Historical Operations V4 import (plan | apply | verify).
 * Uses session-bound advisory lock (BE-P0-08), revalidates planHash under lock before apply (BE-P0-05),
 * and exits cleanly with exact process status code (BE-P0-07).
 */
@Slf4j
@Component
@Profile("historical-import")
@ConditionalOnProperty(prefix = "casms.historical.import", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class HistoricalImportRunner implements ApplicationRunner {

    private final ConfigurableApplicationContext appContext;
    private final HistoricalImportConfig config;
    private final HistoricalImportJournal journal;
    private final HistoricalResolutionPlanner planner;
    private final HistoricalVoyageImporter voyageImporter;
    private final HistoricalBookingImporter bookingImporter;
    private final HistoricalOnboardImporter onboardImporter;
    private final HistoricalFinanceImporter financeImporter;
    private final HistoricalImportVerifier verifier;

    @Value("${spring.datasource.url:}")
    private String datasourceUrl;

    @Override
    public void run(ApplicationArguments args) {
        config.assertSafeQaTarget(datasourceUrl);
        String datasetId = config.getDatasetId();
        String mode = config.getMode() == null ? "plan" : config.getMode().trim().toLowerCase();

        try (HistoricalImportJournal.DatasetLockHandle ignoredLock = journal.acquireDatasetLock(datasetId)) {
            journal.ensureControlTables();
            switch (mode) {
                case "plan" -> {
                    var plan = planner.buildDryRunPlan(datasetId);
                    log.info("HISTORICAL_PLAN dataset={} fixtureSha={} lineage={} lineageChecksums={} planHash={} goForApply={} resolvedReqs={}/{} resolvedAllocs={} resolvedSafety={}/{} resolvedStaff={}/{} blockers={} wfBlockers={}",
                            plan.datasetId(), plan.fixtureSha256(), plan.flywayLineage(), plan.lineageChecksums(),
                            plan.planHash(), plan.goForApply(),
                            plan.workforceReport().resolvedRequirements().size(), plan.workforceReport().totalRequirementRows(),
                            plan.workforceReport().resolvedAllocations().size(),
                            plan.workforceReport().resolvedSafetyEvidence().size(), plan.workforceReport().totalSafetyRows(),
                            plan.workforceReport().resolvedInternalStaff().size(), plan.workforceReport().totalInternalStaffRows(),
                            plan.blockers(), plan.workforceReport().blockers());
                    if (!plan.goForApply()) {
                        throw new IllegalStateException("Dry-run plan NO-GO: unresolved blockers present.");
                    }
                }
                case "apply" -> {
                    // Revalidate resolved plan & hash INSIDE the session-bound advisory lock (BE-P0-05)
                    var plan = planner.buildDryRunPlan(datasetId);
                    if (!plan.goForApply()) {
                        throw new IllegalStateException("Refusing apply: dry-run plan has unresolved blockers.");
                    }
                    String approved = config.getApprovedPlanHash();
                    if (approved == null || !approved.trim().equalsIgnoreCase(plan.planHash())) {
                        throw new IllegalStateException(
                                "Refusing apply: approvedPlanHash does not match current planHash=" + plan.planHash());
                    }
                    voyageImporter.applyVoyagePhase(plan);
                    bookingImporter.applyBookingPhase(plan);
                    onboardImporter.applyOnboardPhase(plan);
                    financeImporter.applyFinancePhase(plan);
                    var verifyReport = verifier.verify(datasetId);
                    if (!verifyReport.passed()) {
                        throw new IllegalStateException("Post-apply verification failed: " + verifyReport.failedGates());
                    }
                }
                case "verify" -> {
                    var report = verifier.verify(datasetId);
                    log.info("HISTORICAL_VERIFY dataset={} passed={} counts={} totals={} failedGates={}",
                            report.datasetId(), report.passed(), report.domainCounts(),
                            report.financialTotals(), report.failedGates());
                    if (!report.passed()) {
                        throw new IllegalStateException("Historical verification NO-GO: " + report.failedGates());
                    }
                }
                default -> throw new IllegalArgumentException("Unsupported historical import mode: " + mode);
            }
        }
        int exitCode = SpringApplication.exit(appContext, () -> 0);
        System.exit(exitCode);
    }
}
