package com.casms.coreiam;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

/**
 * SC-BE08: Weather Forecast Monitoring, Official Bulletin Ingestion,
 * Durable OPS In-App Alert Inbox & Controlled Rescheduling Decision Support.
 *
 * Non-negotiable invariants:
 * - Never auto-cancels, auto-reschedules, auto-navigates, or declares SAFE/UNSAFE.
 * - Never conflates model weather codes with official authority storm warnings.
 * - Missing/stale/outside-horizon data is surfaced as an information gap, never clear weather.
 * - Scheduled refreshes use SYSTEM_JOB provenance (created_by = null), never a fake human principal.
 * - Approved/open-for-sale/sold/in-progress cruises are strictly read-only for reschedule review.
 */
@Service
class WeatherMonitoringService {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final List<String> PRIORITY_ORDER = List.of("INFO", "LOW", "MEDIUM", "HIGH", "CRITICAL");

    record WeatherBulletinCreate(
            String externalEventId,
            String issuer,
            String sourceUrl,
            String sourceReference,
            String hazardType,
            String officialSeverity,
            String regionCode,
            List<UUID> affectedPortIds,
            String title,
            String summary,
            Instant issuedAt,
            Instant effectiveFrom,
            Instant expiresAt
    ) {}

    record WeatherBulletinRetract(String reason) {}

    record WeatherBulletinView(
            UUID id,
            String externalEventId,
            int bulletinVersion,
            String issuer,
            String sourceUrl,
            String sourceReference,
            String ingestionMode,
            String hazardType,
            String officialSeverity,
            String regionCode,
            List<UUID> affectedPortIds,
            String title,
            String summary,
            Instant issuedAt,
            Instant effectiveFrom,
            Instant expiresAt,
            Instant receivedAt,
            String status,
            Instant retractedAt,
            String retractionReason,
            UUID createdBy,
            int impactedCruiseAlertCount
    ) {}

    record WeatherAlertView(
            UUID id,
            UUID cruiseId,
            String cruiseCode,
            String cruiseTitle,
            String cruiseStatus,
            UUID cruisePortId,
            UUID cruiseLegId,
            UUID weatherReferenceId,
            UUID weatherBulletinId,
            String dedupKey,
            long cruiseScheduleRevision,
            String sourceClassification,
            String providerSource,
            String hazardType,
            String reviewPriority,
            String officialSeverity,
            String coverageScope,
            String availabilityStatus,
            Instant affectedStartsAt,
            Instant affectedEndsAt,
            Instant forecastValidAt,
            Instant forecastIssuedAt,
            Instant fetchedAt,
            Map<String, Object> values,
            Map<String, String> units,
            String reason,
            String alertStatus,
            int materialUpdateCount,
            UUID acknowledgedBy,
            Instant acknowledgedAt,
            String acknowledgementNote,
            UUID linkedReviewId,
            String emailDeliveryStatus,
            String actionableLink
    ) {}

    record WeatherAlertPage(List<WeatherAlertView> items, long total, int page, int size) {}

    record WeatherAlertAcknowledge(String note, UUID linkedReviewId) {}

    record WeatherMonitoringRunResult(
            Instant executedAt,
            String sourceOrigin,
            int cruisesEvaluated,
            int referencesRecorded,
            int alertsCreated,
            int alertsUpdatedOrReopened,
            int alertsDeduplicatedNoop,
            String coverageNote
    ) {}

    record WeatherReschedulePreviewRequest(Instant proposedDepartureAt, String reason) {}

    record WeatherReschedulePreviewResponse(
            UUID cruiseId,
            String cruiseCode,
            String cruiseStatus,
            boolean openForSale,
            long currentRevision,
            Instant currentDepartureAt,
            Instant currentReturnAt,
            Instant proposedDepartureAt,
            Instant proposedReturnAt,
            String actionStatus,
            String decisionCode,
            boolean mutationAllowed,
            int activeBookingCount,
            int paidBookingCount,
            int affectedPassengerCount,
            int activeEntitlementCount,
            int staleWeatherReviewCount,
            String proposedDateForecastCoverage,
            List<String> conflicts,
            List<String> advisories
    ) {}

    private final CatalogStore store;
    private final BookingClock clock;
    private final WeatherProviderAdapter weatherAdapter;
    private final ObjectMapper json;
    private final boolean scheduledMonitorEnabled;
    private final boolean alertEmailEnabled;
    private final String alertEmailRecipients;
    private final double waveHighMeters;
    private final double waveCriticalMeters;
    private final double windGustHighKmh;
    private final double precipHighMm;
    private final AtomicBoolean sweepInFlight = new AtomicBoolean(false);

