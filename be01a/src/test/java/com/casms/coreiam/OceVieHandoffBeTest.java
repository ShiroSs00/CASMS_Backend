package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OceVieHandoffBeTest {
    private final ObjectMapper json = new ObjectMapper();
    private final CoreApiErrors errors = new CoreApiErrors();

    @Test
    void beH03_bundleImporterReturnsStructuredCodes() throws Exception {
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerifyBundle(new byte[0], json))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> {
                    var v = (CatalogRuleViolation) ex;
                    assertThat(v.getStatusCode().value()).isEqualTo(400);
                    assertThat(v.code()).isEqualTo("ZIP_EMPTY_OR_TOO_LARGE");
                });

        byte[] missingManifest = zipOf(Map.of("other.txt", "hello".getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerifyBundle(missingManifest, json))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> assertThat(((CatalogRuleViolation) ex).code()).isEqualTo("MANIFEST_MISSING"));

        byte[] badJson = zipOf(Map.of("manifest.json", "{not-json".getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerifyBundle(badJson, json))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> assertThat(((CatalogRuleViolation) ex).code()).isEqualTo("MANIFEST_INVALID_JSON"));

        byte[] missingGlb = zipOf(Map.of("manifest.json", "{\"assetReference\":\"ship.glb\"}".getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerifyBundle(missingGlb, json))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> assertThat(((CatalogRuleViolation) ex).code()).isEqualTo("GLB_MISSING_OR_INVALID"));
    }

    @Test
    void beH03_coreApiErrorsMapsCatalogViolationsAndUniqueConstraints() {
        var menuViolation = CatalogStore.error(HttpStatus.CONFLICT, "MENU_EFFECTIVE_WINDOW_NOT_CURRENT",
                "effectiveFrom", "Window not current", Map.of("serverToday", "2026-12-25"));
        var res = errors.catalogRule(menuViolation);
        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody())
                .containsEntry("code", "MENU_EFFECTIVE_WINDOW_NOT_CURRENT")
                .containsEntry("field", "effectiveFrom")
                .containsEntry("serverToday", "2026-12-25");

        var regConflict = errors.conflict(new DataIntegrityViolationException("duplicate",
                new RuntimeException("duplicate key value violates unique constraint \"ship_registration_country_registration_number_key\"")));
        assertThat(regConflict.getStatusCode().value()).isEqualTo(409);
        assertThat(regConflict.getBody())
                .containsEntry("code", "REGISTRATION_NUMBER_ALREADY_EXISTS")
                .containsEntry("field", "registrationNumber");

        var teamConflict = errors.conflict(new DataIntegrityViolationException("duplicate",
                new RuntimeException("duplicate key value violates unique constraint \"supplier_team_supplier_id_code_version_key\"")));
        assertThat(teamConflict.getBody())
                .containsEntry("code", "TEAM_CODE_ALREADY_EXISTS")
                .containsEntry("field", "code");
    }

    @Test
    void beH05_shipRegistrationAndCountryValidation() {
        assertThat(FleetAccess.registrationNumber("vn-1234")).isEqualTo("VN-1234");
        assertThat(FleetAccess.country("vn")).isEqualTo("VN");

        assertThatThrownBy(() -> FleetAccess.registrationNumber("A"))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> {
                    var v = (CatalogRuleViolation) ex;
                    assertThat(v.getStatusCode().value()).isEqualTo(400);
                    assertThat(v.code()).isEqualTo("INVALID_REGISTRATION_NUMBER");
                    assertThat(v.field()).isEqualTo("registrationNumber");
                });

        assertThatThrownBy(() -> FleetAccess.country("ZZ"))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> {
                    var v = (CatalogRuleViolation) ex;
                    assertThat(v.getStatusCode().value()).isEqualTo(400);
                    assertThat(v.code()).isEqualTo("INVALID_REGISTRATION_COUNTRY");
                    assertThat(v.field()).isEqualTo("registrationCountry");
                });
    }

    @Test
    void beH06_vietnameseAccentFoldingMatchesUnaccentedQueries() {
        assertThat(CatalogStore.foldVietnamese("Vịnh Hạ Long")).contains(CatalogStore.foldVietnamese("ha long"));
        assertThat(CatalogStore.foldVietnamese("Cảng Tuần Châu")).contains(CatalogStore.foldVietnamese("tuan chau"));
        assertThat(CatalogStore.foldVietnamese("Đà Nẵng")).contains(CatalogStore.foldVietnamese("da nang"));
    }

    @Test
    void beH07_publicAvailableCabinCarriesDeckMetadata() {
        var cabin = new CruiseDtos.PublicAvailableCabin(
                UUID.randomUUID(), UUID.randomUUID(), "SUITE", "Royal Suite", "S-201",
                1, 2, 12_000_000L, true, "DECK-2", "Boong 2");
        assertThat(cabin.deckCode()).isEqualTo("DECK-2");
        assertThat(cabin.deckName()).isEqualTo("Boong 2");
    }

    @Test
    void iam04_emailValidationMaskingAndInvitationContract() {
        assertThat(AccountService.normalizeOptionalEmail(null)).isNull();
        assertThat(AccountService.normalizeOptionalEmail("   ")).isNull();
        assertThat(AccountService.normalizeOptionalEmail("  Minh.Nguyen@OceVie.VN ")).isEqualTo("minh.nguyen@ocevie.vn");
        assertThat(AccountService.maskEmail("minh.nguyen@ocevie.vn")).isEqualTo("m***@ocevie.vn");
        assertThat(AccountService.isValidEmailFormat("ops.minh@ocevie.vn")).isTrue();
        assertThat(AccountService.isValidEmailFormat("ops.minh")).isFalse();

        assertThatThrownBy(() -> AccountService.normalizeOptionalEmail("not-an-email"))
                .isInstanceOf(CatalogRuleViolation.class)
                .satisfies(ex -> {
                    var v = (CatalogRuleViolation) ex;
                    assertThat(v.getStatusCode().value()).isEqualTo(400);
                    assertThat(v.code()).isEqualTo("INVALID_EMAIL");
                    assertThat(v.field()).isEqualTo("email");
                });

        var inv = new AccountService.Invitation(UUID.randomUUID(), "tok123", java.time.Instant.now(),
                "SENT", "m***@ocevie.vn");
        assertThat(inv.emailDeliveryStatus()).isEqualTo("SENT");
        assertThat(inv.recipientEmailMasked()).isEqualTo("m***@ocevie.vn");
    }

    private static byte[] zipOf(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (var e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }
}
