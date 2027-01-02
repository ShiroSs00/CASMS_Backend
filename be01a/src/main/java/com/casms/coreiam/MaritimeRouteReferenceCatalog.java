package com.casms.coreiam;

import com.casms.coreiam.MaritimeRouteNetworkEngine.LatLon;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * ROUTE-DATA-03: Deterministic, checksum-verified, read-only loader for the canonical
 * OSM-VN-bbb05050d16ee708-WATERGRID-V2 coastal route reference dataset (174 directed pairs,
 * 104 water-grid geometry estimates, 42 NO_WATER_GRAPH_PATH, 14 ENDPOINT_SNAP_TOO_FAR,
 * 14 RESTRICTED_PASSENGER_ENDPOINT; 0 verified, 0 approved, 0 auto-confirmed).
 *
 * Source attribution (ODbL 1.0): (c) OpenStreetMap contributors; extract by Geofabrik.
 * Not a nautical chart, not approved for navigation, never mutates casms_core tables.
 */
@Component
class MaritimeRouteReferenceCatalog {
    static final String CANONICAL_VERSION = "OSM-VN-bbb05050d16ee708-WATERGRID-V2";
    static final String RESOURCE_BASE = "route-reference/" + CANONICAL_VERSION + "/";
    static final String LICENSE = "ODbL-1.0";
    static final String ATTRIBUTION = "© OpenStreetMap contributors; extract by Geofabrik.";

    record ReferenceCandidate(
            String cluster,
            String originCode,
            String destinationCode,
            int legacyCount,
            BigDecimal legacyDistanceNm,
            String legacySource,
            BigDecimal catalogGeodesicReferenceNm,
            String estimateStatus, // WATER_GEOMETRY_ESTIMATE, NO_WATER_GRAPH_PATH, ENDPOINT_SNAP_TOO_FAR, RESTRICTED_PASSENGER_ENDPOINT
            BigDecimal estimatedWaterPathNm,
            BigDecimal coarse100mEstimateNm,
            BigDecimal gridDifferencePct,
            BigDecimal originSnapMeters,
            BigDecimal destinationSnapMeters,
            BigDecimal mappedLandClearanceMeters,
            BigDecimal studyBoundaryClearanceMeters,
            String routeCandidateId,
            int geometryVertices,
            String networkVersion,
            String quality,
            String draftDepthClearance,
            String directionality,
            boolean approvedForNavigation,
            boolean eligibleForAutoConfirmation,
            String reason,
            String resolutionSensitivity,
            List<LatLon> geometry
    ) {}

    record LoadedSnapshot(
            String version,
            Map<String, String> verifiedSha256ByFile,
            Map<String, Integer> countsByEstimateStatus,
            Map<String, Integer> countsByResolutionSensitivity,
            int newEstimatesWithoutLegacyCount,
            Map<String, ReferenceCandidate> byDirectedPair
    ) {}

    private record ParsedGeometry(
            String originCode,
            String destinationCode,
            List<LatLon> points
    ) {}

    private static final java.util.Set<String> ALLOWED_SENSITIVITIES = java.util.Set.of(
            "GRID_DELTA_LE_10_PERCENT",
            "GRID_DELTA_GT_10_PERCENT",
            "COARSER_GRID_NO_PATH");

    private final LoadedSnapshot snapshot;

    MaritimeRouteReferenceCatalog(ObjectMapper json) {
        this.snapshot = loadFromClasspath(json);
    }

    String activeVersion() {
        return snapshot.version();
    }

    Map<String, Integer> countsByEstimateStatus() {
        return snapshot.countsByEstimateStatus();
    }

    Map<String, Integer> countsByResolutionSensitivity() {
        return snapshot.countsByResolutionSensitivity();
    }

    int newEstimatesWithoutLegacyCount() {
        return snapshot.newEstimatesWithoutLegacyCount();
    }

    Map<String, String> verifiedSha256ByFile() {
        return snapshot.verifiedSha256ByFile();
    }

    int totalPairs() {
        return snapshot.byDirectedPair().size();
    }

    Optional<ReferenceCandidate> findByPortCodes(String originCode, String destinationCode) {
        if (originCode == null || destinationCode == null) return Optional.empty();
        return Optional.ofNullable(snapshot.byDirectedPair().get(pairKey(originCode, destinationCode)));
    }

    static String pairKey(String originCode, String destinationCode) {
        return originCode.trim().toUpperCase() + ">" + destinationCode.trim().toUpperCase();
    }

