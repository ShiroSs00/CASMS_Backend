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
 * Hardened ZIP/GLB ship model bundle importer adapter (BE03 + H03-ASSET).
 * Extracts manifest.json and referenced binary GLB 2.0 asset from a ZIP archive,
 * computes real binary SHA-256 digests, validates GLB chunk bounds/alignment,
 * rejects external asset URIs, traverses reachable scene graph nodes from active scene
 * (rejecting cycles and duplicate/ambiguous node names), cross-checks manifest
 * decks/areas/cabins against reachable scene nodes, and delegates structural/geometry
 * validation to ShipManifestValidator.
 */
final class ShipModelBundleImporter {
    private static final int MAX_ENTRIES = 100;
    private static final long MAX_UNCOMPRESSED_BYTES = 64L * 1024 * 1024;
    private static final int GLB_MAGIC = 0x46546C67; // "glTF"
    private static final int GLB_VERSION_2 = 2;
    private static final int GLB_CHUNK_JSON = 0x4E4F534A; // "JSON"
    private static final int GLB_CHUNK_BIN = 0x004E4942; // "BIN\0"

    record VerifiedBundle(Manifest manifest, byte[] glbBytes, String assetReference,
                          String assetSha256, int sceneNodeCount) {}

    static Manifest parseAndVerify(byte[] zipBytes, ObjectMapper json) {
        return parseAndVerifyBundle(zipBytes, json).manifest();
    }

