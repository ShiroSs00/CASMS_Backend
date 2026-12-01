package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.entity.Registration;
import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.OnboardActivityStatus;
import com.casms.activity.enums.RegistrationStatus;
import com.casms.activity.repository.*;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.identity.entity.Passenger;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.repository.CruiseRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import com.casms.identity.entity.User;
import com.casms.ship.service.PortCallBookingPolicy;

@ExtendWith(MockitoExtension.class)
class ActivityRegistrationWorkflowTest {
    @Mock OnboardActivityRepository activities;
    @Mock RegistrationRepository registrations;
    @Mock ParticipationRepository participations;
    @Mock BookingPassengerRepository bookingPassengers;
    @Mock CruiseRepository cruises;
    @Mock ShoreExcursionRepository excursions;
    @Mock PortCallBookingPolicy portCallBooking;
    @InjectMocks ActivityService service;

    @Test
    void register_reservesCapacityAsPendingAndValidatesBookingCruise() {
        UUID bpId = UUID.randomUUID(),
                activityId = UUID.randomUUID(),
                cruiseId = UUID.randomUUID(),
                userId = UUID.randomUUID();
        Passenger passenger = new Passenger();
        passenger.setPassengerId(UUID.randomUUID());
        Booking booking = new Booking();
        booking.setBookingStatus(BookingStatus.Confirmed);
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        booking.setCruise(cruise);
        BookingPassenger bp = new BookingPassenger();
        bp.setPassenger(passenger);
        bp.setBooking(booking);
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        OnboardActivity a = new OnboardActivity();
        a.setOnboardActivityId(activityId);
        a.setCruise(cruise);
        a.setStatus(OnboardActivityStatus.OPEN);
        a.setCapacity(3);
        a.setEndTime(Instant.now().plusSeconds(120));
        when(bookingPassengers.findById(bpId)).thenReturn(Optional.of(bp));
        when(activities.lockActivity(activityId)).thenReturn(Optional.of(a));
        when(registrations
                        .existsByBookingPassenger_BookingPassengerIdAndOnboardActivity_OnboardActivityIdAndStatusIn(
                                eq(bpId), eq(activityId), any()))
                .thenReturn(false);
        when(registrations.sumOnboardParticipants(eq(activityId), any())).thenReturn(0L);
        when(registrations.save(any(Registration.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        Registration result = service.register(bpId, activityId, 2, userId, true);
        assertEquals(RegistrationStatus.PENDING, result.getStatus());
        assertSame(passenger, result.getPassenger());
        verify(participations, never()).save(any());
    }

    @Test
    void register_rejectsWhenCapacityWouldBeExceeded() {
        UUID bpId = UUID.randomUUID(),
                activityId = UUID.randomUUID(),
                cruiseId = UUID.randomUUID(),
                userId = UUID.randomUUID();
        Passenger passenger = new Passenger();
        Booking booking = new Booking();
        booking.setBookingStatus(BookingStatus.Confirmed);
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        booking.setCruise(cruise);
        BookingPassenger bp = new BookingPassenger();
        bp.setPassenger(passenger);
        bp.setBooking(booking);
        bp.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        OnboardActivity a = new OnboardActivity();
        a.setOnboardActivityId(activityId);
        a.setCruise(cruise);
        a.setStatus(OnboardActivityStatus.OPEN);
        a.setCapacity(1);
        a.setEndTime(Instant.now().plusSeconds(120));
        when(bookingPassengers.findById(bpId)).thenReturn(Optional.of(bp));
        when(activities.lockActivity(activityId)).thenReturn(Optional.of(a));
        when(registrations
                        .existsByBookingPassenger_BookingPassengerIdAndOnboardActivity_OnboardActivityIdAndStatusIn(
                                eq(bpId), eq(activityId), any()))
                .thenReturn(false);
        when(registrations.sumOnboardParticipants(eq(activityId), any())).thenReturn(0L);
        IllegalStateException capacityError = assertThrows(
                IllegalStateException.class,
                () -> service.register(bpId, activityId, 2, userId, true));
        assertEquals("Activity capacity exceeded", capacityError.getMessage());
        verify(registrations, never()).save(any());
    }

    @Test
    void register_rejectsAnotherPassengersBookingForPassengerActor() {
        UUID bpId = UUID.randomUUID(), activityId = UUID.randomUUID(), userId = UUID.randomUUID();
        Passenger passenger = new Passenger();
        passenger.setPassengerId(UUID.randomUUID());
        User owner = new User();
        owner.setUserId(UUID.randomUUID());
        passenger.setUser(owner);
        Booking booking = new Booking();
        booking.setBookingStatus(BookingStatus.Confirmed);
        BookingPassenger bp = new BookingPassenger();
        bp.setPassenger(passenger);
        bp.setBooking(booking);
        OnboardActivity a = new OnboardActivity();
        a.setOnboardActivityId(activityId);
        when(bookingPassengers.findById(bpId)).thenReturn(Optional.of(bp));
        assertThrows(
                AccessDeniedException.class,
                () -> service.register(bpId, activityId, 1, userId, false));
        verify(activities, never()).lockActivity(any());
    }

    @Test
    void registerExcursionRejectsCatalogDefinitionBeforeDereferencingCruiseStop() {
        UUID bpId = UUID.randomUUID(), excursionId = UUID.randomUUID(), userId = UUID.randomUUID();
        var bp = new BookingPassenger();
        bp.setParticipationStatus(com.casms.booking.enums.BookingPassengerParticipationStatus.Active);
        var booking = new com.casms.booking.entity.Booking();
        booking.setBookingStatus(com.casms.booking.enums.BookingStatus.Confirmed);
        booking.setCruise(new Cruise());
        bp.setBooking(booking);
        var definition = new ShoreExcursion();
        definition.setShoreExcursionId(excursionId);
        definition.setCruiseStop(null);
        when(bookingPassengers.findById(bpId)).thenReturn(Optional.of(bp));
        when(excursions.lockById(excursionId)).thenReturn(Optional.of(definition));

        var error = assertThrows(com.casms.common.exception.BusinessException.class,
                () -> service.registerExcursion(bpId, excursionId, 1, userId, true));

        assertEquals("SCHEDULED_EXCURSION_REQUIRED", error.getCode());
        verify(registrations, never()).save(any());
    }
}
