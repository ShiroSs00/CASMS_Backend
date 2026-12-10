package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Opt-in CLI runner for QA Historical Operations V4 import (plan | apply | verify).
 * Strictly inactive unless spring.profiles.active includes 'historical-import' AND
 * casms.historical.import.enabled=true. Exits non-zero on any guard or gate failure.
 */
@Slf4j
@Component
@Profile("historical-import")
@ConditionalOnProperty(prefix = "casms.historical.import", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class HistoricalImportRunner implements ApplicationRunner {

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

        journal.acquireDatasetLock(datasetId);
        try {
            journal.ensureControlTables();
            switch (mode) {
                case "plan" -> {
                    var plan = planner.buildDryRunPlan(datasetId);
                    log.info("HISTORICAL_PLAN dataset={} lineage={} planHash={} goForApply={} blockers={} wfBlockers={}",
                            plan.datasetId(), plan.flywayLineage(), plan.planHash(),
                            plan.goForApply(), plan.blockers(), plan.workforceReport().blockers());
                    if (!plan.goForApply()) {
                        throw new IllegalStateException("Dry-run plan NO-GO: unresolved blockers present.");
                    }
                }
                case "apply" -> {
                    var plan = planner.buildDryRunPlan(datasetId);
                    if (!plan.goForApply()) {
                        throw new IllegalStateException("Refusing apply: dry-run plan has unresolved blockers.");
                    }
                    String approved = config.getApprovedPlanHash();
                    if (approved == null || !approved.trim().equalsIgnoreCase(plan.planHash())) {
                        throw new IllegalStateException("Refusing apply: approvedPlanHash does not match computed planHash=" + plan.planHash());
                    }
                    voyageImporter.applyVoyagePhase(plan);
                    bookingImporter.applyBookingPhase(plan);
                    onboardImporter.applyOnboardPhase(plan);
                    financeImporter.applyFinancePhase(plan);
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
        } finally {
            journal.releaseDatasetLock(datasetId);
        }
    }
}