    private static LoadedSnapshot loadFromClasspath(ObjectMapper json) {
        byte[] sumsBytes = readClasspathBytes(RESOURCE_BASE + "SHA256SUMS.txt");
        byte[] csvBytes = readClasspathBytes(RESOURCE_BASE + "ROUTE_CANDIDATE_MATRIX_174.csv");
        byte[] geoBytes = readClasspathBytes(RESOURCE_BASE + "ROUTE_CANDIDATE_GEOMETRIES.geojson");
        byte[] summaryBytes = readClasspathBytes(RESOURCE_BASE + "ROUTE_BUILD_SUMMARY.json");
        return loadFromBytes(json, sumsBytes, csvBytes, geoBytes, summaryBytes);
    }

    static LoadedSnapshot loadFromBytes(
            ObjectMapper json, byte[] sumsBytes, byte[] csvBytes, byte[] geoBytes, byte[] summaryBytes) {
        Map<String, String> expectedHashes = parseSha256Sums(new String(sumsBytes, StandardCharsets.UTF_8));
        Map<String, String> verified = new LinkedHashMap<>();
        verifyHash("ROUTE_CANDIDATE_MATRIX_174.csv", csvBytes, expectedHashes, verified);
        verifyHash("ROUTE_CANDIDATE_GEOMETRIES.geojson", geoBytes, expectedHashes, verified);
        verifyHash("ROUTE_BUILD_SUMMARY.json", summaryBytes, expectedHashes, verified);

        try {
            JsonNode summary = json.readTree(summaryBytes);
            String version = summary.path("version").asText("");
            if (version.isBlank()) {
                throw new IllegalStateException("Missing version in ROUTE_BUILD_SUMMARY.json");
            }
            if (summary.path("verified_maritime_distance_count").asInt(-1) != 0
                    || summary.path("approved_for_navigation_count").asInt(-1) != 0) {
                throw new IllegalStateException("Reference dataset must never claim verified/approved routes.");
            }

            // 1. Parse geometries keyed by route_candidate_id
            JsonNode geoRoot = json.readTree(geoBytes);
            Map<String, ParsedGeometry> geometriesById = new LinkedHashMap<>();
            for (JsonNode feat : geoRoot.path("features")) {
                JsonNode props = feat.path("properties");
                String cid = props.path("route_candidate_id").asText("");
                if (cid.isBlank() || geometriesById.containsKey(cid)) {
                    throw new IllegalStateException("Missing or duplicate route_candidate_id in GeoJSON: " + cid);
                }
                if (props.path("approved_for_navigation").asBoolean(false)
                        || props.path("eligible_for_auto_confirmation").asBoolean(false)) {
                    throw new IllegalStateException("GeoJSON feature cannot be auto-confirmed or approved: " + cid);
                }
                if (!version.equals(props.path("network_version").asText(""))) {
                    throw new IllegalStateException("GeoJSON network_version mismatch for " + cid);
                }
                String geoOrigin = props.path("origin_code").asText("");
                String geoDest = props.path("destination_code").asText("");
                if (geoOrigin.isBlank() || geoDest.isBlank()) {
                    throw new IllegalStateException("GeoJSON feature missing origin_code/destination_code: " + cid);
                }
                JsonNode coords = feat.path("geometry").path("coordinates");
                if (!coords.isArray() || coords.size() < 2) {
                    throw new IllegalStateException("Invalid LineString coordinates for " + cid);
                }
                List<LatLon> pts = new ArrayList<>(coords.size());
                for (JsonNode pt : coords) {
                    double lon = pt.get(0).asDouble();
                    double lat = pt.get(1).asDouble();
                    pts.add(new LatLon(lat, lon));
                }
                geometriesById.put(cid, new ParsedGeometry(geoOrigin, geoDest, List.copyOf(pts)));
            }

            // 2. Parse 174-pair CSV deterministically (handling quoted commas)
            List<String[]> rows = parseCsv(new String(csvBytes, StandardCharsets.UTF_8));
            if (rows.size() < 2) {
                throw new IllegalStateException("ROUTE_CANDIDATE_MATRIX_174.csv is empty");
            }
            Map<String, Integer> col = new LinkedHashMap<>();
            String[] header = rows.get(0);
            for (int i = 0; i < header.length; i++) {
                col.put(header[i].replace("\uFEFF", "").trim(), i);
            }

            Map<String, ReferenceCandidate> map = new LinkedHashMap<>();
            Map<String, Integer> counts = new LinkedHashMap<>();
            Map<String, Integer> sensitivityCounts = new LinkedHashMap<>();
            int newWithoutLegacy = 0;
            int geomMatched = 0;
            for (int r = 1; r < rows.size(); r++) {
                String[] cells = rows.get(r);
                if (cells.length == 0 || (cells.length == 1 && cells[0].isBlank())) continue;
                String origin = cell(cells, col, "origin_code");
                String dest = cell(cells, col, "destination_code");
                String pk = pairKey(origin, dest);
                if (origin.equalsIgnoreCase(dest)) {
                    throw new IllegalStateException("Same-port pair forbidden in reference matrix: " + pk);
                }
                if (map.containsKey(pk)) {
                    throw new IllegalStateException("Duplicate directed pair in reference matrix: " + pk);
                }
                String status = cell(cells, col, "estimate_status");
                String netVer = cell(cells, col, "network_version");
                if (!version.equals(netVer)) {
                    throw new IllegalStateException("Row network_version mismatch (" + netVer + " != " + version + ") for " + pk);
                }
                boolean approved = Boolean.parseBoolean(cell(cells, col, "approved_for_navigation"));
                boolean autoConfirm = Boolean.parseBoolean(cell(cells, col, "eligible_for_auto_confirmation"));
                String verifiedDist = cell(cells, col, "verified_maritime_distance_nm");
                if (approved || autoConfirm || !verifiedDist.isBlank()) {
                    throw new IllegalStateException("Reference row illegally marked approved/verified/auto-confirm: " + pk);
                }
                BigDecimal estNm = decOrNull(cell(cells, col, "estimated_water_path_nm"));
                String candId = cell(cells, col, "route_candidate_id");
                int geomVertices = intOrZero(cell(cells, col, "geometry_vertices"));
                int legacyCount = intOrZero(cell(cells, col, "legacy_count"));
                String sensitivity = emptyToNull(cell(cells, col, "resolution_sensitivity"));
                List<LatLon> geom = List.of();
                if ("WATER_GEOMETRY_ESTIMATE".equals(status)) {
                    if (estNm == null || estNm.compareTo(BigDecimal.ZERO) <= 0 || candId.isBlank()) {
                        throw new IllegalStateException("WATER_GEOMETRY_ESTIMATE missing distance or candidate_id: " + pk);
                    }
                    ParsedGeometry parsedGeom = geometriesById.get(candId);
                    if (parsedGeom == null || parsedGeom.points().size() < 2) {
                        throw new IllegalStateException("Missing 1:1 geometry for candidate_id: " + candId);
                    }
                    if (!origin.equalsIgnoreCase(parsedGeom.originCode())
                            || !dest.equalsIgnoreCase(parsedGeom.destinationCode())) {
                        throw new IllegalStateException("Geometry endpoint mismatch for " + candId
                                + ": csv=" + origin + ">" + dest
                                + " geojson=" + parsedGeom.originCode() + ">" + parsedGeom.destinationCode());
                    }
                    if (geomVertices > 0 && parsedGeom.points().size() != geomVertices) {
                        throw new IllegalStateException("Geometry vertex count mismatch for " + candId
                                + ": csv=" + geomVertices + " geojson=" + parsedGeom.points().size());
                    }
                    if (sensitivity == null || !ALLOWED_SENSITIVITIES.contains(sensitivity)) {
                        throw new IllegalStateException("Invalid resolution_sensitivity for " + pk + ": " + sensitivity);
                    }
                    geom = parsedGeom.points();
                    geomMatched++;
                    sensitivityCounts.merge(sensitivity, 1, Integer::sum);
                    if (legacyCount == 0) {
                        newWithoutLegacy++;
                    }
                } else {
                    if (estNm != null || !candId.isBlank()) {
                        throw new IllegalStateException("Non-estimate status must have null distance and blank candidate_id: " + pk + " (" + status + ")");
                    }
                }
                ReferenceCandidate cand = new ReferenceCandidate(
                        cell(cells, col, "cluster"),
                        origin,
                        dest,
                        legacyCount,
                        decOrNull(cell(cells, col, "legacy_distance_nm")),
                        emptyToNull(cell(cells, col, "legacy_source")),
                        decOrNull(cell(cells, col, "catalog_geodesic_reference_nm")),
                        status,
                        estNm,
                        decOrNull(cell(cells, col, "coarse_100m_estimate_nm")),
                        decOrNull(cell(cells, col, "grid_difference_pct")),
                        decOrNull(cell(cells, col, "origin_snap_m")),
                        decOrNull(cell(cells, col, "destination_snap_m")),
                        decOrNull(cell(cells, col, "mapped_land_clearance_m")),
                        decOrNull(cell(cells, col, "study_boundary_clearance_m")),
                        emptyToNull(candId),
                        geomVertices,
                        netVer,
                        cell(cells, col, "quality"),
                        cell(cells, col, "draft_depth_clearance"),
                        cell(cells, col, "directionality"),
                        false,
                        false,
                        cell(cells, col, "reason"),
                        sensitivity,
                        geom
                );
                map.put(pk, cand);
                counts.merge(status, 1, Integer::sum);
            }

            if (map.size() != summary.path("rows").asInt(-1)) {
                throw new IllegalStateException("Row count mismatch: parsed=" + map.size()
                        + " expected=" + summary.path("rows").asInt(-1));
            }
            if (geomMatched != geometriesById.size()) {
                throw new IllegalStateException("Geometry 1:1 parity mismatch: matched=" + geomMatched
                        + " geojson=" + geometriesById.size());
            }
            JsonNode outcomesNode = summary.path("outcomes");
            if (outcomesNode.isObject()) {
                var it = outcomesNode.fields();
                while (it.hasNext()) {
                    var e = it.next();
                    int actual = counts.getOrDefault(e.getKey(), 0);
                    int expected = e.getValue().asInt(-1);
                    if (actual != expected) {
                        throw new IllegalStateException("Outcome count mismatch for " + e.getKey()
                                + ": parsed=" + actual + " expected=" + expected);
                    }
                }
            }
            int expectedNewWithoutLegacy = summary.path("new_estimates_without_legacy").asInt(-1);
            if (expectedNewWithoutLegacy >= 0 && newWithoutLegacy != expectedNewWithoutLegacy) {
                throw new IllegalStateException("new_estimates_without_legacy mismatch: parsed="
                        + newWithoutLegacy + " expected=" + expectedNewWithoutLegacy);
            }
            return new LoadedSnapshot(version, Collections.unmodifiableMap(verified),
                    Collections.unmodifiableMap(counts), Collections.unmodifiableMap(sensitivityCounts),
                    newWithoutLegacy, Collections.unmodifiableMap(map));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to parse route reference dataset", ex);
        }
    }

