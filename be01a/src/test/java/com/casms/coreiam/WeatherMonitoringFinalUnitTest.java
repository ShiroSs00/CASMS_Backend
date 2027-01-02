package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * WEATHER-BE-FINAL-01 — Deterministic Fixed-Clock & Mocked-Provider Regression Suite.
 *
 * Zero live Open-Meteo dependency. Covers W01–W07, online 2027-01-02 -> 2027-01-09 gap incident,
 * midnight 6h lookback, multi-day/month/year stay slots, partial coverage, field-specific safe
 * alert resolution, HTTP 429/timeout/all-null/malformed caching, dedup material hash, and
 * scheduler/manual sweep parity.
 */
class WeatherMonitoringFinalUnitTest {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter OM_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
    private static final BigDecimal HA_LONG_LAT = new BigDecimal("20.9500");
    private static final BigDecimal HA_LONG_LON = new BigDecimal("107.0700");

    private ObjectMapper json;
    private WeatherProviderAdapter adapter;
    private WeatherMonitoringService service;

    @BeforeEach
    void setUp() {
        json = new ObjectMapper();
        adapter = new WeatherProviderAdapter(true, 3000, json);
        service = new WeatherMonitoringService(
                null, null, adapter, json,
                true, false, "",
                2.5, 3.5, 50.0, 15.0);
    }

