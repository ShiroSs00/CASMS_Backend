package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.booking.dto.request.CabinPricePreviewRequest;
import com.casms.booking.dto.request.BookingCancelRequest;
import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.QuoteLineItem;
import com.casms.booking.entity.BookingQuote;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.PaymentPlan;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingQuoteRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.PassengerDocumentType;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.notification.repository.NotificationRepository;
import com.casms.notification.service.BookingEmailService;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.repository.BookingPassengerPackageRepository;
import com.casms.servicepackage.repository.TourPackageRepository;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruisePricingPolicy;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.ItineraryStatus;
import com.casms.ship.enums.PricingPolicyStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruisePricingPolicyRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseTourPackageRepository;
import com.casms.ship.repository.ItineraryRepository;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.trip.repository.IdempotencyRecordRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import com.casms.notification.service.NotificationService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.BeanUtils;

@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    @Mock private BookingRepository bookingRepository;
    @Mock private BookingPassengerRepository bookingPassengerRepository;
    @Mock private CabinAssignmentRepository cabinAssignmentRepository;
    @Mock private BookingContractRepository bookingContractRepository;
    @Mock private CruiseRepository cruiseRepository;
    @Mock private CabinRepository cabinRepository;
    @Mock private PassengerRepository passengerRepository;
    @Mock private TourPackageRepository tourPackageRepository;
    @Mock private BookingPassengerPackageRepository bookingPassengerPackageRepository;
    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private InstallmentRepository installmentRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private RefundRepository refundRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private NotificationService notificationService;
    @Mock private BookingEmailService bookingEmailService;
    @Mock private IdempotencyRecordRepository idempotencyRecordRepository;
    @Mock private BusinessCodeGenerator businessCodeGenerator;
    @Mock private CruiseTourPackageRepository cruiseTourPackageRepository;
    @Mock private ItineraryRepository itineraryRepository;
    @Mock private CruisePricingPolicyRepository cruisePricingPolicyRepository;
    @Mock private BookingQuoteRepository bookingQuoteRepository;
    @Mock private CruiseMainflowService mainflow;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks private BookingService bookingService;

    private User passengerAccount() {
        User user = new User();
        user.setUserId(UUID.randomUUID());
        user.setRoles(EnumSet.of(Role.PASSENGER));
        user.setStatus(UserStatus.ACTIVE);
        return user;
    }

    private Ship ship;
    private Cruise cruise;
    private Cabin cabin;
    private UUID cruiseId;
    private UUID cabinId;

    @BeforeEach
    void setUp() {
        cruiseId = UUID.randomUUID();
        cabinId = UUID.randomUUID();

        ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        ship.setShipName("Grand Sea Queen");
        ship.setTotalCapacity(500);

        Deck deck = new Deck();
        deck.setDeckId(UUID.randomUUID());
        deck.setDeckNumber(3);
        deck.setDeckName("Deck 3");
        deck.setShip(ship);

        cabin = new Cabin();
        cabin.setCabinId(cabinId);
        cabin.setCabinNumber("C301");
        cabin.setCabinType(CabinType.BALCONY);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        cabin.setShip(ship);
        cabin.setDeck(deck);

        cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-2026-001");
        cruise.setCruiseName("Halong Discovery");
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setOpenedForSaleAt(Instant.now().minus(1, ChronoUnit.DAYS));
        cruise.setDepartureDatetime(Instant.now().plus(30, ChronoUnit.DAYS));
        cruise.setReturnDatetime(Instant.now().plus(33, ChronoUnit.DAYS));
        cruise.setShip(ship);
    }

    @Test
    void availableCabinsShowApprovedRoomPriceWithoutApplyingDeckMultiplier() {
        var type = cabin.getCabinType();
        var approvedAmount = new BigDecimal("3300000");
        cabin.getDeck().setPriceMultiplier(new BigDecimal("1.50"));
        var itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
        when(cruiseRepository.findById(cruiseId)).thenReturn(Optional.of(cruise));
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));
        when(mainflow.usesUnifiedPackages(cruiseId)).thenReturn(true);
        when(mainflow.approvedRoomRates(cruiseId)).thenReturn(java.util.Map.of(
                type, new CruiseMainflowService.ApprovedRoomRate(approvedAmount, 1L)));
        when(cabinRepository.searchAvailable(ship.getShipId(), null, type, null, null))
                .thenReturn(List.of(cabin));

        var result = bookingService.getAvailableCabins(cruiseId, null, type, null);

        assertEquals(1, result.size());
        assertEquals(approvedAmount, result.getFirst().getApprovedRoomPriceVnd());
        assertNull(result.getFirst().getEstimatedPrice());
    }

    @Test
    void cabinPricePreviewChargesEachPrivateRoomOnce() {
        var second = new Cabin();
        second.setCabinId(UUID.randomUUID());
        second.setShip(ship);
        second.setCabinType(CabinType.BALCONY);
        second.setCapacity(2);
        second.setStatus(CabinStatus.AVAILABLE);
        var amount = new BigDecimal("3300000");
        var itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
        when(cruiseRepository.findById(cruiseId)).thenReturn(Optional.of(cruise));
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));
        when(mainflow.usesUnifiedPackages(cruiseId)).thenReturn(true);
        when(mainflow.approvedRoomRates(cruiseId)).thenReturn(java.util.Map.of(
                CabinType.BALCONY, new CruiseMainflowService.ApprovedRoomRate(amount, 7L)));
        when(cabinRepository.findAllById(any())).thenReturn(List.of(cabin,second));
        var first = new CabinPricePreviewRequest.Room(cabinId,2);
        var other = new CabinPricePreviewRequest.Room(second.getCabinId(),1);

        var result = bookingService.previewCabinPrices(new CabinPricePreviewRequest(cruiseId,List.of(first,other)),null);
        assertEquals(7L,result.approvedRevision());
        assertEquals(new BigDecimal("6600000"),result.roomSubtotalVnd());
        assertEquals(List.of(amount,amount),result.rooms().stream().map(room -> room.roomAmountVnd()).toList());

        var duplicate = new CabinPricePreviewRequest(cruiseId,List.of(first,first));
        assertEquals("CABIN_ROOM_DUPLICATE",assertThrows(BusinessException.class,
                () -> bookingService.previewCabinPrices(duplicate,null)).getCode());
        when(cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(cabinId,cruiseId)).thenReturn(1L);
        var occupied = new CabinPricePreviewRequest(cruiseId,List.of(first));
        assertEquals("CABIN_ROOM_UNAVAILABLE",assertThrows(BusinessException.class,
                () -> bookingService.previewCabinPrices(occupied,null)).getCode());
    }

    @Test
    @DisplayName("Tra cứu booking công khai bắt buộc có email hoặc số điện thoại")
    void lookupBooking_requiresContactCredential() {
        BusinessException ex =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.lookupBooking("BK-PRIVATE", " ", null));

        assertEquals("LOOKUP_CREDENTIAL_REQUIRED", ex.getCode());
        verify(bookingRepository, never()).findByBookingReference(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"same", "omitted", "differentName", "differentDocument"})
    @DisplayName("Đặt tour thành công cho khách vãng lai và tự động cấp tài khoản theo email")
    void createBooking_guestSuccess(String nextTripIdentity) {
        when(businessCodeGenerator.next("BK")).thenReturn("BK-0001", "BK-0002");
        BookingCreateRequest request = new BookingCreateRequest();
        request.setCruiseId(cruiseId);
        request.setPaymentPlan(PaymentPlan.DEPOSIT);

        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Nguyen Van A");
        p.setDateOfBirth(LocalDate.of(1990, 1, 1));
        p.setDocumentType(PassengerDocumentType.Passport);
        p.setDocumentNumber("TEST123");
        p.setEmail("nguyenvana@example.com");
        p.setPhoneNumber("+84912345678");
        p.setCabinId(cabinId);
        request.setPassengers(List.of(p));

        QuoteLineItem lineItem =
                QuoteLineItem.builder()
                        .cabinId(cabinId)
                        .cabinNumber("C301")
                        .cabinType(CabinType.BALCONY)
                        .cabinPrice(new BigDecimal("450.00"))
                        .itemTotal(new BigDecimal("450.00"))
                        .build();

        UUID quoteId = UUID.randomUUID();
        BookingQuote quote = new BookingQuote();
        quote.setQuoteId(quoteId);
        quote.setCruise(cruise);
        quote.setStatus("ACTIVE");
        quote.setExpiresAt(Instant.now().plusSeconds(3600));
        quote.setPolicyVersion("PRC-2026.10-V1");
        quote.setTotalAmount(new BigDecimal("522.50"));
        quote.setDepositAmount(new BigDecimal("156.75"));
        quote.setPaymentPlan(PaymentPlan.DEPOSIT);
        quote.setFinalPaymentDueAt(Instant.now().plus(14, ChronoUnit.DAYS));
        quote.setCurrency("USD");
        quote.setGuestToken("guest-token-123");
        try {
            quote.setQuotePayloadJson(objectMapper.writeValueAsString(List.of(lineItem)));
        } catch (Exception ignored) {}

        when(bookingQuoteRepository.findById(quoteId)).thenReturn(Optional.of(quote));
        request.setQuoteId(quoteId);
        request.setQuoteGuestToken("guest-token-123");

        when(userRepository.findByNormalizedEmail("nguyenvana@example.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(any())).thenReturn("hashed_pass");
        User savedUser = new User();
        savedUser.setUserId(UUID.randomUUID());
        savedUser.setUsername("nguyenvana");
        savedUser.setEmail("nguyenvana@example.com");
        when(userRepository.save(any(User.class))).thenReturn(savedUser);

        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));
        when(bookingPassengerRepository.countActivePassengersByCruiseId(cruiseId)).thenReturn(10L);
        when(cabinRepository.findByIdForUpdate(cabinId)).thenReturn(Optional.of(cabin));
        when(cabinRepository.sumCapacityByShipIdAndCabinType(any(), any())).thenReturn(50L);
        when(cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(cabinId, cruiseId))
                .thenReturn(0L);

        CruisePricingPolicy policy = new CruisePricingPolicy();
        policy.setPricingPolicyId(UUID.randomUUID());
        policy.setCruise(cruise);
        policy.setStatus(PricingPolicyStatus.APPROVED);
        policy.setPolicyVersion("PRC-2026.10-V1");
        policy.setBalconyBaseFare(new BigDecimal("450.00"));
        policy.setInteriorBaseFare(new BigDecimal("300.00"));
        policy.setOceanViewBaseFare(new BigDecimal("350.00"));
        policy.setSuiteBaseFare(new BigDecimal("650.00"));
        policy.setTaxRate(new BigDecimal("0.1000"));
        policy.setPortFeePerPassenger(new BigDecimal("25.00"));
        policy.setDepositPercentage(new BigDecimal("0.3000"));
        policy.setFinalPaymentDueDays(14);
        when(cruisePricingPolicyRepository.findByCruise_CruiseId(cruiseId))
                .thenReturn(Optional.of(policy));

        when(bookingRepository.save(any(Booking.class)))
                .thenAnswer(
                        i -> {
                            Booking b = i.getArgument(0);
                            if (b.getBookingId() == null) b.setBookingId(UUID.randomUUID());
                            return b;
                        });

        when(passengerRepository.save(any(Passenger.class))).thenAnswer(invocation -> {
            Passenger saved = invocation.getArgument(0);
            if (saved.getPassengerId() == null) saved.setPassengerId(UUID.randomUUID());
            return saved;
        });
        when(bookingPassengerRepository.save(any(BookingPassenger.class))).thenAnswer(invocation -> {
            BookingPassenger saved = invocation.getArgument(0);
            saved.setBookingPassengerId(UUID.randomUUID());
            return saved;
        });

        BookingDetailResponse response = bookingService.createBooking(request, null);

        assertNotNull(response);
        assertEquals(BookingStatus.Draft, response.getBookingStatus());
        assertNotNull(response.getBookingReference());
        verify(notificationService, atLeastOnce()).notifyUser(any(), any(), any(), any(), any());
        verify(bookingContractRepository).save(any());

        var profiles = ArgumentCaptor.forClass(Passenger.class);
        verify(passengerRepository).save(profiles.capture());
        Passenger firstProfile = profiles.getValue();
        savedUser.setRoles(EnumSet.of(Role.PASSENGER));
        savedUser.setStatus(UserStatus.ACTIVE);
        when(userRepository.findByNormalizedEmail("nguyenvana@example.com")).thenReturn(Optional.of(savedUser));
        when(passengerRepository.findByUser_UserId(savedUser.getUserId())).thenReturn(Optional.of(firstProfile));
        BookingQuote nextQuote = new BookingQuote();
        BeanUtils.copyProperties(quote, nextQuote);
        nextQuote.setQuoteId(UUID.randomUUID()); nextQuote.setStatus("ACTIVE");
        when(bookingQuoteRepository.findById(nextQuote.getQuoteId())).thenReturn(Optional.of(nextQuote));
        request.setQuoteId(nextQuote.getQuoteId());
        if ("omitted".equals(nextTripIdentity)) {
            p.setDateOfBirth(null);
            p.setDocumentType(null);
            p.setDocumentNumber(null);
        }
        if ("same".equals(nextTripIdentity) || "omitted".equals(nextTripIdentity)) {
            BookingDetailResponse second = bookingService.createBooking(request, null);
            assertNotEquals(response.getBookingId(), second.getBookingId());
            var memberships = ArgumentCaptor.forClass(BookingPassenger.class);
            verify(bookingPassengerRepository, times(2)).save(memberships.capture());
            assertSame(firstProfile, memberships.getAllValues().get(1).getPassenger());
            assertNotEquals(memberships.getAllValues().get(0).getBookingPassengerId(),
                    memberships.getAllValues().get(1).getBookingPassengerId());
            assertSame(firstProfile.getUser(), savedUser);
            assertEquals(LocalDate.of(1990, 1, 1), firstProfile.getDateOfBirth());
            assertEquals("TEST123", firstProfile.getDocumentNumberProtected());
        } else {
            if ("differentName".equals(nextTripIdentity)) {
                p.setFullName("Another Person");
            } else {
                p.setDocumentNumber("TEST456");
            }
            assertEquals("PASSENGER_IDENTITY_MISMATCH", assertThrows(BusinessException.class,
                    () -> bookingService.createBooking(request, null)).getCode());
            assertEquals("Nguyen Van A", firstProfile.getFullName());
        }
        verify(bookingEmailService, times(1)).markProvisioned(savedUser);
    }

    @Test
    @DisplayName("Chặn đặt tour khi khách vãng lai không cung cấp email liên hệ")
    void createBooking_missingPrimaryEmail_throwsException() {
        BookingCreateRequest request = new BookingCreateRequest();
        request.setCruiseId(cruiseId);

        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Nguyen Van A");
        p.setEmail(""); // Empty email
        p.setCabinId(cabinId);
        request.setPassengers(List.of(p));

        BusinessException ex =
                assertThrows(
                        BusinessException.class, () -> bookingService.createBooking(request, null));
        assertEquals("PRIMARY_EMAIL_REQUIRED", ex.getCode());
    }

    @Test
    @DisplayName("Chặn đặt tour khi có 2 hành khách trùng số giấy tờ trong cùng 1 đơn")
    void createBooking_duplicatePassengerDocument_throwsException() {
        BookingCreateRequest request = new BookingCreateRequest();
        request.setCruiseId(cruiseId);

        PassengerBookingItemRequest p1 = new PassengerBookingItemRequest();
        p1.setFullName("Nguyen Van A");
        p1.setEmail("a@example.com");
        p1.setDocumentType(PassengerDocumentType.Passport);
        p1.setDocumentNumber("B1234567");
        p1.setCabinId(cabinId);

        PassengerBookingItemRequest p2 = new PassengerBookingItemRequest();
        p2.setFullName("Nguyen Van B");
        p2.setEmail("b@example.com");
        p2.setDocumentType(PassengerDocumentType.Passport);
        p2.setDocumentNumber("B1234567"); // Duplicate document number
        p2.setCabinId(cabinId);

        request.setPassengers(List.of(p1, p2));

        BusinessException ex =
                assertThrows(
                        BusinessException.class, () -> bookingService.createBooking(request, null));
        assertEquals("DUPLICATE_PASSENGER_DOCUMENT", ex.getCode());
    }

    @Test
    @DisplayName("Chặn đặt tour khi sức chứa phòng tự chọn không đủ")
    void createBooking_cabinOvercapacity_throwsException() {
        BookingCreateRequest request = new BookingCreateRequest();
        request.setCruiseId(cruiseId);

        PassengerBookingItemRequest p1 = new PassengerBookingItemRequest();
        p1.setFullName("Nguyen Van A");
        p1.setEmail("a@example.com");
        p1.setCabinId(cabinId);

        PassengerBookingItemRequest p2 = new PassengerBookingItemRequest();
        p2.setFullName("Nguyen Van B");
        p2.setEmail("b@example.com");
        p2.setCabinId(cabinId);

        PassengerBookingItemRequest p3 = new PassengerBookingItemRequest();
        p3.setFullName("Nguyen Van C");
        p3.setEmail("c@example.com");
        p3.setCabinId(cabinId);

        request.setPassengers(List.of(p1, p2, p3)); // 3 passengers, but cabin capacity is only 2

        when(userRepository.findByNormalizedEmail("a@example.com")).thenReturn(Optional.of(passengerAccount()));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));
        when(bookingPassengerRepository.countActivePassengersByCruiseId(cruiseId)).thenReturn(0L);
        when(cabinRepository.findByIdForUpdate(cabinId)).thenReturn(Optional.of(cabin));
        when(cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(cabinId, cruiseId))
                .thenReturn(0L);

        BusinessException ex =
                assertThrows(
                        BusinessException.class, () -> bookingService.createBooking(request, null));
        assertEquals("CABIN_OVERCAPACITY", ex.getCode());
    }

    @Test
    @DisplayName(
            "Chặn đặt tour khi chuyến đi chưa mở bán thương mại (Itinerary APPROVED nhưng chưa"
                + " OPEN_FOR_SALE)")
    void createBooking_cruiseNotOpenForSale_throwsException() {
        BookingCreateRequest request = new BookingCreateRequest();
        request.setCruiseId(cruiseId);
        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Nguyen Van A");
        p.setEmail("a@example.com");
        p.setCabinId(cabinId);
        request.setPassengers(List.of(p));

        when(userRepository.findByNormalizedEmail("a@example.com")).thenReturn(Optional.of(passengerAccount()));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.APPROVED);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));

        BusinessException ex =
                assertThrows(
                        BusinessException.class, () -> bookingService.createBooking(request, null));
        assertEquals("CRUISE_NOT_OPEN_FOR_SALE", ex.getCode());
    }

    @Test
    @DisplayName("Chặn đặt tour khi chuyến đi đang tạm dừng mở bán (SALE_SUSPENDED)")
    void createBooking_cruiseSuspended_throwsException() {
        BookingCreateRequest request = new BookingCreateRequest();
        request.setCruiseId(cruiseId);
        PassengerBookingItemRequest p = new PassengerBookingItemRequest();
        p.setFullName("Nguyen Van A");
        p.setEmail("a@example.com");
        p.setCabinId(cabinId);
        request.setPassengers(List.of(p));

        when(userRepository.findByNormalizedEmail("a@example.com")).thenReturn(Optional.of(passengerAccount()));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.SUSPENDED);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));

        BusinessException ex =
                assertThrows(
                        BusinessException.class, () -> bookingService.createBooking(request, null));
        assertEquals("SALE_SUSPENDED", ex.getCode());
    }

    @Test
    @DisplayName("Chặn xác nhận booking khi chuyến đi đã bị hủy (CRUISE_CANCELLED)")
    void confirmBooking_cruiseCancelled_throwsException() {
        UUID bookingId = UUID.randomUUID();
        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(UUID.randomUUID());
        doReturn(List.of(new SimpleGrantedAuthority("BOOKING_CONFIRM")))
                .when(principal)
                .getAuthorities();

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setCruise(cruise);
        booking.setCurrency("USD");
        booking.setRequiredDepositAmount(BigDecimal.valueOf(100));

        BookingContract contract = new BookingContract();
        contract.setStatus(BookingContractStatus.Accepted);

        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(bookingContractRepository.findByBookingBookingId(bookingId))
                .thenReturn(Optional.of(contract));

        Cruise cancelledCruise = new Cruise();
        cancelledCruise.setCruiseId(cruiseId);
        cancelledCruise.setStatus(CruiseStatus.CANCELLED);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cancelledCruise));

        BusinessException ex =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.confirm(bookingId, principal));
        assertEquals("CRUISE_CANCELLED", ex.getCode());
    }

    @Test
    @DisplayName("Hủy đặt chỗ giải phóng phòng thành công")
    void cancelBooking_success() {
        UUID bookingId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        User bookedUser = new User();
        bookedUser.setUserId(userId);

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setAgreedFareAmount(new BigDecimal("100"));
        booking.setBookedByUser(bookedUser);
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setCruise(cruise);

        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(bookingPassengerRepository.findByBookingBookingId(bookingId)).thenReturn(List.of());
        when(bookingRepository.save(any(Booking.class))).thenAnswer(i -> i.getArgument(0));

        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(userId);
        when(principal.getAuthorities()).thenReturn(List.of());

        BookingCancelRequest cancelReq = new BookingCancelRequest();
        cancelReq.setReason("Bận việc cá nhân");

        BookingDetailResponse response = bookingService.cancel(bookingId, cancelReq, principal);

        assertEquals(BookingStatus.Cancelled, response.getBookingStatus());
        assertEquals("Bận việc cá nhân", response.getCancellationReason());
    }

    @Test
    @DisplayName("Hành khách có BOOKING_CREATE không thể xác nhận booking")
    void confirmBooking_passengerPermissionDenied() {
        UUID bookingId = UUID.randomUUID();
        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(UUID.randomUUID());
        doReturn(List.of(new SimpleGrantedAuthority("BOOKING_CREATE")))
                .when(principal)
                .getAuthorities();

        BusinessException ex =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.confirm(bookingId, principal));

        assertEquals("BOOKING_CONFIRM_FORBIDDEN", ex.getCode());
        verify(bookingRepository, never()).findByIdForUpdate(any());
    }

    @Test
    @DisplayName("Giao dịch thanh toán thất bại không được tính là tiền đã thu")
    void confirmBooking_failedPaymentIsRejected() {
        UUID bookingId = UUID.randomUUID();
        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setRequiredDepositAmount(new BigDecimal("100.00"));
        booking.setCurrency("USD");
        booking.setCruise(cruise);
        BookingContract contract = new BookingContract();
        contract.setStatus(BookingContractStatus.Accepted);

        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(UUID.randomUUID());
        doReturn(List.of(new SimpleGrantedAuthority("BOOKING_CONFIRM")))
                .when(principal)
                .getAuthorities();
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(bookingContractRepository.findByBookingBookingId(bookingId))
                .thenReturn(Optional.of(contract));
        when(cruiseRepository.findByIdForUpdate(cruise.getCruiseId()))
                .thenReturn(Optional.of(cruise));
        Payment failedPayment = new Payment();
        failedPayment.setStatus(PaymentStatus.Failed);
        failedPayment.setOperationType(PaymentOperationType.Collect);
        failedPayment.setPaymentMethod(PaymentMethod.Cash);
        failedPayment.setConfirmedAmount(new BigDecimal("100.00"));
        failedPayment.setConfirmedAt(Instant.now());
        failedPayment.setCurrency("USD");
        failedPayment.setInternalReceiptReference("receipt-failed");
        when(paymentRepository.findForBooking(bookingId)).thenReturn(List.of(failedPayment));

        BusinessException ex =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.confirm(bookingId, principal));

        assertEquals("BOOKING_DEPOSIT_NOT_PAID", ex.getCode());
        assertEquals(BookingStatus.Draft, booking.getBookingStatus());
        verify(bookingRepository, never()).save(booking);
    }

    @Test
    @DisplayName("Giao dịch đã xác nhận gắn trực tiếp với booking được tính vào khoản cọc")
    void confirmBooking_verifiedDirectBookingPaymentIsAccepted() {
        UUID bookingId = UUID.randomUUID();
        User owner = new User();
        owner.setUserId(UUID.randomUUID());
        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingReference("BK-0001");
        booking.setBookedByUser(owner);
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setRequiredDepositAmount(new BigDecimal("100.00"));
        booking.setAgreedFareAmount(new BigDecimal("300.00"));
        booking.setCurrency("USD");
        booking.setCruise(cruise);
        BookingContract contract = new BookingContract();
        contract.setStatus(BookingContractStatus.Accepted);

        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(UUID.randomUUID());
        doReturn(List.of(new SimpleGrantedAuthority("BOOKING_CONFIRM")))
                .when(principal)
                .getAuthorities();
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(bookingContractRepository.findByBookingBookingId(bookingId))
                .thenReturn(Optional.of(contract));
        when(cruiseRepository.findByIdForUpdate(cruise.getCruiseId()))
                .thenReturn(Optional.of(cruise));
        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setOperationType(PaymentOperationType.Collect);
        payment.setPaymentMethod(PaymentMethod.Cash);
        payment.setStatus(PaymentStatus.Confirmed);
        payment.setConfirmedAmount(new BigDecimal("100.00"));
        payment.setConfirmedAt(Instant.now());
        payment.setInternalReceiptReference("receipt-1");
        payment.setCurrency("USD");
        when(paymentRepository.findForBooking(bookingId)).thenReturn(List.of(payment));
        when(refundRepository.findForBooking(bookingId)).thenReturn(List.of());
        when(bookingRepository.save(any(Booking.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        BookingDetailResponse response = bookingService.confirm(bookingId, principal);

        assertEquals(BookingStatus.Confirmed, response.getBookingStatus());
        verify(bookingRepository).save(booking);
    }

    @Test
    @DisplayName("Lịch đặt sát ngày chỉ được chấp nhận khi các hạn thanh toán còn theo thứ tự")
    void paymentSchedule_nearDepartureIsValidated() {
        Instant createdAt = Instant.parse("2026-10-22T00:00:00Z");
        for (int days : new int[] {1, 3, 7, 14, 30, 60}) {
            Instant departure = createdAt.plus(days, ChronoUnit.DAYS);
            Instant finalDue = departure.minus(7, ChronoUnit.DAYS);
            if (finalDue.isBefore(createdAt)) finalDue = createdAt;
            Instant validatedFinalDue = finalDue;
            boolean supported = days >= 14;

            if (supported) {
                assertDoesNotThrow(
                        () ->
                                bookingService.validatePaymentSchedule(
                                        PaymentPlan.DEPOSIT,
                                        createdAt,
                                        validatedFinalDue,
                                        departure),
                        "DEPOSIT at " + days + " days");
                assertDoesNotThrow(
                        () ->
                                bookingService.validatePaymentSchedule(
                                        PaymentPlan.STAGES,
                                        createdAt,
                                        validatedFinalDue,
                                        departure),
                        "STAGES at " + days + " days");
            } else {
                assertThrows(
                        BusinessException.class,
                        () ->
                                bookingService.validatePaymentSchedule(
                                        PaymentPlan.DEPOSIT,
                                        createdAt,
                                        validatedFinalDue,
                                        departure),
                        "DEPOSIT at " + days + " days");
                assertThrows(
                        BusinessException.class,
                        () ->
                                bookingService.validatePaymentSchedule(
                                        PaymentPlan.STAGES,
                                        createdAt,
                                        validatedFinalDue,
                                        departure),
                        "STAGES at " + days + " days");
            }
        }

        Instant exactlyThirtyMinutes = createdAt.plus(30, ChronoUnit.MINUTES);
        assertThrows(
                BusinessException.class,
                () ->
                        bookingService.validatePaymentSchedule(
                                PaymentPlan.FULL, createdAt, createdAt, exactlyThirtyMinutes));
        assertThrows(
                BusinessException.class,
                () ->
                        bookingService.validatePaymentSchedule(
                                PaymentPlan.FULL,
                                createdAt,
                                createdAt,
                                createdAt.minus(1, ChronoUnit.DAYS)));
        Instant nineDays = createdAt.plus(9, ChronoUnit.DAYS);
        assertDoesNotThrow(
                () ->
                        bookingService.validatePaymentSchedule(
                                PaymentPlan.DEPOSIT,
                                createdAt,
                                nineDays.minus(7, ChronoUnit.DAYS),
                                nineDays));
    }

    @Test
    @DisplayName("In bảng hợp đồng trích xuất trực tiếp từ dữ liệu hành khách đã lưu")
    void generateContractHtml_success() {
        UUID testBookingId = UUID.randomUUID();
        User owner = new User();
        owner.setUserId(UUID.randomUUID());
        owner.setUsername("testuser");
        owner.setEmail("testuser@example.com");

        Cruise testCruise = new Cruise();
        testCruise.setCruiseId(UUID.randomUUID());
        testCruise.setCruiseCode("CR-2026-TEST");
        testCruise.setCruiseName("Hành trình Hạ Long Kỳ Quan");
        Ship testShip = new Ship();
        testShip.setShipName("CASMS Diamond");
        testCruise.setShip(testShip);
        testCruise.setDepartureDatetime(Instant.now().plus(10, ChronoUnit.DAYS));
        testCruise.setReturnDatetime(Instant.now().plus(13, ChronoUnit.DAYS));

        Booking booking = new Booking();
        booking.setBookingId(testBookingId);
        booking.setBookingReference("BK-TEST-PRINT");
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setBookedByUser(owner);
        booking.setCruise(testCruise);
        booking.setAgreedFareAmount(new BigDecimal("15000000"));
        booking.setCurrency("VND");
        booking.setRequiredDepositAmount(new BigDecimal("4500000"));

        BookingContract contract = new BookingContract();
        contract.setContractReference("CTR-BK-TEST-PRINT");
        contract.setStatus(BookingContractStatus.Draft);

        Passenger passenger = new Passenger();
        passenger.setFullName("Nguyễn Văn A");
        passenger.setDateOfBirth(LocalDate.of(1992, 5, 20));
        passenger.setNationality("VNM");
        passenger.setDocumentType(PassengerDocumentType.NationalID);
        passenger.setDocumentNumberProtected("001201009999");
        passenger.setEmail("nguyenvana@gmail.com");
        passenger.setPhoneNumber("0987654321");

        BookingPassenger bp = new BookingPassenger();
        bp.setBookingPassengerId(UUID.randomUUID());
        bp.setBooking(booking);
        bp.setPassenger(passenger);
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        bp.setRequestedCabinCategory("BALCONY");

        when(bookingRepository.findById(testBookingId)).thenReturn(Optional.of(booking));
        when(bookingContractRepository.findByBookingBookingId(testBookingId))
                .thenReturn(Optional.of(contract));
        when(bookingPassengerRepository.findByBookingBookingId(testBookingId))
                .thenReturn(List.of(bp));
        when(bookingPassengerPackageRepository.findByBookingPassengerBookingBookingId(testBookingId))
                .thenReturn(Collections.emptyList());
        when(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                        bp.getBookingPassengerId()))
                .thenReturn(Optional.empty());
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(testBookingId))
                .thenReturn(Collections.emptyList());

        CasmsPrincipal principal = mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(owner.getUserId());

        String html = bookingService.generateContractHtml(testBookingId, principal);

        assertNotNull(html);
        assertTrue(html.contains("HỢP ĐỒNG DỊCH VỤ VẬN CHUYỂN HÀNH KHÁCH ĐƯỜNG BIỂN"));
        assertTrue(html.contains("BK-TEST-PRINT"));
        assertTrue(html.contains("CTR-BK-TEST-PRINT"));
        assertTrue(html.contains("Nguyễn Văn A"));
        assertTrue(html.contains("001201009999"));
        assertTrue(html.contains("nguyenvana@gmail.com"));
        assertTrue(html.contains("Hành trình Hạ Long Kỳ Quan"));
        assertTrue(html.contains("CASMS Diamond"));
    }
}
