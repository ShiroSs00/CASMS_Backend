package com.casms.checkin.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.common.exception.BusinessException;
import com.casms.payment.entity.Installment;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.InstallmentStatus;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 7 (BOOKING_AGENT) regression tests:
 * - CASMS-CHECKIN-003 (RG-08):
 *   1. Staff check-in still enforces participationStatus == Active
 *   2. BoardingReady blocks bookings with unpaid pre-departure balance (e.g. 30% deposit only)
 *   3. BoardingReady succeeds when pre-departure balance is settled
 */
class Phase7BookingAgentCheckinTest {

    @Test
    void staffCompleteCheckinRejectsInactivePassengerAndPartialPreDeparturePayment() {
        CruiseCheckinRepository checkinRepo = mock(CruiseCheckinRepository.class);
        BookingPassengerRepository bpRepo = mock(BookingPassengerRepository.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);
        BookingContractRepository contractRepo = mock(BookingContractRepository.class);
        CabinAssignmentRepository cabinAssignRepo = mock(CabinAssignmentRepository.class);
        InstallmentRepository instRepo = mock(InstallmentRepository.class);
        PaymentRepository payRepo = mock(PaymentRepository.class);
        RefundRepository refundRepo = mock(RefundRepository.class);

        CheckinService service =
                new CheckinService(checkinRepo, bpRepo, bookingRepo, contractRepo,
                        cabinAssignRepo, instRepo, payRepo, refundRepo,
                        mock(com.casms.ship.repository.CruiseRepository.class));

        UUID bookingId = UUID.randomUUID();
        UUID bpId = UUID.randomUUID();

        Ship ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        Cruise cruise = new Cruise();
        cruise.setShip(ship);

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setCurrency("VND");
        booking.setCruise(cruise);
        booking.setAgreedFareAmount(BigDecimal.valueOf(10_000_000));

        BookingPassenger passenger = new BookingPassenger();
        passenger.setBookingPassengerId(bpId);
        passenger.setBooking(booking);
        passenger.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);

        Deck deck = new Deck();
        deck.setShip(ship);
        Cabin cabin = new Cabin();
        cabin.setCabinId(UUID.randomUUID());
        cabin.setDeck(deck);
        cabin.setStatus(CabinStatus.AVAILABLE);
        CabinAssignment assignment = new CabinAssignment();
        assignment.setBookingPassenger(passenger);
        assignment.setCabin(cabin);
        when(cabinAssignRepo.findByBookingPassengerBookingPassengerIdAndValidToIsNull(bpId))
                .thenReturn(Optional.of(assignment));
        when(refundRepo.findForBooking(bookingId)).thenReturn(List.of());

        CruiseCheckin checkin = new CruiseCheckin();
        checkin.setBookingPassenger(passenger);
        checkin.setCheckinStatus(CruiseCheckinStatus.InProgress);
        checkin.setEmergencyContactName("Nguyen Van B");
        checkin.setEmergencyContactPhone("+84901234567");

        BookingContract contract = new BookingContract();
        contract.setStatus(BookingContractStatus.Accepted);

        when(bpRepo.lockById(bpId)).thenReturn(Optional.of(passenger));
        when(checkinRepo.findByBookingPassenger_BookingPassengerId(bpId))
                .thenReturn(Optional.of(checkin));
        when(contractRepo.findByBookingBookingId(bookingId)).thenReturn(Optional.of(contract));
        when(checkinRepo.save(any(CruiseCheckin.class))).thenAnswer(inv -> inv.getArgument(0));

        // 1. Staff branch must reject Cancelled participationStatus
        BusinessException inactiveEx =
                assertThrows(
                        BusinessException.class,
                        () -> service.completeCheckin(bpId, UUID.randomUUID(), true));
        assertEquals("CHECKIN_PASSENGER_INELIGIBLE", inactiveEx.getCode());

        // 2. Active passenger with only 30% deposit paid is blocked from BoardingReady
        passenger.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        Installment deposit = new Installment();
        deposit.setStatus(InstallmentStatus.Scheduled);
        deposit.setRequiredAmount(BigDecimal.valueOf(3_000_000));
        Installment balance = new Installment();
        balance.setStatus(InstallmentStatus.Scheduled);
        balance.setRequiredAmount(BigDecimal.valueOf(7_000_000));
        when(instRepo.findByBookingBookingIdOrderBySequenceNoAsc(bookingId))
                .thenReturn(List.of(deposit, balance));

        Payment partialPay = new Payment();
        partialPay.setBooking(booking);
        partialPay.setCurrency("VND");
        partialPay.setOperationType(PaymentOperationType.Collect);
        partialPay.setPaymentMethod(PaymentMethod.Cash);
        partialPay.setInternalReceiptReference("RCPT-P7-1");
        partialPay.setConfirmedAt(Instant.now().minusSeconds(60));
        partialPay.setStatus(PaymentStatus.Confirmed);
        partialPay.setConfirmedAmount(BigDecimal.valueOf(3_000_000));
        when(payRepo.findForBookingReadOnly(bookingId)).thenReturn(List.of(partialPay));

        BusinessException unpaidEx =
                assertThrows(
                        BusinessException.class,
                        () -> service.completeCheckin(bpId, UUID.randomUUID(), true));
        assertEquals("PRE_DEPARTURE_PAYMENT_INCOMPLETE", unpaidEx.getCode());

        // 3. Full pre-departure payment allows BoardingReady
        Payment finalPay = new Payment();
        finalPay.setBooking(booking);
        finalPay.setCurrency("VND");
        finalPay.setOperationType(PaymentOperationType.Collect);
        finalPay.setPaymentMethod(PaymentMethod.Sepay);
        finalPay.setProcessorReference("SEPAY-P7-2");
        finalPay.setConfirmedAt(Instant.now().minusSeconds(30));
        finalPay.setStatus(PaymentStatus.Captured);
        finalPay.setConfirmedAmount(BigDecimal.valueOf(7_000_000));
        when(payRepo.findForBookingReadOnly(bookingId)).thenReturn(List.of(partialPay, finalPay));

        CruiseCheckin completed = service.completeCheckin(bpId, UUID.randomUUID(), true);
        assertEquals(CruiseCheckinStatus.BoardingReady, completed.getCheckinStatus());
    }
}
