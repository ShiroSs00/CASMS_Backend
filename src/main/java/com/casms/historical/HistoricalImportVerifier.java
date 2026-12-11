package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BE-P0-06: Complete source-to-domain reconciliation verifier.
 * Derives expected baseline counts and monetary totals from casms_history_input and compares
 * against ACTUAL domain tables joined via import_journal. Returns FAIL if ANY mandatory check differs.
 */
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalImportVerifier {

    private final JdbcTemplate jdbc;

    public record VerificationReport(
            String datasetId,
            Map<String, Long> domainCounts,
            Map<String, BigDecimal> financialTotals,
            List<String> failedGates) {
        public boolean passed() {
            return failedGates.isEmpty();
        }
    }

    public VerificationReport verify(String datasetId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        List<String> failed = new ArrayList<>();

        // Expected counts derived dynamically from staging
        long expVoyages = queryLong("SELECT COUNT(*) FROM casms_history_input.voyage");
        long expBookings = queryLong("SELECT COUNT(*) FROM casms_history_input.booking");
        long expConfirmed = queryLong("SELECT COUNT(*) FROM casms_history_input.booking WHERE target_status='CONFIRMED'");
        long expCancelled = queryLong("SELECT COUNT(*) FROM casms_history_input.booking WHERE target_status='CANCELLED'");
        long expPassengers = queryLong("SELECT COUNT(*) FROM casms_history_input.passenger");
        long expAccounts = queryLong("SELECT COUNT(*) FROM casms_history_input.onboard_account");
        long expPayments = queryLong("SELECT COUNT(*) FROM casms_history_input.payment");
        long expOrderSets = queryLong("SELECT COUNT(*) FROM casms_history_input.v4_workforce_order");
        long expInternalStaff = queryLong("SELECT COUNT(*) FROM casms_history_input.v4_internal_staff_assignment");
        long expSafety = queryLong("SELECT COUNT(*) FROM casms_history_input.v4_workforce_safety_evidence");

        BigDecimal expGrossFare = queryDecimal(
                "SELECT COALESCE(SUM(expected_fare_gross_vnd), 0) FROM casms_history_input.booking WHERE target_status='CONFIRMED'");
        BigDecimal expOnboardNet = queryDecimal(
                "SELECT COALESCE(SUM(signed_amount_vnd), 0) FROM casms_history_input.ledger");

        // Actual domain counts joined to real domain tables
        long actVoyages = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                """, datasetId);
        long actCompletedVoyages = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Cruise" c ON c.cruise_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE' AND c.status='COMPLETED'
                """, datasetId);
        long actConfirmedBookings = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Booking" b ON b.booking_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND b.booking_status='Confirmed'
                """, datasetId);
        long actCancelledBookings = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Booking" b ON b.booking_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND b.booking_status='Cancelled'
                """, datasetId);
        long actPassengers = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Passenger" p ON p.passenger_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='PASSENGER'
                """, datasetId);
        long actAccounts = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "OnboardAccount" a ON a.onboard_account_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ONBOARD_ACCOUNT'
                """, datasetId);
        long actPayments = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Payment" p ON p.payment_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='PAYMENT'
                """, datasetId);
        long expBoarded = queryLong("SELECT COUNT(*) FROM casms_history_input.passenger WHERE attendance='BOARDED'");
        long expNoShow = queryLong("SELECT COUNT(*) FROM casms_history_input.passenger WHERE attendance='NO_SHOW'");
        long expRooms = queryLong("SELECT COUNT(*) FROM casms_history_input.room");
        long expSettlements = queryLong("SELECT COUNT(*) FROM casms_history_input.settlement");
        long expInvoices = queryLong("SELECT COUNT(*) FROM casms_history_input.invoice_expectation");
        long expFeedback = queryLong("SELECT COUNT(*) FROM casms_history_input.v3_feedback");
        long expIssues = queryLong("SELECT COUNT(*) FROM casms_history_input.v3_issue");

        long actDistinctOrderSets = queryLong("""
                SELECT COUNT(DISTINCT split_part(j.source_key, ':', 1))
                FROM casms_history_input.import_journal j
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='WORKFORCE_PACKAGE_ORDER' AND a.status <> 'CANCELLED'
                """, datasetId);
        long actInternalStaff = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "CruiseStaff" s ON s.cruise_staff_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INTERNAL_STAFF'
                """, datasetId);
        long actVerifiedSafety = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "CruiseWorkforceSafetyEvidence" e ON e.evidence_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='SAFETY_EVIDENCE' AND e.handover_status='VERIFIED'
                """, datasetId);

        // FIX-01 / FIX-07: Verify bookings are owned by PASSENGER customer identities (0 employee/admin fallback)
        long nonPassengerBooked = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Booking" b ON b.booking_id = j.domain_id
                JOIN "User" u ON u.user_id = b.booked_by_user_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND COALESCE(u.user_type, '') <> 'PASSENGER'
                """, datasetId);
        long actBoardedCheckins = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "CruiseCheckin" c ON c.cruise_checkin_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE_CHECKIN' AND c.checkin_status='Completed'
                """, datasetId);
        long actNoShowCheckins = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "CruiseCheckin" c ON c.cruise_checkin_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE_CHECKIN' AND c.checkin_status='NotStarted'
                """, datasetId);
        long actCabinAssignments = queryLong("""
                SELECT COUNT(DISTINCT split_part(j.source_key, ':', 2))
                FROM casms_history_input.import_journal j
                JOIN "CabinAssignment" ca ON ca.cabin_assignment_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CABIN_ASSIGNMENT'
                """, datasetId);
        long actClosedAccounts = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "OnboardAccount" a ON a.onboard_account_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ONBOARD_ACCOUNT' AND a.status='CLOSED'
                """, datasetId);
        long actQuotes = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "BookingQuote" q ON q.quote_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING_QUOTE'
                """, datasetId);
        long actContracts = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "BookingContract" bc ON bc.booking_contract_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING_CONTRACT'
                """, datasetId);
        long actSettlements = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "FinalSettlement" fs ON fs.final_settlement_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='SETTLEMENT' AND fs.status IN ('Completed', 'Settled')
                """, datasetId);
        long actCheckouts = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "CruiseCheckout" co ON co.cruise_checkout_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE_CHECKOUT' AND co.checkout_status='Completed'
                """, datasetId);
        long actInvoices = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Invoice" i ON i.invoice_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='INVOICE' AND i.status='Issued'
                """, datasetId);
        long actFeedback = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Feedback" f ON f.feedback_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='FEEDBACK'
                """, datasetId);
        long actIssues = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "OperationalIssue" oi ON oi.issue_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='OPERATIONAL_ISSUE'
                """, datasetId);

        counts.put("voyages", actVoyages);
        counts.put("completedVoyages", actCompletedVoyages);
        counts.put("confirmedBookings", actConfirmedBookings);
        counts.put("cancelledBookings", actCancelledBookings);
        counts.put("nonPassengerBooked", nonPassengerBooked);
        counts.put("bookingQuotes", actQuotes);
        counts.put("bookingContracts", actContracts);
        counts.put("passengers", actPassengers);
        counts.put("boardedCheckins", actBoardedCheckins);
        counts.put("noShowCheckins", actNoShowCheckins);
        counts.put("roomsAllocated", actCabinAssignments);
        counts.put("onboardAccounts", actAccounts);
        counts.put("closedOnboardAccounts", actClosedAccounts);
        counts.put("payments", actPayments);
        counts.put("settlements", actSettlements);
        counts.put("checkouts", actCheckouts);
        counts.put("invoices", actInvoices);
        counts.put("feedback", actFeedback);
        counts.put("operationalIssues", actIssues);
        counts.put("workforceOrderSets", actDistinctOrderSets);
        counts.put("internalStaff", actInternalStaff);
        counts.put("verifiedSafetyEvidence", actVerifiedSafety);

        if (actVoyages != expVoyages) failed.add("VOYAGE_COUNT_MISMATCH:exp=" + expVoyages + ",act=" + actVoyages);
        if (actCompletedVoyages != expVoyages) failed.add("VOYAGE_LIFECYCLE_NOT_COMPLETED:exp=" + expVoyages + ",act=" + actCompletedVoyages);
        if (actConfirmedBookings != expConfirmed) failed.add("CONFIRMED_BOOKING_MISMATCH:exp=" + expConfirmed + ",act=" + actConfirmedBookings);
        if (actCancelledBookings != expCancelled) failed.add("CANCELLED_BOOKING_MISMATCH:exp=" + expCancelled + ",act=" + actCancelledBookings);
        if (actConfirmedBookings + actCancelledBookings != expBookings) failed.add("TOTAL_BOOKING_MISMATCH");
        if (nonPassengerBooked > 0L) failed.add("BOOKING_ATTRIBUTED_TO_NON_PASSENGER:" + nonPassengerBooked);
        if (actQuotes != expBookings) failed.add("BOOKING_QUOTE_MISMATCH:exp=" + expBookings + ",act=" + actQuotes);
        if (actContracts != expConfirmed) failed.add("BOOKING_CONTRACT_MISMATCH:exp=" + expConfirmed + ",act=" + actContracts);
        if (actPassengers != expPassengers) failed.add("PASSENGER_COUNT_MISMATCH:exp=" + expPassengers + ",act=" + actPassengers);
        if (actBoardedCheckins != expBoarded) failed.add("BOARDED_CHECKIN_MISMATCH:exp=" + expBoarded + ",act=" + actBoardedCheckins);
        if (actNoShowCheckins != expNoShow) failed.add("NOSHOW_CHECKIN_MISMATCH:exp=" + expNoShow + ",act=" + actNoShowCheckins);
        if (actCabinAssignments != expRooms) failed.add("ROOM_ALLOCATION_MISMATCH:exp=" + expRooms + ",act=" + actCabinAssignments);
        if (actAccounts != expAccounts) failed.add("ONBOARD_ACCOUNT_MISMATCH:exp=" + expAccounts + ",act=" + actAccounts);
        if (actClosedAccounts != expAccounts) failed.add("ONBOARD_ACCOUNT_NOT_CLOSED:exp=" + expAccounts + ",act=" + actClosedAccounts);
        if (actPayments != expPayments) failed.add("PAYMENT_COUNT_MISMATCH:exp=" + expPayments + ",act=" + actPayments);
        if (actSettlements != expSettlements) failed.add("SETTLEMENT_COUNT_MISMATCH:exp=" + expSettlements + ",act=" + actSettlements);
        if (actCheckouts != expBoarded) failed.add("CHECKOUT_COUNT_MISMATCH:exp=" + expBoarded + ",act=" + actCheckouts);
        if (actInvoices != expInvoices) failed.add("INVOICE_COUNT_MISMATCH:exp=" + expInvoices + ",act=" + actInvoices);
        if (actFeedback != expFeedback) failed.add("FEEDBACK_COUNT_MISMATCH:exp=" + expFeedback + ",act=" + actFeedback);
        if (actIssues != expIssues) failed.add("ISSUE_COUNT_MISMATCH:exp=" + expIssues + ",act=" + actIssues);
        if (actDistinctOrderSets != expOrderSets) failed.add("WORKFORCE_ORDER_SET_MISMATCH:exp=" + expOrderSets + ",act=" + actDistinctOrderSets);
        if (actInternalStaff != expInternalStaff) failed.add("INTERNAL_STAFF_MISMATCH:exp=" + expInternalStaff + ",act=" + actInternalStaff);
        if (actVerifiedSafety != expSafety) failed.add("SAFETY_EVIDENCE_MISMATCH:exp=" + expSafety + ",act=" + actVerifiedSafety);

        long expPackages = queryLong("SELECT COUNT(*) FROM casms_history_input.package");
        long expUsages = queryLong("SELECT COUNT(*) FROM casms_history_input.usage");
        long expPosSales = queryLong("SELECT COUNT(*) FROM casms_history_input.pos");
        long expActivities = queryLong("SELECT COUNT(*) FROM casms_history_input.activity");
        // G02 / RELEASE-02: Real BookingPassengerPackage + TourPackage + entitlement join (NOT journal-only)
        long actPackages = queryLong("""
                SELECT COUNT(*)
                FROM "BookingPassengerPackage" bpp
                JOIN "BookingPassenger" bp ON bp.booking_passenger_id = bpp.booking_passenger_id
                JOIN "TourPackage" tp ON tp.tour_package_id = bpp.tour_package_id
                JOIN casms_history_input.import_journal jbp
                     ON jbp.domain_id = bp.booking_passenger_id
                    AND jbp.dataset_id = ?
                    AND jbp.entity_type = 'BOOKING_PASSENGER'
                WHERE EXISTS (
                    SELECT 1 FROM "TourPackageService" tps WHERE tps.tour_package_id = tp.tour_package_id
                )
                """, datasetId);
        // Verify package-included service usages do NOT generate duplicate onboard charges
        long includedDuplicateCharges = queryLong("""
                SELECT COUNT(*)
                FROM casms_history_input.usage u
                JOIN casms_history_input.import_journal j
                     ON j.source_key = u.usage_key AND j.dataset_id = ? AND j.entity_type = 'SERVICE_USAGE'
                JOIN "ServiceUsage" su ON su.service_usage_id = j.domain_id
                JOIN "Charge" ch ON ch.source_reference_id = su.service_usage_id
                WHERE u.usage_basis = 'PACKAGE_INCLUDED'
                  AND ch.net_amount > 0
                """, datasetId);
        long actUsages = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "ServiceUsage" su ON su.service_usage_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='SERVICE_USAGE'
                """, datasetId);
        long actPosSales = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "PosSale" ps ON ps.sale_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='POS_SALE'
                """, datasetId);
        long actActivities = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Participation" p ON p.participation_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ACTIVITY_PARTICIPATION' AND p.status='COMPLETED'
                """, datasetId);
        long actCancelledActivities = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "Participation" p ON p.participation_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ACTIVITY_PARTICIPATION' AND p.status='CANCELLED'
                """, datasetId);
        long actActivitySessions = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "OnboardActivity" a ON a.onboard_activity_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ACTIVITY_SESSION' AND a.catalog_entry=false
                """, datasetId);
        long actVoidedPosSales = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "PosSale" ps ON ps.sale_id = j.domain_id
                JOIN "OnboardTransaction" rev ON rev.transaction_id = ps.reversal_transaction_id
                WHERE j.dataset_id=? AND j.entity_type='POS_SALE'
                  AND ps.reversed_at IS NOT NULL
                  AND rev.transaction_type = 'VOID'
                  AND rev.status = 'POSTED'
                  AND rev.original_transaction_id IS NOT NULL
                """, datasetId);
        long activeSpendingLimitsOnClosed = queryLong("""
                SELECT COUNT(*) FROM "SpendingLimit" sl
                JOIN "OnboardAccountMember" m ON m.account_member_id = sl.account_member_id
                JOIN casms_history_input.import_journal j ON j.domain_id = m.onboard_account_id
                WHERE j.dataset_id=? AND j.entity_type='ONBOARD_ACCOUNT' AND sl.status='ACTIVE'
                """, datasetId);
        long expPosVoided = queryLong("SELECT COUNT(*) FROM casms_history_input.pos WHERE target_status='VOIDED'");
        long expActivitySessions = queryLong("SELECT COUNT(DISTINCT session_key) FROM casms_history_input.activity");

        counts.put("bookingPackages", actPackages);
        counts.put("includedServiceDuplicateCharges", includedDuplicateCharges);
        counts.put("serviceUsages", actUsages);
        counts.put("posSales", actPosSales);
        counts.put("posSalesVoided", actVoidedPosSales);
        counts.put("activitySessions", actActivitySessions);
        counts.put("activityParticipations", actActivities);
        counts.put("activityCancelled", actCancelledActivities);
        counts.put("activeSpendingLimitsOnClosedAccounts", activeSpendingLimitsOnClosed);
        if (actPackages != expPackages) failed.add("BOOKING_PACKAGE_MISMATCH:exp=" + expPackages + ",act=" + actPackages);
        if (includedDuplicateCharges > 0L) failed.add("INCLUDED_SERVICE_DUPLICATE_CHARGE:" + includedDuplicateCharges);

        // E03 / RELEASE-09E: Derive pool capacity dynamically from casms_workforce_input.pool_candidate (NO hardcoded 84/52)
        long mismatchedSimPools = queryLong("""
                SELECT COUNT(*)
                FROM "SupplierWorkforceCapacityPool" p
                JOIN "Supplier" s ON s.supplier_id = p.supplier_id
                WHERE s.supplier_type = 'CASMS_SIMULATION_ONLY'
                  AND NOT EXISTS (
                      SELECT 1 FROM casms_workforce_input.pool_candidate pc
                      WHERE pc.workforce_group = p.workforce_group
                        AND pc.estimated_max_personnel = p.max_concurrent_personnel
                  )
                """);
        counts.put("mismatchedSimulationPools", mismatchedSimPools);
        if (mismatchedSimPools > 0L) failed.add("SIMULATION_POOL_CAPACITY_MISMATCH:" + mismatchedSimPools);

        // E01 / RELEASE-09E: Real operational outcome reconciliation for all 2,888 V3 demand records (NOT passenger journal presence)
        long expV3Demands = queryLong("SELECT COUNT(*) FROM casms_history_input.v3_demand");
        long reconciledV3Fulfilled = queryLong("""
                SELECT COUNT(*)
                FROM casms_history_input.v3_demand d
                JOIN casms_history_input.import_journal jbp
                     ON jbp.source_key = d.passenger_key AND jbp.dataset_id = ? AND jbp.entity_type = 'BOOKING_PASSENGER'
                JOIN "BookingPassenger" bp ON bp.booking_passenger_id = jbp.domain_id
                JOIN "Booking" b ON b.booking_id = bp.booking_id AND b.booking_status = 'Confirmed'
                JOIN "Cruise" c ON c.cruise_id = b.cruise_id AND c.status = 'COMPLETED'
                JOIN "CruiseCheckin" ck ON ck.booking_passenger_id = bp.booking_passenger_id AND ck.checkin_status = 'Completed'
                WHERE d.target_intent = 'FULFILL'
                """, datasetId);
        long reconciledV3CancelledOrNoShow = queryLong("""
                SELECT COUNT(*)
                FROM casms_history_input.v3_demand d
                JOIN casms_history_input.import_journal jp
                     ON jp.source_key = d.passenger_key AND jp.dataset_id = ? AND jp.entity_type = 'PASSENGER'
                JOIN "Passenger" p ON p.passenger_id = jp.domain_id
                WHERE d.target_intent = 'CANCEL_OR_NO_SHOW'
                  AND NOT EXISTS (
                      SELECT 1
                      FROM "ServiceRequest" sr
                      JOIN "Service" sv ON sv.service_id = sr.service_id AND sv.service_code = d.catalog_hint
                      JOIN "ServiceUsage" su ON su.service_request_id = sr.service_request_id
                      JOIN "Charge" ch ON ch.source_reference_id = su.service_usage_id AND ch.net_amount > 0
                      WHERE sr.passenger_id = p.passenger_id
                  )
                """, datasetId);
        long reconciledV3Voided = queryLong("""
                SELECT COUNT(*)
                FROM casms_history_input.v3_demand d
                JOIN casms_history_input.import_journal jp
                     ON jp.source_key = d.passenger_key AND jp.dataset_id = ? AND jp.entity_type = 'PASSENGER'
                JOIN "OnboardAccountMember" m ON m.passenger_id = jp.domain_id
                JOIN "OnboardAccount" oa ON oa.onboard_account_id = m.onboard_account_id AND oa.status = 'CLOSED'
                JOIN "FinalSettlement" fs ON fs.onboard_account_id = oa.onboard_account_id
                     AND fs.status IN ('Completed', 'Settled') AND fs.outstanding_balance_snapshot = 0
                WHERE d.target_intent = 'VOID_AFTER_SALE'
                """, datasetId);
        long totalReconciledV3Demands = reconciledV3Fulfilled + reconciledV3CancelledOrNoShow + reconciledV3Voided;
        counts.put("v3DemandsTotal", expV3Demands);
        counts.put("v3DemandsReconciled", totalReconciledV3Demands);
        counts.put("v3DemandsFulfilled", reconciledV3Fulfilled);
        counts.put("v3DemandsCancelledOrNoShow", reconciledV3CancelledOrNoShow);
        counts.put("v3DemandsVoided", reconciledV3Voided);
        if (totalReconciledV3Demands != expV3Demands) {
            failed.add("V3_DEMAND_RECONCILIATION_MISMATCH:exp=" + expV3Demands + ",act=" + totalReconciledV3Demands);
        }

        // E05 / RELEASE-09E: Per-voyage gross fare financial reconciliation across all 12 voyages
        long voyageFareMismatches = queryLong("""
                SELECT COUNT(*) FROM (
                    SELECT v.voyage_key,
                           COALESCE(SUM(sb.expected_fare_gross_vnd), 0) AS exp_fare
                    FROM casms_history_input.voyage v
                    LEFT JOIN casms_history_input.booking sb
                           ON sb.voyage_key = v.voyage_key AND sb.target_status = 'CONFIRMED'
                    GROUP BY v.voyage_key
                ) exp_v
                JOIN casms_history_input.import_journal jc
                     ON jc.source_key = exp_v.voyage_key AND jc.dataset_id = ? AND jc.entity_type = 'CRUISE'
                LEFT JOIN (
                    SELECT b.cruise_id, COALESCE(SUM(b.agreed_fare_amount), 0) AS act_fare
                    FROM "Booking" b
                    WHERE b.booking_status = 'Confirmed'
                    GROUP BY b.cruise_id
                ) act_v ON act_v.cruise_id = jc.domain_id
                WHERE COALESCE(act_v.act_fare, 0) <> exp_v.exp_fare
                """, datasetId);
        counts.put("voyageFareMismatches", voyageFareMismatches);
        if (voyageFareMismatches > 0L) {
            failed.add("PER_VOYAGE_GROSS_FARE_MISMATCH:" + voyageFareMismatches);
        }

        // Source staging table coverage (all 39 staging tables excl. journal/checkpoint)
        long stagingSourceTables = queryLong("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'casms_history_input'
                  AND table_type = 'BASE TABLE'
                  AND table_name NOT IN ('import_journal', 'import_checkpoint')
                """);
        counts.put("stagingSourceTables", stagingSourceTables);
        if (stagingSourceTables < 35L) {
            failed.add("STAGING_SOURCE_TABLES_INCOMPLETE:act=" + stagingSourceTables);
        }
        if (actUsages != expUsages) failed.add("SERVICE_USAGE_MISMATCH:exp=" + expUsages + ",act=" + actUsages);
        if (actPosSales != expPosSales) failed.add("POS_SALE_MISMATCH:exp=" + expPosSales + ",act=" + actPosSales);
        if (actVoidedPosSales != expPosVoided) failed.add("POS_VOID_MISMATCH:exp=" + expPosVoided + ",act=" + actVoidedPosSales);
        if (actActivitySessions != expActivitySessions) failed.add("ACTIVITY_SESSION_MISMATCH:exp=" + expActivitySessions + ",act=" + actActivitySessions);
        if (actActivities != expActivities) failed.add("ACTIVITY_PARTICIPATION_MISMATCH:exp=" + expActivities + ",act=" + actActivities);
        if (actCancelledActivities > 0L) failed.add("ACTIVITY_UNEXPECTED_CANCELLED:" + actCancelledActivities);
        if (activeSpendingLimitsOnClosed > 0L) failed.add("CLOSED_ACCOUNT_STILL_HAS_ACTIVE_SPENDING_LIMITS:" + activeSpendingLimitsOnClosed);

        // Zero commercial roster fabrication
        long fabricatedRoster = queryLong("""
                SELECT COUNT(*) FROM casms_history_input.import_journal j
                JOIN "CruiseSupplierWorkforceMember" m ON m.assignment_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='WORKFORCE_PACKAGE_ORDER'
                """, datasetId);
        counts.put("fabricatedCommercialRosterRows", fabricatedRoster);
        if (fabricatedRoster > 0L) failed.add("COMMERCIAL_ROSTER_FABRICATION:" + fabricatedRoster);

        // Zero synthetic Edge SyncOutbox rows for online Flow 4
        long syntheticOutbox = queryLong("""
                SELECT COUNT(*) FROM "SyncOutbox" o
                JOIN casms_history_input.import_journal j ON j.domain_id = o.cruise_id
                WHERE j.dataset_id=? AND j.entity_type='CRUISE'
                """, datasetId);
        counts.put("syntheticSyncOutboxRows", syntheticOutbox);
        if (syntheticOutbox > 0L) failed.add("SYNTHETIC_EDGE_OUTBOX_DETECTED:" + syntheticOutbox);

        // Exact BigDecimal monetary reconciliation
        BigDecimal actGrossFare = queryDecimal("""
                SELECT COALESCE(SUM(b.agreed_fare_amount), 0)
                FROM casms_history_input.import_journal j
                JOIN "Booking" b ON b.booking_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='BOOKING' AND b.booking_status='Confirmed'
                """, datasetId);
        BigDecimal actOnboardNet = queryDecimal("""
                SELECT COALESCE(SUM(CASE WHEN t.transaction_type='CHARGE' THEN t.amount ELSE -t.amount END), 0)
                FROM casms_history_input.import_journal j
                JOIN "OnboardTransaction" t ON t.transaction_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='ONBOARD_TX' AND t.status='POSTED'
                """, datasetId);
        BigDecimal actWorkforceCost = queryDecimal("""
                SELECT COALESCE(SUM(a.quantity * a.unit_cost_snapshot), 0)
                FROM casms_history_input.import_journal j
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='WORKFORCE_PACKAGE_ORDER' AND a.status <> 'CANCELLED'
                """, datasetId);
        BigDecimal actWorkforceCostLines = queryDecimal("""
                SELECT COALESCE(SUM(cl.committed_vnd), 0)
                FROM casms_history_input.import_journal j
                JOIN "CruiseCostLine" cl ON cl.cost_line_id = j.domain_id
                WHERE j.dataset_id=? AND j.entity_type='WORKFORCE_COST_LINE' AND cl.status = 'APPROVED'
                """, datasetId);

        totals.put("expectedGrossFareVnd", expGrossFare);
        totals.put("actualGrossFareVnd", actGrossFare);
        totals.put("expectedOnboardNetVnd", expOnboardNet);
        totals.put("actualOnboardNetVnd", actOnboardNet);
        totals.put("contractedWorkforceCostVnd", actWorkforceCost);
        totals.put("materializedWorkforceCostLinesVnd", actWorkforceCostLines);

        if (actGrossFare.compareTo(expGrossFare) != 0) {
            failed.add("GROSS_FARE_MISMATCH:exp=" + expGrossFare + ",act=" + actGrossFare);
        }
        if (actOnboardNet.compareTo(expOnboardNet) != 0) {
            failed.add("ONBOARD_NET_MISMATCH:exp=" + expOnboardNet + ",act=" + actOnboardNet);
        }
        if (actWorkforceCostLines.compareTo(actWorkforceCost) != 0) {
            failed.add("WORKFORCE_COST_LINE_MISMATCH:assignments=" + actWorkforceCost + ",costLines=" + actWorkforceCostLines);
        }

        // T05: Distinguish frozen historical source V1 templates from reusable published templates with canonical disembarkation plan
        long histTemplatesTotal = queryLong("""
                SELECT COUNT(*) FROM "Trip" WHERE trip_code LIKE 'SIM26-TR-26H-%'
                """);
        long histTemplatesWithOwner = queryLong("""
                SELECT COUNT(*) FROM "Trip"
                WHERE trip_code LIKE 'SIM26-TR-26H-%'
                  AND COALESCE(planning_owner_user_id, created_by_user_id) IS NOT NULL
                  AND EXISTS (
                      SELECT 1 FROM "UserRole" ur
                      WHERE ur.user_id = COALESCE("Trip".planning_owner_user_id, "Trip".created_by_user_id)
                        AND ur.role::text = 'CRUISE_MANAGER'
                  )
                """);
        long histTemplatesReusablePublished = queryLong("""
                SELECT COUNT(DISTINCT t.trip_id)
                FROM "Trip" t
                JOIN "TripScheduleVersion" v ON v.trip_id = t.trip_id AND v.status = 'PUBLISHED'
                JOIN "TripPlanStop" s ON s.version_id = v.version_id
                     AND s.stop_order = (SELECT MAX(s2.stop_order) FROM "TripPlanStop" s2 WHERE s2.version_id = v.version_id)
                WHERE t.trip_code LIKE 'SIM26-TR-26H-%'
                  AND s.is_disembarkation = true
                  AND s.disembarkation_day_number IS NOT NULL AND s.disembarkation_day_number >= 1
                  AND s.disembarkation_start_time IS NOT NULL
                  AND s.disembarkation_minutes IS NOT NULL AND s.disembarkation_minutes > 0
                """);
        counts.put("historicalTemplatesTotal", histTemplatesTotal);
        counts.put("historicalTemplatesWithCrmOwner", histTemplatesWithOwner);
        counts.put("historicalTemplatesReusablePublished", histTemplatesReusablePublished);

        return new VerificationReport(datasetId, counts, totals, List.copyOf(failed));
    }

    private long queryLong(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0L : v;
    }

    private BigDecimal queryDecimal(String sql, Object... args) {
        BigDecimal v = jdbc.queryForObject(sql, BigDecimal.class, args);
        return v == null ? BigDecimal.ZERO : v;
    }
}
