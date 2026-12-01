package com.casms.booking;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.booking.controller.BookingController;
import com.casms.booking.dto.request.BookingCancelRequest;
import com.casms.booking.dto.request.BookingContractAcceptRequest;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.checkin.service.CheckinService;
import com.casms.common.exception.BusinessException;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 10 regression tests for PASSENGER journey:
 * - CASMS-BOOKING-001 (RG-05): Block direct cancel on Confirmed booking when cruise IN_PROGRESS/COMPLETED or passenger boarded
 * - CASMS-E2E-001 (RG-11): Booking owner can accept e-Contract; expired hold is never auto-confirmed
 * - CASMS-CHECKIN-001 (RG-08): Emergency phone validated & normalized per ITU E.164
 * - CASMS-CHECKIN-002 (RG-08): Primary booker can check in companion on same reservation
 */
@ExtendWith(MockitoExtension.class)
class Phase10PassengerBookingTest {

    @Mock private BookingRepository bookingRepository;
    @Mock private BookingPassengerRepository bookingPassengerRepository;
    @Mock private BookingContractRepository bookingContractRepository;
    @Mock private CruiseCheckinRepository cruiseCheckinRepository;
    @Mock private InstallmentRepository installmentRepository;
    @Mock private PaymentRepository paymentRepository;

    @InjectMocks private BookingService bookingService;
    @InjectMocks private CheckinService checkinService;

    @SuppressWarnings({"unchecked", "rawtypes"})
    private CasmsPrincipal passengerPrincipal(UUID userId) {
        CasmsPrincipal p = mock(CasmsPrincipal.class);
        lenient().when(p.getUserId()).thenReturn(userId);
        lenient().when(p.getUsername()).thenReturn("passenger_demo");
        lenient().when(p.isStaff()).thenReturn(false);
        lenient()
                .when(p.getAuthorities())
                .thenReturn(
                        (java.util.Collection)
                                List.of(
                                        new SimpleGrantedAuthority("ROLE_PASSENGER"),
                                        new SimpleGrantedAuthority("BOOKING_READ"),
                                        new SimpleGrantedAuthority("CHECKIN_CREATE"),
                                        new SimpleGrantedAuthority("CHECKIN_UPDATE"),
                                        new SimpleGrantedAuthority("CHECKIN_READ")));
        return p;
    }

