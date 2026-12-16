package com.casms.coreiam;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.ReportingSettlementDtos.*;

@RestController
@RequestMapping("/api")
class ReportingSettlementApi {
    private final ReportingSettlementService service;

    ReportingSettlementApi(ReportingSettlementService service) {
        this.service = service;
    }

    // --- BE07-05: Actual Cost Verification Workflow ---
    @PostMapping("/cruises/{cruiseId}/costs/{costId}/submit-actual")
    CruiseCostVerificationView submitActualCost(@AuthenticationPrincipal CorePrincipal actor,
                                                @PathVariable UUID cruiseId,
                                                @PathVariable UUID costId,
                                                @RequestBody ActualCostSubmitRequest body) {
        return service.submitActualCost(actor, cruiseId, costId, body);
    }

    @PostMapping("/cruises/{cruiseId}/costs/{costId}/verify")
    CruiseCostVerificationView verifyActualCost(@AuthenticationPrincipal CorePrincipal actor,
                                                @PathVariable UUID cruiseId,
                                                @PathVariable UUID costId,
                                                @RequestBody ActualCostVerifyRequest body) {
        return service.verifyActualCost(actor, cruiseId, costId, body);
    }

    @PostMapping("/cruises/{cruiseId}/costs/{costId}/return")
    CruiseCostVerificationView returnActualCost(@AuthenticationPrincipal CorePrincipal actor,
                                                @PathVariable UUID cruiseId,
                                                @PathVariable UUID costId,
                                                @RequestBody ActualCostReturnRequest body) {
        return service.returnActualCost(actor, cruiseId, costId, body);
    }

    // --- BE07-06: Supplier Settlement ---
    @PostMapping("/internal/finance/cruises/{cruiseId}/settlements/generate")
    @ResponseStatus(HttpStatus.CREATED)
    List<SupplierSettlementView> generateSettlements(@AuthenticationPrincipal CorePrincipal actor,
                                                     @PathVariable UUID cruiseId) {
        return service.generateCruiseSettlements(actor, cruiseId);
    }

    @GetMapping("/internal/finance/settlements")
    List<SupplierSettlementView> listSettlements(@AuthenticationPrincipal CorePrincipal actor,
                                                 @RequestParam(required = false) UUID cruiseId,
                                                 @RequestParam(required = false) UUID supplierId,
                                                 @RequestParam(required = false) String status) {
        return service.listSettlements(actor, cruiseId, supplierId, status);
    }

    @GetMapping("/internal/finance/settlements/{id}")
    SupplierSettlementView getSettlement(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getSettlement(actor, id);
    }

    @PostMapping("/internal/finance/settlements/{id}/finalize")
    SupplierSettlementView finalizeSettlement(@AuthenticationPrincipal CorePrincipal actor,
                                              @PathVariable UUID id,
                                              @RequestBody SettlementFinalizeRequest body) {
        return service.finalizeSettlement(actor, id, body);
    }

    @PostMapping("/internal/finance/settlements/{id}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    SupplierSettlementView recordSettlementPayment(@AuthenticationPrincipal CorePrincipal actor,
                                                   @PathVariable UUID id,
                                                   @RequestBody SettlementPaymentRequest body) {
        return service.recordSettlementPayment(actor, id, body);
    }

    @PostMapping("/internal/finance/settlements/{id}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    SupplierSettlementView addSettlementAdjustment(@AuthenticationPrincipal CorePrincipal actor,
                                                   @PathVariable UUID id,
                                                   @RequestBody SettlementAdjustmentRequest body) {
        return service.addSettlementAdjustment(actor, id, body);
    }

    // --- BE07-04, BE07-07, BE07-12: Finance & Supplier Detailed Dashboards ---
    @GetMapping("/internal/finance/dashboard")
    FinanceDashboardView financeDashboard(@AuthenticationPrincipal CorePrincipal actor,
                                          @RequestParam(required = false) LocalDate from,
                                          @RequestParam(required = false) LocalDate to,
                                          @RequestParam(required = false) String dateBasis,
                                          @RequestParam(required = false) UUID cruiseId) {
        return service.financeDashboard(actor, from, to, dateBasis, cruiseId);
    }

    @GetMapping("/internal/finance/suppliers/{supplierId}/statement")
    SupplierFinancialStatement supplierStatement(@AuthenticationPrincipal CorePrincipal actor,
                                                 @PathVariable UUID supplierId,
                                                 @RequestParam(required = false) LocalDate from,
                                                 @RequestParam(required = false) LocalDate to) {
        return service.supplierFinancialStatement(actor, supplierId, from, to);
    }

    @GetMapping("/internal/finance/supplier-payables")
    SupplierPayablesPage supplierPayables(@AuthenticationPrincipal CorePrincipal actor,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        return service.supplierPayables(actor, page, size);
    }

    @GetMapping("/internal/suppliers/{supplierId}/dashboard")
    SupplierDetailedDashboard asmSupplierDashboard(@AuthenticationPrincipal CorePrincipal actor,
                                                   @PathVariable UUID supplierId,
                                                   @RequestParam(required = false) LocalDate from,
                                                   @RequestParam(required = false) LocalDate to,
                                                   @RequestParam(required = false) String dateBasis) {
        return service.asmSupplierDashboard(actor, supplierId, from, to, dateBasis);
    }

    @GetMapping("/supplier/me/analytics")
    SupplierDetailedDashboard ownSupplierAnalytics(@AuthenticationPrincipal CorePrincipal actor,
                                                   @RequestParam(required = false) LocalDate from,
                                                   @RequestParam(required = false) LocalDate to,
                                                   @RequestParam(required = false) String dateBasis) {
        return service.ownSupplierAnalytics(actor, from, to, dateBasis);
    }

    // --- BE07-08..14: Remaining 6 Role Dashboards ---
    @GetMapping("/dashboards/cruise-manager")
    CruiseManagerDashboardView cruiseManagerDashboard(@AuthenticationPrincipal CorePrincipal actor) {
        return service.cruiseManagerDashboard(actor);
    }

    @GetMapping("/dashboards/operations")
    OperationsDashboardView operationsDashboard(@AuthenticationPrincipal CorePrincipal actor,
                                                @RequestParam(required = false) LocalDate from,
                                                @RequestParam(required = false) LocalDate to,
                                                @RequestParam(required = false) String status,
                                                @RequestParam(required = false) String saleControl,
                                                @RequestParam(required = false) UUID planningOwnerId,
                                                @RequestParam(required = false) UUID shipId,
                                                @RequestParam(required = false) String blockerCategory) {
        return service.operationsDashboard(actor, from, to, status, saleControl, planningOwnerId, shipId, blockerCategory);
    }

    @GetMapping("/dashboards/ship-manager")
    ShipManagerDashboardView shipManagerDashboard(@AuthenticationPrincipal CorePrincipal actor) {
        return service.shipManagerDashboard(actor);
    }

    @GetMapping("/dashboards/staff-manager")
    StaffManagerDashboardView staffManagerDashboard(@AuthenticationPrincipal CorePrincipal actor) {
        return service.staffManagerDashboard(actor);
    }

    @GetMapping("/dashboards/admin")
    AdminDashboardView adminDashboard(@AuthenticationPrincipal CorePrincipal actor) {
        return service.adminDashboard(actor);
    }

    @GetMapping("/passenger/me/workspace")
    PassengerWorkspaceView passengerWorkspace(@AuthenticationPrincipal CorePrincipal actor) {
        return service.passengerWorkspace(actor);
    }
}
