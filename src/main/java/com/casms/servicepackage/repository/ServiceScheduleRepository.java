package com.casms.servicepackage.repository;

import com.casms.servicepackage.entity.ServiceSchedule;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ServiceScheduleRepository extends JpaRepository<ServiceSchedule, UUID> {
    List<ServiceSchedule> findByService_ServiceIdAndStatusOrderByStartsAtAsc(
            UUID serviceId, String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ServiceSchedule s where s.serviceScheduleId = :id")
    Optional<ServiceSchedule> lockById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ServiceSchedule s where s.cruise.cruiseId = :cruiseId order by s.serviceScheduleId")
    List<ServiceSchedule> lockByCruiseId(@Param("cruiseId") UUID cruiseId);

    @Query("""
            select s from ServiceSchedule s where s.cruise.cruiseId = :cruiseId
              and s.service.serviceId = :serviceId and s.status <> 'CANCELLED'
              and s.startsAt < :end and s.endsAt > :start
            order by s.startsAt
            """)
    List<ServiceSchedule> findOverlappingSlots(@Param("cruiseId") UUID cruiseId, @Param("serviceId") UUID serviceId,
            @Param("start") Instant start, @Param("end") Instant end);

    List<ServiceSchedule> findByOperationalWindowIdOrderByStartsAtAsc(UUID operationalWindowId);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM "ServiceSchedule" s
                WHERE s.cruise_id=:cruiseId AND s.service_id<>:serviceId
                  AND (:fixedOnly=false OR s.operational_window_id IS NOT NULL)
                  AND s.starts_at < :endsAt AND s.ends_at > :startsAt
                  AND (s.status='OPEN' OR EXISTS (
                      SELECT 1 FROM "ServiceRequest" r WHERE r.service_schedule_id=s.service_schedule_id
                        AND r.status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')))
            )
            """, nativeQuery = true)
    boolean hasOverlappingBookableService(@Param("cruiseId") UUID cruiseId, @Param("serviceId") UUID serviceId,
            @Param("startsAt") Instant startsAt, @Param("endsAt") Instant endsAt,
            @Param("fixedOnly") boolean fixedOnly);

    boolean existsByOperationalWindowId(UUID operationalWindowId);

    long countByCruise_CruiseId(UUID cruiseId);
}
