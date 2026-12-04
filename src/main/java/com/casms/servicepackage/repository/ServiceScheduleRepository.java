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
            WITH current_request AS (
                SELECT request_id FROM "StaffingRequest"
                WHERE cruise_id=:cruiseId AND status<>'CANCELLED'
                ORDER BY requested_at DESC, request_id DESC LIMIT 1
            ), verified AS (
                SELECT p.service_id, p.area_id, a.terminal_id
                FROM current_request r
                JOIN "StaffingServicePlacement" p USING (request_id)
                JOIN "StaffingActiveArea" a ON a.request_id=p.request_id AND a.area_id=p.area_id
                JOIN "StaffingServingArea" sa ON sa.cruise_id=:cruiseId AND sa.area_id=p.area_id
                JOIN "AreaServiceAssignment" ass ON ass.area_object_id=p.area_id
                    AND ass.service_id=p.service_id AND ass.enabled
                JOIN "Cruise" c ON c.cruise_id=:cruiseId
                JOIN "PosTerminal" t ON t.terminal_id=a.terminal_id AND t.ship_id=c.ship_id AND t.enabled
                LEFT JOIN "PosTerminalArea" ta ON ta.terminal_id=t.terminal_id AND ta.area_object_id=p.area_id
                WHERE COALESCE(ta.enabled, t.area_object_id=p.area_id)
            )
            SELECT EXISTS (
                SELECT 1 FROM "ServiceSchedule" s
                JOIN verified other ON other.service_id=s.service_id
                JOIN verified own_placement ON own_placement.service_id=:serviceId
                    AND (own_placement.area_id=other.area_id OR own_placement.terminal_id=other.terminal_id)
                WHERE s.cruise_id=:cruiseId AND s.service_id<>:serviceId
                  AND (:fixedOnly=false OR s.operational_window_id IS NOT NULL)
                  AND s.starts_at < :endsAt AND s.ends_at > :startsAt
                  AND (s.status='OPEN' OR EXISTS (
                      SELECT 1 FROM "ServiceRequest" r WHERE r.service_schedule_id=s.service_schedule_id
                        AND r.status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')))
            )
            """, nativeQuery = true)
    boolean hasOverlappingSharedResource(@Param("cruiseId") UUID cruiseId, @Param("serviceId") UUID serviceId,
            @Param("startsAt") Instant startsAt, @Param("endsAt") Instant endsAt,
            @Param("fixedOnly") boolean fixedOnly);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from ServiceSchedule s where s.operationalWindowId = :windowId
            order by s.serviceScheduleId
            """)
    List<ServiceSchedule> lockByOperationalWindowId(@Param("windowId") UUID windowId);

    boolean existsByOperationalWindowId(UUID operationalWindowId);

    long countByCruise_CruiseId(UUID cruiseId);
}