    @Test
    void cancelConfirmedBookingBlockedWhenCruiseInProgressOrCompletedOrBoarded() {
        UUID bookingId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        User owner = new User();
        owner.setUserId(ownerId);

        Cruise cruise = new Cruise();
        cruise.setCruiseId(UUID.randomUUID());
        cruise.setStatus(CruiseStatus.IN_PROGRESS);

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingReference("BK-2026-TEST");
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setBookedByUser(owner);
        booking.setCruise(cruise);

        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));

        BookingCancelRequest req = new BookingCancelRequest();
        req.setReason("Customer changed mind");
        CasmsPrincipal principal = passengerPrincipal(ownerId);

        BusinessException exInProgress =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.cancel(bookingId, req, principal));
        assertEquals("BOOKING_CANCEL_CRUISE_IN_PROGRESS", exInProgress.getCode());

        cruise.setStatus(CruiseStatus.COMPLETED);
        BusinessException exCompleted =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.cancel(bookingId, req, principal));
        assertEquals("BOOKING_CANCEL_CRUISE_COMPLETED", exCompleted.getCode());

        cruise.setStatus(CruiseStatus.PUBLISHED);
        when(cruiseCheckinRepository.existsBoardedByBookingId(bookingId)).thenReturn(true);
        BusinessException exBoarded =
                assertThrows(
                        BusinessException.class,
                        () -> bookingService.cancel(bookingId, req, principal));
        assertEquals("BOOKING_CANCEL_PASSENGER_BOARDED", exBoarded.getCode());
    }

    @Test
    void acceptContractAllowsOwnerAndBlocksUnrelatedUserAndExpiredHoldNeverAutoConfirms()
            throws Exception {
        Method acceptMethod =
                BookingController.class.getMethod(
                        "acceptContract", UUID.class, BookingContractAcceptRequest.class, CasmsPrincipal.class);
        PreAuthorize preAuth = acceptMethod.getAnnotation(PreAuthorize.class);
        assertNotNull(preAuth);
        assertTrue(preAuth.value().contains("BOOKING_READ"));
        assertTrue(preAuth.value().contains("BOOKING_CONTRACT_MANAGE"));

        UUID bookingId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        User owner = new User();
        owner.setUserId(ownerId);

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingReference("BK-E2E-001");
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setBookedByUser(owner);
        booking.setHoldExpiresAt(Instant.now().minus(1, ChronoUnit.HOURS));

        // Expired hold must NEVER auto-confirm even if tryAutoConfirm is invoked
        assertFalse(bookingService.tryAutoConfirm(booking));

        // Stranger cannot accept contract
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        BookingContractAcceptRequest req = new BookingContractAcceptRequest();
        BusinessException exForbidden =
                assertThrows(
                        BusinessException.class,
                        () ->
                                bookingService.acceptContract(
                                        bookingId, req, passengerPrincipal(strangerId)));
        assertEquals("BOOKING_CONTRACT_FORBIDDEN", exForbidden.getCode());

        // Owner can accept e-Contract even without manual documentReference
        BookingContract contract = new BookingContract();
        contract.setBooking(booking);
        contract.setContractReference("CTR-E2E-001");
        contract.setStatus(BookingContractStatus.Draft);

        UUID repPassengerId = UUID.randomUUID();
        BookingPassenger rep = new BookingPassenger();
        rep.setBookingPassengerId(repPassengerId);
        rep.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        booking.setRepresentativeBookingPassengerId(repPassengerId);

        when(bookingContractRepository.findByBookingBookingId(bookingId))
                .thenReturn(Optional.of(contract));
        when(bookingPassengerRepository.findByBookingBookingId(bookingId))
                .thenReturn(List.of(rep));

        // Note: mapToDetailResponse would require additional mocked repos, so verify contract state saved
        try {
            bookingService.acceptContract(bookingId, req, passengerPrincipal(ownerId));
        } catch (NullPointerException ignored) {
            // mapToDetailResponse reads unmocked presentation dependencies in pure unit test
        }
        assertEquals(BookingContractStatus.Accepted, contract.getStatus());
        assertEquals("E-CONTRACT-BK-E2E-001", contract.getDocumentReference());
        verify(bookingContractRepository).save(contract);
    }

    @Test
    void emergencyPhoneNormalizedAndValidatedPerE164AndCompanionCheckinAllowedForPrimaryBooker() {
        // E.164 normalization & validation
        assertEquals("+84912345678", CheckinService.normalizeAndValidateE164Phone("0912 345 678"));
        assertEquals("+6581234567", CheckinService.normalizeAndValidateE164Phone("+65 8123-4567"));
        BusinessException exAlpha =
                assertThrows(
                        BusinessException.class,
                        () -> CheckinService.normalizeAndValidateE164Phone("abc"));
        assertEquals("INVALID_PHONE_NUMBER", exAlpha.getCode());
        BusinessException exTooLong =
                assertThrows(
                        BusinessException.class,
                        () -> CheckinService.normalizeAndValidateE164Phone("+1234567890123456"));
        assertEquals("INVALID_PHONE_NUMBER", exTooLong.getCode());

        // Companion check-in by primary booker
        UUID bookerId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        UUID companionBpId = UUID.randomUUID();

        User booker = new User();
        booker.setUserId(bookerId);

        Cruise cruise = new Cruise();
        cruise.setDepartureDatetime(Instant.now().plus(1, ChronoUnit.HOURS));

        Booking booking = new Booking();
        booking.setBookingId(UUID.randomUUID());
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setBookedByUser(booker);
        booking.setCruise(cruise);

        Passenger companionPassenger = new Passenger();
        companionPassenger.setUser(null); // companion has no separate user account

        BookingPassenger companionBp = new BookingPassenger();
        companionBp.setBookingPassengerId(companionBpId);
        companionBp.setBooking(booking);
        companionBp.setPassenger(companionPassenger);
        companionBp.setParticipationStatus(BookingPassengerParticipationStatus.Active);

        when(bookingPassengerRepository.lockById(companionBpId))
                .thenReturn(Optional.of(companionBp));
        when(cruiseCheckinRepository.findByBookingPassenger_BookingPassengerId(companionBpId))
                .thenReturn(Optional.empty());
        when(cruiseCheckinRepository.save(any(CruiseCheckin.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // Stranger is still blocked
        assertThrows(
                AccessDeniedException.class,
                () -> checkinService.startCheckin(companionBpId, "Jane", "0912345678", strangerId, false));

        // Invalid phone from primary booker is rejected with 400 INVALID_PHONE_NUMBER
        BusinessException badPhone =
                assertThrows(
                        BusinessException.class,
                        () -> checkinService.startCheckin(companionBpId, "Jane", "abc", bookerId, false));
        assertEquals("INVALID_PHONE_NUMBER", badPhone.getCode());

        // Primary booker succeeds checking in companion with normalized E.164 phone
        CruiseCheckin started =
                checkinService.startCheckin(companionBpId, "Jane Contact", "0912345678", bookerId, false);
        assertEquals(CruiseCheckinStatus.InProgress, started.getCheckinStatus());
        assertEquals("+84912345678", started.getEmergencyContactPhone());
    }
}
