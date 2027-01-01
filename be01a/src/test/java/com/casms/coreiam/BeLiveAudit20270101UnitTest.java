package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BeLiveAudit20270101UnitTest {

    @Test
    void be01_and_be05_openMeteoUsesEightCalendarDaysAndCleanVietnameseWarnings() {
        assertThat(WeatherProviderAdapter.OPEN_METEO_FORECAST_DAYS).isEqualTo(8);

        WeatherProviderAdapter adapter = new WeatherProviderAdapter(false, 3000, new ObjectMapper());
        String marineJson = "{\"hourly\":{\"time\":[\"2027-01-01T00:00\"],\"wave_height\":[0.5]}}";
        String forecastJson = "{\"hourly\":{\"time\":[\"2027-01-01T00:00\"],\"wind_speed_10m\":[10.0]}}";
        Instant validAt = Instant.parse("2027-01-08T07:00:00Z"); // 08/01/2027 14:00 (Giờ VN)
        Instant now = Instant.parse("2027-01-01T11:20:30Z");

        var result = adapter.parseOpenMeteoPayloads(marineJson, forecastJson, validAt, now, List.of());

        assertThat(result.availabilityStatus()).isEqualTo("UNAVAILABLE");
        assertThat(result.sourceWarning())
                .contains("Dữ liệu hải văn không có mốc giờ khớp 08/01/2027 14:00 (Giờ VN).")
                .contains("Dữ liệu thời tiết không có mốc giờ khớp 08/01/2027 14:00 (Giờ VN).")
                .doesNotContain("Marine response")
                .doesNotContain("Forecast response")
                .doesNotContain("[Asia/Ho_Chi_Minh]")
                .doesNotContain(" | ");
    }

    @Test
    void be04_reviewAlertInsertsCruiseWeatherReviewAndLinksReviewId() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDirectory accounts = mock(AccountDirectory.class);
        CatalogStore store = new CatalogStore(jdbc, accounts);
        BookingClock clock = mock(BookingClock.class);
        Instant now = Instant.parse("2027-01-01T12:00:00Z");
        when(clock.now()).thenReturn(now);

        UUID alertId = UUID.randomUUID();
        UUID cruiseId = UUID.randomUUID();
        UUID portId = UUID.randomUUID();
        UUID refId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        CorePrincipal ops = new CorePrincipal(actorId, "ops-01", HumanRole.OPERATIONS_MANAGER, 1L, null);
        stubActiveAccount(accounts, ops);

        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("id", alertId);
        existing.put("cruise_id", cruiseId);
        existing.put("cruise_port_id", portId);
        existing.put("cruise_leg_id", null);
        existing.put("weather_reference_id", refId);
        existing.put("hazard_type", "FORECAST_DATA_GAP");
        existing.put("reason", "Dữ liệu dự báo chưa khả dụng");
        existing.put("alert_status", "OPEN");
        existing.put("alert_revision", 1);
        existing.put("review_priority", "INFO");
        existing.put("material_hash", "hash-1");
        existing.put("affected_starts_at", Timestamp.from(now.plusSeconds(3600)));
        existing.put("affected_ends_at", Timestamp.from(now.plusSeconds(7200)));

        Map<String, Object> reloaded = new LinkedHashMap<>();
        reloaded.put("id", alertId);
        reloaded.put("cruise_id", cruiseId);
        reloaded.put("cruise_code", "OV-2701-0211");
        reloaded.put("cruise_title", "Test Cruise");
        reloaded.put("cruise_status", "APPROVED");
        reloaded.put("cruise_port_id", portId);
        reloaded.put("cruise_leg_id", null);
        reloaded.put("weather_reference_id", refId);
        reloaded.put("weather_bulletin_id", null);
        reloaded.put("dedup_key", "dedup-1");
        reloaded.put("cruise_schedule_revision", 3);
        reloaded.put("alert_revision", 1);
        reloaded.put("material_hash", "hash-1");
        reloaded.put("last_material_change_at", Timestamp.from(now));
        reloaded.put("source_classification", "MODEL_FORECAST");
        reloaded.put("provider_source", "OPEN_METEO_MARINE_FORECAST");
        reloaded.put("hazard_type", "FORECAST_DATA_GAP");
        reloaded.put("review_priority", "INFO");
        reloaded.put("official_severity", null);
        reloaded.put("coverage_scope", "PORT_ONLY");
        reloaded.put("availability_status", "UNAVAILABLE");
        reloaded.put("affected_starts_at", Timestamp.from(now.plusSeconds(3600)));
        reloaded.put("affected_ends_at", Timestamp.from(now.plusSeconds(7200)));
        reloaded.put("forecast_valid_at", Timestamp.from(now.plusSeconds(3600)));
        reloaded.put("forecast_issued_at", null);
        reloaded.put("fetched_at", Timestamp.from(now));
        reloaded.put("values_json", "{}");
        reloaded.put("units_json", "{}");
        reloaded.put("contributing_observations_json", "[]");
        reloaded.put("reason", "Dữ liệu dự báo chưa khả dụng");
        reloaded.put("alert_status", "ACKNOWLEDGED");
        reloaded.put("material_update_count", 0);
        reloaded.put("acknowledged_by", actorId);
        reloaded.put("acknowledged_at", Timestamp.from(now));
        reloaded.put("acknowledgement_note", null);
        reloaded.put("linked_review_id", UUID.randomUUID());
        reloaded.put("review_decision", "MONITOR");
        reloaded.put("review_rationale", "Theo dõi thêm");
        reloaded.put("reviewed_by", actorId);
        reloaded.put("reviewed_at", Timestamp.from(now));
        reloaded.put("reviewed_alert_revision", 1);
        reloaded.put("email_delivery_status", "NOT_CONFIGURED");

        when(jdbc.queryForList(argThat(sql -> sql != null && sql.contains("FOR UPDATE")), any(Object[].class)))
                .thenReturn(List.of(existing));
        when(jdbc.queryForList(argThat(sql -> sql != null && sql.contains("JOIN casms_core.cruise c")), any(Object[].class)))
                .thenReturn(List.of(reloaded));

        WeatherMonitoringService svc = new WeatherMonitoringService(
                store, clock, mock(WeatherProviderAdapter.class), new ObjectMapper(),
                false, false, "", 2.5, 3.5, 50.0, 15.0);

        svc.reviewAlert(ops, alertId, new WeatherMonitoringService.WeatherAlertReviewRequest(1, "MONITOR", "Theo dõi thêm"));

        verify(jdbc, times(1)).update(
                argThat(sql -> sql != null && sql.contains("INSERT INTO casms_core.weather_review")),
                any(Object[].class));
        verify(jdbc, times(1)).update(
                argThat(sql -> sql != null && sql.contains("UPDATE casms_core.weather_alert") && sql.contains("linked_review_id = ?")),
                any(Object[].class));
    }

    @Test
    void be03_listSettlementsBatchLoadsInConstantFourQueries() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDirectory accounts = mock(AccountDirectory.class);
        CatalogStore store = new CatalogStore(jdbc, accounts);
        BookingClock clock = mock(BookingClock.class);
        Instant now = Instant.parse("2027-01-01T12:00:00Z");
        when(clock.now()).thenReturn(now);

        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID sup1 = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        CorePrincipal fin = new CorePrincipal(actorId, "fin-01", HumanRole.FINANCE_OFFICER, 1L, null);
        stubActiveAccount(accounts, fin);

        Map<String, Object> h1 = settlementRow(s1, "SET-01", c1, sup1, now);
        Map<String, Object> h2 = settlementRow(s2, "SET-02", c1, sup1, now);

        when(jdbc.queryForList(argThat(sql -> sql != null && sql.startsWith("SELECT id FROM casms_core.supplier_settlement")), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", s1), Map.of("id", s2)));
        when(jdbc.queryForList(argThat(sql -> sql != null && sql.contains("FROM casms_core.supplier_settlement ss")), any(Object[].class)))
                .thenReturn(List.of(h2, h1));
        when(jdbc.queryForList(argThat(sql -> sql != null && sql.contains("FROM casms_core.supplier_settlement_line")), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbc.queryForList(argThat(sql -> sql != null && sql.contains("FROM casms_core.supplier_settlement_payment")), any(Object[].class)))
                .thenReturn(List.of());

        ReportingSettlementService svc = new ReportingSettlementService(store, clock, mock(BookingPaymentService.class));
        var list = svc.listSettlements(fin, null, null, null);

        assertThat(list).hasSize(2);
        assertThat(list.get(0).id()).isEqualTo(s1);
        assertThat(list.get(1).id()).isEqualTo(s2);
        verify(jdbc, times(4)).queryForList(anyString(), any(Object[].class));
    }

    private static void stubActiveAccount(AccountDirectory accounts, CorePrincipal principal) {
        var acc = new AccountDirectory.Account(
                principal.id(), principal.username(), "hash", principal.role(), "ACTIVE",
                principal.authVersion(), null, false, principal.supplierId(), "ACTIVE");
        when(accounts.byId(principal.id())).thenReturn(acc);
    }

    private static Map<String, Object> settlementRow(UUID id, String code, UUID cruiseId, UUID supId, Instant now) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("settlement_code", code);
        m.put("cruise_id", cruiseId);
        m.put("supplier_id", supId);
        m.put("settlement_type", "COMMERCIAL");
        m.put("status", "FINALIZED");
        m.put("gross_amount_vnd", 1_000_000L);
        m.put("commission_amount_vnd", 100_000L);
        m.put("payable_amount_vnd", 900_000L);
        m.put("adjustment_amount_vnd", 0L);
        m.put("approved_amount_vnd", 900_000L);
        m.put("revision", 2L);
        m.put("created_by", UUID.randomUUID());
        m.put("created_at", Timestamp.from(now));
        m.put("finalized_by", UUID.randomUUID());
        m.put("finalized_at", Timestamp.from(now));
        m.put("supplier_name", "Test Supplier");
        m.put("cruise_code", "OV-2701-0211");
        m.put("due_date", Date.valueOf(LocalDate.of(2027, 1, 15)));
        return m;
    }
}
