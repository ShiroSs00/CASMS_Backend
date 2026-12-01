package com.casms.ship.controller;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.ship.entity.Ship;
import com.casms.ship.repository.ShipModelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Bounded UX06-DEC-07 guard; does not establish the proposed WP02 transition contract. */
class ShipAreaClassificationGuardTest {
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final ShipModelRepository models=mock(ShipModelRepository.class);
    final ShipAreaUsageController controller=new ShipAreaUsageController(jdbc,models);
    final UUID ship=UUID.randomUUID(),area=UUID.randomUUID();
    void fixture(String status) {
        when(models.lockShip(ship)).thenReturn(Optional.of(new Ship()));
        when(jdbc.queryForList(anyString(),eq(area),eq(ship)))
                .thenReturn(List.of(Map.of("ship_model_object_id",area,"model_status",status)));
    }
    @Test void readyAndOtherNonDraftModelsRejectWithoutAnyWrite() {
        for(String status:List.of("READY","PROCESSING","FAILED","ARCHIVED")) {
            fixture(status);
            var error=assertThrows(BusinessException.class,()->controller.update(ship,area,new ShipAreaUsageController.UsageRequest(ShipAreaUsageController.Usage.OTHER)));
            assertEquals("SHIP_MODEL_NOT_DRAFT",error.getCode());
        }
        verify(jdbc,never()).update(anyString(),any(),any());
    }
    @Test void draftClassificationKeepsTheExistingServiceDependencyGuard() {
        fixture("DRAFT");
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(area))).thenReturn(true);
        var error=assertThrows(BusinessException.class,()->controller.update(ship,area,new ShipAreaUsageController.UsageRequest(ShipAreaUsageController.Usage.ACTIVITY_SPACE)));
        assertEquals("AREA_HAS_SERVICES",error.getCode());
        verify(jdbc,never()).update(anyString(),any(),any());
    }
    @Test void eligibleDraftUsesExistingCommandAndLocksBeforeReadingObjectState() {
        fixture("DRAFT");
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(area))).thenReturn(false);
        controller.update(ship,area,new ShipAreaUsageController.UsageRequest(ShipAreaUsageController.Usage.ACTIVITY_SPACE));
        var order=inOrder(models,jdbc);
        order.verify(models).lockShip(ship);
        order.verify(jdbc).queryForList(argThat(sql->sql.contains("o.cabin_id IS NULL")&&sql.contains("FOR UPDATE OF m,o")),eq(area),eq(ship));
        order.verify(jdbc,times(3)).queryForObject(anyString(),eq(Boolean.class),eq(area));
        order.verify(jdbc).update(anyString(),eq("ACTIVITY_SPACE"),eq(area));
        order.verify(jdbc).update(argThat(sql->sql.contains("INSERT INTO audit_log")),any(),any(),eq("SHIP_AREA_USAGE_UPDATED"),eq("ShipModelObject"),eq(area),eq("SUCCESS"),any(),any());
    }
    @Test void foreignOrNonFacilityAreaCannotReachAnUpdate() {
        fixture("DRAFT");
        when(jdbc.queryForList(anyString(),eq(area),eq(ship))).thenReturn(List.of());
        assertThrows(ResourceNotFoundException.class,()->controller.update(ship,area,new ShipAreaUsageController.UsageRequest(ShipAreaUsageController.Usage.OTHER)));
        verify(jdbc,never()).update(anyString(),any(),any());
    }
}
