package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresBookingPaymentTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final String SEPAY_KEY = "test-sepay-fixture-key";
    private static final String TEST_ACCT = "0000000001";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Flyway flyway;
    @Autowired BookingClock clock;
    @Autowired BookingPaymentService bookingService;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void multiRoomMultiCabinTypeQuoteBookingPaymentEntitlementsAndGoldenFinance() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruise(2000000L, 4200000L, 1900000L, 5, 10);
        var paxA = identity("PASSENGER");

        // 1. Public quote (1 STD 2M + 1 DLX 4.2M, 5 pax, 1 package 1.9M/pax -> 6.2M + 9.5M = 15.7M)
        var quote = expect("POST", "/api/public/cruises/" + fx.cruiseId() + "/quote", null, Map.of(
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(
                        Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengerCount", 2),
                        Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengerCount", 3))), 200);
        assertThat(quote.path("roomTotalVnd").asLong()).isEqualTo(6200000L);
        assertThat(quote.path("packageTotalVnd").asLong()).isEqualTo(9500000L);
        assertThat(quote.path("totalAmountVnd").asLong()).isEqualTo(15700000L);
        assertThat(quote.path("transactionReady").asBoolean()).isTrue();
        // Zero internal data leakage in public quote
        assertThat(quote.toString()).doesNotContain("commission", "supplierPayable", "supplierId", "managementCost");

        // 2. Per-room occupancy validation: 3 pax in STD (max 2) rejected 422
        expect("POST", "/api/bookings", paxA, Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers",
                        List.of(pax("P1"), pax("P2"), pax("P3"))))), 422);

        // 3. Create multi-room booking (works even though T-3 inspection is still PENDING!) + Idempotency-Key
        String idemKey = "idem-" + UUID.randomUUID();
        var bookingReq = Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(
                        Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Nguyen A"), pax("Nguyen B"))),
                        Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("Tran C"), pax("Tran D"), pax("Tran E")))));
        var booking = expectWithHeader("POST", "/api/bookings", paxA, Map.of("Idempotency-Key", idemKey), bookingReq, 201);
        var bookingRetry = expectWithHeader("POST", "/api/bookings", paxA, Map.of("Idempotency-Key", idemKey), bookingReq, 201);
        assertThat(bookingRetry.path("id").asText()).isEqualTo(booking.path("id").asText());
        assertThat(booking.path("bookingStatus").asText()).isEqualTo("PENDING_PAYMENT");
        assertThat(booking.path("paymentStatus").asText()).isEqualTo("UNPAID");
        assertThat(booking.path("roomTotalVnd").asLong()).isEqualTo(6200000L);
        assertThat(booking.path("packageTotalVnd").asLong()).isEqualTo(9500000L);
        assertThat(booking.path("totalAmountVnd").asLong()).isEqualTo(15700000L);
        String bookingId = booking.path("id").asText();
        String payRef = booking.path("paymentReference").asText();

        // 4. SePay exact payment webhook -> CONFIRMED + entitlements (SERVICE_PACKAGE + SHIP_INCLUDED)
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var whPayload = Map.of(
                "id", sepayId, "gateway", "MBBank", "transactionDate", "2027-05-01 12:05:00",
                "accountNumber", TEST_ACCT, "content", "Thanh toan " + payRef,
                "transferType", "in", "transferAmount", 15700000, "referenceCode", "FT-" + sepayId, "currency", "VND");
        var whResp = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY), whPayload, 200);
        assertThat(whResp.path("processingStatus").asText()).isEqualTo("MATCHED_CONFIRMED");

        // Duplicate webhook replay -> DUPLICATE, zero duplicate entitlements
        var whDup = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY), whPayload, 200);
        assertThat(whDup.path("processingStatus").asText()).isEqualTo("DUPLICATE");

        var confirmed = expect("GET", "/api/bookings/" + bookingId, paxA, null, 200);
        assertThat(confirmed.path("bookingStatus").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(confirmed.path("paymentInstruction").isNull()).isTrue();

        // 5 passengers * (1 commercial offering + 1 SHIP_INCLUDED offering) = 10 entitlements exact!
        var entitlements = expect("GET", "/api/bookings/" + bookingId + "/entitlements", paxA, null, 200);
        assertThat(entitlements.size()).isEqualTo(10);
        assertThat(entitlements.toString()).contains("SERVICE_PACKAGE").contains("SHIP_INCLUDED");

        // Cannot cancel a CONFIRMED paid booking directly (409)
        expect("POST", "/api/bookings/" + bookingId + "/cancel", paxA,
                Map.of("revision", confirmed.path("revision").asLong(), "reason", "change mind"), 409);

        // Cannot cancel cruise directly while CONFIRMED paid bookings exist (409 / DB trigger)
        var cruiseDetail = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops1(), null, 200);
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/cancel", fx.ops2(),
                Map.of("revision", cruiseDetail.path("revision").asLong(), "reason", "cancel"), 409);

        // 5. Golden finance summary: company revenue = 6.2M room + 1.9M comm = 8.1M (NO double-subtraction of 7.6M payable!)
        var fin = expect("GET", "/api/internal/cruises/" + fx.cruiseId() + "/finance-summary", fx.ops1(), null, 200);
        assertThat(fin.path("confirmedBookingsCount").asInt()).isEqualTo(1);
        assertThat(fin.path("confirmedPassengersCount").asInt()).isEqualTo(5);
        assertThat(fin.path("grossCustomerReceiptsVnd").asLong()).isEqualTo(15700000L);
        assertThat(fin.path("confirmedRoomRevenueVnd").asLong()).isEqualTo(6200000L);
        assertThat(fin.path("confirmedGrossPackageRevenueVnd").asLong()).isEqualTo(9500000L);
        assertThat(fin.path("confirmedCompanyCommissionVnd").asLong()).isEqualTo(1900000L);
        assertThat(fin.path("confirmedSupplierPayableVnd").asLong()).isEqualTo(7600000L);
        assertThat(fin.path("confirmedCompanyRevenueVnd").asLong()).isEqualTo(8100000L);
        assertThat(fin.path("realizedOperatingRevenueVnd").isNull()).isTrue();
        assertThat(fin.path("actualCostVnd").isNull()).isTrue();
        assertThat(fin.path("actualProfitVnd").isNull()).isTrue();
    }

    @Test
    void wrongCruiseSaleWindowsCancelUnpaidAndHoldExpiry() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx1 = setupOpenCruise(2000000L, 4200000L, 1000000L, 5, 10);
        var fx2 = setupOpenCruise(2500000L, 5000000L, 1000000L, 5, 10);
        var pax = identity("PASSENGER");

        // Wrong cruise cabin -> 422
        expect("POST", "/api/bookings", pax, Map.of(
                "cruiseId", fx1.cruiseId().toString(), "servicePackageId", fx1.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx2.stdCabin1().toString(), "passengers", List.of(pax("P1"))))), 422);

        // Wrong cruise package -> 422
        expect("POST", "/api/bookings", pax, Map.of(
                "cruiseId", fx1.cruiseId().toString(), "servicePackageId", fx2.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx1.stdCabin1().toString(), "passengers", List.of(pax("P1"))))), 422);

        // Create & cancel unpaid booking -> releases cabin immediately
        var b1 = expect("POST", "/api/bookings", pax, Map.of(
                "cruiseId", fx1.cruiseId().toString(), "servicePackageId", fx1.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx1.stdCabin1().toString(), "passengers", List.of(pax("P1"))))), 201);
        var cancelled = expect("POST", "/api/bookings/" + b1.path("id").asText() + "/cancel", pax,
                Map.of("revision", b1.path("revision").asLong(), "reason", "unpaid cancel"), 200);
        assertThat(cancelled.path("bookingStatus").asText()).isEqualTo("CANCELLED");

        // Re-book same cabin after cancel -> 201!
        var b2 = expect("POST", "/api/bookings", pax, Map.of(
                "cruiseId", fx1.cruiseId().toString(), "servicePackageId", fx1.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx1.stdCabin1().toString(), "passengers", List.of(pax("P2"))))), 201);

        // Advance clock past hold_expires_at (+20 min) & run idempotent expiry job
        clock.setFixed(Instant.parse("2027-05-01T05:20:00Z"));
        var exp1 = expect("POST", "/api/internal/bookings/expire-holds", fx1.ops1(), null, 200);
        assertThat(exp1.path("expiredCount").asInt()).isGreaterThanOrEqualTo(1);
        var exp2 = expect("POST", "/api/internal/bookings/expire-holds", fx1.ops1(), null, 200);
        assertThat(exp2.path("expiredCount").asInt()).isZero();
        assertThat(expect("GET", "/api/bookings/" + b2.path("id").asText(), pax, null, 200).path("bookingStatus").asText())
                .isEqualTo("EXPIRED");

        // Advance clock past sale_close_at -> booking rejected 409!
        clock.setFixed(Instant.parse("2027-06-20T00:00:00Z"));
        expect("POST", "/api/bookings", pax, Map.of(
                "cruiseId", fx1.cruiseId().toString(), "servicePackageId", fx1.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx1.stdCabin1().toString(), "passengers", List.of(pax("P3"))))), 409);
    }

    @Test
    void concurrencyCabinContentionSharedOfferingCapacityAndSqlUniqueGuard() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        // Offering capacity = 3 pax total across cruise!
        var fx = setupOpenCruise(2000000L, 4000000L, 500000L, 5, 3);
        var p1 = identity("PASSENGER");
        var p2 = identity("PASSENGER");

        // 1. Two concurrent bookings fighting for the SAME physical cabin -> 1 wins (201), 1 fails (409)
        var req1 = Map.of("cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("A1"), pax("A2")))));
        var f1 = CompletableFuture.supplyAsync(() -> postStatus("/api/bookings", p1, req1));
        var f2 = CompletableFuture.supplyAsync(() -> postStatus("/api/bookings", p2, req1));
        assertThat(List.of(f1.join(), f2.join())).containsExactlyInAnyOrder(201, 409);

        // 2. Shared offering capacity (limit = 3, already used 2 -> requesting 2 more on DIFFERENT cabin rejected 409!)
        expect("POST", "/api/bookings", p2, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("B1"), pax("B2"))))), 409);

        // Requesting 1 pax (2 + 1 = 3 <= 3) -> succeeds 201!
        var b3 = expect("POST", "/api/bookings", p2, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("B1"))))), 201);

        // 3. Direct SQL bypass inserting a duplicate HELD booking_room for stdCabin1 fails partial unique index!
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.booking_room(
                booking_id, cruise_id, cruise_cabin_id, cabin_type_id,
                cabin_code_snapshot, cabin_type_name_snapshot,
                min_occupancy_snapshot, max_occupancy_snapshot, room_price_snapshot_vnd, allocation_status)
            values (?, ?, ?, ?, 'X', 'X', 1, 2, 2000000, 'HELD')
            """, UUID.fromString(b3.path("id").asText()), fx.cruiseId(), fx.stdCabin1(), fx.stdTypeId()))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void paymentExceptionsAuthGuardsIdorAndSupplierIsolation() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruise(2000000L, 4000000L, 500000L, 5, 10);
        var paxA = identity("PASSENGER");
        var paxB = identity("PASSENGER");

        // 1. Invalid webhook API key AND passenger JWT rejected 401
        var badWh = Map.of("id", 1001L, "transferType", "in", "transferAmount", 2500000, "currency", "VND");
        expectWithHeader("POST", "/api/payments/sepay/webhook", null, Map.of("Authorization", "Apikey wrong-key"), badWh, 401);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null, Map.of("Authorization", "Bearer " + paxA.jwt()), badWh, 401);

        // 2. Unmatched payment saved with matched_booking_id = NULL + reconciliation UNMATCHED
        long unmId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var unm = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", unmId, "accountNumber", TEST_ACCT, "content", "UNKNOWN REF",
                        "transferType", "in", "transferAmount", 999000, "referenceCode", "FT-U-" + unmId, "currency", "VND"), 200);
        assertThat(unm.path("processingStatus").asText()).isEqualTo("UNMATCHED");

        // 3. Create booking for paxA (2,000,000 room + 500,000 pkg = 2,500,000) -> IDOR check for paxB!
        var bA = expect("POST", "/api/bookings", paxA, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Secret Guest"))))), 201);
        String bAId = bA.path("id").asText();
        String refA = bA.path("paymentReference").asText();
        expect("GET", "/api/bookings/" + bAId, paxB, null, 403);
        expect("POST", "/api/bookings/" + bAId + "/cancel", paxB, Map.of("revision", 0, "reason", "idor"), 403);
        expect("GET", "/api/bookings/" + bAId + "/entitlements", paxB, null, 403);

        // 4. Underpaid (2,400,000 vs 2,500,000) -> AMOUNT_MISMATCH (NOT deposit!), reconciliation created
        long underId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var under = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", underId, "accountNumber", TEST_ACCT, "content", refA,
                        "transferType", "in", "transferAmount", 2400000, "referenceCode", "FT-L-" + underId, "currency", "VND"), 200);
        assertThat(under.path("processingStatus").asText()).isEqualTo("AMOUNT_MISMATCH");

        // 5. Exact payment confirms bA -> Supplier A sees demand (NO passenger PII!), Supplier B sees empty!
        long exactId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", exactId, "accountNumber", TEST_ACCT, "content", refA,
                        "transferType", "in", "transferAmount", 2500000, "referenceCode", "FT-E-" + exactId, "currency", "VND"), 200);

        var supADemand = expect("GET", "/api/supplier/me/cruises/" + fx.cruiseId() + "/service-demand", fx.supplierA(), null, 200);
        assertThat(supADemand.path("offerings").size()).isEqualTo(1);
        assertThat(supADemand.path("offerings").get(0).path("confirmedPassengers").asInt()).isEqualTo(1);
        assertThat(supADemand.toString()).doesNotContain("Secret Guest");

        var supBDemand = expect("GET", "/api/supplier/me/cruises/" + fx.cruiseId() + "/service-demand", fx.supplierB(), null, 200);
        assertThat(supBDemand.path("offerings").size()).isZero();

        // 6. Late payment after expiry -> EXPIRED_OR_CANCELLED + REFUND_REQUIRED
        var bLate = expect("POST", "/api/bookings", paxB, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("Late Pax"))))), 201);
        clock.setFixed(Instant.parse("2027-05-01T05:30:00Z"));
        long lateId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var lateWh = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", lateId, "accountNumber", TEST_ACCT, "content", bLate.path("paymentReference").asText(),
                        "transferType", "in", "transferAmount", 4500000, "referenceCode", "FT-LT-" + lateId, "currency", "VND"), 200);
        assertThat(lateWh.path("processingStatus").asText()).isEqualTo("EXPIRED_OR_CANCELLED");

        var recons = expect("GET", "/api/internal/payment-reconciliations", fx.ops1(), null, 200);
        assertThat(recons.toString()).contains("UNMATCHED").contains("UNDERPAID").contains("LATE_AFTER_EXPIRY");
    }

    @Test
    void h05HardeningIdempotencyTamperBoundaryImmutabilityScopeAndReconciliation() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruise(2000000L, 4000000L, 500000L, 5, 10);
        var pax = identity("PASSENGER");
        var otherAsm = identity("ACTIVITY_SERVICE_MANAGER");

        // 1. H05-04: Booking Idempotency-Key with different payload -> 409 Conflict!
        String idemKey = "h05-idem-" + UUID.randomUUID();
        var req1 = Map.of("cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("P1")))));
        var req2 = Map.of("cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("P1")))));
        var b1 = expectWithHeader("POST", "/api/bookings", pax, Map.of("Idempotency-Key", idemKey), req1, 201);
        expectWithHeader("POST", "/api/bookings", pax, Map.of("Idempotency-Key", idemKey), req2, 409);

        // 2. H05-02: Missing receiving account or missing referenceCode cannot confirm booking!
        String ref1 = b1.path("paymentReference").asText();
        long noAcctId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var noAcct = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", noAcctId, "content", ref1, "transferType", "in",
                        "transferAmount", 2500000, "referenceCode", "FT-NA-" + noAcctId, "currency", "VND"), 200);
        assertThat(noAcct.path("processingStatus").asText()).isEqualTo("UNMATCHED");

        // 3. H05-04: Concurrent duplicate webhook + tampered payload with same provider_event_id -> 409!
        long dupWhId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var validWh = Map.of("id", dupWhId, "accountNumber", TEST_ACCT, "content", ref1,
                "transferType", "in", "transferAmount", 2500000, "referenceCode", "FT-D-" + dupWhId, "currency", "VND");
        var w1 = CompletableFuture.supplyAsync(() -> postWebhookStatus(validWh));
        var w2 = CompletableFuture.supplyAsync(() -> postWebhookStatus(validWh));
        assertThat(List.of(w1.join(), w2.join())).containsOnly(200);

        var tamperedWh = Map.of("id", dupWhId, "accountNumber", TEST_ACCT, "content", ref1,
                "transferType", "in", "transferAmount", 9999999, "referenceCode", "FT-D-" + dupWhId, "currency", "VND");
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY), tamperedWh, 409);

        // 4. H05-03 & H05-05: Exact boundary [created_at, hold_expires_at) + automatic scheduler without JWT!
        var b2 = expect("POST", "/api/bookings", pax, Map.of("cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("P2"))))), 201);
        Instant exactExpiry = Instant.parse(b2.path("holdExpiresAt").asText());
        clock.setFixed(exactExpiry); // Exactly at hold_expires_at -> EXPIRED!
        long bndId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var bndResp = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", bndId, "accountNumber", TEST_ACCT, "content", b2.path("paymentReference").asText(),
                        "transferType", "in", "transferAmount", 4500000, "referenceCode", "FT-B-" + bndId, "currency", "VND"), 200);
        assertThat(bndResp.path("processingStatus").asText()).isEqualTo("EXPIRED_OR_CANCELLED");
        // Verify automatic scheduler runs cleanly without human JWT
        bookingService.scheduledExpireHolds();

        // 5. H05-06: Direct SQL immutability guards on snapshots & payment evidence!
        UUID b1Uuid = UUID.fromString(b1.path("id").asText());
        assertThatThrownBy(() -> jdbc.update("update casms_core.booking_package_snapshot set unit_price_snapshot_vnd = 1 where booking_id = ?", b1Uuid))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.booking_offering_snapshot set commission_unit_vnd = 1 where booking_id = ?", b1Uuid))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.verified_bank_transaction set amount_vnd = 1 where booking_id = ?", b1Uuid))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from casms_core.booking_audit_log where booking_id = ?", b1Uuid))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update casms_core.booking_room set room_price_snapshot_vnd = 1 where booking_id = ?", b1Uuid))
                .isInstanceOf(DataAccessException.class);

        // 6. H05-07 & H05-08: Unassigned ASM denied 403; global unmatched transfer NOT counted in cruise finance!
        expect("GET", "/api/internal/cruises/" + fx.cruiseId() + "/bookings", otherAsm, null, 403);
        expect("GET", "/api/internal/cruises/" + fx.cruiseId() + "/finance-summary", otherAsm, null, 403);

        long globalUnmId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", globalUnmId, "accountNumber", TEST_ACCT, "content", "TOTALLY RANDOM",
                        "transferType", "in", "transferAmount", 7777000, "referenceCode", "FT-G-" + globalUnmId, "currency", "VND"), 200);
        var fin = expect("GET", "/api/internal/cruises/" + fx.cruiseId() + "/finance-summary", fx.ops1(), null, 200);
        // Must NOT include the 7,777,000 global unmatched transfer!
        assertThat(fin.path("unmatchedOrRefundReceiptsVnd").asLong()).isLessThan(7777000L);
    }

    private int postWebhookStatus(Object body) {
        try {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/payments/sepay/webhook"))
                    .timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Apikey " + SEPAY_KEY)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            return client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // --- Test Fixture Setup ---

    private record CruiseFixture(UUID cruiseId, UUID packageId, UUID stdTypeId, UUID stdCabin1, UUID dlxCabin1,
                                 Actor ops1, Actor ops2, Actor supplierA, Actor supplierB) {}

    private CruiseFixture setupOpenCruise(long stdPrice, long dlxPrice, long offPrice, int cruiseMax, int offeringCap) throws Exception {
        var admin = identity("ADMIN", null);
        var finance = identity("FINANCE_OFFICER", null);
        var ops1 = ops(FLEET);
        var ops2 = ops(FLEET);
        var cm = identity("CRUISE_MANAGER");
        var sm = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M5"), "name", "BE05 Vessel", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String sCode = code("S5");
        String shipId = expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship BE05", "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "BE05"), 201).path("id").asText();

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", 1, "maxOccupancy", 2), 201).path("id").asText());
        UUID dlxType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("DLX"), "name", "Deluxe", "minOccupancy", 1, "maxOccupancy", 3), 201).path("id").asText());

        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C101"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", dlxType.toString(), "deckCode", "D1", "code", "D201"), 201);

        Instant dep = Instant.parse("2027-07-10T02:00:00Z");
        Instant ret = Instant.parse("2027-07-11T04:00:00Z");
        Instant open = Instant.parse("2027-01-01T00:00:00Z");
        Instant close = Instant.parse("2027-06-15T00:00:00Z");

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR5")), Map.entry("title", "BE05 Voyage"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", cruiseMax)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P5"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", stdPrice), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", dlxType.toString(), "roomPriceVnd", dlxPrice), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE05 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC5"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "c.pdf", "terms", "t"), 201);
        String ccPath = "/api/suppliers/" + crewSup + "/contracts/" + cc.path("id").asText();
        var sub = expect("POST", ccPath + "/submit", asm, Map.of("revision", cc.path("revision").asLong()), 200);
        expect("POST", ccPath + "/approve", finance, Map.of("revision", sub.path("revision").asLong()), 200);
        var t1 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T1"), "name", "Crew",
                "teamType", "SHIP_CREW", "headcount", 10, "pricePerDayVnd", 1000000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t1.path("id").asText() + "/approve", asm, Map.of("revision", t1.path("revision").asLong()), 200);
        var t2 = expect("POST", "/api/suppliers/" + crewSup + "/teams", asm, Map.of(
                "contractId", cc.path("id").asText(), "code", code("T2"), "name", "HK",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 6, "pricePerDayVnd", 600000), 201);
        expect("POST", "/api/suppliers/" + crewSup + "/teams/" + t2.path("id").asText() + "/approve", asm, Map.of("revision", t2.path("revision").asLong()), 200);

        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        UUID svcSupA = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE05 Svc A','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", svcSupA);
        Actor supplierA = identity("SUPPLIER", svcSupA);

        UUID svcSupB = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('BE05 Svc B','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", svcSupB);
        Actor supplierB = identity("SUPPLIER", svcSupB);

        var sc = expect("POST", "/api/suppliers/" + svcSupA + "/contracts", asm, Map.of(
                "code", code("SC5"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSupA + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);
        var off = expect("POST", "/api/supplier/me/offerings", supplierA, Map.of(
                "code", code("OF5"), "name", "Fine Dining", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", offeringCap, "durationMinutes", 90, "requiresReservation", true), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate", supplierA, Map.of("revision", off.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supplierA, Map.of(
                "offeringId", offAct.path("id").asText(), "priceVnd", offPrice,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance, Map.of("revision", rate.path("revision").asLong()), 200);

        var co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offAct.path("id").asText(), "rateId", rate.path("id").asText()), 201);

        // SHIP_INCLUDED free activity
        UUID freeOffId = UUID.randomUUID();
        jdbc.update("""
            insert into casms_core.offering(
                id, supplier_id, source_type, kind, code, name, location_type, capacity, requires_reservation,
                status, created_by, updated_by)
            values (?, null, 'SHIP_INCLUDED', 'ACTIVITY', ?, 'Morning Yoga', 'ONBOARD', 30, false, 'DRAFT', ?, ?)
            """, freeOffId, code("FR5"), asm.id(), asm.id());
        jdbc.update("update casms_core.offering set status = 'ACTIVE', updated_by = ? where id = ?", asm.id(), freeOffId);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of("offeringId", freeOffId.toString()), 201);

        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "STD-PKG", "name", "Standard Package", "cruiseOfferingIds", List.of(co.path("id").asText())), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2,
                Map.of("revision", submitted.path("revision").asLong(), "reason", "approved"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2,
                Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        var cabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", ops1, null, 200);
        UUID stdCab = null;
        UUID dlxCab = null;
        for (JsonNode c : cabins) {
            if ("C101".equals(c.path("cabinCode").asText())) stdCab = UUID.fromString(c.path("id").asText());
            if ("D201".equals(c.path("cabinCode").asText())) dlxCab = UUID.fromString(c.path("id").asText());
        }
        return new CruiseFixture(cruiseId, UUID.fromString(pkg.path("id").asText()), stdType, stdCab, dlxCab,
                ops1, ops2, supplierA, supplierB);
    }

    @Test
    void p04ContactIntentAndHoldDeadline() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruise(2000000L, 4000000L, 500000L, 5, 10);
        var booker = identity("PASSENGER");
        var outsider = identity("PASSENGER");
        var person = new java.util.LinkedHashMap<String, Object>(pax("P04 Passenger"));
        person.put("identityDocumentType", "PASSPORT");
        person.put("identityDocumentNumber", "P04-TEST-001");
        person.put("contactPhone", "0912345678");
        var request = new java.util.LinkedHashMap<String, Object>();
        request.put("cruiseId", fx.cruiseId().toString());
        request.put("servicePackageId", fx.packageId().toString());
        request.put("bookerContactEmail", "checkout@example.invalid");
        request.put("rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(),
                "passengers", List.of(person))));
        var header = Map.of("Idempotency-Key", "p04-" + UUID.randomUUID());
        Object originalDob = person.put("dateOfBirth", "2099-01-01");
        var invalid = expectWithHeader("POST", "/api/bookings", booker, header, request, 400);
        assertThat(invalid.path("code").asText()).isEqualTo("PASSENGER_INVALID");
        assertThat(invalid.path("field").asText()).isEqualTo("rooms[0].passengers[0].dateOfBirth");
        person.put("dateOfBirth", originalDob);
        var booking = expectWithHeader("POST", "/api/bookings", booker, header, request, 201);
        String id = booking.path("id").asText();
        UUID bid = UUID.fromString(id);
        assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 201)
                .path("id").asText()).isEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.payment_instruction WHERE booking_id = ?", Long.class, bid)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.booking_room WHERE booking_id = ?", Long.class, bid)).isEqualTo(1L);

        request.put("bookerContactEmail", "different@example.invalid");
        assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 409)
                .path("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        request.put("bookerContactEmail", "checkout@example.invalid");

        for (String key : List.of("contactPhone", "identityDocumentType", "identityDocumentNumber")) {
            Object previous = person.get(key);
            person.put(key, "contactPhone".equals(key) ? "0987654321" : "DIFFERENT");
            assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 409)
                    .path("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
            person.put(key, previous);
        }
        // Same normalized phone/email must remain an exact replay.
        person.put("contactPhone", "+84912345678");
        request.put("bookerContactEmail", " CHECKOUT@example.invalid ");
        assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 201)
                .path("id").asText()).isEqualTo(id);

        // A null legacy fingerprint has to compare the persisted intent, not blindly replay.
        // Only test data in this integration database is modified.
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddl.update("UPDATE casms_core.booking SET request_fingerprint = NULL WHERE id = ?", bid);
        assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 201)
                .path("id").asText()).isEqualTo(id);
        person.put("identityDocumentNumber", "P04-CHANGED");
        assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 409)
                .path("code").asText()).isEqualTo("IDEMPOTENCY_CONFLICT");
        person.put("identityDocumentNumber", "P04-TEST-001");

        // A competing multi-room request must not reserve the other available cabin.
        var competing = Map.of("cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(), "rooms", List.of(
                Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(pax("Other A"))),
                Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Other B")))));
        assertThat(expect("POST", "/api/bookings", outsider, competing, 409)
                .path("code").asText()).isEqualTo("CABIN_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.booking_room WHERE cruise_cabin_id = ? AND allocation_status = 'HELD'", Long.class, fx.dlxCabin1())).isZero();

        Instant deadline = Instant.parse(booking.path("holdExpiresAt").asText());
        clock.setFixed(deadline.minusSeconds(1));
        var before = expect("GET", "/api/bookings/" + id, booker, null, 200);
        assertThat(before.path("allowedActions").toString()).contains("PAY");
        assertThat(before.path("paymentInstruction").isObject()).isTrue();

        clock.setFixed(deadline);
        var at = expect("GET", "/api/bookings/" + id, booker, null, 200);
        assertThat(at.path("bookingStatus").asText()).isEqualTo("EXPIRED");
        assertThat(at.path("allowedActions").isEmpty()).isTrue();
        assertThat(at.path("paymentInstruction").isNull()).isTrue();
        assertThat(expect("POST", "/api/bookings/" + id + "/cancel", booker,
                Map.of("revision", at.path("revision").asLong()), 409).path("code").asText()).isEqualTo("HOLD_EXPIRED");
        assertThat(expect("GET", "/api/bookings/me?bookingStatus=EXPIRED", booker, null, 200).size()).isEqualTo(1);
        clock.setFixed(deadline.plusSeconds(1));
        assertThat(expect("GET", "/api/bookings/" + id, booker, null, 200)
                .path("paymentInstruction").isNull()).isTrue();
        assertThat(expectWithHeader("POST", "/api/bookings", booker, header, request, 201)
                .path("id").asText()).isEqualTo(id);
        bookingService.scheduledExpireHolds();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.booking_room WHERE booking_id = ? AND allocation_status = 'RELEASED'", Long.class, bid)).isEqualTo(1L);
    }

    @Test
    void webhookLockAcrossDeadlineCancelVsExpiryAndQrAccessMatrix() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruise(2000000L, 4000000L, 500000L, 5, 10);
        var booker = identity("PASSENGER");
        var outsider = identity("PASSENGER");
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());

        // 1. Webhook awaiting booking row lock across holdExpiresAt deadline must sample time AFTER lock
        var bLock = expect("POST", "/api/bookings", booker, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Lock Guest"))))), 201);
        UUID lockBid = UUID.fromString(bLock.path("id").asText());
        String lockRef = bLock.path("paymentReference").asText();
        long lockAmt = bLock.path("totalAmountVnd").asLong();
        Instant lockDeadline = Instant.parse(bLock.path("holdExpiresAt").asText());

        var lockAcquired = new java.util.concurrent.CountDownLatch(1);
        var releaseLock = new java.util.concurrent.CountDownLatch(1);
        var holderPid = new java.util.concurrent.atomic.AtomicInteger();
        var holderFuture = CompletableFuture.runAsync(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            holderPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            jdbc.queryForObject("SELECT id FROM casms_core.booking WHERE id = ? FOR UPDATE", UUID.class, lockBid);
            lockAcquired.countDown();
            try {
                releaseLock.await(15, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        JsonNode whResp;
        try {
            assertThat(lockAcquired.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

            long whId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
            var webhookFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                            Map.of("Authorization", "Apikey " + SEPAY_KEY),
                            Map.of("id", whId, "accountNumber", TEST_ACCT, "content", lockRef,
                                    "transferType", "in", "transferAmount", lockAmt,
                                    "referenceCode", "FT-LOCK-" + whId, "currency", "VND"), 200);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            // Deterministically wait until PostgreSQL's lock graph reports the webhook session blocked by holderPid
            boolean waitingOnRowLock = false;
            long waitEndNanos = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (System.nanoTime() < waitEndNanos) {
                Integer blocked = jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE pid <> ? AND ? = ANY(pg_blocking_pids(pid))",
                        Integer.class, holderPid.get(), holderPid.get());
                if (blocked != null && blocked > 0) {
                    waitingOnRowLock = true;
                    break;
                }
                Thread.sleep(25);
            }
            assertThat(waitingOnRowLock)
                    .as("Webhook transaction must be blocked on booking FOR UPDATE row lock before clock advances")
                    .isTrue();

            clock.setFixed(lockDeadline);
            releaseLock.countDown();
            holderFuture.get(15, java.util.concurrent.TimeUnit.SECONDS);
            whResp = webhookFuture.get(15, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            releaseLock.countDown();
            if (!holderFuture.isDone()) {
                holderFuture.get(15, java.util.concurrent.TimeUnit.SECONDS);
            }
        }
        assertThat(whResp.path("success").asBoolean()).isTrue();
        assertThat(whResp.path("accepted").asBoolean()).isTrue();
        assertThat(whResp.path("processingStatus").asText()).isEqualTo("EXPIRED_OR_CANCELLED");
        var afterLock = expect("GET", "/api/bookings/" + lockBid, booker, null, 200);
        assertThat(afterLock.path("bookingStatus").asText()).isEqualTo("EXPIRED");
        assertThat(afterLock.path("paymentInstruction").isNull()).isTrue();
        bookingService.scheduledExpireHolds();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.booking_room WHERE booking_id = ? AND allocation_status = 'RELEASED'",
                Long.class, lockBid)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.passenger_entitlement WHERE booking_id = ?",
                Long.class, lockBid)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM casms_core.payment_instruction WHERE booking_id = ?",
                String.class, lockBid)).isEqualTo("EXPIRED");

        // 2. Cancel BEFORE deadline succeeds (200 CANCELLED), clearing paymentInstruction, allowedActions & releasing cabin
        clock.setFixed(Instant.parse("2027-05-01T06:00:00Z"));
        var bCancel = expect("POST", "/api/bookings", booker, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(pax("Cancel Guest"))))), 201);
        String cancelBid = bCancel.path("id").asText();
        Instant cancelDeadline = Instant.parse(bCancel.path("holdExpiresAt").asText());
        clock.setFixed(cancelDeadline.minusSeconds(1));
        var cancelled = expect("POST", "/api/bookings/" + cancelBid + "/cancel", booker,
                Map.of("revision", bCancel.path("revision").asLong(), "reason", "User changed mind"), 200);
        assertThat(cancelled.path("bookingStatus").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.path("paymentInstruction").isNull()).isTrue();
        assertThat(cancelled.path("allowedActions").isEmpty()).isTrue();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.booking_room WHERE booking_id = ? AND allocation_status = 'RELEASED'",
                Long.class, UUID.fromString(cancelBid))).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.passenger_entitlement WHERE booking_id = ?",
                Long.class, UUID.fromString(cancelBid))).isZero();

        // 3. QR access matrix: booker / linked passenger / managed companion / outsider / COMPLETED cruise
        clock.setFixed(Instant.parse("2027-05-01T07:00:00Z"));
        String rand4 = String.format("%04d", Math.abs(UUID.randomUUID().hashCode() % 10000));
        String linkedPhone = "091200" + rand4;
        var regLinked = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", linkedPhone, "password", PASSWORD, "fullName", "Linked Adult",
                "dateOfBirth", "1992-03-10", "nationality", "VN"), 201);
        UUID linkedUserId = UUID.fromString(regLinked.path("userId").asText());
        String linkedJwt = expect("POST", "/api/auth/login", null, Map.of("username", linkedPhone, "password", PASSWORD), 200)
                .path("accessToken").asText();
        Actor linkedActor = new Actor(linkedUserId, linkedJwt);
        var bQr = expect("POST", "/api/bookings", booker, Map.of(
                "cruiseId", fx.cruiseId().toString(), "servicePackageId", fx.packageId().toString(),
                "rooms", List.of(Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(
                        Map.of("fullName", "Linked Adult", "dateOfBirth", "1992-03-10", "nationality", "VN", "contactPhone", linkedPhone),
                        Map.of("fullName", "Managed Child", "dateOfBirth", "2020-06-15", "nationality", "VN"))))), 201);
        UUID qrBid = UUID.fromString(bQr.path("id").asText());
        String qrRef = bQr.path("paymentReference").asText();
        long qrAmt = bQr.path("totalAmountVnd").asLong();
        long payWhId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var paidWh = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY),
                Map.of("id", payWhId, "accountNumber", TEST_ACCT, "content", qrRef,
                        "transferType", "in", "transferAmount", qrAmt,
                        "referenceCode", "FT-QR-" + payWhId, "currency", "VND"), 200);
        assertThat(paidWh.path("processingStatus").asText()).isEqualTo("MATCHED_CONFIRMED");

        UUID adultPaxId = jdbc.queryForObject(
                "SELECT id FROM casms_core.booking_passenger WHERE booking_id = ? AND full_name = 'Linked Adult'", UUID.class, qrBid);
        UUID childPaxId = jdbc.queryForObject(
                "SELECT id FROM casms_core.booking_passenger WHERE booking_id = ? AND full_name = 'Managed Child'", UUID.class, qrBid);
        // Returning passenger booked by another user starts as PENDING_VERIFICATION (cannot issue QR until claim is ACTIVE)
        assertThat(jdbc.queryForObject(
                "SELECT link_status FROM casms_core.booking_passenger_account_link WHERE booking_passenger_id = ? AND linked_user_id = ?",
                String.class, adultPaxId, linkedActor.id())).isEqualTo("PENDING_VERIFICATION");
        expect("POST", "/api/bookings/" + qrBid + "/passengers/" + adultPaxId + "/qr", linkedActor, null, 403);
        // SQL regression fixture ONLY (distinct from real SMS/OTP claim E2E, which requires an active OTP provider):
        // promote link_status to ACTIVE to verify linked-passenger QR access authorization matrix.
        ddl.update("UPDATE casms_core.booking_passenger_account_link SET link_status = 'ACTIVE' WHERE booking_passenger_id = ? AND linked_user_id = ?",
                adultPaxId, linkedActor.id());

        // Booker can issue QR for both linked adult and managed companion
        assertThat(expect("POST", "/api/bookings/" + qrBid + "/passengers/" + adultPaxId + "/qr", booker, null, 201)
                .path("qrToken").asText()).isNotBlank();
        assertThat(expect("POST", "/api/bookings/" + qrBid + "/passengers/" + childPaxId + "/qr", booker, null, 201)
                .path("qrToken").asText()).isNotBlank();

        // Linked passenger can issue QR for OWN row, but NOT for managed child row (403)
        assertThat(expect("POST", "/api/bookings/" + qrBid + "/passengers/" + adultPaxId + "/qr", linkedActor, null, 201)
                .path("qrToken").asText()).isNotBlank();
        expect("POST", "/api/bookings/" + qrBid + "/passengers/" + childPaxId + "/qr", linkedActor, null, 403);

        // Outsider is blocked (403) on both rows
        expect("POST", "/api/bookings/" + qrBid + "/passengers/" + adultPaxId + "/qr", outsider, null, 403);
        expect("POST", "/api/bookings/" + qrBid + "/passengers/" + childPaxId + "/qr", outsider, null, 403);

        // Cancelled booking cannot issue QR (409 QR_UNAVAILABLE)
        UUID cancelPaxId = jdbc.queryForObject(
                "SELECT id FROM casms_core.booking_passenger WHERE booking_id = ?", UUID.class, UUID.fromString(cancelBid));
        assertThat(expect("POST", "/api/bookings/" + cancelBid + "/passengers/" + cancelPaxId + "/qr", booker, null, 409)
                .path("code").asText()).isEqualTo("QR_UNAVAILABLE");

        // Completed cruise blocks new QR issuance (409 QR_UNAVAILABLE)
        ddl.update("UPDATE casms_core.cruise SET status = 'COMPLETED' WHERE id = ?", fx.cruiseId());
        assertThat(expect("POST", "/api/bookings/" + qrBid + "/passengers/" + adultPaxId + "/qr", booker, null, 409)
                .path("code").asText()).isEqualTo("QR_UNAVAILABLE");
        var completedDetail = expect("GET", "/api/bookings/" + qrBid, booker, null, 200);
        assertThat(completedDetail.path("allowedActions").toString()).doesNotContain("ISSUE_QR");
    }

    private static Map<String, Object> pax(String name) {
        return Map.of("fullName", name, "dateOfBirth", "1995-05-15", "nationality", "VN");
    }

    private record Actor(UUID id, String jwt) {}

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER", null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String grant : grants) {
            ddl.update("insert into casms_core.fleet_capability(user_id, capability) values (?, ?)", actor.id(), grant);
        }
        return actor;
    }

    private Actor identity(String role) throws Exception { return identity(role, null); }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "be05-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("insert into casms_core.app_user(id,username,role,status,password_hash) values (?,?,?,'ACTIVE',?)",
                    id, username, role, passwords.encode(PASSWORD));
            if (supplierId != null) {
                jdbc.update("insert into casms_core.supplier_account(user_id,supplier_id) values (?,?)", id, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private int postStatus(String path, Actor actor, Object body) {
        try {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Bearer " + actor.jwt())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            return client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        return expectWithHeader(method, path, actor, Map.of(), body, expected);
    }

    private JsonNode expectWithHeader(String method, String path, Actor actor, Map<String, String> headers,
                                      Object body, int expected) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
        if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
        headers.forEach(b::header);
        if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
        if (body != null) {
            b.header("Content-Type", "application/json");
            b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        var resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("%s %s expected %d got %d: %s", method, path, expected, resp.statusCode(), resp.body()).isEqualTo(expected);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "ROOM", "deckCode", "D1", "name", "ROOM",
                        "areaType", "ACTIVITY_SPACE", "capacity", 35, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
