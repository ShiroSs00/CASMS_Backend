package com.casms.coreiam;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static com.casms.coreiam.CruiseDtos.PublicPortCall;
import static com.casms.coreiam.ReportingSettlementDtos.FinanceDashboardView;
import static com.casms.coreiam.ReportingSettlementDtos.ReportMetadata;
import static org.assertj.core.api.Assertions.assertThat;

class BeHandoffLiveSync20261229UnitTest {

    private static PublicPortCall port(String code, String name) {
        Instant now = Instant.parse("2027-01-12T03:00:00Z");
        return new PublicPortCall(1, code, name, "VN", now, now, now, now);
    }

    @Test
    void be04_regionalPortAliasMatchesHaLongAndVietnamRegions() {
        var haLongPorts = List.of(
                port("F1-HL-TC", "Cảng Tuần Châu"),
                port("F1-HL-TT", "Đảo Ti Tốp"));
        var conDaoPorts = List.of(port("F1-CD-BD", "Cảng Bến Đầm"));
        var daNangPorts = List.of(port("VNDAD", "Cảng Tiên Sa"));

        assertThat(CruisePlanningService.matchesRegionalPortAlias(haLongPorts, CatalogStore.foldVietnamese("ha long"))).isTrue();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(haLongPorts, CatalogStore.foldVietnamese("Hạ Long"))).isTrue();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(haLongPorts, CatalogStore.foldVietnamese("Quảng Ninh"))).isTrue();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(conDaoPorts, CatalogStore.foldVietnamese("con dao"))).isTrue();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(daNangPorts, CatalogStore.foldVietnamese("da nang"))).isTrue();

        assertThat(CruisePlanningService.matchesRegionalPortAlias(haLongPorts, CatalogStore.foldVietnamese("phu quoc"))).isFalse();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(conDaoPorts, CatalogStore.foldVietnamese("ha long"))).isFalse();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(haLongPorts, "a")).isFalse();
        assertThat(CruisePlanningService.matchesRegionalPortAlias(List.of(), "ha long")).isFalse();
    }

    @Test
    void be05a_financeDashboardViewExposesVerifiedCostSubtotals() {
        var meta = new ReportMetadata("PLANNED_DEPARTURE", null, null, "Asia/Ho_Chi_Minh", "VND",
                Instant.parse("2026-12-29T00:00:00Z"), "INCOMPLETE", "NOTE");
        var view = new FinanceDashboardView(
                meta, 10, 20, 12,
                100_000_000L, 0L, 80_000_000L, 20_000_000L, 4_000_000L,
                84_000_000L, 16_000_000L, 30_000_000L,
                30_000_000L, 10_000_000L,
                null, null, null,
                List.of(), List.of(), List.of(), Map.of(), Map.of(),
                100_000_000L, 100_000_000L, 0L, 0L, 0L,
                20, 9, 1_222_182_000L,
                450_000_000L, 210_000_000L,
                Map.of());

        assertThat(view.verifiedManagementCostVnd()).isNull();
        assertThat(view.verifiedOperatingCostVnd()).isNull();
        assertThat(view.verifiedManagementCostSubtotalVnd()).isEqualTo(450_000_000L);
        assertThat(view.verifiedOperatingCostSubtotalVnd()).isEqualTo(210_000_000L);
    }
}
