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
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * ITX-09 + SC-BE08 Weather Reference Provider Adapter.
 *
 * Reference providers:
 * - Open-Meteo Marine API (wave_height, wave_direction, wave_period; 7-day horizon)
 * - Open-Meteo Forecast API (precipitation, rain, showers, weather_code, wind_speed_10m, wind_gusts_10m, visibility)
 *
 * Invariants:
 * - Selects the exact hourly timestamp matching forecastValidAt in Asia/Ho_Chi_Minh (NEVER index 0).
 * - Never substitutes 0.0 for missing/null values and never marks empty/missing arrays AVAILABLE.
 * - forecastIssuedAt reflects actual provider-reported model run/issue time, or null when unreported (NEVER fetchedAt).
 * - Never classifies SAFE/UNSAFE, never auto-cancels cruises, and never conflates model codes with official warnings.
 */
@Component
class WeatherProviderAdapter {
    static final String PROVIDER_NAME = "OPEN_METEO_MARINE_FORECAST";
    static final long FORECAST_HORIZON_DAYS = 7L;
    static final int OPEN_METEO_FORECAST_DAYS = 8;
    static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VN_TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private static final List<String> MARINE_FIELDS = List.of("wave_height", "wave_direction", "wave_period");
    private static final List<String> FORECAST_FIELDS = List.of(
            "precipitation", "rain", "showers", "weather_code", "wind_speed_10m", "wind_gusts_10m", "visibility");

    record ForecastResult(
            String providerSource,
            String availabilityStatus, // AVAILABLE, STALE, UNAVAILABLE, OUTSIDE_HORIZON
            Instant forecastValidAt,
            Instant forecastIssuedAt,
            Instant fetchedAt,
            Map<String, Object> values,
            Map<String, String> units,
            String sourceWarning
    ) {}

    interface WeatherFetcher {
        ForecastResult fetch(BigDecimal latitude, BigDecimal longitude, Instant validAt, Instant now);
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
        if (validAt.isBefore(now.minus(6, ChronoUnit.HOURS))) {
            return new ForecastResult(PROVIDER_NAME, "STALE", validAt, null, now,
                    Map.of(), Map.of(), "Mốc thời gian tham chiếu đã qua hoặc quá cũ.");
        }
        if (!liveEnabled) {
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, null, now,
                    Map.of(), Map.of(), "Kết nối live Open-Meteo đang tắt (fail-closed mặc định).");
        }
        // BE-26: Cache Marine and Forecast independently per (lat, lon).
        // Only valid HTTP 200 payloads are cached for 600s; errors/429 use short bounded backoff (respecting Retry-After).
        String locKey = latitude.stripTrailingZeros().toPlainString() + "," + longitude.stripTrailingZeros().toPlainString();
        String marineUrl = "https://marine-api.open-meteo.com/v1/marine?latitude=" + latitude
                + "&longitude=" + longitude
                + "&hourly=wave_height,wave_direction,wave_period&timezone=Asia%2FHo_Chi_Minh&forecast_days=" + OPEN_METEO_FORECAST_DAYS;
        String forecastUrl = "https://api.open-meteo.com/v1/forecast?latitude=" + latitude
                + "&longitude=" + longitude
                + "&hourly=precipitation,rain,showers,weather_code,wind_speed_10m,wind_gusts_10m,visibility"
                + "&timezone=Asia%2FHo_Chi_Minh&forecast_days=" + OPEN_METEO_FORECAST_DAYS;

