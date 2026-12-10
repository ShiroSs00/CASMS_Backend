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
 * BE-P0-01 Step B: Real transactional domain materialization for bookings, passengers, rooms, and fare payments.
 * Preserves source chronology, confirmed/cancelled cohorts, and local QA payment evidence with zero external gateway calls.
 */
@Slf4j
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalBookingImporter {

    private final JdbcTemplate jdbc;
    private final HistoricalStagingReader reader;
    private final HistoricalImportJournal journal;

    @Transactional
    public void applyBookingPhase(HistoricalResolutionPlanner.ResolutionPlan plan) {
        if (!plan.goForApply()) {
            throw new IllegalStateException("Cannot apply booking phase with unresolved blockers.");
        }
        String datasetId = plan.datasetId();

        // Load mapped cruise IDs from Phase A
        Map<String, UUID> cruiseByVoyageKey = new LinkedHashMap<>();
        for (var r : jdbc.queryForList("""
                SELECT source_key, domain_id FROM casms_history_input.import_journal
                WHERE dataset_id=? AND entity_type='CRUISE'
                """, datasetId)) {
            cruiseByVoyageKey.put(String.valueOf(r.get("source_key")), (UUID) r.get("domain_id"));
        }
        UUID fallbackBookerUserId = jdbc.queryForObject(
                "SELECT user_id FROM \"User\" WHERE status='ACTIVE' ORDER BY user_id LIMIT 1", UUID.class);
        if (fallbackBookerUserId == null) {
            throw new IllegalStateException("No active User available to attribute QA bookings.");
        }

        // 1. Materialize all 2,546 bookings (2,498 Confirmed, 48 Cancelled)
        var bookings = reader.readBookings();
        Map<String, UUID> bookingIdByKey = new LinkedHashMap<>();
        int materializedCount = 0;
        for (var b : bookings) {
            String bookingKey = String.valueOf(b.get("booking_key"));
            String voyageKey = String.valueOf(b.get("voyage_key"));
            UUID cruiseId = cruiseByVoyageKey.get(voyageKey);
            if (cruiseId == null) {
                throw new IllegalStateException("Missing materialized cruise for voyage_key=" + voyageKey);
            }
            String targetStatus = "CONFIRMED".equalsIgnoreCase(String.valueOf(b.get("target_status")))
                    ? "Confirmed" : "Cancelled";
            BigDecimal fare = new BigDecimal(String.valueOf(b.get("expected_fare_gross_vnd")));
            BigDecimal deposit = fare.multiply(new BigDecimal("0.30")).setScale(0, java.math.RoundingMode.HALF_UP);
            String currency = String.valueOf(b.get("currency")).trim();
            Instant createdAt = toInstant(b.get("created_at"));
            String contentHash = HistoricalImportJournal.sha256(
                    bookingKey + "|" + voyageKey + "|" + targetStatus + "|" + fare.toPlainString() + "|" + createdAt);

            var existing = journal.findMappedDomainId(datasetId, "BOOKING", bookingKey, contentHash);
            UUID bookingId;
            if (existing.isPresent()) {
                bookingId = existing.get();
            } else {
                bookingId = HistoricalEventClock.runAt(createdAt, () ->
                        jdbc.queryForObject("""
                                INSERT INTO "Booking" (
                                    booking_id, cruise_id, booking_reference, booked_by_user_id,
                                    booking_status, agreed_fare_amount, currency, required_deposit_amount, created_at
                                ) VALUES (
                                    gen_random_uuid(), ?, ?, ?,
                                    ?, ?, ?, ?, ?
                                ) RETURNING booking_id
                                """, UUID.class,
                                cruiseId, "HIST-" + bookingKey, fallbackBookerUserId,
                                targetStatus, fare, currency, deposit, Timestamp.from(createdAt)));
                journal.recordMapping(datasetId, "BOOKING", bookingKey, bookingId, contentHash, "APPLIED", targetStatus);
            }
            bookingIdByKey.put(bookingKey, bookingId);
            materializedCount++;
        }

        // 2. Materialize all 5,080 passengers & BookingPassenger links
        var passengers = reader.readPassengers();
        for (var p : passengers) {
            String paxKey = String.valueOf(p.get("passenger_key"));
            String bookingKey = String.valueOf(p.get("booking_key"));
            UUID bookingId = bookingIdByKey.get(bookingKey);
            String fullName = p.get("full_name") == null ? ("QA Guest " + paxKey) : String.valueOf(p.get("full_name"));
            String contentHash = HistoricalImportJournal.sha256(paxKey + "|" + bookingKey + "|" + fullName);

            if (journal.findMappedDomainId(datasetId, "PASSENGER", paxKey, contentHash).isPresent()) {
                continue;
            }
            UUID passengerId = jdbc.queryForObject("""
                    INSERT INTO "Passenger" (passenger_id, full_name, created_at)
                    VALUES (gen_random_uuid(), ?, now())
                    RETURNING passenger_id
                    """, UUID.class, fullName);
            jdbc.update("""
                    INSERT INTO "BookingPassenger" (booking_passenger_id, booking_id, passenger_id, participation_status)
                    VALUES (gen_random_uuid(), ?, ?, 'Active')
                    """, bookingId, passengerId);
            journal.recordMapping(datasetId, "PASSENGER", paxKey, passengerId, contentHash, "APPLIED", bookingKey);
        }

        // 3. Materialize pre-cruise fare payments (local QA evidence only, zero external gateway calls)
        var payments = reader.readPayments();
        int farePayments = 0;
        for (var pay : payments) {
            String purpose = String.valueOf(pay.get("purpose"));
            if ("ONBOARD_SETTLEMENT".equalsIgnoreCase(purpose)) continue; // Handled in Phase D
            String paymentKey = String.valueOf(pay.get("payment_key"));
            String bookingKey = String.valueOf(pay.get("booking_key"));
            UUID bookingId = bookingIdByKey.get(bookingKey);
            BigDecimal amount = new BigDecimal(String.valueOf(pay.get("amount_vnd")));
            Instant paidAt = toInstant(pay.get("paid_at"));
            String contentHash = HistoricalImportJournal.sha256(paymentKey + "|" + bookingKey + "|" + amount.toPlainString() + "|" + paidAt);

            if (journal.findMappedDomainId(datasetId, "PAYMENT", paymentKey, contentHash).isPresent()) {
                farePayments++;
                continue;
            }
            UUID paymentId = jdbc.queryForObject("""
                    INSERT INTO "Payment" (
                        payment_id, booking_id, operation_type, payment_method,
                        requested_amount, confirmed_amount, captured_amount, refunded_amount,
                        currency, requested_at, status, idempotency_key, updated_at
                    ) VALUES (
                        gen_random_uuid(), ?, 'Collect', 'BankTransfer',
                        ?, ?, ?, 0,
                        'VND', ?, 'Confirmed', ?, ?
                    ) RETURNING payment_id
                    """, UUID.class,
                    bookingId, amount, amount, amount,
                    Timestamp.from(paidAt), "HIST-PAY:" + paymentKey, Timestamp.from(paidAt));
            journal.recordMapping(datasetId, "PAYMENT", paymentKey, paymentId, contentHash, "APPLIED", purpose);
            farePayments++;
        }

        if (materializedCount != bookings.size()) {
            throw new IllegalStateException("Booking materialization count mismatch: expected=" + bookings.size() + ", actual=" + materializedCount);
        }
        journal.recordCheckpoint(datasetId, "PHASE_B_BOOKINGS", plan.planHash(),
                "COMPLETED", "Materialized " + materializedCount + " bookings, "
                        + passengers.size() + " passengers, " + farePayments + " fare payments.");
        log.info("Phase B materialized {} bookings for dataset={}", materializedCount, datasetId);
    }

    private static Instant toInstant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp ts) return ts.toInstant();
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        return OffsetDateTime.parse(v.toString().trim()).toInstant();
    }
}