    private static byte[] readClasspathBytes(String path) {
        try (InputStream in = MaritimeRouteReferenceCatalog.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing classpath resource: " + path);
            }
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read classpath resource: " + path, ex);
        }
    }

    private static Map<String, String> parseSha256Sums(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : raw.split("\\R")) {
            String s = line.trim();
            if (s.isEmpty()) continue;
            String[] parts = s.split("\\s+", 2);
            if (parts.length == 2) {
                out.put(parts[1].replaceFirst("^\\*", "").trim(), parts[0].trim().toLowerCase());
            }
        }
        return out;
    }

    private static void verifyHash(String name, byte[] bytes, Map<String, String> expected, Map<String, String> verified) {
        String exp = expected.get(name);
        if (exp == null || exp.isBlank()) {
            throw new IllegalStateException("Missing expected SHA-256 entry for " + name);
        }
        String act = sha256(bytes);
        if (!exp.equals(act)) {
            throw new IllegalStateException("SHA-256 mismatch for " + name + ": expected=" + exp + " actual=" + act);
        }
        verified.put(name, act);
    }

    private static String sha256(byte[] data) {
        try {
            // Exact raw-byte SHA-256 verification (LF pinned via .gitattributes; never silently mask CRLF drift)
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String cell(String[] cells, Map<String, Integer> col, String name) {
        Integer idx = col.get(name);
        if (idx == null || idx >= cells.length) return "";
        return cells[idx].trim();
    }

    private static String emptyToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }

    private static BigDecimal decOrNull(String s) {
        return (s == null || s.isBlank()) ? null : new BigDecimal(s);
    }

    private static int intOrZero(String s) {
        return (s == null || s.isBlank()) ? 0 : Integer.parseInt(s);
    }

    private static List<String[]> parseCsv(String text) {
        List<String[]> rows = new ArrayList<>();
        List<String> curRow = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cur.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    curRow.add(cur.toString());
                    cur.setLength(0);
                } else if (c == '\r') {
                    continue;
                } else if (c == '\n') {
                    curRow.add(cur.toString());
                    cur.setLength(0);
                    rows.add(curRow.toArray(new String[0]));
                    curRow = new ArrayList<>();
                } else {
                    cur.append(c);
                }
            }
        }
        if (cur.length() > 0 || !curRow.isEmpty()) {
            curRow.add(cur.toString());
            rows.add(curRow.toArray(new String[0]));
        }
        return rows;
    }
}
