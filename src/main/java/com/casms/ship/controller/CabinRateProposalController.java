package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.common.exception.BusinessException;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.enums.CabinType;
import com.casms.ship.service.CruiseWorkHandoffService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final CruiseWorkHandoffService handoffs;

    public record Proposal(String cabinType, Integer nights, BigDecimal nightlyAmountVnd,
                           BigDecimal proposedRoomAmountVnd, String sourceNote, BigDecimal enteredRoomAmountVnd,
                           String reason, long revision, boolean stale) {
        public BigDecimal getAdjustmentPercent() {
            if (enteredRoomAmountVnd==null || proposedRoomAmountVnd==null || stale) return null;
            return enteredRoomAmountVnd.subtract(proposedRoomAmountVnd).movePointRight(2)
                    .divide(proposedRoomAmountVnd,2,java.math.RoundingMode.HALF_UP);
        }
    }

    public record Change(@NotNull @PositiveOrZero Long expectedRevision,
                         @NotNull @Positive @Digits(integer=19,fraction=0) BigDecimal enteredRoomAmountVnd,
                         @Size(max=2000) String reason) {}

    @GetMapping
    @PreAuthorize("@cruiseWorkHandoffService.coordinator(#cruiseId, authentication.principal)")
    public ApiResponse<List<Proposal>> proposals(@PathVariable UUID cruiseId) {
        return ApiResponse.success(jdbc.query("""
                SELECT DISTINCT b.cabin_type::text AS cabin_type, i.end_date-i.start_date AS nights,
                    r.amount_vnd, CASE WHEN i.end_date>i.start_date
                        THEN r.amount_vnd*(i.end_date-i.start_date) END, r.source_note, p.proposed_vnd, p.reason, COALESCE(p.revision,0),
                    p.revision IS NOT NULL AND (p.ship_id IS DISTINCT FROM c.ship_id
                        OR p.nights IS DISTINCT FROM i.end_date-i.start_date
                        OR p.nightly_reference_vnd IS DISTINCT FROM r.amount_vnd)
                FROM "Cruise" c JOIN "Cabin" b ON b.ship_id=c.ship_id
                LEFT JOIN "Itinerary" i ON i.cruise_id=c.cruise_id
                LEFT JOIN "CabinNightlyBaseRate" r ON r.cabin_type=b.cabin_type
                LEFT JOIN "CruiseRoomPriceProposal" p ON p.cruise_id=c.cruise_id AND p.cabin_type=b.cabin_type
                WHERE c.cruise_id=? ORDER BY cabin_type
                """, (rs,row) -> new Proposal(rs.getString(1),rs.getObject(2,Integer.class),
                        rs.getBigDecimal(3),rs.getBigDecimal(4),rs.getString(5),rs.getBigDecimal(6),
                        rs.getString(7),rs.getLong(8),rs.getBoolean(9)),cruiseId));
    }

    @PutMapping("/{cabinType}")
    @Transactional
    @PreAuthorize("@cruiseWorkHandoffService.coordinator(#cruiseId, authentication.principal)")
    public ApiResponse<List<Proposal>> save(@PathVariable UUID cruiseId,@PathVariable CabinType cabinType,
            @Valid @RequestBody Change input,@AuthenticationPrincipal CasmsPrincipal actor) {
        jdbc.queryForList("""
                SELECT cruise_id FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, UUID.class,cruiseId);
        if (!handoffs.coordinator(cruiseId,actor) || !handoffs.canChange(cruiseId)) {
            throw new BusinessException(HttpStatus.FORBIDDEN,"CABIN_RATE_PLAN_LOCKED",
                    "Chỉ sửa giá đề xuất khi hồ sơ đang chuẩn bị.");
        }
        var proposal = proposals(cruiseId).getData().stream().filter(row -> cabinType.name().equals(row.cabinType()))
                .findFirst().orElseThrow(() -> invalid("CABIN_RATE_TYPE_UNAVAILABLE","Tàu chưa có loại phòng này."));
        if (proposal.revision()!=input.expectedRevision()) {
            throw new BusinessException(HttpStatus.CONFLICT,"STALE_REVISION","Tải lại đề xuất giá phòng trước khi lưu.");
        }
        if (proposal.proposedRoomAmountVnd()==null) throw invalid("CABIN_RATE_BASIS_MISSING","Thiếu số đêm hoặc giá tham chiếu.");
        if (input.enteredRoomAmountVnd().compareTo(proposal.proposedRoomAmountVnd())!=0
                && (input.reason()==null || input.reason().isBlank())) {
            throw invalid("CABIN_RATE_REASON_REQUIRED","Cần lý do khi điều chỉnh giá phòng.");
        }
        jdbc.update("""
                INSERT INTO "CruiseRoomPriceProposal" (cruise_id,cabin_type,ship_id,nights,nightly_reference_vnd,
                    proposed_vnd,reason,changed_by)
                SELECT cruise_id,?::"Cabin_cabin_type",ship_id,?,?,?,?,? FROM "Cruise" WHERE cruise_id=?
                ON CONFLICT (cruise_id,cabin_type) DO UPDATE SET ship_id=excluded.ship_id,nights=excluded.nights,
                    nightly_reference_vnd=excluded.nightly_reference_vnd,proposed_vnd=excluded.proposed_vnd,
                    reason=excluded.reason,changed_by=excluded.changed_by,revision="CruiseRoomPriceProposal".revision+1
                """, cabinType.name(),proposal.nights(),proposal.nightlyAmountVnd(),input.enteredRoomAmountVnd(),
                input.reason(),actor.getUserId(),cruiseId);
        return proposals(cruiseId);
    }

    private BusinessException invalid(String code,String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,code,message);
    }
}
