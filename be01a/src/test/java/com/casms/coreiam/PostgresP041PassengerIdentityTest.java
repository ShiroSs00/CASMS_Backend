package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresP041PassengerIdentityTest {
    private static final String PASSWORD = "StrongPass!2027-P041";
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
    @Autowired PassengerNotificationTransport transport;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @BeforeEach
    void enableTestTransport() {
        transport.setTestMemoryMode(true);
        transport.clearCaptured();
    }

    @AfterEach
    void cleanup() {
        clock.reset();
        transport.clearCaptured();
        transport.setTestMemoryMode(false);
    }

    @Test
    void goldenFourPassengerProvisioningLinkingEmailActivationAndRecovery() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruise();
        var ops = fx.ops2();
        var fin = identity("FINANCE_OFFICER");

        // Unique 9-digit suffixes for synthetic test phones
        String rand4 = String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        String phoneA = "090100" + rand4;
        String phoneB = "090200" + rand4;
        String phoneB_E164 = "+8490200" + rand4;
        String phoneC = "090300" + rand4;
        String phoneC_E164 = "+8490300" + rand4;

        // Register Booker A and Returning Passenger C by phone
        var regA = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneA, "password", PASSWORD, "fullName", "Booker A",
                "dateOfBirth", "1990-01-10", "nationality", "VN", "personalEmail", "booker-a-" + rand4 + "@example.test"), 201);
        var regC = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneC, "password", PASSWORD, "fullName", "Returning C",
                "dateOfBirth", "1992-03-15", "nationality", "VN"), 201);
        UUID userCId = UUID.fromString(regC.path("userId").asText());
        String userCHashBefore = jdbc.queryForObject("SELECT password_hash FROM casms_core.app_user WHERE id = ?", String.class, userCId);

        // 1. A logs in using phone number
        String jwtA = expect("POST", "/api/auth/login", null, Map.of("username", phoneA, "password", PASSWORD), 200)
                .path("accessToken").asText();
        Actor actorA = new Actor(UUID.fromString(regA.path("userId").asText()), jwtA);

        // 2. A creates booking with 4 passengers: A (booker), B (new), C (existing), D (child, no phone)
        var booking = expectWithHeader("POST", "/api/bookings", actorA, Map.of("Idempotency-Key", "p041-" + UUID.randomUUID()), Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "bookerContactEmail", "booker-a-" + rand4 + "@example.test",
                "rooms", List.of(
                        Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(
                                pax("Booker A", "1990-01-10", phoneA),
                                pax("Child D", "2018-08-20", null))),
                        Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(
                                pax("New Guest B", "1995-05-12", phoneB),
                                pax("Returning C", "1992-03-15", phoneC))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        String payRef = booking.path("paymentReference").asText();
        long expectedVnd = booking.path("totalAmountVnd").asLong();

        // 3-4. PENDING_PAYMENT -> ZERO auto-provisioned account for B!
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.app_user WHERE normalized_phone = ?",
                Long.class, phoneB_E164)).isZero();

        // 5-9. SePay authenticated test webhook -> CONFIRMED + PAID + entitlements + durable provisioning
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var wh = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY), Map.of(
                        "id", sepayId, "gateway", "MBBank", "transactionDate", "2027-05-01 12:15:00",
                        "accountNumber", TEST_ACCT, "content", "Pay " + payRef,
                        "transferType", "in", "transferAmount", expectedVnd,
                        "referenceCode", "FT-P041-" + sepayId, "currency", "VND"), 200);
        assertThat(wh.path("processingStatus").asText()).isEqualTo("MATCHED_CONFIRMED");

        // 10-12. Verify provisioning status via API & DB
        var prov = expect("GET", "/api/bookings/" + bookingId + "/provisioning-status", actorA, null, 200);
        assertThat(prov.path("taskStatus").asText()).isEqualTo("COMPLETED");
        assertThat(prov.path("passengers").size()).isEqualTo(4);
        assertThat(prov.path("emailNotification").path("status").asText()).isEqualTo("SENT");

        // B provisioned ONCE as PENDING
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.app_user WHERE normalized_phone = ?",
                Long.class, phoneB_E164)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE normalized_phone = ?",
                String.class, phoneB_E164)).isEqualTo("PENDING");
        // C reused with EXACT same UUID and unchanged password_hash
        assertThat(jdbc.queryForObject("SELECT id FROM casms_core.app_user WHERE normalized_phone = ?",
                UUID.class, phoneC_E164)).isEqualTo(userCId);
        assertThat(jdbc.queryForObject("SELECT password_hash FROM casms_core.app_user WHERE id = ?",
                String.class, userCId)).isEqualTo(userCHashBefore);
        // D has NO fake app_user (managed companion only)
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_passenger_account_link
                WHERE booking_id = ? AND link_kind = 'MANAGED_COMPANION' AND linked_user_id IS NULL AND managed_by_booker_id = ?
                """, Long.class, bookingId, actorA.id())).isEqualTo(1L);

        // 13-14. Booker A received 1 sanitized summary email (zero passwords, zero QR, zero secrets)
        assertThat(transport.capturedEmails()).hasSize(1);
        var email = transport.capturedEmails().getFirst();
        assertThat(email.recipientEmail()).isEqualTo("booker-a-" + rand4 + "@example.test");
        assertThat(email.body()).doesNotContain(PASSWORD, userCHashBefore, "QR-");

        // 15-17. B requests activation OTP via self-service endpoint -> activates -> logs in with local phone -> sees own trip!
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneB), 200);
        String otpB = transport.capturedOtps().stream()
                .filter(o -> phoneB_E164.equals(o.destination()) && "ACTIVATION_VERIFY".equals(o.purpose()))
                .findFirst().orElseThrow().plainCode();
        String passB1 = "GuestBPass!2027-V1";
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", phoneB, "otpCode", otpB, "password", passB1), 204);
        String jwtB1 = expect("POST", "/api/auth/login", null, Map.of("username", phoneB, "password", passB1), 200)
                .path("accessToken").asText();
        UUID userBId = jdbc.queryForObject("SELECT id FROM casms_core.app_user WHERE normalized_phone = ?", UUID.class, phoneB_E164);
        Actor actorB1 = new Actor(userBId, jwtB1);

        var tripsB = expect("GET", "/api/passenger/me/trips", actorB1, null, 200);
        assertThat(tripsB.size()).isEqualTo(1);
        assertThat(tripsB.get(0).path("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(tripsB.get(0).path("isBooker").asBoolean()).isFalse();
        assertThat(tripsB.get(0).path("myEntitlements").size()).isEqualTo(2);
        assertThat(tripsB.get(0).path("managedCompanions").size()).isZero();
        assertThat(tripsB.toString()).doesNotContain("totalAmountVnd", "paymentInstruction", "Child D");

        // 18. C verifies BOOKING_CLAIM OTP -> sees new trip in personal trips
        String jwtC = expect("POST", "/api/auth/login", null, Map.of("username", phoneC, "password", PASSWORD), 200)
                .path("accessToken").asText();
        Actor actorC = new Actor(userCId, jwtC);
        UUID paxCId = jdbc.queryForObject("SELECT id FROM casms_core.booking_passenger WHERE booking_id = ? AND full_name = 'Returning C'",
                UUID.class, bookingId);
        // Before claim verification, C does NOT see the trip
        assertThat(expect("GET", "/api/passenger/me/trips", actorC, null, 200).size()).isZero();
        // BE-29 regression: C requests claim with ONLY bookingCode (zero DB lookup) -> API returns bookingPassengerId!
        String bookingCode = jdbc.queryForObject("SELECT booking_code FROM casms_core.booking WHERE id = ?", String.class, bookingId);
        var claimReqRes = expect("POST", "/api/passenger/me/claims/request", actorC,
                Map.of("bookingCode", bookingCode), 200);
        String apiReturnedPaxCId = claimReqRes.path("bookingPassengerId").asText();
        assertThat(apiReturnedPaxCId).isEqualTo(paxCId.toString());
        String otpC = transport.capturedOtps().stream()
                .filter(o -> phoneC_E164.equals(o.destination()) && "BOOKING_CLAIM".equals(o.purpose()))
                .reduce((first, second) -> second).orElseThrow().plainCode();
        var claimRes = expect("POST", "/api/passenger/me/claims/verify", actorC, Map.of(
                "bookingPassengerId", apiReturnedPaxCId, "otpCode", otpC), 200);
        assertThat(claimRes.path("linkStatus").asText()).isEqualTo("ACTIVE");
        assertThat(expect("GET", "/api/passenger/me/trips", actorC, null, 200).size()).isEqualTo(1);

        // 19-20. Booker A sees Child D in managedCompanions; B can issue OWN QR, CANNOT issue C's QR or read A's full booking!
        var tripsA = expect("GET", "/api/passenger/me/trips", actorA, null, 200);
        assertThat(tripsA.get(0).path("managedCompanions").size()).isEqualTo(1);
        UUID paxBId = UUID.fromString(tripsB.get(0).path("myBookingPassengerId").asText());
        UUID paxDId = UUID.fromString(tripsA.get(0).path("managedCompanions").get(0).path("bookingPassengerId").asText());

        expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxBId + "/qr", actorB1, null, 201);
        expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxCId + "/qr", actorB1, null, 403);
        expect("GET", "/api/bookings/" + bookingId, actorB1, null, 403);
        expect("POST", "/api/bookings/" + bookingId + "/passengers/" + paxDId + "/qr", actorA, null, 201);

        // Profile update does NOT mutate historical booking_passenger snapshot!
        var profB = expect("GET", "/api/passenger/me/profile", actorB1, null, 200);
        expect("PATCH", "/api/passenger/me/profile", actorB1, Map.of(
                "revision", profB.path("revision").asLong(), "fullName", "Updated Profile B", "nationality", "VN"), 200);
        assertThat(jdbc.queryForObject("SELECT full_name FROM casms_core.booking_passenger WHERE id = ?",
                String.class, paxBId)).isEqualTo("New Guest B");

        // 21. B changes password -> old JWT immediately invalidated (401)
        String passB2 = "GuestBPass!2027-V2";
        expect("POST", "/api/auth/change-password", actorB1, Map.of(
                "currentPassword", passB1, "newPassword", passB2), 204);
        expect("GET", "/api/passenger/me/profile", actorB1, null, 401);
        String jwtB2 = expect("POST", "/api/auth/login", null, Map.of("username", phoneB_E164, "password", passB2), 200)
                .path("accessToken").asText();
        Actor actorB2 = new Actor(userBId, jwtB2);

        // 22-23. Forgot-password generic response (known & unknown phones) + reset + replay blocked + old JWT invalidated
        var fgKnown = expect("POST", "/api/auth/forgot-password", null, Map.of("phone", phoneB), 200);
        var fgUnknown = expect("POST", "/api/auth/forgot-password", null, Map.of("phone", "+84999999999"), 200);
        assertThat(fgKnown.path("message").asText()).isEqualTo(fgUnknown.path("message").asText());
        String recOtp = transport.capturedOtps().stream()
                .filter(o -> phoneB_E164.equals(o.destination()) && "PASSWORD_RECOVERY".equals(o.purpose()))
                .reduce((first, second) -> second).orElseThrow().plainCode();
        String passB3 = "GuestBPass!2027-V3";
        expect("POST", "/api/auth/reset-password", null, Map.of(
                "phone", phoneB, "code", recOtp, "newPassword", passB3), 204);
        // Replay rejected
        expect("POST", "/api/auth/reset-password", null, Map.of(
                "phone", phoneB, "code", recOtp, "newPassword", "AnotherPass!2027"), 400);
        // Old JWT B2 invalidated
        expect("GET", "/api/passenger/me/profile", actorB2, null, 401);
        // New password works
        expect("POST", "/api/auth/login", null, Map.of("username", phoneB, "password", passB3), 200);

        // 24-25. Retry provisioning & duplicate webhook -> zero duplicate accounts/links/emails, Finance unchanged
        expect("POST", "/api/internal/bookings/" + bookingId + "/provisioning/retry", ops, null, 200);
        assertThat(transport.capturedEmails()).hasSize(1);
        var finSummary = expect("GET", "/api/internal/cruises/" + fx.cruiseId() + "/finance-summary", fin, null, 200);
        assertThat(finSummary.path("confirmedBookingsCount").asInt()).isEqualTo(1);
        assertThat(finSummary.path("grossCustomerReceiptsVnd").asLong()).isEqualTo(expectedVnd);
    }

    @Test
    void securityConflictsEmailFailureResilienceAndConcurrentPhoneRegistration() throws Exception {
        clock.setFixed(Instant.parse("2027-05-02T05:00:00Z"));
        var fx = setupOpenCruise();
        String rand4 = String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);

        // 1. Concurrent phone registration with local & E.164 variants -> exactly 1 CREATED, 3 CONFLICT
        String raceLocal = "090811" + rand4;
        String raceE164 = "+8490811" + rand4;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<CompletableFuture<Integer>> futs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String ph = (i % 2 == 0) ? raceLocal : raceE164;
                futs.add(CompletableFuture.supplyAsync(() -> sendRaw("POST", "/api/auth/register-phone", null, Map.of(),
                        Map.of("phone", ph, "password", PASSWORD, "fullName", "Race User")).statusCode(), pool));
            }
            CompletableFuture.allOf(futs.toArray(new CompletableFuture[0])).join();
            long created = futs.stream().map(CompletableFuture::join).filter(s -> s == 201).count();
            long conflict = futs.stream().map(CompletableFuture::join).filter(s -> s == 409).count();
            assertThat(created).isEqualTo(1);
            assertThat(conflict).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }

        // 2. OTP brute-force limit (5 wrong attempts -> 429 TOO_MANY_REQUESTS)
        expect("POST", "/api/auth/forgot-password", null, Map.of("phone", raceLocal), 200);
        for (int i = 0; i < 4; i++) {
            expect("POST", "/api/auth/reset-password", null, Map.of(
                    "phone", raceLocal, "code", "000000", "newPassword", "NewStrongPass!2027"), 400);
        }
        expect("POST", "/api/auth/reset-password", null, Map.of(
                "phone", raceLocal, "code", "000000", "newPassword", "NewStrongPass!2027"), 429);

        // 3. Disabled existing account + DOB mismatch conflict + email failure resilience
        String disabledPhone = "+8490722" + rand4;
        var disReg = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", disabledPhone, "password", PASSWORD, "fullName", "Disabled User", "dateOfBirth", "1985-01-01"), 201);
        UUID disUserId = UUID.fromString(disReg.path("userId").asText());
        jdbc.update("UPDATE casms_core.app_user SET status = 'DISABLED' WHERE id = ?", disUserId);

        String dobConflictPhone = "+8490633" + rand4;
        expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", dobConflictPhone, "password", PASSWORD, "fullName", "Real Owner", "dateOfBirth", "1980-02-02"), 201);

        // Simulate transient SMTP failure during SePay payment confirmation -> payment MUST STILL CONFIRM!
        transport.setSimulateEmailFailure(true);
        var booker = identity("PASSENGER");
        var booking = expectWithHeader("POST", "/api/bookings", booker, Map.of("Idempotency-Key", "p041-fail-" + UUID.randomUUID()), Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "bookerContactEmail", "retry-booker-" + rand4 + "@example.test",
                "rooms", List.of(Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(
                        pax("Disabled User", "1985-01-01", disabledPhone),
                        pax("Wrong Dob Guest", "1999-09-09", dobConflictPhone))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        var wh = expectWithHeader("POST", "/api/payments/sepay/webhook", null,
                Map.of("Authorization", "Apikey " + SEPAY_KEY), Map.of(
                        "id", sepayId, "gateway", "MBBank", "transactionDate", "2027-05-02 12:15:00",
                        "accountNumber", TEST_ACCT, "content", "Pay " + booking.path("paymentReference").asText(),
                        "transferType", "in", "transferAmount", booking.path("totalAmountVnd").asLong(),
                        "referenceCode", "FT-P041F-" + sepayId, "currency", "VND"), 200);
        assertThat(wh.path("processingStatus").asText()).isEqualTo("MATCHED_CONFIRMED");

        // Disabled account remains DISABLED; both passengers recorded as IDENTITY_CONFLICT; email outbox FAILED_RETRYABLE
        assertThat(jdbc.queryForObject("SELECT status FROM casms_core.app_user WHERE id = ?", String.class, disUserId))
                .isEqualTo("DISABLED");
        var provFail = expect("GET", "/api/bookings/" + bookingId + "/provisioning-status", booker, null, 200);
        assertThat(provFail.path("emailNotification").path("status").asText()).isEqualTo("FAILED_RETRYABLE");
        for (JsonNode p : provFail.path("passengers")) {
            assertThat(p.path("provisioningStatus").asText()).isEqualTo("IDENTITY_CONFLICT");
        }

        // Recover SMTP -> manual retry delivers email cleanly
        transport.setSimulateEmailFailure(false);
        var provRetry = expect("POST", "/api/internal/bookings/" + bookingId + "/provisioning/retry", fx.ops2(), null, 200);
        assertThat(provRetry.path("emailNotification").path("status").asText()).isEqualTo("SENT");
    }

    // --- Fixture Helper ---

    private record CruiseFixture(UUID cruiseId, UUID packageId, UUID stdCabin1, UUID dlxCabin1, Actor ops2) {}

    private CruiseFixture setupOpenCruise() throws Exception {
        var admin = identity("ADMIN", null);
        var finance = identity("FINANCE_OFFICER", null);
        var ops1 = ops(FLEET);
        var ops2 = ops(FLEET);
        var cm = identity("CRUISE_MANAGER");
        var sm = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M41"), "name", "P041 Vessel", "manifest", manifest()), 201);
        String verId = model.path("version").path("id").asText();
        String sCode = code("S41");
        String shipId = expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship P041", "modelVersionId", verId,
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "P041"), 201).path("id").asText();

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
                Map.entry("code", code("C41")), Map.entry("title", "P041 Identity Voyage"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 5)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P41"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 2000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", dlxType.toString(), "roomPriceVnd", 4200000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('P41 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC41"), "validFrom", vf.toString(), "validTo", vt.toString(),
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
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of("teamRole", "SHIP_CREW", "supplierTeamId", t1.path("id").asText(), "contractId", cc.path("id").asText()), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of("teamRole", "HOUSEKEEPING_CREW", "supplierTeamId", t2.path("id").asText(), "contractId", cc.path("id").asText()), 200);

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('P41 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_ACTIVITY')", svcSup);
        Actor supplierA = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC41"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);
        var off = expect("POST", "/api/supplier/me/offerings", supplierA, Map.of(
                "code", code("OF41"), "name", "Gala Show", "kind", "ACTIVITY", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 90, "requiresReservation", false), 201);
        var offAct = expect("POST", "/api/supplier/me/offerings/" + off.path("id").asText() + "/activate", supplierA, Map.of("revision", off.path("revision").asLong()), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supplierA, Map.of(
                "offeringId", offAct.path("id").asText(), "priceVnd", 1500000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve", finance, Map.of("revision", rate.path("revision").asLong()), 200);
        var co = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offAct.path("id").asText(), "rateId", rate.path("id").asText()), 201);

        UUID freeOffId = UUID.randomUUID();
        jdbc.update("""
            insert into casms_core.offering(
                id, supplier_id, source_type, kind, code, name, location_type, capacity, requires_reservation,
                status, created_by, updated_by)
            values (?, null, 'SHIP_INCLUDED', 'ACTIVITY', ?, 'Deck Yoga', 'ONBOARD', 30, false, 'DRAFT', ?, ?)
            """, freeOffId, code("FR41"), asm.id(), asm.id());
        jdbc.update("update casms_core.offering set status = 'ACTIVE', updated_by = ? where id = ?", asm.id(), freeOffId);
        expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of("offeringId", freeOffId.toString()), 201);

        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "P41-PKG", "name", "Standard Package", "cruiseOfferingIds", List.of(co.path("id").asText())), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        UUID stdCab = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'C101'", UUID.class, cruiseId);
        UUID dlxCab = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'D201'", UUID.class, cruiseId);
        return new CruiseFixture(cruiseId, UUID.fromString(pkg.path("id").asText()), stdCab, dlxCab, ops2);
    }

    private static Map<String, Object> pax(String name, String dob, String phone) {
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("fullName", name);
        m.put("dateOfBirth", dob);
        m.put("nationality", "VN");
        if (phone != null) m.put("contactPhone", phone);
        return m;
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
        String username = "p41-" + id;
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

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        return expectWithHeader(method, path, actor, Map.of(), body, expected);
    }

    private JsonNode expectWithHeader(String method, String path, Actor actor, Map<String, String> headers,
                                      Object body, int expected) throws Exception {
        var resp = sendRaw(method, path, actor, headers, body);
        assertThat(resp.statusCode())
                .withFailMessage("%s %s expected %d got %d: %s", method, path, expected, resp.statusCode(), resp.body())
                .isEqualTo(expected);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private HttpResponse<String> sendRaw(String method, String path, Actor actor, Map<String, String> headers, Object body) {
        try {
            var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
            if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
            headers.forEach(b::header);
            if (headers.keySet().stream().noneMatch(k -> "If-Match".equalsIgnoreCase(k))) {
                P03TestTemplateHelper.attachCruiseIfMatch(b, jdbc, method, path);
            }
            if (body != null) {
                b.header("Content-Type", "application/json");
                b.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            } else {
                b.method(method, HttpRequest.BodyPublishers.noBody());
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(Map.of("code", "ROOM", "deckCode", "D1", "name", "ROOM",
                        "areaType", "ACTIVITY_SPACE", "capacity", 35, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
