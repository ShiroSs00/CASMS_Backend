package com.casms.coreiam;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class BookingDtos {

    enum BookingStatus { PENDING_PAYMENT, CONFIRMED, EXPIRED, CANCELLED }
    enum PaymentStatus { UNPAID, PAID, EXCEPTION, REFUND_REQUIRED }
    enum AllocationStatus { HELD, CONFIRMED, RELEASED }

    // --- Public Quote (No Hold, Zero Internal Commission/Cost) ---
    record QuoteRoomSelection(UUID cruiseCabinId, Integer passengerCount) {}
    record QuoteRequest(UUID servicePackageId, List<QuoteRoomSelection> rooms) {}
    record QuoteRoomLine(UUID cruiseCabinId, UUID cabinTypeId, String cabinCode, String cabinTypeName,
                         int minOccupancy, int maxOccupancy, int passengerCount, long roomPriceVnd) {}
    record QuoteResponse(UUID cruiseId, UUID servicePackageId, String packageCode, String packageName,
                         int passengerCount, long roomTotalVnd, long packageUnitPriceVnd, long packageTotalVnd,
                         long totalAmountVnd, String currency, boolean sellable, boolean transactionReady,
                         List<QuoteRoomLine> rooms) {}

    // --- Booking Creation & Detail ---
    record PassengerInput(String fullName, LocalDate dateOfBirth, String nationality,
                          String identityDocumentType, String identityDocumentNumber, String contactPhone) {}
    record BookingRoomRequest(UUID cruiseCabinId, List<PassengerInput> passengers) {}
    record BookingCreateRequest(UUID cruiseId, UUID servicePackageId, List<BookingRoomRequest> rooms,
                                String bookerContactEmail) {
        BookingCreateRequest(UUID cruiseId, UUID servicePackageId, List<BookingRoomRequest> rooms) {
            this(cruiseId, servicePackageId, rooms, null);
        }
    }
    record BookingCancelRequest(Long revision, String reason) {}

    record BookingRoomView(UUID id, UUID cruiseCabinId, UUID cabinTypeId, String cabinCode, String cabinTypeName,
                           int minOccupancy, int maxOccupancy, long roomPriceSnapshotVnd, String allocationStatus) {}
    record BookingPassengerView(UUID id, UUID bookingRoomId, String fullName, LocalDate dateOfBirth,
                                String nationality, String passengerStatus, String checkinStatus) {}
    record PaymentInstructionView(UUID id, String provider, String bankName, String accountNumberMasked,
                                  String accountName, String paymentReference, long expectedAmountVnd,
                                  String currency, String qrUrl, Instant expiresAt, String status,
                                  String accountNumber) {
        PaymentInstructionView(UUID id, String provider, String bankName, String accountNumberMasked,
                               String accountName, String paymentReference, long expectedAmountVnd,
                               String currency, String qrUrl, Instant expiresAt, String status) {
            this(id, provider, bankName, accountNumberMasked, accountName, paymentReference,
                    expectedAmountVnd, currency, qrUrl, expiresAt, status, null);
        }
    }

    record BookingDetail(UUID id, String bookingCode, UUID cruiseId, UUID bookerUserId,
                         UUID servicePackageId, String packageCode, String packageName,
                         BookingStatus bookingStatus, PaymentStatus paymentStatus,
                         int passengerCount, long roomTotalVnd, long packageUnitPriceVnd,
                         long packageTotalVnd, long totalAmountVnd, String currency,
                         Instant holdExpiresAt, String paymentReference,
                         Instant createdAt, Instant confirmedAt, Instant cancelledAt, long revision,
                         List<BookingRoomView> rooms,
                         List<BookingPassengerView> passengers,
                         PaymentInstructionView paymentInstruction,
                         String cruiseCode, String cruiseTitle, String cruiseStatus,
                         Instant departureAt, Instant returnAt, String shipName,
                         long paidAmountVnd, int activeEntitlementCount,
                         boolean qrIssuanceAvailable, List<String> allowedActions) {}

    // --- Entitlements ---
    record EntitlementView(UUID id, UUID bookingId, UUID bookingPassengerId, UUID cruiseId,
                           UUID cruiseOfferingId, String offeringName, String entitlementSource,
                           String status, Instant validFrom, Instant validTo) {}

    // --- SePay Webhook (Real Provider Contract) ---
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SepayWebhookRequest(Long id, String gateway, String transactionDate, String accountNumber,
                               String code, String content, String transferType,
                               BigDecimal transferAmount, String referenceCode,
                               String description, String currency) {}
    record SepayWebhookResponse(boolean accepted, String processingStatus, UUID eventId,
                                UUID bookingId, String message) {
        @com.fasterxml.jackson.annotation.JsonProperty("success")
        public boolean success() {
            return accepted;
        }
    }

    // --- Hold Expiry Job ---
    record HoldExpiryResult(int expiredCount, Instant executedAt) {}

    // --- Finance Summary (Confirmed Booking Revenue != Realized Operating Revenue; Actual Cost/Profit NULL) ---
    record CruiseFinanceSummary(UUID cruiseId,
                                int confirmedBookingsCount,
                                int confirmedPassengersCount,
                                long grossCustomerReceiptsVnd,
                                long confirmedRoomRevenueVnd,
                                long confirmedGrossPackageRevenueVnd,
                                long confirmedCompanyCommissionVnd,
                                long confirmedSupplierPayableVnd,
                                long confirmedCompanyRevenueVnd,
                                long estimatedManagementCostVnd,
                                long estimatedOperationCostVnd,
                                long unmatchedOrRefundReceiptsVnd,
                                int openReconciliationCount,
                                Long realizedOperatingRevenueVnd,
                                Long actualCostVnd,
                                Long actualProfitVnd) {}

    // --- Payment Reconciliation ---
    record ReconciliationView(UUID id, UUID providerEventId, UUID bookingId, String exceptionType,
                              long receivedAmountVnd, Long expectedAmountVnd,
                              boolean refundRequired, String status, String resolutionNote, Instant createdAt) {}

    // --- Supplier Scoped Demand (Zero Passenger PII, Own Supplier Only) ---
    record SupplierOfferingDemand(UUID cruiseOfferingId, String offeringName, int confirmedPassengers,
                                  long unitPriceVnd, long supplierPayableUnitVnd, long supplierPayableTotalVnd) {}
    record SupplierCruiseDemand(UUID cruiseId, UUID supplierId, List<SupplierOfferingDemand> offerings) {}

    private BookingDtos() {}
}
