package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BeHandoffG1G6_20261230UnitTest {

    @Test
    void beG6_01_and_02_supplierCatalogAcceptsServiceActivityAliasAndPendingSubmittedCount() {
        CatalogStore store = mock(CatalogStore.class);
        when(store.page(anyString(), anyString(), anyString(), Mockito.<List<String>>any(), any(), any()))
                .thenReturn(new CatalogStore.Page(List.of(), 0, 20, 0));
        SupplierCatalog catalog = new SupplierCatalog(store);
        CorePrincipal finance = new CorePrincipal(UUID.randomUUID(), "fin-01", HumanRole.FINANCE_OFFICER, 1L, null);

        catalog.list(finance, Map.of("kind", "SERVICE_ACTIVITY"));
        catalog.list(finance, Map.of("kind", "SERVICE"));
        catalog.list(finance, Map.of("kind", "CREW"));

        assertThatThrownBy(() -> catalog.list(finance, Map.of("kind", "INVALID_KIND")))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> {
                    CatalogRuleViolation crv = (CatalogRuleViolation) ex;
                    assertThat(crv.getStatusCode().value()).isEqualTo(400);
                    assertThat(crv.code()).isEqualTo("INVALID_SUPPLIER_KIND");
                });

        verify(store, Mockito.times(2)).page(
                Mockito.argThat(sel -> sel.contains("sc.status = 'DRAFT' AND sc.submitted_at IS NOT NULL")),
                Mockito.eq("casms_core.supplier"),
                Mockito.argThat(w -> w.contains("AND kind = ?")),
                Mockito.<List<String>>any(),
                any(),
                Mockito.eq(new Object[] { "SERVICE_ACTIVITY" }));
    }

    @Test
    void beG3_01_coreApiErrorsMapsAllSixCatalogTriggerViolationsToStructured409() {
        CoreApiErrors errors = new CoreApiErrors();
        Map<String, String> cases = Map.of(
                "Signed contract is required for submission", "CONTRACT_SIGNATURE_REQUIRED",
                "Submitted or referenced contract terms cannot change", "CONTRACT_TERMS_LOCKED",
                "Supplier capability is in use", "SUPPLIER_CAPABILITY_IN_USE",
                "Rate is ineligible or overlaps an approved rate", "RATE_INELIGIBLE_OR_OVERLAPPING",
                "Retire current supplier business resources first", "SUPPLIER_HAS_ACTIVE_RESOURCES",
                "Menu requires current approved dates", "MENU_DATES_REQUIRE_APPROVED_RATE"
        );
        for (var entry : cases.entrySet()) {
            var resp = errors.conflict(new DataIntegrityViolationException("err", new RuntimeException(entry.getKey())));
            assertThat(resp.getStatusCode().value()).isEqualTo(409);
            assertThat(resp.getBody()).containsEntry("code", entry.getValue());
        }
    }

    @Test
    void beG5_07_extractClientIpIgnoresUntrustedXForwardedForHeader() throws Exception {
        Method m = CoreApi.class.getDeclaredMethod("extractClientIp", jakarta.servlet.http.HttpServletRequest.class);
        m.setAccessible(true);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.42");
        req.addHeader("X-Forwarded-For", "203.0.113.99, 10.0.0.1");
        assertThat((String) m.invoke(null, req)).isEqualTo("198.51.100.42");
    }

    @Test
    void beG5_01_g4_01_03_04_14_and_g6_03_dtoExtensionsPreserveBackwardCompatibility() {
        Instant now = Instant.now();
        UUID id = UUID.randomUUID();

        var pi = new BookingDtos.PaymentInstructionView(
                id, "SEPAY", "MB", "****1234", "OCEVIE", "OCV01", 5_000_000L, "VND",
                "https://qr.sepay.vn/img", now, "PENDING", "0123456789");
        assertThat(pi.accountNumber()).isEqualTo("0123456789");
        assertThat(pi.accountNumberMasked()).isEqualTo("****1234");

        var offPatch = new CruiseDtos.CruiseOfferingPatch(null, null, null, null, true);
        assertThat(offPatch.clearMenu()).isTrue();

        var winPatch = new CruiseDtos.OfferingWindowPatch(null, null, null, null, null, true);
        assertThat(winPatch.clearCruisePort()).isTrue();

        var previewReq = new ItineraryDtos.OfferingWindowPreviewRequest(id, null, now, now.plusSeconds(3600), 10, id);
        assertThat(previewReq.excludeWindowId()).isEqualTo(id);

        var cost = new CruiseDtos.CruiseCostView(
                id, CruiseDtos.CostGroup.OPERATION, CruiseDtos.CostType.FUEL, "Fuel",
                1000L, 1200L, "MANUAL", "VERIFIED", 3L, null, null, "INV-1", now);
        assertThat(cost.verifiedAt()).isEqualTo(now);
        assertThat(cost.evidenceRef()).isEqualTo("INV-1");

        var user = new AccountService.AdminUserSummary(
                id, "pending-u", HumanRole.CRUISE_MANAGER, "DISABLED",
                null, null, 0, 0, "u@ocevie.vn", List.of(), true, false);
        assertThat(user.neverActivated()).isTrue();
        assertThat(user.hasPassword()).isFalse();
    }

    @Test
    void beG4_13_openApiDocumentsBatchTeamsWithParametersAndRequestBody() throws Exception {
        JsonNode root = new ObjectMapper().readTree(Files.readString(Path.of("docs/BE03_OPENAPI.json")));
        JsonNode putOp = root.path("paths").path("/api/cruises/{id}/teams/batch").path("put");
        assertThat(putOp.path("operationId").asText()).isEqualTo("assignTeamsBatch");
        assertThat(putOp.path("parameters").isArray()).isTrue();
        assertThat(putOp.path("parameters").get(0).path("name").asText()).isEqualTo("id");
        JsonNode schema = putOp.path("requestBody").path("content").path("application/json").path("schema");
        assertThat(schema.path("type").asText()).isEqualTo("array");
        assertThat(schema.path("minItems").asInt()).isEqualTo(1);
        assertThat(schema.path("maxItems").asInt()).isEqualTo(2);
    }

    @Test
    void beG4_14_reportingAndTripOperationsRejectOversizedNotesAndReasonsWith400() {
        CatalogStore store = mock(CatalogStore.class);
        BookingClock clock = mock(BookingClock.class);
        when(clock.now()).thenReturn(Instant.parse("2026-12-30T08:00:00Z"));
        CorePrincipal ops = new CorePrincipal(UUID.randomUUID(), "ops-01", HumanRole.OPERATIONS_MANAGER, 1L, null);
        CorePrincipal fin = new CorePrincipal(UUID.randomUUID(), "fin-01", HumanRole.FINANCE_OFFICER, 1L, null);
        UUID cid = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        String over500 = "x".repeat(501);
        String over400 = "y".repeat(401);

        ReportingSettlementService rss = new ReportingSettlementService(store, clock, mock(BookingPaymentService.class));
        assertThatThrownBy(() -> rss.submitActualCost(ops, cid, id,
                new ReportingSettlementDtos.ActualCostSubmitRequest(1000L, over500, "ok", 1L)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> rss.verifyActualCost(fin, cid, id,
                new ReportingSettlementDtos.ActualCostVerifyRequest(1L, over500)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> rss.returnActualCost(fin, cid, id,
                new ReportingSettlementDtos.ActualCostReturnRequest(1L, over500)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> rss.recordSettlementPayment(fin, id,
                new ReportingSettlementDtos.SettlementPaymentRequest(UUID.randomUUID(), 1000L, LocalDate.of(2026, 12, 30), over500, null)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> rss.addSettlementAdjustment(fin, id,
                new ReportingSettlementDtos.SettlementAdjustmentRequest(1L, 1000L, over500)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));

        TripOperationsService tos = new TripOperationsService(store, mock(FleetAccess.class), clock,
                mock(OfflineSyncService.class));
        assertThatThrownBy(() -> tos.startCruise(ops, cid, new TripOpsDtos.LifecycleCommand(1L, over400)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> tos.completeCruise(ops, cid, new TripOpsDtos.LifecycleCommand(1L, over400)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> tos.reverseServiceUsage(ops, null, id,
                new TripOpsDtos.UsageReversalRequest(UUID.randomUUID(), over400)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void beG6_04_userFacingStringsHaveNoRawOpsOrTechnicalLeakage() throws Exception {
        String weatherSrc = Files.readString(Path.of("src/main/java/com/casms/coreiam/WeatherMonitoringService.java"));
        String voyageSrc = Files.readString(Path.of("src/main/java/com/casms/coreiam/VoyagePortOperationsService.java"));
        String itinSrc = Files.readString(Path.of("src/main/java/com/casms/coreiam/ItineraryService.java"));

        assertThat(weatherSrc).doesNotContain("PORT_ONLY_UNAVAILABLE:");
        assertThat(weatherSrc).doesNotContain("không tự kết luận SAFE/UNSAFE");
        assertThat(weatherSrc).doesNotContain("Cần OPS ");
        assertThat(voyageSrc).doesNotContain("để OPS kiểm chứng");
        assertThat(voyageSrc).doesNotContain("chuyển OPS xem xét");
        assertThat(voyageSrc).doesNotContain("cần OPS điều phối");
        assertThat(itinSrc).doesNotContain("chưa được remap/gỡ");
        assertThat(itinSrc).doesNotContain("saleCloseAt sau giờ khởi hành mới.");
        assertThat(itinSrc).doesNotContain("cruise_regulation(cruise_id, regulation_id, attached_by)");
    }
}
