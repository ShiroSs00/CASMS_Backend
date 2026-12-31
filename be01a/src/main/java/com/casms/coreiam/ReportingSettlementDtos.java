package com.casms.coreiam;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ReportingSettlementDtos {

    record ReportMetadata(String dateBasis, String from, String to, String timezone,
                          String currency, Instant asOf, String dataCompleteness, String metricSemantics) {}

    // --- BE07-05 & CLEAN06-05: Actual Cost Verification ---
    record ActualCostSubmitRequest(Long actualVnd, String evidenceRef, String note, Long revision) {}
    record ActualCostVerifyRequest(Long revision, String note) {}
    record ActualCostReturnRequest(Long revision, String reason) {}
    record CruiseCostVerificationView(UUID id, UUID cruiseId, String costGroup, String costType, String description,
                                      long estimatedVnd, Long actualVnd, String verificationStatus,
                                      String evidenceRef, UUID submittedBy, Instant submittedAt,
                                      UUID verifiedBy, Instant verifiedAt, String returnReason, long revision,
                                      String cruiseCode, String cruiseTitle) {
        CruiseCostVerificationView(UUID id, UUID cruiseId, String costGroup, String costType, String description,
                                   long estimatedVnd, Long actualVnd, String verificationStatus,
                                   String evidenceRef, UUID submittedBy, Instant submittedAt,
                                   UUID verifiedBy, Instant verifiedAt, String returnReason, long revision) {
            this(id, cruiseId, costGroup, costType, description, estimatedVnd, actualVnd, verificationStatus,
                    evidenceRef, submittedBy, submittedAt, verifiedBy, verifiedAt, returnReason, revision, null, null);
        }
    }
    record CruiseCostHistoryView(UUID id, UUID cruiseCostId, UUID cruiseId, String action,
                                 Long previousActualVnd, Long newActualVnd,
                                 String previousStatus, String newStatus,
                                 String evidenceRef, String note, UUID actorUserId, Instant occurredAt) {}
    record SettlementReadinessView(UUID cruiseId, String cruiseCode, String cruiseStatus, boolean ready,
                                   List<String> blockingIssues, List<String> warningIssues,
                                   int commercialSourceCount, int crewSourceCount,
                                   List<UUID> affectedSupplierIds, List<String> requiredActions) {}
    record BankTransactionView(UUID id, UUID providerEventId, UUID bookingId, String bookingCode,
                               UUID cruiseId, String cruiseCode, String bankReferenceCode,
                               String maskedAccount, long amountVnd, String currency,
                               Instant verifiedAt, Instant transactionAt) {}
    record ReconciliationDetailView(UUID id, UUID providerEventId, String providerEventExternalId,
                                    UUID bookingId, String bookingCode, UUID cruiseId,
                                    String exceptionType, long receivedAmountVnd, Long expectedAmountVnd,
                                    long unallocatedAmountVnd, boolean refundRequired, String status,
                                    String resolutionNote, UUID resolvedBy, Instant resolvedAt, Instant createdAt) {}
    record FinanceReconciliationItem(UUID reconciliationId, UUID providerEventId, String providerEventExternalId,
                                     Instant createdAt, String exceptionType, String status,
                                     long receivedAmountVnd, Long expectedAmountVnd, long contributionVnd,
                                     boolean refundRequired, UUID bookingId, String bookingCode,
                                     UUID cruiseId, String cruiseCode, UUID shipId, String shipName,
                                     String resolutionNote, Instant resolvedAt) {}
    record FinanceReconciliationsPage(ReportMetadata meta, String metric, String appliedScope,
                                      List<String> appliedFilters, List<String> ignoredFilters,
                                      long totalElements, long totalContributionVnd,
                                      int page, int size, List<FinanceReconciliationItem> items) {}

    // --- BE07-06 & BE-SETTLE-01: Supplier Settlement ---
    record SettlementFinalizeRequest(Long revision, String dueDate) {
        SettlementFinalizeRequest(Long revision) {
            this(revision, (String) null);
        }
    }
    record SettlementPaymentRequest(UUID clientPaymentId, Long amountVnd, LocalDate paymentDate,
                                    String evidenceRef, String note) {}
    record SettlementAdjustmentRequest(Long revision, Long amountVnd, String reason) {}
    record SettlementLineView(UUID id, String sourceType, UUID sourceRefId, String description,
                              long grossVnd, long commissionVnd, long payableVnd, String adjustmentReason,
                              UUID createdBy, Instant createdAt) {}
    record SettlementPaymentView(UUID id, UUID clientPaymentId, long amountVnd, LocalDate paymentDate,
                                 String evidenceRef, String note, UUID recordedBy, Instant recordedAt) {}
    record SupplierSettlementView(UUID id, String settlementCode, UUID cruiseId, UUID supplierId,
                                  String settlementType, String status, String paymentProgressStatus,
                                  long grossAmountVnd, long commissionAmountVnd, long payableAmountVnd,
                                  long adjustmentAmountVnd, long approvedAmountVnd,
                                  long paidAmountVnd, long outstandingAmountVnd,
                                  long revision, UUID createdBy, Instant createdAt,
                                  UUID finalizedBy, Instant finalizedAt,
                                  List<SettlementLineView> lines, List<SettlementPaymentView> payments,
                                  String supplierName, String cruiseCode,
                                  String obligationStatus, boolean canRecordPayment,
                                  LocalDate dueDate, String dueDateStatus, Boolean isOverdue, Integer overdueDays) {
        SupplierSettlementView(UUID id, String settlementCode, UUID cruiseId, UUID supplierId,
                               String settlementType, String status, String paymentProgressStatus,
                               long grossAmountVnd, long commissionAmountVnd, long payableAmountVnd,
                               long adjustmentAmountVnd, long approvedAmountVnd,
                               long paidAmountVnd, long outstandingAmountVnd,
                               long revision, UUID createdBy, Instant createdAt,
                               UUID finalizedBy, Instant finalizedAt,
                               List<SettlementLineView> lines, List<SettlementPaymentView> payments,
                               String supplierName, String cruiseCode,
                               String obligationStatus, boolean canRecordPayment) {
            this(id, settlementCode, cruiseId, supplierId, settlementType, status, paymentProgressStatus,
                    grossAmountVnd, commissionAmountVnd, payableAmountVnd, adjustmentAmountVnd, approvedAmountVnd,
                    paidAmountVnd, outstandingAmountVnd, revision, createdBy, createdAt, finalizedBy, finalizedAt,
                    lines, payments, supplierName, cruiseCode, obligationStatus, canRecordPayment,
                    null, "NOT_APPLICABLE", Boolean.FALSE, 0);
        }
        SupplierSettlementView(UUID id, String settlementCode, UUID cruiseId, UUID supplierId,
                               String settlementType, String status, String paymentProgressStatus,
                               long grossAmountVnd, long commissionAmountVnd, long payableAmountVnd,
                               long adjustmentAmountVnd, long approvedAmountVnd,
                               long paidAmountVnd, long outstandingAmountVnd,
                               long revision, UUID createdBy, Instant createdAt,
                               UUID finalizedBy, Instant finalizedAt,
                               List<SettlementLineView> lines, List<SettlementPaymentView> payments,
                               String supplierName, String cruiseCode) {
            this(id, settlementCode, cruiseId, supplierId, settlementType, status, paymentProgressStatus,
                    grossAmountVnd, commissionAmountVnd, payableAmountVnd, adjustmentAmountVnd, approvedAmountVnd,
                    paidAmountVnd, outstandingAmountVnd, revision, createdBy, createdAt, finalizedBy, finalizedAt,
                    lines, payments, supplierName, cruiseCode, null,
                    "FINALIZED".equals(status) && outstandingAmountVnd > 0L);
        }
        SupplierSettlementView(UUID id, String settlementCode, UUID cruiseId, UUID supplierId,
                               String settlementType, String status, String paymentProgressStatus,
                               long grossAmountVnd, long commissionAmountVnd, long payableAmountVnd,
                               long adjustmentAmountVnd, long approvedAmountVnd,
                               long paidAmountVnd, long outstandingAmountVnd,
                               long revision, UUID createdBy, Instant createdAt,
                               UUID finalizedBy, Instant finalizedAt,
                               List<SettlementLineView> lines, List<SettlementPaymentView> payments) {
            this(id, settlementCode, cruiseId, supplierId, settlementType, status, paymentProgressStatus,
                    grossAmountVnd, commissionAmountVnd, payableAmountVnd, adjustmentAmountVnd, approvedAmountVnd,
                    paidAmountVnd, outstandingAmountVnd, revision, createdBy, createdAt, finalizedBy, finalizedAt,
                    lines, payments, null, null);
        }
    }

    // --- BE-01 & BE-SETTLE-01: Canonical Per-Grain Supplier Obligation Breakdown ---
    record SupplierObligationGrain(UUID supplierId, UUID cruiseId, String cruiseCode, String cruiseStatus,
                                   String settlementType, UUID settlementId, String settlementCode,
                                   String settlementStatus, String obligationStatus, String paymentProgressStatus,
                                   boolean canRecordPayment, String readinessBlocker,
                                   long baseAmountVnd, long adjustmentVnd, long finalizedApprovedVnd,
                                   long plannedCommittedVnd, long inProgressVnd, long pendingSettlementVnd,
                                   long paidVnd, long outstandingFinalizedVnd, long totalOpenObligationVnd,
                                   long discrepancyVnd,
                                   LocalDate dueDate, String dueDateStatus, Boolean isOverdue, Integer overdueDays,
                                   long overdueFinalizedVnd, long unknownDueDateOutstandingVnd) {
        SupplierObligationGrain(UUID supplierId, UUID cruiseId, String cruiseCode, String cruiseStatus,
                                String settlementType, UUID settlementId, String settlementCode,
                                String settlementStatus, String obligationStatus, String paymentProgressStatus,
                                boolean canRecordPayment, String readinessBlocker,
                                long baseAmountVnd, long adjustmentVnd, long finalizedApprovedVnd,
                                long plannedCommittedVnd, long inProgressVnd, long pendingSettlementVnd,
                                long paidVnd, long outstandingFinalizedVnd, long totalOpenObligationVnd,
                                long discrepancyVnd) {
            this(supplierId, cruiseId, cruiseCode, cruiseStatus, settlementType, settlementId, settlementCode,
                    settlementStatus, obligationStatus, paymentProgressStatus, canRecordPayment, readinessBlocker,
                    baseAmountVnd, adjustmentVnd, finalizedApprovedVnd, plannedCommittedVnd, inProgressVnd,
                    pendingSettlementVnd, paidVnd, outstandingFinalizedVnd, totalOpenObligationVnd, discrepancyVnd,
                    null, "NOT_APPLICABLE", Boolean.FALSE, 0, 0L, 0L);
        }
    }

    // --- BE07-04 & BE07-12: Supplier & ASM Detailed Dashboard (Single Canonical Engine) ---
    record ProductUsageSummary(UUID productId, String productCode, String productName, String unit, long totalQuantity) {}
    record SupplierCruiseSummary(UUID cruiseId, String cruiseCode, String cruiseStatus,
                                 int eligiblePassengers, int servedPassengers, BigDecimal utilizationPercent,
                                 int attendedPassengers, long productQuantity,
                                 long grossVnd, long commissionVnd, long payableVnd) {}
    record SupplierDetailedDashboard(ReportMetadata meta, UUID supplierId, String supplierName, String supplierKind,
                                     int activeOfferings, int activeMenus, int activeProducts,
                                     int activeContracts, int expiringContracts,
                                     int upcomingCruises, int inProgressCruises, int completedCruises,
                                     int distinctEligiblePassengers, int distinctServedPassengers,
                                     BigDecimal utilizationPercent, int validUsageEvents,
                                     long totalProductQuantity, BigDecimal avgQuantityPerServedPassenger,
                                     int distinctAttendedPassengers, int onboardAttendanceEvents,
                                     int onshoreAttendanceEvents,
                                     long commercialGrossVnd, long commercialCommissionVnd,
                                     long commercialPayableVnd, long crewRentalPayableVnd,
                                     long totalPayableVnd, long settledPaidVnd, long outstandingPayableVnd,
                                     List<ProductUsageSummary> productBreakdown,
                                     List<SupplierCruiseSummary> cruiseBreakdown,
                                     long plannedCommittedVnd, long inProgressVnd, long pendingSettlementVnd,
                                     long finalizedApprovedVnd, long outstandingFinalizedVnd,
                                     long totalOpenObligationVnd, long adjustmentVnd, long discrepancyVnd,
                                     List<SupplierObligationGrain> obligationBreakdown,
                                     long overdueFinalizedVnd, long unknownDueDateOutstandingVnd) {
        SupplierDetailedDashboard(ReportMetadata meta, UUID supplierId, String supplierName, String supplierKind,
                                  int activeOfferings, int activeMenus, int activeProducts,
                                  int activeContracts, int expiringContracts,
                                  int upcomingCruises, int inProgressCruises, int completedCruises,
                                  int distinctEligiblePassengers, int distinctServedPassengers,
                                  BigDecimal utilizationPercent, int validUsageEvents,
                                  long totalProductQuantity, BigDecimal avgQuantityPerServedPassenger,
                                  int distinctAttendedPassengers, int onboardAttendanceEvents,
                                  int onshoreAttendanceEvents,
                                  long commercialGrossVnd, long commercialCommissionVnd,
                                  long commercialPayableVnd, long crewRentalPayableVnd,
                                  long totalPayableVnd, long settledPaidVnd, long outstandingPayableVnd,
                                  List<ProductUsageSummary> productBreakdown,
                                  List<SupplierCruiseSummary> cruiseBreakdown) {
            this(meta, supplierId, supplierName, supplierKind, activeOfferings, activeMenus, activeProducts,
                    activeContracts, expiringContracts, upcomingCruises, inProgressCruises, completedCruises,
                    distinctEligiblePassengers, distinctServedPassengers, utilizationPercent, validUsageEvents,
                    totalProductQuantity, avgQuantityPerServedPassenger, distinctAttendedPassengers,
                    onboardAttendanceEvents, onshoreAttendanceEvents, commercialGrossVnd, commercialCommissionVnd,
                    commercialPayableVnd, crewRentalPayableVnd, totalPayableVnd, settledPaidVnd,
                    outstandingPayableVnd, productBreakdown, cruiseBreakdown,
                    0L, 0L, 0L, 0L, 0L, outstandingPayableVnd, 0L, 0L, List.of(), 0L, 0L);
        }
    }

    // --- BE07-07: Finance Officer Dashboard & Supplier Statement ---
    record CabinTypeRevenueRow(UUID cabinTypeId, String cabinTypeCode, int soldCabins, int passengers, long roomRevenueVnd) {}
    record SupplierCommissionRow(UUID supplierId, String supplierName, long grossVnd, long commissionVnd, long payableVnd) {}
    record CruiseFinanceRow(UUID cruiseId, String cruiseCode, String status, int confirmedBookings, int paidPassengers,
                            long roomRevenueVnd, long packageGrossVnd, long companyCommissionVnd,
                            long companyRevenueVnd, long estimatedCostVnd, Long verifiedActualCostVnd, Long actualProfitVnd) {}
    record MetricScopeInfo(String scope, String effectiveDateBasis,
                           List<String> appliedFilters, List<String> ignoredFilters, String note) {}
    record FinanceDashboardView(ReportMetadata meta, int confirmedBookings, int paidPassengers, int soldCabins,
                                long verifiedReceiptsVnd, long unmatchedReceiptsVnd,
                                long roomRevenueVnd, long packageGrossVnd, long companyCommissionVnd,
                                long companyRevenueVnd, long commercialSupplierPayableVnd, long crewSupplierPayableVnd,
                                long estimatedManagementCostVnd, long estimatedOperatingCostVnd,
                                Long verifiedManagementCostVnd, Long verifiedOperatingCostVnd, Long realizedProfitVnd,
                                List<CabinTypeRevenueRow> revenueByCabinType,
                                List<SupplierCommissionRow> commissionBySupplier,
                                List<CruiseFinanceRow> revenueByCruise,
                                Map<String, Long> reconciliationCounts,
                                Map<String, Long> settlementStatusCounts,
                                long confirmedBookingValueVnd, long matchedReceiptsVnd, long unallocatedReceiptsVnd,
                                long underpaidAmountVnd, long overpaymentExcessVnd,
                                int completeCruiseCount, int incompleteCruiseCount,
                                Long completedRealizedProfitSubtotalVnd,
                                Long verifiedManagementCostSubtotalVnd,
                                Long verifiedOperatingCostSubtotalVnd,
                                Map<String, MetricScopeInfo> scopes) {}
    record SupplierFinancialStatement(ReportMetadata meta, UUID supplierId, String supplierName,
                                      long commercialGrossVnd, long commercialCommissionVnd,
                                      long commercialPayableVnd, long crewRentalPayableVnd,
                                      long totalPayableVnd, long approvedSettlementVnd,
                                      long paidVnd, long outstandingVnd,
                                      List<SupplierSettlementView> settlements,
                                      long plannedCommittedVnd, long inProgressVnd, long pendingSettlementVnd,
                                      long outstandingFinalizedVnd, long totalOpenObligationVnd,
                                      long adjustmentVnd, long discrepancyVnd,
                                      List<SupplierObligationGrain> obligationBreakdown,
                                      long overdueFinalizedVnd, long unknownDueDateOutstandingVnd) {
        SupplierFinancialStatement(ReportMetadata meta, UUID supplierId, String supplierName,
                                   long commercialGrossVnd, long commercialCommissionVnd,
                                   long commercialPayableVnd, long crewRentalPayableVnd,
                                   long totalPayableVnd, long approvedSettlementVnd,
                                   long paidVnd, long outstandingVnd,
                                   List<SupplierSettlementView> settlements) {
            this(meta, supplierId, supplierName, commercialGrossVnd, commercialCommissionVnd,
                    commercialPayableVnd, crewRentalPayableVnd, totalPayableVnd, approvedSettlementVnd,
                    paidVnd, outstandingVnd, settlements, 0L, 0L, 0L, 0L, outstandingVnd, 0L, 0L, List.of(), 0L, 0L);
        }
    }
    record SupplierPayableSummaryRow(UUID supplierId, String supplierName, String supplierKind,
                                     long accruedPayableVnd, long approvedSettlementVnd,
                                     long paidVnd, long outstandingVnd,
                                     long unsettledAccruedVnd, long discrepancyVnd,
                                     long plannedCommittedVnd, long inProgressVnd, long pendingSettlementVnd,
                                     long outstandingFinalizedVnd, long totalOpenObligationVnd,
                                     long adjustmentVnd,
                                     long overdueFinalizedVnd, long unknownDueDateOutstandingVnd) {
        SupplierPayableSummaryRow(UUID supplierId, String supplierName, String supplierKind,
                                  long accruedPayableVnd, long approvedSettlementVnd,
                                  long paidVnd, long outstandingVnd,
                                  long unsettledAccruedVnd, long discrepancyVnd) {
            this(supplierId, supplierName, supplierKind, accruedPayableVnd, approvedSettlementVnd,
                    paidVnd, outstandingVnd, unsettledAccruedVnd, discrepancyVnd,
                    0L, 0L, 0L, 0L, outstandingVnd, 0L, 0L, 0L);
        }
    }
    record SupplierPayablesPage(ReportMetadata meta, long totalAccruedPayableVnd, long totalPaidVnd,
                                long totalOutstandingVnd, long totalSuppliers, int page, int size,
                                List<SupplierPayableSummaryRow> items,
                                long totalFinalizedApprovedVnd, long totalFinalizedOutstandingVnd,
                                long totalPendingSettlementVnd, long totalPlannedCommittedVnd,
                                long totalInProgressVnd, long totalOpenObligationVnd,
                                long totalDiscrepancyVnd,
                                long totalOverdueFinalizedVnd, long totalUnknownDueDateOutstandingVnd) {
        SupplierPayablesPage(ReportMetadata meta, long totalAccruedPayableVnd, long totalPaidVnd,
                             long totalOutstandingVnd, long totalSuppliers, int page, int size,
                             List<SupplierPayableSummaryRow> items) {
            this(meta, totalAccruedPayableVnd, totalPaidVnd, totalOutstandingVnd, totalSuppliers, page, size, items,
                    0L, 0L, 0L, 0L, 0L, totalOutstandingVnd, 0L, 0L, 0L);
        }
    }

    // --- BE07-08..14 & CLEAN05-01/09: Remaining 6 Role Dashboards ---
    record CruiseManagerItem(UUID cruiseId, String code, String title, String status, Instant departureAt,
                             long estimatedCostVnd, long confirmedRoomRevenueVnd, long confirmedCommissionVnd,
                             String saleControl, Instant returnAt, Instant saleOpenAt, Instant saleCloseAt,
                             UUID shipId, String shipCode, int maxPassengers, int confirmedPassengers,
                             boolean missingPricing, boolean missingTeams, boolean missingItinerary,
                             int blockerCount, String latestReviewDecision, String latestReviewReason,
                             Long estimatedRoomRevenueVnd) {}
    record CruiseManagerDashboardView(ReportMetadata meta, int draftCount, int pendingApprovalCount,
                                      int approvedCount, int inProgressCount, int completedCount,
                                      int returnedCount, int openSaleCount, int upcomingDepartureCount,
                                      List<CruiseManagerItem> cruises) {}

    record OperationsCruiseItem(UUID cruiseId, String code, String status, String saleControl,
                                Instant departureAt, String inspectionStatus,
                                boolean hasAsm, boolean hasStaffManager, int openOfflineReviews,
                                String title, UUID shipId, String shipCode, UUID planningOwnerId,
                                Instant returnAt, int blockerCount, List<String> blockerCategories,
                                String latestReviewDecision, Instant latestReviewAt,
                                String shipName, String planningOwnerName,
                                UUID asmUserId, String asmName,
                                UUID staffManagerUserId, String staffManagerName,
                                Instant saleOpenAt, Instant saleCloseAt,
                                String saleState, boolean sellable,
                                boolean transactionReady, String transactionNotReadyReason) {}
    record OperationsDashboardView(ReportMetadata meta, int approvalQueueCount, int openSaleCount,
                                   int inProgressCount, int completedCount, int totalOpenOfflineReviews,
                                   List<OperationsCruiseItem> cruises,
                                   int sellableTransactionReadyCount,
                                   int openSaleNotTransactionReadyCount) {}

    record ShipManagerShipItem(UUID shipId, String code, String name, String status,
                               int activeCabins, int posDeviceCount, int pendingInspections,
                               UUID modelVersionId, int operatingCapacity, boolean binaryAssetAvailable,
                               int inactiveCabins, Map<String, Integer> cabinCountByType,
                               int activeAreas, int inactiveAreas,
                               int inactivePosCount, int retiredPosCount,
                               int upcomingCruises, int scheduledMaintenanceCount,
                               List<String> resourceBlockers) {}
    record ShipManagerDashboardView(ReportMetadata meta, int managedShipCount, int totalActiveCabins,
                                    int totalPosDevices, int pendingInspectionsCount,
                                    List<ShipManagerShipItem> ships) {}

    record StaffManagerCruiseItem(UUID cruiseId, String code, String title, String status,
                                  int confirmedPassengers, int checkedInPassengers, int notCheckedInPassengers,
                                  int validUsageEvents, int attendanceEvents, int openOfflineReviews) {}
    record StaffManagerDashboardView(ReportMetadata meta, int assignedCruiseCount,
                                     int totalConfirmedPassengers, int totalCheckedInPassengers,
                                     int totalOpenOfflineReviews, List<StaffManagerCruiseItem> cruises) {}

    record AdminDashboardView(ReportMetadata meta, long totalAccounts, Map<String, Long> accountsByRole,
                              Map<String, Long> accountsByStatus, long activeCruiseAssignments,
                              long activeShipAssignments, String loginAuditStatus) {}

    record PassengerBookingSummary(UUID bookingId, String bookingCode, UUID cruiseId, String cruiseCode,
                                   String cruiseTitle, String cruiseStatus, Instant departureAt, Instant returnAt,
                                   String bookingStatus, String paymentStatus, int passengerCount,
                                   long totalAmountVnd, String packageName, int entitlementCount,
                                   Instant holdExpiresAt, boolean qrIssuanceAvailable,
                                   List<String> allowedActions) {}
    record PassengerWorkspaceView(ReportMetadata meta, int upcomingTripsCount, int completedTripsCount,
                                  List<PassengerBookingSummary> bookings) {}

    record ReconciliationResolveRequest(String resolutionNote, Boolean refundExecuted, String refundReference) {}

    private ReportingSettlementDtos() {}
}
