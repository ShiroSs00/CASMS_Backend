package com.casms.cruisepackage.service;

import com.casms.cruisepackage.dto.CruisePackageContracts.ResourceType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruisePackageProgramPresence {
    private final JdbcTemplate jdbc;
    private static final String SERVICE_MISSING = """
            NOT EXISTS (SELECT 1 FROM "CruiseAvailablePackageService" a
                WHERE a.cruise_id=b.cruise_id AND a.service_id=b.service_id)
              AND NOT EXISTS (SELECT 1 FROM "CruisePlannedService" p
                WHERE p.cruise_id=b.cruise_id AND p.service_id=b.service_id)
              AND NOT EXISTS (SELECT 1 FROM "CruiseServiceLocationRequest" r
                JOIN "Cruise" c USING (cruise_id) LEFT JOIN "Deck" d ON d.deck_id=r.deck_id
                WHERE r.cruise_id=b.cruise_id AND r.service_id=b.service_id AND r.status='PENDING'
                  AND (r.deck_id IS NULL OR d.ship_id=c.ship_id))
              AND NOT EXISTS (SELECT 1 FROM "ServiceSchedule" w
                LEFT JOIN "CruiseStop" stop USING (cruise_stop_id) LEFT JOIN "Itinerary" i USING (itinerary_id)
                WHERE (w.cruise_id=b.cruise_id OR i.cruise_id=b.cruise_id)
                  AND w.service_id=b.service_id AND w.status<>'CANCELLED')
            """;

    public record MissingBenefit(ResourceType resourceType, UUID resourceId, String resourceName,
            boolean requiresSchedule, UUID offerId, long offerRevision, String offerName, UUID benefitId,
            boolean required) {
        public MissingBenefit(ResourceType resourceType, UUID resourceId, String resourceName,
                boolean requiresSchedule, UUID offerId, long offerRevision, String offerName, UUID benefitId) {
            this(resourceType, resourceId, resourceName, requiresSchedule, offerId, offerRevision, offerName, benefitId, true);
        }
    }
    public record ShoreTour(UUID id, String name) {}
    public record UnboundBenefit(UUID id, String packageName) {}

    public List<UnboundBenefit> unboundBenefits(UUID cruiseId) {
        return jdbc.query("""
                WITH benefits AS (
                    SELECT o.cruise_id, o.offer_id, v.name, f.benefit_id, f.service_id,
                           f.onboard_activity_id, f.shore_excursion_id
                    FROM "DepartureFarePackage" o JOIN "FarePackageTemplateVersion" v USING (template_version_id)
                    JOIN "FarePackageBenefit" f USING (template_version_id)
                    WHERE o.cruise_id=? AND o.status<>'RETIRED' AND f.inclusion<>'NOT_INCLUDED'
                )
                SELECT b.benefit_id, b.name FROM benefits b WHERE NOT EXISTS (
                    SELECT 1 FROM "DepartureFarePackageBenefit" x
                    WHERE x.offer_id=b.offer_id AND x.benefit_id=b.benefit_id AND (
                        (x.service_id=b.service_id AND EXISTS (SELECT 1 FROM "Service" s
                            WHERE s.service_id=x.service_id AND s.status='ACTIVE') AND NOT (%s))
                        OR EXISTS (SELECT 1 FROM "OnboardActivity" a
                            WHERE a.onboard_activity_id=x.onboard_activity_id AND a.source_activity_id=b.onboard_activity_id
                              AND a.cruise_id=b.cruise_id AND NOT a.catalog_entry AND a.status<>'CANCELLED')
                        OR EXISTS (SELECT 1 FROM "ShoreExcursion" e
                            JOIN "CruiseStop" stop USING (cruise_stop_id) JOIN "Itinerary" i USING (itinerary_id)
                            WHERE e.shore_excursion_id=x.shore_excursion_id AND e.source_excursion_id=b.shore_excursion_id
                              AND i.cruise_id=b.cruise_id AND e.status<>'CANCELLED'
                              AND stop.status NOT IN ('OMITTED','SUBSTITUTED'))
                    )
                ) ORDER BY b.name, b.offer_id, b.benefit_id
                """.formatted(SERVICE_MISSING), (row, index) -> new UnboundBenefit(
                row.getObject(1, UUID.class), row.getString(2)), cruiseId);
    }

    public List<MissingBenefit> missing(UUID cruiseId, boolean requiredOnly) {
        return jdbc.query("""
                WITH benefits AS (
                    SELECT o.cruise_id,o.offer_id,o.revision,v.name AS package_name,
                           b.benefit_id,b.service_id,b.onboard_activity_id,
                           (b.inclusion IN ('INCLUDED','LIMITED_INCLUDED')) AS is_required
                    FROM "DepartureFarePackage" o JOIN "FarePackageTemplateVersion" v USING (template_version_id)
                    JOIN "FarePackageBenefit" b USING (template_version_id)
                    WHERE o.cruise_id=? AND o.status<>'RETIRED' AND b.inclusion<>'NOT_INCLUDED'
                      AND (NOT ? OR b.inclusion IN ('INCLUDED','LIMITED_INCLUDED'))
                )
                SELECT 'ACTIVITY' AS resource_type,a.onboard_activity_id AS resource_id,a.activity_name AS resource_name,
                       true AS requires_schedule,b.offer_id,b.revision,b.package_name,b.benefit_id,b.is_required
                FROM benefits b JOIN "OnboardActivity" a USING (onboard_activity_id)
                WHERE NOT EXISTS (
                    SELECT 1 FROM "OnboardActivity" occurrence
                    WHERE occurrence.cruise_id=b.cruise_id AND occurrence.source_activity_id=b.onboard_activity_id
                      AND NOT occurrence.catalog_entry AND occurrence.status<>'CANCELLED'
                )
                UNION ALL
                SELECT 'SERVICE',s.service_id,s.service_name,s.requires_schedule,b.offer_id,b.revision,b.package_name,b.benefit_id,b.is_required
                FROM benefits b JOIN "Service" s USING (service_id)
                WHERE %s
                ORDER BY is_required DESC,resource_type,resource_name,resource_id,package_name,offer_id,benefit_id
                """.formatted(SERVICE_MISSING), (row, index) -> new MissingBenefit(ResourceType.valueOf(row.getString(1)),
                row.getObject(2, UUID.class), row.getString(3), row.getBoolean(4), row.getObject(5, UUID.class),
                row.getLong(6), row.getString(7), row.getObject(8, UUID.class), row.getBoolean(9)), cruiseId, requiredOnly);
    }

    public Set<UUID> attachedServiceIds(UUID cruiseId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT service_id FROM "CruiseAvailablePackageService" WHERE cruise_id = ?
                UNION
                SELECT service_id FROM "CruisePlannedService" WHERE cruise_id = ?
                UNION
                SELECT r.service_id
                FROM "CruiseServiceLocationRequest" r
                JOIN "Cruise" c USING (cruise_id)
                LEFT JOIN "Deck" d ON d.deck_id = r.deck_id
                WHERE r.cruise_id = ? AND r.status = 'PENDING'
                  AND (r.deck_id IS NULL OR d.ship_id = c.ship_id)
                UNION
                SELECT DISTINCT w.service_id
                FROM "ServiceSchedule" w
                LEFT JOIN "CruiseStop" stop USING (cruise_stop_id)
                LEFT JOIN "Itinerary" it USING (itinerary_id)
                WHERE (w.cruise_id = ? OR it.cruise_id = ?) AND w.status <> 'CANCELLED'
                """, UUID.class, cruiseId, cruiseId, cruiseId, cruiseId, cruiseId));
    }

    boolean serviceAttached(UUID cruiseId, UUID serviceId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT (%s)
                FROM (VALUES (CAST(? AS uuid),CAST(? AS uuid))) b(cruise_id,service_id)
                """.formatted(SERVICE_MISSING), Boolean.class, cruiseId, serviceId));
    }

    public List<ShoreTour> missingShoreTours(UUID cruiseId, UUID templateVersionId) {
        return jdbc.query("""
                SELECT DISTINCT definition.shore_excursion_id,definition.excursion_name
                FROM "FarePackageBenefit" b JOIN "ShoreExcursion" definition USING (shore_excursion_id)
                WHERE b.template_version_id=? AND b.inclusion<>'NOT_INCLUDED' AND NOT EXISTS (
                    SELECT 1 FROM "ShoreExcursion" e
                    JOIN "CruiseStop" stop USING (cruise_stop_id) JOIN "Itinerary" i USING (itinerary_id)
                    WHERE i.cruise_id=? AND e.source_excursion_id=definition.shore_excursion_id
                      AND e.status<>'CANCELLED' AND stop.status NOT IN ('OMITTED','SUBSTITUTED')
                    FOR SHARE OF e,stop
                )
                ORDER BY definition.excursion_name,definition.shore_excursion_id
                """, (row, index) -> new ShoreTour(row.getObject(1, UUID.class), row.getString(2)),
                templateVersionId, cruiseId);
    }

    public List<ShoreTour> missingRequiredShoreTours(UUID cruiseId) {
        return jdbc.query("""
                SELECT DISTINCT definition.shore_excursion_id,definition.excursion_name
                FROM "DepartureFarePackage" o JOIN "FarePackageBenefit" b USING (template_version_id)
                JOIN "ShoreExcursion" definition USING (shore_excursion_id)
                WHERE o.cruise_id=? AND o.status<>'RETIRED' AND b.inclusion IN ('INCLUDED','LIMITED_INCLUDED')
                  AND NOT EXISTS (
                    SELECT 1 FROM "ShoreExcursion" e
                    JOIN "CruiseStop" stop USING (cruise_stop_id) JOIN "Itinerary" i USING (itinerary_id)
                    WHERE i.cruise_id=o.cruise_id AND e.source_excursion_id=definition.shore_excursion_id
                      AND e.status<>'CANCELLED' AND stop.status NOT IN ('OMITTED','SUBSTITUTED'))
                ORDER BY definition.excursion_name,definition.shore_excursion_id
                """, (row, index) -> new ShoreTour(row.getObject(1, UUID.class), row.getString(2)), cruiseId);
    }
}
