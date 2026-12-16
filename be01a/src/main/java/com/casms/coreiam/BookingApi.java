package com.casms.coreiam;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.BookingDtos.*;

@RestController
@RequestMapping("/api")
class BookingApi {
    private final BookingPaymentService service;

    BookingApi(BookingPaymentService service) {
        this.service = service;
    }

    // --- Public Quote (Anonymous, No Inventory Hold, Zero Internal Commission/Cost) ---
    @PostMapping("/public/cruises/{id}/quote")
    QuoteResponse quote(@PathVariable UUID id, @RequestBody QuoteRequest body) {
        return service.quote(id, body);
    }

    // --- Passenger Booking Lifecycle ---
    @PostMapping("/bookings")
    @ResponseStatus(HttpStatus.CREATED)
    BookingDetail createBooking(@AuthenticationPrincipal CorePrincipal actor,
                                @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                @RequestBody BookingCreateRequest body) {
        return service.createBooking(actor, body, idempotencyKey);
    }

    @GetMapping("/bookings/me")
    List<BookingDetail> myBookings(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) BookingStatus bookingStatus,
            @RequestParam(required = false) PaymentStatus paymentStatus,
            @RequestParam(required = false) String cruisePhase,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.listMyBookings(actor, bookingStatus, paymentStatus, cruisePhase, q, page, size);
    }

    @GetMapping("/bookings/{id}")
    BookingDetail getBooking(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getBooking(actor, id);
    }

    @PostMapping("/bookings/{id}/cancel")
    BookingDetail cancelBooking(@AuthenticationPrincipal CorePrincipal actor,
                                @PathVariable UUID id,
                                @RequestBody BookingCancelRequest body) {
        return service.cancelBooking(actor, id, body);
    }

    @GetMapping("/bookings/{id}/entitlements")
    List<EntitlementView> bookingEntitlements(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listBookingEntitlements(actor, id);
    }

    // --- SePay Provider Webhook (Authenticated via Authorization: Apikey <key>) ---
    @PostMapping("/payments/sepay/webhook")
    SepayWebhookResponse sepayWebhook(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody SepayWebhookRequest body) {
        return service.handleSepayWebhook(authorization, body);
    }

    // --- Internal Operations, Finance & Reconciliation ---
    @PostMapping("/internal/bookings/expire-holds")
    HoldExpiryResult expireHolds(@AuthenticationPrincipal CorePrincipal actor) {
        return service.expireHolds(actor);
    }

    @GetMapping("/internal/cruises/{id}/bookings")
    List<BookingDetail> cruiseBookings(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listCruiseBookings(actor, id);
    }

    @GetMapping("/internal/cruises/{id}/finance-summary")
    CruiseFinanceSummary financeSummary(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.financeSummary(actor, id);
    }

    @GetMapping("/internal/payment-reconciliations")
    List<ReconciliationView> reconciliations(@AuthenticationPrincipal CorePrincipal actor) {
        return service.listReconciliations(actor);
    }

    // --- Supplier Scoped Demand (Own Supplier Confirmed Offerings Only, Zero Passenger PII) ---
    @GetMapping("/supplier/me/cruises/{cruiseId}/service-demand")
    SupplierCruiseDemand supplierDemand(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID cruiseId) {
        return service.supplierCruiseDemand(actor, cruiseId);
    }
}
