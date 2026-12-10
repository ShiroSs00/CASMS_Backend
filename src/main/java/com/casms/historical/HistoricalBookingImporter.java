package com.casms.historical;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * BE-P0-01 / FIX-01 / FIX-03 Step B:
 * Real transactional domain materialization for synthetic QA customer identities (customer_identity + cancelled_party),
 * BookingQuote, Booking (owned by its real synthetic customer, NEVER fallback employee), Passenger, BookingPassenger,
 * representative_booking_passenger_id, CabinAssignment (from room table), BookingContract, booking_cancellation_case,
 * Refund, and pre-cruise fare Payments (zero external gateway calls, zero email/SMS).
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalBookingImporter {

    private static final String LOCKED_SYNTHETIC_HASH_PREFIX = "!LOCKED-SYNTHETIC-NO-LOGIN:";
    private static final String SYNTHETIC_EMAIL_DOMAIN = "@synthetic-qa.casms.local";

    private final JdbcTemplate jdbc;
    private final HistoricalStagingReader reader;
    private final HistoricalImportJournal journal;

    @Transactional
    public void applyBookingPhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply booking phase with unresolved blockers.");
        }
        String datasetId = plan.datasetId();

        Map<String, UUID> cruiseByVoyageKey = loadJournalMap(datasetId, "CRUISE");
        Map<String, UUID> shipByVoyageKey = new LinkedHashMap<>();
        Map<String, Instant> depAtByVoyageKey = new LinkedHashMap<>();
        Map<String, Instant> retAtByVoyageKey = new LinkedHashMap<>();
        for (var v : reader.readVoyages()) {
            String vk = String.valueOf(v.get("voyage_key"));
            shipByVoyageKey.put(vk, UUID.fromString(String.valueOf(v.get("ship_id"))));
            depAtByVoyageKey.put(vk, toInstant(v.get("departure_at")));
            retAtByVoyageKey.put(vk, toInstant(v.get("return_at")));
        }

        // 1. FIX-01: Materialize synthetic QA customer User identities from customer_identity + cancelled_party (batched)
        Map<String, UUID> customerUserIdByKey = new LinkedHashMap<>();
        Map<String, UUID> bookerUserByBookingKey = new LinkedHashMap<>();

        Map<String, String> bookingKeyByPaxKey = new LinkedHashMap<>();
        for (var p : reader.readPassengers()) {
            bookingKeyByPaxKey.put(String.valueOf(p.get("passenger_key")), String.valueOf(p.get("booking_key")));
        }

        var preCustJournal = journal.loadJournalEntries(datasetId, "CUSTOMER_USER");
        Set<UUID> ownedCustDomainIds = new HashSet<>();
        preCustJournal.values().forEach(e -> ownedCustDomainIds.add(e.domainId()));
        Map<String, Map<String, Object>> existingHistUsersByUsername = new LinkedHashMap<>();
        for (var u : jdbc.queryForList("SELECT user_id, username, user_type, email, password_hash FROM \"User\" WHERE username LIKE 'qa-hist-%'")) {
            existingHistUsersByUsername.put(String.valueOf(u.get("username")), u);
        }
        List<Object[]> userInsertBatch = new ArrayList<>();
        List<Object[]> userRoleInsertBatch = new ArrayList<>();
        List<Object[]> custJournalBatch = new ArrayList<>();

        for (var ci : reader.readCustomerIdentities()) {
            String custKey = String.valueOf(ci.get("customer_key"));
            String rawUsername = ci.get("username") == null ? ("qa-hist-" + custKey.toLowerCase(Locale.ROOT)) : String.valueOf(ci.get("username")).trim();
            String scopedUsername = rawUsername.startsWith("qa-hist-") ? rawUsername : ("qa-hist-" + rawUsername);
            String fullName = ci.get("full_name") == null ? ("QA Customer " + custKey) : String.valueOf(ci.get("full_name"));
            UUID userId = resolveOrQueueSyntheticCustomerUser(datasetId, custKey, scopedUsername, fullName,
                    preCustJournal, ownedCustDomainIds, existingHistUsersByUsername,
                    userInsertBatch, userRoleInsertBatch, custJournalBatch);
            customerUserIdByKey.put(custKey, userId);

            String paxKey = ci.get("passenger_key") == null ? null : String.valueOf(ci.get("passenger_key"));
            String bkKey = paxKey == null ? null : bookingKeyByPaxKey.get(paxKey);
            if (bkKey != null) {
                String relRole = ci.get("relation_role") == null ? "" : String.valueOf(ci.get("relation_role"));
                if ("REPRESENTATIVE".equalsIgnoreCase(relRole) || "PRIMARY".equalsIgnoreCase(relRole) || !bookerUserByBookingKey.containsKey(bkKey)) {
                    bookerUserByBookingKey.put(bkKey, userId);
                }
            }
        }

        for (var cp : reader.readCancelledParties()) {
            String custKey = String.valueOf(cp.get("customer_key"));
            String bkKey = String.valueOf(cp.get("booking_key"));
            String fullName = cp.get("full_name") == null ? ("QA Cancelled Guest " + custKey) : String.valueOf(cp.get("full_name"));
            String scopedUsername = "qa-hist-cancel-" + custKey.toLowerCase(Locale.ROOT);
            UUID userId = customerUserIdByKey.containsKey(custKey)
                    ? customerUserIdByKey.get(custKey)
                    : resolveOrQueueSyntheticCustomerUser(datasetId, custKey, scopedUsername, fullName,
                            preCustJournal, ownedCustDomainIds, existingHistUsersByUsername,
                            userInsertBatch, userRoleInsertBatch, custJournalBatch);
            customerUserIdByKey.put(custKey, userId);
            bookerUserByBookingKey.putIfAbsent(bkKey, userId);
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "User" (
                    user_id, username, password_hash, email, status, user_type, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'ACTIVE', 'PASSENGER', now(), now())
                """, userInsertBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "UserRole" (user_id, role) VALUES (?, 'PASSENGER') ON CONFLICT DO NOTHING
                """, userRoleInsertBatch);
        journal.recordMappingsBatch(custJournalBatch);

        // 2. Materialize BookingQuote + Booking (attributed strictly to its own synthetic customer, batched)
        var bookings = reader.readBookings();
        Map<String, UUID> bookingIdByKey = new LinkedHashMap<>();
        Map<String, String> voyageKeyByBookingKey = new LinkedHashMap<>();
        Map<String, String> statusByBookingKey = new LinkedHashMap<>();
        var preBookingJournal = journal.loadJournalEntries(datasetId, "BOOKING");
        List<Object[]> quoteBatch = new ArrayList<>();
        List<Object[]> bookingBatch = new ArrayList<>();
        List<Object[]> bookingJournalBatch = new ArrayList<>();
        int materializedCount = 0;

        for (var b : bookings) {
            String bookingKey = String.valueOf(b.get("booking_key"));
            String voyageKey = String.valueOf(b.get("voyage_key"));
            voyageKeyByBookingKey.put(bookingKey, voyageKey);
            UUID cruiseId = cruiseByVoyageKey.get(voyageKey);
            if (cruiseId == null) {
                throw new IllegalStateException("Missing materialized cruise for voyage_key=" + voyageKey);
            }
            UUID bookerUserId = bookerUserByBookingKey.get(bookingKey);
            if (bookerUserId == null) {
                throw new IllegalStateException("FIX-01_CUSTOMER_IDENTITY_MISSING: No customer_identity or cancelled_party mapped for booking_key=" + bookingKey);
            }

            boolean isConfirmed = "CONFIRMED".equalsIgnoreCase(String.valueOf(b.get("target_status")));
            String targetStatus = isConfirmed ? "Confirmed" : "Cancelled";
            statusByBookingKey.put(bookingKey, targetStatus);
            BigDecimal fare = new BigDecimal(String.valueOf(b.get("expected_fare_gross_vnd")));
            BigDecimal deposit = fare.multiply(new BigDecimal("0.30")).setScale(0, RoundingMode.HALF_UP);
            String currency = String.valueOf(b.get("currency")).trim();
            String paymentPlan = b.get("payment_plan") == null ? "DEPOSIT_AND_FINAL" : String.valueOf(b.get("payment_plan"));
            Instant createdAt = toInstant(b.get("created_at"));
            Instant confirmedAt = b.get("confirmed_at") == null ? null : toInstant(b.get("confirmed_at"));
            Instant cancelledAt = b.get("cancelled_at") == null ? null : toInstant(b.get("cancelled_at"));
            Instant depAt = depAtByVoyageKey.get(voyageKey);
            String contentHash = HistoricalImportJournal.sha256(
                    bookingKey + "|" + voyageKey + "|" + bookerUserId + "|" + targetStatus + "|" + fare.toPlainString() + "|" + createdAt);

            var existing = journal.lookupPreloaded(preBookingJournal, "BOOKING", bookingKey, contentHash);
            UUID bookingId;
            if (existing.isPresent()) {
                bookingId = existing.get();
            } else {
                UUID quoteId = UUID.randomUUID();
                bookingId = UUID.randomUUID();
                quoteBatch.add(new Object[]{
                        quoteId, "HIST-Q-" + bookingKey, cruiseId, bookerUserId, currency,
                        fare, fare, deposit, paymentPlan,
                        Timestamp.from(depAt.minusSeconds(86400L * 7)),
                        contentHash, Timestamp.from(createdAt), Timestamp.from(createdAt.plusSeconds(86400L))
                });
                bookingBatch.add(new Object[]{
                        bookingId, cruiseId, "HIST-" + bookingKey, bookerUserId,
                        targetStatus, fare, currency, deposit,
                        Timestamp.from(createdAt),
                        confirmedAt == null ? null : Timestamp.from(confirmedAt),
                        cancelledAt == null ? null : Timestamp.from(cancelledAt),
                        quoteId
                });
                bookingJournalBatch.add(new Object[]{datasetId, "BOOKING", bookingKey, bookingId, contentHash, "APPLIED", targetStatus});
                bookingJournalBatch.add(new Object[]{datasetId, "BOOKING_QUOTE", bookingKey, quoteId, contentHash, "APPLIED", "CONVERTED"});
            }
            bookingIdByKey.put(bookingKey, bookingId);
            materializedCount++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "BookingQuote" (
                    quote_id, quote_code, cruise_id, user_id, policy_version, currency,
                    subtotal_amount, taxes_and_fees_amount, total_amount, deposit_amount,
                    payment_plan, final_payment_due_at, fingerprint, status, issued_at, expires_at
                ) VALUES (
                    ?, ?, ?, ?, 1, ?,
                    ?, 0, ?, ?,
                    ?, ?, ?, 'CONVERTED', ?, ?
                )
                """, quoteBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Booking" (
                    booking_id, cruise_id, booking_reference, booked_by_user_id,
                    booking_status, agreed_fare_amount, currency, required_deposit_amount,
                    created_at, confirmed_at, cancelled_at, quote_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, bookingBatch);
        journal.recordMappingsBatch(bookingJournalBatch);

        // 3. A05: Use deterministic plan-approved room-to-cabin allocations (NO modulo wrap-around, batched)
        Map<String, UUID> roomToCabinId = plan.resolvedRoomToCabin();
        if (roomToCabinId == null || roomToCabinId.isEmpty()) {
            throw new IllegalStateException("A05_CABIN_ALLOCATIONS_MISSING: ResolutionPlan contains no resolved room-to-cabin mappings.");
        }

        var prePaxJournal = journal.loadJournalEntries(datasetId, "PASSENGER");
        var preBpJournal = journal.loadJournalEntries(datasetId, "BOOKING_PASSENGER");
        Map<String, UUID> bpByPaxKey = new LinkedHashMap<>();
        preBpJournal.forEach((k, v) -> bpByPaxKey.put(k, v.domainId()));
        Map<String, UUID> repBookingPaxByBookingKey = new LinkedHashMap<>();
        List<Object[]> paxBatch = new ArrayList<>();
        List<Object[]> bpBatch = new ArrayList<>();
        List<Object[]> repUpdateBatch = new ArrayList<>();
        List<Object[]> cabinAssignBatch = new ArrayList<>();
        List<Object[]> paxJournalBatch = new ArrayList<>();

        var passengers = reader.readPassengers();
        for (var p : passengers) {
            String paxKey = String.valueOf(p.get("passenger_key"));
            String bookingKey = String.valueOf(p.get("booking_key"));
            String roomKey = p.get("room_key") == null ? null : String.valueOf(p.get("room_key"));
            UUID bookingId = bookingIdByKey.get(bookingKey);
            String fullName = p.get("full_name") == null ? ("QA Guest " + paxKey) : String.valueOf(p.get("full_name"));
            boolean isRep = Boolean.TRUE.equals(p.get("representative"));
            String contentHash = HistoricalImportJournal.sha256(paxKey + "|" + bookingKey + "|" + roomKey + "|" + fullName + "|" + isRep);

            var existingPax = journal.lookupPreloaded(prePaxJournal, "PASSENGER", paxKey, contentHash);
            if (existingPax.isPresent()) {
                UUID existingBp = bpByPaxKey.get(paxKey);
                if (existingBp != null && (isRep || !repBookingPaxByBookingKey.containsKey(bookingKey))) {
                    repBookingPaxByBookingKey.put(bookingKey, existingBp);
                }
                continue;
            }
            UUID passengerId = UUID.randomUUID();
            UUID bpId = UUID.randomUUID();
            paxBatch.add(new Object[]{passengerId, fullName});
            bpBatch.add(new Object[]{bpId, bookingId, passengerId});
            bpByPaxKey.put(paxKey, bpId);
            paxJournalBatch.add(new Object[]{datasetId, "PASSENGER", paxKey, passengerId, contentHash, "APPLIED", bookingKey});
            paxJournalBatch.add(new Object[]{datasetId, "BOOKING_PASSENGER", paxKey, bpId, contentHash, "APPLIED", bookingKey});

            if (isRep || !repBookingPaxByBookingKey.containsKey(bookingKey)) {
                repBookingPaxByBookingKey.put(bookingKey, bpId);
                repUpdateBatch.add(new Object[]{bpId, bookingId});
            }

            if (roomKey != null && roomToCabinId.containsKey(roomKey)) {
                String vk = voyageKeyByBookingKey.get(bookingKey);
                UUID cabinId = roomToCabinId.get(roomKey);
                UUID bookerUserId = bookerUserByBookingKey.get(bookingKey);
                UUID assignId = UUID.randomUUID();
                cabinAssignBatch.add(new Object[]{
                        assignId, bpId, cabinId,
                        Timestamp.from(depAtByVoyageKey.get(vk)),
                        Timestamp.from(retAtByVoyageKey.get(vk)),
                        bookerUserId, "Historical room " + roomKey
                });
                paxJournalBatch.add(new Object[]{datasetId, "CABIN_ASSIGNMENT", paxKey + ":" + roomKey, assignId, contentHash, "APPLIED", roomKey});
            }
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Passenger" (passenger_id, full_name, created_at)
                VALUES (?, ?, now())
                """, paxBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "BookingPassenger" (booking_passenger_id, booking_id, passenger_id, participation_status)
                VALUES (?, ?, ?, 'Active')
                """, bpBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                UPDATE "Booking" SET representative_booking_passenger_id=? WHERE booking_id=?
                """, repUpdateBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "CabinAssignment" (
                    cabin_assignment_id, booking_passenger_id, cabin_id,
                    valid_from, valid_to, assigned_by_user_id, change_reason
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, cabinAssignBatch);
        journal.recordMappingsBatch(paxJournalBatch);

        // 4. Materialize BookingContract for Confirmed bookings & booking_cancellation_case for Cancelled bookings (FIX-03, batched)
        var preContractJournal = journal.loadJournalEntries(datasetId, "BOOKING_CONTRACT");
        var preCancelJournal = journal.loadJournalEntries(datasetId, "BOOKING_CANCELLATION");
        List<Object[]> contractBatch = new ArrayList<>();
        List<Object[]> cancelBatch = new ArrayList<>();
        List<Object[]> contractJournalBatch = new ArrayList<>();
        for (var b : bookings) {
            String bookingKey = String.valueOf(b.get("booking_key"));
            UUID bookingId = bookingIdByKey.get(bookingKey);
            String status = statusByBookingKey.get(bookingKey);
            if ("Confirmed".equals(status)) {
                String cHash = HistoricalImportJournal.sha256("CONTRACT|" + bookingKey);
                if (journal.lookupPreloaded(preContractJournal, "BOOKING_CONTRACT", bookingKey, cHash).isEmpty()) {
                    Instant confAt = b.get("confirmed_at") == null ? toInstant(b.get("created_at")) : toInstant(b.get("confirmed_at"));
                    UUID contractId = UUID.randomUUID();
                    contractBatch.add(new Object[]{
                            contractId, bookingId, "HIST-CTR-" + bookingKey,
                            "historical://" + datasetId + "/contract/" + bookingKey,
                            repBookingPaxByBookingKey.get(bookingKey), Timestamp.from(confAt)
                    });
                    contractJournalBatch.add(new Object[]{datasetId, "BOOKING_CONTRACT", bookingKey, contractId, cHash, "APPLIED", "Accepted"});
                }
            } else {
                String cHash = HistoricalImportJournal.sha256("CANCEL|" + bookingKey);
                if (journal.lookupPreloaded(preCancelJournal, "BOOKING_CANCELLATION", bookingKey, cHash).isEmpty()) {
                    Instant cancAt = b.get("cancelled_at") == null ? toInstant(b.get("created_at")) : toInstant(b.get("cancelled_at"));
                    String vk = voyageKeyByBookingKey.get(bookingKey);
                    UUID caseId = UUID.randomUUID();
                    cancelBatch.add(new Object[]{
                            caseId, bookingId, bookerUserByBookingKey.get(bookingKey),
                            "HIST-CANC:" + bookingKey, "Historical QA cancelled booking " + bookingKey,
                            Timestamp.from(cancAt), Timestamp.from(depAtByVoyageKey.get(vk))
                    });
                    contractJournalBatch.add(new Object[]{datasetId, "BOOKING_CANCELLATION", bookingKey, caseId, cHash, "APPLIED", "COMPLETED"});
                }
            }
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "BookingContract" (
                    booking_contract_id, booking_id, contract_reference, document_reference,
                    accepted_by_booking_passenger_id, accepted_at, status
                ) VALUES (?, ?, ?, ?, ?, ?, 'Accepted')
                """, contractBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO booking_cancellation_case (
                    case_id, booking_id, requested_by, idempotency_key,
                    reason, scenario, status, requested_at, departure_at, revision
                ) VALUES (?, ?, ?, ?, ?, 'CUSTOMER', 'COMPLETED', ?, ?, 1)
                """, cancelBatch);
        journal.recordMappingsBatch(contractJournalBatch);

        // 5. R01 & A06: Materialize all 2,660 package selections into BookingPassengerPackage (batched)
        Map<String, UUID> tourPkgByCode = new LinkedHashMap<>();
        for (var tp : jdbc.queryForList("SELECT tour_package_id, package_code FROM \"TourPackage\"")) {
            tourPkgByCode.put(String.valueOf(tp.get("package_code")).trim(), (UUID) tp.get("tour_package_id"));
        }
        if (!tourPkgByCode.containsKey("HIST-DINING") && plan.simulationMode()) {
            UUID svc1 = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE service_code='MD-SVC-001' LIMIT 1", UUID.class);
            UUID svc2 = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE service_code='MD-SVC-002' LIMIT 1", UUID.class);
            if (svc1 == null || svc2 == null) {
                throw new IllegalStateException("A06_HIST_DINING_SERVICES_MISSING: MD-SVC-001 and MD-SVC-002 are required in Service catalog.");
            }
            UUID histDiningId = jdbc.queryForObject("""
                    INSERT INTO "TourPackage" (
                        tour_package_id, package_code, package_name, description, package_type,
                        price, currency_code, status, created_at, updated_at, commercial_revision
                    ) VALUES (
                        gen_random_uuid(), 'HIST-DINING', 'Historical Dining Package (Synthetic QA)',
                        'Dataset-owned synthetic package for ' || ?, 'ADD_ON',
                        450000, 'VND', 'ACTIVE', now(), now(), 1
                    ) RETURNING tour_package_id
                    """, UUID.class, datasetId);
            jdbc.update("""
                    INSERT INTO "TourPackageService" (tour_package_id, service_id, benefit_type, quantity_limit, unit_code, owner_scope, usage_period)
                    VALUES (?, ?, 'INCLUDED', 1, 'MEAL', 'PASSENGER', 'PER_DAY') ON CONFLICT DO NOTHING
                    """, histDiningId, svc1);
            jdbc.update("""
                    INSERT INTO "TourPackageService" (tour_package_id, service_id, benefit_type, quantity_limit, unit_code, owner_scope, usage_period)
                    VALUES (?, ?, 'INCLUDED', 1, 'MEAL', 'PASSENGER', 'PER_DAY') ON CONFLICT DO NOTHING
                    """, histDiningId, svc2);
            tourPkgByCode.put("HIST-DINING", histDiningId);
            journal.recordMapping(datasetId, "SYNTHETIC_TOUR_PACKAGE", "HIST-DINING", histDiningId,
                    HistoricalImportJournal.sha256("HIST-DINING|450000|MD-SVC-001|MD-SVC-002"), "APPLIED", "A06 synthetic package");
        }
        Map<String, Instant> createdAtByBookingKey = new LinkedHashMap<>();
        for (var b : bookings) createdAtByBookingKey.put(String.valueOf(b.get("booking_key")), toInstant(b.get("created_at")));
        var prePkgJournal = journal.loadJournalEntries(datasetId, "BOOKING_PACKAGE");
        List<Object[]> pkgBatch = new ArrayList<>();
        List<Object[]> pkgJournalBatch = new ArrayList<>();
        var sourcePackages = reader.readPackages();
        int packagesMaterialized = 0;
        for (var pkg : sourcePackages) {
            String pkgKey = String.valueOf(pkg.get("package_key"));
            String paxKey = String.valueOf(pkg.get("passenger_key"));
            String pkgRef = String.valueOf(pkg.get("package_ref")).trim();
            BigDecimal grossPrice = new BigDecimal(String.valueOf(pkg.get("gross_price_vnd")));
            UUID bpId = bpByPaxKey.get(paxKey);
            UUID tourPkgId = tourPkgByCode.get(pkgRef);
            if (bpId == null) {
                throw new IllegalStateException("R01_PACKAGE_MISSING_PASSENGER: package_key=" + pkgKey + ", passenger_key=" + paxKey);
            }
            if (tourPkgId == null) {
                throw new IllegalStateException("R01_TOUR_PACKAGE_NOT_FOUND: package_key=" + pkgKey + ", package_ref=" + pkgRef);
            }
            Instant pkgAssignedAt = createdAtByBookingKey.getOrDefault(bookingKeyByPaxKey.get(paxKey), Instant.now());
            String pHash = HistoricalImportJournal.sha256("PKG|" + pkgKey + "|" + paxKey + "|" + pkgRef + "|" + grossPrice.toPlainString());
            if (journal.lookupPreloaded(prePkgJournal, "BOOKING_PACKAGE", pkgKey, pHash).isEmpty()) {
                pkgBatch.add(new Object[]{bpId, tourPkgId, Timestamp.from(pkgAssignedAt), grossPrice, grossPrice});
                pkgJournalBatch.add(new Object[]{datasetId, "BOOKING_PACKAGE", pkgKey, tourPkgId, pHash, "APPLIED", pkgRef});
            }
            packagesMaterialized++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "BookingPassengerPackage" (
                    booking_passenger_id, tour_package_id, assigned_at, agreed_price,
                    currency, commercial_revision, gross_price, discount_amount
                ) VALUES (?, ?, ?, ?, 'VND', 1, ?, 0)
                """, pkgBatch);
        journal.recordMappingsBatch(pkgJournalBatch);

        // 6. Materialize pre-cruise fare payments & refunds using exact column event_at (zero external gateway calls, batched)
        var payments = reader.readPayments();
        var prePayJournal = journal.loadJournalEntries(datasetId, "PAYMENT");
        Map<String, UUID> firstCollectPaymentByBooking = new LinkedHashMap<>();
        List<Object[]> paymentBatch = new ArrayList<>();
        List<Object[]> refundBatch = new ArrayList<>();
        List<Object[]> payJournalBatch = new ArrayList<>();
        int farePayments = 0;
        for (var pay : payments) {
            String purpose = String.valueOf(pay.get("purpose"));
            if ("ONBOARD_SETTLEMENT".equalsIgnoreCase(purpose)) continue; // Handled in Phase D
            String paymentKey = String.valueOf(pay.get("payment_key"));
            String bookingKey = String.valueOf(pay.get("booking_key"));
            UUID bookingId = bookingIdByKey.get(bookingKey);
            BigDecimal amount = new BigDecimal(String.valueOf(pay.get("amount_vnd"))).abs();
            Instant eventAt = toInstant(pay.get("event_at"));
            String op = pay.get("operation") == null ? "COLLECT" : String.valueOf(pay.get("operation"));
            boolean isRefund = "REFUND".equalsIgnoreCase(op);
            String domainOp = isRefund ? "Void" : "Collect";
            String domainPayStatus = "Confirmed";
            String contentHash = HistoricalImportJournal.sha256(paymentKey + "|" + bookingKey + "|" + domainOp + "|" + amount.toPlainString() + "|" + eventAt);

            var existingPay = journal.lookupPreloaded(prePayJournal, "PAYMENT", paymentKey, contentHash);
            if (existingPay.isPresent()) {
                if (!isRefund) firstCollectPaymentByBooking.putIfAbsent(bookingKey, existingPay.get());
                farePayments++;
                continue;
            }
            UUID paymentId = UUID.randomUUID();
            paymentBatch.add(new Object[]{
                    paymentId, bookingId, domainOp,
                    amount, amount, isRefund ? BigDecimal.ZERO : amount, isRefund ? amount : BigDecimal.ZERO,
                    Timestamp.from(eventAt), domainPayStatus, "HIST-PAY:" + paymentKey, paymentKey, Timestamp.from(eventAt)
            });
            payJournalBatch.add(new Object[]{datasetId, "PAYMENT", paymentKey, paymentId, contentHash, "APPLIED", purpose});
            if (!isRefund) {
                firstCollectPaymentByBooking.putIfAbsent(bookingKey, paymentId);
            } else if (firstCollectPaymentByBooking.containsKey(bookingKey)) {
                UUID refundId = UUID.randomUUID();
                refundBatch.add(new Object[]{
                        refundId, firstCollectPaymentByBooking.get(bookingKey), "Historical cancellation refund " + paymentKey,
                        amount, amount, Timestamp.from(eventAt), Timestamp.from(eventAt), paymentKey,
                        "HIST-REF:" + paymentKey
                });
                payJournalBatch.add(new Object[]{datasetId, "REFUND", paymentKey, refundId, contentHash, "APPLIED", bookingKey});
            }
            farePayments++;
        }
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Payment" (
                    payment_id, booking_id, operation_type, payment_method,
                    requested_amount, confirmed_amount, captured_amount, refunded_amount,
                    currency, requested_at, status, idempotency_key, processor_reference, updated_at
                ) VALUES (
                    ?, ?, ?::"Payment_operation_type", 'GatewaySandbox',
                    ?, ?, ?, ?,
                    'VND', ?, ?::"Payment_status", ?, ?, ?
                )
                """, paymentBatch);
        HistoricalImportJournal.batchUpdateChunked(jdbc, """
                INSERT INTO "Refund" (
                    refund_id, original_payment_id, refund_reason, requested_amount, approved_amount,
                    currency, requested_at, completed_at, processor_or_receipt_reference,
                    status, idempotency_key
                ) VALUES (?, ?, ?, ?, ?, 'VND', ?, ?, ?, 'Completed', ?)
                """, refundBatch);
        journal.recordMappingsBatch(payJournalBatch);

        if (materializedCount != bookings.size()) {
            throw new IllegalStateException("Booking materialization count mismatch: expected=" + bookings.size() + ", actual=" + materializedCount);
        }
        journal.recordCheckpoint(datasetId, "PHASE_B_BOOKINGS", plan.planHash(),
                "COMPLETED", "Materialized " + customerUserIdByKey.size() + " synthetic customer identities, "
                        + materializedCount + " bookings/quotes, " + passengers.size() + " passengers, "
                        + roomToCabinId.size() + " room allocations, " + packagesMaterialized + " package entitlements, "
                        + farePayments + " fare payments.");
        log.info("Phase B materialized {} bookings, {} packages with {} synthetic customer identities for dataset={}",
                materializedCount, packagesMaterialized, customerUserIdByKey.size(), datasetId);
    }

    private UUID resolveOrQueueSyntheticCustomerUser(
            String datasetId, String customerKey, String username, String fullName,
            Map<String, HistoricalImportJournal.JournalEntry> preCustJournal,
            Set<UUID> ownedCustDomainIds,
            Map<String, Map<String, Object>> existingHistUsersByUsername,
            List<Object[]> userInsertBatch,
            List<Object[]> userRoleInsertBatch,
            List<Object[]> custJournalBatch) {
        String contentHash = HistoricalImportJournal.sha256(customerKey + "|" + username + "|" + fullName);
        var mapped = journal.lookupPreloaded(preCustJournal, "CUSTOMER_USER", customerKey, contentHash);
        if (mapped.isPresent()) {
            return mapped.get();
        }
        var existingRow = existingHistUsersByUsername.get(username);
        if (existingRow != null) {
            UUID existingId = (UUID) existingRow.get("user_id");
            String uType = existingRow.get("user_type") == null ? "" : String.valueOf(existingRow.get("user_type"));
            String email = existingRow.get("email") == null ? "" : String.valueOf(existingRow.get("email"));
            String pwHash = existingRow.get("password_hash") == null ? "" : String.valueOf(existingRow.get("password_hash"));
            boolean verifiedSyntheticOwned = "PASSENGER".equals(uType)
                    && email.endsWith(SYNTHETIC_EMAIL_DOMAIN)
                    && pwHash.startsWith(LOCKED_SYNTHETIC_HASH_PREFIX)
                    && ownedCustDomainIds.contains(existingId);
            if (!verifiedSyntheticOwned) {
                throw new IllegalStateException(
                        "R04_CUSTOMER_IDENTITY_COLLISION: Username '" + username + "' already exists as an unrelated user (userId=" + existingId + ").");
            }
            preCustJournal.put(customerKey, new HistoricalImportJournal.JournalEntry(existingId, contentHash));
            custJournalBatch.add(new Object[]{datasetId, "CUSTOMER_USER", customerKey, existingId, contentHash, "APPLIED", "Reused dataset-owned synthetic customer"});
            return existingId;
        }
        String uniqueLockedHash = LOCKED_SYNTHETIC_HASH_PREFIX + UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String syntheticEmail = username + SYNTHETIC_EMAIL_DOMAIN;
        userInsertBatch.add(new Object[]{userId, username, uniqueLockedHash, syntheticEmail});
        userRoleInsertBatch.add(new Object[]{userId});
        custJournalBatch.add(new Object[]{datasetId, "CUSTOMER_USER", customerKey, userId, contentHash, "APPLIED", "Created locked synthetic customer"});
        preCustJournal.put(customerKey, new HistoricalImportJournal.JournalEntry(userId, contentHash));
        ownedCustDomainIds.add(userId);
        Map<String, Object> newRow = new LinkedHashMap<>();
        newRow.put("user_id", userId);
        newRow.put("username", username);
        newRow.put("user_type", "PASSENGER");
        newRow.put("email", syntheticEmail);
        newRow.put("password_hash", uniqueLockedHash);
        existingHistUsersByUsername.put(username, newRow);
        return userId;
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