    WeatherMonitoringService(
            CatalogStore store,
            BookingClock clock,
            WeatherProviderAdapter weatherAdapter,
            ObjectMapper json,
            @Value("${casms.weather.monitor.enabled:false}") boolean scheduledMonitorEnabled,
            @Value("${casms.weather.alert-email.enabled:false}") boolean alertEmailEnabled,
            @Value("${casms.weather.alert-email.recipients:}") String alertEmailRecipients,
            @Value("${casms.weather.threshold.wave-high-m:2.5}") double waveHighMeters,
            @Value("${casms.weather.threshold.wave-critical-m:3.5}") double waveCriticalMeters,
            @Value("${casms.weather.threshold.wind-gust-high-kmh:50.0}") double windGustHighKmh,
            @Value("${casms.weather.threshold.precip-high-mm:15.0}") double precipHighMm) {
        this.store = store;
        this.clock = clock;
        this.weatherAdapter = weatherAdapter;
        this.json = json;
        this.scheduledMonitorEnabled = scheduledMonitorEnabled;
        this.alertEmailEnabled = alertEmailEnabled;
        this.alertEmailRecipients = alertEmailRecipients == null ? "" : alertEmailRecipients.trim();
        this.waveHighMeters = waveHighMeters;
        this.waveCriticalMeters = waveCriticalMeters;
        this.windGustHighKmh = windGustHighKmh;
        this.precipHighMm = precipHighMm;
    }

    /** Configurable periodic monitoring job (default 3h, disabled by default unless env-enabled). */
    @Scheduled(fixedDelayString = "${casms.weather.monitor.interval-ms:10800000}")
    void scheduledWeatherMonitorTick() {
        if (!scheduledMonitorEnabled) return;
        runMonitoringSweepInternal("SYSTEM_JOB", null);
    }

