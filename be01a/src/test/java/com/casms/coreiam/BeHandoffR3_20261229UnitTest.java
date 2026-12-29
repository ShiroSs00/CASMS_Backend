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
}
