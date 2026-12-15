package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class ShipManifestValidatorTest {
    private static final List<BigDecimal> AFFINE = List.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1)
        .stream().map(BigDecimal::valueOf).toList();

    @Test
    void preservesAffineGeometryInNormalizedManifest() {
        var geometry = new FleetDtos.Geometry(AFFINE, null, null);
        var valid = ShipManifestValidator.validate(input(List.of(area("ROOM", "D1", null, geometry)), 1));
        assertThat(valid.areas().get(0).geometry().worldMatrix()).containsExactlyElementsOf(AFFINE);
        assertThat(valid.capacity()).isEqualTo(80);
    }

    @Test
    void rejectsUnrecognizedSchemaVersion() {
        assertThatThrownBy(() -> ShipManifestValidator.validate(input(List.of(
            area("ROOM", "D1", null, new FleetDtos.Geometry(AFFINE, null, null))), 99)))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rejectsDanglingDeckAndParentCycle() {
        var geometry = new FleetDtos.Geometry(AFFINE, null, null);
        assertThatThrownBy(() -> ShipManifestValidator.validate(input(List.of(
            area("ROOM", "MISSING", null, geometry)), 1))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ShipManifestValidator.validate(input(List.of(
            area("ROOM", "D1", "HALL", geometry), area("HALL", "D1", "ROOM", geometry)), 1)))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rejectsMalformedAndNonAffineTransform() {
        assertThatThrownBy(() -> ShipManifestValidator.validate(input(List.of(area("ROOM", "D1", null,
            new FleetDtos.Geometry(AFFINE.subList(0, 15), null, null))), 1)))
            .isInstanceOf(ResponseStatusException.class);
        var perspective = new java.util.ArrayList<>(AFFINE);
        perspective.set(3, BigDecimal.ONE);
        assertThatThrownBy(() -> ShipManifestValidator.validate(input(List.of(area("ROOM", "D1", null,
            new FleetDtos.Geometry(perspective, null, null))), 1))).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void parsesZipGlbBundleComputesBinarySha256AndVerifiesSceneNodes() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        byte[] glb = buildGlb(List.of("D1", "ROOM", "C101"));
        String expectedSha = sha256(glb);
        var manifest = Map.<String, Object>ofEntries(
            Map.entry("schemaVersion", 1),
            Map.entry("lengthMeters", 80),
            Map.entry("beamMeters", 15),
            Map.entry("capacity", 80),
            Map.entry("coordinateSystem", "MODEL_LOCAL"),
            Map.entry("coordinateUnit", "metre"),
            Map.entry("modelUnitsPerMeter", 1),
            Map.entry("assets", Map.of("full", "models/ship.glb")),
            Map.entry("decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1))),
            Map.entry("areas", List.of(Map.of("code", "ROOM", "deckCode", "D1", "name", "Room", "areaType", "ACTIVITY_SPACE",
                "capacity", 25, "geometry", Map.of("worldMatrix", AFFINE)))),
            Map.entry("cabins", List.of(Map.of("code", "C101", "deckCode", "D1", "name", "Cabin 101",
                "geometry", Map.of("worldMatrix", AFFINE))))
        );
        byte[] zip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", glb));
        var verified = ShipModelBundleImporter.parseAndVerify(zip, json);
        assertThat(verified.assetReference()).isEqualTo("models/ship.glb");
        assertThat(verified.assetSha256()).isEqualTo(expectedSha);

        // Tampered declared checksum must be rejected
        var tampered = new java.util.LinkedHashMap<>(manifest);
        tampered.put("assetSha256", "0".repeat(64));
        byte[] badShaZip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(tampered), "models/ship.glb", glb));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(badShaZip, json))
            .isInstanceOf(ResponseStatusException.class);

        // Missing scene node in GLB must be rejected
        byte[] incompleteGlb = buildGlb(List.of("D1", "ROOM"));
        byte[] missingNodeZip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", incompleteGlb));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(missingNodeZip, json))
            .isInstanceOf(ResponseStatusException.class);

        // Invalid GLB binary header must be rejected
        byte[] badGlbZip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", "NOT_A_GLB_BINARY_HEADER_12345".getBytes()));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(badGlbZip, json))
            .isInstanceOf(ResponseStatusException.class);

        // Path traversal entry in ZIP must be rejected
        byte[] traversalZip = buildZip(Map.of("../evil.json", "{}".getBytes(), "manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", glb));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(traversalZip, json))
            .isInstanceOf(ResponseStatusException.class);

        // Unattached node not reachable from active scene must be rejected
        byte[] unattachedGlb = buildRawGlb(Map.of(
            "asset", Map.of("version", "2.0"),
            "scene", 0,
            "scenes", List.of(Map.of("nodes", List.of(0, 1))),
            "nodes", List.of(Map.of("name", "D1"), Map.of("name", "ROOM"), Map.of("name", "C101"))
        ));
        byte[] unattachedZip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", unattachedGlb));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(unattachedZip, json))
            .isInstanceOf(ResponseStatusException.class);

        // Duplicate scene node name must be rejected
        byte[] dupGlb = buildGlb(List.of("D1", "ROOM", "C101", "ROOM"));
        byte[] dupZip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", dupGlb));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(dupZip, json))
            .isInstanceOf(ResponseStatusException.class);

        // External buffer URI must be rejected
        byte[] extUriGlb = buildRawGlb(Map.of(
            "asset", Map.of("version", "2.0"),
            "scene", 0,
            "scenes", List.of(Map.of("nodes", List.of(0, 1, 2))),
            "nodes", List.of(Map.of("name", "D1"), Map.of("name", "ROOM"), Map.of("name", "C101")),
            "buffers", List.of(Map.of("uri", "https://evil.example/mesh.bin", "byteLength", 4))
        ));
        byte[] extUriZip = buildZip(Map.of("manifest.json", json.writeValueAsBytes(manifest), "models/ship.glb", extUriGlb));
        assertThatThrownBy(() -> ShipModelBundleImporter.parseAndVerify(extUriZip, json))
            .isInstanceOf(ResponseStatusException.class);
    }

    static byte[] buildGlb(List<String> nodeNames) throws Exception {
        var nodes = nodeNames.stream().map(n -> Map.of("name", n)).toList();
        var rootIndices = java.util.stream.IntStream.range(0, nodeNames.size()).boxed().toList();
        return buildRawGlb(Map.of(
            "asset", Map.of("version", "2.0"),
            "scene", 0,
            "scenes", List.of(Map.of("nodes", rootIndices)),
            "nodes", nodes
        ));
    }

    static byte[] buildRawGlb(Map<String, Object> gltfDoc) throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        byte[] rawJson = json.writeValueAsBytes(gltfDoc);
        int pad = (4 - (rawJson.length % 4)) % 4;
        byte[] paddedJson = new byte[rawJson.length + pad];
        System.arraycopy(rawJson, 0, paddedJson, 0, rawJson.length);
        for (int i = rawJson.length; i < paddedJson.length; i++) paddedJson[i] = 0x20;
        int totalLength = 12 + 8 + paddedJson.length;
        var buf = java.nio.ByteBuffer.allocate(totalLength).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0x46546C67); // glTF
        buf.putInt(2);
        buf.putInt(totalLength);
        buf.putInt(paddedJson.length);
        buf.putInt(0x4E4F534A); // JSON
        buf.put(paddedJson);
        return buf.array();
    }

    static byte[] buildZip(Map<String, byte[]> files) throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        try (var zos = new java.util.zip.ZipOutputStream(out)) {
            for (var e : files.entrySet()) {
                zos.putNextEntry(new java.util.zip.ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private FleetDtos.Manifest input(List<FleetDtos.ModelArea> areas, int schemaVersion) {
        return new FleetDtos.Manifest(schemaVersion, null, BigDecimal.valueOf(80), BigDecimal.valueOf(15), null,
            80, "MODEL_LOCAL", "model_unit", BigDecimal.ONE, null, null,
            List.of(new FleetDtos.ModelDeck("D1", "Deck", 1)), areas, List.of());
    }

    private FleetDtos.ModelArea area(String code, String deck, String parent, FleetDtos.Geometry geometry) {
        return new FleetDtos.ModelArea(code, deck, code, FleetDtos.AreaType.ACTIVITY_SPACE, 25, parent, geometry);
    }
}
