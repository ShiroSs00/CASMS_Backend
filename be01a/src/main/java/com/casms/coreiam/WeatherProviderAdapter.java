package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * ITX-09 + SC-BE08 + WEATHER-BE-FINAL-01 Weather Reference Provider Adapter.
 *
 * Reference providers:
 * - Open-Meteo Marine API (wave_height, wave_direction, wave_period; past_days=1, forecast_days=8)
 * - Open-Meteo Forecast API (precipitation, rain, showers, weather_code, wind_speed_10m, wind_gusts_10m, visibility; past_days=1, forecast_days=8)
 *
 * Invariants:
 * - Business monitoring horizon remains strictly [now - 6h, now + 7d] in Asia/Ho_Chi_Minh.
 * - Provider requests use past_days=1 & forecast_days=8 so rolling 7-day + 6-hour lookback across midnight never misses calendar-day boundaries.
 * - Selects the exact hourly timestamp matching forecastValidAt in Asia/Ho_Chi_Minh (NEVER index 0).
 * - Never substitutes 0.0 for missing/null values, validates array lengths, and never caches invalid/all-null HTTP 200 payloads for 600s.
 * - forecastIssuedAt reflects actual provider-reported model run/issue time, or null when unreported (NEVER fetchedAt).
 * - Never classifies SAFE/UNSAFE, never auto-cancels cruises, and never conflates model codes with official warnings.
 */
@Component
class WeatherProviderAdapter {
    static final String PROVIDER_NAME = "OPEN_METEO_MARINE_FORECAST";
    static final long FORECAST_HORIZON_DAYS = 7L;
    static final long LOOKBACK_HOURS = 6L;
    static final int PROVIDER_PAST_DAYS = 1;
    static final int PROVIDER_FORECAST_DAYS = 8;
    static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    static final List<String> MARINE_FIELDS = List.of("wave_height", "wave_direction", "wave_period");
    static final List<String> FORECAST_FIELDS = List.of(
            "precipitation", "rain", "showers", "weather_code", "wind_speed_10m", "wind_gusts_10m", "visibility");
    static final List<String> REQUIRED_SCREENING_FIELDS = List.of(
            "wave_height", "wind_gusts_10m", "precipitation", "weather_code");

    record ForecastResult(
            String providerSource,
            String availabilityStatus, // AVAILABLE, STALE, UNAVAILABLE, OUTSIDE_HORIZON
            Instant forecastValidAt,
            Instant forecastIssuedAt,
            Instant fetchedAt,
            Map<String, Object> values,
            Map<String, String> units,
            String sourceWarning
    ) {
        boolean hasField(String field) {
            return "AVAILABLE".equals(availabilityStatus) && values != null && values.get(field) instanceof Number;
        }

        List<String> missingScreeningFields() {
            if (!"AVAILABLE".equals(availabilityStatus)) {
                return REQUIRED_SCREENING_FIELDS;
            }
            List<String> missing = new ArrayList<>();
            for (String f : REQUIRED_SCREENING_FIELDS) {
                if (!hasField(f)) {
                    missing.add(f);
                }
            }
            return List.copyOf(missing);
        }

        boolean hasFullScreeningCoverage() {
            return "AVAILABLE".equals(availabilityStatus) && missingScreeningFields().isEmpty();
        }

        String coverageState() {
            if (!"AVAILABLE".equals(availabilityStatus)) {
                return availabilityStatus;
            }
            return missingScreeningFields().isEmpty() ? "FULL" : "PARTIAL";
        }
    }

    interface WeatherFetcher {
        ForecastResult fetch(BigDecimal latitude, BigDecimal longitude, Instant validAt, Instant now);
    }

    record HttpTransportResponse(int statusCode, String body, String retryAfterHeader) {}

    interface HttpTransport {
        HttpTransportResponse get(String url, Duration timeout) throws Exception;
    }

    private record CachedSourcePayload(String body, String warning, Instant expiresAt) {}
    private static final long SUCCESS_CACHE_TTL_SECONDS = 600L;
    private static final long FAILURE_BACKOFF_SECONDS = 30L;
    private static final long MAX_RETRY_AFTER_SECONDS = 120L;

    private final boolean liveEnabled;
    private final int timeoutMs;
    private final ObjectMapper json;
    private final HttpClient http;
    private final java.util.concurrent.ConcurrentHashMap<String, CachedSourcePayload> marineCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, CachedSourcePayload> forecastCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private volatile WeatherFetcher overrideFetcher;
    private volatile HttpTransport overrideTransport;