    @Transactional
    WeatherMonitoringRunResult runMonitoringSweep(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER);
        return runMonitoringSweepInternal("SYSTEM_JOB", actor.id());
    }

    /**
     * Executes bounded horizon monitoring sweep across upcoming non-cancelled/non-completed cruises.
     * Deduplicates port/hour fetches and alerts; uses SYSTEM_JOB provenance on weather_reference.
     */
    WeatherMonitoringRunResult runMonitoringSweepInternal(String origin, UUID triggeredByIgnoredForSystemJob) {
        if (!sweepInFlight.compareAndSet(false, true)) {
            return new WeatherMonitoringRunResult(clock.now(), origin, 0, 0, 0, 0, 0,
                    "Bỏ qua lượt quét vì đang có lượt giám sát thời tiết khác đang chạy (single-job guard).");
        }
        try {
            Instant now = clock.now();
            Instant horizonStart = now.minus(6, ChronoUnit.HOURS);
            Instant horizonEnd = now.plus(WeatherProviderAdapter.FORECAST_HORIZON_DAYS, ChronoUnit.DAYS);

            var cruises = store.jdbc.queryForList("""
                    SELECT id, code, title, status, revision, departure_at, return_at
                    FROM casms_core.cruise
                    WHERE status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                      AND departure_at <= ? AND return_at >= ?
                    ORDER BY departure_at ASC
                    LIMIT 100
                    """, Timestamp.from(horizonEnd), Timestamp.from(horizonStart));

            Map<String, WeatherProviderAdapter.ForecastResult> fetchCache = new HashMap<>();
            int refsRecorded = 0;
            int alertsCreated = 0;
            int alertsUpdated = 0;
            int alertsDeduped = 0;

            for (var c : cruises) {
                UUID cruiseId = uuid(c, "id");
                long revBefore = count(c, "revision");
                var stops = store.jdbc.queryForList("""
                        SELECT cp.id AS stop_id, cp.arrival_at, cp.departure_at, p.code, p.name, p.latitude, p.longitude
                        FROM casms_core.cruise_port cp
                        JOIN casms_core.port p ON p.id = cp.port_id
                        WHERE cp.cruise_id = ?
                        ORDER BY cp.seq ASC
                        """, cruiseId);
                for (var s : stops) {
                    Instant arrAt = instant(s, "arrival_at");
                    Instant depAt = instant(s, "departure_at");
                    if (arrAt.isAfter(horizonEnd) || depAt.isBefore(horizonStart)) continue;

                    BigDecimal lat = (BigDecimal) s.get("latitude");
                    BigDecimal lon = (BigDecimal) s.get("longitude");
                    Instant targetHour = arrAt.atZone(VN_ZONE).truncatedTo(ChronoUnit.HOURS).toInstant();
                    String cacheKey = lat + "," + lon + "@" + targetHour;
                    var res = fetchCache.computeIfAbsent(cacheKey, k -> weatherAdapter.fetchForecast(lat, lon, arrAt, now));

                    // Verify schedule revision did not mutate mid-evaluation before persisting
                    Long currentRev = store.jdbc.queryForObject(
                            "SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
                    if (currentRev == null || currentRev != revBefore) break;

                    UUID refId = UUID.randomUUID();
                    store.jdbc.update("""
                            INSERT INTO casms_core.weather_reference(
                                id, cruise_id, cruise_port_id, provider_source, location_label,
                                latitude, longitude, forecast_valid_at, forecast_issued_at, fetched_at,
                                values_json, units_json, availability_status, source_warning, created_by,
                                source_origin, source_classification, coverage_scope, cruise_schedule_revision)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, NULL,
                                'SYSTEM_JOB', 'MODEL_FORECAST', 'PORT_ONLY', ?)
                            """, refId, cruiseId, uuid(s, "stop_id"), res.providerSource(),
                            string(s, "code") + " - " + string(s, "name"),
                            lat, lon, Timestamp.from(res.forecastValidAt()),
                            res.forecastIssuedAt() == null ? null : Timestamp.from(res.forecastIssuedAt()),
                            Timestamp.from(res.fetchedAt()), encode(res.values()), encode(res.units()),
                            res.availabilityStatus(), res.sourceWarning(), revBefore);
                    refsRecorded++;

                    ScreeningOutcome screen = screenModelForecast(res);
                    if (screen != null) {
                        String dedupKey = "MODEL:" + screen.hazardType() + ":STOP:" + uuid(s, "stop_id") + ":" + targetHour;
                        int outcome = upsertAlert(
                                cruiseId, uuid(s, "stop_id"), null, refId, null, dedupKey, revBefore,
                                "MODEL_FORECAST", res.providerSource(), screen.hazardType(), screen.priority(),
                                null, "PORT_ONLY", res.availabilityStatus(),
                                arrAt, depAt, res.forecastValidAt(), res.forecastIssuedAt(), res.fetchedAt(),
                                res.values(), res.units(), screen.reason());
                        if (outcome == 1) alertsCreated++;
                        else if (outcome == 2) alertsUpdated++;
                        else alertsDeduped++;
                    }
                }
            }
            return new WeatherMonitoringRunResult(now, origin, cruises.size(), refsRecorded,
                    alertsCreated, alertsUpdated, alertsDeduped,
                    "Phạm vi kiểm tra: PORT_ONLY (chưa có hình học hải trình chính thức để khẳng định phủ toàn tuyến biển).");
        } finally {
            sweepInFlight.set(false);
        }
    }

    // --- Official Weather Bulletin Manual Ingestion & Retraction (OPS only) ---

    @Transactional
    WeatherBulletinView createOfficialBulletin(CorePrincipal actor, WeatherBulletinCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        String extId = text(body.externalEventId(), 120);
        String issuer = text(body.issuer(), 200);
        String srcRef = text(body.sourceReference(), 500);
        String hazard = text(body.hazardType(), 48).toUpperCase();
        String severity = text(body.officialSeverity(), 32).toUpperCase();
        String region = text(body.regionCode(), 64).toUpperCase();
        String title = text(body.title(), 300);
        String summary = text(body.summary(), 2000);
        Instant effFrom = required(body.effectiveFrom());
        Instant expAt = required(body.expiresAt());
        if (!expAt.isAfter(effFrom)) throw error(BAD_REQUEST);
        List<UUID> affectedPorts = body.affectedPortIds() == null ? List.of() : body.affectedPortIds();

        // Supersede previous active version of same external_event_id
        Integer nextVer = store.jdbc.queryForObject(
                "SELECT coalesce(max(bulletin_version), 0) + 1 FROM casms_core.weather_bulletin WHERE external_event_id = ?",
                Integer.class, extId);
        store.jdbc.update("""
                UPDATE casms_core.weather_bulletin
                SET status = 'SUPERSEDED'
                WHERE external_event_id = ? AND status = 'ACTIVE'
                """, extId);

        UUID id = UUID.randomUUID();
        Instant now = clock.now();
        store.jdbc.update("""
                INSERT INTO casms_core.weather_bulletin(
                    id, external_event_id, bulletin_version, issuer, source_url, source_reference,
                    ingestion_mode, hazard_type, official_severity, region_code, affected_port_ids,
                    title, summary, issued_at, effective_from, expires_at, received_at, status, created_by)
                VALUES (?, ?, ?, ?, ?, ?, 'MANUAL_INGESTION', ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, 'ACTIVE', ?)
                """, id, extId, nextVer, issuer, optional(body.sourceUrl(), 500), srcRef,
                hazard, severity, region, encode(affectedPorts), title, summary,
                body.issuedAt() == null ? null : Timestamp.from(body.issuedAt()),
                Timestamp.from(effFrom), Timestamp.from(expAt), Timestamp.from(now), actor.id());

        // Evaluate spatial + temporal overlap against upcoming non-cancelled/non-completed cruises
        var candidateCruises = store.jdbc.queryForList("""
                SELECT id, revision, departure_at, return_at
                FROM casms_core.cruise
                WHERE status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                  AND departure_at <= ? AND return_at >= ?
                """, Timestamp.from(expAt), Timestamp.from(effFrom));

        int impacted = 0;
        String prio = mapOfficialSeverityToPriority(severity);
        for (var c : candidateCruises) {
            UUID cruiseId = uuid(c, "id");
            boolean portMatched = affectedPorts.isEmpty();
            UUID matchedStopId = null;
            if (!portMatched) {
                var stops = store.jdbc.queryForList(
                        "SELECT id, port_id FROM casms_core.cruise_port WHERE cruise_id = ? ORDER BY seq", cruiseId);
                for (var st : stops) {
                    if (affectedPorts.contains(uuid(st, "port_id"))) {
                        portMatched = true;
                        matchedStopId = uuid(st, "id");
                        break;
                    }
                }
            }
            if (!portMatched) continue;

            String dedupKey = "BULLETIN:" + extId;
            String reason = "[BẢN TIN CHÍNH THỨC - " + issuer + " v" + nextVer + "] " + title
                    + " (Nguồn: " + srcRef + "; ghi nhận thủ công MANUAL_INGESTION).";
            Map<String, Object> vals = Map.of(
                    "externalEventId", extId,
                    "bulletinVersion", nextVer,
                    "issuer", issuer,
                    "regionCode", region,
                    "ingestionMode", "MANUAL_INGESTION");
            upsertAlert(
                    cruiseId, matchedStopId, null, null, id, dedupKey, count(c, "revision"),
                    "OFFICIAL_BULLETIN", issuer, hazard, prio, severity, "REGION_BULLETIN", "AVAILABLE",
                    effFrom, expAt, effFrom, body.issuedAt(), now, vals, Map.of(), reason);
            impacted++;
        }

        return toBulletinView(store.one("""
                SELECT id, external_event_id, bulletin_version, issuer, source_url, source_reference,
                       ingestion_mode, hazard_type, official_severity, region_code,
                       affected_port_ids::text AS affected_port_ids, title, summary,
                       issued_at, effective_from, expires_at, received_at, status,
                       retracted_at, retraction_reason, created_by
                FROM casms_core.weather_bulletin WHERE id = ?
                """, id), impacted);
    }

    @Transactional(readOnly = true)
    List<WeatherBulletinView> listOfficialBulletins(CorePrincipal actor, String status) {
        store.authorize(actor, OPERATIONS_MANAGER);
        String sql = """
                SELECT id, external_event_id, bulletin_version, issuer, source_url, source_reference,
                       ingestion_mode, hazard_type, official_severity, region_code,
                       affected_port_ids::text AS affected_port_ids, title, summary,
                       issued_at, effective_from, expires_at, received_at, status,
                       retracted_at, retraction_reason, created_by
                FROM casms_core.weather_bulletin
                """ + (status != null && !status.isBlank() ? " WHERE status = ?" : "") + " ORDER BY received_at DESC LIMIT 100";
        var rows = (status != null && !status.isBlank())
                ? store.jdbc.queryForList(sql, status.trim().toUpperCase())
                : store.jdbc.queryForList(sql);
        return rows.stream().map(r -> toBulletinView(r, 0)).toList();
    }

    @Transactional
    WeatherBulletinView retractOfficialBulletin(CorePrincipal actor, UUID bulletinId, WeatherBulletinRetract body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        String reason = body == null || body.reason() == null || body.reason().isBlank()
                ? "Bản tin đã được cơ quan phát hành hủy/thu hồi."
                : text(body.reason(), 500);
        Instant now = clock.now();
        int updated = store.jdbc.update("""
                UPDATE casms_core.weather_bulletin
                SET status = 'RETRACTED', retracted_at = ?, retraction_reason = ?
                WHERE id = ? AND status = 'ACTIVE'
                """, Timestamp.from(now), reason, bulletinId);
        if (updated == 0) throw error(CONFLICT);

        int affectedAlerts = store.jdbc.update("""
                UPDATE casms_core.weather_alert
                SET alert_status = 'RETRACTED',
                    reason = left(reason || ' [RETRACTED: ' || ? || ']', 1000),
                    material_update_count = material_update_count + 1,
                    updated_at = ?
                WHERE weather_bulletin_id = ?
                """, reason, Timestamp.from(now), bulletinId);

        return toBulletinView(store.one("""
                SELECT id, external_event_id, bulletin_version, issuer, source_url, source_reference,
                       ingestion_mode, hazard_type, official_severity, region_code,
                       affected_port_ids::text AS affected_port_ids, title, summary,
                       issued_at, effective_from, expires_at, received_at, status,
                       retracted_at, retraction_reason, created_by
                FROM casms_core.weather_bulletin WHERE id = ?
                """, bulletinId), affectedAlerts);
    }

    // --- OPS Weather Alert Inbox & Acknowledge ---

    @Transactional(readOnly = true)
    WeatherAlertPage listOpsAlerts(
            CorePrincipal actor, String status, String priority, UUID cruiseId,
            Instant from, Instant to, int page, int size) {
        store.authorize(actor, OPERATIONS_MANAGER);
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND a.alert_status = ? ");
            params.add(status.trim().toUpperCase());
        }
        if (priority != null && !priority.isBlank()) {
            where.append(" AND a.review_priority = ? ");
            params.add(priority.trim().toUpperCase());
        }
        if (cruiseId != null) {
            where.append(" AND a.cruise_id = ? ");
            params.add(cruiseId);
        }
        if (from != null) {
            where.append(" AND a.affected_ends_at >= ? ");
            params.add(Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND a.affected_starts_at <= ? ");
            params.add(Timestamp.from(to));
        }

        long total = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.weather_alert a " + where,
                Long.class, params.toArray());

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add(safePage * safeSize);
        var rows = store.jdbc.queryForList("""
                SELECT a.*, a.values_json::text AS values_text, a.units_json::text AS units_text,
                       c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status
                FROM casms_core.weather_alert a
                JOIN casms_core.cruise c ON c.id = a.cruise_id
                """ + where + " ORDER BY a.updated_at DESC, a.affected_starts_at ASC LIMIT ? OFFSET ?",
                pageParams.toArray());
        return new WeatherAlertPage(rows.stream().map(this::toAlertView).toList(), total, safePage, safeSize);
    }

    @Transactional
    WeatherAlertView acknowledgeAlert(CorePrincipal actor, UUID alertId, WeatherAlertAcknowledge body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        String note = body == null || body.note() == null ? null : optional(body.note(), 1000);
        UUID reviewId = body == null ? null : body.linkedReviewId();
        var existing = store.one("SELECT cruise_id, alert_status FROM casms_core.weather_alert WHERE id = ?", alertId);
        if (reviewId != null) {
            var rev = store.one("SELECT cruise_id FROM casms_core.weather_review WHERE id = ?", reviewId);
            if (!uuid(existing, "cruise_id").equals(uuid(rev, "cruise_id"))) throw error(CONFLICT);
        }
        Instant now = clock.now();
        store.jdbc.update("""
                UPDATE casms_core.weather_alert
                SET alert_status = 'ACKNOWLEDGED',
                    acknowledged_by = ?,
                    acknowledged_at = ?,
                    acknowledgement_note = ?,
                    linked_review_id = coalesce(?, linked_review_id),
                    updated_at = ?
                WHERE id = ?
                """, actor.id(), Timestamp.from(now), note, reviewId, Timestamp.from(now), alertId);
        return toAlertView(store.one("""
                SELECT a.*, a.values_json::text AS values_text, a.units_json::text AS units_text,
                       c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status
                FROM casms_core.weather_alert a
                JOIN casms_core.cruise c ON c.id = a.cruise_id
                WHERE a.id = ?
                """, alertId));
    }

    // --- SC-BE08.4 OPS Rescheduling Decision Support (Read-Only, Lifecycle-Protected) ---

    @Transactional(readOnly = true)
    WeatherReschedulePreviewResponse previewWeatherReschedule(
            CorePrincipal actor, UUID cruiseId, WeatherReschedulePreviewRequest body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        Instant proposedDep = required(body.proposedDepartureAt());

        var cruise = store.one("""
                SELECT id, code, title, ship_id, status, sale_control, revision, departure_at, return_at
                FROM casms_core.cruise WHERE id = ?
                """, cruiseId);
        String status = string(cruise, "status");
        boolean openForSale = "OPEN".equals(string(cruise, "sale_control"));
        Instant curDep = instant(cruise, "departure_at");
        Instant curRet = instant(cruise, "return_at");
        Duration shift = Duration.between(curDep, proposedDep);
        Instant proposedRet = curRet.plus(shift);
        UUID shipId = uuid(cruise, "ship_id");

        int activeBookings = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.booking WHERE cruise_id = ? AND booking_status NOT IN ('CANCELLED', 'EXPIRED')",
                Integer.class, cruiseId);
        int paidBookings = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.booking WHERE cruise_id = ? AND booking_status = 'CONFIRMED'",
                Integer.class, cruiseId);
        int paxCount = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE b.cruise_id = ? AND b.booking_status NOT IN ('CANCELLED', 'EXPIRED')
                """, Integer.class, cruiseId);
        int entCount = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.passenger_entitlement pe
                JOIN casms_core.booking b ON b.id = pe.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED'
                """, Integer.class, cruiseId);
        int staleReviews = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.weather_review WHERE cruise_id = ? AND review_status = 'REVIEWED'",
                Integer.class, cruiseId);

        List<String> conflicts = new ArrayList<>();
        List<String> advisories = new ArrayList<>();

        // Check forecast coverage at proposed departure
        Instant now = clock.now();
        String proposedForecastCov;
        if (proposedDep.isAfter(now.plus(WeatherProviderAdapter.FORECAST_HORIZON_DAYS, ChronoUnit.DAYS))) {
            proposedForecastCov = "OUTSIDE_HORIZON";
            advisories.add("Ngày khởi hành đề xuất vượt chân trời dự báo 7 ngày — không có dự báo KHÔNG phải bằng chứng thời tiết tốt hơn.");
        } else {
            proposedForecastCov = "WITHIN_FORECAST_HORIZON";
        }

        // Check ship maintenance overlap on proposed window
        int maintConflicts = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.fleet_maintenance_block
                WHERE ship_id = ? AND scope_type = 'SHIP' AND status = 'SCHEDULED'
                  AND starts_at < ? AND ends_at > ?
                """, Integer.class, shipId, Timestamp.from(proposedRet), Timestamp.from(proposedDep));
        if (maintConflicts > 0) {
            conflicts.add("SHIP_MAINTENANCE_CONFLICT: Tàu có " + maintConflicts + " lịch bảo trì trùng khung giờ đề xuất.");
        }

        // Check team & commercial rate validity on proposed dates
        LocalDate propDepDate = proposedDep.atZone(VN_ZONE).toLocalDate();
        LocalDate propRetDate = proposedRet.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int expiredTeams = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_team
                WHERE cruise_id = ? AND (valid_from > ? OR valid_to < ?)
                """, Integer.class, cruiseId, Date.valueOf(propDepDate), Date.valueOf(propRetDate));
        if (expiredTeams > 0) {
            conflicts.add("TEAM_CONTRACT_EXPIRED: " + expiredTeams + " đội thuê ngoài không bao phủ ngày đề xuất.");
        }
        int expiredOffers = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_offering co
                JOIN casms_core.contract_offering r ON r.id = co.rate_id
                JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                WHERE co.cruise_id = ? AND co.source_kind = 'COMMERCIAL'
                  AND (r.effective_from > ? OR r.effective_to < ? OR k.valid_from > ? OR k.valid_to < ?)
                """, Integer.class, cruiseId,
                Date.valueOf(propDepDate), Date.valueOf(propRetDate),
                Date.valueOf(propDepDate), Date.valueOf(propRetDate));
        if (expiredOffers > 0) {
            conflicts.add("COMMERCIAL_RATE_OUT_OF_RANGE: " + expiredOffers + " dịch vụ thương mại có biểu giá/hợp đồng không bao phủ ngày đề xuất.");
        }

        if (!"DRAFT".equals(status) || openForSale || activeBookings > 0) {
            advisories.add("Chuyến đã duyệt/mở bán/có booking hoặc đang vận hành: hệ thống KHÔNG tự động dời lịch, KHÔNG ép về DRAFT và KHÔNG thay đổi booking/quyền lợi/chứng từ đã khóa.");
            advisories.add("Cần quyết định chính sách chính thức từ Product Owner (POST_APPROVAL_RESCHEDULE_DECISION_REQUIRED) trước khi thực hiện sửa đổi sau phê duyệt.");
            return new WeatherReschedulePreviewResponse(
                    cruiseId, string(cruise, "code"), status, openForSale, count(cruise, "revision"),
                    curDep, curRet, proposedDep, proposedRet,
                    "POST_APPROVAL_RESCHEDULE_DECISION_REQUIRED", "RESCHEDULE_REVIEW_REQUIRED", false,
                    activeBookings, paidBookings, paxCount, entCount, staleReviews,
                    proposedForecastCov, List.copyOf(conflicts), List.copyOf(advisories));
        }

        advisories.add("Chuyến đang ở trạng thái DRAFT: sử dụng quy trình cập nhật lịch trình chuẩn (PUT /api/cruises/{id}/itinerary) với If-Match/revision và quy trình phê duyệt chuẩn.");
        if (staleReviews > 0) {
            advisories.add("Thay đổi lịch trình sẽ làm " + staleReviews + " bản rà soát thời tiết cũ chuyển sang cần rà soát lại (NEEDS_RE_REVIEW).");
        }
        return new WeatherReschedulePreviewResponse(
                cruiseId, string(cruise, "code"), status, openForSale, count(cruise, "revision"),
                curDep, curRet, proposedDep, proposedRet,
                "DRAFT_RESCHEDULE_PREVIEW_READY", "DRAFT_CANONICAL_ITINERARY_FLOW", false,
                activeBookings, paidBookings, paxCount, entCount, staleReviews,
                proposedForecastCov, List.copyOf(conflicts), List.copyOf(advisories));
    }

    // --- Internal Helpers ---

    private record ScreeningOutcome(String hazardType, String priority, String reason) {}

    private ScreeningOutcome screenModelForecast(WeatherProviderAdapter.ForecastResult res) {
        if (!"AVAILABLE".equals(res.availabilityStatus())) {
            if ("UNAVAILABLE".equals(res.availabilityStatus()) || "STALE".equals(res.availabilityStatus())) {
                return new ScreeningOutcome("FORECAST_DATA_GAP", "INFO",
                        "Thiếu hoặc cũ dữ liệu dự báo (" + res.availabilityStatus() + "): "
                                + (res.sourceWarning() == null ? "cần kiểm tra nguồn chính thức." : res.sourceWarning()));
            }
            return null;
        }
        Map<String, Object> v = res.values();
        Double wave = numOrNull(v.get("wave_height"));
        Double gust = numOrNull(v.get("wind_gusts_10m"));
        Double precip = numOrNull(v.get("precipitation"));
        Double code = numOrNull(v.get("weather_code"));

        if (code != null && code >= 95) {
            return new ScreeningOutcome("MODEL_THUNDERSTORM_INDICATED", "CRITICAL",
                    "Mô hình dự báo có dông/sét (weather_code=" + code.intValue()
                            + "). Cần OPS đối chiếu bản tin chính thức (không tự kết luận SAFE/UNSAFE).");
        }
        if (wave != null && wave >= waveCriticalMeters) {
            return new ScreeningOutcome("MODEL_HIGH_WAVE_INDICATED", "CRITICAL",
                    "Mô hình dự báo sóng lớn (" + wave + " m >= ngưỡng sàng lọc " + waveCriticalMeters + " m). Cần OPS xem xét.");
        }
        if (wave != null && wave >= waveHighMeters) {
            return new ScreeningOutcome("MODEL_HIGH_WAVE_INDICATED", "HIGH",
                    "Mô hình dự báo sóng cao (" + wave + " m >= ngưỡng sàng lọc " + waveHighMeters + " m). Cần OPS xem xét.");
        }
        if (gust != null && gust >= windGustHighKmh) {
            return new ScreeningOutcome("MODEL_STRONG_WIND_INDICATED", "HIGH",
                    "Mô hình dự báo gió giật mạnh (" + gust + " km/h >= ngưỡng sàng lọc " + windGustHighKmh + " km/h). Cần OPS xem xét.");
        }
        if (precip != null && precip >= precipHighMm) {
            return new ScreeningOutcome("MODEL_HEAVY_PRECIPITATION_INDICATED", "HIGH",
                    "Mô hình dự báo mưa lớn (" + precip + " mm/h >= ngưỡng sàng lọc " + precipHighMm + " mm/h). Cần OPS xem xét.");
        }
        return null;
    }

    private int upsertAlert(
            UUID cruiseId, UUID stopId, UUID legId, UUID refId, UUID bulletinId,
            String dedupKey, long scheduleRev, String sourceClassification, String providerSource,
            String hazardType, String priority, String officialSeverity, String coverageScope,
            String availabilityStatus, Instant affStart, Instant affEnd,
            Instant validAt, Instant issuedAt, Instant fetchedAt,
            Map<String, Object> values, Map<String, String> units, String reason) {
        var existingRows = store.jdbc.queryForList(
                "SELECT id, review_priority, alert_status, cruise_schedule_revision FROM casms_core.weather_alert WHERE cruise_id = ? AND dedup_key = ?",
                cruiseId, dedupKey);
        Instant now = clock.now();
        String emailStatus = (alertEmailEnabled && !alertEmailRecipients.isBlank()) ? "SKIPPED" : "NOT_CONFIGURED";

        if (existingRows.isEmpty()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.weather_alert(
                        id, cruise_id, cruise_port_id, cruise_leg_id, weather_reference_id, weather_bulletin_id,
                        dedup_key, cruise_schedule_revision, source_classification, provider_source,
                        hazard_type, review_priority, official_severity, coverage_scope, availability_status,
                        affected_starts_at, affected_ends_at, forecast_valid_at, forecast_issued_at, fetched_at,
                        values_json, units_json, reason, alert_status, email_delivery_status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                        CAST(? AS jsonb), CAST(? AS jsonb), ?, 'OPEN', ?, ?, ?)
                    """, UUID.randomUUID(), cruiseId, stopId, legId, refId, bulletinId,
                    dedupKey, scheduleRev, sourceClassification, providerSource,
                    hazardType, priority, officialSeverity, coverageScope, availabilityStatus,
                    Timestamp.from(affStart), Timestamp.from(affEnd),
                    validAt == null ? null : Timestamp.from(validAt),
                    issuedAt == null ? null : Timestamp.from(issuedAt),
                    Timestamp.from(fetchedAt), encode(values), encode(units),
                    reason, emailStatus, Timestamp.from(now), Timestamp.from(now));
            return 1;
        }

        var ex = existingRows.get(0);
        UUID alertId = uuid(ex, "id");
        String oldPrio = string(ex, "review_priority");
        String oldStatus = string(ex, "alert_status");
        long oldRev = count(ex, "cruise_schedule_revision");
        boolean escalated = PRIORITY_ORDER.indexOf(priority) > PRIORITY_ORDER.indexOf(oldPrio);
        boolean revChanged = scheduleRev != oldRev;
        boolean bulletinUpdated = bulletinId != null;

        if (!escalated && !revChanged && !bulletinUpdated) {
            // Exact duplicate re-poll -> update fetched_at only, do NOT reopen or duplicate unread alert
            store.jdbc.update("UPDATE casms_core.weather_alert SET fetched_at = ?, updated_at = ? WHERE id = ?",
                    Timestamp.from(fetchedAt), Timestamp.from(now), alertId);
            return 0;
        }

        String nextStatus = "ACKNOWLEDGED".equals(oldStatus) ? "REVIEW_REQUIRED" : "OPEN";
        store.jdbc.update("""
                UPDATE casms_core.weather_alert
                SET weather_reference_id = coalesce(?, weather_reference_id),
                    weather_bulletin_id = coalesce(?, weather_bulletin_id),
                    cruise_schedule_revision = ?,
                    review_priority = ?,
                    official_severity = coalesce(?, official_severity),
                    availability_status = ?,
                    affected_starts_at = ?,
                    affected_ends_at = ?,
                    forecast_valid_at = ?,
                    forecast_issued_at = ?,
                    fetched_at = ?,
                    values_json = CAST(? AS jsonb),
                    units_json = CAST(? AS jsonb),
                    reason = ?,
                    alert_status = ?,
                    material_update_count = material_update_count + 1,
                    updated_at = ?
                WHERE id = ?
                """, refId, bulletinId, scheduleRev, priority, officialSeverity, availabilityStatus,
                Timestamp.from(affStart), Timestamp.from(affEnd),
                validAt == null ? null : Timestamp.from(validAt),
                issuedAt == null ? null : Timestamp.from(issuedAt),
                Timestamp.from(fetchedAt), encode(values), encode(units),
                reason, nextStatus, Timestamp.from(now), alertId);
        return 2;
    }

    private static String mapOfficialSeverityToPriority(String severity) {
        if (severity == null) return "HIGH";
        String s = severity.toUpperCase();
        if (s.contains("EXTREME") || s.contains("SEVERE") || s.contains("CRITICAL") || s.contains("LEVEL_4") || s.contains("LEVEL_5")) {
            return "CRITICAL";
        }
        if (s.contains("HIGH") || s.contains("WARNING") || s.contains("LEVEL_3")) return "HIGH";
        if (s.contains("MODERATE") || s.contains("WATCH") || s.contains("LEVEL_2")) return "MEDIUM";
        return "LOW";
    }

    private static Double numOrNull(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }

    private WeatherBulletinView toBulletinView(Map<String, Object> r, int impactedCount) {
        List<UUID> ports = r.get("affected_port_ids") == null
                ? List.of()
                : decode(string(r, "affected_port_ids"), new TypeReference<List<UUID>>() {});
        return new WeatherBulletinView(
                uuid(r, "id"), string(r, "external_event_id"), integer(r, "bulletin_version"),
                string(r, "issuer"), string(r, "source_url"), string(r, "source_reference"),
                string(r, "ingestion_mode"), string(r, "hazard_type"), string(r, "official_severity"),
                string(r, "region_code"), ports, string(r, "title"), string(r, "summary"),
                instant(r, "issued_at"), instant(r, "effective_from"), instant(r, "expires_at"),
                instant(r, "received_at"), string(r, "status"), instant(r, "retracted_at"),
                string(r, "retraction_reason"), uuid(r, "created_by"), impactedCount);
    }

    private WeatherAlertView toAlertView(Map<String, Object> r) {
        UUID cid = uuid(r, "cruise_id");
        Map<String, Object> vals = r.get("values_text") == null
                ? Map.of() : decode(string(r, "values_text"), new TypeReference<Map<String, Object>>() {});
        Map<String, String> units = r.get("units_text") == null
                ? Map.of() : decode(string(r, "units_text"), new TypeReference<Map<String, String>>() {});
        return new WeatherAlertView(
                uuid(r, "id"), cid, string(r, "cruise_code"), string(r, "cruise_title"), string(r, "cruise_status"),
                uuid(r, "cruise_port_id"), uuid(r, "cruise_leg_id"),
                uuid(r, "weather_reference_id"), uuid(r, "weather_bulletin_id"),
                string(r, "dedup_key"), count(r, "cruise_schedule_revision"),
                string(r, "source_classification"), string(r, "provider_source"),
                string(r, "hazard_type"), string(r, "review_priority"), string(r, "official_severity"),
                string(r, "coverage_scope"), string(r, "availability_status"),
                instant(r, "affected_starts_at"), instant(r, "affected_ends_at"),
                instant(r, "forecast_valid_at"), instant(r, "forecast_issued_at"), instant(r, "fetched_at"),
                vals, units, string(r, "reason"), string(r, "alert_status"),
                integer(r, "material_update_count"), uuid(r, "acknowledged_by"), instant(r, "acknowledged_at"),
                string(r, "acknowledgement_note"), uuid(r, "linked_review_id"),
                string(r, "email_delivery_status"), "/api/cruises/" + cid + "/weather-reviews");
    }

    private String encode(Object v) {
        try {
            return json.writeValueAsString(v);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("JSON serialization failed", ex);
        }
    }

    private <T> T decode(String raw, TypeReference<T> ref) {
        try {
            return json.readValue(raw, ref);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("JSON deserialization failed", ex);
        }
    }
}
