package com.casms.coreiam;

import java.time.Instant;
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

    @GetMapping("/cruises/{cruiseId}/costs/{costId}/history")
    List<CruiseCostHistoryView> costHistory(@AuthenticationPrincipal CorePrincipal actor,
                                            @PathVariable UUID cruiseId,
                                            @PathVariable UUID costId) {
        return service.listCostHistory(actor, cruiseId, costId);
    }

    @GetMapping("/internal/finance/costs")
    List<CruiseCostVerificationView> financeCostQueue(@AuthenticationPrincipal CorePrincipal actor,
                                                      @RequestParam(required = false) UUID cruiseId,
                                                      @RequestParam(required = false) String verificationStatus,
                                                      @RequestParam(required = false) String costGroup,
                                                      @RequestParam(required = false) String costType) {
        return service.listFinanceCosts(actor, cruiseId, verificationStatus, costGroup, costType);
    }

    // --- BE07-06 & CLEAN06-07: Supplier Settlement ---
    @GetMapping("/internal/finance/cruises/{cruiseId}/settlement-readiness")
    SettlementReadinessView settlementReadiness(@AuthenticationPrincipal CorePrincipal actor,
                                                @PathVariable UUID cruiseId) {
        return service.evaluateSettlementReadiness(actor, cruiseId);
    }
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

    // --- BE07-04, BE07-07, BE07-12 & CLEAN06: Finance, Bank Transactions & Supplier Statements ---
    @GetMapping("/internal/finance/bank-transactions")
    List<BankTransactionView> bankTransactions(@AuthenticationPrincipal CorePrincipal actor,
                                               @RequestParam(required = false) LocalDate from,
                                               @RequestParam(required = false) LocalDate to,
                                               @RequestParam(required = false) UUID cruiseId,
                                               @RequestParam(required = false) String q) {
        return service.listBankTransactions(actor, from, to, cruiseId, q);
    }

    @GetMapping("/internal/finance/bank-transactions/{id}")
    BankTransactionView bankTransactionDetail(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getBankTransaction(actor, id);
    }

    @GetMapping("/internal/finance/reconciliations")
    FinanceReconciliationsPage financeReconciliations(@AuthenticationPrincipal CorePrincipal actor,
                                                      @RequestParam(required = false) String metric,
                                                      @RequestParam(required = false) LocalDate from,
                                                      @RequestParam(required = false) LocalDate to,
                                                      @RequestParam(required = false) String dateBasis,
                                                      @RequestParam(required = false) UUID cruiseId,
                                                      @RequestParam(required = false) UUID shipId,
                                                      @RequestParam(required = false) String status,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return service.financeReconciliations(actor, metric, from, to, dateBasis, cruiseId, shipId, status, page, size);
    }

    @GetMapping("/internal/finance/reconciliations/{id}")
    ReconciliationDetailView reconciliationDetail(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getReconciliationDetail(actor, id);
    }

    @PostMapping("/internal/finance/reconciliations/{id}/resolve")
    ReconciliationDetailView resolveReconciliation(@AuthenticationPrincipal CorePrincipal actor,
                                                   @PathVariable UUID id,
                                                   @RequestBody ReconciliationResolveRequest body) {
        return service.resolveReconciliation(actor, id, body);
    }

    @GetMapping("/internal/finance/dashboard")
    FinanceDashboardView financeDashboard(@AuthenticationPrincipal CorePrincipal actor,
                                          @RequestParam(required = false) LocalDate from,
                                          @RequestParam(required = false) LocalDate to,
                                          @RequestParam(required = false) String dateBasis,
                                          @RequestParam(required = false) UUID cruiseId,
                                          @RequestParam(required = false) UUID shipId,
                                          @RequestParam(required = false) String status) {
        return service.financeDashboard(actor, from, to, dateBasis, cruiseId, shipId, status);
    }

    @GetMapping("/internal/finance/suppliers/{supplierId}/statement")
    SupplierFinancialStatement supplierStatement(@AuthenticationPrincipal CorePrincipal actor,
                                                 @PathVariable UUID supplierId,
                                                 @RequestParam(required = false) LocalDate from,
                                                 @RequestParam(required = false) LocalDate to,
                                                 @RequestParam(required = false) String dateBasis) {
        return service.supplierFinancialStatement(actor, supplierId, from, to, dateBasis);
    }

    @GetMapping("/internal/finance/supplier-payables")
    SupplierPayablesPage supplierPayables(@AuthenticationPrincipal CorePrincipal actor,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          @RequestParam(required = false) String supplierKind,
                                          @RequestParam(required = false) String settlementStatus,
                                          @RequestParam(required = false) String q) {
        return service.supplierPayables(actor, page, size, supplierKind, settlementStatus, q);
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
                                                @RequestParam(required = false) Instant windowFrom,
                                                @RequestParam(required = false) Instant windowToExclusive,
                                                @RequestParam(required = false) String status,
                                                @RequestParam(required = false) String saleControl,
                                                @RequestParam(required = false) UUID planningOwnerId,
                                                @RequestParam(required = false) UUID shipId,
                                                @RequestParam(required = false) String blockerCategory) {
        return service.operationsDashboard(actor, from, to, windowFrom, windowToExclusive,
                status, saleControl, planningOwnerId, shipId, blockerCategory);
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
    PassengerWorkspaceView passengerWorkspace(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) String bookingStatus,
            @RequestParam(required = false) String cruisePhase) {
        return service.passengerWorkspace(actor, bookingStatus, cruisePhase);
    }
}
