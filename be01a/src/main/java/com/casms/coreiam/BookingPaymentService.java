package com.casms.coreiam;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.casms.coreiam.BookingDtos.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

@Service
class BookingPaymentService {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter SEPAY_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern REF_PATTERN = Pattern.compile("CASMS[A-Z0-9]{10,24}");

    private final CatalogStore store;
    private final FleetAccess fleet;
    private final BookingClock clock;
    private final PassengerIdentityService passengerIdentity;
    private final int holdMinutes;
    private final boolean sepayEnabled;
    private final String sepayApiKey;
    private final String sepayBankName;
    private final String sepayAccountNumber;
    private final String sepayAccountName;

    BookingPaymentService(
            CatalogStore store,
            FleetAccess fleet,
            BookingClock clock,
            PassengerIdentityService passengerIdentity,
            @Value("${coreiam.booking.hold-minutes:15}") int holdMinutes,
            @Value("${coreiam.sepay.enabled:false}") boolean sepayEnabled,
            @Value("${coreiam.sepay.api-key:}") String sepayApiKey,
            @Value("${coreiam.sepay.bank-name:}") String sepayBankName,
            @Value("${coreiam.sepay.account-number:}") String sepayAccountNumber,
            @Value("${coreiam.sepay.account-name:}") String sepayAccountName) {
        this.store = store;
        this.fleet = fleet;
        this.clock = clock;
        this.passengerIdentity = passengerIdentity;
        this.holdMinutes = Math.max(1, holdMinutes);
        this.sepayEnabled = sepayEnabled;
        this.sepayApiKey = sepayApiKey == null ? "" : sepayApiKey.trim();
        this.sepayBankName = sepayBankName == null ? "" : sepayBankName.trim();
        this.sepayAccountNumber = sepayAccountNumber == null ? "" : sepayAccountNumber.trim();
        this.sepayAccountName = sepayAccountName == null ? "" : sepayAccountName.trim();
    }

    boolean isPaymentInfrastructureReady() {
        return sepayEnabled && !sepayApiKey.isBlank()
                && !sepayBankName.isBlank() && !sepayAccountNumber.isBlank() && !sepayAccountName.isBlank();
    }

    // --- BE05-01: Public Quote (No Hold, Exact Snapshot Prices, Zero Internal Commission/Cost) ---

    @Transactional(readOnly = true)
    QuoteResponse quote(UUID cruiseId, QuoteRequest req) {
        if (req == null || req.servicePackageId() == null || req.rooms() == null || req.rooms().isEmpty()) {
            throw error(BAD_REQUEST);
        }
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        Instant now = clock.now();
        boolean sellable = isCruiseSellable(cruise, now);
        if (!sellable) {
            throw new BookingRuleViolation(CONFLICT, "SALE_UNAVAILABLE");
        }

        var pkg = loadActivePackageForCruise(cruiseId, req.servicePackageId());
        long pkgUnitPrice = ((Number) pkg.get("unit_price_vnd")).longValue();

        Set<UUID> seenCabins = new LinkedHashSet<>();
        List<QuoteRoomLine> roomLines = new ArrayList<>();
        long roomTotal = 0L;
        int totalPax = 0;

        for (int roomIndex = 0; roomIndex < req.rooms().size(); roomIndex++) {
            QuoteRoomSelection sel = req.rooms().get(roomIndex);
            if (sel == null || sel.cruiseCabinId() == null || sel.passengerCount() == null || sel.passengerCount() <= 0) {
                throw error(BAD_REQUEST);
            }
            if (!seenCabins.add(sel.cruiseCabinId())) {
                throw error(BAD_REQUEST);
            }
            var cab = loadCruiseCabin(cruiseId, sel.cruiseCabinId());
            int minOcc = integer(cab, "min_occupancy");
            int maxOcc = integer(cab, "max_occupancy");
            if (sel.passengerCount() < minOcc || sel.passengerCount() > maxOcc) {
                throw new BookingRuleViolation(UNPROCESSABLE_ENTITY, "ROOM_OCCUPANCY_INVALID",
                        "rooms[" + roomIndex + "].passengerCount");
            }
            if (!isCabinAvailable(sel.cruiseCabinId())) {
                throw new BookingRuleViolation(CONFLICT, "CABIN_UNAVAILABLE",
                        "rooms[" + roomIndex + "].cruiseCabinId");
            }
            long price = requiredPositiveLong(cab.get("room_price_vnd"));
            roomTotal = Math.addExact(roomTotal, price);
            totalPax += sel.passengerCount();
            roomLines.add(new QuoteRoomLine(
                    sel.cruiseCabinId(), uuid(cab, "cabin_type_id"),
                    string(cab, "cabin_code"), string(cab, "cabin_type_name"),
                    minOcc, maxOcc, sel.passengerCount(), price));
        }

        verifyRemainingPassengerAndOfferingCapacity(cruise, req.servicePackageId(), totalPax);
        long pkgTotal = Math.multiplyExact(pkgUnitPrice, (long) totalPax);
        long total = Math.addExact(roomTotal, pkgTotal);

        return new QuoteResponse(
                cruiseId, req.servicePackageId(),
                string(pkg, "code"), string(pkg, "name"),
                totalPax, roomTotal, pkgUnitPrice, pkgTotal, total, "VND",
                true, isPaymentInfrastructureReady(), List.copyOf(roomLines));
    }

    // --- BE05-02: Multi-Room Booking + Lock-Ordered Inventory Hold + Idempotency ---

