package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.ship.dto.request.CruiseOpenSaleRequest;
import com.casms.ship.dto.request.CruiseStopSaleRequest;
import com.casms.ship.dto.response.CruiseResponse;
import com.casms.ship.dto.response.CruiseSellabilityResponse;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.ItineraryStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruisePricingPolicyRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseTourPackageRepository;
import com.casms.ship.repository.ItineraryRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CruiseSaleIdempotencyAndSellabilityTest {

    @Mock private CruiseRepository cruiseRepository;
    @Mock private ItineraryRepository itineraryRepository;
    @Mock private CruiseMainflowService mainflow;
    @Mock private CabinRepository cabinRepository;
    @Mock private BookingPassengerRepository bookingPassengerRepository;
    @Mock private CabinAssignmentRepository cabinAssignmentRepository;
    @Mock private CruisePricingPolicyRepository cruisePricingPolicyRepository;
    @Mock private CruiseTourPackageRepository cruiseTourPackageRepository;

    @InjectMocks private CruiseService cruiseService;

    @Test
    @DisplayName("OPS-06: openSale retry with same eventIdentity succeeds idempotently after revision bump")
    void openSaleIdempotentRetryAfterRevisionIncrement() {
        UUID cruiseId = UUID.randomUUID();
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-OPS06");
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setRevision(6L);
        cruise.setSaleScope("CABIN_ONLY");
        cruise.setSaleEventIdentity("evt-open-001");
        cruise.setOpenedForSaleAt(Instant.now());

        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);

        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(mainflow.usesUnifiedPackages(cruiseId)).thenReturn(false);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));

        CruiseOpenSaleRequest retry = new CruiseOpenSaleRequest();
        retry.setExpectedRevision(5L); // revision before first commit
        retry.setSaleScope("CABIN_ONLY");
        retry.setFingerprint("fp-1");
        retry.setEventIdentity("evt-open-001");

        CruiseResponse res = cruiseService.openSale(cruiseId, retry, UUID.randomUUID());

        assertEquals(cruiseId, res.getCruiseId());
        assertEquals(CruiseStatus.PUBLISHED, res.getStatus());
        assertEquals(6L, res.getRevision());
        assertEquals("evt-open-001", res.getSaleEventIdentity());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    @DisplayName("OPS-06: openSale retry with same eventIdentity but different scope throws EVENT_IDENTITY_CONFLICT")
    void openSaleIdempotentConflictOnDifferentScope() {
        UUID cruiseId = UUID.randomUUID();
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-OPS06");
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setRevision(6L);
        cruise.setSaleScope("CABIN_ONLY");
        cruise.setSaleEventIdentity("evt-open-001");
        cruise.setOpenedForSaleAt(Instant.now());

        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);

        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(mainflow.usesUnifiedPackages(cruiseId)).thenReturn(false);
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));

        CruiseOpenSaleRequest conflicting = new CruiseOpenSaleRequest();
        conflicting.setExpectedRevision(5L);
        conflicting.setSaleScope("WHOLE_CRUISE");
        conflicting.setFingerprint("fp-1");
        conflicting.setEventIdentity("evt-open-001");

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> cruiseService.openSale(cruiseId, conflicting, UUID.randomUUID()));
        assertEquals("EVENT_IDENTITY_CONFLICT", ex.getCode());
    }

    @Test
    @DisplayName("OPS-07: stopSale retry with same eventIdentity succeeds idempotently after revision bump")
    void stopSaleIdempotentRetryAfterRevisionIncrement() {
        UUID cruiseId = UUID.randomUUID();
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-OPS07");
        cruise.setStatus(CruiseStatus.PUBLISHED);
        cruise.setRevision(7L);
        cruise.setStoppedAt(Instant.now());
        cruise.setStopScope("CRUISE");
        cruise.setStopReason("Weather advisory");
        cruise.setStopEventIdentity("evt-stop-001");

        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));

        CruiseStopSaleRequest retry = new CruiseStopSaleRequest();
        retry.setExpectedRevision(6L);
        retry.setReason("Weather advisory");
        retry.setEventIdentity("evt-stop-001");

        CruiseResponse res = cruiseService.stopSale(cruiseId, retry, UUID.randomUUID());

        assertEquals(cruiseId, res.getCruiseId());
        assertEquals(7L, res.getRevision());
        assertEquals("evt-stop-001", res.getStopEventIdentity());
        verify(cruiseRepository, never()).save(any());
    }

    @Test
    @DisplayName("OPS-11: started cruise reports DEPARTED and sellable=false even when departureDatetime is still in the future")
    void startedCruiseBeforeScheduledDepartureReportsDeparted() {
        UUID cruiseId = UUID.randomUUID();
        UUID shipId = UUID.randomUUID();
        Ship ship = new Ship();
        ship.setShipId(shipId);
        ship.setTotalCapacity(100);

        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setCruiseCode("CR-OPS11");
        cruise.setCruiseName("Early Start");
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.IN_PROGRESS);
        cruise.setDepartureDatetime(Instant.now().plus(1, ChronoUnit.HOURS));
        cruise.setOpenedForSaleAt(Instant.now().minus(5, ChronoUnit.DAYS));

        Itinerary itinerary = new Itinerary();
        itinerary.setStatus(ItineraryStatus.ACTIVE);

        when(cruiseRepository.findById(cruiseId)).thenReturn(Optional.of(cruise));
        when(itineraryRepository.findByCruiseCruiseId(cruiseId)).thenReturn(Optional.of(itinerary));
        when(cabinRepository.sumAvailableCapacityByShipId(shipId)).thenReturn(80L);
        when(bookingPassengerRepository.countConfirmedPassengersByCruiseId(cruiseId)).thenReturn(10L);
        when(bookingPassengerRepository.countHeldPassengersByCruiseId(cruiseId)).thenReturn(0L);
        when(cruisePricingPolicyRepository.findByCruise_CruiseId(cruiseId)).thenReturn(Optional.empty());
        when(mainflow.usesUnifiedPackages(cruiseId)).thenReturn(false);

        CruiseSellabilityResponse sellability = cruiseService.getPublicSellability(cruiseId);

        assertFalse(sellability.isSellable());
        assertFalse(sellability.isPublicDisplayEligible());
        assertEquals("DEPARTED", sellability.getPublicSaleState());
        assertEquals("DEPARTED", sellability.getSaleState());
    }
}
