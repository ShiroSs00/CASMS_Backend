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

        try (HistoricalImportJournal.DatasetLockHandle ignoredLock = journal.acquireDatasetLock(datasetId)) {
            journal.ensureControlTables();
            switch (mode) {
                case "plan" -> {
                    if (deployProfile) {
                        var preflight = preflightGuard.inspect(config, true);
                        if (!preflight.passed()) {
                            throw new IllegalStateException("Refusing deployed PLAN due to preflight blockers: " + preflight.blockers());
                        }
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
                }
                case "apply" -> {
                    if (deployProfile) {
                        preflightGuard.verifyBackupManifest(config);
                        var preflight = preflightGuard.inspect(config, true);
                        if (!preflight.passed()) {
                            throw new IllegalStateException("Refusing deployed APPLY due to preflight/collision blockers: " + preflight.blockers());
                        }
                    }
                    // Revalidate resolved plan & hash INSIDE the session-bound advisory lock (BE-P0-05/13)
                    var plan = planner.buildDryRunPlan(datasetId);
                    if (!plan.goForApply()) {
                        throw new IllegalStateException("Refusing apply: dry-run plan has unresolved blockers.");
                    }
                    String approved = config.getApprovedPlanHash();
                    if (approved == null || !approved.trim().equalsIgnoreCase(plan.planHash())) {
                        throw new IllegalStateException(
                                "Refusing apply: approvedPlanHash does not match current planHash=" + plan.planHash());
                    }
                    // R08: Idempotent retry short-circuit — if PHASE_D_FINANCE already completed for this planHash and domain verifies PASS, skip cleanly
                    var existingVerify = verifier.verify(datasetId);
                    if (existingVerify.passed()) {
                        log.info("HISTORICAL_APPLY_IDEMPOTENT_NOOP dataset={} planHash={} counts={} totals={}",
                                datasetId, plan.planHash(), existingVerify.domainCounts(), existingVerify.financialTotals());
                        break;
                    }
                    List<String> committedPhases = new ArrayList<>();
                    try {
                        voyageImporter.applyVoyagePhase(plan);
                        committedPhases.add("VOYAGE");
                        bookingImporter.applyBookingPhase(plan);
                        committedPhases.add("BOOKING");
                        onboardImporter.applyOnboardPhase(plan);
                        committedPhases.add("ONBOARD");
                        financeImporter.applyFinancePhase(plan);
                        committedPhases.add("FINANCE");
                    } catch (RuntimeException ex) {
                        log.error("HISTORICAL_APPLY_FAILED dataset={} committedPhases={} error={}",
                                datasetId, committedPhases, ex.getMessage());
                        throw new IllegalStateException(
                                "Apply stopped after committedPhases=" + committedPhases
                                        + " (previous committed checkpoints preserved; current phase rolled back): "
                                        + ex.getMessage(), ex);
                    }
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
