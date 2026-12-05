package com.casms.booking.repository;

import com.casms.booking.entity.CabinAssignment;
import com.casms.ship.enums.CabinType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CabinAssignmentRepository extends JpaRepository<CabinAssignment, UUID> {
    boolean existsByCabinCabinId(UUID cabinId);

    List<CabinAssignment> findByCabinCabinIdOrderByValidFromDesc(UUID cabinId);

    @Query(
            "SELECT COUNT(ca) FROM CabinAssignment ca WHERE ca.cabin.cabinId = :cabinId AND"
                + " ca.validTo IS NULL AND ca.bookingPassenger.booking.cruise.cruiseId = :cruiseId"
                + " AND ca.bookingPassenger.participationStatus ="
                + " com.casms.booking.enums.BookingPassengerParticipationStatus.Active AND"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Confirmed OR"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Draft AND"
                + " (ca.bookingPassenger.booking.holdExpiresAt IS NULL OR"
                + " ca.bookingPassenger.booking.holdExpiresAt > CURRENT_TIMESTAMP)))")
    long countActiveAssignmentsByCabinAndCruise(
            @Param("cabinId") UUID cabinId, @Param("cruiseId") UUID cruiseId);

    @Query(
            "SELECT COUNT(ca) FROM CabinAssignment ca WHERE ca.cabin.cabinType = :cabinType AND"
                + " ca.validTo IS NULL AND ca.bookingPassenger.booking.cruise.cruiseId = :cruiseId"
                + " AND ca.bookingPassenger.participationStatus ="
                + " com.casms.booking.enums.BookingPassengerParticipationStatus.Active AND"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Confirmed OR"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Draft AND"
                + " (ca.bookingPassenger.booking.holdExpiresAt IS NULL OR"
                + " ca.bookingPassenger.booking.holdExpiresAt > CURRENT_TIMESTAMP)))")
    long countActiveAssignmentsByCabinTypeAndCruise(
            @Param("cabinType") CabinType cabinType, @Param("cruiseId") UUID cruiseId);

    @Query(
            "SELECT COUNT(ca) FROM CabinAssignment ca WHERE ca.cabin.cabinType = :cabinType AND"
                + " ca.validTo IS NULL AND ca.bookingPassenger.booking.cruise.cruiseId = :cruiseId"
                + " AND ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Confirmed AND"
                + " ca.bookingPassenger.participationStatus ="
                + " com.casms.booking.enums.BookingPassengerParticipationStatus.Active")
    long countConfirmedAssignmentsByCabinTypeAndCruise(
            @Param("cabinType") CabinType cabinType, @Param("cruiseId") UUID cruiseId);

    @Query(
            "SELECT COUNT(ca) FROM CabinAssignment ca WHERE ca.cabin.cabinType = :cabinType AND"
                + " ca.validTo IS NULL AND ca.bookingPassenger.booking.cruise.cruiseId = :cruiseId"
                + " AND ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Draft AND"
                + " (ca.bookingPassenger.booking.holdExpiresAt IS NULL OR"
                + " ca.bookingPassenger.booking.holdExpiresAt > CURRENT_TIMESTAMP) AND"
                + " ca.bookingPassenger.participationStatus ="
                + " com.casms.booking.enums.BookingPassengerParticipationStatus.Active")
    long countHeldAssignmentsByCabinTypeAndCruise(
            @Param("cabinType") CabinType cabinType, @Param("cruiseId") UUID cruiseId);

    @Query(
            "SELECT ca FROM CabinAssignment ca LEFT JOIN FETCH ca.cabin c LEFT JOIN FETCH c.deck d"
                + " WHERE ca.bookingPassenger.booking.cruise.cruiseId = :cruiseId AND ca.validTo IS"
                + " NULL AND ca.bookingPassenger.participationStatus ="
                + " com.casms.booking.enums.BookingPassengerParticipationStatus.Active AND"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Confirmed OR"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Draft AND"
                + " (ca.bookingPassenger.booking.holdExpiresAt IS NULL OR"
                + " ca.bookingPassenger.booking.holdExpiresAt > CURRENT_TIMESTAMP)))")
    List<CabinAssignment> findActiveAssignmentsByCruiseId(@Param("cruiseId") UUID cruiseId);

    @Query(
            "SELECT COUNT(ca) FROM CabinAssignment ca WHERE"
                + " ca.bookingPassenger.booking.cruise.cruiseId = :cruiseId AND ca.validTo IS NULL"
                + " AND ca.bookingPassenger.participationStatus ="
                + " com.casms.booking.enums.BookingPassengerParticipationStatus.Active AND"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Confirmed OR"
                + " (ca.bookingPassenger.booking.bookingStatus ="
                + " com.casms.booking.enums.BookingStatus.Draft AND"
                + " (ca.bookingPassenger.booking.holdExpiresAt IS NULL OR"
                + " ca.bookingPassenger.booking.holdExpiresAt > CURRENT_TIMESTAMP)))")
    long countActiveAssignmentsByCruiseId(@Param("cruiseId") UUID cruiseId);

    Optional<CabinAssignment> findByBookingPassengerBookingPassengerIdAndValidToIsNull(
            UUID bookingPassengerId);

    List<CabinAssignment> findByBookingPassengerBookingPassengerId(UUID bookingPassengerId);
    @Query(value = """
            SELECT COALESCE(sum(least(2,c.capacity)),0) FROM "Cabin" c
            WHERE c.ship_id=:shipId AND c.status='AVAILABLE' AND c.capacity BETWEEN 1 AND 20
              AND (CAST(:cabinType AS text) IS NULL OR c.cabin_type::text=:cabinType)
              AND NOT EXISTS (
                SELECT FROM "CabinAssignment" a
                JOIN "BookingPassenger" p USING (booking_passenger_id)
                JOIN "Booking" b USING (booking_id)
                WHERE a.cabin_id=c.cabin_id AND b.cruise_id=:cruiseId AND a.valid_to IS NULL
                  AND p.participation_status='Active' AND (b.booking_status='Confirmed'
                    OR (b.booking_status='Draft' AND (b.hold_expires_at IS NULL OR b.hold_expires_at>now()))))
            """, nativeQuery = true)
    long countFreePrivateRoomSeats(@Param("cruiseId") UUID cruiseId, @Param("shipId") UUID shipId,
            @Param("cabinType") String cabinType);
}
