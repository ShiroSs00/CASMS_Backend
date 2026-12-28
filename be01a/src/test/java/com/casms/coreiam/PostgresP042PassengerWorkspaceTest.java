package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
class PostgresP042PassengerWorkspaceTest {
    private static final String PASSWORD = "StrongPass!2027-P042";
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
        // QA-A: Isolate shared localhost rate-limit bucket from earlier test classes without weakening rate limits
        jdbc.update("DELETE FROM casms_core.otp_rate_limit_event");
    }

    @AfterEach
    void cleanup() {
        clock.reset();
        transport.clearCaptured();
        transport.setTestMemoryMode(false);
    }

    @Test
    void goldenMobileWorkspaceShipMapAssetMenuUsageAndHistoricalIsolation() throws Exception {
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruiseWithAssetsAndMenu(1, true);

        String rand4 = String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        String phoneA = "091100" + rand4;
        String phoneB = "091200" + rand4;
        String phoneB_E164 = "+8491200" + rand4;
        String phoneC = "091300" + rand4;
        String phoneX = "091900" + rand4;

        var regA = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneA, "password", PASSWORD, "fullName", "Booker A",
                "dateOfBirth", "1990-01-10", "nationality", "VN", "personalEmail", "p042-a-" + rand4 + "@example.test"), 201);
        var regC = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneC, "password", PASSWORD, "fullName", "Returning C",
                "dateOfBirth", "1992-03-15", "nationality", "VN"), 201);
        var regX = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneX, "password", PASSWORD, "fullName", "Outsider X",
                "dateOfBirth", "1991-06-20", "nationality", "VN"), 201);

        Actor actorA = new Actor(UUID.fromString(regA.path("userId").asText()),
                expect("POST", "/api/auth/login", null, Map.of("username", phoneA, "password", PASSWORD), 200).path("accessToken").asText());
        Actor actorX = new Actor(UUID.fromString(regX.path("userId").asText()),
                expect("POST", "/api/auth/login", null, Map.of("username", phoneX, "password", PASSWORD), 200).path("accessToken").asText());

        // Create 4-passenger booking (Booker A, New B, Returning C, Child D)
        var booking = expectWithHeader("POST", "/api/bookings", actorA, Map.of("Idempotency-Key", "p042-" + UUID.randomUUID()), Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "bookerContactEmail", "p042-a-" + rand4 + "@example.test",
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

        // SePay confirmation -> auto-provision B with invite_purpose = PASSENGER_AUTO_PROVISION
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null, Map.of("Authorization", "Apikey " + SEPAY_KEY), Map.of(
                "id", sepayId, "gateway", "MBBank", "transferType", "in", "transferAmount", expectedVnd,
                "content", "Thanh toan " + payRef, "accountNumber", TEST_ACCT,
                "transactionDate", "2027-05-01 12:05:00", "referenceCode", "FT-P042-" + sepayId, "currency", "VND"), 200);

        // P041-R03: Verify auto-provisioned invite has invite_purpose = PASSENGER_AUTO_PROVISION
        // and attempting generic /api/auth/activate with a PASSENGER_AUTO_PROVISION invite token MUST be rejected (403)
        UUID userBId = jdbc.queryForObject("SELECT id FROM casms_core.app_user WHERE normalized_phone = ?", UUID.class, phoneB_E164);
        String invitePurpose = jdbc.queryForObject(
                "SELECT invite_purpose FROM casms_core.user_invite WHERE user_id = ? ORDER BY expires_at DESC LIMIT 1",
                String.class, userBId);
        assertThat(invitePurpose).isEqualTo("PASSENGER_AUTO_PROVISION");
        String syntheticBypassToken = "p042-r03-bypass-" + UUID.randomUUID();
        String bypassHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(syntheticBypassToken.getBytes(StandardCharsets.UTF_8)));
        jdbc.update("""
            INSERT INTO casms_core.user_invite(token_hash, user_id, expires_at, invite_purpose)
            VALUES (?,?,now() + interval '1 hour', 'PASSENGER_AUTO_PROVISION')
            """, bypassHash, userBId);
        var bypassResp = sendRaw("POST", "/api/auth/activate", null, Map.of(), Map.of(
                "token", syntheticBypassToken, "password", "BypassPass!2027"));
        assertThat(bypassResp.statusCode()).isEqualTo(403);

        // P041-R02: Resend activation OTP via dedicated endpoint, then activate B
        transport.clearCaptured();
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneB), 200);
        String otpB = transport.capturedOtps().stream()
                .filter(o -> o.destination().equals(phoneB_E164) && "ACTIVATION_VERIFY".equals(o.purpose()))
                .map(PassengerNotificationTransport.SentOtp::plainCode)
                .findFirst().orElseThrow();
        expect("POST", "/api/auth/activate-passenger", null, Map.of(
                "phone", phoneB, "otpCode", otpB, "password", PASSWORD), 204);
        Actor actorB = new Actor(
                jdbc.queryForObject("SELECT id FROM casms_core.app_user WHERE normalized_phone = ?", UUID.class, phoneB_E164),
                expect("POST", "/api/auth/login", null, Map.of("username", phoneB, "password", PASSWORD), 200).path("accessToken").asText());

        // Check Home while cruise is APPROVED (upcoming, NOT currentTrip!)
        var homeUpcoming = expect("GET", "/api/passenger/me/home", actorB, null, 200);
        assertThat(homeUpcoming.path("currentTrip").isNull()).isTrue();
        assertThat(homeUpcoming.path("nearestUpcomingTrip").path("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(homeUpcoming.path("upcomingTripCount").asInt()).isEqualTo(1);
        assertThat(homeUpcoming.path("completedTripCount").asInt()).isZero();

        // Assign STAFF_MANAGER & mark T3 ship_inspection READY so real /start succeeds, then record 1 valid usage, 1 reversed usage, 1 attendance for B
        long revClose = expect("GET", "/api/cruises/" + fx.cruiseId(), fx.ops2(), null, 200).path("revision").asLong();
        var closed = expect("POST", "/api/cruises/" + fx.cruiseId() + "/sale/close", fx.ops2(),
                Map.of("revision", revClose, "reason", "ready to sail"), 200);
        jdbc.update("UPDATE casms_core.ship_inspection SET status = 'READY' WHERE cruise_id = ?", fx.cruiseId());
        expect("POST", "/api/cruises/" + fx.cruiseId() + "/start", fx.ops2(),
                Map.of("revision", closed.path("revision").asLong(), "note", "embark"), 200);

        UUID paxBId = jdbc.queryForObject(
                "SELECT booking_passenger_id FROM casms_core.booking_passenger_account_link WHERE booking_id = ? AND linked_user_id = ?",
                UUID.class, bookingId, actorB.id());
        UUID onboardEntId = jdbc.queryForObject(
                "SELECT id FROM casms_core.passenger_entitlement WHERE booking_passenger_id = ? AND cruise_offering_id = ?",
                UUID.class, paxBId, fx.onboardCruiseOfferingId());
        UUID validUsageId = UUID.randomUUID();
        UUID revUsageId = UUID.randomUUID();
        UUID attId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO casms_core.service_usage_event(
                id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                cruise_offering_id, supplier_id, menu_id, device_id, pos_placement_id, ship_id,
                occurred_at, received_at, sync_status, reversed)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,now(),now(),'ONLINE',false),
                   (?,?,?,?,?,?,?,?,?,?,?,?,now(),now(),'ONLINE',true)
            """,
                validUsageId, UUID.randomUUID(), fx.cruiseId(), bookingId, paxBId, onboardEntId,
                fx.onboardCruiseOfferingId(), fx.svcSupId(), fx.menuId(), fx.posDeviceId(), fx.posPlacementId(), fx.shipId(),
                revUsageId, UUID.randomUUID(), fx.cruiseId(), bookingId, paxBId, onboardEntId,
                fx.onboardCruiseOfferingId(), fx.svcSupId(), fx.menuId(), fx.posDeviceId(), fx.posPlacementId(), fx.shipId());
        jdbc.update("""
            INSERT INTO casms_core.activity_attendance(
                id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                cruise_offering_id, offering_window_id, location_context, cruise_port_id,
                attendance_status, actor_user_id, occurred_at, received_at)
            VALUES (?,?,?,?,?,?,?,?,'ONBOARD',null,'ATTENDED',?,now(),now())
            """, attId, UUID.randomUUID(), fx.cruiseId(), bookingId, paxBId, onboardEntId,
                fx.onboardCruiseOfferingId(), fx.onboardWindowId(), fx.ops2().id());

        // Verify Home during IN_PROGRESS
        var homeCurrentB = expect("GET", "/api/passenger/me/home", actorB, null, 200);
        assertThat(homeCurrentB.path("currentTrip").path("bookingId").asText()).isEqualTo(bookingId.toString());
        assertThat(homeCurrentB.path("currentTrip").path("myCabinCode").asText()).isEqualTo("D201");
        assertThat(homeCurrentB.path("currentTripConflict").asBoolean()).isFalse();
        assertThat(homeCurrentB.path("managedCompanionCount").asInt()).isZero();

        var homeCurrentA = expect("GET", "/api/passenger/me/home", actorA, null, 200);
        assertThat(homeCurrentA.path("managedCompanionCount").asInt()).isEqualTo(1);

        // Verify filtered trip history
        var filteredTrips = expect("GET", "/api/passenger/me/trips?phase=IN_PROGRESS&page=0&size=5", actorB, null, 200);
        assertThat(filteredTrips.isArray()).isTrue();
        assertThat(filteredTrips.size()).isEqualTo(1);
        assertThat(filteredTrips.get(0).path("bookingId").asText()).isEqualTo(bookingId.toString());

        // Verify Personal Trip Detail for B (non-booker participant)
        var detailBResp = sendRaw("GET", "/api/passenger/me/trips/" + bookingId, actorB, Map.of(), null);
        assertThat(detailBResp.statusCode()).isEqualTo(200);
        String detailBRaw = detailBResp.body();
        JsonNode detailB = json.readTree(detailBRaw);
        assertThat(detailB.path("isParticipant").asBoolean()).isTrue();
        assertThat(detailB.path("isBooker").asBoolean()).isFalse();
        assertThat(detailB.path("myCabinCode").asText()).isEqualTo("D201");
        assertThat(detailB.path("entitlements").size()).isGreaterThanOrEqualTo(1);
        // Frozen V34 deck/area on onboard service entitlement
        boolean foundFrozenSpa = false;
        for (JsonNode ent : detailB.path("entitlements")) {
            if (fx.onboardCruiseOfferingId().toString().equals(ent.path("cruiseOfferingId").asText())) {
                assertThat(ent.path("deckCode").asText()).isEqualTo("D2");
                assertThat(ent.path("modelAreaId").isNull()).isFalse();
                foundFrozenSpa = true;
            }
        }
        assertThat(foundFrozenSpa).isTrue();
        // Menus present with CURRENT_INFORMATIONAL provenance and zero internal cost leakage
        assertThat(detailB.path("menus").size()).isEqualTo(1);
        assertThat(detailB.path("menus").get(0).path("menuProvenance").asText()).isEqualTo("CURRENT_INFORMATIONAL");
        assertThat(detailB.path("menus").get(0).path("items").size()).isEqualTo(1);
        assertThat(detailBRaw).doesNotContain("unitCostVnd");
        assertThat(detailBRaw).doesNotContain("totalAmountVnd");
        assertThat(detailBRaw).doesNotContain(phoneA);
        assertThat(detailBRaw).doesNotContain(phoneC);
        assertThat(detailBRaw).doesNotContain("p042-a-");
        // Travel companions privacy-safe; managed companions empty for B
        assertThat(detailB.path("travelCompanions").size()).isEqualTo(4);
        assertThat(detailB.path("managedCompanions").size()).isZero();
        // Usage & attendance: reversed excluded -> validUsageCount = 1, attendanceCount = 1
        assertThat(detailB.path("usageHistory").path("validUsageCount").asInt()).isEqualTo(1);
        assertThat(detailB.path("usageHistory").path("attendanceCount").asInt()).isEqualTo(1);
        assertThat(detailB.path("qrMetadata").path("qrIssuanceEligible").asBoolean()).isTrue();

        // Verify Personal Trip Detail for A (booker sees Child D in managedCompanions)
        var detailA = expect("GET", "/api/passenger/me/trips/" + bookingId, actorA, null, 200);
        assertThat(detailA.path("isBooker").asBoolean()).isTrue();
        assertThat(detailA.path("managedCompanions").size()).isEqualTo(1);
        assertThat(detailA.path("managedCompanions").get(0).path("fullName").asText()).isEqualTo("Child D");

        // Verify Ship Map for B (pinned modelVersionId, 2 decks, own cabin marker only, onboard service on D2, shore separated)
        var mapB = expect("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map", actorB, null, 200);
        assertThat(mapB.path("modelVersionId").asText()).isEqualTo(fx.modelVersionId().toString());
        assertThat(mapB.path("assetAvailability").asText()).isEqualTo("AVAILABLE");
        assertThat(mapB.path("decks").size()).isEqualTo(2);
        assertThat(mapB.path("cabinMarkers").size()).isEqualTo(1);
        assertThat(mapB.path("cabinMarkers").get(0).path("cabinCode").asText()).isEqualTo("D201");
        assertThat(mapB.path("onboardServices").size()).isGreaterThanOrEqualTo(1);
        assertThat(mapB.path("shoreActivities").size()).isEqualTo(1);

        // Verify Ship Map for A includes A's cabin + Child D's managed companion marker
        var mapA = expect("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map", actorA, null, 200);
        assertThat(mapA.path("cabinMarkers").size()).isEqualTo(2);

        // Verify GLB Asset endpoint returns 200 model/gltf-binary with ETag, X-Asset-Sha256 & exact bytes when passenger_safe = true
        var assetOk = sendRawBytes("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map/asset", actorB);
        assertThat(assetOk.statusCode()).isEqualTo(200);
        assertThat(assetOk.headers().firstValue("Content-Type").orElse("")).startsWith("model/gltf-binary");
        assertThat(assetOk.headers().firstValue("X-Asset-Sha256").orElse("")).isEqualTo(fx.assetSha256());
        assertThat(assetOk.headers().firstValue("ETag").orElse("")).contains(fx.assetSha256());
        assertThat(assetOk.body()).isEqualTo(fx.glbBytes());

        // Verify Outsider X is strictly forbidden (403) on trip detail, ship-map, and GLB asset
        assertThat(sendRaw("GET", "/api/passenger/me/trips/" + bookingId, actorX, Map.of(), null).statusCode()).isEqualTo(403);
        assertThat(sendRaw("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map", actorX, Map.of(), null).statusCode()).isEqualTo(403);
        assertThat(sendRawBytes("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map/asset", actorX).statusCode()).isEqualTo(403);
    }

    @Test
    void residualsSmtpMockDeliveryAdultUnlinkedAndThrottling() throws Exception {
        // 1. Real SMTP wire delivery test via PassengerNotificationTransport.sendViaSmtp against loopback mock SMTP server
        AtomicReference<String> receivedWire = new AtomicReference<>("");
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int mockPort = server.getLocalPort();
            Thread smtpThread = new Thread(() -> {
                try (Socket s = server.accept();
                     BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                     PrintWriter out = new PrintWriter(s.getOutputStream(), true, StandardCharsets.UTF_8)) {
                    out.println("220 casms-mock-smtp ESMTP");
                    StringBuilder transcript = new StringBuilder();
                    boolean inData = false;
                    String line;
                    while ((line = in.readLine()) != null) {
                        transcript.append(line).append("\n");
                        if (inData) {
                            if (".".equals(line)) {
                                inData = false;
                                out.println("250 2.0.0 OK queued");
                            }
                            continue;
                        }
                        String upper = line.toUpperCase(Locale.ROOT);
                        if (upper.startsWith("EHLO") || upper.startsWith("HELO")) {
                            out.println("250 casms-mock-smtp");
                        } else if (upper.startsWith("MAIL FROM:") || upper.startsWith("RCPT TO:")) {
                            out.println("250 OK");
                        } else if (upper.startsWith("DATA")) {
                            inData = true;
                            out.println("354 End data with <CR><LF>.<CR><LF>");
                        } else if (upper.startsWith("QUIT")) {
                            out.println("221 Bye");
                            break;
                        } else {
                            out.println("250 OK");
                        }
                    }
                    receivedWire.set(transcript.toString());
                } catch (Exception ignored) {
                }
            });
            smtpThread.start();
            transport.sendViaSmtp("127.0.0.1", mockPort, "", "", "no-reply@casms.test", false, 5000,
                    "booker@example.test", "CASMS P04.2 SMTP Test", "Hello from real JavaMail SMTP");
            smtpThread.join(5000);
        }
        assertThat(receivedWire.get()).contains("RCPT TO:<booker@example.test>");
        assertThat(receivedWire.get()).contains("Subject: CASMS P04.2 SMTP Test");
        assertThat(receivedWire.get()).contains("Hello from real JavaMail SMTP");

        // 2. P04-R01: Public catalog minimumEstimatedBookingPriceVnd accounts for minOccupancy = 2
        clock.setFixed(Instant.parse("2027-05-01T05:00:00Z"));
        var fx = setupOpenCruiseWithAssetsAndMenu(2, false);
        var catalog = expect("GET", "/api/public/cruises", null, null, 200);
        long expectedMinEst = 2_000_000L + 2L * 1_500_000L; // STD room (2M, minOcc=2) + 2 * 1.5M pkg = 5,000,000
        boolean matchedMin = false;
        for (JsonNode c : catalog) {
            if (fx.cruiseId().toString().equals(c.path("id").asText())) {
                assertThat(c.path("minimumEstimatedBookingPriceVnd").asLong()).isEqualTo(expectedMinEst);
                matchedMin = true;
            }
        }
        assertThat(matchedMin).isTrue();

        // 3. P041-R05 (Unlinked adult without phone) + P041-R06/R09 (Duplicate phone in booking -> IDENTITY_CONFLICT) + P041-R07 (Throttling)
        String rand4 = String.format("%04d", Math.abs(UUID.randomUUID().hashCode()) % 10000);
        String phoneA = "092100" + rand4;
        String phoneNew = "092200" + rand4;
        var regA = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", phoneA, "password", PASSWORD, "fullName", "Booker R",
                "dateOfBirth", "1988-02-14", "nationality", "VN", "personalEmail", "r-" + rand4 + "@example.test"), 201);
        Actor actorA = new Actor(UUID.fromString(regA.path("userId").asText()),
                expect("POST", "/api/auth/login", null, Map.of("username", phoneA, "password", PASSWORD), 200).path("accessToken").asText());

        var booking = expectWithHeader("POST", "/api/bookings", actorA, Map.of("Idempotency-Key", "p042r-" + UUID.randomUUID()), Map.of(
                "cruiseId", fx.cruiseId().toString(),
                "servicePackageId", fx.packageId().toString(),
                "bookerContactEmail", "r-" + rand4 + "@example.test",
                "rooms", List.of(
                        Map.of("cruiseCabinId", fx.stdCabin1().toString(), "passengers", List.of(
                                pax("Booker R", "1988-02-14", phoneA),
                                pax("Adult No Phone", "1985-04-10", null))),
                        Map.of("cruiseCabinId", fx.dlxCabin1().toString(), "passengers", List.of(
                                pax("Dup Phone Guest", "1990-07-01", phoneA),
                                pax("Throttle Guest", "1994-09-09", phoneNew))))), 201);
        UUID bookingId = UUID.fromString(booking.path("id").asText());
        long sepayId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L);
        expectWithHeader("POST", "/api/payments/sepay/webhook", null, Map.of("Authorization", "Apikey " + SEPAY_KEY), Map.of(
                "id", sepayId, "gateway", "MBBank", "transferType", "in", "transferAmount", booking.path("totalAmountVnd").asLong(),
                "content", "Pay " + booking.path("paymentReference").asText(), "accountNumber", TEST_ACCT,
                "transactionDate", "2027-05-01 12:10:00", "referenceCode", "FT-P042R-" + sepayId, "currency", "VND"), 200);

        // Verify Adult No Phone -> UNLINKED_ADULT + VERIFICATION_REQUIRED (NOT MANAGED_COMPANION!)
        var adultLink = jdbc.queryForMap("""
            SELECT l.link_kind, l.provisioning_status, l.linked_user_id
            FROM casms_core.booking_passenger_account_link l
            JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
            WHERE l.booking_id = ? AND bp.full_name = 'Adult No Phone'
            """, bookingId);
        assertThat(adultLink.get("link_kind")).isEqualTo("UNLINKED_ADULT");
        assertThat(adultLink.get("provisioning_status")).isEqualTo("VERIFICATION_REQUIRED");
        assertThat(adultLink.get("linked_user_id")).isNull();

        // Verify Dup Phone Guest -> IDENTITY_CONFLICT (never double-linked to Booker R's user_id)
        var dupLink = jdbc.queryForMap("""
            SELECT l.link_kind, l.provisioning_status, l.linked_user_id
            FROM casms_core.booking_passenger_account_link l
            JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
            WHERE l.booking_id = ? AND bp.full_name = 'Dup Phone Guest'
            """, bookingId);
        assertThat(dupLink.get("provisioning_status")).isEqualTo("IDENTITY_CONFLICT");
        assertThat(dupLink.get("linked_user_id")).isNull();

        // Verify P04.2-09 fail-closed GLB asset gate when passenger_safe = false -> PASSENGER_SAFE_ASSET_PENDING & 409 Conflict!
        var mapR = expect("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map", actorA, null, 200);
        assertThat(mapR.path("assetAvailability").asText()).isEqualTo("PASSENGER_SAFE_ASSET_PENDING");
        assertThat(sendRawBytes("GET", "/api/passenger/me/trips/" + bookingId + "/ship-map/asset", actorA).statusCode()).isEqualTo(409);

        // Verify IAM-R02 / P041-R07 Resend throttling: 3 sends per 15m (respecting 60s cooldown), 4th -> 429!
        Instant baseClock = clock.now();
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneNew), 200);
        clock.setFixed(baseClock.plusSeconds(61));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneNew), 200);
        clock.setFixed(baseClock.plusSeconds(122));
        expect("POST", "/api/auth/activate-passenger/resend", null, Map.of("phone", phoneNew), 200);
        clock.setFixed(baseClock.plusSeconds(183));
        var throttled = sendRaw("POST", "/api/auth/activate-passenger/resend", null, Map.of(), Map.of("phone", phoneNew));
        assertThat(throttled.statusCode()).isEqualTo(429);
    }

    // ---- Fixture Builder ----

    private record CruiseFixture(
            UUID cruiseId, UUID packageId, UUID stdCabin1, UUID dlxCabin1,
            UUID shipId, UUID modelVersionId, UUID assetId, String assetSha256, byte[] glbBytes,
            UUID onboardCruiseOfferingId, UUID shoreCruiseOfferingId, UUID onboardWindowId,
            UUID svcSupId, UUID menuId, UUID posDeviceId, UUID posPlacementId, Actor ops2, Actor sm) {}

    private CruiseFixture setupOpenCruiseWithAssetsAndMenu(int stdMinOcc, boolean passengerSafeAsset) throws Exception {
        Actor admin = identity("ADMIN");
        Actor ops1 = ops(FLEET);
        Actor ops2 = ops(FLEET);
        Actor sm = identity("SHIP_MANAGER");
        Actor cm = identity("CRUISE_MANAGER");
        Actor asm = identity("ACTIVITY_SERVICE_MANAGER");
        Actor finance = identity("FINANCE_OFFICER");

        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M42"), "name", "P042 Ship", "manifest", manifest()), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());

        // Attach binary GLB asset (initially passenger_safe = false)
        byte[] glbBytes = "glTF\u0002\u0000\u0000\u0000P042-SYNTHETIC-GLB-PAYLOAD".getBytes(StandardCharsets.UTF_8);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(glbBytes));
        jdbc.update("""
            INSERT INTO casms_core.ship_model_asset_blob(sha256, mime_type, byte_length, content, created_by)
            VALUES (?, 'model/gltf-binary', ?, ?, ?) ON CONFLICT (sha256) DO NOTHING
            """, sha256, (long) glbBytes.length, glbBytes, admin.id());
        UUID assetId = verId;
        jdbc.update("""
            INSERT INTO casms_core.ship_model_version_asset(
                model_version_id, asset_reference, asset_sha256, scene_node_count, passenger_safe, verified_by)
            VALUES (?, 'model/ship.glb', ?, 2, ?, ?)
            """, verId, sha256, passengerSafeAsset, admin.id());

        String sCode = code("S42");
        UUID shipId = UUID.fromString(expect("POST", "/api/ships", sm, Map.of(
                "code", sCode, "name", "Ship P042", "modelVersionId", verId.toString(),
                "registrationNumber", sCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "managerUserId", sm.id().toString(), "reason", "P042"), 201).path("id").asText());

        UUID stdType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard", "minOccupancy", stdMinOcc, "maxOccupancy", 2), 201).path("id").asText());
        UUID dlxType = UUID.fromString(expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("DLX"), "name", "Deluxe", "minOccupancy", 1, "maxOccupancy", 3), 201).path("id").asText());
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", stdType.toString(), "deckCode", "D1", "code", "C101"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", sm, Map.of("cabinTypeId", dlxType.toString(), "deckCode", "D2", "code", "D201"), 201);

        UUID spaShipAreaId = jdbc.queryForObject("""
                SELECT sa.id FROM casms_core.ship_area sa
                JOIN casms_core.ship_model_area ma ON ma.id = sa.model_area_id
                WHERE sa.ship_id = ? AND ma.code = 'SPA_LOUNGE'
                """, UUID.class, shipId);

        // Register POS device & placement on D2 SPA_LOUNGE
        var posDev = expect("POST", "/api/ships/" + shipId + "/pos-devices", sm, Map.of(
                "code", code("POS"), "serialNumber", code("SN"), "deviceType", "HANDHELD", "deviceModel", "P042-POS"), 201);
        UUID posDeviceId = UUID.fromString(posDev.path("id").asText());
        var posPlace = expect("POST", "/api/ships/" + shipId + "/pos-devices/" + posDeviceId + "/placements", sm, Map.of(
                "shipAreaId", spaShipAreaId.toString(), "revision", posDev.path("revision").asLong()), 201);
        UUID posPlacementId = UUID.fromString(posPlace.path("id").asText());

        Instant dep = Instant.parse("2027-07-10T02:00:00Z");
        Instant ret = Instant.parse("2027-07-11T04:00:00Z");
        Instant open = Instant.parse("2027-01-01T00:00:00Z");
        Instant close = Instant.parse("2027-06-15T00:00:00Z");

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops1.id());
        UUID cruiseId = UUID.fromString(expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("C42")), Map.entry("title", "P042 Workspace Voyage"), Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", open.toString()), Map.entry("saleCloseAt", close.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 5)), 201).path("id").asText());

        UUID portId = UUID.randomUUID();
        jdbc.update("insert into casms_core.port(id,code,name,country_code,created_by) values (?,?,?,?,?)",
                portId, code("P42"), "Ha Long", "VN", ops1.id());
        expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", portId.toString(), "arrivalAt", dep.toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 500000)), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", stdType.toString(), "roomPriceVnd", 2000000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm, Map.of("cabinTypeId", dlxType.toString(), "roomPriceVnd", 4200000L), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm, Map.of("managerUserId", asm.id().toString()), 200);
        Actor staffMgr = identity("STAFF_MANAGER");
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops2, Map.of(
                "managerUserId", staffMgr.id().toString(), "assignmentType", "STAFF_MANAGER"), 200);

        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        UUID crewSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('P42 Crew','CREW','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')", crewSup, crewSup);
        var cc = expect("POST", "/api/suppliers/" + crewSup + "/contracts", asm, Map.of(
                "code", code("CC42"), "validFrom", vf.toString(), "validTo", vt.toString(),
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

        UUID svcSup = jdbc.queryForObject("insert into casms_core.supplier(name,kind,status) values ('P42 Svc','SERVICE_ACTIVITY','ACTIVE') returning id", UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,'ONBOARD_SERVICE'),(?,'SHORE_ACTIVITY')", svcSup, svcSup);
        Actor supplierA = identity("SUPPLIER", svcSup);
        var sc = expect("POST", "/api/suppliers/" + svcSup + "/contracts", asm, Map.of(
                "code", code("SC42"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "s.pdf", "terms", "t"), 201);
        String scPath = "/api/suppliers/" + svcSup + "/contracts/" + sc.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", sc.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        // Onboard service with placement on D2 SPA_LOUNGE + supplier menu
        var offOnboard = expect("POST", "/api/supplier/me/offerings", supplierA, Map.of(
                "code", code("SPA"), "name", "Sky Lounge Buffet", "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 20, "durationMinutes", 90, "requiresReservation", false), 201);
        var offOnboardAct = expect("POST", "/api/supplier/me/offerings/" + offOnboard.path("id").asText() + "/activate",
                supplierA, Map.of("revision", offOnboard.path("revision").asLong()), 200);
        UUID onboardOffId = UUID.fromString(offOnboardAct.path("id").asText());
        var rateOnboard = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supplierA, Map.of(
                "offeringId", onboardOffId.toString(), "priceVnd", 1500000L,
                "commissionRate", new BigDecimal("0.20"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rateOnboard.path("id").asText() + "/approve",
                finance, Map.of("revision", rateOnboard.path("revision").asLong()), 200);

        // Attach menu to onboard service via real Supplier API
        var prod = expect("POST", "/api/supplier/me/products", supplierA, Map.of(
                "code", code("LOB"), "name", "Grilled Lobster", "unit", "PORTION"), 201);
        var menu = expect("POST", "/api/supplier/me/menus", supplierA, Map.of(
                "offeringId", onboardOffId.toString(), "name", "Evening Seafood Buffet",
                "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        UUID menuId = UUID.fromString(menu.path("id").asText());
        var menuWithItems = expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", supplierA, Map.of(
                "revision", menu.path("revision").asLong(),
                "items", List.of(Map.of(
                        "productId", prod.path("id").asText(),
                        "displayName", "Grilled Lobster",
                        "portionDescription", "1 half lobster",
                        "sortOrder", 1,
                        "enabled", true))), 200);
        expect("POST", "/api/supplier/me/menus/" + menuId + "/publish", supplierA,
                Map.of("revision", menuWithItems.path("revision").asLong()), 200);

        // Placement on D2 SPA_LOUNGE via real FleetLocations API
        var placement = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", onboardOffId.toString(),
                "modelVersionId", verId.toString(),
                "shipAreaId", spaShipAreaId.toString(),
                "operatingConditions", "Evening dining hours"), 201);
        UUID placementId = UUID.fromString(placement.path("id").asText());

        var coOnboard = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", onboardOffId.toString(), "rateId", rateOnboard.path("id").asText(),
                "placementId", placementId.toString(), "menuId", menuId.toString()), 201);
        UUID coOnboardId = UUID.fromString(coOnboard.path("id").asText());
        var winOnboard = expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + coOnboardId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", dep.plusSeconds(3600).toString(), "endsAt", dep.plusSeconds(9000).toString(),
                "capacity", 20), 201);
        UUID onboardWindowId = UUID.fromString(winOnboard.path("id").asText());

        // Shore activity (ONSHORE) with destination placement
        var dest = expect("POST", "/api/ports/" + portId + "/destinations", ops1, Map.of(
                "code", code("DST"), "name", "Luon Cave", "details", "Kayaking cove"), 201);
        var offShore = expect("POST", "/api/supplier/me/offerings", supplierA, Map.of(
                "code", code("KYK"), "name", "Ha Long Kayak", "kind", "ACTIVITY", "locationType", "ONSHORE",
                "capacity", 20, "durationMinutes", 120, "requiresReservation", false), 201);
        expect("PUT", "/api/supplier/me/offerings/" + offShore.path("id").asText() + "/shore-location", supplierA, Map.of(
                "portId", portId.toString(), "destinationId", dest.path("id").asText(),
                "operatingConditions", "Calm tide"), 200);
        var offShoreAct = expect("POST", "/api/supplier/me/offerings/" + offShore.path("id").asText() + "/activate",
                supplierA, Map.of("revision", offShore.path("revision").asLong()), 200);
        var rateShore = expect("POST", "/api/supplier/me/contracts/" + sc.path("id").asText() + "/rates", supplierA, Map.of(
                "offeringId", offShoreAct.path("id").asText(), "priceVnd", 500000L,
                "commissionRate", new BigDecimal("0.15"), "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rateShore.path("id").asText() + "/approve",
                finance, Map.of("revision", rateShore.path("revision").asLong()), 200);
        var coShore = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", offShoreAct.path("id").asText(), "rateId", rateShore.path("id").asText()), 201);
        UUID coShoreId = UUID.fromString(coShore.path("id").asText());

        // Package includes onboard service (1.5M) so minPackagePrice = 1.5M
        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "P42-PKG", "name", "Ocean Package",
                "cruiseOfferingIds", List.of(coOnboardId.toString())), 201);

        long revSub = expect("GET", "/api/cruises/" + cruiseId, ops1, null, 200).path("revision").asLong();
        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revSub, "reason", "ready"), 200);
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", ops2, Map.of("revision", submitted.path("revision").asLong(), "reason", "ok"), 200);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", ops2, Map.of("revision", approved.path("revision").asLong(), "reason", "open"), 200);

        UUID stdCab = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'C101'", UUID.class, cruiseId);
        UUID dlxCab = jdbc.queryForObject("SELECT id FROM casms_core.cruise_cabin WHERE cruise_id = ? AND cabin_code = 'D201'", UUID.class, cruiseId);
        return new CruiseFixture(cruiseId, UUID.fromString(pkg.path("id").asText()), stdCab, dlxCab,
                shipId, verId, assetId, sha256, glbBytes, coOnboardId, coShoreId, onboardWindowId,
                svcSup, menuId, posDeviceId, posPlacementId, ops2, sm);
    }

    private static String extractTokenAfter(String body, String prefix) {
        int idx = body.indexOf(prefix);
        assertThat(idx).isGreaterThanOrEqualTo(0);
        String tail = body.substring(idx + prefix.length()).trim();
        int end = tail.indexOf('\n');
        return (end >= 0 ? tail.substring(0, end) : tail).trim();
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
        String username = "p42-" + id;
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

    private HttpResponse<byte[]> sendRawBytes(String method, String path, Actor actor) {
        try {
            var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(25));
            if (actor != null) b.header("Authorization", "Bearer " + actor.jwt());
            b.method(method, HttpRequest.BodyPublishers.noBody());
            return client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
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
                "decks", List.of(
                        Map.of("code", "D1", "name", "Main Deck", "ordinal", 1),
                        Map.of("code", "D2", "name", "Sky Deck", "ordinal", 2)),
                "areas", List.of(
                        Map.of("code", "HALL", "deckCode", "D1", "name", "Main Hall",
                                "areaType", "ACTIVITY_SPACE", "capacity", 40, "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "SPA_LOUNGE", "deckCode", "D2", "name", "Sky Lounge",
                                "areaType", "SERVICE", "capacity", 30, "geometry", Map.of("worldMatrix", IDENTITY))));
    }
}
