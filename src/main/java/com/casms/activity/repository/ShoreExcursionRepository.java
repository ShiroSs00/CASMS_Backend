package com.casms.activity.repository;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.ShoreExcursionStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ShoreExcursionRepository extends JpaRepository<ShoreExcursion, UUID> {

    @Query(value = """
            SELECT e.* FROM public."ShoreExcursion" e
            LEFT JOIN public."Destination" d ON d.destination_id=e.destination_id
            WHERE e.cruise_stop_id IS NULL
              AND (CAST(:destinationId AS uuid) IS NULL OR e.destination_id=CAST(:destinationId AS uuid))
              AND (CAST(:supplierId AS uuid) IS NULL OR e.supplier_id=CAST(:supplierId AS uuid))
              AND (CAST(:status AS varchar) IS NULL OR e.definition_status=CAST(:status AS varchar))
              AND (CAST(:keyword AS varchar) IS NULL OR lower(e.excursion_name) LIKE concat('%', lower(CAST(:keyword AS varchar)), '%')
                   OR lower(e.excursion_code) LIKE concat('%', lower(CAST(:keyword AS varchar)), '%'))
              AND (CAST(:portId AS uuid) IS NULL OR EXISTS (
                   SELECT 1 FROM public."PortDestinationAccess" a
                   WHERE a.port_id=CAST(:portId AS uuid) AND a.destination_id=e.destination_id))
            ORDER BY e.excursion_name, e.shore_excursion_id
            """,
            countQuery = """
            SELECT count(*) FROM public."ShoreExcursion" e
            WHERE e.cruise_stop_id IS NULL
              AND (CAST(:destinationId AS uuid) IS NULL OR e.destination_id=CAST(:destinationId AS uuid))
              AND (CAST(:supplierId AS uuid) IS NULL OR e.supplier_id=CAST(:supplierId AS uuid))
              AND (CAST(:status AS varchar) IS NULL OR e.definition_status=CAST(:status AS varchar))
              AND (CAST(:keyword AS varchar) IS NULL OR lower(e.excursion_name) LIKE concat('%', lower(CAST(:keyword AS varchar)), '%')
                   OR lower(e.excursion_code) LIKE concat('%', lower(CAST(:keyword AS varchar)), '%'))
              AND (CAST(:portId AS uuid) IS NULL OR EXISTS (
                   SELECT 1 FROM public."PortDestinationAccess" a
                   WHERE a.port_id=CAST(:portId AS uuid) AND a.destination_id=e.destination_id))
            """, nativeQuery = true)
    Page<ShoreExcursion> findDefinitions(
            @Param("destinationId") UUID destinationId,
            @Param("portId") UUID portId,
            @Param("supplierId") UUID supplierId,
            @Param("status") String status,
            @Param("keyword") String keyword,
            Pageable pageable);

    @EntityGraph(attributePaths = {"destination", "supplier"})
    @Query("select e from ShoreExcursion e where e.shoreExcursionId in :ids")
    List<ShoreExcursion> findDefinitionsWithReferences(@Param("ids") List<UUID> ids);

    @EntityGraph(attributePaths = {"destination", "supplier"})
    @Query("select e from ShoreExcursion e where e.shoreExcursionId=:id and e.cruiseStop is null")
    Optional<ShoreExcursion> findDefinitionById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from ShoreExcursion e where e.shoreExcursionId = :id")
    Optional<ShoreExcursion> lockById(@Param("id") UUID id);

    boolean existsBySupplier_SupplierId(UUID supplierId);

    boolean existsByExcursionCode(String excursionCode);

    Optional<ShoreExcursion> findByExcursionCode(String excursionCode);

    boolean existsByExcursionCodeIgnoreCaseAndCruiseStop_CruiseStopId(
            String excursionCode, UUID cruiseStopId);

    boolean existsByExcursionCodeIgnoreCaseAndCruiseStop_CruiseStopIdAndShoreExcursionIdNot(
            String excursionCode, UUID cruiseStopId, UUID shoreExcursionId);

    String SELECTABLE_DEFINITION_CONDITIONS = """
            WHERE e.cruiseStop IS NULL
              AND e.status = 'PLANNED'
              AND e.definitionStatus = 'ACTIVE'
              AND d.status = 'ACTIVE'
              AND s.status = 'ACTIVE'
              AND s.verificationStatus = 'VERIFIED'
            """;

    @Query("""
            SELECT e FROM ShoreExcursion e
            JOIN FETCH e.destination d
            JOIN FETCH e.supplier s
            LEFT JOIN FETCH e.port
            """ + SELECTABLE_DEFINITION_CONDITIONS + """
              AND d.destinationId = COALESCE(:destinationId, d.destinationId)
            ORDER BY e.excursionName, e.shoreExcursionId
            """)
    List<ShoreExcursion> findSelectableDefinitions(@Param("destinationId") UUID destinationId);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            SELECT e FROM ShoreExcursion e
            JOIN FETCH e.destination d
            JOIN FETCH e.supplier s
            """ + SELECTABLE_DEFINITION_CONDITIONS + "AND e.shoreExcursionId = :id")
    Optional<ShoreExcursion> lockSelectableDefinition(@Param("id") UUID id);

    List<ShoreExcursion> findByCruiseStop_CruiseStopId(UUID cruiseStopId);

    List<ShoreExcursion> findByPort_PortId(UUID portId);

    List<ShoreExcursion> findBySupplier_SupplierId(UUID supplierId);

    List<ShoreExcursion> findByStatus(ShoreExcursionStatus status);

    @Query(
            "SELECT COUNT(se) FROM ShoreExcursion se WHERE se.cruiseStop.itinerary.cruise.cruiseId"
                + " = :cruiseId")
    long countByCruiseId(@Param("cruiseId") UUID cruiseId);

    List<ShoreExcursion> findByCruiseStop_Itinerary_Cruise_CruiseId(UUID cruiseId);

    @Query(
            """
            SELECT COUNT(se)
            FROM ShoreExcursion se
            WHERE se.cruiseStop.cruiseStopId = :cruiseStopId
              AND se.status IN :statuses
              AND se.startTime < :returnTime
              AND se.plannedReturnTime > :startTime
              AND (:excludeId IS NULL OR se.shoreExcursionId <> :excludeId)
            """)
    long countScheduleConflicts(
            @Param("cruiseStopId") UUID cruiseStopId,
            @Param("startTime") Instant startTime,
            @Param("returnTime") Instant returnTime,
            @Param("statuses") List<ShoreExcursionStatus> statuses,
            @Param("excludeId") UUID excludeId);

    @Modifying
    @Query(
            "DELETE FROM ShoreExcursion se WHERE se.cruiseStop.itinerary.cruise.cruiseId ="
                + " :cruiseId")
    void deleteByCruiseId(@Param("cruiseId") UUID cruiseId);
}