    private static Instant vn(int year, int month, int day, int hour, int minute) {
        return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, VN).toInstant();
    }

    private String buildOpenMeteoSeries(
            LocalDate startDate, int totalDays, boolean marine,
            Double wave, Double gust, Double precip, Integer wmoCode) throws Exception {
        List<String> times = new ArrayList<>();
        List<Object> waves = new ArrayList<>();
        List<Object> waveDirs = new ArrayList<>();
        List<Object> wavePeriods = new ArrayList<>();
        List<Object> precips = new ArrayList<>();
        List<Object> rains = new ArrayList<>();
        List<Object> showers = new ArrayList<>();
        List<Object> codes = new ArrayList<>();
        List<Object> winds = new ArrayList<>();
        List<Object> gusts = new ArrayList<>();
        List<Object> visibilities = new ArrayList<>();

        LocalDateTime cursor = startDate.atStartOfDay();
        int totalHours = totalDays * 24;
        for (int i = 0; i < totalHours; i++) {
            times.add(cursor.format(OM_FMT));
            waves.add(wave);
            waveDirs.add(wave == null ? null : 180.0);
            wavePeriods.add(wave == null ? null : 6.5);
            precips.add(precip);
            rains.add(precip);
            showers.add(0.0);
            codes.add(wmoCode);
            winds.add(gust == null ? null : Math.max(0.0, gust - 10.0));
            gusts.add(gust);
            visibilities.add(10000.0);
            cursor = cursor.plusHours(1);
        }

        Map<String, Object> hourly = new LinkedHashMap<>();
        hourly.put("time", times);
        Map<String, Object> units = new LinkedHashMap<>();
        if (marine) {
            hourly.put("wave_height", waves);
            hourly.put("wave_direction", waveDirs);
            hourly.put("wave_period", wavePeriods);
            units.put("wave_height", "m");
            units.put("wave_direction", "deg");
            units.put("wave_period", "s");
        } else {
            hourly.put("precipitation", precips);
            hourly.put("rain", rains);
            hourly.put("showers", showers);
            hourly.put("weather_code", codes);
            hourly.put("wind_speed_10m", winds);
            hourly.put("wind_gusts_10m", gusts);
            hourly.put("visibility", visibilities);
            units.put("precipitation", "mm");
            units.put("wind_gusts_10m", "km/h");
            units.put("weather_code", "wmo code");
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("timezone", "Asia/Ho_Chi_Minh");
        root.put("hourly_units", units);
        root.put("hourly", hourly);
        return json.writeValueAsString(root);
    }

    @Test
    void w01_clock2027Jan02_1900_coversJan09Slots_00_12_13_14_15_withSingleHttpCallPerSource() throws Exception {
        Instant now = vn(2027, 1, 2, 19, 0);
        // past_days=1 + forecast_days=8 anchored on 2027-01-02 -> 2027-01-01 .. 2027-01-09 (9 calendar days)
        String marineBody = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, true, 1.1, null, null, null);
        String forecastBody = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, false, null, 22.0, 0.5, 2);

        List<String> requestedUrls = new ArrayList<>();
        adapter.setOverrideTransport((url, timeout) -> {
            requestedUrls.add(url);
            return new WeatherProviderAdapter.HttpTransportResponse(
                    200, url.contains("marine-api") ? marineBody : forecastBody, null);
        });

        // Exact timestamps from the 2027-01-02 online incident (OV-2701-0211..0214)
        List<Instant> jan09Slots = List.of(
                vn(2027, 1, 9, 0, 0),
                vn(2027, 1, 9, 12, 0),
                vn(2027, 1, 9, 13, 0),
                vn(2027, 1, 9, 14, 0),
                vn(2027, 1, 9, 15, 0),
                vn(2027, 1, 9, 19, 0)
        );
        for (Instant slot : jan09Slots) {
            var res = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now);
            assertThat(res.availabilityStatus()).as("slot %s", slot).isEqualTo("AVAILABLE");
            assertThat(res.coverageState()).as("slot %s", slot).isEqualTo("FULL");
            assertThat(res.missingScreeningFields()).isEmpty();
            assertThat(service.screenSlot(res)).isEmpty();
        }

        // Business horizon remains strictly 7 days (19:01 on 2027-01-09 is OUTSIDE_HORIZON, NOT UNAVAILABLE)
        var beyondHorizon = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, vn(2027, 1, 9, 19, 1), now);
        assertThat(beyondHorizon.availabilityStatus()).isEqualTo("OUTSIDE_HORIZON");
        assertThat(service.screenSlot(beyondHorizon)).isEmpty();

        // Exactly 1 Marine + 1 Forecast HTTP call reused across all 6 hourly slots!
        assertThat(requestedUrls).hasSize(2);
        assertThat(requestedUrls).allSatisfy(u -> {
            assertThat(u).contains("past_days=1");
            assertThat(u).contains("forecast_days=8");
            assertThat(u).contains("timezone=Asia%2FHo_Chi_Minh");
        });
    }

    @Test
    void w01_w03_lookback6hAcrossMidnight_noFalseStaleAtBoundary() throws Exception {
        // now = 2027-01-03 02:30 VN -> lookbackStart = 2027-01-02 20:30 VN (previous calendar day!)
        Instant now = vn(2027, 1, 3, 2, 30);
        String marineBody = buildOpenMeteoSeries(LocalDate.of(2027, 1, 2), 9, true, 0.9, null, null, null);
        String forecastBody = buildOpenMeteoSeries(LocalDate.of(2027, 1, 2), 9, false, null, 18.0, 0.0, 1);
        adapter.setOverrideTransport((url, timeout) -> new WeatherProviderAdapter.HttpTransportResponse(
                200, url.contains("marine-api") ? marineBody : forecastBody, null));

        // Truncated boundary hour 20:00 VN covers [20:00, 21:00) intersecting [20:30, ...) -> MUST NOT be STALE!
        var boundaryHour = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, vn(2027, 1, 2, 20, 0), now);
        assertThat(boundaryHour.availabilityStatus()).isEqualTo("AVAILABLE");
        assertThat(boundaryHour.coverageState()).isEqualTo("FULL");

        // Hour 19:00 VN covers [19:00, 20:00) <= 20:30 -> MUST be STALE!
        var staleHour = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, vn(2027, 1, 2, 19, 0), now);
        assertThat(staleHour.availabilityStatus()).isEqualTo("STALE");
    }

    @Test
    void w02_buildStayHourlySlots_exactHalfOpenNo168CapAndCrossYear() {
        // Exact top-of-hour [12:00, 15:00) -> 12:00, 13:00, 14:00 (no extra 15:00)
        var exact = WeatherMonitoringService.buildStayHourlySlots(vn(2027, 1, 5, 12, 0), vn(2027, 1, 5, 15, 0));
        assertThat(exact).containsExactly(vn(2027, 1, 5, 12, 0), vn(2027, 1, 5, 13, 0), vn(2027, 1, 5, 14, 0));

        // arrival == departure -> single truncated hour slot
        var same = WeatherMonitoringService.buildStayHourlySlots(vn(2027, 1, 5, 12, 45), vn(2027, 1, 5, 12, 45));
        assertThat(same).containsExactly(vn(2027, 1, 5, 12, 0));

        // Multi-day stay crossing year boundary spanning 174 hours (> old 168-slot cap!)
        Instant start = vn(2026, 12, 31, 18, 0);
        Instant end = vn(2027, 1, 8, 0, 0);
        var crossYear = WeatherMonitoringService.buildStayHourlySlots(start, end);
        assertThat(crossYear).hasSize(174);
        assertThat(crossYear.get(0)).isEqualTo(vn(2026, 12, 31, 18, 0));
        assertThat(crossYear.get(crossYear.size() - 1)).isEqualTo(vn(2027, 1, 7, 23, 0));
    }

    @Test
    void w04_w05_partialCoverage_marineMissingStillScreensForecastAndBlocksWaveResolve() throws Exception {
        Instant now = vn(2027, 1, 2, 19, 0);
        Instant slot = vn(2027, 1, 4, 10, 0);
        String forecastHazardous = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, false, null, 62.0, 18.5, 95);

        // Marine unavailable, Forecast valid & hazardous
        var marineDown = adapter.parseOpenMeteoPayloads(null, forecastHazardous, slot, now, List.of("Open-Meteo Marine HTTP 503"));
        assertThat(marineDown.availabilityStatus()).isEqualTo("AVAILABLE");
        assertThat(marineDown.coverageState()).isEqualTo("PARTIAL");
        assertThat(marineDown.missingScreeningFields()).containsExactly("wave_height");

        var hits = service.screenSlot(marineDown);
        assertThat(hits).extracting(WeatherMonitoringService.ScreeningHit::hazardType)
                .containsExactlyInAnyOrder(
                        "MODEL_STRONG_WIND_INDICATED",
                        "MODEL_HEAVY_PRECIPITATION_INDICATED",
                        "MODEL_THUNDERSTORM_INDICATED",
                        "FORECAST_DATA_GAP");

        // W05: Wave alert MUST NOT resolve when Marine is missing; Wind alert CAN resolve when wind is verified!
        assertThat(WeatherMonitoringService.canResolveHazard("MODEL_HIGH_WAVE_INDICATED", false, true, true, true, false)).isFalse();
        assertThat(WeatherMonitoringService.canResolveHazard("FORECAST_DATA_GAP", false, true, true, true, false)).isFalse();
        assertThat(WeatherMonitoringService.canResolveHazard("MODEL_STRONG_WIND_INDICATED", false, true, true, true, false)).isTrue();
        assertThat(WeatherMonitoringService.canResolveHazard("FORECAST_DATA_GAP", true, true, true, true, true)).isTrue();

        // Forecast unavailable, Marine valid with CRITICAL wave (3.6m)
        String marineHighWave = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, true, 3.6, null, null, null);
        var forecastDown = adapter.parseOpenMeteoPayloads(marineHighWave, null, slot, now, List.of("Open-Meteo Forecast HTTP 503"));
        assertThat(forecastDown.coverageState()).isEqualTo("PARTIAL");
        assertThat(forecastDown.missingScreeningFields()).containsExactly("wind_gusts_10m", "precipitation", "weather_code");
        assertThat(service.screenSlot(forecastDown)).extracting(WeatherMonitoringService.ScreeningHit::hazardType)
                .containsExactlyInAnyOrder("MODEL_HIGH_WAVE_INDICATED", "FORECAST_DATA_GAP");
    }

    @Test
    void w06_w07_missingHour_arrayLengthMismatch_allNull_malformed_429_timeout_andDayRolloverCache() throws Exception {
        Instant now = vn(2027, 1, 2, 19, 0);
        Instant slot = vn(2027, 1, 5, 10, 0);

        // 1. Missing hour in valid range -> UNAVAILABLE -> FORECAST_DATA_GAP
        String shortSeries = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 2, true, 1.0, null, null, null);
        var missingHour = adapter.parseOpenMeteoPayloads(shortSeries, shortSeries, slot, now, List.of());
        assertThat(missingHour.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(service.screenSlot(missingHour)).extracting(WeatherMonitoringService.ScreeningHit::hazardType)
                .containsExactly("FORECAST_DATA_GAP");

        // 2. Array length mismatch -> never crashes, never substitutes 0.0
        String mismatchJson = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T09:00","2027-01-05T10:00"],"wave_height":[1.2]}}
                """;
        var mismatch = adapter.parseOpenMeteoPayloads(mismatchJson, null, slot, now, List.of());
        assertThat(mismatch.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(mismatch.values()).doesNotContainKey("wave_height");
        assertThat(mismatch.sourceWarning()).contains("lệch độ dài mảng hourly");

        // 3. All-null HTTP 200 payload is NOT cached for 600s (short 30s backoff, retries at +31s)
        String allNullMarine = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, true, null, null, null, null);
        String validForecast = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, false, null, 20.0, 0.0, 1);
        AtomicInteger marineCalls = new AtomicInteger();
        adapter.setOverrideTransport((url, timeout) -> {
            if (url.contains("marine-api")) {
                int n = marineCalls.incrementAndGet();
                return new WeatherProviderAdapter.HttpTransportResponse(200,
                        n == 1 ? allNullMarine : buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 9, true, 1.2, null, null, null),
                        null);
            }
            return new WeatherProviderAdapter.HttpTransportResponse(200, validForecast, null);
        });
        var firstAttempt = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now);
        assertThat(firstAttempt.coverageState()).isEqualTo("PARTIAL");
        // Still in 30s backoff at +10s
        adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now.plusSeconds(10));
        assertThat(marineCalls.get()).isEqualTo(1);
        // After 31s backoff expires -> retries and recovers to FULL!
        var recovered = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now.plusSeconds(31));
        assertThat(marineCalls.get()).isEqualTo(2);
        assertThat(recovered.coverageState()).isEqualTo("FULL");

        // 4. Malformed JSON, HTTP 429 (Retry-After), Timeout
        adapter.clearCaches();
        AtomicInteger calls429 = new AtomicInteger();
        adapter.setOverrideTransport((url, timeout) -> {
            int c = calls429.incrementAndGet();
            if (c <= 2) return new WeatherProviderAdapter.HttpTransportResponse(429, "rate limited", "45");
            return new WeatherProviderAdapter.HttpTransportResponse(200, "{broken json", null);
        });
        var r429 = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now);
        assertThat(r429.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(r429.sourceWarning()).contains("HTTP 429");
        // Backoff honored at +20s (still 2 calls)
        adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now.plusSeconds(20));
        assertThat(calls429.get()).isEqualTo(2);
        // After 46s -> retries, hits malformed JSON, fails closed
        var rMalformed = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now.plusSeconds(46));
        assertThat(calls429.get()).isEqualTo(4);
        assertThat(rMalformed.availabilityStatus()).isEqualTo("UNAVAILABLE");

        adapter.clearCaches();
        adapter.setOverrideTransport((url, timeout) -> {
            throw new HttpTimeoutException("simulated timeout");
        });
        var rTimeout = adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, slot, now);
        assertThat(rTimeout.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(rTimeout.sourceWarning()).contains("HttpTimeoutException");

        // 5. Calendar-day rollover invalidates cache even within 600s TTL
        adapter.clearCaches();
        AtomicInteger dayCalls = new AtomicInteger();
        String okMarine = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 10, true, 1.0, null, null, null);
        String okForecast = buildOpenMeteoSeries(LocalDate.of(2027, 1, 1), 10, false, null, 15.0, 0.0, 1);
        adapter.setOverrideTransport((url, timeout) -> {
            dayCalls.incrementAndGet();
            return new WeatherProviderAdapter.HttpTransportResponse(
                    200, url.contains("marine-api") ? okMarine : okForecast, null);
        });
        adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, vn(2027, 1, 4, 10, 0), vn(2027, 1, 2, 23, 55));
        assertThat(dayCalls.get()).isEqualTo(2);
        // 7 minutes later (00:02 next VN calendar day, still < 600s!) -> MUST refetch with new day cache key
        adapter.fetchForecast(HA_LONG_LAT, HA_LONG_LON, vn(2027, 1, 4, 10, 0), vn(2027, 1, 3, 0, 2));
        assertThat(dayCalls.get()).isEqualTo(4);
    }

    @Test
    void dedupMaterialHash_andSchedulerManualParity() throws Exception {
        Instant affStart = vn(2027, 1, 5, 10, 0);
        Instant affEnd = vn(2027, 1, 5, 14, 0);

        // Repeated sweep with identical values (or insignificant wave jitter 2.6 -> 2.8) -> identical material hash
        String h1 = WeatherMonitoringService.computeMaterialHash(
                "MODEL_FORECAST", "MODEL_HIGH_WAVE_INDICATED", "HIGH", null,
                affStart, affEnd, Map.of("wave_height", 2.6));
        String h2 = WeatherMonitoringService.computeMaterialHash(
                "MODEL_FORECAST", "MODEL_HIGH_WAVE_INDICATED", "HIGH", null,
                affStart, affEnd, Map.of("wave_height", 2.8));
        String hEsc = WeatherMonitoringService.computeMaterialHash(
                "MODEL_FORECAST", "MODEL_HIGH_WAVE_INDICATED", "CRITICAL", null,
                affStart, affEnd, Map.of("wave_height", 3.7));
        assertThat(h1).isEqualTo(h2);
        assertThat(h1).isNotEqualTo(hEsc);

        // Both scheduledWeatherMonitorTick and runMonitoringSweep delegate to the exact same sweep engine
        String src = Files.readString(Path.of("src/main/java/com/casms/coreiam/WeatherMonitoringService.java"));
        assertThat(src).contains("runMonitoringSweepInternal(\"SYSTEM_JOB\", null);");
        assertThat(src).contains("runMonitoringSweepInternal(\"SYSTEM_JOB\", actor.id());");
        assertThat(src).doesNotContain("PORT_ONLY_UNAVAILABLE:");
    }

    @Test
    void r01_lengthMismatchedArrayRejectedEvenWhenIndexExists_andInvalidNumbersRejected() throws Exception {
        Instant now = vn(2027, 1, 2, 19, 0);
        // Query 09:00 -> index 0 EXISTS in wave_height ([1.2]), but wave_height length (1) != time length (2)!
        Instant slot0900 = vn(2027, 1, 5, 9, 0);
        String marineMismatch = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T09:00","2027-01-05T10:00"],"wave_height":[1.2]}}
                """;
        String forecastOk = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T09:00","2027-01-05T10:00"],"wind_gusts_10m":[15.0,16.0],"precipitation":[0.0,0.0],"weather_code":[1,2]}}
                """;
        var res = adapter.parseOpenMeteoPayloads(marineMismatch, forecastOk, slot0900, now, List.of());
        assertThat(res.availabilityStatus()).isEqualTo("AVAILABLE");
        assertThat(res.coverageState()).isEqualTo("PARTIAL");
        assertThat(res.hasFullScreeningCoverage()).isFalse();
        assertThat(res.values()).doesNotContainKey("wave_height");
        assertThat(res.missingScreeningFields()).containsExactly("wave_height");
        assertThat(res.sourceWarning()).contains("lệch độ dài mảng hourly");

        // Invalid numeric values (negative wave_height, WMO code > 99) -> rejected as missing, never substituted with 0
        String marineNeg = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T09:00"],"wave_height":[-0.5]}}
                """;
        String forecastBadCode = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T09:00"],"wind_gusts_10m":[15.0],"precipitation":[0.0],"weather_code":[150]}}
                """;
        var invalidRes = adapter.parseOpenMeteoPayloads(marineNeg, forecastBadCode, slot0900, now, List.of());
        assertThat(invalidRes.coverageState()).isEqualTo("PARTIAL");
        assertThat(invalidRes.values()).doesNotContainKey("wave_height");
        assertThat(invalidRes.values()).doesNotContainKey("weather_code");
        assertThat(invalidRes.missingScreeningFields()).containsExactly("wave_height", "weather_code");
    }

    @Test
    void r02_exactTimestampMatching_1430MustNotMatch1400_duplicateAndInvalidTimezoneRejected() {
        Instant now = vn(2027, 1, 2, 19, 0);
        Instant query1400 = vn(2027, 1, 5, 14, 0);
        Instant query1415 = vn(2027, 1, 5, 14, 15);

        // Provider returns 14:30 -> MUST NOT match 14:00 (or 14:15 truncated to 14:00)!
        String abnormalTimePayload = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T14:30"],"wave_height":[1.4]}}
                """;
        var r1 = adapter.parseOpenMeteoPayloads(abnormalTimePayload, null, query1400, now, List.of());
        assertThat(r1.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(r1.values()).isEmpty();
        var r2 = adapter.parseOpenMeteoPayloads(abnormalTimePayload, null, query1415, now, List.of());
        assertThat(r2.availabilityStatus()).isEqualTo("UNAVAILABLE");

        // Duplicate timestamp in hourly.time -> rejected cleanly
        String dupTimePayload = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["2027-01-05T14:00","2027-01-05T14:00"],"wave_height":[1.0,3.8]}}
                """;
        var rDup = adapter.parseOpenMeteoPayloads(dupTimePayload, null, query1400, now, List.of());
        assertThat(rDup.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(rDup.sourceWarning()).contains("trùng lặp timestamp");

        // Invalid timezone & invalid timestamp -> fail-closed without crash
        String badTzPayload = """
                {"timezone":"Invalid/Zone","hourly":{"time":["2027-01-05T14:00"],"wave_height":[1.0]}}
                """;
        var rTz = adapter.parseOpenMeteoPayloads(badTzPayload, null, query1400, now, List.of());
        assertThat(rTz.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(rTz.sourceWarning()).contains("timezone không hợp lệ");

        String badTimePayload = """
                {"timezone":"Asia/Ho_Chi_Minh","hourly":{"time":["not-a-timestamp"],"wave_height":[1.0]}}
                """;
        var rBadTime = adapter.parseOpenMeteoPayloads(badTimePayload, null, query1400, now, List.of());
        assertThat(rBadTime.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(rBadTime.sourceWarning()).contains("timestamp không hợp lệ");
    }

    @Test
    void r03_temporalAlertResolution_distinguishesClearedVsWindowEndedVsUnverifiedOverlap() {
        Instant now = vn(2027, 1, 5, 16, 0);
        Instant sweepStart = vn(2027, 1, 5, 10, 0);
        Instant sweepEnd = vn(2027, 1, 5, 18, 0);

        // 1. Fully inside verified sweep + required field verified -> RESOLVED_CLEARED
        assertThat(WeatherMonitoringService.evaluateAlertResolution(
                "MODEL_HIGH_WAVE_INDICATED", vn(2027, 1, 5, 11, 0), vn(2027, 1, 5, 14, 0),
                sweepStart, sweepEnd, now, true, true, true, true, true))
                .isEqualTo("RESOLVED_CLEARED");

        // 2. Inside sweep but required field NOT verified -> KEEP_OPEN
        assertThat(WeatherMonitoringService.evaluateAlertResolution(
                "MODEL_HIGH_WAVE_INDICATED", vn(2027, 1, 5, 11, 0), vn(2027, 1, 5, 14, 0),
                sweepStart, sweepEnd, now, false, true, true, true, false))
                .isEqualTo("KEEP_OPEN");

        // 3. Extends past sweepEnd (unverified future portion) -> KEEP_OPEN even when sweep is FULL!
        assertThat(WeatherMonitoringService.evaluateAlertResolution(
                "MODEL_HIGH_WAVE_INDICATED", vn(2027, 1, 5, 12, 0), vn(2027, 1, 5, 20, 0),
                sweepStart, sweepEnd, now, true, true, true, true, true))
                .isEqualTo("KEEP_OPEN");

        // 4. Completely ended in the past before sweepStart -> RESOLVED_WINDOW_ENDED (NOT RESOLVED_CLEARED!)
        assertThat(WeatherMonitoringService.evaluateAlertResolution(
                "MODEL_HIGH_WAVE_INDICATED", vn(2027, 1, 5, 6, 0), vn(2027, 1, 5, 9, 0),
                sweepStart, sweepEnd, now, true, true, true, true, true))
                .isEqualTo("RESOLVED_WINDOW_ENDED");

        // 5. Partially before sweepStart & overlapping active sweep -> KEEP_OPEN (earlier portion unverified)
        assertThat(WeatherMonitoringService.evaluateAlertResolution(
                "MODEL_HIGH_WAVE_INDICATED", vn(2027, 1, 5, 8, 0), vn(2027, 1, 5, 12, 0),
                sweepStart, sweepEnd, now, true, true, true, true, true))
                .isEqualTo("KEEP_OPEN");
    }
}
