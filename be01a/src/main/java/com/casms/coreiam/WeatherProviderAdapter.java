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
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * ITX-09 Weather Reference Provider Adapter (SR-DEC-09).
 *
 * Reference provider: Open-Meteo Marine & Forecast API (CC BY 4.0, non-commercial free tier,
 * 7-day marine forecast horizon). Never classifies SAFE/UNSAFE, never auto-cancels cruises,
 * never turns missing/timeout forecasts into clear weather.
 */
@Component
class WeatherProviderAdapter {
    static final String PROVIDER_NAME = "OPEN_METEO_MARINE";
    static final long MARINE_HORIZON_DAYS = 7L;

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

    private final boolean liveEnabled;
    private final int timeoutMs;
    private final ObjectMapper json;
    private final HttpClient http;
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
        if (validAt.isAfter(now.plus(MARINE_HORIZON_DAYS, ChronoUnit.DAYS))) {
            return new ForecastResult(PROVIDER_NAME, "OUTSIDE_HORIZON", validAt, null, now,
                    Map.of(), Map.of(),
                    "Thời điểm dự kiến vượt quá chân trời dự báo 7 ngày của Open-Meteo Marine.");
        }
        if (validAt.isBefore(now.minus(6, ChronoUnit.HOURS))) {
            return new ForecastResult(PROVIDER_NAME, "STALE", validAt, null, now,
                    Map.of(), Map.of(), "Mốc thời gian tham chiếu đã qua hoặc quá cũ.");
        }
        if (!liveEnabled) {
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, null, now,
                    Map.of(), Map.of(), "Kết nối live Open-Meteo đang tắt (fail-closed mặc định).");
        }
        try {
            String url = "https://marine-api.open-meteo.com/v1/marine?latitude=" + latitude
                    + "&longitude=" + longitude
                    + "&hourly=wave_height,wave_direction,wave_period&timezone=Asia%2FHo_Chi_Minh&forecast_days=7";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(Math.max(500, timeoutMs)))
                    .GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, null, now,
                        Map.of(), Map.of(), "Open-Meteo HTTP " + resp.statusCode());
            }
            JsonNode root = json.readTree(resp.body());
            Map<String, Object> vals = new LinkedHashMap<>();
            Map<String, String> units = new LinkedHashMap<>();
            JsonNode hourlyUnits = root.path("hourly_units");
            if (hourlyUnits.isObject()) {
                hourlyUnits.fields().forEachRemaining(e -> units.put(e.getKey(), e.getValue().asText()));
            }
            JsonNode hourly = root.path("hourly");
            if (hourly.path("wave_height").isArray() && !hourly.path("wave_height").isEmpty()) {
                vals.put("wave_height", hourly.path("wave_height").get(0).asDouble());
                vals.put("wave_period", hourly.path("wave_period").path(0).asDouble());
                vals.put("wave_direction", hourly.path("wave_direction").path(0).asDouble());
            }
            return new ForecastResult(PROVIDER_NAME, "AVAILABLE", validAt, now, now, vals, units, null);
        } catch (Exception ex) {
            return new ForecastResult(PROVIDER_NAME, "UNAVAILABLE", validAt, null, now,
                    Map.of(), Map.of(), "Không truy xuất được nguồn thời tiết: " + ex.getClass().getSimpleName());
        }
    }
}
