package com.casms.payment.repository;

import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    String PAYMENTS_FOR_BOOKING =
            "select p from Payment p left join p.booking b left join p.installment i left join"
                    + " i.booking ib where p.onboardAccount is null and (b.bookingId = :bookingId or ib.bookingId = :bookingId)";

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.paymentId = :paymentId")
    Optional<Payment> findByIdForUpdate(@Param("paymentId") UUID paymentId);

    @Query(
            "select coalesce(b.bookingId, ib.bookingId) from Payment p"
                + " left join p.booking b"
                + " left join p.installment i"
                + " left join i.booking ib"
                + " where p.paymentId = :paymentId")
    Optional<UUID> findBookingIdByPaymentId(@Param("paymentId") UUID paymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(PAYMENTS_FOR_BOOKING)
    List<Payment> findForBooking(@Param("bookingId") UUID bookingId);

    @Query(PAYMENTS_FOR_BOOKING)
    List<Payment> findForBookingReadOnly(@Param("bookingId") UUID bookingId);

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    Optional<Payment> findByProcessorReference(String processorReference);

    boolean existsByProcessorReferenceAndPaymentIdNot(String processorReference, UUID paymentId);

    boolean existsByInternalReceiptReferenceAndPaymentIdNot(
            String internalReceiptReference, UUID paymentId);

    List<Payment> findByBooking_BookingId(UUID bookingId);

    List<Payment> findByOnboardAccount_OnboardAccountIdOrderByRequestedAtDesc(UUID onboardAccountId);

    List<Payment> findByStatusAndPaymentMethod(PaymentStatus status, PaymentMethod paymentMethod);

    List<Payment> findByPaymentMethod(PaymentMethod paymentMethod);

    @Query(
            "select p from Payment p where p.booking.bookingId = :bookingId and p.status ="
                + " com.casms.payment.enums.PaymentStatus.Pending and p.paymentMethod ="
                + " com.casms.payment.enums.PaymentMethod.Sepay and (p.provider = 'SEPAY_VIETQR'"
                + " or p.provider is null) order by p.requestedAt desc")
    List<Payment> findActivePendingSepayVietQrForBooking(@Param("bookingId") UUID bookingId);
}
