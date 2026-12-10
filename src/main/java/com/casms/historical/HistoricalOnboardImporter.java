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
 * BE-P0-01 / FIX-03 / FIX-04 Step C:
 * Real transactional domain materialization for validated PUBLISHED -> IN_PROGRESS transition,
 * CruiseCheckin (boarded/no-show lifecycle), OnboardAccount, OnboardAccountMember, SpendingLimit,
 * OnboardAllowanceChange, OnboardTransaction (CHARGE, online Flow 4 only; zero SyncOutbox/SyncInbox),
 * Feedback (v3_feedback), and OperationalIssue (v3_issue).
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
        Map<String, UUID> bookingPaxByKey = loadJournalMap(datasetId, "BOOKING_PASSENGER");

        Map<String, UUID> shipByVoyageKey = new LinkedHashMap<>();
        Map<String, String> voyageByBookingKey = new LinkedHashMap<>();
        for (var v : reader.readVoyages()) {
            shipByVoyageKey.put(String.valueOf(v.get("voyage_key")), UUID.fromString(String.valueOf(v.get("ship_id"))));
        }
        for (var b : reader.readBookings()) {
            voyageByBookingKey.put(String.valueOf(b.get("booking_key")), String.valueOf(b.get("voyage_key")));
        }

        // FIX-04: Validated PUBLISHED -> IN_PROGRESS departure gate
        for (var entry : cruiseByVoyageKey.entrySet()) {
            String voyageKey = entry.getKey();
            UUID cruiseId = entry.getValue();
            assertDepartureGatesSatisfied(voyageKey, cruiseId);
            jdbc.update("""
                    UPDATE "Cruise" SET status='IN_PROGRESS', revision=revision+1, updated_at=now()
                    WHERE cruise_id=? AND status='PUBLISHED'
                    """, cruiseId);
        }

        // 1. Materialize CruiseCheckin for all 5,080 passengers (4,942 CheckedIn/BOARDED, 138 NoShow)
        int boardedCount = 0;
        int noShowCount = 0;
        for (var p : reader.readPassengers()) {
            String paxKey = String.valueOf(p.get("passenger_key"));
            UUID bpId = bookingPaxByKey.get(paxKey);
            if (bpId == null) {
                throw new IllegalStateException("Missing BookingPassenger mapping for passenger_key=" + paxKey);
            }
            String attendance = p.get("attendance") == null ? "BOARDED" : String.valueOf(p.get("attendance"));
            boolean isBoarded = "BOARDED".equalsIgnoreCase(attendance);
            String checkinStatus = isBoarded ? "CheckedIn" : "NoShow";
            Instant embarkAt = p.get("embark_at") == null ? null : toInstant(p.get("embark_at"));
            String contentHash = HistoricalImportJournal.sha256("CHECKIN|" + paxKey + "|" + checkinStatus + "|" + embarkAt);

            if (journal.findMappedDomainId(datasetId, "CRUISE_CHECKIN", paxKey, contentHash).isEmpty()) {
                UUID checkinId = jdbc.queryForObject("""
                        INSERT INTO "CruiseCheckin" (
                            cruise_checkin_id, booking_passenger_id, checkin_status,
                            location_tracking_allowed, location_sharing_allowed,
                            started_at, completed_at, boarding_ready_at
                        ) VALUES (
                            gen_random_uuid(), ?, ?,
                            false, false,
                            ?, ?, ?
                        ) RETURNING cruise_checkin_id
                        """, UUID.class, bpId, checkinStatus,
                        embarkAt == null ? null : Timestamp.from(embarkAt),
                        isBoarded && embarkAt != null ? Timestamp.from(embarkAt) : null,
                        isBoarded && embarkAt != null ? Timestamp.from(embarkAt) : null);
                journal.recordMapping(datasetId, "CRUISE_CHECKIN", paxKey, checkinId, contentHash, "APPLIED", checkinStatus);
            }
            if (isBoarded) boardedCount++; else noShowCount++;
        }

        // 2. Materialize all 2,498 OnboardAccounts
        var accounts = reader.readOnboardAccounts();
        Map<String, UUID> accountIdByKey = new LinkedHashMap<>();
        Map<String, UUID> accountIdByBookingKey = new LinkedHashMap<>();
        for (var a : accounts) {
            String accKey = String.valueOf(a.get("account_key"));
            String bookingKey = String.valueOf(a.get("booking_key"));
            String voyageKey = voyageByBookingKey.get(bookingKey);
            String ownerPaxKey = String.valueOf(a.get("owner_passenger_key"));
            BigDecimal creditLimit = new BigDecimal(String.valueOf(a.get("credit_limit_vnd")));
            BigDecimal preAuth = a.get("pre_authorized_vnd") == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(a.get("pre_authorized_vnd")));
            Instant actAt = a.get("activate_at") == null ? Instant.now() : toInstant(a.get("activate_at"));
            UUID cruiseId = cruiseByVoyageKey.get(voyageKey);
            UUID bookingId = bookingByKey.get(bookingKey);
            UUID ownerPaxId = passengerByKey.get(ownerPaxKey);
            String contentHash = HistoricalImportJournal.sha256(accKey + "|" + bookingKey + "|" + creditLimit.toPlainString() + "|" + preAuth.toPlainString());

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
                            'ACTIVE', ?, ?, 'VND',
                            ?, ?, ?
                        ) RETURNING onboard_account_id
                        """, UUID.class, cruiseId, ownerPaxId, creditLimit, preAuth,
                        Timestamp.from(actAt), Timestamp.from(actAt), Timestamp.from(actAt));
                jdbc.update("""
                        UPDATE "Booking" SET settlement_onboard_account_id=? WHERE booking_id=?
                        """, accountId, bookingId);
                journal.recordMapping(datasetId, "ONBOARD_ACCOUNT", accKey, accountId, contentHash, "APPLIED", bookingKey);
            }
            accountIdByKey.put(accKey, accountId);
            accountIdByBookingKey.put(bookingKey, accountId);
        }

        // 3. Materialize OnboardAccountMembers + SpendingLimits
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

        // 4. Materialize OnboardAllowanceChange from allowance staging table (FIX-03)
        UUID defaultStaffActor = plan.workforceReport().resolvedInternalStaff().isEmpty()
                ? null : plan.workforceReport().resolvedInternalStaff().getFirst().userId();
        int allowanceCount = 0;
        for (var al : reader.readAllowances()) {
            String alKey = String.valueOf(al.get("allowance_key"));
            String accKey = String.valueOf(al.get("account_key"));
            UUID accountId = accountIdByKey.get(accKey);
            if (accountId == null || defaultStaffActor == null) continue;
            BigDecimal totalLimit = new BigDecimal(String.valueOf(al.get("total_limit_vnd")));
            Instant allocAt = toInstant(al.get("allocated_at"));
            String cHash = HistoricalImportJournal.sha256("ALLOW|" + alKey + "|" + totalLimit.toPlainString());
            if (journal.findMappedDomainId(datasetId, "ONBOARD_ALLOWANCE", alKey, cHash).isEmpty()) {
                UUID changeId = jdbc.queryForObject("""
                        INSERT INTO "OnboardAllowanceChange" (
                            change_id, onboard_account_id, actor_user_id, allocated_amount, member_limits_json, recorded_at
                        ) VALUES (gen_random_uuid(), ?, ?, ?, '{}'::jsonb, ?)
                        RETURNING change_id
                        """, UUID.class, accountId, defaultStaffActor, totalLimit, Timestamp.from(allocAt));
                journal.recordMapping(datasetId, "ONBOARD_ALLOWANCE", alKey, changeId, cHash, "APPLIED", accKey);
            }
            allowanceCount++;
        }

        // 5. Materialize onboard CHARGE transactions (online Flow 4 only; sync_status='SYNCED', zero SyncOutbox)
        var ledgerRows = reader.readLedger();
        int chargesMaterialized = 0;
        for (var l : ledgerRows) {
            String op = String.valueOf(l.get("operation"));
            if (!"CHARGE".equalsIgnoreCase(op)) continue; // VOID/REVERSAL handled canonically in Phase D
            String ledgerKey = String.valueOf(l.get("ledger_key"));
            String bookingKey = String.valueOf(l.get("booking_key"));
            String paxKey = String.valueOf(l.get("passenger_key"));
            String srcKind = l.get("source_kind") == null ? "HISTORICAL_QA" : String.valueOf(l.get("source_kind"));
            String srcKey = l.get("source_key") == null ? ledgerKey : String.valueOf(l.get("source_key"));
            UUID accountId = accountIdByBookingKey.get(bookingKey);
            UUID paxId = passengerByKey.get(paxKey);
            BigDecimal amount = new BigDecimal(String.valueOf(l.get("signed_amount_vnd"))).abs();
            Instant eventAt = toInstant(l.get("event_at"));
            String contentHash = HistoricalImportJournal.sha256(ledgerKey + "|" + bookingKey + "|CHARGE|" + srcKind + "|" + amount.toPlainString());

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
                        ?, ?, ?, 'SYNCED', ?, ?
                    ) RETURNING transaction_id
                    """, UUID.class,
                    accountId, paxId, amount,
                    Timestamp.from(eventAt), Timestamp.from(eventAt),
                    srcKind, "HIST-TX:" + ledgerKey, "Historical QA " + srcKind + " " + srcKey,
                    Timestamp.from(eventAt), Timestamp.from(eventAt));
            journal.recordMapping(datasetId, "ONBOARD_TX", ledgerKey, txId, contentHash, "APPLIED", srcKind);
            chargesMaterialized++;
        }

        // 6. Materialize Feedback (v3_feedback) and OperationalIssue (v3_issue) (FIX-03)
        int feedbackCount = 0;
        for (var fb : reader.readV3Feedback()) {
            String fbKey = String.valueOf(fb.get("feedback_key"));
            String paxKey = String.valueOf(fb.get("passenger_key"));
            UUID paxId = passengerByKey.get(paxKey);
            UUID bpId = bookingPaxByKey.get(paxKey);
            if (paxId == null) continue;
            int rating = ((Number) fb.get("rating")).intValue();
            String comment = fb.get("comment") == null ? "" : String.valueOf(fb.get("comment"));
            Instant subAt = toInstant(fb.get("submitted_at"));
            String cHash = HistoricalImportJournal.sha256("FB|" + fbKey + "|" + rating + "|" + comment);
            if (journal.findMappedDomainId(datasetId, "FEEDBACK", fbKey, cHash).isEmpty()) {
                UUID fbId = jdbc.queryForObject("""
                        INSERT INTO "Feedback" (
                            feedback_id, passenger_id, booking_passenger_id, rating, comment, submitted_at, status
                        ) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, 'SUBMITTED')
                        RETURNING feedback_id
                        """, UUID.class, paxId, bpId, rating, comment, Timestamp.from(subAt));
                journal.recordMapping(datasetId, "FEEDBACK", fbKey, fbId, cHash, "APPLIED", "SUBMITTED");
            }
            feedbackCount++;
        }

        int issueCount = 0;
        for (var iss : reader.readV3Issues()) {
            String issKey = String.valueOf(iss.get("issue_key"));
            String vk = String.valueOf(iss.get("voyage_key"));
            UUID cruiseId = cruiseByVoyageKey.get(vk);
            UUID shipId = shipByVoyageKey.get(vk);
            if (cruiseId == null || shipId == null || defaultStaffActor == null) continue;
            String kind = iss.get("issue_kind") == null ? "OPERATIONAL" : String.valueOf(iss.get("issue_kind"));
            String summary = iss.get("summary") == null ? ("Historical issue " + issKey) : String.valueOf(iss.get("summary"));
            Instant openedAt = toInstant(iss.get("opened_at"));
            Instant resolvedAt = iss.get("resolved_at") == null ? openedAt : toInstant(iss.get("resolved_at"));
            String cHash = HistoricalImportJournal.sha256("ISS|" + issKey + "|" + kind + "|" + summary);
            if (journal.findMappedDomainId(datasetId, "OPERATIONAL_ISSUE", issKey, cHash).isEmpty()) {
                UUID issueId = jdbc.queryForObject("""
                        INSERT INTO "OperationalIssue" (
                            issue_id, issue_code, cruise_id, ship_id, issue_type, severity,
                            description, reported_at, resolved_at, status, reported_by, resolved_by,
                            created_at, updated_at
                        ) VALUES (
                            gen_random_uuid(), ?, ?, ?, ?, 'MEDIUM',
                            ?, ?, ?, 'RESOLVED', ?, ?,
                            ?, ?
                        ) RETURNING issue_id
                        """, UUID.class, "HIST-ISS-" + issKey, cruiseId, shipId, kind,
                        summary, Timestamp.from(openedAt), Timestamp.from(resolvedAt),
                        defaultStaffActor, defaultStaffActor, Timestamp.from(openedAt), Timestamp.from(resolvedAt));
                journal.recordMapping(datasetId, "OPERATIONAL_ISSUE", issKey, issueId, cHash, "APPLIED", "RESOLVED");
            }
            issueCount++;
        }

        journal.recordCheckpoint(datasetId, "PHASE_C_ONBOARD", plan.planHash(),
                "COMPLETED", "Materialized " + boardedCount + " boarded / " + noShowCount + " no-show check-ins, "
                        + accounts.size() + " onboard accounts, " + members.size() + " members, "
                        + allowanceCount + " allowance changes, " + chargesMaterialized + " onboard charges, "
                        + feedbackCount + " feedback, " + issueCount + " operational issues.");
        log.info("Phase C materialized {} accounts, {} charges, {} feedback, {} issues for dataset={}",
                accounts.size(), chargesMaterialized, feedbackCount, issueCount, datasetId);
    }

    /**
     * FIX-04: Validate departure readiness, confirmed bookings, and safety handover before PUBLISHED -> IN_PROGRESS.
     */
    private void assertDepartureGatesSatisfied(String voyageKey, UUID cruiseId) {
        String status = jdbc.queryForObject("SELECT status FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
        if (!"PUBLISHED".equals(status) && !"IN_PROGRESS".equals(status)) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[IN_PROGRESS]: Cruise " + voyageKey + " is in invalid state " + status);
        }
        Long confirmedBookings = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"Booking\" WHERE cruise_id=? AND booking_status='Confirmed'", Long.class, cruiseId);
        if (confirmedBookings == null || confirmedBookings <= 0) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[IN_PROGRESS]: No confirmed bookings for " + voyageKey);
        }
        Long verifiedSafety = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"CruiseWorkforceSafetyEvidence\" WHERE cruise_id=? AND handover_status='VERIFIED'",
                Long.class, cruiseId);
        if (verifiedSafety == null || verifiedSafety < 2) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[IN_PROGRESS]: Verified safety handover incomplete for " + voyageKey);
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

    private static Instant toInstant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp ts) return ts.toInstant();
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        return OffsetDateTime.parse(v.toString().trim()).toInstant();
    }
}
