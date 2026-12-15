package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetDtos.*;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

/**
 * Hardened ZIP/GLB ship model bundle importer adapter for BE03.
 * Extracts manifest.json and referenced binary GLB asset(s) from a ZIP archive,
 * computes real binary SHA-256 digests, parses GLB 2.0 JSON chunks, cross-checks
 * scene node names against manifest decks/areas/cabins, and delegates structural
 * and geometry validation to ShipManifestValidator.
 */
final class ShipModelBundleImporter {
    private static final int MAX_ENTRIES = 100;
    private static final long MAX_UNCOMPRESSED_BYTES = 64L * 1024 * 1024;
    private static final int GLB_MAGIC = 0x46546C67; // "glTF"
    private static final int GLB_VERSION_2 = 2;
    private static final int GLB_CHUNK_JSON = 0x4E4F534A; // "JSON"

    static Manifest parseAndVerify(byte[] zipBytes, ObjectMapper json) {
        if (zipBytes == null || zipBytes.length == 0 || zipBytes.length > MAX_UNCOMPRESSED_BYTES) {
            throw error(BAD_REQUEST);
        }
        Map<String, byte[]> entries = extractZip(zipBytes);
        byte[] manifestBytes = entries.get("manifest.json");
        if (manifestBytes == null || manifestBytes.length == 0) {
            throw error(BAD_REQUEST);
        }

        JsonNode rawTree;
        try {
            rawTree = json.readTree(manifestBytes);
        } catch (IOException ex) {
            throw error(BAD_REQUEST);
        }
        if (rawTree == null || !rawTree.isObject()) {
            throw error(BAD_REQUEST);
        }

        ObjectNode mutable = rawTree.deepCopy();
        // Support legacy manifest layout where assets.full specifies the GLB path
        String assetRef = textOrNull(mutable.get("assetReference"));
        if (assetRef == null && mutable.has("assets") && mutable.get("assets").isObject()) {
            assetRef = textOrNull(mutable.get("assets").get("full"));
            if (assetRef != null) {
                mutable.put("assetReference", assetRef);
            }
            mutable.remove("assets");
        }
        if (assetRef == null || !assetRef.toLowerCase(Locale.ROOT).endsWith(".glb")) {
            throw error(BAD_REQUEST);
        }
        String normalizedAssetRef = normalizePath(assetRef);
        byte[] glbBytes = entries.get(normalizedAssetRef);
        if (glbBytes == null || glbBytes.length < 20) {
            throw error(BAD_REQUEST);
        }

        // Compute real binary SHA-256 digest from GLB bytes and verify declared checksum if present
        String computedSha256 = sha256Hex(glbBytes);
        String declaredSha256 = textOrNull(mutable.get("assetSha256"));
        if (declaredSha256 != null) {
            if (!declaredSha256.matches("[a-fA-F0-9]{64}")
                    || !computedSha256.equalsIgnoreCase(declaredSha256)) {
                throw error(BAD_REQUEST);
            }
        }
        mutable.put("assetReference", normalizedAssetRef);
        mutable.put("assetSha256", computedSha256);

        Manifest parsed;
        try {
            parsed = json.treeToValue(mutable, Manifest.class);
        } catch (IOException ex) {
            throw error(BAD_REQUEST);
        }
        Manifest validated = ShipManifestValidator.validate(parsed);

        // Parse real GLB 2.0 binary and cross-check scene nodes against manifest decks/areas/cabins
        Set<String> glbNodeNames = extractGlbSceneNodeNames(glbBytes, json);
        for (ModelDeck deck : validated.decks()) {
            if (!glbNodeNames.contains(deck.code())) {
                throw error(BAD_REQUEST);
            }
        }
        for (ModelArea area : validated.areas()) {
            if (!glbNodeNames.contains(area.code())) {
                throw error(BAD_REQUEST);
            }
        }
        for (ModelCabin cabin : validated.cabins()) {
            if (!glbNodeNames.contains(cabin.code())) {
                throw error(BAD_REQUEST);
            }
        }
        return validated;
    }

    private static Map<String, byte[]> extractZip(byte[] zipBytes) {
        Map<String, byte[]> entries = new HashMap<>();
        long totalBytes = 0L;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                if (entries.size() >= MAX_ENTRIES) {
                    throw error(BAD_REQUEST);
                }
                String path = normalizePath(entry.getName());
                if (entries.containsKey(path)) {
                    throw error(BAD_REQUEST);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalBytes += read;
                    if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                        throw error(BAD_REQUEST);
                    }
                    out.write(buffer, 0, read);
                }
                entries.put(path, out.toByteArray());
                zis.closeEntry();
            }
        } catch (IOException ex) {
            throw error(BAD_REQUEST);
        }
        if (entries.isEmpty()) {
            throw error(BAD_REQUEST);
        }
        return entries;
    }

    private static Set<String> extractGlbSceneNodeNames(byte[] glbBytes, ObjectMapper json) {
        if (glbBytes.length < 20) {
            throw error(BAD_REQUEST);
        }
        ByteBuffer buf = ByteBuffer.wrap(glbBytes).order(ByteOrder.LITTLE_ENDIAN);
        int magic = buf.getInt();
        int version = buf.getInt();
        int totalLength = buf.getInt();
        if (magic != GLB_MAGIC || version != GLB_VERSION_2 || totalLength != glbBytes.length) {
            throw error(BAD_REQUEST);
        }
        int chunkLength = buf.getInt();
        int chunkType = buf.getInt();
        if (chunkType != GLB_CHUNK_JSON || chunkLength <= 0 || 20L + chunkLength > glbBytes.length) {
            throw error(BAD_REQUEST);
        }
        byte[] jsonBytes = new byte[chunkLength];
        buf.get(jsonBytes);
        JsonNode gltf;
        try {
            gltf = json.readTree(jsonBytes);
        } catch (IOException ex) {
            throw error(BAD_REQUEST);
        }
        if (gltf == null || !"2.0".equals(gltf.path("asset").path("version").asText())) {
            throw error(BAD_REQUEST);
        }
        JsonNode nodes = gltf.path("nodes");
        if (!nodes.isArray() || nodes.isEmpty()) {
            throw error(BAD_REQUEST);
        }
        Set<String> names = new HashSet<>();
        for (JsonNode node : nodes) {
            String name = textOrNull(node.get("name"));
            if (name != null) {
                names.add(name.trim().toUpperCase(Locale.ROOT));
            }
        }
        return names;
    }

    private static String normalizePath(String raw) {
        if (raw == null || raw.isBlank() || raw.contains("\\") || raw.startsWith("/")
                || raw.endsWith("/") || raw.contains("..") || raw.contains("//")) {
            throw error(BAD_REQUEST);
        }
        String trimmed = raw.trim();
        if (!trimmed.matches("[A-Za-z0-9][A-Za-z0-9._/-]*")) {
            throw error(BAD_REQUEST);
        }
        return trimmed;
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isTextual()) {
            return null;
        }
        String value = node.asText().trim();
        return value.isEmpty() ? null : value;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private ShipModelBundleImporter() {}
}
