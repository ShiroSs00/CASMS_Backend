package com.casms.ship.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class PublicSellabilityAssessmentTest {
    record Fixture(CruiseService service, Cruise cruise, CruiseMainflowService mainflow,
                   CabinRepository cabins, UUID shipId) {}
    Fixture fixture() {
        var cruises=mock(CruiseRepository.class);var itineraries=mock(ItineraryRepository.class);
        var cabins=mock(CabinRepository.class);var passengers=mock(BookingPassengerRepository.class);
        var policies=mock(CruisePricingPolicyRepository.class);var flow=mock(CruiseMainflowService.class);
        var assignments=mock(CabinAssignmentRepository.class);var packages=mock(CruiseTourPackageRepository.class);
        CruiseService service=mock(CruiseService.class,CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service,"cruiseRepository",cruises);
        ReflectionTestUtils.setField(service,"itineraryRepository",itineraries);
        ReflectionTestUtils.setField(service,"cabinRepository",cabins);
        ReflectionTestUtils.setField(service,"bookingPassengerRepository",passengers);
        ReflectionTestUtils.setField(service,"cruisePricingPolicyRepository",policies);
        ReflectionTestUtils.setField(service,"mainflow",flow);
        ReflectionTestUtils.setField(service,"cabinAssignmentRepository",assignments);
        ReflectionTestUtils.setField(service,"cruiseTourPackageRepository",packages);
        Ship ship=new Ship();ship.setShipId(UUID.randomUUID());ship.setTotalCapacity(100);
        Cruise cruise=new Cruise();cruise.setCruiseId(UUID.randomUUID());cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.PUBLISHED);cruise.setDepartureDatetime(Instant.now().plusSeconds(86400));
        cruise.setReturnDatetime(Instant.now().plusSeconds(172800));cruise.setOpenedForSaleAt(Instant.now());
        Itinerary itinerary=new Itinerary();itinerary.setStatus(ItineraryStatus.OPEN_FOR_SALE);
        when(cruises.findById(cruise.getCruiseId())).thenReturn(Optional.of(cruise));
        when(itineraries.findByCruiseCruiseId(cruise.getCruiseId())).thenReturn(Optional.of(itinerary));
        when(cabins.sumAvailableCapacityByShipId(ship.getShipId())).thenReturn(10L);
        var policy=new CruisePricingPolicy();policy.setStatus(PricingPolicyStatus.APPROVED);policy.setCurrency("VND");
        when(policies.findByCruise_CruiseId(cruise.getCruiseId())).thenReturn(Optional.of(policy));
        when(flow.isReady(cruise.getCruiseId())).thenReturn(true);
        when(flow.isBookingWindowOpen(cruise.getCruiseId())).thenReturn(true);
        when(flow.commercialBlockers(cruise.getCruiseId())).thenReturn(List.of());
        return new Fixture(service,cruise,flow,cabins,ship.getShipId());
    }
    @Test void openReadAssessesCurrentReadinessWindowAndCommercialGuardsOnlyOnce() {
        var f=fixture();var id=f.cruise().getCruiseId();var result=f.service().getPublicSellability(id);
        assertTrue(result.isSellable());assertTrue(result.isTransactionReady());assertTrue(result.isPublicDisplayEligible());
        assertEquals("OPEN_FOR_SALE",result.getSaleState());assertEquals(result.getSaleState(),result.getPublicSaleState());
        verify(f.mainflow(),times(1)).isReady(id);verify(f.mainflow(),times(1)).isBookingWindowOpen(id);
        verify(f.mainflow(),times(1)).commercialBlockers(id);
    }
    @Test void eachCommercialGuardStillFailsClosed() {
        for(String guard:List.of("ready","window","commercial")) {
            var f=fixture();var id=f.cruise().getCruiseId();
            if(guard.equals("ready"))when(f.mainflow().isReady(id)).thenReturn(false);
            if(guard.equals("window"))when(f.mainflow().isBookingWindowOpen(id)).thenReturn(false);
            if(guard.equals("commercial"))when(f.mainflow().commercialBlockers(id)).thenReturn(List.of("PRICE_NOT_APPROVED"));
            var result=f.service().getPublicSellability(id);
            assertFalse(result.isSellable(),guard);assertFalse(result.isTransactionReady(),guard);
            assertFalse(result.isPublicDisplayEligible(),guard);assertEquals("NOT_YET_OPEN",result.getSaleState(),guard);
            var catalog=f.service().getCatalogSellability(id);
            assertEquals(result.getSaleState(),catalog.getSaleState(),guard);
            assertEquals(result.isSellable(),catalog.isSellable(),guard);
        }
    }
    @Test void stoppedDepartedDraftCancelledAndSoldOutRemainDistinct() {
        for(String state:List.of("STOPPED","DEPARTED","DRAFT","CANCELLED","SOLD_OUT")) {
            var f=fixture();
            if(state.equals("STOPPED"))f.cruise().setStoppedAt(Instant.now());
            if(state.equals("DEPARTED"))f.cruise().setDepartureDatetime(Instant.now().minusSeconds(1));
            if(state.equals("DRAFT"))f.cruise().setStatus(CruiseStatus.DRAFT);
            if(state.equals("CANCELLED"))f.cruise().setStatus(CruiseStatus.CANCELLED);
            if(state.equals("SOLD_OUT"))when(f.cabins().sumAvailableCapacityByShipId(f.shipId())).thenReturn(0L);
            var result=f.service().getPublicSellability(f.cruise().getCruiseId());
            assertFalse(result.isSellable(),state);assertEquals(state,result.getSaleState());
            assertEquals(state,f.service().getCatalogSellability(f.cruise().getCruiseId()).getSaleState());
        }
    }
    @Test void catalogSkipsOnlyDetailRowsAndPublicDetailKeepsThem() {
        var f=fixture();var id=f.cruise().getCruiseId();
        var catalog=f.service().getCatalogSellability(id);
        assertEquals("OPEN_FOR_SALE",catalog.getSaleState());assertTrue(catalog.isSellable());
        assertTrue(catalog.getCabinTypes().isEmpty());assertTrue(catalog.getAvailablePackages().isEmpty());
        assertEquals(CabinType.values().length,f.service().getPublicSellability(id).getCabinTypes().size());
    }
}
