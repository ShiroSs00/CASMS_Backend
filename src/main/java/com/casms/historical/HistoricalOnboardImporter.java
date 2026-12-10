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
 * BE-P0-01 Step C: Real transactional domain materialization for onboard accounts, members,
 * spending limits, and onboard CHARGE transactions. Online Flow 4 only (zero SyncOutbox/SyncInbox fabrication).
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalOnboardImporter {

    private final JdbcTemplate jdbc;
    private final HistoricalStagingReader reader;
    private final HistoricalImportJournal journal;

    @Transactional
    public void applyOnboardPhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply onboard phase with unresolved blockers.");
        }
        String datasetId = plan.datasetId();

        Map<String, UUID> cruiseByVoyageKey = loadJournalMap(datasetId, "CRUISE");
        Map<String, UUID> bookingByKey = loadJournalMap(datasetId, "BOOKING");
        Map<String, UUID> passengerByKey = loadJournalMap(datasetId, "PASSENGER");

        // Transition PUBLISHED cruises -> IN_PROGRESS before onboard operations
        for (UUID cruiseId : cruiseByVoyageKey.values()) {
            jdbc.update("""
                    UPDATE "Cruise" SET status='IN_PROGRESS', revision=revision+1, updated_at=now()
                    WHERE cruise_id=? AND status='PUBLISHED'
                    """, cruiseId);
        }

        // 1. Materialize all 2,498 OnboardAccounts
        var accounts = reader.readOnboardAccounts();
        Map<String, UUID> accountIdByKey = new LinkedHashMap<>();
        Map<String, UUID> accountIdByBookingKey = new LinkedHashMap<>();
        for (var a : accounts) {
            String accKey = String.valueOf(a.get("account_key"));
            String bookingKey = String.valueOf(a.get("booking_key"));
            String voyageKey = String.valueOf(a.get("voyage_key"));
            String ownerPaxKey = String.valueOf(a.get("owner_passenger_key"));
            BigDecimal creditLimit = new BigDecimal(String.valueOf(a.get("credit_limit_vnd")));
            UUID cruiseId = cruiseByVoyageKey.get(voyageKey);
            UUID bookingId = bookingByKey.get(bookingKey);
            UUID ownerPaxId = passengerByKey.get(ownerPaxKey);
            String contentHash = HistoricalImportJournal.sha256(accKey + "|" + bookingKey + "|" + creditLimit.toPlainString());

            var existing = journal.findMappedDomainId(datasetId, "ONBOARD_ACCOUNT", accKey, contentHash);
            UUID accountId;
            if (existing.isPresent()) {
                accountId = existing.get();
            } else {
                accountId = jdbc.queryForObject("""
                        INSERT INTO "OnboardAccount" (
                            onboard_account_id, cruise_id, primary_passenger_id,
                            status, credit_limit, pre_authorized_amount, base_currency,
                            activated_at, created_at, updated_at
                        ) VALUES (
                            gen_random_uuid(), ?, ?,
                            'ACTIVE', ?, 0, 'VND',
                            now(), now(), now()
                        ) RETURNING onboard_account_id
                        """, UUID.class, cruiseId, ownerPaxId, creditLimit);
                jdbc.update("""
                        UPDATE "Booking" SET settlement_onboard_account_id=? WHERE booking_id=?
                        """, accountId, bookingId);
                journal.recordMapping(datasetId, "ONBOARD_ACCOUNT", accKey, accountId, contentHash, "APPLIED", bookingKey);
            }
            accountIdByKey.put(accKey, accountId);
            accountIdByBookingKey.put(bookingKey, accountId);
        }

        // 2. Materialize all 5,080 OnboardAccountMembers + SpendingLimits
        var members = reader.readOnboardMembers();
        for (var m : members) {
            String accKey = String.valueOf(m.get("account_key"));
            String paxKey = String.valueOf(m.get("passenger_key"));
            String memberKey = accKey + ":" + paxKey;
            UUID accountId = accountIdByKey.get(accKey);
            UUID paxId = passengerByKey.get(paxKey);
            String role = String.valueOf(m.get("member_role"));
            String attendance = String.valueOf(m.get("attendance"));
            BigDecimal limitVnd = new BigDecimal(String.valueOf(m.get("limit_vnd")));
            Instant effFrom = toInstant(m.get("effective_from"));
            String contentHash = HistoricalImportJournal.sha256(memberKey + "|" + role + "|" + attendance + "|" + limitVnd.toPlainString());

            if (journal.findMappedDomainId(datasetId, "ONBOARD_MEMBER", memberKey, contentHash).isPresent()) {
                continue;
            }
            String chargePerm = "BOARDED".equalsIgnoreCase(attendance) ? "ALLOWED" : "BLOCKED";
            UUID memberId = jdbc.queryForObject("""
                    INSERT INTO "OnboardAccountMember" (
                        account_member_id, onboard_account_id, passenger_id,
                        member_role, charge_permission, status, effective_from, created_at, updated_at
                    ) VALUES (
                        gen_random_uuid(), ?, ?,
                        ?, ?, 'ACTIVE', ?, now(), now()
                    ) RETURNING account_member_id
                    """, UUID.class, accountId, paxId, role, chargePerm, Timestamp.from(effFrom));
            jdbc.update("""
                    INSERT INTO "SpendingLimit" (
                        spending_limit_id, account_member_id, limit_amount, currency_code,
                        effective_from, status, created_at, updated_at
                    ) VALUES (gen_random_uuid(), ?, ?, 'VND', ?, 'ACTIVE', now(), now())
                    """, memberId, limitVnd, Timestamp.from(effFrom));
            journal.recordMapping(datasetId, "ONBOARD_MEMBER", memberKey, memberId, contentHash, "APPLIED", attendance);
        }

        // 3. Materialize onboard CHARGE transactions (online Flow 4 only; sync_status='SYNCED', zero SyncOutbox)
        var ledgerRows = reader.readLedger();
        int chargesMaterialized = 0;
        for (var l : ledgerRows) {
            String op = String.valueOf(l.get("operation"));
            if (!"CHARGE".equalsIgnoreCase(op)) continue; // VOID/REVERSAL handled canonically in Phase D
            String ledgerKey = String.valueOf(l.get("ledger_key"));
            String bookingKey = String.valueOf(l.get("booking_key"));
            String paxKey = String.valueOf(l.get("passenger_key"));
            UUID accountId = accountIdByBookingKey.get(bookingKey);
            UUID paxId = passengerByKey.get(paxKey);
            BigDecimal amount = new BigDecimal(String.valueOf(l.get("signed_amount_vnd"))).abs();
            Instant eventAt = toInstant(l.get("event_at"));
            String contentHash = HistoricalImportJournal.sha256(ledgerKey + "|" + bookingKey + "|CHARGE|" + amount.toPlainString());

            if (journal.findMappedDomainId(datasetId, "ONBOARD_TX", ledgerKey, contentHash).isPresent()) {
                chargesMaterialized++;
                continue;
            }
            UUID txId = jdbc.queryForObject("""
                    INSERT INTO "OnboardTransaction" (
                        transaction_id, onboard_account_id, passenger_id, transaction_type,
                        amount, currency_code, transaction_time, posted_at, status,
                        source_type, idempotency_key, description, sync_status, synced_at, created_at
                    ) VALUES (
                        gen_random_uuid(), ?, ?, 'CHARGE',
                        ?, 'VND', ?, ?, 'POSTED',
                        'HISTORICAL_QA', ?, ?, 'SYNCED', ?, ?
                    ) RETURNING transaction_id
                    """, UUID.class,
                    accountId, paxId, amount,
                    Timestamp.from(eventAt), Timestamp.from(eventAt),
                    "HIST-TX:" + ledgerKey, "Historical QA onboard charge " + ledgerKey,
                    Timestamp.from(eventAt), Timestamp.from(eventAt));
            journal.recordMapping(datasetId, "ONBOARD_TX", ledgerKey, txId, contentHash, "APPLIED", "CHARGE");
            chargesMaterialized++;
        }

        journal.recordCheckpoint(datasetId, "PHASE_C_ONBOARD", plan.planHash(),
                "COMPLETED", "Materialized " + accounts.size() + " onboard accounts, "
                        + members.size() + " members, " + chargesMaterialized + " onboard charges.");
        log.info("Phase C materialized {} onboard accounts and {} charges for dataset={}",
                accounts.size(), chargesMaterialized, datasetId);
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