    static VerifiedBundle parseAndVerifyBundle(byte[] zipBytes, ObjectMapper json) {
        if (zipBytes == null || zipBytes.length == 0 || zipBytes.length > MAX_UNCOMPRESSED_BYTES) {
            throw error(BAD_REQUEST, "ZIP_EMPTY_OR_TOO_LARGE", "file",
                    "Bundle ZIP file is empty or exceeds the 64 MiB limit.");
        }
        Map<String, byte[]> entries = extractZip(zipBytes);
        byte[] manifestBytes = entries.get("manifest.json");
        if (manifestBytes == null || manifestBytes.length == 0) {
            throw error(BAD_REQUEST, "MANIFEST_MISSING", "manifest.json",
                    "Bundle ZIP must include a non-empty manifest.json at archive root.");
        }

        JsonNode rawTree;
        try {
            rawTree = json.readTree(manifestBytes);
        } catch (IOException ex) {
            throw error(BAD_REQUEST, "MANIFEST_INVALID_JSON", "manifest.json",
                    "manifest.json is not valid JSON.");
        }
        if (rawTree == null || !rawTree.isObject()) {
            throw error(BAD_REQUEST, "MANIFEST_INVALID_JSON", "manifest.json",
                    "manifest.json root must be a JSON object.");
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
            throw error(BAD_REQUEST, "GLB_MISSING_OR_INVALID", "assetReference",
                    "manifest.json must reference a .glb binary asset.");
        }
        String normalizedAssetRef = normalizePath(assetRef);
        byte[] glbBytes = entries.get(normalizedAssetRef);
        if (glbBytes == null || glbBytes.length < 20) {
            throw error(BAD_REQUEST, "GLB_MISSING_OR_INVALID", "assetReference",
                    "Referenced GLB asset is missing or truncated in ZIP bundle.");
        }

        // Compute real binary SHA-256 digest from GLB bytes and verify declared checksum if present
        String computedSha256 = sha256Hex(glbBytes);
        String declaredSha256 = textOrNull(mutable.get("assetSha256"));
        if (declaredSha256 != null) {
            if (!declaredSha256.matches("[a-fA-F0-9]{64}")
                    || !computedSha256.equalsIgnoreCase(declaredSha256)) {
                throw error(BAD_REQUEST, "GLB_SHA256_MISMATCH", "assetSha256",
                        "Declared assetSha256 does not match the GLB binary digest.");
            }
        }
        mutable.put("assetReference", normalizedAssetRef);
        mutable.put("assetSha256", computedSha256);

        Manifest parsed;
        try {
            parsed = json.treeToValue(mutable, Manifest.class);
        } catch (IOException ex) {
            throw error(BAD_REQUEST, "MANIFEST_INVALID_JSON", "manifest.json",
                    "manifest.json schema fields could not be parsed.");
        }
        Manifest validated = ShipManifestValidator.validate(parsed);

        // Parse real GLB 2.0 binary, validate chunk alignment/bounds and reachable scene graph nodes
        Set<String> reachableSceneNodes = extractReachableSceneNodeNames(glbBytes, json);
        for (ModelDeck deck : validated.decks()) {
            if (!reachableSceneNodes.contains(deck.code())) {
                throw error(BAD_REQUEST, "SCENE_NODE_UNREACHABLE", deck.code(),
                        "Deck node '" + deck.code() + "' is not reachable in the active GLB scene.");
            }
        }
        for (ModelArea area : validated.areas()) {
            if (!reachableSceneNodes.contains(area.code())) {
                throw error(BAD_REQUEST, "SCENE_NODE_UNREACHABLE", area.code(),
                        "Area node '" + area.code() + "' is not reachable in the active GLB scene.");
            }
        }
        for (ModelCabin cabin : validated.cabins()) {
            if (!reachableSceneNodes.contains(cabin.code())) {
                throw error(BAD_REQUEST, "SCENE_NODE_UNREACHABLE", cabin.code(),
                        "Cabin node '" + cabin.code() + "' is not reachable in the active GLB scene.");
            }
        }
        return new VerifiedBundle(validated, glbBytes, normalizedAssetRef, computedSha256, reachableSceneNodes.size());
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
                    throw error(BAD_REQUEST, "ZIP_TOO_MANY_ENTRIES", "file",
                            "Bundle ZIP exceeds the maximum of 100 entries.");
                }
                String path = normalizePath(entry.getName());
                if (entries.containsKey(path)) {
                    throw error(BAD_REQUEST, "ZIP_DUPLICATE_ENTRY", path,
                            "Bundle ZIP contains duplicate entry: " + path);
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalBytes += read;
                    if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                        throw error(BAD_REQUEST, "ZIP_EMPTY_OR_TOO_LARGE", "file",
                                "Uncompressed bundle ZIP exceeds 64 MiB limit.");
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

    private static Set<String> extractReachableSceneNodeNames(byte[] glbBytes, ObjectMapper json) {
        if (glbBytes.length < 20 || (glbBytes.length % 4) != 0) {
            throw error(BAD_REQUEST, "GLB_MISSING_OR_INVALID", "assetReference",
                    "GLB binary header is invalid or not 4-byte aligned.");
        }
        ByteBuffer buf = ByteBuffer.wrap(glbBytes).order(ByteOrder.LITTLE_ENDIAN);
        int magic = buf.getInt();
        int version = buf.getInt();
        int totalLength = buf.getInt();
        if (magic != GLB_MAGIC || version != GLB_VERSION_2 || totalLength != glbBytes.length) {
            throw error(BAD_REQUEST, "GLB_MISSING_OR_INVALID", "assetReference",
                    "GLB binary must be glTF 2.0 with valid length header.");
        }

        // Chunk 0 must be JSON, 4-byte aligned
        int jsonChunkLength = buf.getInt();
        int jsonChunkType = buf.getInt();
        if (jsonChunkType != GLB_CHUNK_JSON || jsonChunkLength <= 0
                || (jsonChunkLength % 4) != 0 || 20L + jsonChunkLength > glbBytes.length) {
            throw error(BAD_REQUEST);
        }
        byte[] jsonBytes = new byte[jsonChunkLength];
        buf.get(jsonBytes);

        // Validate optional remaining chunks (must be well-formed 4-byte aligned BIN or known chunks)
        int offset = 20 + jsonChunkLength;
        boolean seenBin = false;
        while (offset < glbBytes.length) {
            if (offset + 8 > glbBytes.length) {
                throw error(BAD_REQUEST);
            }
            int chunkLen = buf.getInt();
            int chunkType = buf.getInt();
            if (chunkLen < 0 || (chunkLen % 4) != 0 || (long) offset + 8L + chunkLen > glbBytes.length) {
                throw error(BAD_REQUEST);
            }
            if (chunkType == GLB_CHUNK_BIN) {
                if (seenBin) {
                    throw error(BAD_REQUEST);
                }
                seenBin = true;
            }
            buf.position(offset + 8 + chunkLen);
            offset += 8 + chunkLen;
        }

        JsonNode gltf;
        try {
            gltf = json.readTree(jsonBytes);
        } catch (IOException ex) {
            throw error(BAD_REQUEST);
        }
        if (gltf == null || !"2.0".equals(gltf.path("asset").path("version").asText())) {
            throw error(BAD_REQUEST);
        }

        // Reject external URIs on buffers/images (self-contained binary GLB only)
        rejectExternalUris(gltf.path("buffers"));
        rejectExternalUris(gltf.path("images"));

        JsonNode nodes = gltf.path("nodes");
        if (!nodes.isArray() || nodes.isEmpty()) {
            throw error(BAD_REQUEST);
        }

        // Determine root node indices from active scene (if scenes[] present, enforce real scene membership!)
        Set<Integer> reachableIndices = new HashSet<>();
        JsonNode scenes = gltf.path("scenes");
        if (scenes.isArray() && !scenes.isEmpty()) {
            int sceneIdx = gltf.has("scene") && gltf.get("scene").isInt() ? gltf.get("scene").asInt() : 0;
            if (sceneIdx < 0 || sceneIdx >= scenes.size()) {
                throw error(BAD_REQUEST);
            }
            JsonNode rootNodes = scenes.get(sceneIdx).path("nodes");
            if (!rootNodes.isArray() || rootNodes.isEmpty()) {
                throw error(BAD_REQUEST);
            }
            Set<Integer> visiting = new HashSet<>();
            for (JsonNode rootIdxNode : rootNodes) {
                if (!rootIdxNode.isInt()) {
                    throw error(BAD_REQUEST);
                }
                traverseSceneNode(rootIdxNode.asInt(), nodes, visiting, reachableIndices);
            }
        } else {
            // If a minimal GLB omits scenes[], reject when nodes exist without any scene definition
            throw error(BAD_REQUEST);
        }

        Set<String> names = new HashSet<>();
        for (int idx : reachableIndices) {
            JsonNode node = nodes.get(idx);
            String name = textOrNull(node.get("name"));
            if (name != null) {
                String normalized = name.trim().toUpperCase(Locale.ROOT);
                // Reject duplicate/ambiguous node names in reachable scene graph
                if (!names.add(normalized)) {
                    throw error(BAD_REQUEST);
                }
            }
        }
        if (names.isEmpty()) {
            throw error(BAD_REQUEST);
        }
        return names;
    }

    private static void traverseSceneNode(int index, JsonNode nodes, Set<Integer> visiting, Set<Integer> visited) {
        if (index < 0 || index >= nodes.size()) {
            throw error(BAD_REQUEST);
        }
        if (!visiting.add(index)) {
            throw error(BAD_REQUEST); // Cycle in GLB scene graph
        }
        if (visited.add(index)) {
            JsonNode children = nodes.get(index).path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    if (!child.isInt()) {
                        throw error(BAD_REQUEST);
                    }
                    traverseSceneNode(child.asInt(), nodes, visiting, visited);
                }
            }
        }
        visiting.remove(index);
    }

    private static void rejectExternalUris(JsonNode array) {
        if (!array.isArray()) return;
        for (JsonNode item : array) {
            String uri = textOrNull(item.get("uri"));
            if (uri != null) {
                throw error(BAD_REQUEST);
            }
        }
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
