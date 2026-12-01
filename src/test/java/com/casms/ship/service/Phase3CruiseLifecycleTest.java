package com.casms.ship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingRepository;
import com.casms.common.exception.BusinessException;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

class Phase3CruiseLifecycleTest {

    private CruiseService buildService(
            CruiseRepository cruiseRepository,
            BookingRepository bookingRepository,
            CruiseAuditService cruiseAuditService) {
        CruiseService service =
                mock(CruiseService.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "cruiseRepository", cruiseRepository);
        ReflectionTestUtils.setField(service, "bookingRepository", bookingRepository);
        ReflectionTestUtils.setField(service, "cruiseAuditService", cruiseAuditService);
        return service;
    }

    @Test
    void legacyPublishEndpointIsDisabledWith410Gone() {
        CruiseRepository cruiseRepository = mock(CruiseRepository.class);
        UUID cruiseId = UUID.randomUUID();
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setStatus(CruiseStatus.DRAFT);
        when(cruiseRepository.findById(cruiseId)).thenReturn(Optional.of(cruise));

        CruiseService service = buildService(cruiseRepository, null, null);

        assertThatThrownBy(() -> service.publish(cruiseId))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.GONE);
                    assertThat(be.getCode()).isEqualTo("LEGACY_PUBLISH_DISABLED");
                });
    }

    @Test
    void cancelBlocksInProgressAndActiveBookingsAndPersistsReason() {
        CruiseRepository cruiseRepository = mock(CruiseRepository.class);
        BookingRepository bookingRepository = mock(BookingRepository.class);
        CruiseAuditService auditService = mock(CruiseAuditService.class);

        UUID cruiseId = UUID.randomUUID();
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-TEST-01");
        cruise.setStatus(CruiseStatus.IN_PROGRESS);
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));

        CruiseService service = buildService(cruiseRepository, bookingRepository, auditService);

        // 1. IN_PROGRESS cannot be cancelled directly
        assertThatThrownBy(() -> service.cancel(cruiseId, "Weather"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getCode()).isEqualTo("CANNOT_CANCEL_IN_PROGRESS");
                });

        // 2. PUBLISHED with active bookings is blocked
        cruise.setStatus(CruiseStatus.PUBLISHED);
        when(bookingRepository.findByCruiseCruiseIdAndBookingStatusNot(cruiseId, BookingStatus.Cancelled))
                .thenReturn(List.of(new Booking()));
        assertThatThrownBy(() -> service.cancel(cruiseId, "Operational shift"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode()).isEqualTo("CRUISE_HAS_ACTIVE_BOOKINGS"));

        // 3. DRAFT with 0 active bookings succeeds and persists reason to audit
        cruise.setStatus(CruiseStatus.DRAFT);
        when(bookingRepository.findByCruiseCruiseIdAndBookingStatusNot(cruiseId, BookingStatus.Cancelled))
                .thenReturn(List.of());
        when(cruiseRepository.save(any(Cruise.class))).thenAnswer(inv -> inv.getArgument(0));

        var res = service.cancel(cruiseId, "  Thay đổi lịch trình theo mùa  ");
        assertThat(res.getStatus()).isEqualTo(CruiseStatus.CANCELLED);
        verify(auditService)
                .recordEvent(
                        eq(cruise),
                        eq("CRUISE_CANCEL"),
                        any(),
                        any(),
                        eq("CRUISE_MANAGER"),
                        eq("CRUISE_CANCEL"),
                        eq("WHOLE_CRUISE"),
                        eq("Status=DRAFT"),
                        eq("Status=CANCELLED"),
                        eq("Thay đổi lịch trình theo mùa"),
                        eq("ActiveBookings=0"));
    }
}
