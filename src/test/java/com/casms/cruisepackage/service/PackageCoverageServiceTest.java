package com.casms.cruisepackage.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PackageCoverageServiceTest {
    @Test
    void currentShipPendingWalkInProposalCountsTowardCoverageBeforeHandoff() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var coverage = new PackageCoverageService(jdbc, null, new CruisePackageProgramPresence(jdbc));
        UUID cruise = UUID.randomUUID();
        UUID service = UUID.randomUUID();
        when(jdbc.queryForObject(contains("SELECT EXISTS"), eq(Boolean.class), eq(cruise))).thenReturn(true);
        when(jdbc.queryForObject(contains("count(*) +"), eq(Long.class), eq(cruise))).thenReturn(1L);
        var benefit = mock(ResultSet.class);
        when(benefit.getObject("service_id", UUID.class)).thenReturn(service);
        when(benefit.getString("service_name")).thenReturn("Wi-Fi");
        when(benefit.getString("status")).thenReturn("ACTIVE");
        when(benefit.getString("inclusion")).thenReturn("INCLUDED");
        when(benefit.getObject("template_version_id", UUID.class)).thenReturn(UUID.randomUUID());
        doAnswer(call -> {
            call.<RowCallbackHandler>getArgument(1).processRow(benefit);
            return null;
        }).when(jdbc).query(contains("FarePackageBenefit"), any(RowCallbackHandler.class), eq(cruise));
        when(jdbc.queryForList(argThat(sql -> sql.contains("d.ship_id = c.ship_id")
                        && sql.contains("r.status = 'PENDING'") && sql.contains("r.deck_id IS NULL")),
                eq(UUID.class), eq(cruise), eq(cruise), eq(cruise), eq(cruise), eq(cruise))).thenReturn(List.of(service));

        assertEquals("PLANNED", coverage.coverage(cruise).requiredItems().getFirst().status());
        assertTrue(coverage.missingIssues(cruise).isEmpty());
    }
}
