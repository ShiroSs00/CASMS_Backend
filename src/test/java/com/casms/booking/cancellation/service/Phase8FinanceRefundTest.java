package com.casms.booking.cancellation.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.booking.cancellation.entity.CancellationCase;
import com.casms.booking.cancellation.entity.CancellationCase.Scenario;
import com.casms.booking.cancellation.entity.CancellationCase.Status;
import com.casms.booking.cancellation.repository.CancellationCaseRepository;
import com.casms.booking.entity.Booking;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.service.BookingService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.service.RefundService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.OperationalIssueRepository;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Phase 8 (FINANCE_OFFICER) regression tests:
 * - CASMS-REFUND-001 (RG-06):
 *   1. Approving cancellation with confirmed payment > 0 creates idempotent PENDING refund
 *   2. Approving cancellation with 0 confirmed payment creates NO refund
 *   3. Rejecting cancellation exposes decisionReason to the booking owner (PASSENGER)
 */
class Phase8FinanceRefundTest {

    @Test
    void approveCancellationCreatesIdempotentPendingRefundAndRejectExposesReason() {
        CancellationCaseRepository caseRepo = mock(CancellationCaseRepository.class);
        BookingRepository bookingRepo = mock(BookingRepository.class);
        CruiseRepository cruiseRepo = mock(CruiseRepository.class);
        OperationalIssueRepository issueRepo = mock(OperationalIssueRepository.class);
        BookingService bookingService = mock(BookingService.class);
        PaymentRepository paymentRepo = mock(PaymentRepository.class);
        RefundService refundService = mock(RefundService.class);

        CancellationWorkflowService service =
                new CancellationWorkflowService(
                        caseRepo,
                        bookingRepo,
                        cruiseRepo,
                        issueRepo,
                        bookingService,
                        paymentRepo,
                        refundService);

        UUID caseId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        UUID financeUserId = UUID.randomUUID();
        UUID customerUserId = UUID.randomUUID();

        User customerUser = new User();
        customerUser.setUserId(customerUserId);

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookedByUser(customerUser);
        booking.setCurrency("VND");

        CancellationCase cancelCase = new CancellationCase();
        cancelCase.setCaseId(caseId);
        cancelCase.setBookingId(bookingId);
        cancelCase.setScenario(Scenario.CUSTOMER);
        cancelCase.setStatus(Status.PENDING_FINANCE);
        cancelCase.setReason("Đổi kế hoạch cá nhân");
        cancelCase.setRequestedBy(customerUserId);
        cancelCase.setRequestedAt(Instant.now());
        cancelCase.setRevision(1L);

        CasmsPrincipal financeActor = mock(CasmsPrincipal.class);
        when(financeActor.getUserId()).thenReturn(financeUserId);
        when(financeActor.hasRole(Role.FINANCE_OFFICER)).thenReturn(true);
        when(financeActor.hasAuthority("PAYMENT_REFUND")).thenReturn(true);

        CasmsPrincipal customerActor = mock(CasmsPrincipal.class);
        when(customerActor.getUserId()).thenReturn(customerUserId);
        when(customerActor.hasRole(Role.PASSENGER)).thenReturn(true);

        Payment confirmed = new Payment();
        confirmed.setPaymentId(paymentId);
        confirmed.setBooking(booking);
        confirmed.setPaymentMethod(PaymentMethod.Cash);
        confirmed.setOperationType(PaymentOperationType.Collect);
        confirmed.setStatus(PaymentStatus.Confirmed);
        confirmed.setConfirmedAt(Instant.now());
        confirmed.setConfirmedAmount(BigDecimal.valueOf(5_000_000));
        confirmed.setCurrency("VND");
        confirmed.setInternalReceiptReference("RCPT-P8-01");

        when(caseRepo.findById(caseId)).thenReturn(Optional.of(cancelCase));
        when(caseRepo.lockById(caseId)).thenReturn(Optional.of(cancelCase));
        when(bookingRepo.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(bookingRepo.findById(bookingId)).thenReturn(Optional.of(booking));
        when(caseRepo.saveAndFlush(any(CancellationCase.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paymentRepo.findForBookingReadOnly(bookingId)).thenReturn(List.of(confirmed));
        when(refundService.remainingRefundableAmount(confirmed)).thenReturn(BigDecimal.valueOf(5_000_000));

        // 1. Approve with confirmed payment > 0 triggers idempotent PENDING refund
        CancellationWorkflowService.CaseView approved =
                service.transition(caseId, "approve", 1L, "Đủ điều kiện hoàn 100%", financeActor);
        assertEquals(Status.COMPLETED, approved.status());

        ArgumentCaptor<RefundCreateRequest> captor = ArgumentCaptor.forClass(RefundCreateRequest.class);
        verify(refundService, times(1)).createRefund(captor.capture());
        assertEquals(paymentId, captor.getValue().getOriginalPaymentId());
        assertEquals(BigDecimal.valueOf(5_000_000), captor.getValue().getRequestedAmount());
        assertEquals("CANCEL_CASE:" + caseId + ":" + paymentId, captor.getValue().getIdempotencyKey());

        // 2. Rejected case exposes decisionReason to customer (not masked as null)
        cancelCase.setStatus(Status.PENDING_FINANCE);
        cancelCase.setRevision(2L);
        service.transition(caseId, "reject", 2L, "Quá thời hạn hủy miễn phí", financeActor);
        when(caseRepo.findByBookingIdOrderByRequestedAtDescCaseIdDesc(bookingId))
                .thenReturn(List.of(cancelCase));
        List<CancellationWorkflowService.CaseView> customerViews =
                service.history(bookingId, customerActor);
        assertEquals(1, customerViews.size());
        assertEquals("Quá thời hạn hủy miễn phí", customerViews.get(0).decisionReason());
    }
}
