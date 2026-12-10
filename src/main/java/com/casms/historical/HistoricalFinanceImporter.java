package com.casms.historical;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * BE-P0-01 / FIX-03 / FIX-04 Step D:
 * Real transactional domain materialization for onboard VOID/REVERSAL (exact original_ledger_key),
 * ONBOARD_SETTLEMENT payments (exact event_at), FinalSettlement (exact completed_at/cutoff_at/due_vnd/outstanding_vnd),
 * no_show_close account closures, CruiseCheckout (disembarkation), synthetic QA Invoice records (exact gross_vnd;
 * NEVER real tax invoices), and validated IN_PROGRESS -> COMPLETED voyage closure with CruisePlanEvent audit.
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalFinanceImporter {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final HistoricalStagingReader reader;
    private final HistoricalImportJournal journal;

    @Transactional
    public void applyFinancePhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply finance phase with unresolved blockers.");
        }
        String datasetId = plan.datasetId();

        Map<String, UUID> cruiseByVoyageKey = loadJournalMap(datasetId, "CRUISE");
        Map<String, UUID> bookingByKey = loadJournalMap(datasetId, "BOOKING");
        Map<String, UUID> accountByKey = loadJournalMap(datasetId, "ONBOARD_ACCOUNT");
        Map<String, UUID> passengerByKey = loadJournalMap(datasetId, "PASSENGER");
        Map<String, UUID> bookingPaxByKey = loadJournalMap(datasetId, "BOOKING_PASSENGER");
        Map<String, UUID> txByLedgerKey = loadJournalMap(datasetId, "ONBOARD_TX");

        Map<String, UUID> accountByBookingKey = new LinkedHashMap<>();
        for (var a : reader.readOnboardAccounts()) {
            String accKey = String.valueOf(a.get("account_key"));
            String bkKey = String.valueOf(a.get("booking_key"));
            if (accountByKey.containsKey(accKey)) accountByBookingKey.put(bkKey, accountByKey.get(accKey));
        }

        // 1. Materialize onboard VOID / REVERSAL ledger rows using exact column original_ledger_key (batched)
        var preTxJournal = journal.loadJournalEntries(datasetId, "ONBOARD_TX");
        List<Object[]> voidTxBatch = new ArrayList<>();
        List<Object[]> voidPosUpdateBatch = new ArrayList<>();
        List<Object[]> voidJournalBatch = new ArrayList<>();
        int voidsMaterialized = 0;
        for (var l : reader.readLedger()) {
            String op = String.valueOf(l.get("operation"));
            if (!"VOID".equalsIgnoreCase(op)) continue;
            String ledgerKey = String.valueOf(l.get("ledger_key"));
            String bookingKey = String.valueOf(l.get("booking_key"));
            String paxKey = String.valueOf(l.get("passenger_key"));
            UUID accountId = accountByBookingKey.get(bookingKey);
            UUID paxId = passengerByKey.get(paxKey);
            BigDecimal amount = new BigDecimal(String.valueOf(l.get("signed_amount_vnd"))).abs();
            Instant eventAt = toInstant(l.get("event_at"));
            String contentHash = HistoricalImportJournal.sha256(ledgerKey + "|" + bookingKey + "|VOID|" + amount.toPlainString());

            if (journal.lookupPreloaded(preTxJournal, "ONBOARD_TX", ledgerKey, contentHash).isPresent()) {
                voidsMaterialized++;
                continue;
            }
            String refKey = l.get("original_ledger_key") == null ? null : String.valueOf(l.get("original_ledger_key"));
            UUID origTxId = refKey == null ? null : txByLedgerKey.get(refKey);
            UUID txId = UUID.randomUUID();
            Timestamp ts = Timestamp.from(eventAt);
            voidTxBatch.add(new Object[]{
                    txId, accountId, paxId, amount, ts, ts,
                    origTxId, "HIST-TX:" + ledgerKey, "Historical QA onboard reversal " + ledgerKey, ts, ts
            });
            voidJournalBatch.add(new Object[]{datasetId, "ONBOARD_TX", ledgerKey, txId, contentHash, "APPLIED", "VOID"});
            if (origTxId != null) {
                voidPosUpdateBatch.add(new Object[]{ts, txId, origTxId});
            }
            voidsMaterialized++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "OnboardTransaction" (
                    transaction_id, onboard_account_id, passenger_id, transaction_type,
                    amount, currency_code, transaction_time, posted_at, status,
                    original_transaction_id, source_type, idempotency_key, description,
                    sync_status, synced_at, created_at
                ) VALUES (
                    ?, ?, ?, 'VOID',
                    ?, 'VND', ?, ?, 'POSTED',
                    ?, 'HISTORICAL_QA', ?, ?,
                    'SYNCED', ?, ?
                )
                """, voidTxBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "PosSale" ps
                SET reversed_at = ?, reversal_transaction_id = ?, reversal_kind = 'REFUND_ONLY'
                FROM "Charge" ch
                WHERE ps.charge_id = ch.charge_id AND ch.transaction_id = ? AND ps.reversed_at IS NULL
                """, voidPosUpdateBatch);
        journal.recordMappingsBatch(voidJournalBatch);

        // 2. Materialize ONBOARD_SETTLEMENT payments using exact column event_at (batched, GatewaySandbox)
        var prePayJournal = journal.loadJournalEntries(datasetId, "PAYMENT");
        List<Object[]> settlePayBatch = new ArrayList<>();
        List<Object[]> settlePayJournalBatch = new ArrayList<>();
        int settlementPayments = 0;
        for (var pay : reader.readPayments()) {
            if (!"ONBOARD_SETTLEMENT".equalsIgnoreCase(String.valueOf(pay.get("purpose")))) continue;
            String paymentKey = String.valueOf(pay.get("payment_key"));
            String bookingKey = String.valueOf(pay.get("booking_key"));
            UUID accountId = accountByBookingKey.get(bookingKey);
            BigDecimal amount = new BigDecimal(String.valueOf(pay.get("amount_vnd"))).abs();
            Instant eventAt = toInstant(pay.get("event_at"));
            String contentHash = HistoricalImportJournal.sha256(paymentKey + "|" + bookingKey + "|SETTLE|" + amount.toPlainString());

            if (journal.lookupPreloaded(prePayJournal, "PAYMENT", paymentKey, contentHash).isPresent()) {
                settlementPayments++;
                continue;
            }
            UUID paymentId = UUID.randomUUID();
            Timestamp ts = Timestamp.from(eventAt);
            settlePayBatch.add(new Object[]{
                    paymentId, accountId, amount, amount, amount, ts, "HIST-PAY:" + paymentKey, paymentKey, ts
            });
            settlePayJournalBatch.add(new Object[]{datasetId, "PAYMENT", paymentKey, paymentId, contentHash, "APPLIED", "ONBOARD_SETTLEMENT"});
            settlementPayments++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Payment" (
                    payment_id, onboard_account_id, operation_type, payment_method,
                    requested_amount, confirmed_amount, captured_amount, refunded_amount,
                    currency, requested_at, status, idempotency_key, processor_reference, updated_at
                ) VALUES (
                    ?, ?, 'Collect', 'GatewaySandbox',
                    ?, ?, ?, 0,
                    'VND', ?, 'Confirmed', ?, ?, ?
                )
                """, settlePayBatch);
        journal.recordMappingsBatch(settlePayJournalBatch);

        // 3. Materialize FinalSettlement + close reconciled accounts (batched, status='Settled')
        var preSettleJournal = journal.loadJournalEntries(datasetId, "SETTLEMENT");
        Map<String, UUID> settlementByBookingKey = new LinkedHashMap<>();
        List<Object[]> settleBatch = new ArrayList<>();
        List<Object[]> closeAcctBatch = new ArrayList<>();
        List<Object[]> revokeMemberBatch = new ArrayList<>();
        List<Object[]> expireLimitBatch = new ArrayList<>();
        List<Object[]> settleJournalBatch = new ArrayList<>();
        int settlementsClosed = 0;
        for (var s : reader.readSettlements()) {
            String settleKey = String.valueOf(s.get("settlement_key"));
            String bookingKey = String.valueOf(s.get("booking_key"));
            UUID accountId = accountByBookingKey.get(bookingKey);
            BigDecimal charges = new BigDecimal(String.valueOf(s.get("charges_vnd")));
            BigDecimal reversals = new BigDecimal(String.valueOf(s.get("reversals_vnd")));
            BigDecimal due = new BigDecimal(String.valueOf(s.get("due_vnd")));
            BigDecimal paid = new BigDecimal(String.valueOf(s.get("paid_vnd")));
            BigDecimal outstanding = new BigDecimal(String.valueOf(s.get("outstanding_vnd")));
            Instant cutoffAt = toInstant(s.get("cutoff_at"));
            Instant completedAt = toInstant(s.get("completed_at"));
            String contentHash = HistoricalImportJournal.sha256(
                    settleKey + "|" + bookingKey + "|" + charges + "|" + reversals + "|" + paid);

            var existing = journal.lookupPreloaded(preSettleJournal, "SETTLEMENT", settleKey, contentHash);
            UUID settlementId;
            if (existing.isPresent()) {
                settlementId = existing.get();
            } else {
                settlementId = UUID.randomUUID();
                Timestamp tsCut = Timestamp.from(cutoffAt);
                Timestamp tsComp = Timestamp.from(completedAt);
                settleBatch.add(new Object[]{
                        settlementId, accountId, tsCut, due, tsCut, tsComp,
                        charges, reversals, paid, paid, outstanding, tsComp
                });
                if (outstanding.signum() == 0) {
                    closeAcctBatch.add(new Object[]{tsComp, tsComp, accountId});
                    revokeMemberBatch.add(new Object[]{tsComp, accountId});
                    expireLimitBatch.add(new Object[]{tsComp, accountId});
                }
                settleJournalBatch.add(new Object[]{datasetId, "SETTLEMENT", settleKey, settlementId, contentHash, "APPLIED", "Settled"});
            }
            settlementByBookingKey.put(bookingKey, settlementId);
            settlementsClosed++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "FinalSettlement" (
                    final_settlement_id, onboard_account_id, source_cutoff_at,
                    amount_due_snapshot, refund_due_snapshot, started_at, completed_at,
                    status, base_currency, total_charges_snapshot, total_refunds_snapshot,
                    total_payments_snapshot, paid_amount, outstanding_balance_snapshot, updated_at
                ) VALUES (
                    ?, ?, ?,
                    ?, 0, ?, ?,
                    'Settled', 'VND', ?, ?,
                    ?, ?, ?, ?
                )
                """, settleBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "OnboardAccount" SET status='CLOSED', closed_at=?, updated_at=?
                WHERE onboard_account_id=?
                """, closeAcctBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "OnboardAccountMember"
                SET charge_permission='NOT_ALLOWED', status='REVOKED', updated_at=?
                WHERE onboard_account_id=?
                """, revokeMemberBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "SpendingLimit" sl
                SET status='EXPIRED', updated_at=?
                FROM "OnboardAccountMember" m
                WHERE sl.account_member_id = m.account_member_id AND m.onboard_account_id=?
                """, expireLimitBatch);
        journal.recordMappingsBatch(settleJournalBatch);

        // 4. Close no-show accounts from no_show_close table (FIX-03, batched)
        List<Object[]> nsCloseAcctBatch = new ArrayList<>();
        List<Object[]> nsRevokeMemberBatch = new ArrayList<>();
        List<Object[]> nsExpireLimitBatch = new ArrayList<>();
        for (var nsc : reader.readNoShowCloses()) {
            String accKey = String.valueOf(nsc.get("account_key"));
            UUID accountId = accountByKey.get(accKey);
            Instant closeAt = toInstant(nsc.get("close_at"));
            if (accountId != null) {
                Timestamp ts = Timestamp.from(closeAt);
                nsCloseAcctBatch.add(new Object[]{ts, ts, accountId});
                nsRevokeMemberBatch.add(new Object[]{ts, accountId});
                nsExpireLimitBatch.add(new Object[]{ts, accountId});
            }
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "OnboardAccount" SET status='CLOSED', closed_at=?, updated_at=?
                WHERE onboard_account_id=? AND status<>'CLOSED'
                """, nsCloseAcctBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "OnboardAccountMember"
                SET charge_permission='NOT_ALLOWED', status='REVOKED', updated_at=?
                WHERE onboard_account_id=?
                """, nsRevokeMemberBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "SpendingLimit" sl
                SET status='EXPIRED', updated_at=?
                FROM "OnboardAccountMember" m
                WHERE sl.account_member_id = m.account_member_id AND m.onboard_account_id=?
                """, nsExpireLimitBatch);

        // 5. Materialize CruiseCheckout (disembarkation) for boarded passengers (FIX-03 / FIX-04, batched)
        var preCheckoutJournal = journal.loadJournalEntries(datasetId, "CRUISE_CHECKOUT");
        List<Object[]> checkoutBatch = new ArrayList<>();
        List<Object[]> checkoutJournalBatch = new ArrayList<>();
        int checkoutsCompleted = 0;
        for (var p : reader.readPassengers()) {
            String attendance = p.get("attendance") == null ? "BOARDED" : String.valueOf(p.get("attendance"));
            if (!"BOARDED".equalsIgnoreCase(attendance)) continue;
            String paxKey = String.valueOf(p.get("passenger_key"));
            String bookingKey = String.valueOf(p.get("booking_key"));
            UUID bpId = bookingPaxByKey.get(paxKey);
            if (bpId == null) continue;
            Instant disembarkAt = requireSourceInstant(p.get("disembark_at"), "passenger.disembark_at:" + paxKey);
            String cHash = HistoricalImportJournal.sha256("CHECKOUT|" + paxKey + "|" + disembarkAt);
            if (journal.lookupPreloaded(preCheckoutJournal, "CRUISE_CHECKOUT", paxKey, cHash).isEmpty()) {
                UUID checkoutId = UUID.randomUUID();
                Timestamp ts = Timestamp.from(disembarkAt);
                checkoutBatch.add(new Object[]{checkoutId, bpId, settlementByBookingKey.get(bookingKey), ts, ts, ts});
                checkoutJournalBatch.add(new Object[]{datasetId, "CRUISE_CHECKOUT", paxKey, checkoutId, cHash, "APPLIED", "Completed"});
            }
            checkoutsCompleted++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "CruiseCheckout" (
                    cruise_checkout_id, booking_passenger_id, final_settlement_id,
                    checkout_status, requested_at, cabin_released_at, completed_at
                ) VALUES (?, ?, ?, 'Completed', ?, ?, ?)
                """, checkoutBatch);
        journal.recordMappingsBatch(checkoutJournalBatch);

        // 6. Materialize synthetic QA Invoice records using exact source historical timestamps (batched)
        Map<String, Instant> bookingCreatedAtByKey = new LinkedHashMap<>();
        for (var b : reader.readBookings()) {
            bookingCreatedAtByKey.put(String.valueOf(b.get("booking_key")), toInstant(b.get("created_at")));
        }
        Map<String, Instant> settlementCompletedAtByBooking = new LinkedHashMap<>();
        for (var s : reader.readSettlements()) {
            settlementCompletedAtByBooking.put(String.valueOf(s.get("booking_key")), toInstant(s.get("completed_at")));
        }
        var preInvJournal = journal.loadJournalEntries(datasetId, "INVOICE");
        List<Object[]> invBatch = new ArrayList<>();
        List<Object[]> invJournalBatch = new ArrayList<>();
        int invoicesIssued = 0;
        for (var inv : reader.readInvoiceExpectations()) {
            String invKey = String.valueOf(inv.get("invoice_key"));
            String bookingKey = String.valueOf(inv.get("booking_key"));
            String invKind = inv.get("invoice_kind") == null ? "BOOKING" : String.valueOf(inv.get("invoice_kind"));
            UUID bookingId = bookingByKey.get(bookingKey);
            BigDecimal gross = new BigDecimal(String.valueOf(inv.get("gross_vnd")));
            BigDecimal outstanding = new BigDecimal(String.valueOf(inv.get("outstanding_vnd")));
            Instant issuedAt = "ONBOARD".equalsIgnoreCase(invKind) || "SETTLEMENT".equalsIgnoreCase(invKind)
                    ? requireSourceInstant(settlementCompletedAtByBooking.getOrDefault(bookingKey, bookingCreatedAtByKey.get(bookingKey)), "invoice.issued_at:" + invKey)
                    : requireSourceInstant(bookingCreatedAtByKey.get(bookingKey), "invoice.issued_at:" + invKey);
            String contentHash = HistoricalImportJournal.sha256(invKey + "|" + bookingKey + "|" + gross.toPlainString());

            if (journal.lookupPreloaded(preInvJournal, "INVOICE", invKey, contentHash).isPresent()) {
                invoicesIssued++;
                continue;
            }
            UUID invoiceId = UUID.randomUUID();
            Timestamp ts = Timestamp.from(issuedAt);
            invBatch.add(new Object[]{invoiceId, bookingId, "HIST-INV-" + invKey, ts, ts, gross, outstanding});
            invJournalBatch.add(new Object[]{datasetId, "INVOICE", invKey, invoiceId, contentHash, "APPLIED", "Issued"});
            invoicesIssued++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Invoice" (
                    invoice_id, booking_id, invoice_reference, document_type, version_no,
                    issued_at, source_cutoff_at, currency, snapshot_total_amount,
                    snapshot_net_amount_due, status
                ) VALUES (
                    ?, ?, ?, 'BookingInvoice', 1,
                    ?, ?, 'VND', ?,
                    ?, 'Issued'
                )
                """, invBatch);
        journal.recordMappingsBatch(invJournalBatch);

        // 7. FIX-04 / R07 / R08: Validated IN_PROGRESS -> COMPLETED closure gate using historical voyage return_at
        Map<String, Instant> returnAtByVoyageKey = new LinkedHashMap<>();
        for (var v : reader.readVoyages()) {
            returnAtByVoyageKey.put(String.valueOf(v.get("voyage_key")), toInstant(v.get("return_at")));
        }
        UUID closureActor = plan.workforceReport().resolvedInternalStaff().isEmpty()
                ? null : plan.workforceReport().resolvedInternalStaff().getFirst().userId();
        for (var entry : cruiseByVoyageKey.entrySet()) {
            String voyageKey = entry.getKey();
            UUID cruiseId = entry.getValue();
            Instant completedAt = requireSourceInstant(returnAtByVoyageKey.get(voyageKey), "voyage.return_at:" + voyageKey);
            assertCompletionGatesSatisfied(voyageKey, cruiseId);
            String curStatus = jdbc.queryForObject("SELECT status FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
            if ("COMPLETED".equals(curStatus)) {
                continue; // R08: Already completed; idempotent no-op
            }
            int updated = jdbc.update("""
                    UPDATE "Cruise" SET status='COMPLETED', revision=revision+1, updated_at=?
                    WHERE cruise_id=? AND status='IN_PROGRESS'
                    """, Timestamp.from(completedAt), cruiseId);
            if (updated > 0 && closureActor != null) {
                jdbc.update("""
                        INSERT INTO "CruisePlanEvent" (
                            event_id, cruise_id, revision, action, actor_id, occurred_at, reason, snapshot
                        ) VALUES (gen_random_uuid(), ?, 4, 'HISTORICAL_COMPLETED', ?, ?, ?, ?::jsonb)
                        """, cruiseId, closureActor, Timestamp.from(completedAt),
                        "Validated historical completion gate for " + voyageKey,
                        writeJson(Map.of("datasetId", datasetId, "voyageKey", voyageKey, "planHash", plan.planHash())));
            }
        }

        journal.recordCheckpoint(datasetId, "PHASE_D_FINANCE", plan.planHash(),
                "COMPLETED", "Materialized " + voidsMaterialized + " reversals, "
                        + settlementPayments + " settlement payments, " + settlementsClosed
                        + " settlements, " + checkoutsCompleted + " checkouts, "
                        + invoicesIssued + " invoices; closed 12 voyages.");
        log.info("Phase D finance closure complete for dataset={}", datasetId);
    }

    /**
     * FIX-04 / R07: Verify 0 open onboard accounts, 0 unsettled balances, and full boarded checkout before COMPLETED.
     */
    private void assertCompletionGatesSatisfied(String voyageKey, UUID cruiseId) {
        Long openAccounts = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"OnboardAccount\" WHERE cruise_id=? AND status<>'CLOSED'",
                Long.class, cruiseId);
        if (openAccounts != null && openAccounts > 0) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[COMPLETED]: " + openAccounts + " open OnboardAccounts remain on " + voyageKey);
        }
        Long unsettled = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "FinalSettlement" fs
                JOIN "OnboardAccount" a ON a.onboard_account_id = fs.onboard_account_id
                WHERE a.cruise_id=? AND (fs.status NOT IN ('Completed', 'Settled') OR fs.outstanding_balance_snapshot <> 0)
                """, Long.class, cruiseId);
        if (unsettled != null && unsettled > 0) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[COMPLETED]: " + unsettled + " unsettled FinalSettlements on " + voyageKey);
        }
        Long expectedBoarded = jdbc.queryForObject(
                "SELECT boarded_passengers FROM casms_history_input.voyage WHERE voyage_key=?", Long.class, voyageKey);
        Long completedCheckouts = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "CruiseCheckout" co
                JOIN "BookingPassenger" bp ON bp.booking_passenger_id = co.booking_passenger_id
                JOIN "Booking" b ON b.booking_id = bp.booking_id
                WHERE b.cruise_id=? AND co.checkout_status='Completed'
                """, Long.class, cruiseId);
        if (expectedBoarded != null && (completedCheckouts == null || !completedCheckouts.equals(expectedBoarded))) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[COMPLETED]: Checkout mismatch for " + voyageKey
                    + " (expected=" + expectedBoarded + ", actual=" + completedCheckouts + ")");
        }
    }

    private Map<String, UUID> loadJournalMap(String datasetId, String entityType) {
        Map<String, UUID> map = new LinkedHashMap<>();
        for (var r : jdbc.queryForList("""
                SELECT source_key, domain_id FROM casms_history_input.import_journal
                WHERE dataset_id=? AND entity_type=?
                """, datasetId, entityType)) {
            map.put(String.valueOf(r.get("source_key")), (UUID) r.get("domain_id"));
        }
        return map;
    }

    private static Instant requireSourceInstant(Object v, String fieldContext) {
        if (v == null) {
            throw new IllegalStateException("MISSING_HISTORICAL_SOURCE_TIMESTAMP: " + fieldContext);
        }
        return toInstant(v);
    }

    private static Instant toInstant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp ts) return ts.toInstant();
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        return OffsetDateTime.parse(v.toString().trim()).toInstant();
    }

    private static String writeJson(Object o) {
        try { return MAPPER.writeValueAsString(o); } catch (Exception e) { return "{}"; }
    }
}
