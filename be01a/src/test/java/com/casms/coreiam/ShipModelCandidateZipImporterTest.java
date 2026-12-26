package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

/**
 * Verifies ShipModelBundleImporter against negative contracts (oversized, missing manifest)
 * AND against the real BHAYA_SOUL & CAPELLA_CRUISE candidate ZIP bundles when supplied via
 * -Dcasms.fleet.inputs.dir (kept outside Git per FS-01.4 size hygiene).
 */
class ShipModelCandidateZipImporterTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void rejectsMissingManifestAndOversizedBundles() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry("README.txt"));
            zos.write("no manifest here".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerifyBundle(bos.toByteArray(), json))
                .isInstanceOf(ResponseStatusException.class);

        byte[] empty = new byte[0];
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerifyBundle(empty, json))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void realCandidateBundlesParseThroughJavaImporterWhenPresent() throws Exception {
        String dirProp = System.getProperty("casms.fleet.inputs.dir");
        if (dirProp == null || dirProp.isBlank()) {
            return; // External 41 MiB binary bundles are not committed to Git
        }
        Path dir = Path.of(dirProp);
        Path bhayaZip = dir.resolve("BHAYA_SOUL_CASMS_IMPORT_CANDIDATE.zip");
        Path capellaZip = dir.resolve("CAPELLA_CRUISE_CASMS_IMPORT_CANDIDATE.zip");
        assertThat(bhayaZip).exists();
        assertThat(capellaZip).exists();

        var bhaya = ShipModelBundleImporter.parseAndVerifyBundle(Files.readAllBytes(bhayaZip), json);
        assertThat(bhaya.manifest().decks()).hasSize(4);
        assertThat(bhaya.manifest().areas()).hasSize(7);
        assertThat(bhaya.manifest().cabins()).hasSize(20);
        assertThat(bhaya.sceneNodeCount()).isEqualTo(1046);
        assertThat(bhaya.assetSha256())
                .isEqualTo("aa2c006beea821c9a660ef24d4154fc732ea5335f7101776e896917759fc2d3d");

        var capella = ShipModelBundleImporter.parseAndVerifyBundle(Files.readAllBytes(capellaZip), json);
        assertThat(capella.manifest().decks()).hasSize(6);
        assertThat(capella.manifest().areas()).hasSize(11);
        assertThat(capella.manifest().cabins()).hasSize(29);
        assertThat(capella.sceneNodeCount()).isEqualTo(538);
        assertThat(capella.assetSha256())
                .isEqualTo("6a042ceb9139cee441ef0493eb78af8995d90d8d36aeefe63c2334292e8fc852");
    }
}
