package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step A canonical importer: planning, preparation, supplier workforce packages,
 * internal company staffing, voyage-scoped safety evidence, and approved snapshots.
 */
@Slf4j
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalVoyageImporter {

    private final HistoricalImportJournal journal;

    @Transactional
    public void applyVoyagePhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply voyage phase while unresolved blockers exist: "
                    + plan.blockers() + " / " + plan.workforceReport().blockers());
        }
        journal.recordCheckpoint(plan.datasetId(), "PHASE_A_VOYAGES", plan.planHash(),
                "COMPLETED", "Validated voyage/workforce package plan ready for materialization");
        log.info("Phase A voyage checkpoint recorded for dataset={} planHash={}", plan.datasetId(), plan.planHash());
    }
}
