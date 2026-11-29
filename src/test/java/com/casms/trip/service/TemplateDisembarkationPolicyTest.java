package com.casms.trip.service;

import com.casms.trip.entity.TripPlanStop;
import com.casms.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.LocalTime;
import static org.junit.jupiter.api.Assertions.*;

class TemplateDisembarkationPolicyTest {
    private TripPlanStop terminal(int availableMinutes) {
        var stop = new TripPlanStop();
        stop.setIsDisembarkation(true);
        stop.setArrivalDayNumber(2); stop.setPlannedArrivalTime(LocalTime.of(8, 0));
        stop.setDepartureDayNumber(2); stop.setPlannedDepartureTime(LocalTime.of(14, 0));
        stop.setDisembarkationDayNumber(2); stop.setDisembarkationStartTime(LocalTime.of(8, 0).plusMinutes(availableMinutes));
        stop.setDisembarkationMinutes(30);
        return stop;
    }
    @ParameterizedTest @ValueSource(ints={120,121})
    void permitsMinimumWindowWithoutWaivingOtherRules(int minutes) {
        assertDoesNotThrow(() -> TemplateDisembarkationPolicy.requireTour(terminal(minutes),2,LocalTime.of(9,59)));
    }
    @Test void rejects119Minutes() {
        assertEquals("SHORE_EXCURSION_FINAL_PORT_WINDOW_TOO_SHORT", assertThrows(BusinessException.class,
                () -> TemplateDisembarkationPolicy.requireTour(terminal(119),2,LocalTime.of(9,0))).getCode());
    }
    @Test void missingLegacyPlanIsNotInvented() {
        var stop=terminal(120);stop.setDisembarkationDayNumber(null);stop.setDisembarkationStartTime(null);stop.setDisembarkationMinutes(null);
        assertDoesNotThrow(() -> TemplateDisembarkationPolicy.validate(stop,false));
        assertEquals("DISEMBARKATION_PLAN_REQUIRED",assertThrows(BusinessException.class,
                () -> TemplateDisembarkationPolicy.validate(stop,true)).getCode());
        assertThrows(BusinessException.class,() -> TemplateDisembarkationPolicy.requireTour(stop,2,LocalTime.of(9,0)));
    }
    @Test void preservesDistinctTimesAcrossMidnight() {
        var stop=terminal(120);stop.setPlannedArrivalTime(LocalTime.of(23,0));
        stop.setDepartureDayNumber(3);stop.setPlannedDepartureTime(LocalTime.of(3,0));
        stop.setDisembarkationDayNumber(3);stop.setDisembarkationStartTime(LocalTime.of(1,0));
        assertDoesNotThrow(() -> TemplateDisembarkationPolicy.requireTour(stop,3,LocalTime.of(0,59)));
    }
    @Test void rejectsStartBeforeArrivalDurationAndEndOutsideTrip() {
        var before=terminal(-1);assertThrows(BusinessException.class,()->TemplateDisembarkationPolicy.validate(before,true));
        var stop=terminal(120);stop.setDisembarkationMinutes(0);var zero=stop;
        assertThrows(BusinessException.class,()->TemplateDisembarkationPolicy.validate(zero,true));
        var late=terminal(120);late.setDisembarkationMinutes(241);
        assertThrows(BusinessException.class,()->TemplateDisembarkationPolicy.validate(late,true));
    }
    @Test void shorteningPlanCannotMoveOrDeleteExistingTour() {
        var stop=terminal(120);
        assertEquals("EXCURSION_DISEMBARKATION_OVERLAP", assertThrows(BusinessException.class,
                () -> TemplateDisembarkationPolicy.requireTour(stop,2,LocalTime.of(10,1))).getCode());
    }
    @Test void intermediatePortCannotHaveDisembarkation() {
        var stop=terminal(120);stop.setIsDisembarkation(false);
        assertThrows(BusinessException.class,()->TemplateDisembarkationPolicy.validate(stop,false));
    }
}
