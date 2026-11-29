package com.casms.ship.controller;

import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruisePreparationConfirmRequest;
import com.casms.ship.dto.request.CruisePreparationReturnRequest;
import com.casms.ship.service.CruisePreparationService;
import com.casms.ship.service.CruisePreparationService.GroupReview;
import com.casms.ship.service.CruisePreparationService.GroupReviewSummary;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;
import com.casms.common.exception.BusinessException;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

@RestController
@RequestMapping({"/cruise-preparation-reviews", "/api/cruise-preparation-reviews"})
@PreAuthorize("hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_PREPARATION_CONFIRM')")
@RequiredArgsConstructor
public class CruisePreparationReviewController {
    private final CruisePreparationService preparation;
    private final JdbcTemplate jdbc;

    public record PlanningTask(UUID cruiseId, String cruiseCode, String cruiseName, String shipName,
            Instant departureAt, Instant returnAt, String coordinatorName) {}
    public record PlanningTasks(List<PlanningTask> content, long totalElements, int totalPages, int page) {}

    @GetMapping("/planning-tasks")
    public ApiResponse<PlanningTasks> planningTasks(@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size, @RequestParam(defaultValue="") String keyword) {
        if(page<0||size<1||size>50||page>Integer.MAX_VALUE/size||keyword.length()>200)
            throw new BusinessException(HttpStatus.BAD_REQUEST,"INVALID_PAGE","Trang hoặc từ khóa không hợp lệ.");
        String predicate="""
                FROM "Cruise" c JOIN "User" u ON u.user_id=c.preparation_coordinator_id
                LEFT JOIN "Ship" s USING(ship_id)
                WHERE c.status='DRAFT' AND (position(lower(?) in lower(c.cruise_name))>0 OR position(lower(?) in lower(c.cruise_code))>0)
                """;
        Long count=jdbc.queryForObject("SELECT count(*) "+predicate,Long.class,keyword.strip(),keyword.strip());
        var rows=jdbc.query("SELECT c.cruise_id,c.cruise_code,c.cruise_name,s.ship_name,c.departure_datetime,c.return_datetime,u.username "+predicate
                        +" ORDER BY c.departure_datetime,c.cruise_id LIMIT ? OFFSET ?",
                (rs,i)->new PlanningTask(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getTimestamp(5).toInstant(),rs.getTimestamp(6).toInstant(),rs.getString(7)),
                keyword.strip(),keyword.strip(),size,page*size);
        long total=count==null?0:count;
        return ApiResponse.success(new PlanningTasks(rows,total,(int)((total+size-1)/size),page));
    }

    @GetMapping("/operating-budgets")
    public ApiResponse<List<CruisePreparationService.SubmittedBudget>> operatingBudgets(
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparation.operatingBudgetReviews(principal));
    }

    @GetMapping("/operating-budgets/{cruiseId}/history")
    public ApiResponse<List<CruisePreparationService.BudgetEvent>> budgetHistory(
            @PathVariable UUID cruiseId,@AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparation.operatingBudgetHistory(cruiseId,principal));
    }

    @GetMapping
    public ApiResponse<List<GroupReviewSummary>> list(@AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparation.submittedGroupReviews(principal.getUserId()));
    }

    @GetMapping("/{cruiseId}/{sectionCode}")
    public ApiResponse<GroupReview> detail(@PathVariable UUID cruiseId, @PathVariable String sectionCode,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        return ApiResponse.success(preparation.submittedGroupReview(cruiseId, sectionCode, principal.getUserId()));
    }

    @PostMapping("/{cruiseId}/{sectionCode}/confirm")
    public ApiResponse<Void> confirm(@PathVariable UUID cruiseId, @PathVariable String sectionCode,
            @Valid @RequestBody CruisePreparationConfirmRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        preparation.submittedGroupReview(cruiseId, sectionCode, principal.getUserId());
        preparation.confirmSection(cruiseId, sectionCode, request, principal.getUserId(), principal.getUsername());
        return ApiResponse.success(null);
    }

    @PostMapping("/{cruiseId}/{sectionCode}/return")
    public ApiResponse<Void> requestChanges(@PathVariable UUID cruiseId, @PathVariable String sectionCode,
            @Valid @RequestBody CruisePreparationReturnRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        preparation.submittedGroupReview(cruiseId, sectionCode, principal.getUserId());
        preparation.returnSection(cruiseId, sectionCode, request, principal.getUserId());
        return ApiResponse.success(null);
    }

    @PostMapping("/{cruiseId}/{sectionCode}/reject")
    public ApiResponse<Void> reject(@PathVariable UUID cruiseId, @PathVariable String sectionCode,
            @Valid @RequestBody CruisePreparationReturnRequest request,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        preparation.submittedGroupReview(cruiseId, sectionCode, principal.getUserId());
        preparation.rejectSection(cruiseId, sectionCode, request, principal.getUserId());
        return ApiResponse.success(null);
    }
}