    @Transactional
    BookingDetail createBooking(CorePrincipal actor, BookingCreateRequest req, String idempotencyKey) {
        store.authorize(actor, PASSENGER);
        if (req == null || req.cruiseId() == null || req.servicePackageId() == null
                || req.rooms() == null || req.rooms().isEmpty()) {
            throw error(BAD_REQUEST);
        }
        String normIdem = (idempotencyKey == null || idempotencyKey.isBlank()) ? null : idempotencyKey.trim();
        if (normIdem != null && normIdem.length() > 120) throw error(BAD_REQUEST);
        String reqFingerprint = BookingPayload.fingerprint(req);
        if (normIdem != null) {
            // P04-06: Serialize concurrent retries for the same (booker, idempotency_key) BEFORE cruise lock (zero deadlock!)
            store.jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtextextended('casms-booking-idem:' || ? || ':' || ?, 0))",
                    Object.class, actor.id().toString(), normIdem);
            var existing = store.jdbc.queryForList("""
                    SELECT id, request_fingerprint FROM casms_core.booking
                    WHERE booker_user_id = ? AND idempotency_key = ?
                    """, actor.id(), normIdem);
            if (!existing.isEmpty()) {
                String existingFp = string(existing.getFirst(), "request_fingerprint");
                UUID existingId = uuid(existing.getFirst(), "id");
                // Old hashes omitted contact fields. Never accept a mismatching/absent
                // legacy fingerprint without proving equality with the persisted intent.
                boolean legacy = existingFp == null || existingFp.matches("[0-9a-fA-F]{64}");
                if (!reqFingerprint.equals(existingFp) && (!legacy || !storedIntentMatches(existingId, reqFingerprint))) {
                    throw new BookingRuleViolation(CONFLICT, "IDEMPOTENCY_CONFLICT");
                }
                return loadBookingDetail(existingId, true);
            }
        }
        if (!isPaymentInfrastructureReady()) {
            throw new BookingRuleViolation(SERVICE_UNAVAILABLE, "PAYMENT_UNAVAILABLE");
        }

        UUID cruiseId = req.cruiseId();
        // Consistent Lock Order Step 1: serialize inventory reservations per cruise via advisory xact lock
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                Object.class, cruiseId.toString());

        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        Instant now = clock.now();
        if (!isCruiseSellable(cruise, now)) {
            throw new BookingRuleViolation(CONFLICT, "SALE_UNAVAILABLE");
        }

        // BE-R3-14: Proactively expire overdue holds on this cruise under the inventory lock
        // so expired cabins/capacity can be rebooked immediately without hitting unique HELD constraints.
        for (var expRow : store.jdbc.queryForList("""
                SELECT id FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status = 'PENDING_PAYMENT' AND hold_expires_at <= ?
                FOR UPDATE SKIP LOCKED
                """, cruiseId, Timestamp.from(now))) {
            expireSingleBooking(uuid(expRow, "id"), now);
        }

        var pkg = loadActivePackageForCruise(cruiseId, req.servicePackageId());
        long pkgUnitPrice = ((Number) pkg.get("unit_price_vnd")).longValue();
        long pkgCommUnit = ((Number) pkg.get("commission_unit_vnd")).longValue();
        long pkgPayableUnit = ((Number) pkg.get("supplier_payable_unit_vnd")).longValue();

        // Validate rooms & passengers, lock cabins in deterministic UUID order (Step 2)
        Set<UUID> cabinIds = new LinkedHashSet<>();
        for (BookingRoomRequest r : req.rooms()) {
            if (r == null || r.cruiseCabinId() == null || r.passengers() == null || r.passengers().isEmpty()) {
                throw error(BAD_REQUEST);
            }
            if (!cabinIds.add(r.cruiseCabinId())) {
                throw error(BAD_REQUEST);
            }
        }
        List<UUID> sortedCabinIds = cabinIds.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        Map<UUID, Map<String, Object>> lockedCabins = new LinkedHashMap<>();
        for (UUID cabId : sortedCabinIds) {
            var rows = store.jdbc.queryForList("""
                    SELECT cc.*, ct.name AS cabin_type_name
                    FROM casms_core.cruise_cabin cc
                    JOIN casms_core.cabin_type ct ON ct.id = cc.cabin_type_id
                    WHERE cc.id = ? AND cc.cruise_id = ?
                    FOR UPDATE OF cc
                    """, cabId, cruiseId);
            if (rows.isEmpty()) {
                throw error(UNPROCESSABLE_ENTITY); // Cabin does not belong to this cruise
            }
            lockedCabins.put(cabId, rows.getFirst());
        }

        long roomTotal = 0L;
        int totalPax = 0;
        for (int roomIndex = 0; roomIndex < req.rooms().size(); roomIndex++) {
            BookingRoomRequest r = req.rooms().get(roomIndex);
            var cab = lockedCabins.get(r.cruiseCabinId());
            int minOcc = integer(cab, "min_occupancy");
            int maxOcc = integer(cab, "max_occupancy");
            int paxInRoom = r.passengers().size();
            if (paxInRoom < minOcc || paxInRoom > maxOcc) {
                throw new BookingRuleViolation(UNPROCESSABLE_ENTITY, "ROOM_OCCUPANCY_INVALID",
                        "rooms[" + roomIndex + "].passengers");
            }
            if (!isCabinAvailable(r.cruiseCabinId())) {
                throw new BookingRuleViolation(CONFLICT, "CABIN_UNAVAILABLE",
                        "rooms[" + roomIndex + "].cruiseCabinId");
            }
            for (int paxIndex = 0; paxIndex < r.passengers().size(); paxIndex++) {
                BookingPayload.validatePassenger(r.passengers().get(paxIndex),
                        LocalDate.ofInstant(now, VN_ZONE), "rooms[" + roomIndex + "].passengers[" + paxIndex + "]");
            }
            roomTotal = Math.addExact(roomTotal, requiredPositiveLong(cab.get("room_price_vnd")));
            totalPax += paxInRoom;
        }

        // Step 3: verify remaining passenger capacity & shared commercial offering capacity
        verifyRemainingPassengerAndOfferingCapacity(cruise, req.servicePackageId(), totalPax);

        long pkgTotal = Math.multiplyExact(pkgUnitPrice, (long) totalPax);
        long totalAmount = Math.addExact(roomTotal, pkgTotal);
        Instant holdExpiresAt = now.plus(Duration.ofMinutes(holdMinutes));
        UUID bookingId = UUID.randomUUID();
        String shortHex = bookingId.toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        String bookingCode = "BK-" + shortHex;
        String paymentRef = "CASMS" + shortHex;

        String bookerEmail = BookingPayload.email(req.bookerContactEmail());
        try {
            store.jdbc.update("""
                    INSERT INTO casms_core.booking(
                        id, booking_code, cruise_id, booker_user_id, service_package_id,
                        booking_status, payment_status, passenger_count,
                        room_total_vnd, package_total_vnd, total_amount_vnd, currency,
                        hold_expires_at, payment_reference, idempotency_key, request_fingerprint,
                        booker_contact_email, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'PENDING_PAYMENT', 'UNPAID', ?, ?, ?, ?, 'VND', ?, ?, ?, ?, ?, ?, ?)
                    """, bookingId, bookingCode, cruiseId, actor.id(), req.servicePackageId(),
                    totalPax, roomTotal, pkgTotal, totalAmount,
                    Timestamp.from(holdExpiresAt), paymentRef, normIdem, reqFingerprint,
                    bookerEmail, Timestamp.from(now), Timestamp.from(now));

            for (BookingRoomRequest r : req.rooms()) {
                var cab = lockedCabins.get(r.cruiseCabinId());
                UUID roomId = UUID.randomUUID();
                store.jdbc.update("""
                        INSERT INTO casms_core.booking_room(
                            id, booking_id, cruise_id, cruise_cabin_id, cabin_type_id,
                            cabin_code_snapshot, cabin_type_name_snapshot,
                            min_occupancy_snapshot, max_occupancy_snapshot,
                            room_price_snapshot_vnd, allocation_status)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'HELD')
                        """, roomId, bookingId, cruiseId, r.cruiseCabinId(), uuid(cab, "cabin_type_id"),
                        string(cab, "cabin_code"), string(cab, "cabin_type_name"),
                        integer(cab, "min_occupancy"), integer(cab, "max_occupancy"),
                        requiredPositiveLong(cab.get("room_price_vnd")));

                for (PassengerInput p : r.passengers()) {
                    store.jdbc.update("""
                            INSERT INTO casms_core.booking_passenger(
                                id, booking_id, booking_room_id, full_name, date_of_birth, nationality,
                                identity_document_type, identity_document_number, contact_phone,
                                passenger_status, checkin_status)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'RESERVED', 'NOT_CHECKED_IN')
                            """, UUID.randomUUID(), bookingId, roomId,
                            p.fullName().trim(), Date.valueOf(p.dateOfBirth()),
                            p.nationality().trim().toUpperCase(Locale.ROOT),
                            trimOrNull(p.identityDocumentType()), trimOrNull(p.identityDocumentNumber()),
                            BookingPayload.phone(p.contactPhone()));
                }
            }

            // Immutable package snapshot
            store.jdbc.update("""
                    INSERT INTO casms_core.booking_package_snapshot(
                        id, booking_id, cruise_id, service_package_id,
                        package_code_snapshot, package_name_snapshot,
                        unit_price_snapshot_vnd, commission_unit_snapshot_vnd,
                        supplier_payable_unit_snapshot_vnd, passenger_count, package_total_vnd)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), bookingId, cruiseId, req.servicePackageId(),
                    string(pkg, "code"), string(pkg, "name"),
                    pkgUnitPrice, pkgCommUnit, pkgPayableUnit, totalPax, pkgTotal);

            // Immutable commercial offering snapshots (for supplier payable & reconciliation)
            var pkgOfferings = store.jdbc.queryForList("""
                    SELECT co.id, co.supplier_id, co.contract_id, co.rate_id, co.offering_name,
                           co.price_per_passenger_vnd, co.commission_rate
                    FROM casms_core.service_package_offering spo
                    JOIN casms_core.cruise_offering co ON co.id = spo.cruise_offering_id
                    WHERE spo.package_id = ? AND co.source_kind = 'COMMERCIAL'
                    ORDER BY co.id
                    """, req.servicePackageId());
            for (var co : pkgOfferings) {
                long unitPrice = ((Number) co.get("price_per_passenger_vnd")).longValue();
                BigDecimal rate = (BigDecimal) co.get("commission_rate");
                long commUnit = BigDecimal.valueOf(unitPrice).multiply(rate)
                        .setScale(0, RoundingMode.HALF_UP).longValueExact();
                long payableUnit = unitPrice - commUnit;
                store.jdbc.update("""
                        INSERT INTO casms_core.booking_offering_snapshot(
                            id, booking_id, cruise_id, cruise_offering_id, supplier_id, contract_id, rate_id,
                            offering_name_snapshot, unit_price_vnd, commission_rate,
                            commission_unit_vnd, supplier_payable_unit_vnd, allocated_passengers,
                            gross_total_vnd, commission_total_vnd, supplier_payable_total_vnd)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID(), bookingId, cruiseId, uuid(co, "id"),
                        uuid(co, "supplier_id"), uuid(co, "contract_id"), uuid(co, "rate_id"),
                        string(co, "offering_name"), unitPrice, rate, commUnit, payableUnit, totalPax,
                        Math.multiplyExact(unitPrice, (long) totalPax),
                        Math.multiplyExact(commUnit, (long) totalPax),
                        Math.multiplyExact(payableUnit, (long) totalPax));
            }

            // Payment instruction (SePay VietQR exact amount, masked account)
            String qrUrl = buildSepayQrUrl(totalAmount, paymentRef);
            store.jdbc.update("""
                    INSERT INTO casms_core.payment_instruction(
                        id, booking_id, provider, bank_name, account_number_masked, account_name,
                        payment_reference, expected_amount_vnd, currency, qr_url, expires_at, status, created_at)
                    VALUES (?, ?, 'SEPAY', ?, ?, ?, ?, ?, 'VND', ?, ?, 'PENDING', ?)
                    """, UUID.randomUUID(), bookingId, sepayBankName, maskAccount(sepayAccountNumber),
                    sepayAccountName, paymentRef, totalAmount, qrUrl, Timestamp.from(holdExpiresAt), Timestamp.from(now));

            audit(bookingId, actor.id(), "BOOKING_CREATED", null, "PENDING_PAYMENT",
                    "Held " + req.rooms().size() + " cabin(s) for " + totalPax + " passenger(s)");
        } catch (DataIntegrityViolationException ex) {
            throw error(CONFLICT);
        }

        return loadBookingDetail(bookingId, true);
    }

    @Transactional(readOnly = true)
    List<BookingDetail> listMyBookings(CorePrincipal actor) {
        return listMyBookings(actor, null, null, null, null, null, null);
    }

    @Transactional(readOnly = true)
    List<BookingDetail> listMyBookings(CorePrincipal actor, BookingStatus bookingStatus, PaymentStatus paymentStatus,
                                       String cruisePhase, String q, Integer page, Integer size) {
        store.authorize(actor, PASSENGER);
        if (page != null && page < 0) throw error(BAD_REQUEST);
        if (size != null && (size <= 0 || size > 100)) throw error(BAD_REQUEST);
        String normPhase = (cruisePhase == null || cruisePhase.isBlank()) ? null : cruisePhase.trim().toUpperCase(Locale.ROOT);
        if (normPhase != null && !Set.of("UPCOMING", "COMPLETED").contains(normPhase)) {
            throw error(BAD_REQUEST);
        }
        StringBuilder sql = new StringBuilder("""
                SELECT b.id
                FROM casms_core.booking b
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                WHERE b.booker_user_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(actor.id());
        Instant readAt = clock.now();
        if (bookingStatus != null) {
            // Effective status and list filters use the same deadline, without writing on read.
            sql.append(" AND (CASE WHEN b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ? "
                    + "THEN 'EXPIRED' ELSE b.booking_status END) = ?");
            params.add(Timestamp.from(readAt));
            params.add(bookingStatus.name());
        }
        if (paymentStatus != null) {
            sql.append(" AND b.payment_status = ?");
            params.add(paymentStatus.name());
        }
        if ("UPCOMING".equals(normPhase)) {
            sql.append(" AND c.status IN ('APPROVED','IN_PROGRESS')");
        } else if ("COMPLETED".equals(normPhase)) {
            sql.append(" AND c.status = 'COMPLETED'");
        }
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            String pat = "%" + escaped + "%";
            sql.append(" AND (lower(b.booking_code) LIKE ? ESCAPE '\\' OR lower(c.code) LIKE ? ESCAPE '\\' OR lower(c.title) LIKE ? ESCAPE '\\')");
            params.add(pat);
            params.add(pat);
            params.add(pat);
        }
        sql.append(" ORDER BY b.created_at DESC, b.id DESC");
        if (page != null || size != null) {
            int p = page == null ? 0 : page;
            int s = size == null ? 20 : size;
            sql.append(" LIMIT ? OFFSET ?");
            params.add(s);
            params.add(p * s);
        }
        return store.jdbc.queryForList(sql.toString(), params.toArray()).stream()
                .map(r -> loadBookingDetail(uuid(r, "id"), true, true, readAt)).toList();
    }

    @Transactional(readOnly = true)
    BookingDetail getBooking(CorePrincipal actor, UUID bookingId) {
        var row = store.one("SELECT id, cruise_id, booker_user_id FROM casms_core.booking WHERE id = ?", bookingId);
        authorizeBookingRead(actor, uuid(row, "cruise_id"), uuid(row, "booker_user_id"));
        boolean includePayment = actor.role() == PASSENGER
                || actor.role() == OPERATIONS_MANAGER
                || actor.role() == FINANCE_OFFICER;
        boolean includeDob = actor.role() != FINANCE_OFFICER && actor.role() != SHIP_MANAGER;
        return loadBookingDetail(bookingId, includePayment, includeDob);
    }

    @Transactional
    BookingDetail cancelBooking(CorePrincipal actor, UUID bookingId, BookingCancelRequest body) {
        store.authorize(actor, PASSENGER, OPERATIONS_MANAGER);
        if (body == null || body.revision() == null) throw error(BAD_REQUEST);

        var pre = store.one("SELECT cruise_id, booker_user_id FROM casms_core.booking WHERE id = ?", bookingId);
        if (actor.role() == PASSENGER && !actor.id().equals(uuid(pre, "booker_user_id"))) {
            throw error(FORBIDDEN);
        }
        UUID cruiseId = uuid(pre, "cruise_id");
        // Consistent lock order: serialize with webhook & expiry on same cruise
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                Object.class, cruiseId.toString());

        var b = store.one("SELECT * FROM casms_core.booking WHERE id = ? FOR UPDATE", bookingId);
        Instant now = clock.now();
        String status = string(b, "booking_status");
        if ("EXPIRED".equals(status) || ("PENDING_PAYMENT".equals(status) && holdExpired(b, now))) {
            throw new BookingRuleViolation(CONFLICT, "HOLD_EXPIRED");
        }
        if (body.revision() < 0) throw error(BAD_REQUEST);
        if (((Number)b.get("revision")).longValue() != body.revision()) {
            throw new BookingRuleViolation(CONFLICT, "STALE_REVISION");
        }
        if (!"PENDING_PAYMENT".equals(status)) {
            // Paid CONFIRMED bookings cannot be silently cancelled (refund policy pending ADR)
            throw error(CONFLICT);
        }
        // BE-23 + BE-G5-04: Reject direct cancellation of bookings with payment_status != 'UNPAID' (e.g. EXCEPTION / REFUND_REQUIRED)
        String payStatus = string(b, "payment_status");
        if ("EXCEPTION".equals(payStatus) || "REFUND_REQUIRED".equals(payStatus) || !"UNPAID".equals(payStatus)) {
            throw new BookingRuleViolation(CONFLICT, "PAYMENT_EXCEPTION_REQUIRES_RECONCILIATION");
        }
        store.changed(store.jdbc.update("""
                UPDATE casms_core.booking
                SET booking_status = 'CANCELLED', cancelled_at = ?, updated_at = ?
                WHERE id = ? AND revision = ? AND booking_status = 'PENDING_PAYMENT'
                """, Timestamp.from(now), Timestamp.from(now), bookingId, body.revision()));
        store.jdbc.update("UPDATE casms_core.booking_room SET allocation_status = 'RELEASED' WHERE booking_id = ?", bookingId);
        store.jdbc.update("UPDATE casms_core.booking_passenger SET passenger_status = 'CANCELLED' WHERE booking_id = ?", bookingId);
        store.jdbc.update("UPDATE casms_core.payment_instruction SET status = 'CANCELLED' WHERE booking_id = ?", bookingId);
        audit(bookingId, actor.id(), "BOOKING_CANCELLED", "PENDING_PAYMENT", "CANCELLED", trimOrNull(body.reason()));
        return loadBookingDetail(bookingId, true);
    }

    @Transactional(readOnly = true)
    List<EntitlementView> listBookingEntitlements(CorePrincipal actor, UUID bookingId) {
        var row = store.one("SELECT id, cruise_id, booker_user_id FROM casms_core.booking WHERE id = ?", bookingId);
        authorizeBookingRead(actor, uuid(row, "cruise_id"), uuid(row, "booker_user_id"));
        return store.jdbc.queryForList("""
                SELECT pe.*, co.offering_name
                FROM casms_core.passenger_entitlement pe
                JOIN casms_core.cruise_offering co ON co.id = pe.cruise_offering_id
                WHERE pe.booking_id = ?
                ORDER BY pe.entitlement_source, co.offering_name, pe.booking_passenger_id
                """, bookingId).stream().map(r -> new EntitlementView(
                uuid(r, "id"), uuid(r, "booking_id"), uuid(r, "booking_passenger_id"),
                uuid(r, "cruise_id"), uuid(r, "cruise_offering_id"),
                string(r, "offering_name"), string(r, "entitlement_source"),
                string(r, "status"), instant(r, "valid_from"), instant(r, "valid_to")
        )).toList();
    }

    // --- BE05-03 & BE05-04: SePay Webhook Verification, Confirmation, Exception Handling & Entitlements ---

    @Transactional
    SepayWebhookResponse handleSepayWebhook(String authHeader, SepayWebhookRequest payload) {
        verifySepayApiKey(authHeader);
        if (payload == null || payload.id() == null || payload.transferAmount() == null
                || payload.transferType() == null || payload.transferType().isBlank()) {
            throw error(BAD_REQUEST);
        }
        String providerEventId = "SEPAY-" + payload.id();
        String bankRef = trimOrNull(payload.referenceCode());
        String payloadFp = computeWebhookFingerprint(payload);

        // BE-10 + H05-04: Atomic serialization on both provider_event_id and bank_reference_code prevents duplicate webhook races
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-sepay-event:' || ?, 0))",
                Object.class, providerEventId);
        if (bankRef != null) {
            store.jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtextextended('casms-sepay-bankref:' || ?, 0))",
                    Object.class, bankRef);
        }

        // 1. Duplicate webhook detection (provider_event_id OR bank_reference_code) + payload mismatch check!
        var dup = store.jdbc.queryForList("""
                SELECT id, matched_booking_id, processing_status, payload_fingerprint
                FROM casms_core.payment_provider_event
                WHERE provider_event_id = ? OR (? IS NOT NULL AND bank_reference_code = ?)
                LIMIT 1
                """, providerEventId, bankRef, bankRef);
        if (!dup.isEmpty()) {
            var existing = dup.getFirst();
            String existingFp = string(existing, "payload_fingerprint");
            if (existingFp != null && !existingFp.equals(payloadFp)) {
                throw error(CONFLICT); // Same provider_event_id with tampered/different payload!
            }
            return new SepayWebhookResponse(true, "DUPLICATE",
                    uuid(existing, "id"), uuid(existing, "matched_booking_id"), "Duplicate provider event ignored");
        }

        // Validate integer VND amount
        long amountVnd;
        try {
            amountVnd = payload.transferAmount().setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (ArithmeticException ex) {
            throw error(BAD_REQUEST);
        }
        if (amountVnd <= 0) throw error(BAD_REQUEST);

        String currency = payload.currency() == null || payload.currency().isBlank()
                ? "VND" : payload.currency().trim().toUpperCase(Locale.ROOT);
        String transferType = payload.transferType().trim().toLowerCase(Locale.ROOT);
        String extractedRef = extractPaymentReference(payload.code(), payload.content(), payload.description());
        Instant txAt = parseSepayDate(payload.transactionDate());
        Instant now = clock.now();
        UUID eventId = UUID.randomUUID();

        // Ignore outgoing transfers cleanly
        if (!"in".equals(transferType)) {
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, null,
                    "IGNORED_OUTGOING", "Non-incoming transfer ignored", payloadFp, now);
            return new SepayWebhookResponse(true, "IGNORED_OUTGOING", eventId, null, "Outgoing transfer ignored");
        }

        // H05-02: Strict receiving account & bank reference verification (missing evidence cannot confirm!)
        boolean hasAccount = payload.accountNumber() != null && !payload.accountNumber().isBlank();
        boolean accountMatches = hasAccount && sepayAccountNumber.equals(payload.accountNumber().trim());
        boolean hasBankRef = bankRef != null && !bankRef.isBlank();

        // Find booking by payment_reference (if extracted)
        UUID matchedBookingId = null;
        if (extractedRef != null) {
            var found = store.jdbc.queryForList(
                    "SELECT id, cruise_id FROM casms_core.booking WHERE payment_reference = ?", extractedRef);
            if (!found.isEmpty()) {
                matchedBookingId = uuid(found.getFirst(), "id");
                // Lock cruise inventory BEFORE locking booking (consistent lock order -> zero deadlock!)
                store.jdbc.queryForObject(
                        "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                        Object.class, uuid(found.getFirst(), "cruise_id").toString());
            }
        }

        // Case A: Unmatched reference, missing/wrong receiving account, missing bank ref, or non-VND currency
        if (matchedBookingId == null || !accountMatches || !hasBankRef || !"VND".equals(currency)) {
            String note = !accountMatches ? "Receiving account missing or mismatch"
                    : (!hasBankRef ? "Missing bank reference code"
                    : (!"VND".equals(currency) ? "Unsupported currency: " + currency : "No booking matches payment reference"));
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                    "UNMATCHED", note, payloadFp, now);
            insertReconciliation(eventId, matchedBookingId, "UNMATCHED", amountVnd, null, note, now);
            return new SepayWebhookResponse(true, "UNMATCHED", eventId, matchedBookingId, note);
        }

        // Lock booking row FOR UPDATE
        var booking = store.one("SELECT * FROM casms_core.booking WHERE id = ? FOR UPDATE", matchedBookingId);
        // Sample processing time AFTER the inventory/booking locks, not before waiting.
        now = clock.now();
        String bookingStatus = string(booking, "booking_status");
        long expectedVnd = ((Number) booking.get("total_amount_vnd")).longValue();
        UUID cruiseId = uuid(booking, "cruise_id");
        String cruiseStatus = string(store.one("SELECT status FROM casms_core.cruise WHERE id = ?", cruiseId), "status");

        // Case B: Already confirmed -> duplicate payment needs refund reconciliation
        if ("CONFIRMED".equals(bookingStatus)) {
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                    "DUPLICATE", "Payment received for already confirmed booking", payloadFp, now);
            insertReconciliation(eventId, matchedBookingId, "DUPLICATE_PAYMENT", amountVnd, expectedVnd,
                    "Duplicate payment after confirmation", now);
            return new SepayWebhookResponse(true, "DUPLICATE", eventId, matchedBookingId, "Duplicate payment recorded for reconciliation");
        }

        // Case C: Cancelled booking OR cancelled cruise -> record reconciliation, NEVER confirm!
        if ("CANCELLED".equals(bookingStatus) || "CANCELLED".equals(cruiseStatus)) {
            String exType = "CANCELLED".equals(cruiseStatus) ? "CRUISE_CANCELLED_PAID" : "BOOKING_CANCELLED";
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                    "EXPIRED_OR_CANCELLED", "Payment received for cancelled booking/cruise", payloadFp, now);
            insertReconciliation(eventId, matchedBookingId, exType, amountVnd, expectedVnd,
                    "Funds received after cancellation", now);
            store.jdbc.update("UPDATE casms_core.booking SET payment_status = 'REFUND_REQUIRED', updated_at = ? WHERE id = ?",
                    Timestamp.from(now), matchedBookingId);
            audit(matchedBookingId, null, "LATE_PAYMENT_CANCELLED", bookingStatus, bookingStatus,
                    "Received " + amountVnd + " VND after cancellation; refund required");
            return new SepayWebhookResponse(true, "EXPIRED_OR_CANCELLED", eventId, matchedBookingId, "Cancelled; reconciliation created");
        }

        // Case D: Strict half-open hold interval [created_at, hold_expires_at) — now >= hold_expires_at is EXPIRED!
        if ("EXPIRED".equals(bookingStatus) || holdExpired(booking, now)) {
            if ("PENDING_PAYMENT".equals(bookingStatus)) {
                expireSingleBooking(matchedBookingId, now);
            }
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                    "EXPIRED_OR_CANCELLED", "Payment received at or after hold expiration", payloadFp, now);
            insertReconciliation(eventId, matchedBookingId, "LATE_AFTER_EXPIRY", amountVnd, expectedVnd,
                    "Funds received at or after hold expiry; manual reconciliation/refund required", now);
            store.jdbc.update("UPDATE casms_core.booking SET payment_status = 'REFUND_REQUIRED', updated_at = ? WHERE id = ?",
                    Timestamp.from(now), matchedBookingId);
            audit(matchedBookingId, null, "LATE_PAYMENT_EXPIRED", "EXPIRED", "EXPIRED",
                    "Received " + amountVnd + " VND after hold expiry; refund required");
            return new SepayWebhookResponse(true, "EXPIRED_OR_CANCELLED", eventId, matchedBookingId, "Hold expired; reconciliation created");
        }

        // H05-03: Verify all booking_room allocations are still HELD and no prior verified_bank_transaction exists
        long nonHeldRooms = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.booking_room WHERE booking_id = ? AND allocation_status <> 'HELD'",
                Long.class, matchedBookingId);
        long existingVerified = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.verified_bank_transaction WHERE booking_id = ?",
                Long.class, matchedBookingId);
        if (nonHeldRooms > 0 || existingVerified > 0) {
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                    "EXPIRED_OR_CANCELLED", "Inventory not held or already verified", payloadFp, now);
            insertReconciliation(eventId, matchedBookingId, "DUPLICATE_PAYMENT", amountVnd, expectedVnd,
                    "Inventory no longer held or payment already verified", now);
            return new SepayWebhookResponse(true, "EXPIRED_OR_CANCELLED", eventId, matchedBookingId, "Reconciliation created");
        }

        // Case E: Exact VND amount check — NO deposit, NO installment, NO tolerance!
        if (amountVnd != expectedVnd) {
            String exType = amountVnd < expectedVnd ? "UNDERPAID" : "OVERPAID";
            String note = exType + ": received " + amountVnd + " VND, expected " + expectedVnd + " VND";
            insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                    currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                    "AMOUNT_MISMATCH", note, payloadFp, now);
            insertReconciliation(eventId, matchedBookingId, exType, amountVnd, expectedVnd, note, now);
            store.jdbc.update("UPDATE casms_core.booking SET payment_status = 'EXCEPTION', updated_at = ? WHERE id = ?",
                    Timestamp.from(now), matchedBookingId);
            store.jdbc.update("UPDATE casms_core.payment_instruction SET status = 'EXCEPTION' WHERE booking_id = ?", matchedBookingId);
            audit(matchedBookingId, null, "PAYMENT_" + exType, "PENDING_PAYMENT", "PENDING_PAYMENT", note);
            return new SepayWebhookResponse(true, "AMOUNT_MISMATCH", eventId, matchedBookingId, note);
        }

        // Case F: Exact match & valid hold -> Atomic confirmation + Verified bank tx + Idempotent Entitlements!
        insertProviderEvent(eventId, providerEventId, bankRef, transferType, payload.accountNumber(),
                currency, amountVnd, extractedRef, payload.content(), txAt, matchedBookingId,
                "MATCHED_CONFIRMED", "Exact VND payment verified", payloadFp, now);
        store.jdbc.update("""
                INSERT INTO casms_core.verified_bank_transaction(
                    id, provider_event_id, booking_id, bank_reference_code, amount_vnd, currency, verified_at)
                VALUES (?, ?, ?, ?, ?, 'VND', ?)
                """, UUID.randomUUID(), eventId, matchedBookingId, bankRef, amountVnd, Timestamp.from(now));

        store.jdbc.update("""
                UPDATE casms_core.booking
                SET booking_status = 'CONFIRMED', payment_status = 'PAID', confirmed_at = ?, updated_at = ?
                WHERE id = ?
                """, Timestamp.from(now), Timestamp.from(now), matchedBookingId);
        store.jdbc.update("UPDATE casms_core.booking_room SET allocation_status = 'CONFIRMED' WHERE booking_id = ?", matchedBookingId);
        store.jdbc.update("UPDATE casms_core.booking_passenger SET passenger_status = 'CONFIRMED' WHERE booking_id = ?", matchedBookingId);
        store.jdbc.update("UPDATE casms_core.payment_instruction SET status = 'PAID' WHERE booking_id = ?", matchedBookingId);

        issueEntitlementsIdempotently(matchedBookingId, cruiseId, now);

        // P04.1-05: Record durable provisioning task inside payment tx; execute after commit so email/provisioning errors NEVER roll back payment!
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_provisioning_task(id, booking_id, status, attempt_count, created_at)
                VALUES (?, ?, 'PENDING', 0, ?)
                ON CONFLICT (booking_id) DO NOTHING
                """, UUID.randomUUID(), matchedBookingId, Timestamp.from(now));
        final UUID confirmedBookingId = matchedBookingId;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    passengerIdentity.processProvisioningTaskSafe(confirmedBookingId);
                }
            });
        }

        audit(matchedBookingId, null, "BOOKING_CONFIRMED", "PENDING_PAYMENT", "CONFIRMED",
                "Verified bank transfer " + amountVnd + " VND; entitlements issued");

        return new SepayWebhookResponse(true, "MATCHED_CONFIRMED", eventId, matchedBookingId, "Booking confirmed and entitlements issued");
    }

    // --- Hold Expiry Job (Automatic Scheduler + Manual OPS Trigger, Idempotent & Multi-Instance Safe) ---

    @Scheduled(fixedDelayString = "${coreiam.booking.expiry-poll-ms:60000}")
    @Transactional
    void scheduledExpireHolds() {
        expireOverdueHoldsInternal();
    }

    @Transactional
    HoldExpiryResult expireHolds(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, FINANCE_OFFICER);
        return expireOverdueHoldsInternal();
    }

    private HoldExpiryResult expireOverdueHoldsInternal() {
        Instant now = clock.now();
        var candidates = store.jdbc.queryForList("""
                SELECT DISTINCT cruise_id FROM casms_core.booking
                WHERE booking_status = 'PENDING_PAYMENT' AND hold_expires_at <= ?
                ORDER BY cruise_id
                LIMIT 50
                """, Timestamp.from(now));

        int totalExpired = 0;
        for (var cRow : candidates) {
            UUID cruiseId = uuid(cRow, "cruise_id");
            store.jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                    Object.class, cruiseId.toString());
            var expiredRows = store.jdbc.queryForList("""
                    SELECT id FROM casms_core.booking
                    WHERE cruise_id = ? AND booking_status = 'PENDING_PAYMENT' AND hold_expires_at <= ?
                    FOR UPDATE SKIP LOCKED
                    """, cruiseId, Timestamp.from(now));
            for (var bRow : expiredRows) {
                expireSingleBooking(uuid(bRow, "id"), now);
                totalExpired++;
            }
        }
        return new HoldExpiryResult(totalExpired, now);
    }

    // --- BE05-05: Internal Bookings, Finance Summary, Reconciliations & Supplier Scoped Demand ---

    @Transactional(readOnly = true)
    List<BookingDetail> listCruiseBookings(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, FINANCE_OFFICER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        var cruise = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(cruise, "ship_id"));
        } else if (actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }
        boolean includePayment = actor.role() == OPERATIONS_MANAGER || actor.role() == FINANCE_OFFICER;
        boolean includeDob = actor.role() != FINANCE_OFFICER && actor.role() != SHIP_MANAGER;
        return store.jdbc.queryForList(
                "SELECT id FROM casms_core.booking WHERE cruise_id = ? ORDER BY created_at DESC",
                cruiseId).stream().map(r -> loadBookingDetail(uuid(r, "id"), includePayment, includeDob)).toList();
    }

    @Transactional(readOnly = true)
    CruiseFinanceSummary financeSummary(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == CRUISE_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }

        var bAgg = store.one("""
                SELECT count(*) AS cnt,
                       coalesce(sum(passenger_count), 0) AS pax,
                       coalesce(sum(room_total_vnd), 0) AS room_rev,
                       coalesce(sum(package_total_vnd), 0) AS pkg_gross,
                       coalesce(sum(total_amount_vnd), 0) AS receipts
                FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status = 'CONFIRMED'
                """, cruiseId);

        var commAgg = store.one("""
                SELECT coalesce(sum(bos.commission_total_vnd), 0) AS comm,
                       coalesce(sum(bos.supplier_payable_total_vnd), 0) AS payable
                FROM casms_core.booking_offering_snapshot bos
                JOIN casms_core.booking b ON b.id = bos.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED'
                """, cruiseId);

        var costAgg = store.one("""
                SELECT coalesce(sum(CASE WHEN cost_group = 'MANAGEMENT' THEN estimated_vnd ELSE 0 END), 0) AS mgmt,
                       coalesce(sum(CASE WHEN cost_group = 'OPERATION' THEN estimated_vnd ELSE 0 END), 0) AS op
                FROM casms_core.cruise_cost
                WHERE cruise_id = ?
                """, cruiseId);

        // H05-08: Only cruise-linked reconciliations (NEVER include global unmatched booking_id IS NULL transfers!)
        var reconAgg = store.one("""
                SELECT count(*) AS open_cnt,
                       coalesce(sum(pr.received_amount_vnd), 0) AS recon_vnd
                FROM casms_core.payment_reconciliation pr
                JOIN casms_core.booking b ON b.id = pr.booking_id
                WHERE pr.status IN ('OPEN', 'REFUND_PENDING')
                  AND b.cruise_id = ?
                """, cruiseId);

        long roomRev = ((Number) bAgg.get("room_rev")).longValue();
        long pkgGross = ((Number) bAgg.get("pkg_gross")).longValue();
        long receipts = ((Number) bAgg.get("receipts")).longValue();
        long comm = ((Number) commAgg.get("comm")).longValue();
        long payable = ((Number) commAgg.get("payable")).longValue();
        // Company revenue = Room revenue + Package commission (NEVER double-subtract supplier payable!)
        long companyRev = Math.addExact(roomRev, comm);

        return new CruiseFinanceSummary(
                cruiseId,
                ((Number) bAgg.get("cnt")).intValue(),
                ((Number) bAgg.get("pax")).intValue(),
                receipts, roomRev, pkgGross, comm, payable, companyRev,
                ((Number) costAgg.get("mgmt")).longValue(),
                ((Number) costAgg.get("op")).longValue(),
                ((Number) reconAgg.get("recon_vnd")).longValue(),
                ((Number) reconAgg.get("open_cnt")).intValue(),
                null, // realizedOperatingRevenueVnd — pre-voyage booking receipts != realized operating revenue
                null, // actualCostVnd — null until BE06 operations
                null  // actualProfitVnd — null until BE06 operations
        );
    }

    @Transactional(readOnly = true)
    List<ReconciliationView> listReconciliations(CorePrincipal actor) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER);
        return store.jdbc.queryForList(
                "SELECT * FROM casms_core.payment_reconciliation ORDER BY created_at DESC"
        ).stream().map(r -> new ReconciliationView(
                uuid(r, "id"), uuid(r, "provider_event_id"), uuid(r, "booking_id"),
                string(r, "exception_type"),
                ((Number) r.get("received_amount_vnd")).longValue(),
                r.get("expected_amount_vnd") == null ? null : ((Number) r.get("expected_amount_vnd")).longValue(),
                Boolean.TRUE.equals(r.get("refund_required")),
                string(r, "status"), string(r, "resolution_note"), instant(r, "created_at")
        )).toList();
    }

    @Transactional(readOnly = true)
    SupplierCruiseDemand supplierCruiseDemand(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, SUPPLIER);
        UUID supplierId = actor.supplierId();
        if (supplierId == null) throw error(FORBIDDEN);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ?", cruiseId);

        // Strictly scoped to own supplier's confirmed bookings — ZERO passenger PII, ZERO other supplier data!
        var rows = store.jdbc.queryForList("""
                SELECT bos.cruise_offering_id,
                       bos.offering_name_snapshot,
                       sum(bos.allocated_passengers) AS pax,
                       bos.unit_price_vnd,
                       bos.supplier_payable_unit_vnd,
                       sum(bos.supplier_payable_total_vnd) AS payable_total
                FROM casms_core.booking_offering_snapshot bos
                JOIN casms_core.booking b ON b.id = bos.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bos.supplier_id = ?
                GROUP BY bos.cruise_offering_id, bos.offering_name_snapshot, bos.unit_price_vnd, bos.supplier_payable_unit_vnd
                ORDER BY bos.offering_name_snapshot
                """, cruiseId, supplierId);

        List<SupplierOfferingDemand> items = rows.stream().map(r -> new SupplierOfferingDemand(
                uuid(r, "cruise_offering_id"),
                string(r, "offering_name_snapshot"),
                ((Number) r.get("pax")).intValue(),
                ((Number) r.get("unit_price_vnd")).longValue(),
                ((Number) r.get("supplier_payable_unit_vnd")).longValue(),
                ((Number) r.get("payable_total")).longValue()
        )).toList();
        return new SupplierCruiseDemand(cruiseId, supplierId, items);
    }

    // --- Internal Helpers ---

    private void issueEntitlementsIdempotently(UUID bookingId, UUID cruiseId, Instant now) {
        var cruise = store.one("SELECT departure_at, return_at FROM casms_core.cruise WHERE id = ?", cruiseId);
        Timestamp validFrom = (Timestamp) cruise.get("departure_at");
        Timestamp validTo = (Timestamp) cruise.get("return_at");

        // 1. Commercial offerings from the paid service package
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_entitlement(
                    id, booking_id, booking_passenger_id, cruise_id, cruise_offering_id,
                    entitlement_source, status, valid_from, valid_to, created_at)
                SELECT gen_random_uuid(), ?, bp.id, ?, bos.cruise_offering_id,
                       'SERVICE_PACKAGE', 'ACTIVE', ?, ?, ?
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking_offering_snapshot bos ON bos.booking_id = bp.booking_id
                WHERE bp.booking_id = ?
                ON CONFLICT (booking_passenger_id, cruise_offering_id) DO NOTHING
                """, bookingId, cruiseId, validFrom, validTo, Timestamp.from(now), bookingId);

        // 2. SHIP_INCLUDED free offerings on this cruise (no fake supplier!)
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_entitlement(
                    id, booking_id, booking_passenger_id, cruise_id, cruise_offering_id,
                    entitlement_source, status, valid_from, valid_to, created_at)
                SELECT gen_random_uuid(), ?, bp.id, ?, co.id,
                       'SHIP_INCLUDED', 'ACTIVE', ?, ?, ?
                FROM casms_core.booking_passenger bp
                JOIN casms_core.cruise_offering co ON co.cruise_id = ? AND co.source_kind = 'SHIP_INCLUDED'
                WHERE bp.booking_id = ?
                ON CONFLICT (booking_passenger_id, cruise_offering_id) DO NOTHING
                """, bookingId, cruiseId, validFrom, validTo, Timestamp.from(now), cruiseId, bookingId);
    }

    private void expireSingleBooking(UUID bookingId, Instant now) {
        store.jdbc.update("""
                UPDATE casms_core.booking
                SET booking_status = 'EXPIRED', updated_at = ?
                WHERE id = ? AND booking_status = 'PENDING_PAYMENT'
                """, Timestamp.from(now), bookingId);
        store.jdbc.update("UPDATE casms_core.booking_room SET allocation_status = 'RELEASED' WHERE booking_id = ?", bookingId);
        store.jdbc.update("UPDATE casms_core.booking_passenger SET passenger_status = 'CANCELLED' WHERE booking_id = ?", bookingId);
        store.jdbc.update("UPDATE casms_core.payment_instruction SET status = 'EXPIRED' WHERE booking_id = ? AND status = 'PENDING'", bookingId);
        audit(bookingId, null, "BOOKING_EXPIRED", "PENDING_PAYMENT", "EXPIRED", "Hold expired and cabins released");
    }

    private boolean isCruiseSellable(Map<String, Object> cruise, Instant now) {
        if (!"APPROVED".equals(string(cruise, "status"))) return false;
        if (!"OPEN".equals(string(cruise, "sale_control"))) return false;
        Instant open = instant(cruise, "sale_open_at");
        Instant close = instant(cruise, "sale_close_at");
        if (now.isBefore(open) || now.isAfter(close)) return false;
        Boolean hasInspection = store.jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM casms_core.ship_inspection WHERE cruise_id = ?)",
                Boolean.class, uuid(cruise, "id"));
        return Boolean.TRUE.equals(hasInspection);
    }

    private Map<String, Object> loadActivePackageForCruise(UUID cruiseId, UUID packageId) {
        var rows = store.jdbc.queryForList("""
                SELECT * FROM casms_core.service_package
                WHERE id = ? AND cruise_id = ? AND status = 'ACTIVE'
                """, packageId, cruiseId);
        if (rows.isEmpty()) throw error(UNPROCESSABLE_ENTITY);
        return rows.getFirst();
    }

    private Map<String, Object> loadCruiseCabin(UUID cruiseId, UUID cruiseCabinId) {
        var rows = store.jdbc.queryForList("""
                SELECT cc.*, ct.name AS cabin_type_name
                FROM casms_core.cruise_cabin cc
                JOIN casms_core.cabin_type ct ON ct.id = cc.cabin_type_id
                WHERE cc.id = ? AND cc.cruise_id = ?
                """, cruiseCabinId, cruiseId);
        if (rows.isEmpty()) throw error(UNPROCESSABLE_ENTITY);
        return rows.getFirst();
    }

    private boolean isCabinAvailable(UUID cruiseCabinId) {
        Timestamp nowTs = Timestamp.from(clock.now());
        long active = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_room br
                JOIN casms_core.booking b ON b.id = br.booking_id
                WHERE br.cruise_cabin_id = ? AND br.allocation_status IN ('HELD','CONFIRMED')
                  AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                """, Long.class, cruiseCabinId, nowTs);
        return active == 0;
    }

    private void verifyRemainingPassengerAndOfferingCapacity(Map<String, Object> cruise, UUID packageId, int requestedPax) {
        UUID cruiseId = uuid(cruise, "id");
        int maxPax = integer(cruise, "max_passengers");
        Timestamp nowTs = Timestamp.from(clock.now());
        long reservedPax = store.jdbc.queryForObject("""
                SELECT coalesce(sum(passenger_count), 0)
                FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status IN ('PENDING_PAYMENT','CONFIRMED')
                  AND NOT (booking_status = 'PENDING_PAYMENT' AND hold_expires_at <= ?)
                """, Long.class, cruiseId, nowTs);
        if (reservedPax + requestedPax > maxPax) {
            throw new BookingRuleViolation(CONFLICT, "CRUISE_CAPACITY_EXCEEDED");
        }

        // Check shared commercial offering capacity across ALL active non-expired bookings (HELD + CONFIRMED)
        var limits = store.jdbc.queryForList("""
                SELECT co.id, co.offering_capacity_limit,
                       coalesce((
                           SELECT sum(bos.allocated_passengers)
                           FROM casms_core.booking_offering_snapshot bos
                           JOIN casms_core.booking b ON b.id = bos.booking_id
                           WHERE bos.cruise_offering_id = co.id
                             AND b.booking_status IN ('PENDING_PAYMENT','CONFIRMED')
                             AND NOT (b.booking_status = 'PENDING_PAYMENT' AND b.hold_expires_at <= ?)
                       ), 0) AS used_pax
                FROM casms_core.service_package_offering spo
                JOIN casms_core.cruise_offering co ON co.id = spo.cruise_offering_id
                WHERE spo.package_id = ? AND co.offering_capacity_limit IS NOT NULL
                """, nowTs, packageId);
        for (var lim : limits) {
            int cap = ((Number) lim.get("offering_capacity_limit")).intValue();
            long used = ((Number) lim.get("used_pax")).longValue();
            if (used + requestedPax > cap) {
                throw new BookingRuleViolation(CONFLICT, "OFFERING_CAPACITY_EXCEEDED");
            }
        }
    }

    private void authorizeBookingRead(CorePrincipal actor, UUID cruiseId, UUID bookerUserId) {
        store.authorize(actor, PASSENGER, OPERATIONS_MANAGER, FINANCE_OFFICER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        if (actor.role() == PASSENGER) {
            if (!actor.id().equals(bookerUserId)) throw error(FORBIDDEN);
            return;
        }
        if (actor.role() == OPERATIONS_MANAGER || actor.role() == FINANCE_OFFICER) {
            return;
        }
        if (actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
            return;
        }
        if (actor.role() == SHIP_MANAGER) {
            var cruise = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
            fleet.authorizeShip(actor, uuid(cruise, "ship_id"));
            return;
        }
        throw error(FORBIDDEN);
    }

    private void requireAssignedRole(UUID userId, UUID cruiseId, String assignmentType) {
        long cnt = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_manager
                WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = ? AND active = true
                """, Long.class, cruiseId, userId, assignmentType);
        if (cnt == 0) throw error(FORBIDDEN);
    }

    private BookingDetail loadBookingDetail(UUID bookingId, boolean includePayment) {
        return loadBookingDetail(bookingId, includePayment, true);
    }

    private BookingDetail loadBookingDetail(UUID bookingId, boolean includePayment, boolean includePassengerDob) {
        return loadBookingDetail(bookingId, includePayment, includePassengerDob, clock.now());
    }

    private BookingDetail loadBookingDetail(UUID bookingId, boolean includePayment, boolean includePassengerDob, Instant readAt) {
        var b = store.one("""
                SELECT b.*, bps.package_code_snapshot, bps.package_name_snapshot, bps.unit_price_snapshot_vnd,
                       c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status,
                       c.departure_at, c.return_at, s.name AS ship_name
                FROM casms_core.booking b
                JOIN casms_core.booking_package_snapshot bps ON bps.booking_id = b.id
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                JOIN casms_core.ship s ON s.id = c.ship_id
                WHERE b.id = ?
                """, bookingId);
        var rooms = store.jdbc.queryForList(
                "SELECT * FROM casms_core.booking_room WHERE booking_id = ? ORDER BY cabin_code_snapshot", bookingId)
                .stream().map(r -> new BookingRoomView(
                        uuid(r, "id"), uuid(r, "cruise_cabin_id"), uuid(r, "cabin_type_id"),
                        string(r, "cabin_code_snapshot"), string(r, "cabin_type_name_snapshot"),
                        integer(r, "min_occupancy_snapshot"), integer(r, "max_occupancy_snapshot"),
                        ((Number) r.get("room_price_snapshot_vnd")).longValue(),
                        string(r, "allocation_status")
                )).toList();
        var passengers = store.jdbc.queryForList(
                "SELECT * FROM casms_core.booking_passenger WHERE booking_id = ? ORDER BY full_name", bookingId)
                .stream().map(r -> new BookingPassengerView(
                        uuid(r, "id"), uuid(r, "booking_room_id"), string(r, "full_name"),
                        includePassengerDob ? ((Date) r.get("date_of_birth")).toLocalDate() : null,
                        string(r, "nationality"),
                        string(r, "passenger_status"), string(r, "checkin_status")
                )).toList();
        BookingStatus bStatus = BookingStatus.valueOf(string(b, "booking_status"));
        if (bStatus == BookingStatus.PENDING_PAYMENT && holdExpired(b, readAt)) {
            bStatus = BookingStatus.EXPIRED;
        }
        PaymentStatus pStatus = PaymentStatus.valueOf(string(b, "payment_status"));
        PaymentInstructionView pi = null;
        if (includePayment && bStatus == BookingStatus.PENDING_PAYMENT
                && pStatus == PaymentStatus.UNPAID && isPaymentInfrastructureReady()
                && !"CANCELLED".equals(string(b, "cruise_status"))) {
            var piRow = store.one("SELECT * FROM casms_core.payment_instruction WHERE booking_id = ?", bookingId);
            if ("PENDING".equals(string(piRow, "status")) && readAt.isBefore(instant(piRow, "expires_at"))) {
                pi = new PaymentInstructionView(
                    uuid(piRow, "id"), string(piRow, "provider"), string(piRow, "bank_name"),
                    string(piRow, "account_number_masked"), string(piRow, "account_name"),
                    string(piRow, "payment_reference"), ((Number) piRow.get("expected_amount_vnd")).longValue(),
                    string(piRow, "currency"), string(piRow, "qr_url"), instant(piRow, "expires_at"),
                    string(piRow, "status"),
                    sepayAccountNumber.isBlank() ? null : sepayAccountNumber);
            }
        }
        long paidAmountVnd = store.jdbc.queryForObject(
                "SELECT coalesce(sum(amount_vnd), 0) FROM casms_core.verified_bank_transaction WHERE booking_id = ?",
                Long.class, bookingId);
        int activeEnts = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.passenger_entitlement WHERE booking_id = ? AND status = 'ACTIVE'",
                Integer.class, bookingId);
        boolean paidBooking = bStatus == BookingStatus.CONFIRMED && pStatus == PaymentStatus.PAID;
        boolean qrAvailable = paidBooking && PassengerQrPolicy.activeVoyage(string(b, "cruise_status"))
                && passengers.stream().anyMatch(p -> "CONFIRMED".equals(p.passengerStatus()));
        List<String> allowedActions;
        if (bStatus == BookingStatus.PENDING_PAYMENT) {
            if (pStatus != PaymentStatus.UNPAID) {
                allowedActions = List.of();
            } else {
                allowedActions = pi == null ? List.of("CANCEL") : List.of("PAY", "CANCEL");
            }
        } else if (paidBooking) {
            allowedActions = qrAvailable ? List.of("VIEW_ENTITLEMENTS", "ISSUE_QR") : List.of("VIEW_ENTITLEMENTS");
        } else {
            allowedActions = List.of();
        }

        return new BookingDetail(
                uuid(b, "id"), string(b, "booking_code"), uuid(b, "cruise_id"), uuid(b, "booker_user_id"),
                uuid(b, "service_package_id"), string(b, "package_code_snapshot"), string(b, "package_name_snapshot"),
                bStatus, pStatus,
                integer(b, "passenger_count"),
                ((Number) b.get("room_total_vnd")).longValue(),
                ((Number) b.get("unit_price_snapshot_vnd")).longValue(),
                ((Number) b.get("package_total_vnd")).longValue(),
                ((Number) b.get("total_amount_vnd")).longValue(),
                string(b, "currency"), instant(b, "hold_expires_at"), string(b, "payment_reference"),
                instant(b, "created_at"), instant(b, "confirmed_at"), instant(b, "cancelled_at"),
                ((Number) b.get("revision")).longValue(),
                rooms, passengers, pi,
                string(b, "cruise_code"), string(b, "cruise_title"), string(b, "cruise_status"),
                instant(b, "departure_at"), instant(b, "return_at"), string(b, "ship_name"),
                paidAmountVnd, activeEnts, qrAvailable, allowedActions);
    }

    private void verifySepayApiKey(String authHeader) {
        if (!sepayEnabled || sepayApiKey.isBlank() || authHeader == null) {
            throw error(UNAUTHORIZED);
        }
        String trimmed = authHeader.trim();
        if (!trimmed.regionMatches(true, 0, "Apikey ", 0, 7)) {
            throw error(UNAUTHORIZED);
        }
        String provided = trimmed.substring(7).trim();
        if (!MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                sepayApiKey.getBytes(StandardCharsets.UTF_8))) {
            throw error(UNAUTHORIZED);
        }
    }

    private void insertProviderEvent(UUID id, String providerEventId, String bankRef, String transferType,
                                     String account, String currency, long amountVnd, String extractedRef,
                                     String content, Instant txAt, UUID bookingId,
                                     String status, String note, String payloadFp, Instant now) {
        store.jdbc.update("""
                INSERT INTO casms_core.payment_provider_event(
                    id, provider, provider_event_id, bank_reference_code, transfer_type,
                    receiving_account, currency, amount_vnd, extracted_reference, content,
                    transaction_at, matched_booking_id, processing_status, processing_note,
                    payload_fingerprint, received_at)
                VALUES (?, 'SEPAY', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, providerEventId, bankRef, transferType, maskAccount(account),
                currency, amountVnd, extractedRef, trimOrNull(content),
                txAt == null ? null : Timestamp.from(txAt), bookingId, status, note, payloadFp, Timestamp.from(now));
    }

    private static boolean holdExpired(Map<String, Object> booking, Instant at) {
        return !at.isBefore(instant(booking, "hold_expires_at"));
    }

    private boolean storedIntentMatches(UUID bookingId, String fingerprint) {
        // Read immutable booking intent fields; do not rewrite historical fingerprints.
        var booking = store.one("SELECT cruise_id, service_package_id, booker_contact_email, passenger_count FROM casms_core.booking WHERE id = ?", bookingId);
        var rooms = store.jdbc.queryForList("""
                SELECT br.id, br.cruise_cabin_id FROM casms_core.booking_room br WHERE br.booking_id = ?
                ORDER BY br.cruise_cabin_id
                """, bookingId);
        var persistedRooms = new ArrayList<BookingRoomRequest>();
        int passengerCount = 0;
        for (var room : rooms) {
            var pax = store.jdbc.queryForList("""
                    SELECT full_name, date_of_birth, nationality, identity_document_type,
                           identity_document_number, contact_phone
                    FROM casms_core.booking_passenger WHERE booking_id = ? AND booking_room_id = ?
                    """, bookingId, uuid(room, "id"));
            if (pax.isEmpty()) return false;
            var inputs = pax.stream().map(r -> new PassengerInput(string(r, "full_name"),
                    r.get("date_of_birth") == null ? null : ((Date) r.get("date_of_birth")).toLocalDate(),
                    string(r, "nationality"), string(r, "identity_document_type"),
                    string(r, "identity_document_number"), string(r, "contact_phone"))).toList();
            passengerCount += inputs.size();
            persistedRooms.add(new BookingRoomRequest(uuid(room, "cruise_cabin_id"), inputs));
        }
        if (persistedRooms.isEmpty() || passengerCount != integer(booking, "passenger_count")) return false;
        try {
            return fingerprint.equals(BookingPayload.fingerprint(new BookingCreateRequest(
                    uuid(booking, "cruise_id"), uuid(booking, "service_package_id"), persistedRooms,
                    string(booking, "booker_contact_email"))));
        } catch (BookingRuleViolation ex) {
            return false; // malformed prior data: fail closed, never create a second booking
        }
    }

    private static String computeWebhookFingerprint(SepayWebhookRequest p) {
        String raw = p.id() + "|" + p.transferType() + "|" + p.transferAmount() + "|"
                + (p.accountNumber() == null ? "" : p.accountNumber().trim()) + "|"
                + (p.referenceCode() == null ? "" : p.referenceCode().trim()) + "|"
                + (p.currency() == null ? "VND" : p.currency().trim().toUpperCase(Locale.ROOT));
        return sha256Hex(raw);
    }

    private static String sha256Hex(String input) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : d) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void insertReconciliation(UUID eventId, UUID bookingId, String exceptionType,
                                      long receivedVnd, Long expectedVnd, String note, Instant now) {
        store.jdbc.update("""
                INSERT INTO casms_core.payment_reconciliation(
                    id, provider_event_id, booking_id, exception_type,
                    received_amount_vnd, expected_amount_vnd, refund_required, status, resolution_note, created_at)
                VALUES (?, ?, ?, ?, ?, ?, true, 'OPEN', ?, ?)
                """, UUID.randomUUID(), eventId, bookingId, exceptionType, receivedVnd, expectedVnd, note, Timestamp.from(now));
    }

    private void audit(UUID bookingId, UUID actorId, String eventType, String fromStatus, String toStatus, String detail) {
        store.jdbc.update("""
                INSERT INTO casms_core.booking_audit_log(
                    id, booking_id, actor_user_id, event_type, from_status, to_status, detail, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), bookingId, actorId, eventType, fromStatus, toStatus, detail, Timestamp.from(clock.now()));
    }

    private String buildSepayQrUrl(long amountVnd, String paymentRef) {
        return "https://qr.sepay.vn/img?acc=" + enc(sepayAccountNumber)
                + "&bank=" + enc(sepayBankName)
                + "&amount=" + amountVnd
                + "&des=" + enc(paymentRef)
                + "&template=compact";
    }

    private static String extractPaymentReference(String code, String content, String description) {
        for (String candidate : List.of(code == null ? "" : code, content == null ? "" : content, description == null ? "" : description)) {
            Matcher m = REF_PATTERN.matcher(candidate.toUpperCase(Locale.ROOT));
            if (m.find()) return m.group();
        }
        return null;
    }

    private static Instant parseSepayDate(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDateTime.parse(raw.trim(), SEPAY_DT).atZone(VN_ZONE).toInstant();
        } catch (Exception ex) {
            return null;
        }
    }

    private static String maskAccount(String acct) {
        if (acct == null || acct.isBlank()) return "";
        String s = acct.trim();
        if (s.length() <= 4) return "****";
        return "*".repeat(s.length() - 4) + s.substring(s.length() - 4);
    }

    private static String enc(String v) { return URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8); }
    private static String trimOrNull(String v) { return (v == null || v.isBlank()) ? null : v.trim(); }
    private static UUID uuid(Map<String, Object> r, String k) { return (UUID) r.get(k); }
    private static String string(Map<String, Object> r, String k) { return r.get(k) == null ? null : r.get(k).toString(); }
    private static int integer(Map<String, Object> r, String k) { return ((Number) r.get(k)).intValue(); }
    private static Instant instant(Map<String, Object> r, String k) {
        Object v = r.get(k);
        return v == null ? null : ((Timestamp) v).toInstant();
    }
    private static long requiredPositiveLong(Object v) {
        if (v == null) throw error(CONFLICT);
        long n = ((Number) v).longValue();
        if (n <= 0) throw error(CONFLICT);
        return n;
    }
}
