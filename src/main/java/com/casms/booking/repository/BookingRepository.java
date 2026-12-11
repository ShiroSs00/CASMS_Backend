package com.casms.booking.repository;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.ship.repository.BookingAgentCruiseScope;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface BookingRepository
        extends JpaRepository<Booking, UUID>, JpaSpecificationExecutor<Booking> {
    boolean existsByCruiseCruiseId(UUID cruiseId);

    long countByCruiseCruiseId(UUID cruiseId);

    long countByCruiseCruiseIdAndBookingStatus(UUID cruiseId, BookingStatus status);

    List<Booking> findByCruiseCruiseId(UUID cruiseId);

    List<Booking> findByCruiseCruiseIdAndBookingStatusNot(UUID cruiseId, BookingStatus status);

    boolean existsByBookingReference(String bookingReference);

    Optional<Booking> findByBookingReference(String bookingReference);

    @Query(
            "SELECT b FROM Booking b WHERE b.bookingReference IS NOT NULL "
                + "AND LENGTH(REPLACE(REPLACE(b.bookingReference, '-', ''), ' ', '')) >= 5 "
                + "AND :cleanMemo LIKE CONCAT('%', UPPER(REPLACE(REPLACE(b.bookingReference, '-', ''), ' ', '')), '%') "
                + "ORDER BY LENGTH(REPLACE(REPLACE(b.bookingReference, '-', ''), ' ', '')) DESC")
    List<Booking> findMatchingReferencesInMemo(@Param("cleanMemo") String cleanMemo, Pageable pageable);

    Optional<Booking> findBySettlementOnboardAccount_OnboardAccountId(UUID onboardAccountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.bookingId = :bookingId")
    Optional<Booking> findByIdForUpdate(@Param("bookingId") UUID bookingId);

    Page<Booking> findByBookedByUserUserId(UUID userId, Pageable pageable);

    @Query(
            "SELECT b FROM Booking b WHERE b.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Draft AND b.holdExpiresAt IS NOT NULL AND"
                + " b.holdExpiresAt <= :cutoffTime")
    List<Booking> findExpiredHoldBookings(@Param("cutoffTime") Instant cutoffTime);

    @Query(
            "SELECT b.bookingId FROM Booking b "
                + "WHERE b.bookingStatus = com.casms.booking.enums.BookingStatus.Cancelled "
                + "AND b.cancellationReason = 'HOLD_EXPIRED' "
                + "AND (:afterBookingId IS NULL OR b.bookingId > :afterBookingId) "
                + "AND EXISTS ("
                + "  SELECT 1 FROM Payment p "
                + "  LEFT JOIN p.booking pb "
                + "  LEFT JOIN p.installment pi "
                + "  LEFT JOIN pi.booking pib "
                + "  WHERE (pb.bookingId = b.bookingId OR pib.bookingId = b.bookingId) "
                + "    AND p.status IN ("
                + "      com.casms.payment.enums.PaymentStatus.Confirmed,"
                + "      com.casms.payment.enums.PaymentStatus.Captured,"
                + "      com.casms.payment.enums.PaymentStatus.PartiallyRefunded"
                + "    ) "
                + "    AND p.onboardAccount IS NULL "
                + "    AND p.operationType = com.casms.payment.enums.PaymentOperationType.Collect "
                + "    AND p.confirmedAmount IS NOT NULL "
                + "    AND p.confirmedAmount > 0 "
                + "    AND NOT EXISTS ("
                + "      SELECT 1 FROM Refund r "
                + "      WHERE r.originalPayment.paymentId = p.paymentId "
                + "        AND r.idempotencyKey = CONCAT('HOLD_EXPIRED:', CAST(b.bookingId AS string), ':', CAST(p.paymentId AS string))"
                + "    )"
                + ") "
                + "ORDER BY b.bookingId ASC")
    List<UUID> findHoldExpiredRefundRecoveryCandidates(
            @Param("afterBookingId") UUID afterBookingId, Pageable pageable);

    default Page<Booking> searchBookings(
            UUID cruiseId, BookingStatus status, UUID userId, Pageable pageable) {
        return searchBookings(cruiseId, status, userId, null, pageable);
    }

    default Page<Booking> searchBookings(
            UUID cruiseId, BookingStatus status, UUID userId, String bookingReference, Pageable pageable) {
        return findAll(
                BookingSpecification.filter(cruiseId, status, userId, bookingReference),
                pageable != null ? pageable : Pageable.unpaged());
    }

    default Page<Booking> searchAssignedBookings(
            UUID cruiseId, BookingStatus status, UUID agentId, Pageable pageable) {
        return searchAssignedBookings(cruiseId, status, agentId, null, pageable);
    }

    default Page<Booking> searchAssignedBookings(
            UUID cruiseId, BookingStatus status, UUID agentId, String bookingReference, Pageable pageable) {
        return findAll(BookingSpecification.filter(cruiseId, status, null, bookingReference).and(
                (root, query, builder) -> BookingAgentCruiseScope.assigned(
                        root.get("cruise"), query, builder, agentId)), pageable);
    }
}