    WeatherProviderAdapter(
            @Value("${casms.weather.open-meteo.enabled:false}") boolean liveEnabled,
            @Value("${casms.weather.open-meteo.timeout-ms:3000}") int timeoutMs,
            ObjectMapper json) {
        this.liveEnabled = liveEnabled;
        this.timeoutMs = timeoutMs;
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(500, timeoutMs)))
                .build();
    }

    /** Test-only hook for deterministic timeout/stale/outside-horizon/available fixtures. */
    void setOverrideFetcher(WeatherFetcher fetcher) {
        this.overrideFetcher = fetcher;
    }

    void resetOverrideFetcher() {
        this.overrideFetcher = null;
    }

    /** Test-only hook for deterministic HTTP-level mocking (URL, status, Retry-After, timeout, caching). */
    void setOverrideTransport(HttpTransport transport) {
        this.overrideTransport = transport;
    }

    void resetOverrideTransport() {
        this.overrideTransport = null;
    }

    void clearCaches() {
        marineCache.clear();
        forecastCache.clear();
    }

    ForecastResult fetchForecast(BigDecimal latitude, BigDecimal longitude, Instant validAt, Instant now) {
        if (overrideFetcher != null) {
            return overrideFetcher.fetch(latitude, longitude, validAt, now);
        }
        if (latitude == null || longitude == null) {
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, null, now,
                    Map.of(), Map.of(), "Thiếu tọa độ được xác nhận của điểm dừng.");
        }
        if (validAt.isAfter(now.plus(FORECAST_HORIZON_DAYS, ChronoUnit.DAYS))) {
            return new ForecastResult(PROVIDER_NAME, "OUTSIDE_HORIZON", validAt, null, now,
                    Map.of(), Map.of(),
                    "Thời điểm dự kiến vượt quá chân trời dự báo 7 ngày của Open-Meteo.");
        }
        // W03: Evaluate lookback against the hourly slot window [slotStart, slotStart + 1h) so truncating
        // an in-window timestamp down to top-of-hour never falsely marks an active boundary hour STALE.
        Instant lookbackStart = now.minus(LOOKBACK_HOURS, ChronoUnit.HOURS);
        Instant slotEnd = truncateToVnHour(validAt).plus(1, ChronoUnit.HOURS);
        if (!slotEnd.isAfter(lookbackStart)) {
            return new ForecastResult(PROVIDER_NAME, "STALE", validAt, null, now,
                    Map.of(), Map.of(), "Mốc thời gian tham chiếu đã qua hoặc quá cũ.");
        }
        if (!liveEnabled) {
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, null, now,
                    Map.of(), Map.of(), "Kết nối live Open-Meteo đang tắt (fail-closed mặc định).");
        }
        // W01 + W07: Cache Marine and Forecast independently per (lat, lon, VN calendar date, range, timezone).
        // Provider requests use past_days=1 & forecast_days=8 so rolling [now-6h, now+7d] across midnight/7-day boundary
        // is fully covered without expanding the 7-day business horizon.
        String coordKey = latitude.stripTrailingZeros().toPlainString() + "," + longitude.stripTrailingZeros().toPlainString();
        String cacheKey = coordKey + "|" + now.atZone(VN_ZONE).toLocalDate()
                + "|p" + PROVIDER_PAST_DAYS + "_f" + PROVIDER_FORECAST_DAYS + "|" + VN_ZONE.getId();
        String marineUrl = "https://marine-api.open-meteo.com/v1/marine?latitude=" + latitude
                + "&longitude=" + longitude
                + "&hourly=wave_height,wave_direction,wave_period&timezone=Asia%2FHo_Chi_Minh"
                + "&past_days=" + PROVIDER_PAST_DAYS + "&forecast_days=" + PROVIDER_FORECAST_DAYS;
        String forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + latitude
                + "&longitude=" + longitude
                + "&hourly=precipitation,rain,showers,weather_code,wind_speed_10m,wind_gusts_10m,visibility"
                + "&timezone=Asia%2FHo_Chi_Minh"
                + "&past_days=" + PROVIDER_PAST_DAYS + "&forecast_days=" + PROVIDER_FORECAST_DAYS;

        CachedSourcePayload marine = fetchOrUseCache(marineCache, cacheKey, marineUrl, "Open-Meteo Marine", MARINE_FIELDS, now);
        CachedSourcePayload forecast = fetchOrUseCache(forecastCache, cacheKey, forecastUrl, "Open-Meteo Forecast", FORECAST_FIELDS, now);
        List<String> fetchWarnings = new ArrayList<>();
        if (marine.warning() != null) fetchWarnings.add(marine.warning());
        if (forecast.warning() != null) fetchWarnings.add(forecast.warning());
        return parseOpenMeteoPayloads(marine.body(), forecast.body(), validAt, now, fetchWarnings);
    }

    private CachedSourcePayload fetchOrUseCache(
            java.util.concurrent.ConcurrentHashMap<String, CachedSourcePayload> cache,
            String cacheKey, String url, String sourceLabel, List<String> expectedFields, Instant now) {
        CachedSourcePayload existing = cache.get(cacheKey);
        if (existing != null && existing.expiresAt().isAfter(now)) {
            return existing;
        }
        return cache.compute(cacheKey, (k, cur) -> {
            if (cur != null && cur.expiresAt().isAfter(now)) {
                return cur;
            }
            try {
                Duration reqTimeout = Duration.ofMillis(Math.max(500, timeoutMs));
                HttpTransportResponse resp = performGet(url, reqTimeout);
                if (resp.statusCode() == 200 && resp.body() != null && !resp.body().isBlank()) {
                    String validationError = validateHttp200Payload(resp.body(), expectedFields, sourceLabel);
                    if (validationError == null) {
                        return new CachedSourcePayload(resp.body(), null, now.plusSeconds(SUCCESS_CACHE_TTL_SECONDS));
                    }
                    // W07: Never cache malformed/error/all-null HTTP 200 payloads for 600s!
                    return new CachedSourcePayload(null, validationError, now.plusSeconds(FAILURE_BACKOFF_SECONDS));
                }
                long backoff = FAILURE_BACKOFF_SECONDS;
                if (resp.retryAfterHeader() != null && !resp.retryAfterHeader().isBlank()) {
                    try {
                        long ra = Long.parseLong(resp.retryAfterHeader().trim());
                        backoff = Math.max(5L, Math.min(MAX_RETRY_AFTER_SECONDS, ra));
                    } catch (NumberFormatException ignored) {}
                }
                return new CachedSourcePayload(null, sourceLabel + " HTTP " + resp.statusCode(), now.plusSeconds(backoff));
            } catch (Exception ex) {
                return new CachedSourcePayload(null, sourceLabel + " lỗi: " + ex.getClass().getSimpleName(),
                        now.plusSeconds(FAILURE_BACKOFF_SECONDS));
            }
        });
    }

    private HttpTransportResponse performGet(String url, Duration timeout) throws Exception {
        HttpTransport transport = overrideTransport;
        if (transport != null) {
            return transport.get(url, timeout);
        }
        HttpResponse<String> resp = http.send(
                HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        return new HttpTransportResponse(
                resp.statusCode(),
                resp.body(),
                resp.headers().firstValue("Retry-After").orElse(null));
    }

    /**
     * Validates an HTTP 200 response body before admitting it into the 600s success cache.
     * Returns null when structurally valid with at least one numeric value, or an error description otherwise.
     */
    private String validateHttp200Payload(String body, List<String> expectedFields, String sourceLabel) {
        try {
            JsonNode root = json.readTree(body);
            if (!root.isObject()) {
                return sourceLabel + " payload không phải JSON object.";
            }
            if (root.path("error").asBoolean(false)) {
                String reason = root.path("reason").asText("provider error");
                return sourceLabel + " báo lỗi: " + reason;
            }
            JsonNode timeArr = root.path("hourly").path("time");
            if (!timeArr.isArray() || timeArr.isEmpty()) {
                return sourceLabel + " thiếu mảng hourly.time.";
            }
            int timeSize = timeArr.size();
            boolean hasAnyNumeric = false;
            JsonNode hourly = root.path("hourly");
            for (String field : expectedFields) {
                JsonNode arr = hourly.path(field);
                if (!arr.isArray() || arr.size() != timeSize) continue;
                for (int i = 0; i < arr.size(); i++) {
                    if (isValidNumericFieldValue(field, arr.get(i))) {
                        hasAnyNumeric = true;
                        break;
                    }
                }
                if (hasAnyNumeric) break;
            }
            if (!hasAnyNumeric) {
                return sourceLabel + " trả toàn bộ giá trị null/rỗng cho các trường dự báo.";
            }
            return null;
        } catch (Exception ex) {
            return sourceLabel + " JSON không hợp lệ: " + ex.getClass().getSimpleName();
        }
    }

    /**
     * Pure deterministic parser for Open-Meteo Marine + Forecast JSON payloads.
     * Selects the exact hourly slot matching validAt (truncated to hour in Asia/Ho_Chi_Minh).
     */
    ForecastResult parseOpenMeteoPayloads(
            String marineBody, String forecastBody, Instant validAt, Instant now, List<String> upstreamWarnings) {
        Map<String, Object> vals = new LinkedHashMap<>();
        Map<String, String> units = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        if (upstreamWarnings != null) warnings.addAll(upstreamWarnings);

        Instant targetHour = truncateToVnHour(validAt);
        Instant reportedIssuedAt = null;
        int marineExtracted = 0;
        int forecastExtracted = 0;

        if (marineBody != null && !marineBody.isBlank()) {
            try {
                JsonNode root = json.readTree(marineBody);
                if (root.path("error").asBoolean(false)) {
                    warnings.add("Marine báo lỗi: " + root.path("reason").asText("provider error"));
                } else {
                    Instant iss = parseOptionalIssuedAt(root);
                    if (iss != null) reportedIssuedAt = iss;
                    int timeSize = root.path("hourly").path("time").isArray() ? root.path("hourly").path("time").size() : 0;
                    int idx = findHourlyIndex(root, targetHour, warnings, "Marine");
                    if (idx < 0) {
                        warnings.add("Marine response thiếu mốc giờ khớp chính xác " + targetHour.atZone(VN_ZONE) + ".");
                    } else {
                        marineExtracted = extractFields(root, idx, timeSize, MARINE_FIELDS, vals, units, warnings, "Marine");
                    }
                }
            } catch (Exception ex) {
                warnings.add("Marine JSON không hợp lệ: " + ex.getClass().getSimpleName());
            }
        }

        if (forecastBody != null && !forecastBody.isBlank()) {
            try {
                JsonNode root = json.readTree(forecastBody);
                if (root.path("error").asBoolean(false)) {
                    warnings.add("Forecast báo lỗi: " + root.path("reason").asText("provider error"));
                } else {
                    Instant iss = parseOptionalIssuedAt(root);
                    if (iss != null && reportedIssuedAt == null) reportedIssuedAt = iss;
                    int timeSize = root.path("hourly").path("time").isArray() ? root.path("hourly").path("time").size() : 0;
                    int idx = findHourlyIndex(root, targetHour, warnings, "Forecast");
                    if (idx < 0) {
                        warnings.add("Forecast response thiếu mốc giờ khớp chính xác " + targetHour.atZone(VN_ZONE) + ".");
                    } else {
                        forecastExtracted = extractFields(root, idx, timeSize, FORECAST_FIELDS, vals, units, warnings, "Forecast");
                        if (vals.containsKey("precipitation") || vals.containsKey("rain") || vals.containsKey("showers")) {
                            vals.put("precipitation_semantics", "PRECEDING_HOUR_SUM");
                        }
                    }
                }
            } catch (Exception ex) {
                warnings.add("Forecast JSON không hợp lệ: " + ex.getClass().getSimpleName());
            }
        }

        if (marineExtracted == 0 && forecastExtracted == 0) {
            String warn = warnings.isEmpty()
                    ? "Không có dữ liệu dự báo hợp lệ cho mốc thời gian yêu cầu."
                    : String.join(" | ", warnings);
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, reportedIssuedAt, now,
                    Map.of(), Map.of(), warn);
        }

        if (marineExtracted == 0 || forecastExtracted == 0) {
            warnings.add("Dữ liệu một phần (partial coverage): "
                    + (marineExtracted > 0 ? "có Marine" : "thiếu Marine") + ", "
                    + (forecastExtracted > 0 ? "có Forecast" : "thiếu Forecast") + ".");
        }
        if (reportedIssuedAt == null) {
            warnings.add("Nguồn không trả thời điểm phát hành mô hình (forecastIssuedAt=null; fetchedAt ghi nhận riêng).");
        }
        String combinedWarn = warnings.isEmpty() ? null : String.join(" | ", warnings);
        return new ForecastResult(PROVIDER_NAME, "AVAILABLE", validAt, reportedIssuedAt, now,
                Map.copyOf(vals), Map.copyOf(units), combinedWarn);
    }

    static Instant truncateToVnHour(Instant instant) {
        ZonedDateTime zdt = instant.atZone(VN_ZONE).truncatedTo(ChronoUnit.HOURS);
        return zdt.toInstant();
    }

    private static Instant parseOptionalIssuedAt(JsonNode root) {
        for (String key : List.of("issued_at", "model_run_time", "generation_issued_at")) {
            JsonNode n = root.path(key);
            if (n.isTextual() && !n.asText().isBlank()) {
                Instant parsed = parseProviderTimestamp(n.asText(), VN_ZONE);
                if (parsed != null) return parsed;
            }
        }
        return null;
    }

    private static int findHourlyIndex(JsonNode root, Instant targetHour, List<String> warnings, String label) {
        JsonNode timeArr = root.path("hourly").path("time");
        if (!timeArr.isArray() || timeArr.isEmpty()) return -1;
        ZoneId tz = VN_ZONE;
        JsonNode tzNode = root.path("timezone");
        if (tzNode.isTextual() && !tzNode.asText().isBlank()) {
            try {
                tz = ZoneId.of(tzNode.asText().trim());
            } catch (Exception ex) {
                warnings.add(label + " timezone không hợp lệ: " + tzNode.asText() + ".");
                return -1;
            }
        }
        int matchedIdx = -1;
        int matchCount = 0;
        int invalidCount = 0;
        for (int i = 0; i < timeArr.size(); i++) {
            JsonNode item = timeArr.get(i);
            if (!item.isTextual()) {
                invalidCount++;
                continue;
            }
            Instant parsed = parseProviderTimestamp(item.asText(), tz);
            if (parsed == null) {
                invalidCount++;
                continue;
            }
            // R02: Exact instant equality — NEVER truncate an abnormal provider timestamp (e.g. 14:30 != 14:00)!
            if (parsed.equals(targetHour)) {
                matchedIdx = i;
                matchCount++;
            }
        }
        if (invalidCount > 0) {
            warnings.add(label + " chứa " + invalidCount + " timestamp không hợp lệ trong hourly.time.");
        }
        if (matchCount > 1) {
            warnings.add(label + " trùng lặp timestamp " + targetHour.atZone(VN_ZONE) + " (" + matchCount + " lần).");
            return -1;
        }
        return matchedIdx;
    }

    private static Instant parseProviderTimestamp(String raw, ZoneId fallbackZone) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        try {
            return Instant.parse(s);
        } catch (Exception ignored) {}
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (Exception ignored) {}
        try {
            return LocalDateTime.parse(s).atZone(fallbackZone).toInstant();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isValidNumericFieldValue(String field, JsonNode v) {
        if (v == null || v.isNull() || !v.isNumber()) return false;
        double d = v.asDouble();
        if (!Double.isFinite(d)) return false;
        return switch (field) {
            case "wave_height", "wind_gusts_10m", "precipitation", "rain", "showers", "wind_speed_10m", "visibility", "wave_period" -> d >= 0.0;
            case "weather_code" -> d >= 0.0 && d <= 99.0 && d == Math.rint(d);
            default -> true;
        };
    }

    private static int extractFields(
            JsonNode root, int idx, int timeSize, List<String> fields,
            Map<String, Object> vals, Map<String, String> units,
            List<String> warnings, String label) {
        JsonNode hourly = root.path("hourly");
        JsonNode hourlyUnits = root.path("hourly_units");
        int extracted = 0;
        List<String> missing = new ArrayList<>();
        List<String> lengthMismatch = new ArrayList<>();
        for (String f : fields) {
            JsonNode arr = hourly.path(f);
            if (!arr.isArray()) {
                missing.add(f);
                continue;
            }
            // R01: Reject the entire field array if its length != hourly.time.size() — even if idx < arr.size()!
            if (timeSize > 0 && arr.size() != timeSize) {
                lengthMismatch.add(f + "(" + arr.size() + "!=" + timeSize + ")");
                missing.add(f);
                continue;
            }
            if (idx >= arr.size()) {
                missing.add(f);
                continue;
            }
            JsonNode v = arr.get(idx);
            if (!isValidNumericFieldValue(f, v)) {
                missing.add(f);
                continue;
            }
            if (f.equals("weather_code")) {
                vals.put(f, v.asInt());
            } else {
                vals.put(f, v.asDouble());
            }
            if (hourlyUnits.isObject() && hourlyUnits.path(f).isTextual()) {
                units.put(f, hourlyUnits.path(f).asText());
            }
            extracted++;
        }
        if (!lengthMismatch.isEmpty()) {
            warnings.add(label + " lệch độ dài mảng hourly (bỏ qua giá trị): " + String.join(", ", lengthMismatch) + ".");
        }
        if (!missing.isEmpty() && extracted > 0) {
            warnings.add(label + " thiếu trường tại mốc giờ: " + String.join(", ", missing) + ".");
        }
        return extracted;
    }
}
