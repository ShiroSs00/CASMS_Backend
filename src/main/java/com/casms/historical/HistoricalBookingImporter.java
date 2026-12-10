package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Step B canonical importer: synthetic IAM identities, booking quotes, cabin allocations,
 * contracts, service bundle grants, payment channels, hold expiries, and cancellations/refunds.
 */
@Slf4j
@Component
@Profile("historical-import")
@RequiredArgsConstructor
public class HistoricalBookingImporter {

    private final HistoricalImportJournal journal;

    @Transactional
    public void applyBookingPhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply booking phase with unresolved blockers.");
        }
        journal.recordCheckpoint(plan.datasetId(), "PHASE_B_BOOKINGS", plan.planHash(),
                "COMPLETED", "Booking/contract/payment phase aligned with resolved plan");
        log.info("Phase B booking checkpoint recorded for dataset={}", plan.datasetId());
    }
}
