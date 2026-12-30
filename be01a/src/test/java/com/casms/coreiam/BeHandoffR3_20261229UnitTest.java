package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import static org.assertj.core.api.Assertions.assertThat;

class BeHandoffR3_20261229UnitTest {

    @Test
    void beR3_05_openApiDocumentsGetPosDeviceOfferingScope() throws Exception {
        Path openApi = Path.of("docs/BE03_OPENAPI.json");
        assertThat(openApi).exists();
        JsonNode root = new ObjectMapper().readTree(Files.readString(openApi));
        JsonNode path = root.path("paths").path("/api/ships/{shipId}/pos-devices/{deviceId}/offering-scope");
        assertThat(path.has("get")).isTrue();
        assertThat(path.has("put")).isTrue();
    }

    @Test
    void beR3_06_corsExposesDateHeaderForClientClockSkewDetection() {
        CoreSecurity sec = new CoreSecurity();
        UrlBasedCorsConfigurationSource source = (UrlBasedCorsConfigurationSource)
                sec.corsConfigurationSource(new MockEnvironment(), "https://ocevie.vercel.app");
        CorsConfiguration cfg = source.getCorsConfigurations().get("/api/**");
        assertThat(cfg).isNotNull();
        assertThat(cfg.getExposedHeaders()).contains("Date", "ETag", "X-Cruise-Revision");
    }

    @Test
    void beR3_07_identityAndAdminUserSummaryCarryFleetCapabilities() {
        UUID id = UUID.randomUUID();
        var identity = new CoreApi.Identity(id, "ops", HumanRole.OPERATIONS_MANAGER, null,
                List.of("SHIP_PROVISION", "SHIP_MANAGER_ASSIGN"));
        assertThat(identity.fleetCapabilities()).containsExactly("SHIP_PROVISION", "SHIP_MANAGER_ASSIGN");

        var legacyIdentity = new CoreApi.Identity(id, "admin", HumanRole.ADMIN, null);
        assertThat(legacyIdentity.fleetCapabilities()).isEmpty();

        var summary = new AccountService.AdminUserSummary(id, "ops", HumanRole.OPERATIONS_MANAGER,
                "ACTIVE", null, null, 0, 1, "ops@ocevie.vn", List.of("SHIP_PROVISION"));
        assertThat(summary.fleetCapabilities()).containsExactly("SHIP_PROVISION");
    }

    @Test
    void beR3_17_cruiseCostViewCarriesReturnReasonAndReturnedAt() {
        Instant now = Instant.now();
        var view = new CruiseDtos.CruiseCostView(
                UUID.randomUUID(), CruiseDtos.CostGroup.OPERATION, CruiseDtos.CostType.FUEL, "Fuel",
                1000L, 1200L, null, "RETURNED", 2L, "Thiếu hóa đơn VAT", now);
        assertThat(view.returnReason()).isEqualTo("Thiếu hóa đơn VAT");
        assertThat(view.returnedAt()).isEqualTo(now);
    }

    @Test
    void beR3_18_assignmentCarriesManagerUsernameAndCabinMarkerCarriesModelCabinCode() {
        var assignment = new FleetDtos.Assignment(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.now(), Instant.now(), null, "ACTIVE", "Initial", null, "ship.ocv01");
        assertThat(assignment.managerUsername()).isEqualTo("ship.ocv01");

        var marker = new PassengerWorkspaceDtos.ShipMapCabinMarker(
                UUID.randomUUID(), "Guest A", "101", "Deluxe", "D1", false, "CABIN_D1_101");
        assertThat(marker.modelCabinCode()).isEqualTo("CABIN_D1_101");
    }

    @Test
    void bugBe05_and_beOpt01To03_dtoExtensionsCarryStatusMetadataAndLabels() {
        var port = new FleetDtos.Port(
                UUID.randomUUID(), "HL-TC", "Tuần Châu", "VN",
                "ACTIVE", "PORT", true, true,
                new java.math.BigDecimal("20.92"), new java.math.BigDecimal("107.01"));
        assertThat(port.status()).isEqualTo("ACTIVE");
        assertThat(port.hasCoordinates()).isTrue();
        assertThat(port.shoreAccessConfirmed()).isTrue();

        var cost = new CruiseDtos.CruiseCostView(
                UUID.randomUUID(), CruiseDtos.CostGroup.OPERATION, CruiseDtos.CostType.FUEL, "Fuel",
                1000L, 1200L, null, "RETURNED", 2L, "Thiếu hóa đơn", Instant.now(), "INV-2026-01");
        assertThat(cost.evidenceRef()).isEqualTo("INV-2026-01");

        var ver = new ReportingSettlementDtos.CruiseCostVerificationView(
                UUID.randomUUID(), UUID.randomUUID(), "OPERATION", "FUEL", "Fuel",
                1000L, 1200L, "SUBMITTED", "INV-01", UUID.randomUUID(), Instant.now(),
                null, null, null, 1L, "OV-2701-0211", "Hành trình Vịnh Hạ Long");
        assertThat(ver.cruiseCode()).isEqualTo("OV-2701-0211");
        assertThat(ver.cruiseTitle()).isEqualTo("Hành trình Vịnh Hạ Long");

        CoreApiErrors errors = new CoreApiErrors();
        var dupCode = errors.conflict(new org.springframework.dao.DataIntegrityViolationException(
                "dup", new RuntimeException("duplicate key value violates unique constraint \"cruise_template_code_key\"")));
        assertThat(dupCode.getStatusCode().value()).isEqualTo(409);
        assertThat(dupCode.getBody()).containsEntry("code", "TEMPLATE_CODE_EXISTS");

        var badSnap = errors.conflict(new org.springframework.dao.DataIntegrityViolationException(
                "chk", new RuntimeException("new row violates check constraint \"cruise_template_itinerary_snapshot_check\"")));
        assertThat(badSnap.getStatusCode().value()).isEqualTo(400);
        assertThat(badSnap.getBody()).containsEntry("code", "INVALID_ITINERARY_SNAPSHOT");
    }
}
