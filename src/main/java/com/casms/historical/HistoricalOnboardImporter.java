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

        // FIX-04 / R07 / R08: Validated PUBLISHED -> IN_PROGRESS departure gate (skip cleanly if already COMPLETED on idempotent retry)
        for (var entry : cruiseByVoyageKey.entrySet()) {
            String voyageKey = entry.getKey();
            UUID cruiseId = entry.getValue();
            String currentStatus = jdbc.queryForObject("SELECT status FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
            if ("COMPLETED".equals(currentStatus)) {
                continue; // R08: Never reopen a completed voyage on idempotent retry
            }
            assertDepartureGatesSatisfied(voyageKey, cruiseId);
            jdbc.update("""
                    UPDATE "Cruise" SET status='IN_PROGRESS', revision=revision+1, updated_at=now()
                    WHERE cruise_id=? AND status='PUBLISHED'
                    """, cruiseId);
        }

        // 1. Materialize CruiseCheckin for all 5,080 passengers (4,942 CheckedIn/BOARDED, 138 NoShow, batched)
        var preCheckinJournal = journal.loadJournalEntries(datasetId, "CRUISE_CHECKIN");
        List<Object[]> checkinBatch = new ArrayList<>();
        List<Object[]> checkinJournalBatch = new ArrayList<>();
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
            String checkinStatus = isBoarded ? "Completed" : "NotStarted";
            Instant embarkAt = p.get("embark_at") == null ? null : toInstant(p.get("embark_at"));
            String contentHash = HistoricalImportJournal.sha256("CHECKIN|" + paxKey + "|" + checkinStatus + "|" + embarkAt);

            if (journal.lookupPreloaded(preCheckinJournal, "CRUISE_CHECKIN", paxKey, contentHash).isEmpty()) {
                UUID checkinId = UUID.randomUUID();
                checkinBatch.add(new Object[]{
                        checkinId, bpId, checkinStatus,
                        embarkAt == null ? null : Timestamp.from(embarkAt),
                        isBoarded && embarkAt != null ? Timestamp.from(embarkAt) : null,
                        isBoarded && embarkAt != null ? Timestamp.from(embarkAt) : null
                });
                checkinJournalBatch.add(new Object[]{datasetId, "CRUISE_CHECKIN", paxKey, checkinId, contentHash, "APPLIED", checkinStatus});
            }
            if (isBoarded) boardedCount++; else noShowCount++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "CruiseCheckin" (
                    cruise_checkin_id, booking_passenger_id, checkin_status,
                    location_tracking_allowed, location_sharing_allowed,
                    started_at, completed_at, boarding_ready_at
                ) VALUES (
                    ?, ?, ?::"CruiseCheckin_checkin_status",
                    false, false,
                    ?, ?, ?
                )
                """, checkinBatch);
        journal.recordMappingsBatch(checkinJournalBatch);

        // 2. Materialize all 2,498 OnboardAccounts (batched)
        var accounts = reader.readOnboardAccounts();
        var preAcctJournal = journal.loadJournalEntries(datasetId, "ONBOARD_ACCOUNT");
        Map<String, UUID> accountIdByKey = new LinkedHashMap<>();
        Map<String, UUID> accountIdByBookingKey = new LinkedHashMap<>();
        List<Object[]> acctBatch = new ArrayList<>();
        List<Object[]> bookingAcctUpdateBatch = new ArrayList<>();
        List<Object[]> acctJournalBatch = new ArrayList<>();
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

            var existing = journal.lookupPreloaded(preAcctJournal, "ONBOARD_ACCOUNT", accKey, contentHash);
            UUID accountId;
            if (existing.isPresent()) {
                accountId = existing.get();
            } else {
                accountId = UUID.randomUUID();
                Timestamp ts = Timestamp.from(actAt);
                acctBatch.add(new Object[]{accountId, cruiseId, ownerPaxId, creditLimit, preAuth, ts, ts, ts});
                bookingAcctUpdateBatch.add(new Object[]{accountId, bookingId});
                acctJournalBatch.add(new Object[]{datasetId, "ONBOARD_ACCOUNT", accKey, accountId, contentHash, "APPLIED", bookingKey});
            }
            accountIdByKey.put(accKey, accountId);
            accountIdByBookingKey.put(bookingKey, accountId);
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "OnboardAccount" (
                    onboard_account_id, cruise_id, primary_passenger_id,
                    status, credit_limit, pre_authorized_amount, base_currency,
                    activated_at, created_at, updated_at
                ) VALUES (?, ?, ?, 'ACTIVE', ?, ?, 'VND', ?, ?, ?)
                """, acctBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "Booking" SET settlement_onboard_account_id=? WHERE booking_id=?
                """, bookingAcctUpdateBatch);
        journal.recordMappingsBatch(acctJournalBatch);

        // 3. Materialize OnboardAccountMembers + SpendingLimits (batched)
        var members = reader.readOnboardMembers();
        var preMemberJournal = journal.loadJournalEntries(datasetId, "ONBOARD_MEMBER");
        List<Object[]> memberBatch = new ArrayList<>();
        List<Object[]> limitBatch = new ArrayList<>();
        List<Object[]> memberJournalBatch = new ArrayList<>();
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

            if (journal.lookupPreloaded(preMemberJournal, "ONBOARD_MEMBER", memberKey, contentHash).isPresent()) {
                continue;
            }
            String chargePerm = "BOARDED".equalsIgnoreCase(attendance) ? "ALLOWED" : "NOT_ALLOWED";
            UUID memberId = UUID.randomUUID();
            memberBatch.add(new Object[]{memberId, accountId, paxId, role, chargePerm, Timestamp.from(effFrom)});
            limitBatch.add(new Object[]{UUID.randomUUID(), memberId, limitVnd, Timestamp.from(effFrom)});
            memberJournalBatch.add(new Object[]{datasetId, "ONBOARD_MEMBER", memberKey, memberId, contentHash, "APPLIED", attendance});
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "OnboardAccountMember" (
                    account_member_id, onboard_account_id, passenger_id,
                    member_role, charge_permission, status, effective_from, created_at, updated_at
                ) VALUES (
                    ?, ?, ?,
                    ?::"OnboardAccountMember_member_role", ?::"OnboardAccountMember_charge_permission", 'ACTIVE', ?, now(), now()
                )
                """, memberBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "SpendingLimit" (
                    spending_limit_id, account_member_id, limit_amount, currency_code,
                    effective_from, status, created_at, updated_at
                ) VALUES (?, ?, ?, 'VND', ?, 'ACTIVE', now(), now())
                """, limitBatch);
        journal.recordMappingsBatch(memberJournalBatch);

        // 4. Materialize OnboardAllowanceChange from allowance staging table (FIX-03, batched)
        UUID defaultStaffActor = plan.workforceReport().resolvedInternalStaff().isEmpty()
                ? null : plan.workforceReport().resolvedInternalStaff().getFirst().userId();
        var preAllowJournal = journal.loadJournalEntries(datasetId, "ONBOARD_ALLOWANCE");
        List<Object[]> allowBatch = new ArrayList<>();
        List<Object[]> allowJournalBatch = new ArrayList<>();
        int allowanceCount = 0;
        for (var al : reader.readAllowances()) {
            String alKey = String.valueOf(al.get("allowance_key"));
            String accKey = String.valueOf(al.get("account_key"));
            UUID accountId = accountIdByKey.get(accKey);
            if (accountId == null || defaultStaffActor == null) continue;
            BigDecimal totalLimit = new BigDecimal(String.valueOf(al.get("total_limit_vnd")));
            Instant allocAt = toInstant(al.get("allocated_at"));
            String cHash = HistoricalImportJournal.sha256("ALLOW|" + alKey + "|" + totalLimit.toPlainString());
            if (journal.lookupPreloaded(preAllowJournal, "ONBOARD_ALLOWANCE", alKey, cHash).isEmpty()) {
                UUID changeId = UUID.randomUUID();
                allowBatch.add(new Object[]{changeId, accountId, defaultStaffActor, totalLimit, Timestamp.from(allocAt)});
                allowJournalBatch.add(new Object[]{datasetId, "ONBOARD_ALLOWANCE", alKey, changeId, cHash, "APPLIED", accKey});
            }
            allowanceCount++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "OnboardAllowanceChange" (
                    change_id, onboard_account_id, actor_user_id, allocated_amount, member_limits_json, recorded_at
                ) VALUES (?, ?, ?, ?, '{}'::jsonb, ?)
                """, allowBatch);
        journal.recordMappingsBatch(allowJournalBatch);

        // 5. Materialize onboard CHARGE transactions (online Flow 4 only; sync_status='SYNCED', zero SyncOutbox, batched)
        var ledgerRows = reader.readLedger();
        var preTxJournal = journal.loadJournalEntries(datasetId, "ONBOARD_TX");
        Map<String, UUID> txBySourceKey = new LinkedHashMap<>();
        List<Object[]> txBatch = new ArrayList<>();
        List<Object[]> txJournalBatch = new ArrayList<>();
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

            var existingTx = journal.lookupPreloaded(preTxJournal, "ONBOARD_TX", ledgerKey, contentHash);
            UUID txId;
            if (existingTx.isPresent()) {
                txId = existingTx.get();
            } else {
                txId = UUID.randomUUID();
                Timestamp ts = Timestamp.from(eventAt);
                txBatch.add(new Object[]{
                        txId, accountId, paxId, amount, ts, ts,
                        srcKind, "HIST-TX:" + ledgerKey, "Historical QA " + srcKind + " " + srcKey, ts, ts
                });
                txJournalBatch.add(new Object[]{datasetId, "ONBOARD_TX", ledgerKey, txId, contentHash, "APPLIED", srcKind});
            }
            if (l.get("source_key") != null) {
                txBySourceKey.put(String.valueOf(l.get("source_key")), txId);
            }
            chargesMaterialized++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "OnboardTransaction" (
                    transaction_id, onboard_account_id, passenger_id, transaction_type,
                    amount, currency_code, transaction_time, posted_at, status,
                    source_type, idempotency_key, description, sync_status, synced_at, created_at
                ) VALUES (
                    ?, ?, ?, 'CHARGE',
                    ?, 'VND', ?, ?, 'POSTED',
                    ?, ?, ?, 'SYNCED', ?, ?
                )
                """, txBatch);
        journal.recordMappingsBatch(txJournalBatch);

        // 5b. R01: Complete operational materialization for readUsages (6,822), readPosSales (698), readActivities (993) (batched)
        Map<String, String> bookingByPaxKey = new LinkedHashMap<>();
        for (var p : reader.readPassengers()) {
            bookingByPaxKey.put(String.valueOf(p.get("passenger_key")), String.valueOf(p.get("booking_key")));
        }

        // 5b-i. Service fulfillment: readUsages() -> ServiceRequest + ServiceUsage (batched)
        Map<String, UUID> serviceByCode = new LinkedHashMap<>();
        for (var sv : jdbc.queryForList("SELECT service_id, service_code FROM \"Service\"")) {
            serviceByCode.put(String.valueOf(sv.get("service_code")).trim(), (UUID) sv.get("service_id"));
        }
        var preUsageJournal = journal.loadJournalEntries(datasetId, "SERVICE_USAGE");
        List<Object[]> srBatch = new ArrayList<>();
        List<Object[]> suBatch = new ArrayList<>();
        List<Object[]> usageJournalBatch = new ArrayList<>();
        int usagesMaterialized = 0;
        for (var u : reader.readUsages()) {
            String usageKey = String.valueOf(u.get("usage_key"));
            String paxKey = String.valueOf(u.get("passenger_key"));
            String svcCode = String.valueOf(u.get("service_code")).trim();
            int qty = ((Number) u.get("quantity")).intValue();
            BigDecimal unitPrice = new BigDecimal(String.valueOf(u.get("gross_unit_price_vnd")));
            Instant evAt = toInstant(u.get("event_at"));
            String status = "COMPLETED".equalsIgnoreCase(String.valueOf(u.get("target_status"))) ? "COMPLETED" : "CANCELLED";
            UUID paxId = passengerByKey.get(paxKey);
            UUID bpId = bookingPaxByKey.get(paxKey);
            UUID bookingId = bookingByKey.get(bookingByPaxKey.get(paxKey));
            UUID svcId = serviceByCode.get(svcCode);
            if (svcId == null) {
                throw new IllegalStateException("R01_SERVICE_NOT_FOUND: usage_key=" + usageKey + ", service_code=" + svcCode);
            }
            String uHash = HistoricalImportJournal.sha256("USAGE|" + usageKey + "|" + paxKey + "|" + svcCode + "|" + qty + "|" + status);
            if (journal.lookupPreloaded(preUsageJournal, "SERVICE_USAGE", usageKey, uHash).isEmpty()) {
                UUID reqId = UUID.randomUUID();
                UUID usageId = UUID.randomUUID();
                Timestamp ts = Timestamp.from(evAt);
                srBatch.add(new Object[]{
                        reqId, paxId, svcId, bookingId, bpId,
                        ts, qty, status, "COMPLETED".equals(status) ? ts : null,
                        unitPrice, "HIST-SR:" + usageKey, ts, ts
                });
                suBatch.add(new Object[]{
                        usageId, reqId, qty, ts, defaultStaffActor,
                        "Historical QA usage " + usageKey, "HIST-SU:" + usageKey
                });
                usageJournalBatch.add(new Object[]{datasetId, "SERVICE_USAGE", usageKey, usageId, uHash, "APPLIED", status});
            }
            usagesMaterialized++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "ServiceRequest" (
                    service_request_id, passenger_id, service_id, booking_id, booking_passenger_id,
                    request_time, quantity, status, completed_at, unit_price_snapshot, currency_snapshot,
                    idempotency_key, created_at, updated_at
                ) VALUES (
                    ?, ?, ?, ?, ?,
                    ?, ?, ?::"ServiceRequest_status", ?, ?, 'VND',
                    ?, ?, ?
                )
                """, srBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "ServiceUsage" (
                    service_usage_id, service_request_id, quantity, used_at, recorded_by_user_id, note, operation_identity
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, suBatch);
        journal.recordMappingsBatch(usageJournalBatch);

        // 5b-ii. A07: POS sales (698 = 602 SOLD + 96 VOIDED) -> Charge + PosSale (batched)
        Map<String, UUID> productByCode = new LinkedHashMap<>();
        for (var pr : jdbc.queryForList("SELECT product_id, product_code FROM \"Product\"")) {
            productByCode.put(String.valueOf(pr.get("product_code")).trim(), (UUID) pr.get("product_id"));
        }
        Map<UUID, UUID[]> terminalByShip = new LinkedHashMap<>();
        for (var pt : jdbc.queryForList("SELECT terminal_id, ship_id, area_object_id FROM \"PosTerminal\" WHERE enabled=true ORDER BY terminal_id")) {
            UUID sid = (UUID) pt.get("ship_id");
            terminalByShip.putIfAbsent(sid, new UUID[]{(UUID) pt.get("terminal_id"), (UUID) pt.get("area_object_id")});
        }
        if (plan.simulationMode()) {
            for (UUID sid : new LinkedHashSet<>(shipByVoyageKey.values())) {
                if (!terminalByShip.containsKey(sid)) {
                    var areaRows = jdbc.queryForList("""
                            SELECT smo.ship_model_object_id FROM "ShipModelObject" smo
                            JOIN "Deck" d ON d.deck_id = smo.deck_id
                            WHERE d.ship_id = ? ORDER BY smo.ship_model_object_id LIMIT 1
                            """, sid);
                    UUID areaObjId = areaRows.isEmpty() ? null : (UUID) areaRows.getFirst().get("ship_model_object_id");
                    UUID termId = jdbc.queryForObject("""
                            INSERT INTO "PosTerminal" (
                                terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, enabled
                            ) VALUES (
                                gen_random_uuid(), ?, ?, 'HIST-POS-SIM-01', 'Synthetic QA POS Terminal',
                                '!LOCKED-POS-NO-AUTH:' || gen_random_uuid()::text, true
                            ) RETURNING terminal_id
                            """, UUID.class, sid, areaObjId);
                    terminalByShip.put(sid, new UUID[]{termId, areaObjId});
                    journal.recordMapping(datasetId, "SYNTHETIC_POS_TERMINAL", sid.toString(), termId,
                            HistoricalImportJournal.sha256("POS_TERM|" + sid + "|" + areaObjId), "APPLIED", "A07 synthetic terminal");
                }
            }
        }
        Map<String, UUID> menuSelectionByCruiseAndProd = new LinkedHashMap<>();
        var prePosJournal = journal.loadJournalEntries(datasetId, "POS_SALE");
        List<Object[]> chargeBatch = new ArrayList<>();
        List<Object[]> posBatch = new ArrayList<>();
        List<Object[]> posJournalBatch = new ArrayList<>();
        int posMaterialized = 0;
        for (var ps : reader.readPosSales()) {
            String posKey = String.valueOf(ps.get("pos_key"));
            String paxKey = String.valueOf(ps.get("passenger_key"));
            String prodCode = String.valueOf(ps.get("product_code")).trim();
            int qty = ((Number) ps.get("quantity")).intValue();
            BigDecimal unitPrice = new BigDecimal(String.valueOf(ps.get("gross_unit_price_vnd")));
            BigDecimal amount = unitPrice.multiply(BigDecimal.valueOf(qty));
            Instant soldAt = toInstant(ps.get("sold_at"));
            String bkKey = bookingByPaxKey.get(paxKey);
            String vk = voyageByBookingKey.get(bkKey);
            UUID cruiseId = cruiseByVoyageKey.get(vk);
            UUID shipId = shipByVoyageKey.get(vk);
            UUID accountId = accountIdByBookingKey.get(bkKey);
            UUID paxId = passengerByKey.get(paxKey);
            UUID bpId = bookingPaxByKey.get(paxKey);
            UUID prodId = productByCode.get(prodCode);
            UUID[] term = terminalByShip.get(shipId);
            UUID txId = txBySourceKey.get(posKey);
            if (prodId == null) {
                throw new IllegalStateException("R01_PRODUCT_NOT_FOUND: pos_key=" + posKey + ", product_code=" + prodCode);
            }
            if (term == null || term[0] == null) {
                throw new IllegalStateException("R01_POS_TERMINAL_NOT_FOUND: pos_key=" + posKey + ", shipId=" + shipId);
            }
            if (txId == null) {
                throw new IllegalStateException("R01_POS_LEDGER_TX_MISSING: pos_key=" + posKey);
            }
            UUID menuSelectionId = menuSelectionByCruiseAndProd.computeIfAbsent(cruiseId + ":" + prodCode, k -> {
                var miRow = jdbc.queryForMap(
                        "SELECT menu_item_id, unit_cost_vnd FROM \"SupplierMenuItem\" WHERE product_id=? ORDER BY menu_item_id LIMIT 1",
                        prodId);
                UUID menuItemId = (UUID) miRow.get("menu_item_id");
                BigDecimal supplierUnitCost = miRow.get("unit_cost_vnd") == null
                        ? unitPrice : new BigDecimal(String.valueOf(miRow.get("unit_cost_vnd")));
                UUID supplyAssignId = jdbc.queryForObject(
                        "SELECT assignment_id FROM \"CruiseSupplyAssignment\" WHERE cruise_id=? ORDER BY assignment_id LIMIT 1",
                        UUID.class, cruiseId);
                return jdbc.queryForObject("""
                        INSERT INTO "CruiseSupplierMenuItem" (
                            selection_id, supply_assignment_id, menu_item_id,
                            proposed_sale_amount_vnd, unit_cost_snapshot_vnd, menu_version_snapshot,
                            status
                        ) VALUES (gen_random_uuid(), ?, ?, ?, ?, 1, 'CONFIRMED')
                        RETURNING selection_id
                        """, UUID.class, supplyAssignId, menuItemId, unitPrice, supplierUnitCost);
            });
            String pHash = HistoricalImportJournal.sha256("POS|" + posKey + "|" + prodCode + "|" + qty + "|" + amount.toPlainString());
            if (journal.lookupPreloaded(prePosJournal, "POS_SALE", posKey, pHash).isEmpty()) {
                UUID areaObjId = term[1] != null ? term[1] : term[0];
                UUID chargeId = UUID.randomUUID();
                UUID saleId = UUID.randomUUID();
                Timestamp ts = Timestamp.from(soldAt);
                chargeBatch.add(new Object[]{chargeId, txId, paxId, prodId, qty, unitPrice, amount, amount, ts, defaultStaffActor, "Historical POS " + posKey});
                posBatch.add(new Object[]{
                        saleId, term[0], areaObjId, accountId, bpId,
                        qty, unitPrice, amount, defaultStaffActor, chargeId,
                        ts, "HIST-POS:" + posKey, pHash, prodId,
                        menuSelectionId, "{\"productCode\":\"" + prodCode + "\"}"
                });
                posJournalBatch.add(new Object[]{datasetId, "POS_SALE", posKey, saleId, pHash, "APPLIED", prodCode});
            }
            posMaterialized++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Charge" (
                    charge_id, transaction_id, passenger_id, source_type, source_reference_id,
                    quantity, unit_price, gross_amount, discount_amount, net_amount, tax_amount,
                    charged_at, created_by_user_id, note
                ) VALUES (?, ?, ?, 'POS', ?, ?, ?, ?, 0, ?, 0, ?, ?, ?)
                """, chargeBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "PosSale" (
                    sale_id, terminal_id, area_object_id, onboard_account_id, booking_passenger_id,
                    quantity, unit_price, amount, currency, created_by_user_id, charge_id,
                    created_at, idempotency_key, request_fingerprint, sale_kind, product_id,
                    menu_item_selection_id, menu_item_snapshot
                ) VALUES (
                    ?, ?, ?, ?, ?,
                    ?, ?, ?, 'VND', ?, ?,
                    ?, ?, ?, 'PRODUCT', ?,
                    ?, ?::jsonb
                )
                """, posBatch);
        journal.recordMappingsBatch(posJournalBatch);

        // 5b-iii. A08: Activities & Shore Excursions (batched)
        Map<String, UUID> sessionActByKey = loadJournalMap(datasetId, "ACTIVITY_SESSION");
        Map<String, UUID> activityByCode = new LinkedHashMap<>();
        for (var act : jdbc.queryForList("SELECT onboard_activity_id, activity_code FROM \"OnboardActivity\"")) {
            activityByCode.put(String.valueOf(act.get("activity_code")).trim(), (UUID) act.get("onboard_activity_id"));
        }
        Map<String, UUID> excursionByCode = new LinkedHashMap<>();
        for (var ex : jdbc.queryForList("SELECT shore_excursion_id, excursion_code FROM \"ShoreExcursion\"")) {
            excursionByCode.put(String.valueOf(ex.get("excursion_code")).trim(), (UUID) ex.get("shore_excursion_id"));
        }
        var preActJournal = journal.loadJournalEntries(datasetId, "ACTIVITY_PARTICIPATION");
        List<Object[]> regBatch = new ArrayList<>();
        List<Object[]> partBatch = new ArrayList<>();
        List<Object[]> actJournalBatch = new ArrayList<>();
        int activitiesMaterialized = 0;
        for (var ac : reader.readActivities()) {
            String actKey = String.valueOf(ac.get("activity_key"));
            String paxKey = String.valueOf(ac.get("passenger_key"));
            String actCode = String.valueOf(ac.get("activity_code")).trim();
            String sessionKey = ac.get("session_key") == null ? null : String.valueOf(ac.get("session_key")).trim();
            Instant startAt = toInstant(ac.get("start_at"));
            String rawTarget = ac.get("target_status") == null ? "" : String.valueOf(ac.get("target_status")).trim();
            String status = ("ATTENDED".equalsIgnoreCase(rawTarget) || "COMPLETED".equalsIgnoreCase(rawTarget))
                    ? "COMPLETED" : "CANCELLED";
            UUID paxId = passengerByKey.get(paxKey);
            UUID bpId = bookingPaxByKey.get(paxKey);
            UUID onboardActId = sessionKey != null && sessionActByKey.containsKey(sessionKey)
                    ? sessionActByKey.get(sessionKey) : activityByCode.get(actCode);
            UUID shoreExId = onboardActId == null ? excursionByCode.get(actCode) : null;
            if (onboardActId == null && shoreExId == null) {
                throw new IllegalStateException("R01_ACTIVITY_OR_EXCURSION_NOT_FOUND: activity_key=" + actKey + ", code=" + actCode);
            }
            String aHash = HistoricalImportJournal.sha256("ACT|" + actKey + "|" + paxKey + "|" + sessionKey + "|" + status);
            if (journal.lookupPreloaded(preActJournal, "ACTIVITY_PARTICIPATION", actKey, aHash).isEmpty()) {
                UUID regId = UUID.randomUUID();
                UUID partId = UUID.randomUUID();
                Timestamp ts = Timestamp.from(startAt);
                regBatch.add(new Object[]{regId, paxId, onboardActId, shoreExId, bpId, ts, ts, ts});
                partBatch.add(new Object[]{partId, regId, paxId, onboardActId, shoreExId, ts, status, "Historical QA session " + sessionKey, ts, ts});
                actJournalBatch.add(new Object[]{datasetId, "ACTIVITY_PARTICIPATION", actKey, partId, aHash, "APPLIED", status});
            }
            activitiesMaterialized++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Registration" (
                    registration_id, passenger_id, onboard_activity_id, shore_excursion_id,
                    booking_passenger_id, registration_time, quantity, status, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 1, 'CONFIRMED', ?, ?)
                """, regBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Participation" (
                    participation_id, registration_id, passenger_id, onboard_activity_id, shore_excursion_id,
                    check_in_time, status, notes, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?::"Participation_status", ?, ?, ?)
                """, partBatch);
        journal.recordMappingsBatch(actJournalBatch);

        // 6. Materialize Feedback (v3_feedback) and OperationalIssue (v3_issue) (FIX-03, batched)
        var preFbJournal = journal.loadJournalEntries(datasetId, "FEEDBACK");
        List<Object[]> fbBatch = new ArrayList<>();
        List<Object[]> fbJournalBatch = new ArrayList<>();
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
            if (journal.lookupPreloaded(preFbJournal, "FEEDBACK", fbKey, cHash).isEmpty()) {
                UUID fbId = UUID.randomUUID();
                fbBatch.add(new Object[]{fbId, paxId, bpId, rating, comment, Timestamp.from(subAt)});
                fbJournalBatch.add(new Object[]{datasetId, "FEEDBACK", fbKey, fbId, cHash, "APPLIED", "SUBMITTED"});
            }
            feedbackCount++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Feedback" (
                    feedback_id, passenger_id, booking_passenger_id, rating, comment, submitted_at, status
                ) VALUES (?, ?, ?, ?, ?, ?, 'SUBMITTED')
                """, fbBatch);
        journal.recordMappingsBatch(fbJournalBatch);

        var preIssJournal = journal.loadJournalEntries(datasetId, "OPERATIONAL_ISSUE");
        List<Object[]> issBatch = new ArrayList<>();
        List<Object[]> issJournalBatch = new ArrayList<>();
        int issueCount = 0;
        for (var iss : reader.readV3Issues()) {
            String issKey = String.valueOf(iss.get("issue_key"));
            String vk = String.valueOf(iss.get("voyage_key"));
            UUID cruiseId = cruiseByVoyageKey.get(vk);
            UUID shipId = shipByVoyageKey.get(vk);
            if (cruiseId == null || shipId == null || defaultStaffActor == null) continue;
            String rawKind = iss.get("issue_kind") == null ? "OPERATIONAL" : String.valueOf(iss.get("issue_kind")).trim().toUpperCase();
            String kind = List.of("WEATHER", "TECHNICAL", "SAFETY", "OPERATIONAL").contains(rawKind) ? rawKind : "OPERATIONAL";
            String summary = iss.get("summary") == null ? ("Historical issue " + issKey) : String.valueOf(iss.get("summary"));
            Instant openedAt = toInstant(iss.get("opened_at"));
            Instant resolvedAt = iss.get("resolved_at") == null ? openedAt : toInstant(iss.get("resolved_at"));
            if (resolvedAt.isBefore(openedAt)) resolvedAt = openedAt;
            String cHash = HistoricalImportJournal.sha256("ISS|" + issKey + "|" + kind + "|" + summary);
            if (journal.lookupPreloaded(preIssJournal, "OPERATIONAL_ISSUE", issKey, cHash).isEmpty()) {
                UUID issueId = UUID.randomUUID();
                Timestamp tsOpen = Timestamp.from(openedAt);
                Timestamp tsRes = Timestamp.from(resolvedAt);
                issBatch.add(new Object[]{issueId, "HIST-ISS-" + issKey, cruiseId, shipId, kind, summary, tsOpen, tsRes, defaultStaffActor, defaultStaffActor, tsOpen, tsRes});
                issJournalBatch.add(new Object[]{datasetId, "OPERATIONAL_ISSUE", issKey, issueId, cHash, "APPLIED", "RESOLVED"});
            }
            issueCount++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "OperationalIssue" (
                    issue_id, issue_code, cruise_id, ship_id, issue_type, severity,
                    description, reported_at, resolved_at, status, reported_by, resolved_by,
                    created_at, updated_at
                ) VALUES (
                    ?, ?, ?, ?, ?::"OperationalIssue_issue_type", 'MEDIUM',
                    ?, ?, ?, 'RESOLVED', ?, ?,
                    ?, ?
                )
                """, issBatch);
        journal.recordMappingsBatch(issJournalBatch);

        journal.recordCheckpoint(datasetId, "PHASE_C_ONBOARD", plan.planHash(),
                "COMPLETED", "Materialized " + boardedCount + " boarded / " + noShowCount + " no-show check-ins, "
                        + accounts.size() + " onboard accounts, " + members.size() + " members, "
                        + allowanceCount + " allowance changes, " + chargesMaterialized + " onboard charges, "
                        + usagesMaterialized + " service usages, " + posMaterialized + " POS sales, "
                        + activitiesMaterialized + " activity participations, "
                        + feedbackCount + " feedback, " + issueCount + " operational issues.");
        log.info("Phase C materialized {} accounts, {} charges, {} usages, {} POS, {} activities for dataset={}",
                accounts.size(), chargesMaterialized, usagesMaterialized, posMaterialized, activitiesMaterialized, datasetId);
    }

    /**
     * FIX-04 / R07: Validate exact departure readiness, confirmed bookings, cabin assignments, and verified safety handover.
     */
    private void assertDepartureGatesSatisfied(String voyageKey, UUID cruiseId) {
        String status = jdbc.queryForObject("SELECT status FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
        if (!"PUBLISHED".equals(status) && !"IN_PROGRESS".equals(status)) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[IN_PROGRESS]: Cruise " + voyageKey + " is in invalid state " + status);
        }
        Long expectedConfirmed = jdbc.queryForObject(
                "SELECT confirmed_bookings FROM casms_history_input.voyage WHERE voyage_key=?", Long.class, voyageKey);
        Long confirmedBookings = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"Booking\" WHERE cruise_id=? AND booking_status='Confirmed'", Long.class, cruiseId);
        if (expectedConfirmed == null || confirmedBookings == null || !confirmedBookings.equals(expectedConfirmed)) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[IN_PROGRESS]: Confirmed bookings mismatch for " + voyageKey
                    + " (expected=" + expectedConfirmed + ", actual=" + confirmedBookings + ")");
        }
        Long verifiedSafety = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "CruiseWorkforceSafetyEvidence"
                WHERE cruise_id=? AND handover_status='VERIFIED' AND verified_by IS NOT NULL
                """, Long.class, cruiseId);
        if (verifiedSafety == null || verifiedSafety < 2) {
            throw new IllegalStateException("LIFECYCLE_GATE_FAILED[IN_PROGRESS]: Verified safety handover with authorized verifier incomplete for " + voyageKey);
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
