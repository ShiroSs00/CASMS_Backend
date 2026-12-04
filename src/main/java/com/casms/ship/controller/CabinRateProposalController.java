package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("/cruise-plans/{cruiseId}/cabin-rate-proposals")
public class CabinRateProposalController {
    private final JdbcTemplate jdbc;

    public record Proposal(String cabinType, Integer nights, BigDecimal nightlyAmountVnd,
                           BigDecimal proposedRoomAmountVnd, String sourceNote) {}

    @GetMapping
    @PreAuthorize("@cruiseWorkHandoffService.coordinator(#cruiseId, authentication.principal)")
    public ApiResponse<List<Proposal>> proposals(@PathVariable UUID cruiseId) {
        return ApiResponse.success(jdbc.query("""
                SELECT DISTINCT b.cabin_type::text AS cabin_type, i.end_date-i.start_date AS nights,
                    r.amount_vnd, CASE WHEN i.end_date>i.start_date
                        THEN r.amount_vnd*(i.end_date-i.start_date) END, r.source_note
                FROM "Cruise" c JOIN "Cabin" b ON b.ship_id=c.ship_id
                LEFT JOIN "Itinerary" i ON i.cruise_id=c.cruise_id
                LEFT JOIN "CabinNightlyBaseRate" r ON r.cabin_type=b.cabin_type
                WHERE c.cruise_id=? ORDER BY cabin_type
                """, (rs,row) -> new Proposal(rs.getString(1),rs.getObject(2,Integer.class),
                        rs.getBigDecimal(3),rs.getBigDecimal(4),rs.getString(5)),cruiseId));
    }
}
