package com.casms.coreiam;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
 * SC01-B + SC01-C + SC01-D:
 * Weather Forecast Monitoring (Full Port-Stay Coverage), Official Bulletin Ingestion
 * (Explicit Scoped Port/Time Matching — No Unmapped Broadcast), Durable OPS In-App Alert Inbox
 * with Deterministic Material-Hash Revision Dedupe, Append-Only History, and Controlled
 * Read-Only Rescheduling Decision Support.
 *
 * Non-negotiable invariants:
 * - Never auto-cancels, auto-reschedules, auto-navigates, or declares SAFE/UNSAFE.
 * - Never conflates model weather codes (explicit WMO 95/96/99) with official storm warnings.
 * - Missing/stale/outside-horizon data is surfaced as an information gap, never clear weather.
 * - Scheduled refreshes use SYSTEM_JOB provenance (created_by = null) + advisory DB lock.
 * - Approved/open-for-sale/sold/in-progress cruises are strictly read-only for reschedule review.
 */
@Service
class WeatherMonitoringService {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Set<Integer> THUNDERSTORM_WMO_CODES = Set.of(95, 96, 99);
    private static final int CRUISE_BATCH_SIZE = 100;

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
            int alertRevision,
            String materialHash,
            Instant lastMaterialChangeAt,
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
            List<Map<String, Object>> contributingObservations,
            String reason,
            String alertStatus,
            int materialUpdateCount,
            UUID acknowledgedBy,
            Instant acknowledgedAt,
            String acknowledgementNote,
            UUID linkedReviewId,
            String reviewDecision,
            String reviewRationale,
            UUID reviewedBy,
            Instant reviewedAt,
            Integer reviewedAlertRevision,
            String emailDeliveryStatus,
            String actionableLink
    ) {}

    record WeatherAlertPage(List<WeatherAlertView> items, long total, int page, int size) {}

    record WeatherAlertHistoryItem(
            UUID id,
            UUID alertId,
            UUID cruiseId,
            int alertRevision,
            String eventType,
            String alertStatus,
            String reviewPriority,
            String materialHash,
            Instant affectedStartsAt,
            Instant affectedEndsAt,
            UUID actorId,
            String note,
            Instant recordedAt
    ) {}

    record WeatherAlertAcknowledge(Integer expectedAlertRevision, String note, UUID linkedReviewId) {
        WeatherAlertAcknowledge(String note, UUID linkedReviewId) {
            this(null, note, linkedReviewId);
        }
    }

    record WeatherAlertReviewRequest(Integer expectedAlertRevision, String decision, String rationale) {}

    record WeatherMonitoringRunResult(
            Instant executedAt,
            String sourceOrigin,
            UUID triggeredByActorId,
            int cruisesEvaluated,
            int referencesRecorded,
            int alertsCreated,
            int alertsUpdatedOrReopened,
            int alertsResolved,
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

    WeatherMonitoringRunResult runMonitoringSweep(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER);
        return runMonitoringSweepInternal("SYSTEM_JOB", actor.id());
    }

    /**
     * SC01-B + SC01-C Monitoring Sweep:
     * - DB advisory lock across instances (no long DB transaction during upstream HTTP fetches).
     * - Paginates ALL eligible cruises (>100 fairness, no LIMIT 100 truncation).
     * - Evaluates ENTIRE port stay [arrival_at, departure_at) hourly slots intersecting forecast horizon.
     * - Coalesces adjacent hazardous hours into episodes with deterministic material_hash.
     */
    WeatherMonitoringRunResult runMonitoringSweepInternal(String origin, UUID triggeredByActorId) {
        // BE-06: Pin a single JDBC Connection for session-level pg_try_advisory_lock / pg_advisory_unlock
        // so HikariCP never unlocks on a different pooled connection and leaks the lock.
        javax.sql.DataSource ds = store.jdbc.getDataSource();
        java.sql.Connection lockConn = null;
        boolean locked = false;
        try {
            if (ds != null) {
                lockConn = ds.getConnection();
                try (var ps = lockConn.prepareStatement("SELECT pg_try_advisory_lock(hashtext('casms_weather_monitor_sweep'))");
                     var rs = ps.executeQuery()) {
                    locked = rs.next() && rs.getBoolean(1);
                }
            } else {
                locked = Boolean.TRUE.equals(store.jdbc.queryForObject(
                        "SELECT pg_try_advisory_lock(hashtext('casms_weather_monitor_sweep'))", Boolean.class));
            }
        } catch (java.sql.SQLException ex) {
            if (lockConn != null) {
                try { lockConn.close(); } catch (java.sql.SQLException ignored) {}
            }
            throw new IllegalStateException("Failed to acquire weather monitoring advisory lock", ex);
        }
        if (!locked) {
            if (lockConn != null) {
                try { lockConn.close(); } catch (java.sql.SQLException ignored) {}
            }
            return new WeatherMonitoringRunResult(clock.now(), origin, triggeredByActorId, 0, 0, 0, 0, 0, 0,
                    "Bỏ qua lượt quét vì instance/worker khác đang giữ DB advisory lock giám sát thời tiết.");
        }
        try {
            Instant now = clock.now();
            Instant horizonStart = now.minus(6, ChronoUnit.HOURS);
            Instant horizonEnd = now.plus(WeatherProviderAdapter.FORECAST_HORIZON_DAYS, ChronoUnit.DAYS);

            Map<String, WeatherProviderAdapter.ForecastResult> fetchCache = new HashMap<>();
            int totalCruises = 0;
            int refsRecorded = 0;
            int alertsCreated = 0;
            int alertsUpdated = 0;
            int alertsResolved = 0;
            int alertsDeduped = 0;
            int offset = 0;

            while (true) {
                var cruises = store.jdbc.queryForList("""
                        SELECT id, code, title, status, revision, departure_at, return_at
                        FROM casms_core.cruise
                        WHERE status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                          AND departure_at <= ? AND return_at >= ?
                        ORDER BY departure_at ASC, id ASC
                        LIMIT ? OFFSET ?
                        """, Timestamp.from(horizonEnd), Timestamp.from(horizonStart), CRUISE_BATCH_SIZE, offset);
                if (cruises.isEmpty()) break;
                totalCruises += cruises.size();
                offset += cruises.size();

                for (var c : cruises) {
                    UUID cruiseId = uuid(c, "id");
                    long revBefore = count(c, "revision");
                    var stops = store.jdbc.queryForList("""
                            SELECT cp.id AS stop_id,
                                   COALESCE(
                                       (SELECT a.actual_at FROM casms_core.actual_stop_event a
                                        WHERE a.cruise_port_id = cp.id AND a.event_type = 'ACTUAL_ARRIVAL' AND a.is_canonical = true LIMIT 1),
                                       (SELECT e.estimated_arrival_at FROM casms_core.operational_stop_estimate e
                                        WHERE e.cruise_port_id = cp.id AND e.is_current = true LIMIT 1),
                                       cp.arrival_at
                                   ) AS arrival_at,
                                   COALESCE(
                                       (SELECT a.actual_at FROM casms_core.actual_stop_event a
                                        WHERE a.cruise_port_id = cp.id AND a.event_type = 'ACTUAL_DEPARTURE' AND a.is_canonical = true LIMIT 1),
                                       (SELECT e.estimated_departure_at FROM casms_core.operational_stop_estimate e
                                        WHERE e.cruise_port_id = cp.id AND e.is_current = true LIMIT 1),
                                       cp.departure_at
                                   ) AS departure_at,
                                   p.code, p.name, p.latitude, p.longitude
                            FROM casms_core.cruise_port cp
                            JOIN casms_core.port p ON p.id = cp.port_id
                            WHERE cp.cruise_id = ?
                            ORDER BY cp.seq ASC
                            """, cruiseId);

                    for (var s : stops) {
                        UUID stopId = uuid(s, "stop_id");
                        Instant arrAt = instant(s, "arrival_at");
                        Instant depAt = instant(s, "departure_at");
                        if (arrAt.isAfter(horizonEnd) || depAt.isBefore(horizonStart)) continue;

                        BigDecimal lat = (BigDecimal) s.get("latitude");
                        BigDecimal lon = (BigDecimal) s.get("longitude");
                        Instant effStart = arrAt.isBefore(horizonStart) ? horizonStart : arrAt;
                        Instant effEnd = depAt.isAfter(horizonEnd) ? horizonEnd : depAt;

                        // Sample every hourly slot covering the ENTIRE port stay [effStart, effEnd)
                        List<Instant> sampleHours = buildStayHourlySlots(effStart, effEnd);
                        List<WeatherProviderAdapter.ForecastResult> slotResults = new ArrayList<>();
                        for (Instant slot : sampleHours) {
                            String cacheKey = lat + "," + lon + "@" + slot;
                            var res = fetchCache.computeIfAbsent(cacheKey,
                                    k -> weatherAdapter.fetchForecast(lat, lon, slot, now));
                            slotResults.add(res);
                        }

                        // Verify cruise schedule revision did not change during network fetch
                        Long currentRev = store.jdbc.queryForObject(
                                "SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
                        if (currentRev == null || currentRev != revBefore) break;

                        // Summarize port-stay observation into weather_reference (one consolidated record per stop sweep)
                        int fullCount = (int) slotResults.stream().filter(WeatherProviderAdapter.ForecastResult::hasFullScreeningCoverage).count();
                        int availCount = (int) slotResults.stream().filter(r -> "AVAILABLE".equals(r.availabilityStatus())).count();
                        int partialCount = availCount - fullCount;
                        int unavailCount = (int) slotResults.stream().filter(r -> "UNAVAILABLE".equals(r.availabilityStatus())).count();
                        int staleCount = (int) slotResults.stream().filter(r -> "STALE".equals(r.availabilityStatus())).count();
                        int outsideCount = (int) slotResults.stream().filter(r -> "OUTSIDE_HORIZON".equals(r.availabilityStatus())).count();

                        String aggAvail = availCount > 0 ? "AVAILABLE"
                                : (unavailCount > 0 ? "UNAVAILABLE"
                                : (staleCount > 0 ? "STALE" : "OUTSIDE_HORIZON"));
                        String coverageState = fullCount == slotResults.size() ? "FULL"
                                : (availCount > 0 ? "PARTIAL" : aggAvail);
                        String covNote;
                        if (fullCount == slotResults.size()) {
                            covNote = "PORT_ONLY: phủ đủ " + sampleHours.size() + " mốc giờ trong khoảng lưu cảng (đủ Marine & Forecast).";
                        } else if (availCount > 0) {
                            covNote = "PORT_ONLY_PARTIAL: phủ đầy đủ " + fullCount + "/" + sampleHours.size()
                                    + " mốc giờ, dữ liệu một phần " + partialCount + " mốc giờ.";
                        } else if (outsideCount == slotResults.size()) {
                            covNote = "Ngoài chân trời dự báo 7 ngày tại khu vực cảng.";
                        } else if (staleCount == slotResults.size()) {
                            covNote = "Dữ liệu dự báo thời tiết đã cũ tại khu vực cảng.";
                        } else {
                            covNote = "Chưa có dữ liệu dự báo thời tiết khả dụng tại khu vực cảng.";
                        }

                        // Coalesce hazardous samples across the entire stay by hazardType
                        Map<String, CoalescedEpisode> episodes = coalesceHazardEpisodes(slotResults);
                        Map<String, Object> peakSummaryValues = buildPeakSummary(slotResults);
                        peakSummaryValues.put("coverageState", coverageState);
                        peakSummaryValues.put("fullHours", fullCount);
                        peakSummaryValues.put("partialHours", partialCount);
                        Map<String, String> mergedUnits = new LinkedHashMap<>();
                        slotResults.forEach(r -> mergedUnits.putAll(r.units()));

                        String refWarning = slotResults.stream()
                                .map(WeatherProviderAdapter.ForecastResult::sourceWarning)
                                .filter(w -> w != null && !w.isBlank())
                                .findFirst().orElse(null);

                        UUID refId = UUID.randomUUID();
                        store.jdbc.update("""
                                INSERT INTO casms_core.weather_reference(
                                    id, cruise_id, cruise_port_id, provider_source, location_label,
                                    latitude, longitude, forecast_valid_at, forecast_issued_at, fetched_at,
                                    values_json, units_json, availability_status, source_warning, created_by,
                                    source_origin, source_classification, coverage_scope, cruise_schedule_revision,
                                    valid_from, valid_until, coverage_note, triggered_by_actor_id)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, NULL,
                                    'SYSTEM_JOB', 'MODEL_FORECAST', 'PORT_ONLY', ?, ?, ?, ?, ?)
                                """, refId, cruiseId, stopId, slotResults.get(0).providerSource(),
                                string(s, "code") + " - " + string(s, "name"),
                                lat, lon, Timestamp.from(arrAt),
                                slotResults.get(0).forecastIssuedAt() == null ? null : Timestamp.from(slotResults.get(0).forecastIssuedAt()),
                                Timestamp.from(now), encode(peakSummaryValues), encode(mergedUnits),
                                aggAvail, refWarning, revBefore,
                                Timestamp.from(effStart), Timestamp.from(effEnd), covNote, triggeredByActorId);
                        refsRecorded++;

                        // Upsert detected hazard episodes
                        Set<String> activeDedupKeysForStop = new java.util.HashSet<>();
                        for (CoalescedEpisode ep : episodes.values()) {
                            String dedupKey = "MODEL:" + ep.hazardType() + ":STOP:" + stopId + ":REV:" + revBefore;
                            activeDedupKeysForStop.add(dedupKey);
                            int outcome = upsertAlertEpisode(
                                    cruiseId, stopId, null, refId, null, dedupKey, revBefore,
                                    "MODEL_FORECAST", ep.providerSource(), ep.hazardType(), ep.maxPriority(),
                                    null, "PORT_ONLY", ep.availabilityStatus(),
                                    ep.validFrom(), ep.validUntil(), ep.validFrom(), ep.issuedAt(), now,
                                    ep.peakValues(), mergedUnits, ep.observations(), ep.reason(), triggeredByActorId);
                            if (outcome == 1) alertsCreated++;
                            else if (outcome == 2) alertsUpdated++;
                            else alertsDeduped++;
                        }

                        // W05 + R03: Field-specific AND temporal-window-verified alert resolution.
                        // ONLY resolve an open alert as cleared when 100% of sampled slots verify that hazard's
                        // required field AND the alert's [affected_starts_at, affected_ends_at) is covered by the
                        // current verified sweep window. Distinguish expired/ended windows from hazard recovery.
                        boolean waveVerifiedAll = !slotResults.isEmpty()
                                && slotResults.stream().allMatch(r -> r.hasField("wave_height"));
                        boolean windVerifiedAll = !slotResults.isEmpty()
                                && slotResults.stream().allMatch(r -> r.hasField("wind_gusts_10m"));
                        boolean precipVerifiedAll = !slotResults.isEmpty()
                                && slotResults.stream().allMatch(r -> r.hasField("precipitation"));
                        boolean codeVerifiedAll = !slotResults.isEmpty()
                                && slotResults.stream().allMatch(r -> r.hasField("weather_code"));
                        boolean fullCoverageAll = !slotResults.isEmpty() && fullCount == slotResults.size();
                        Instant sweepWindowStart = sampleHours.isEmpty() ? effStart : sampleHours.get(0);
                        Instant sweepWindowEnd = sampleHours.isEmpty() ? effEnd
                                : sampleHours.get(sampleHours.size() - 1).plus(1, ChronoUnit.HOURS);

                        var openForStop = store.jdbc.queryForList("""
                                SELECT id, dedup_key, hazard_type, alert_revision, review_priority, material_hash, affected_starts_at, affected_ends_at
                                FROM casms_core.weather_alert
                                WHERE cruise_id = ? AND cruise_port_id = ? AND cruise_schedule_revision = ?
                                  AND source_classification = 'MODEL_FORECAST'
                                  AND alert_status IN ('OPEN', 'ACKNOWLEDGED', 'REVIEW_REQUIRED')
                                """, cruiseId, stopId, revBefore);
                        for (var oa : openForStop) {
                            String dk = string(oa, "dedup_key");
                            if (activeDedupKeysForStop.contains(dk)) continue;
                            String ht = string(oa, "hazard_type");
                            Instant affStart = instant(oa, "affected_starts_at");
                            Instant affEnd = instant(oa, "affected_ends_at");
                            String decision = evaluateAlertResolution(
                                    ht, affStart, affEnd, sweepWindowStart, sweepWindowEnd, now,
                                    waveVerifiedAll, windVerifiedAll, precipVerifiedAll, codeVerifiedAll, fullCoverageAll);
                            if (!"KEEP_OPEN".equals(decision)) {
                                UUID aid = uuid(oa, "id");
                                int nextRev = integer(oa, "alert_revision") + 1;
                                String resolveNote;
                                if ("RESOLVED_WINDOW_ENDED".equals(decision)) {
                                    resolveNote = "Khoảng thời gian ảnh hưởng của cảnh báo đã kết thúc (nằm ngoài cửa sổ xác minh hiện hành; không kết luận nguy cơ lịch sử đã biến mất).";
                                } else if ("FORECAST_DATA_GAP".equals(ht)) {
                                    resolveNote = "Nguồn dự báo đã phục hồi đầy đủ Marine & Forecast cho toàn bộ khoảng thời gian ảnh hưởng.";
                                } else {
                                    resolveNote = "Ngưỡng sàng lọc không còn vượt mức với đầy đủ dữ liệu xác minh bao phủ toàn bộ khoảng thời gian ảnh hưởng.";
                                }
                                store.jdbc.update("""
                                        UPDATE casms_core.weather_alert
                                        SET alert_status = 'RESOLVED', resolved_at = ?, alert_revision = ?, updated_at = ?
                                        WHERE id = ?
                                        """, Timestamp.from(now), nextRev, Timestamp.from(now), aid);
                                appendHistory(aid, cruiseId, nextRev, "RESOLVED", "RESOLVED",
                                        string(oa, "review_priority"), string(oa, "material_hash"),
                                        affStart, affEnd, triggeredByActorId, resolveNote, now);
                                alertsResolved++;
                            }
                        }
                    }
                }
                if (cruises.size() < CRUISE_BATCH_SIZE) break;
            }
            return new WeatherMonitoringRunResult(now, origin, triggeredByActorId, totalCruises, refsRecorded,
                    alertsCreated, alertsUpdated, alertsResolved, alertsDeduped,
                    "Phạm vi kiểm tra: PORT_ONLY toàn khoảng lưu cảng [arrival, departure) trong chân trời 7 ngày.");
        } finally {
            if (lockConn != null) {
                try (var ps = lockConn.prepareStatement("SELECT pg_advisory_unlock(hashtext('casms_weather_monitor_sweep'))")) {
                    ps.executeQuery().close();
                } catch (java.sql.SQLException ex) {
                    org.slf4j.LoggerFactory.getLogger(WeatherMonitoringService.class)
                            .warn("Failed to release weather monitoring advisory lock: {}", ex.getMessage());
                } finally {
                    try { lockConn.close(); } catch (java.sql.SQLException ignored) {}
                }
            } else {
                store.jdbc.queryForObject(
                        "SELECT pg_advisory_unlock(hashtext('casms_weather_monitor_sweep'))", Boolean.class);
            }
        }
    }

    // --- Official Weather Bulletin Manual Ingestion & Retraction (OPS only) ---

    @Transactional
    WeatherBulletinView createOfficialBulletin(CorePrincipal actor, WeatherBulletinCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        // BUG-BE-02: Return structured field-level 400 errors on missing required fields, and gracefully default optional metadata.
        if (body.externalEventId() == null || body.externalEventId().isBlank()) {
            throw error(BAD_REQUEST, "EXTERNAL_EVENT_ID_REQUIRED", "externalEventId", "externalEventId is required.");
        }
        if (body.issuer() == null || body.issuer().isBlank()) {
            throw error(BAD_REQUEST, "ISSUER_REQUIRED", "issuer", "issuer is required.");
        }
        if (body.hazardType() == null || body.hazardType().isBlank()) {
            throw error(BAD_REQUEST, "HAZARD_TYPE_REQUIRED", "hazardType", "hazardType is required.");
        }
        if (body.officialSeverity() == null || body.officialSeverity().isBlank()) {
            throw error(BAD_REQUEST, "OFFICIAL_SEVERITY_REQUIRED", "officialSeverity", "officialSeverity is required.");
        }
        if (body.title() == null || body.title().isBlank()) {
            throw error(BAD_REQUEST, "TITLE_REQUIRED", "title", "title is required.");
        }
        if (body.effectiveFrom() == null) {
            throw error(BAD_REQUEST, "EFFECTIVE_FROM_REQUIRED", "effectiveFrom", "effectiveFrom is required.");
        }
        if (body.expiresAt() == null) {
            throw error(BAD_REQUEST, "EXPIRES_AT_REQUIRED", "expiresAt", "expiresAt is required.");
        }
        String extId = text(body.externalEventId(), 120);
        String issuer = text(body.issuer(), 200);
        String srcUrl = optional(body.sourceUrl(), 500);
        String srcRef = (body.sourceReference() == null || body.sourceReference().isBlank())
                ? (srcUrl != null ? srcUrl : "MANUAL_INGESTION:" + extId)
                : text(body.sourceReference(), 500);
        String hazard = text(body.hazardType(), 48).toUpperCase();
        String severity = text(body.officialSeverity(), 32).toUpperCase();
        String region = (body.regionCode() == null || body.regionCode().isBlank())
                ? "VN_COASTAL"
                : text(body.regionCode(), 64).toUpperCase();
        String title = text(body.title(), 300);
        String summary = (body.summary() == null || body.summary().isBlank())
                ? title
                : text(body.summary(), 2000);
        Instant effFrom = body.effectiveFrom();
        Instant expAt = body.expiresAt();
        if (!expAt.isAfter(effFrom)) {
            throw error(BAD_REQUEST, "INVALID_BULLETIN_WINDOW", "expiresAt",
                    "expiresAt must be strictly after effectiveFrom.");
        }
        List<UUID> affectedPorts = body.affectedPortIds() == null ? List.of() : body.affectedPortIds();

        // SC01-B: Unmapped region (empty affectedPortIds) MUST NOT broadcast to all voyages!
        boolean unmappedRegion = affectedPorts.isEmpty();
        String initialStatus = unmappedRegion ? "UNMAPPED_REGION_REQUIRES_OPS_MAPPING" : "ACTIVE";

        Integer nextVer = store.jdbc.queryForObject(
                "SELECT coalesce(max(bulletin_version), 0) + 1 FROM casms_core.weather_bulletin WHERE external_event_id = ?",
                Integer.class, extId);
        store.jdbc.update("""
                UPDATE casms_core.weather_bulletin
                SET status = 'SUPERSEDED'
                WHERE external_event_id = ? AND status IN ('ACTIVE', 'UNMAPPED_REGION_REQUIRES_OPS_MAPPING')
                """, extId);

        UUID id = UUID.randomUUID();
        Instant now = clock.now();
        store.jdbc.update("""
                INSERT INTO casms_core.weather_bulletin(
                    id, external_event_id, bulletin_version, issuer, source_url, source_reference,
                    ingestion_mode, hazard_type, official_severity, region_code, affected_port_ids,
                    title, summary, issued_at, effective_from, expires_at, received_at, status, created_by)
                VALUES (?, ?, ?, ?, ?, ?, 'MANUAL_INGESTION', ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, extId, nextVer, issuer, optional(body.sourceUrl(), 500), srcRef,
                hazard, severity, region, encode(affectedPorts), title, summary,
                body.issuedAt() == null ? null : Timestamp.from(body.issuedAt()),
                Timestamp.from(effFrom), Timestamp.from(expAt), Timestamp.from(now), initialStatus, actor.id());

        int impacted = 0;
        if (!unmappedRegion) {
            // SC01-B: Match exact port AND stop time intersection [stop.arrival_at, stop.departure_at) ∩ [effFrom, expAt)
            var candidateStops = store.jdbc.queryForList("""
                    SELECT cp.id AS stop_id, cp.cruise_id, cp.port_id, cp.arrival_at, cp.departure_at,
                           c.revision AS schedule_revision
                    FROM casms_core.cruise_port cp
                    JOIN casms_core.cruise c ON c.id = cp.cruise_id
                    WHERE c.status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                      AND cp.arrival_at < ? AND cp.departure_at > ?
                    ORDER BY cp.cruise_id, cp.seq
                    """, Timestamp.from(expAt), Timestamp.from(effFrom));

            String prio = mapOfficialSeverityToPriority(severity);
            Set<UUID> alertedCruises = new java.util.HashSet<>();
            for (var st : candidateStops) {
                UUID portId = uuid(st, "port_id");
                if (!affectedPorts.contains(portId)) continue;
                UUID cruiseId = uuid(st, "cruise_id");
                if (!alertedCruises.add(cruiseId)) continue;
                long schedRev = count(st, "schedule_revision");
                String dedupKey = "BULLETIN:" + extId + ":REV:" + schedRev;
                String reason = "[BẢN TIN CHÍNH THỨC - " + issuer + " v" + nextVer + "] " + title
                        + " (Nguồn: " + srcRef + "; ghi nhận thủ công).";
                Map<String, Object> vals = new LinkedHashMap<>();
                vals.put("externalEventId", extId);
                vals.put("issuer", issuer);
                vals.put("regionCode", region);
                vals.put("officialSeverity", severity);
                vals.put("title", title);
                vals.put("ingestionMode", "MANUAL_INGESTION");
                upsertAlertEpisode(
                        cruiseId, uuid(st, "stop_id"), null, null, id, dedupKey, schedRev,
                        "OFFICIAL_BULLETIN", issuer, hazard, prio, severity, "REGION_BULLETIN", "AVAILABLE",
                        effFrom, expAt, effFrom, body.issuedAt(), now, vals, Map.of(),
                        List.of(Map.of("bulletinVersion", nextVer, "effectiveFrom", effFrom.toString(), "expiresAt", expAt.toString())),
                        reason, actor.id());
                impacted++;
            }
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
        // BE-24: Populate real impactedCruiseAlertCount per bulletin in 1 batch query (zero N+1)
        Map<UUID, Integer> alertCounts = new HashMap<>();
        for (var cRow : store.jdbc.queryForList("""
                SELECT weather_bulletin_id, count(*)::int AS cnt
                FROM casms_core.weather_alert
                WHERE weather_bulletin_id IS NOT NULL
                GROUP BY weather_bulletin_id
                """)) {
            alertCounts.put(uuid(cRow, "weather_bulletin_id"), ((Number) cRow.get("cnt")).intValue());
        }
        return rows.stream().map(r -> toBulletinView(r, alertCounts.getOrDefault(uuid(r, "id"), 0))).toList();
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
                WHERE id = ? AND status IN ('ACTIVE', 'UNMAPPED_REGION_REQUIRES_OPS_MAPPING')
                """, Timestamp.from(now), reason, bulletinId);
        if (updated == 0) throw error(CONFLICT);

        var linked = store.jdbc.queryForList("""
                SELECT id, cruise_id, alert_revision, review_priority, material_hash, affected_starts_at, affected_ends_at
                FROM casms_core.weather_alert WHERE weather_bulletin_id = ?
                """, bulletinId);
        for (var a : linked) {
            UUID aid = uuid(a, "id");
            int nextRev = integer(a, "alert_revision") + 1;
            store.jdbc.update("""
                    UPDATE casms_core.weather_alert
                    SET alert_status = 'RETRACTED',
                        alert_revision = ?,
                        reason = left(reason || ' [Đã thu hồi: ' || ? || ']', 1000),
                        material_update_count = material_update_count + 1,
                        last_material_change_at = ?,
                        updated_at = ?
                    WHERE id = ?
                    """, nextRev, reason, Timestamp.from(now), Timestamp.from(now), aid);
            appendHistory(aid, uuid(a, "cruise_id"), nextRev, "RETRACTED", "RETRACTED",
                    string(a, "review_priority"), string(a, "material_hash"),
                    instant(a, "affected_starts_at"), instant(a, "affected_ends_at"),
                    actor.id(), reason, now);
        }

        return toBulletinView(store.one("""
                SELECT id, external_event_id, bulletin_version, issuer, source_url, source_reference,
                       ingestion_mode, hazard_type, official_severity, region_code,
                       affected_port_ids::text AS affected_port_ids, title, summary,
                       issued_at, effective_from, expires_at, received_at, status,
                       retracted_at, retraction_reason, created_by
                FROM casms_core.weather_bulletin WHERE id = ?
                """, bulletinId), linked.size());
    }

    // --- OPS Weather Alert Inbox, Acknowledge, Substantive Review & History ---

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
                       a.contributing_observations_json::text AS obs_text,
                       c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status
                FROM casms_core.weather_alert a
                JOIN casms_core.cruise c ON c.id = a.cruise_id
                """ + where + " ORDER BY a.last_material_change_at DESC, a.affected_starts_at ASC LIMIT ? OFFSET ?",
                pageParams.toArray());
        return new WeatherAlertPage(rows.stream().map(this::toAlertView).toList(), total, safePage, safeSize);
    }

    @Transactional(readOnly = true)
    List<WeatherAlertHistoryItem> listAlertHistory(CorePrincipal actor, UUID alertId) {
        store.authorize(actor, OPERATIONS_MANAGER);
        store.one("SELECT id FROM casms_core.weather_alert WHERE id = ?", alertId);
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.weather_alert_history
                WHERE alert_id = ?
                ORDER BY alert_revision DESC, recorded_at DESC
                """, alertId).stream().map(r -> new WeatherAlertHistoryItem(
                uuid(r, "id"), uuid(r, "alert_id"), uuid(r, "cruise_id"),
                integer(r, "alert_revision"), string(r, "event_type"),
                string(r, "alert_status"), string(r, "review_priority"),
                string(r, "material_hash"), instant(r, "affected_starts_at"),
                instant(r, "affected_ends_at"), uuid(r, "actor_id"),
                string(r, "note"), instant(r, "recorded_at"))).toList();
    }

    @Transactional
    WeatherAlertView acknowledgeAlert(CorePrincipal actor, UUID alertId, WeatherAlertAcknowledge body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        String note = body == null || body.note() == null ? null : optional(body.note(), 1000);
        UUID reviewId = body == null ? null : body.linkedReviewId();
        Integer expectedRev = body == null ? null : body.expectedAlertRevision();

        var existing = store.one("""
                SELECT id, cruise_id, alert_status, alert_revision, review_priority, material_hash,
                       affected_starts_at, affected_ends_at
                FROM casms_core.weather_alert WHERE id = ? FOR UPDATE
                """, alertId);
        int curRev = integer(existing, "alert_revision");
        if (expectedRev != null && expectedRev != curRev) {
            throw error(CONFLICT);
        }
        String curStatus = string(existing, "alert_status");
        if (List.of("SUPERSEDED", "RETRACTED", "EXPIRED").contains(curStatus)) {
            throw error(CONFLICT);
        }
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
        appendHistory(alertId, uuid(existing, "cruise_id"), curRev, "ACKNOWLEDGED", "ACKNOWLEDGED",
                string(existing, "review_priority"), string(existing, "material_hash"),
                instant(existing, "affected_starts_at"), instant(existing, "affected_ends_at"),
                actor.id(), note, now);
        return loadAlertView(alertId);
    }

    @Transactional
    WeatherAlertView reviewAlert(CorePrincipal actor, UUID alertId, WeatherAlertReviewRequest body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        String decision = text(body.decision(), 120);
        String rationale = text(body.rationale(), 1000);

        var existing = store.one("""
                SELECT id, cruise_id, alert_status, alert_revision, review_priority, material_hash,
                       affected_starts_at, affected_ends_at
                FROM casms_core.weather_alert WHERE id = ? FOR UPDATE
                """, alertId);
        int curRev = integer(existing, "alert_revision");
        if (body.expectedAlertRevision() != null && body.expectedAlertRevision() != curRev) {
            throw error(CONFLICT);
        }
        // BE-24: Reject reviewing alerts that are already RETRACTED, SUPERSEDED, or EXPIRED
        String curStatus = string(existing, "alert_status");
        if (List.of("RETRACTED", "SUPERSEDED", "EXPIRED").contains(curStatus)) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        String nextStatus = "OPEN".equals(curStatus) || "REVIEW_REQUIRED".equals(curStatus)
                ? "ACKNOWLEDGED" : curStatus;
        store.jdbc.update("""
                UPDATE casms_core.weather_alert
                SET alert_status = ?,
                    review_decision = ?,
                    review_rationale = ?,
                    reviewed_by = ?,
                    reviewed_at = ?,
                    reviewed_alert_revision = ?,
                    acknowledged_by = coalesce(acknowledged_by, ?),
                    acknowledged_at = coalesce(acknowledged_at, ?),
                    updated_at = ?
                WHERE id = ?
                """, nextStatus, decision, rationale, actor.id(), Timestamp.from(now), curRev,
                actor.id(), Timestamp.from(now), Timestamp.from(now), alertId);
        appendHistory(alertId, uuid(existing, "cruise_id"), curRev, "REVIEWED", nextStatus,
                string(existing, "review_priority"), string(existing, "material_hash"),
                instant(existing, "affected_starts_at"), instant(existing, "affected_ends_at"),
                actor.id(), decision + ": " + rationale, now);
        return loadAlertView(alertId);
    }

    // --- SC01-D OPS Rescheduling Decision Support (Read-Only, Lifecycle-Protected) ---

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

        Instant now = clock.now();
        String proposedForecastCov;
        if (proposedDep.isAfter(now.plus(WeatherProviderAdapter.FORECAST_HORIZON_DAYS, ChronoUnit.DAYS))) {
            proposedForecastCov = "OUTSIDE_HORIZON";
            advisories.add("Ngày khởi hành đề xuất vượt chân trời dự báo 7 ngày — không có dự báo KHÔNG phải bằng chứng thời tiết tốt hơn.");
        } else {
            proposedForecastCov = "WITHIN_FORECAST_HORIZON";
        }

        int maintConflicts = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.fleet_maintenance_block
                WHERE ship_id = ? AND scope_type = 'SHIP' AND status = 'SCHEDULED'
                  AND starts_at < ? AND ends_at > ?
                """, Integer.class, shipId, Timestamp.from(proposedRet), Timestamp.from(proposedDep));
        if (maintConflicts > 0) {
            conflicts.add("Tàu có " + maintConflicts + " lịch bảo trì trùng khung giờ đề xuất.");
        }

        int shipOverlap = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise
                WHERE ship_id = ? AND id <> ? AND status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                  AND departure_at < ? AND return_at > ?
                """, Integer.class, shipId, cruiseId, Timestamp.from(proposedRet), Timestamp.from(proposedDep));
        if (shipOverlap > 0) {
            conflicts.add("Tàu trùng lịch với " + shipOverlap + " chuyến đã cam kết khác.");
        }

        LocalDate propDepDate = proposedDep.atZone(VN_ZONE).toLocalDate();
        LocalDate propRetDate = proposedRet.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int expiredTeams = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_team
                WHERE cruise_id = ? AND (valid_from > ? OR valid_to < ?)
                """, Integer.class, cruiseId, Date.valueOf(propDepDate), Date.valueOf(propRetDate));
        if (expiredTeams > 0) {
            conflicts.add(expiredTeams + " đội thuê ngoài không bao phủ ngày đề xuất.");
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
            conflicts.add(expiredOffers + " dịch vụ thương mại có biểu giá hoặc hợp đồng không bao phủ ngày đề xuất.");
        }

        if (!"DRAFT".equals(status) || openForSale || activeBookings > 0) {
            advisories.add("Chuyến đã duyệt, đang mở bán, có đặt chỗ hoặc đang vận hành: hệ thống không tự động dời lịch, không đưa về bản nháp và không thay đổi đặt chỗ, quyền lợi hay chứng từ đã khóa.");
            advisories.add("Cần quyết định phê duyệt chính thức từ cấp quản lý trước khi thực hiện sửa đổi lịch trình sau phê duyệt.");
            return new WeatherReschedulePreviewResponse(
                    cruiseId, string(cruise, "code"), status, openForSale, count(cruise, "revision"),
                    curDep, curRet, proposedDep, proposedRet,
                    "POST_APPROVAL_RESCHEDULE_DECISION_REQUIRED", "RESCHEDULE_REVIEW_REQUIRED", false,
                    activeBookings, paidBookings, paxCount, entCount, staleReviews,
                    proposedForecastCov, List.copyOf(conflicts), List.copyOf(advisories));
        }

        advisories.add("Chuyến đang ở trạng thái bản nháp: vui lòng cập nhật lịch trình theo quy trình tiêu chuẩn và gửi phê duyệt lại.");
        if (staleReviews > 0) {
            advisories.add("Thay đổi lịch trình sẽ làm " + staleReviews + " bản rà soát thời tiết cũ chuyển sang trạng thái cần rà soát lại.");
        }
        return new WeatherReschedulePreviewResponse(
                cruiseId, string(cruise, "code"), status, openForSale, count(cruise, "revision"),
                curDep, curRet, proposedDep, proposedRet,
                "DRAFT_RESCHEDULE_PREVIEW_READY", "DRAFT_CANONICAL_ITINERARY_FLOW", false,
                activeBookings, paidBookings, paxCount, entCount, staleReviews,
                proposedForecastCov, List.copyOf(conflicts), List.copyOf(advisories));
    }

    // --- Internal Episode Coalescing & Material-Hash Helpers ---

    record ScreeningHit(String hazardType, String priority, String reason) {}

    private record CoalescedEpisode(
            String hazardType,
            String maxPriority,
            String providerSource,
            String availabilityStatus,
            Instant validFrom,
            Instant validUntil,
            Instant issuedAt,
            Map<String, Object> peakValues,
            List<Map<String, Object>> observations,
            String reason
    ) {}

    static List<Instant> buildStayHourlySlots(Instant start, Instant end) {
        Instant hStart = start.atZone(VN_ZONE).truncatedTo(ChronoUnit.HOURS).toInstant();
        if (!end.isAfter(start)) {
            return List.of(hStart);
        }
        // W02: Exact half-open interval [start, end) intersection using minusNanos(1) and no 168-slot truncation.
        Instant hEnd = end.minusNanos(1).atZone(VN_ZONE).truncatedTo(ChronoUnit.HOURS).toInstant();
        if (hEnd.isBefore(hStart)) hEnd = hStart;
        List<Instant> slots = new ArrayList<>();
        Instant cur = hStart;
        // Guard ceiling (240h = 10d) strictly exceeds max [now-6h, now+7d] (~175h) while preventing runaway loops.
        for (int i = 0; i < 240 && !cur.isAfter(hEnd); i++) {
            slots.add(cur);
            cur = cur.plus(1, ChronoUnit.HOURS);
        }
        return slots;
    }

    static boolean canResolveHazard(
            String hazardType,
            boolean waveVerifiedAll,
            boolean windVerifiedAll,
            boolean precipVerifiedAll,
            boolean codeVerifiedAll,
            boolean fullCoverageAll) {
        if (hazardType == null) return false;
        return switch (hazardType) {
            case "MODEL_HIGH_WAVE_INDICATED" -> waveVerifiedAll;
            case "MODEL_STRONG_WIND_INDICATED" -> windVerifiedAll;
            case "MODEL_HEAVY_PRECIPITATION_INDICATED" -> precipVerifiedAll;
            case "MODEL_THUNDERSTORM_INDICATED" -> codeVerifiedAll;
            case "FORECAST_DATA_GAP" -> fullCoverageAll;
            default -> fullCoverageAll;
        };
    }

    /**
     * R03: Temporal-aware resolution decision for an open MODEL_FORECAST alert.
     * - Returns "RESOLVED_CLEARED" ONLY when the alert's [affectedStartsAt, affectedEndsAt) is completely
     *   covered by [sweepWindowStart, sweepWindowEnd) AND required field verification passed.
     * - Returns "RESOLVED_WINDOW_ENDED" ONLY when the alert's affected window has already passed (<= now)
     *   and is no longer covered by the current verification window (distinguishing window end from clearance).
     * - Returns "KEEP_OPEN" in all other cases (including partial coverage or unverified future overlap).
     */
    static String evaluateAlertResolution(
            String hazardType,
            Instant affectedStartsAt,
            Instant affectedEndsAt,
            Instant sweepWindowStart,
            Instant sweepWindowEnd,
            Instant now,
            boolean waveVerifiedAll,
            boolean windVerifiedAll,
            boolean precipVerifiedAll,
            boolean codeVerifiedAll,
            boolean fullCoverageAll) {
        boolean fieldVerified = canResolveHazard(
                hazardType, waveVerifiedAll, windVerifiedAll, precipVerifiedAll, codeVerifiedAll, fullCoverageAll);
        boolean coveredBySweep = affectedStartsAt != null && affectedEndsAt != null
                && sweepWindowStart != null && sweepWindowEnd != null
                && !affectedStartsAt.isBefore(sweepWindowStart)
                && !affectedEndsAt.isAfter(sweepWindowEnd);
        if (coveredBySweep) {
            return fieldVerified ? "RESOLVED_CLEARED" : "KEEP_OPEN";
        }
        // Alert window is outside current sweep verification window:
        // Only close as RESOLVED_WINDOW_ENDED if the affected window has completely ended in the past (<= now)
        // AND no remaining portion of it is still unverified in the active/future window.
        if (affectedEndsAt != null && now != null && !affectedEndsAt.isAfter(now)
                && sweepWindowStart != null && !affectedEndsAt.isAfter(sweepWindowStart)) {
            return "RESOLVED_WINDOW_ENDED";
        }
        return "KEEP_OPEN";
    }

    List<ScreeningHit> screenSlot(WeatherProviderAdapter.ForecastResult res) {
        List<ScreeningHit> hits = new ArrayList<>();
        if ("OUTSIDE_HORIZON".equals(res.availabilityStatus())) {
            // W06: Never emit FORECAST_DATA_GAP for slots genuinely outside the 7-day horizon.
            return hits;
        }
        if (!"AVAILABLE".equals(res.availabilityStatus())) {
            if ("UNAVAILABLE".equals(res.availabilityStatus()) || "STALE".equals(res.availabilityStatus())) {
                String statusLabel = "UNAVAILABLE".equals(res.availabilityStatus()) ? "không khả dụng" : "đã cũ";
                hits.add(new ScreeningHit("FORECAST_DATA_GAP", "INFO",
                        "Dữ liệu dự báo thời tiết " + statusLabel + ": "
                                + (res.sourceWarning() == null ? "cần kiểm tra nguồn chính thức." : res.sourceWarning())));
            }
            return hits;
        }
        Map<String, Object> v = res.values();
        Double wave = numOrNull(v.get("wave_height"));
        Double gust = numOrNull(v.get("wind_gusts_10m"));
        Double precip = numOrNull(v.get("precipitation"));
        Double code = numOrNull(v.get("weather_code"));

        // Different hazardous conditions may coexist — evaluate independently even under PARTIAL coverage!
        if (code != null && THUNDERSTORM_WMO_CODES.contains(code.intValue())) {
            hits.add(new ScreeningHit("MODEL_THUNDERSTORM_INDICATED", "CRITICAL",
                    "Mô hình dự báo có dông/sét theo mã WMO chính thức (" + code.intValue()
                            + "). Cần bộ phận điều hành đối chiếu bản tin chính thức trước khi đánh giá an toàn."));
        }
        if (wave != null && wave >= waveCriticalMeters) {
            hits.add(new ScreeningHit("MODEL_HIGH_WAVE_INDICATED", "CRITICAL",
                    "Mô hình dự báo sóng lớn (" + wave + " m >= ngưỡng sàng lọc " + waveCriticalMeters + " m). Cần bộ phận điều hành xem xét."));
        } else if (wave != null && wave >= waveHighMeters) {
            hits.add(new ScreeningHit("MODEL_HIGH_WAVE_INDICATED", "HIGH",
                    "Mô hình dự báo sóng cao (" + wave + " m >= ngưỡng sàng lọc " + waveHighMeters + " m). Cần bộ phận điều hành xem xét."));
        }
        if (gust != null && gust >= windGustHighKmh) {
            hits.add(new ScreeningHit("MODEL_STRONG_WIND_INDICATED", "HIGH",
                    "Mô hình dự báo gió giật mạnh (" + gust + " km/h >= ngưỡng sàng lọc " + windGustHighKmh + " km/h). Cần bộ phận điều hành xem xét."));
        }
        if (precip != null && precip >= precipHighMm) {
            hits.add(new ScreeningHit("MODEL_HEAVY_PRECIPITATION_INDICATED", "HIGH",
                    "Mô hình dự báo mưa lớn (" + precip + " mm/h >= ngưỡng sàng lọc " + precipHighMm + " mm/h). Cần bộ phận điều hành xem xét."));
        }

        // W04: Partial coverage — missing one or more required screening fields MUST NOT look like clear weather!
        List<String> missingFields = res.missingScreeningFields();
        if (!missingFields.isEmpty()) {
            String extra = missingFields.contains("wave_height")
                    ? " Không thể loại trừ nguy cơ sóng lớn khi thiếu dữ liệu Marine."
                    : "";
            hits.add(new ScreeningHit("FORECAST_DATA_GAP", "INFO",
                    "Dữ liệu dự báo một phần — thiếu chỉ số sàng lọc: " + String.join(", ", missingFields) + "." + extra));
        }
        return hits;
    }

    private Map<String, CoalescedEpisode> coalesceHazardEpisodes(List<WeatherProviderAdapter.ForecastResult> slots) {
        Map<String, CoalescedEpisode> map = new LinkedHashMap<>();
        List<String> prioOrder = List.of("INFO", "LOW", "MEDIUM", "HIGH", "CRITICAL");
        for (var r : slots) {
            Instant slotStart = r.forecastValidAt();
            Instant slotEnd = slotStart.plus(1, ChronoUnit.HOURS);
            for (var hit : screenSlot(r)) {
                Map<String, Object> slotVals = new LinkedHashMap<>(r.values());
                if ("FORECAST_DATA_GAP".equals(hit.hazardType())) {
                    slotVals.put("coverage_state", r.coverageState());
                    slotVals.put("missing_fields", String.join(",", r.missingScreeningFields()));
                }
                Map<String, Object> obs = new LinkedHashMap<>();
                obs.put("validAt", slotStart.toString());
                obs.put("priority", hit.priority());
                obs.put("values", slotVals);

                CoalescedEpisode prev = map.get(hit.hazardType());
                if (prev == null) {
                    map.put(hit.hazardType(), new CoalescedEpisode(
                            hit.hazardType(), hit.priority(), r.providerSource(), r.availabilityStatus(),
                            slotStart, slotEnd, r.forecastIssuedAt(),
                            new LinkedHashMap<>(slotVals), new ArrayList<>(List.of(obs)), hit.reason()));
                } else {
                    String nextPrio = prioOrder.indexOf(hit.priority()) > prioOrder.indexOf(prev.maxPriority())
                            ? hit.priority() : prev.maxPriority();
                    String nextReason = prioOrder.indexOf(hit.priority()) > prioOrder.indexOf(prev.maxPriority())
                            ? hit.reason() : prev.reason();
                    Map<String, Object> mergedPeaks = mergePeakValues(prev.peakValues(), slotVals);
                    List<Map<String, Object>> nextObs = new ArrayList<>(prev.observations());
                    nextObs.add(obs);
                    map.put(hit.hazardType(), new CoalescedEpisode(
                            prev.hazardType(), nextPrio, prev.providerSource(), prev.availabilityStatus(),
                            prev.validFrom().isBefore(slotStart) ? prev.validFrom() : slotStart,
                            prev.validUntil().isAfter(slotEnd) ? prev.validUntil() : slotEnd,
                            prev.issuedAt() != null ? prev.issuedAt() : r.forecastIssuedAt(),
                            mergedPeaks, nextObs, nextReason));
                }
            }
        }
        return map;
    }

    private static Map<String, Object> mergePeakValues(Map<String, Object> a, Map<String, Object> b) {
        Map<String, Object> out = new LinkedHashMap<>(a);
        for (var e : b.entrySet()) {
            if ("missing_fields".equals(e.getKey()) && e.getValue() instanceof String bs) {
                java.util.TreeSet<String> merged = new java.util.TreeSet<>();
                if (out.get("missing_fields") instanceof String as && !as.isBlank()) {
                    for (String p : as.split(",")) if (!p.isBlank()) merged.add(p.trim());
                }
                for (String p : bs.split(",")) if (!p.isBlank()) merged.add(p.trim());
                out.put("missing_fields", String.join(",", merged));
                continue;
            }
            Double bv = numOrNull(e.getValue());
            Double av = numOrNull(out.get(e.getKey()));
            if (bv != null && (av == null || bv > av)) {
                out.put(e.getKey(), e.getValue());
            } else if (!out.containsKey(e.getKey())) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static Map<String, Object> buildPeakSummary(List<WeatherProviderAdapter.ForecastResult> slots) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var r : slots) {
            out = mergePeakValues(out, r.values());
        }
        out.put("sampledHours", slots.size());
        return out;
    }

    /**
     * SC01-C Deterministic Material Hash:
     * EXCLUDES fetchedAt, updatedAt, and transient weather_reference_id.
     * Uses material value buckets (wave 0.5m, wind gust 10 km/h, precip 5 mm/h) so insignificant
     * forecast jitter does NOT create new alert revisions or reset OPS acknowledgements.
     */
    static String computeMaterialHash(
            String sourceClassification, String hazardType, String priority, String officialSeverity,
            Instant affStart, Instant affEnd, Map<String, Object> values) {
        StringBuilder sb = new StringBuilder();
        sb.append(sourceClassification).append('|')
          .append(hazardType).append('|')
          .append(priority).append('|')
          .append(officialSeverity == null ? "" : officialSeverity).append('|')
          .append(affStart.truncatedTo(ChronoUnit.HOURS)).append('|')
          .append(affEnd.truncatedTo(ChronoUnit.HOURS)).append('|');
        Double wave = numOrNull(values.get("wave_height"));
        Double gust = numOrNull(values.get("wind_gusts_10m"));
        Double precip = numOrNull(values.get("precipitation"));
        Double code = numOrNull(values.get("weather_code"));
        if (wave != null) sb.append("w=").append(Math.floor(wave * 2.0) / 2.0).append(';');
        if (gust != null) sb.append("g=").append(Math.floor(gust / 10.0) * 10.0).append(';');
        if (precip != null) sb.append("p=").append(Math.floor(precip / 5.0) * 5.0).append(';');
        if (code != null) sb.append("c=").append(code.intValue()).append(';');
        if (values.containsKey("missing_fields")) sb.append("mf=").append(values.get("missing_fields")).append(';');
        if (values.containsKey("coverage_state")) sb.append("cs=").append(values.get("coverage_state")).append(';');
        if (values.containsKey("title")) sb.append("t=").append(values.get("title")).append(';');
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private int upsertAlertEpisode(
            UUID cruiseId, UUID stopId, UUID legId, UUID refId, UUID bulletinId,
            String dedupKey, long scheduleRev, String sourceClassification, String providerSource,
            String hazardType, String priority, String officialSeverity, String coverageScope,
            String availabilityStatus, Instant affStart, Instant affEnd,
            Instant validAt, Instant issuedAt, Instant fetchedAt,
            Map<String, Object> values, Map<String, String> units,
            List<Map<String, Object>> observations, String reason, UUID actorId) {
        String materialHash = computeMaterialHash(sourceClassification, hazardType, priority, officialSeverity, affStart, affEnd, values);
        var existingRows = store.jdbc.queryForList("""
                SELECT id, alert_revision, material_hash, review_priority, alert_status, cruise_schedule_revision
                FROM casms_core.weather_alert
                WHERE cruise_id = ? AND dedup_key = ?
                """, cruiseId, dedupKey);
        Instant now = clock.now();
        String emailStatus = (alertEmailEnabled && !alertEmailRecipients.isBlank()) ? "SKIPPED" : "NOT_CONFIGURED";

        if (existingRows.isEmpty()) {
            UUID aid = UUID.randomUUID();
            store.jdbc.update("""
                    INSERT INTO casms_core.weather_alert(
                        id, cruise_id, cruise_port_id, cruise_leg_id, weather_reference_id, weather_bulletin_id,
                        dedup_key, cruise_schedule_revision, alert_revision, material_hash, last_material_change_at,
                        source_classification, provider_source, hazard_type, review_priority, official_severity,
                        coverage_scope, availability_status, affected_starts_at, affected_ends_at,
                        forecast_valid_at, forecast_issued_at, fetched_at,
                        values_json, units_json, contributing_observations_json,
                        reason, alert_status, email_delivery_status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                        CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS jsonb), ?, 'OPEN', ?, ?, ?)
                    """, aid, cruiseId, stopId, legId, refId, bulletinId,
                    dedupKey, scheduleRev, materialHash, Timestamp.from(now),
                    sourceClassification, providerSource, hazardType, priority, officialSeverity,
                    coverageScope, availabilityStatus, Timestamp.from(affStart), Timestamp.from(affEnd),
                    validAt == null ? null : Timestamp.from(validAt),
                    issuedAt == null ? null : Timestamp.from(issuedAt),
                    Timestamp.from(fetchedAt), encode(values), encode(units), encode(observations),
                    reason, emailStatus, Timestamp.from(now), Timestamp.from(now));
            appendHistory(aid, cruiseId, 1, "CREATED", "OPEN", priority, materialHash, affStart, affEnd, actorId, reason, now);
            return 1;
        }

        var ex = existingRows.get(0);
        UUID alertId = uuid(ex, "id");
        String oldHash = string(ex, "material_hash");
        String oldStatus = string(ex, "alert_status");
        int oldRev = integer(ex, "alert_revision");

        // Exact same material hash & not previously resolved/retracted -> NO revision bump, NO ACK reset!
        if (materialHash.equals(oldHash) && !List.of("RESOLVED", "RETRACTED").contains(oldStatus)) {
            store.jdbc.update("""
                    UPDATE casms_core.weather_alert
                    SET weather_reference_id = coalesce(?, weather_reference_id),
                        fetched_at = ?,
                        values_json = CAST(? AS jsonb),
                        contributing_observations_json = CAST(? AS jsonb),
                        updated_at = ?
                    WHERE id = ?
                    """, refId, Timestamp.from(fetchedAt), encode(values), encode(observations), Timestamp.from(now), alertId);
            return 0;
        }

        // Material change or reappearance after RESOLVED -> alert_revision++, reopen ACKNOWLEDGED -> REVIEW_REQUIRED
        int nextRev = oldRev + 1;
        String nextStatus = "ACKNOWLEDGED".equals(oldStatus) ? "REVIEW_REQUIRED" : "OPEN";
        store.jdbc.update("""
                UPDATE casms_core.weather_alert
                SET weather_reference_id = coalesce(?, weather_reference_id),
                    weather_bulletin_id = coalesce(?, weather_bulletin_id),
                    cruise_schedule_revision = ?,
                    alert_revision = ?,
                    material_hash = ?,
                    last_material_change_at = ?,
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
                    contributing_observations_json = CAST(? AS jsonb),
                    reason = ?,
                    alert_status = ?,
                    resolved_at = NULL,
                    material_update_count = material_update_count + 1,
                    updated_at = ?
                WHERE id = ?
                """, refId, bulletinId, scheduleRev, nextRev, materialHash, Timestamp.from(now),
                priority, officialSeverity, availabilityStatus,
                Timestamp.from(affStart), Timestamp.from(affEnd),
                validAt == null ? null : Timestamp.from(validAt),
                issuedAt == null ? null : Timestamp.from(issuedAt),
                Timestamp.from(fetchedAt), encode(values), encode(units), encode(observations),
                reason, nextStatus, Timestamp.from(now), alertId);
        appendHistory(alertId, cruiseId, nextRev, "MATERIAL_UPDATE", nextStatus, priority, materialHash,
                affStart, affEnd, actorId, reason, now);
        return 2;
    }

    private void appendHistory(
            UUID alertId, UUID cruiseId, int alertRev, String eventType, String status,
            String priority, String materialHash, Instant affStart, Instant affEnd,
            UUID actorId, String note, Instant recordedAt) {
        store.jdbc.update("""
                INSERT INTO casms_core.weather_alert_history(
                    alert_id, cruise_id, alert_revision, event_type, alert_status, review_priority,
                    material_hash, affected_starts_at, affected_ends_at, actor_id, note, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, alertId, cruiseId, alertRev, eventType, status, priority, materialHash,
                Timestamp.from(affStart), Timestamp.from(affEnd), actorId,
                note == null ? null : (note.length() > 1000 ? note.substring(0, 1000) : note),
                Timestamp.from(recordedAt));
    }

    private WeatherAlertView loadAlertView(UUID alertId) {
        return toAlertView(store.one("""
                SELECT a.*, a.values_json::text AS values_text, a.units_json::text AS units_text,
                       a.contributing_observations_json::text AS obs_text,
                       c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status
                FROM casms_core.weather_alert a
                JOIN casms_core.cruise c ON c.id = a.cruise_id
                WHERE a.id = ?
                """, alertId));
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
        List<Map<String, Object>> obs = r.get("obs_text") == null
                ? List.of() : decode(string(r, "obs_text"), new TypeReference<List<Map<String, Object>>>() {});
        return new WeatherAlertView(
                uuid(r, "id"), cid, string(r, "cruise_code"), string(r, "cruise_title"), string(r, "cruise_status"),
                uuid(r, "cruise_port_id"), uuid(r, "cruise_leg_id"),
                uuid(r, "weather_reference_id"), uuid(r, "weather_bulletin_id"),
                string(r, "dedup_key"), count(r, "cruise_schedule_revision"),
                integer(r, "alert_revision"), string(r, "material_hash"), instant(r, "last_material_change_at"),
                string(r, "source_classification"), string(r, "provider_source"),
                string(r, "hazard_type"), string(r, "review_priority"), string(r, "official_severity"),
                string(r, "coverage_scope"), string(r, "availability_status"),
                instant(r, "affected_starts_at"), instant(r, "affected_ends_at"),
                instant(r, "forecast_valid_at"), instant(r, "forecast_issued_at"), instant(r, "fetched_at"),
                vals, units, obs, string(r, "reason"), string(r, "alert_status"),
                integer(r, "material_update_count"), uuid(r, "acknowledged_by"), instant(r, "acknowledged_at"),
                string(r, "acknowledgement_note"), uuid(r, "linked_review_id"),
                string(r, "review_decision"), string(r, "review_rationale"),
                uuid(r, "reviewed_by"), instant(r, "reviewed_at"),
                r.get("reviewed_alert_revision") == null ? null : integer(r, "reviewed_alert_revision"),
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
