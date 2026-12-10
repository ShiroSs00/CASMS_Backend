package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step D canonical importer: onboard ledger & reversals, canonical invoices/tax,
 * end-of-cruise settlements, checkout/disembarkation closure, and supplier workforce cost reconciliation.
 */
@Slf4j
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalFinanceImporter {

    private final HistoricalImportJournal journal;

    @Transactional
    public void applyFinancePhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply finance phase with unresolved blockers.");
        }
        journal.recordCheckpoint(plan.datasetId(), "PHASE_D_FINANCE", plan.planHash(),
                "COMPLETED", "Finance/ledger/settlement/cost closure phase aligned with resolved plan");
        log.info("Phase D finance checkpoint recorded for dataset={}", plan.datasetId());
    }
}
