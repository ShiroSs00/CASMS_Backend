package com.casms.payment.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.request.SepayCheckoutRequest;
import com.casms.payment.dto.response.SepayCheckoutResponse;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.enums.PaymentType;
import com.casms.payment.repository.PaymentRepository;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(properties = {
    "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
    "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
    "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:}",
    "casms.booking-email.enabled=false", "casms.payment.sepay.enabled=true",
    "jwt.secret=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
})
class Bp04Bp08CheckoutPostgresTest {
    @Autowired SepayService service;
    @Autowired BookingRepository bookings;
    @Autowired UserRepository users;
    @Autowired ShipRepository ships;
    @Autowired PortRepository ports;
    @Autowired CruiseRepository cruises;
    @Autowired com.casms.payment.repository.InstallmentRepository installments;
    @SpyBean PaymentRepository payments;
    User owner;
    Cruise cruise;

    @BeforeEach void fixture() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        owner = new User(); owner.setUsername("bp04-" + tag); owner.setEmail(tag + "@example.test");
        owner.setPasswordHash("synthetic-test-only"); owner.setStatus(UserStatus.ACTIVE);
        owner.setRoles(Set.of(Role.PASSENGER)); owner = users.save(owner);
        Port port = new Port(); port.setPortCode("BP-" + tag); port.setPortName("QA Port");
        port.setCountryCode("VN"); port.setTimeZoneId("Asia/Ho_Chi_Minh"); port.setStatus(PortStatus.ACTIVE);
        port = ports.save(port);
        Ship ship = new Ship(); ship.setShipCode("BP-" + tag); ship.setShipName("QA Ship");
        ship.setTotalCapacity(100); ship.setTotalDecks(2); ship.setStatus(ShipStatus.READY); ship = ships.save(ship);
        cruise = new Cruise(); cruise.setCruiseCode("BP-" + tag); cruise.setCruiseName("QA Checkout");
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS); cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setShip(ship); cruise.setDeparturePort(port); cruise.setReturnPort(port);
        cruise.setDepartureDatetime(Instant.now().plusSeconds(864000));
        cruise.setReturnDatetime(Instant.now().plusSeconds(1000000)); cruise = cruises.save(cruise);
    }
    @AfterEach void clearSpy() { reset(payments); }

    Booking booking() {
        Booking b = new Booking(); b.setBookingReference("BP04-" + UUID.randomUUID().toString().substring(0,8));
        b.setCruise(cruise); b.setBookedByUser(owner); b.setBookingStatus(BookingStatus.Draft);
        b.setCreatedAt(Instant.now()); b.setHoldExpiresAt(Instant.now().plusSeconds(3600));
        b.setCurrency("VND"); b.setAgreedFareAmount(new BigDecimal("1000000"));
        b.setRequiredDepositAmount(new BigDecimal("300000")); return bookings.save(b);
    }
    SepayCheckoutRequest request(Booking b, String key) {
        SepayCheckoutRequest r = new SepayCheckoutRequest(); r.setBookingId(b.getBookingId());
        r.setPaymentType(PaymentType.FULL); r.setCurrency("VND"); r.setPaymentChannel("VIETQR");
        r.setIdempotencyKey(key); return r;
    }
    List<Object> race(SepayCheckoutRequest a, SepayCheckoutRequest b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> results = new ArrayList<>();
            for (var request : List.of(a,b)) results.add(pool.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                try { return service.createCheckout(request, owner.getUserId(), false); }
                catch (BusinessException error) {
                    assertEquals("IDEMPOTENCY_KEY_CONFLICT", error.getCode());
                    return error;
                }
            }));
            start.countDown();
            return List.of(results.get(0).get(30, TimeUnit.SECONDS), results.get(1).get(30, TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }
    @Test void concurrentTabsReturnOneActiveQr() throws Exception {
        Booking b = booking();
        var result = race(request(b, "A-" + b.getBookingId()), request(b,"B-" + b.getBookingId()));
        assertTrue(result.stream().allMatch(SepayCheckoutResponse.class::isInstance));
        assertEquals(((SepayCheckoutResponse)result.get(0)).getPaymentId(), ((SepayCheckoutResponse)result.get(1)).getPaymentId());
        assertEquals(1, payments.findActivePendingSepayVietQrForBooking(b.getBookingId()).size());
    }
    @Test void crossBookingKeyRaceRollsBackBeforeScopedRecovery() throws Exception {
        Booking a = booking(), b = booking(); String key = "RACE-" + UUID.randomUUID();
        CyclicBarrier bothAbsent = new CyclicBarrier(2); AtomicInteger lookups = new AtomicInteger();
        doAnswer(call -> {
            if (lookups.incrementAndGet() <= 2) {
                bothAbsent.await(10, TimeUnit.SECONDS);
                return Optional.empty();
            }
            return payments.findAll().stream().filter(p -> key.equals(p.getIdempotencyKey())).findFirst();
        }).when(payments).findByIdempotencyKey(key);
        var results = race(request(a,key), request(b,key));
        assertEquals(1, results.stream().filter(SepayCheckoutResponse.class::isInstance).count());
        assertEquals(1, results.stream().filter(BusinessException.class::isInstance).count());
        assertNotNull(payments.findByIdempotencyKey(key).orElseThrow().getBooking());
        assertEquals(1, payments.findByBooking_BookingId(a.getBookingId()).size()
                + payments.findByBooking_BookingId(b.getBookingId()).size());
    }
    @Test void optionsUseOriginalCurrencyAndCancelledIsNotFullyPaid() {
        Booking b = booking();
        var options = service.getPaymentOptions(b.getBookingId(), owner.getUserId(), false);
        assertEquals("VND", options.getCurrency());
        assertEquals(0, b.getAgreedFareAmount().compareTo(options.getAgreedFareAmount()));
        assertEquals(0, b.getAgreedFareAmount().compareTo(options.getOutstandingBalance()));
        assertEquals(0, b.getAgreedFareAmount().compareTo(options.getCollectibleOutstanding()));
        var qr = service.createCheckout(request(b,"C-" + b.getBookingId()), owner.getUserId(), false);
        b.setBookingStatus(BookingStatus.Cancelled); b.setCancelledAt(Instant.now()); bookings.save(b);
        options = service.getPaymentOptions(b.getBookingId(), owner.getUserId(), false);
        assertFalse(options.isFullyPaid()); assertFalse(options.isVietQrEligible());
        assertEquals(0, options.getCollectibleOutstanding().signum());
        assertFalse(service.getPaymentStatus(qr.getPaymentId(), owner.getUserId(), false).isFullyPaid());
    }
    @Test void unverifiedLegacyCollectionReducesPayableOptionsAndCheckoutWithoutMarkingFullyPaid() {
        Booking b = booking();
        Payment historical = new Payment(); historical.setBooking(b);
        historical.setOperationType(com.casms.payment.enums.PaymentOperationType.Collect);
        historical.setPaymentMethod(com.casms.payment.enums.PaymentMethod.Cash);
        historical.setStatus(PaymentStatus.Confirmed); historical.setCurrency("VND");
        historical.setRequestedAmount(new BigDecimal("400000"));
        historical.setConfirmedAmount(new BigDecimal("400000")); historical.setRequestedAt(Instant.now());
        historical.setIdempotencyKey("LEGACY-" + UUID.randomUUID());
        payments.saveAndFlush(historical); // Missing historical evidence is not verified settlement.
        var installment = new com.casms.payment.entity.Installment(); installment.setBooking(b);
        installment.setSequenceNo(1); installment.setRequiredAmount(new BigDecimal("1000000"));
        installment.setCurrency("VND"); installment.setStatus(com.casms.payment.enums.InstallmentStatus.Scheduled);
        installment.setDueAt(Instant.now().plusSeconds(1800));
        installment.setInstallmentType(com.casms.payment.enums.InstallmentType.FinalFare); installments.save(installment);
        var options = service.getPaymentOptions(b.getBookingId(), owner.getUserId(), false);
        assertFalse(options.isFullyPaid());
        assertEquals(0, new BigDecimal("1000000").compareTo(options.getOutstandingBalance()));
        assertEquals(0, new BigDecimal("600000").compareTo(options.getCollectibleOutstanding()));
        assertEquals(0, options.getCollectibleOutstanding().compareTo(options.getRecommendedOption().getAmount()));
        var qr = service.createCheckout(request(b,"CAP-" + b.getBookingId()), owner.getUserId(), false);
        assertEquals(0, new BigDecimal("600000").compareTo(qr.getAmountVnd()));
        assertNull(qr.getInstallmentId()); assertNull(qr.getSequenceNo());
    }
}
