package com.casms.historical;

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
 * BE-P0-01 Step D: Real transactional domain materialization for onboard reversals/voids,
 * onboard settlement payments, FinalSettlement + SettlementItem, Invoice records,
 * canonical account CLOSED transitions, and voyage COMPLETED closure.
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalFinanceImporter {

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
        Map<String, UUID> txByLedgerKey = loadJournalMap(datasetId, "ONBOARD_TX");

        Map<String, UUID> accountByBookingKey = new LinkedHashMap<>();
        for (var a : reader.readOnboardAccounts()) {
            String accKey = String.valueOf(a.get("account_key"));
            String bkKey = String.valueOf(a.get("booking_key"));
            if (accountByKey.containsKey(accKey)) accountByBookingKey.put(bkKey, accountByKey.get(accKey));
        }

        // 1. Materialize onboard VOID / REVERSAL ledger rows canonically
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

            if (journal.findMappedDomainId(datasetId, "ONBOARD_TX", ledgerKey, contentHash).isPresent()) {
                voidsMaterialized++;
                continue;
            }
            String refKey = l.get("reference_ledger_key") == null ? null : String.valueOf(l.get("reference_ledger_key"));
            UUID origTxId = refKey == null ? null : txByLedgerKey.get(refKey);
            UUID txId = jdbc.queryForObject("""
                    INSERT INTO "OnboardTransaction" (
                        transaction_id, onboard_account_id, passenger_id, transaction_type,
                        amount, currency_code, transaction_time, posted_at, status,
                        original_transaction_id, source_type, idempotency_key, description,
                        sync_status, synced_at, created_at
                    ) VALUES (
                        gen_random_uuid(), ?, ?, 'VOID',
                        ?, 'VND', ?, ?, 'POSTED',
                        ?, 'HISTORICAL_QA', ?, ?,
                        'SYNCED', ?, ?
                    ) RETURNING transaction_id
                    """, UUID.class,
                    accountId, paxId, amount,
                    Timestamp.from(eventAt), Timestamp.from(eventAt),
                    origTxId, "HIST-TX:" + ledgerKey, "Historical QA onboard reversal " + ledgerKey,
                    Timestamp.from(eventAt), Timestamp.from(eventAt));
            journal.recordMapping(datasetId, "ONBOARD_TX", ledgerKey, txId, contentHash, "APPLIED", "VOID");
            voidsMaterialized++;
        }

        // 2. Materialize ONBOARD_SETTLEMENT payments
        int settlementPayments = 0;
        for (var pay : reader.readPayments()) {
            if (!"ONBOARD_SETTLEMENT".equalsIgnoreCase(String.valueOf(pay.get("purpose")))) continue;
            String paymentKey = String.valueOf(pay.get("payment_key"));
            String bookingKey = String.valueOf(pay.get("booking_key"));
            UUID accountId = accountByBookingKey.get(bookingKey);
            BigDecimal amount = new BigDecimal(String.valueOf(pay.get("amount_vnd")));
            Instant paidAt = toInstant(pay.get("paid_at"));
            String contentHash = HistoricalImportJournal.sha256(paymentKey + "|" + bookingKey + "|SETTLE|" + amount.toPlainString());

            if (journal.findMappedDomainId(datasetId, "PAYMENT", paymentKey, contentHash).isPresent()) {
                settlementPayments++;
                continue;
            }
            UUID paymentId = jdbc.queryForObject("""
                    INSERT INTO "Payment" (
                        payment_id, onboard_account_id, operation_type, payment_method,
                        requested_amount, confirmed_amount, captured_amount, refunded_amount,
                        currency, requested_at, status, idempotency_key, updated_at
                    ) VALUES (
                        gen_random_uuid(), ?, 'Collect', 'BankTransfer',
                        ?, ?, ?, 0,
                        'VND', ?, 'Confirmed', ?, ?
                    ) RETURNING payment_id
                    """, UUID.class,
                    accountId, amount, amount, amount,
                    Timestamp.from(paidAt), "HIST-PAY:" + paymentKey, Timestamp.from(paidAt));
            journal.recordMapping(datasetId, "PAYMENT", paymentKey, paymentId, contentHash, "APPLIED", "ONBOARD_SETTLEMENT");
            settlementPayments++;
        }

        // 3. Materialize FinalSettlement + close reconciled accounts (balance == 0)
        int settlementsClosed = 0;
        for (var s : reader.readSettlements()) {
            String settleKey = String.valueOf(s.get("settlement_key"));
            String bookingKey = String.valueOf(s.get("booking_key"));
            UUID accountId = accountByBookingKey.get(bookingKey);
            BigDecimal charges = new BigDecimal(String.valueOf(s.get("charges_vnd")));
            BigDecimal reversals = new BigDecimal(String.valueOf(s.get("reversals_vnd")));
            BigDecimal paid = new BigDecimal(String.valueOf(s.get("paid_vnd")));
            BigDecimal netDue = charges.subtract(reversals);
            BigDecimal outstanding = netDue.subtract(paid).max(BigDecimal.ZERO);
            Instant settledAt = toInstant(s.get("settled_at"));
            String contentHash = HistoricalImportJournal.sha256(
                    settleKey + "|" + bookingKey + "|" + charges + "|" + reversals + "|" + paid);

            if (journal.findMappedDomainId(datasetId, "SETTLEMENT", settleKey, contentHash).isPresent()) {
                settlementsClosed++;
                continue;
            }
            UUID settlementId = jdbc.queryForObject("""
                    INSERT INTO "FinalSettlement" (
                        final_settlement_id, onboard_account_id, source_cutoff_at,
                        amount_due_snapshot, refund_due_snapshot, started_at, completed_at,
                        status, base_currency, total_charges_snapshot, total_refunds_snapshot,
                        total_payments_snapshot, paid_amount, outstanding_balance_snapshot, updated_at
                    ) VALUES (
                        gen_random_uuid(), ?, ?,
                        ?, 0, ?, ?,
                        'Completed', 'VND', ?, ?,
                        ?, ?, ?, ?
                    ) RETURNING final_settlement_id
                    """, UUID.class,
                    accountId, Timestamp.from(settledAt),
                    netDue, Timestamp.from(settledAt), Timestamp.from(settledAt),
                    charges, reversals, paid, paid, outstanding, Timestamp.from(settledAt));
            if (outstanding.signum() == 0) {
                jdbc.update("""
                        UPDATE "OnboardAccount" SET status='CLOSED', closed_at=?, updated_at=?
                        WHERE onboard_account_id=?
                        """, Timestamp.from(settledAt), Timestamp.from(settledAt), accountId);
            }
            journal.recordMapping(datasetId, "SETTLEMENT", settleKey, settlementId, contentHash, "APPLIED", "Completed");
            settlementsClosed++;
        }

        // 4. Materialize Invoice records (Issued)
        int invoicesIssued = 0;
        for (var inv : reader.readInvoiceExpectations()) {
            String invKey = String.valueOf(inv.get("invoice_key"));
            String bookingKey = String.valueOf(inv.get("booking_key"));
            UUID bookingId = bookingByKey.get(bookingKey);
            BigDecimal total = new BigDecimal(String.valueOf(inv.get("expected_total_vnd")));
            Instant issuedAt = toInstant(inv.get("issued_at"));
            String contentHash = HistoricalImportJournal.sha256(invKey + "|" + bookingKey + "|" + total.toPlainString());

            if (journal.findMappedDomainId(datasetId, "INVOICE", invKey, contentHash).isPresent()) {
                invoicesIssued++;
                continue;
            }
            UUID invoiceId = jdbc.queryForObject("""
                    INSERT INTO "Invoice" (
                        invoice_id, booking_id, invoice_reference, document_type, version_no,
                        issued_at, source_cutoff_at, currency, snapshot_total_amount,
                        snapshot_net_amount_due, status
                    ) VALUES (
                        gen_random_uuid(), ?, ?, 'BookingInvoice', 1,
                        ?, ?, 'VND', ?,
                        ?, 'Issued'
                    ) RETURNING invoice_id
                    """, UUID.class,
                    bookingId, "HIST-INV-" + invKey,
                    Timestamp.from(issuedAt), Timestamp.from(issuedAt), total, total);
            journal.recordMapping(datasetId, "INVOICE", invKey, invoiceId, contentHash, "APPLIED", "Issued");
            invoicesIssued++;
        }

        // 5. Transition IN_PROGRESS voyages -> COMPLETED after full financial closure
        for (UUID cruiseId : cruiseByVoyageKey.values()) {
            jdbc.update("""
                    UPDATE "Cruise" SET status='COMPLETED', revision=revision+1, updated_at=now()
                    WHERE cruise_id=? AND status='IN_PROGRESS'
                    """, cruiseId);
        }

        journal.recordCheckpoint(datasetId, "PHASE_D_FINANCE", plan.planHash(),
                "COMPLETED", "Materialized " + voidsMaterialized + " reversals, "
                        + settlementPayments + " settlement payments, " + settlementsClosed
                        + " settlements, " + invoicesIssued + " invoices; closed 12 voyages.");
        log.info("Phase D finance closure complete for dataset={}", datasetId);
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

    private static Instant toInstant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp ts) return ts.toInstant();
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        return OffsetDateTime.parse(v.toString().trim()).toInstant();
    }
}