        CachedSourcePayload marine = fetchOrUseCache(marineCache, locKey, marineUrl, "Open-Meteo Marine", now);
        CachedSourcePayload forecast = fetchOrUseCache(forecastCache, locKey, forecastUrl, "Open-Meteo Forecast", now);
        List<String> fetchWarnings = new ArrayList<>();
        if (marine.warning() != null) fetchWarnings.add(marine.warning());
        if (forecast.warning() != null) fetchWarnings.add(forecast.warning());
        return parseOpenMeteoPayloads(marine.body(), forecast.body(), validAt, now, fetchWarnings);
    }

    private CachedSourcePayload fetchOrUseCache(
            java.util.concurrent.ConcurrentHashMap<String, CachedSourcePayload> cache,
            String locKey, String url, String sourceLabel, Instant now) {
        CachedSourcePayload existing = cache.get(locKey);
        if (existing != null && existing.expiresAt().isAfter(now)) {
            return existing;
        }
        return cache.compute(locKey, (k, cur) -> {
            if (cur != null && cur.expiresAt().isAfter(now)) {
                return cur;
            }
            try {
                HttpResponse<String> resp = http.send(
                        HttpRequest.newBuilder(URI.create(url))
                                .timeout(Duration.ofMillis(Math.max(500, timeoutMs))).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body() != null && !resp.body().isBlank()) {
                    return new CachedSourcePayload(resp.body(), null, now.plusSeconds(SUCCESS_CACHE_TTL_SECONDS));
                }
                long backoff = FAILURE_BACKOFF_SECONDS;
                var retryAfter = resp.headers().firstValue("Retry-After");
                if (retryAfter.isPresent()) {
                    try {
                        long ra = Long.parseLong(retryAfter.get().trim());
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
        String formattedHour = VN_TIME_FMT.format(targetHour.atZone(VN_ZONE)) + " (Giờ VN)";
        Instant reportedIssuedAt = null;
        int marineExtracted = 0;
        int forecastExtracted = 0;

        if (marineBody != null && !marineBody.isBlank()) {
            try {
                JsonNode root = json.readTree(marineBody);
                Instant iss = parseOptionalIssuedAt(root);
                if (iss != null) reportedIssuedAt = iss;
                int idx = findHourlyIndex(root, targetHour);
                if (idx < 0) {
                    warnings.add("Dữ liệu hải văn không có mốc giờ khớp " + formattedHour + ".");
                } else {
                    marineExtracted = extractFields(root, idx, MARINE_FIELDS, vals, units, warnings, "Marine");
                }
            } catch (Exception ex) {
                warnings.add("Dữ liệu hải văn không hợp lệ: " + ex.getClass().getSimpleName());
            }
        }

        if (forecastBody != null && !forecastBody.isBlank()) {
            try {
                JsonNode root = json.readTree(forecastBody);
                Instant iss = parseOptionalIssuedAt(root);
                if (iss != null && reportedIssuedAt == null) reportedIssuedAt = iss;
                int idx = findHourlyIndex(root, targetHour);
                if (idx < 0) {
                    warnings.add("Dữ liệu thời tiết không có mốc giờ khớp " + formattedHour + ".");
                } else {
                    forecastExtracted = extractFields(root, idx, FORECAST_FIELDS, vals, units, warnings, "Forecast");
                    if (vals.containsKey("precipitation") || vals.containsKey("rain") || vals.containsKey("showers")) {
                        vals.put("precipitation_semantics", "PRECEDING_HOUR_SUM");
                    }
                }
            } catch (Exception ex) {
                warnings.add("Dữ liệu thời tiết không hợp lệ: " + ex.getClass().getSimpleName());
            }
        }

        if (marineExtracted == 0 && forecastExtracted == 0) {
            String warn = warnings.isEmpty()
                    ? "Không có dữ liệu dự báo hợp lệ cho mốc thời gian yêu cầu."
                    : String.join("; ", warnings);
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, reportedIssuedAt, now,
                    Map.of(), Map.of(), warn);
        }

        if (marineExtracted == 0 || forecastExtracted == 0) {
            warnings.add("Dữ liệu một phần: "
                    + (marineExtracted > 0 ? "có dữ liệu hải văn" : "thiếu dữ liệu hải văn") + ", "
                    + (forecastExtracted > 0 ? "có dữ liệu thời tiết" : "thiếu dữ liệu thời tiết") + ".");
        }
        if (reportedIssuedAt == null) {
            warnings.add("Nguồn không trả thời điểm phát hành mô hình (forecastIssuedAt=null; fetchedAt ghi nhận riêng).");
        }
        String combinedWarn = warnings.isEmpty() ? null : String.join("; ", warnings);
        return new ForecastResult(PROVIDER_NAME, "AVAILABLE", validAt, reportedIssuedAt, now,
                Map.copyOf(vals), Map.copyOf(units), combinedWarn);
    }

    private static Instant truncateToVnHour(Instant instant) {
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

    private static int findHourlyIndex(JsonNode root, Instant targetHour) {
        JsonNode timeArr = root.path("hourly").path("time");
        if (!timeArr.isArray() || timeArr.isEmpty()) return -1;
        ZoneId tz = VN_ZONE;
        JsonNode tzNode = root.path("timezone");
        if (tzNode.isTextual() && !tzNode.asText().isBlank()) {
            try {
                tz = ZoneId.of(tzNode.asText());
            } catch (Exception ignored) {
                tz = VN_ZONE;
            }
        }
        for (int i = 0; i < timeArr.size(); i++) {
            JsonNode item = timeArr.get(i);
            if (!item.isTextual()) continue;
            Instant parsed = parseProviderTimestamp(item.asText(), tz);
            if (parsed != null && truncateToVnHour(parsed).equals(targetHour)) {
                return i;
            }
        }
        return -1;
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

    private static int extractFields(
            JsonNode root, int idx, List<String> fields,
            Map<String, Object> vals, Map<String, String> units,
            List<String> warnings, String label) {
        JsonNode hourly = root.path("hourly");
        JsonNode hourlyUnits = root.path("hourly_units");
        int extracted = 0;
        List<String> missing = new ArrayList<>();
        for (String f : fields) {
            JsonNode arr = hourly.path(f);
            if (!arr.isArray() || idx >= arr.size()) {
                missing.add(f);
                continue;
            }
            JsonNode v = arr.get(idx);
            if (v == null || v.isNull() || !v.isNumber()) {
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
        if (!missing.isEmpty() && extracted > 0) {
            warnings.add(label + " thiếu trường tại mốc giờ: " + String.join(", ", missing) + ".");
        }
        return extracted;
    }
}
