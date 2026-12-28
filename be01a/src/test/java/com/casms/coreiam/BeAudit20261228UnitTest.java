package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class BeAudit20261228UnitTest {

    @Test
    void be25_solveBreakEvenRunsSinglePassDpFastAndExactOnLargeCapacityShip() {
        UUID cruiseId = UUID.randomUUID();
        UUID stdId = UUID.randomUUID();
        UUID steId = UUID.randomUUID();
        UUID pkgId = UUID.randomUUID();
        UUID offId = UUID.randomUUID();

        var input = new CruiseEconomicsEngine.EconomicsInput(
                cruiseId,
                300,
                320,
                List.of(
                        new CruiseEconomicsEngine.CabinTypeInput(stdId, "STD", 100, 1, 2, BigDecimal.valueOf(2_000_000L)),
                        new CruiseEconomicsEngine.CabinTypeInput(steId, "STE", 50, 1, 2, BigDecimal.valueOf(4_500_000L))
                ),
                List.of(new CruiseEconomicsEngine.PackageInput(pkgId, "BASIC", List.of(
                        new CruiseEconomicsEngine.OfferingRateInput(offId, "COMMERCIAL",
                                BigDecimal.valueOf(500_000L), new BigDecimal("0.20"))
                ))),
                BigDecimal.valueOf(100_000_000L),
                BigDecimal.valueOf(150_000_000L),
                BigDecimal.ZERO,
                null,
                null,
                Map.of()
        );

        long startNs = System.nanoTime();
        var result = CruiseEconomicsEngine.evaluate(input);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;

        assertThat(result.statedMixBreakEven().feasibilityStatus()).isEqualTo("FEASIBLE");
        assertThat(result.optimisticBreakEven().feasibilityStatus()).isEqualTo("FEASIBLE");
        assertThat(result.statedMixBreakEven().minimumPassengers())
                .isGreaterThanOrEqualTo(result.optimisticBreakEven().minimumPassengers());
        assertThat(result.statedMixBreakEven().projectedProfitVnd()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(result.optimisticBreakEven().projectedProfitVnd()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        // Single-pass DP must finish well under 2 seconds even on 300-pax / 150-cabin vessel
        assertThat(elapsedMs).isLessThan(2000L);
    }

    @Test
    void be12_defaultDevCorsIncludesWebAdminPort5174() {
        assertThat(CoreSecurity.DEFAULT_DEV_ALLOWED_ORIGINS)
                .contains("http://localhost:5174", "http://127.0.0.1:5174", "http://localhost:5173");
    }

    @Test
    void be04_coreApiErrorsCatchAllReturnsCorrelationIdWithoutStackTraceAndPreservesReason() {
        var advice = new CoreApiErrors();

        var err500 = advice.unexpected(new RuntimeException("internal secret db detail"));
        assertThat(err500.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(err500.getBody()).containsEntry("status", 500);
        assertThat(err500.getBody()).containsKey("correlationId");
        assertThat(err500.getBody().toString()).doesNotContain("internal secret db detail");

        var err400 = advice.status(new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE"));
        assertThat(err400.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(err400.getBody()).containsEntry("message", "INVALID_DATE_RANGE");
    }

    @Test
    void qaB_vietnameseAccentFoldingHandlesUppercaseUnderLocaleC() {
        assertThat(CatalogStore.VN_ACCENT_FROM.length()).isEqualTo(CatalogStore.VN_ACCENT_TO.length());
        assertThat(CatalogStore.foldVietnamese("Đà Nẵng — Sông Xanh Bạch Đằng")).isEqualTo("da nang — song xanh bach dang");
        String sql = CatalogStore.accentFoldSqlExpr("p.name");
        assertThat(sql).contains("Đ").contains("Ạ").contains("đ");
    }

    @Test
    void be14_be18_be29_contractDtosExposeRequiredFields() {
        UUID id = UUID.randomUUID();
        var claimResp = new PassengerIdentityDtos.ClaimRequestResponse(id, id, "090***67", java.time.Instant.now());
        assertThat(claimResp.bookingPassengerId()).isEqualTo(id);

        var costReq = new TripOpsDtos.ActualCostUpdateRequest(100_000L, 2L);
        assertThat(costReq.expectedRevision()).isEqualTo(2L);

        var costView = new CruiseDtos.CruiseCostView(id, CruiseDtos.CostGroup.OPERATION, CruiseDtos.CostType.FUEL,
                "Fuel", 100_000L, 95_000L, "MANUAL", "UNVERIFIED", 1L);
        assertThat(costView.verificationStatus()).isEqualTo("UNVERIFIED");
        assertThat(costView.revision()).isEqualTo(1L);

        var mv = new FleetDtos.ModelVersion(id, id, 1, "sha", null, true, "STANDARD_APPROVED");
        assertThat(mv.standardEligibility()).isEqualTo("STANDARD_APPROVED");
    }
}
