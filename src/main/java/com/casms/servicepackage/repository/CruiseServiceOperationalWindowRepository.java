package com.casms.servicepackage.repository;

import com.casms.servicepackage.entity.CruiseServiceOperationalWindow;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CruiseServiceOperationalWindowRepository
        extends JpaRepository<CruiseServiceOperationalWindow, UUID> {

    @Query("""
            SELECT w FROM CruiseServiceOperationalWindow w
            JOIN FETCH w.service s
            LEFT JOIN FETCH w.cruiseStop stop
            WHERE w.cruise.cruiseId = :cruiseId AND w.status <> 'CANCELLED'
            ORDER BY w.startsAt ASC, s.serviceName ASC
            """)
    List<CruiseServiceOperationalWindow> findActiveByCruiseId(@Param("cruiseId") UUID cruiseId);

    @Query("""
            SELECT w FROM CruiseServiceOperationalWindow w
            JOIN FETCH w.cruise c
            JOIN FETCH w.service s
            LEFT JOIN FETCH w.cruiseStop stop
            WHERE w.service.serviceId = :serviceId AND w.status <> 'CANCELLED'
            ORDER BY w.startsAt ASC
            """)
    List<CruiseServiceOperationalWindow> findActiveByServiceId(@Param("serviceId") UUID serviceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM CruiseServiceOperationalWindow w WHERE w.operationalWindowId = :id")
    Optional<CruiseServiceOperationalWindow> lockById(@Param("id") UUID id);

    @Query("""
            SELECT COUNT(w) > 0 FROM CruiseServiceOperationalWindow w
            WHERE w.cruise.cruiseId = :cruiseId
              AND w.service.serviceId = :serviceId
              AND w.status = 'ACTIVE'
              AND (:excludeId IS NULL OR w.operationalWindowId <> :excludeId)
              AND w.startsAt < :endsAt
              AND :startsAt < w.endsAt
            """)
    boolean existsOverlappingActiveWindow(
            @Param("cruiseId") UUID cruiseId,
            @Param("serviceId") UUID serviceId,
            @Param("startsAt") Instant startsAt,
            @Param("endsAt") Instant endsAt,
            @Param("excludeId") UUID excludeId);
}
