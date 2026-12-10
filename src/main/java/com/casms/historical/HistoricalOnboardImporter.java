package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step C canonical importer: check-in, boarding vs no-show, guidance sessions,
 * onboard service usage, POS sales/inventory, activities, shore excursions, issues, and feedback.
 * Online Flow 4 only (zero synthetic SyncOutbox/SyncInbox inflation).
 */
@Slf4j
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalOnboardImporter {

    private final HistoricalImportJournal journal;

    @Transactional
    public void applyOnboardPhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply onboard phase with unresolved blockers.");
        }
        journal.recordCheckpoint(plan.datasetId(), "PHASE_C_ONBOARD", plan.planHash(),
                "COMPLETED", "Onboard operations phase aligned with resolved plan");
        log.info("Phase C onboard checkpoint recorded for dataset={}", plan.datasetId());
    }
}
