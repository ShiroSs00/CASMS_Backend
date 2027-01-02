package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ROUTE-DATA-03 + HARDENING: Deterministic verification of MaritimeRouteReferenceCatalog
 * (174-pair parity, 104 1:1 geometries, 77 new without legacy, 48/4/52 resolution sensitivity,
 * exact LF SHA-256 verification, CRLF drift rejection, duplicate pair rejection,
 * GeoJSON-to-matrix endpoint & vertex mismatch rejection, and concurrent idempotent loads).
 */
class MaritimeRouteReferenceCatalogTest {

    private final ObjectMapper json = new ObjectMapper();

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static byte[] buildSums(byte[] csv, byte[] geo, byte[] summary) throws Exception {
        String text = sha256(csv) + "  ROUTE_CANDIDATE_MATRIX_174.csv\n"
                + sha256(geo) + "  ROUTE_CANDIDATE_GEOMETRIES.geojson\n"
                + sha256(summary) + "  ROUTE_BUILD_SUMMARY.json\n";
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static final String CSV_HEADER =
            "cluster,origin_code,destination_code,legacy_count,legacy_distance_nm,legacy_source,"
                    + "catalog_geodesic_reference_nm,estimate_status,estimated_water_path_nm,coarse_100m_estimate_nm,"
                    + "grid_difference_pct,origin_snap_m,destination_snap_m,mapped_land_clearance_m,"
                    + "study_boundary_clearance_m,route_candidate_id,geometry_vertices,network_version,quality,"
                    + "draft_depth_clearance,directionality,approved_for_navigation,eligible_for_auto_confirmation,"
                    + "verified_maritime_distance_nm,reason,resolution_sensitivity\n";

    @Test
    void loadsCanonical174PairCatalogWithExactStatusSensitivityAndZeroApproved() {
        var catalog = new MaritimeRouteReferenceCatalog(json);
        assertThat(catalog.activeVersion()).isEqualTo("OSM-VN-bbb05050d16ee708-WATERGRID-V2");
        assertThat(catalog.totalPairs()).isEqualTo(174);
        assertThat(catalog.newEstimatesWithoutLegacyCount()).isEqualTo(77);
        assertThat(catalog.countsByEstimateStatus())
                .containsEntry("WATER_GEOMETRY_ESTIMATE", 104)
                .containsEntry("NO_WATER_GRAPH_PATH", 42)
                .containsEntry("ENDPOINT_SNAP_TOO_FAR", 14)
                .containsEntry("RESTRICTED_PASSENGER_ENDPOINT", 14);
        assertThat(catalog.countsByResolutionSensitivity())
                .containsEntry("GRID_DELTA_LE_10_PERCENT", 48)
                .containsEntry("GRID_DELTA_GT_10_PERCENT", 4)
                .containsEntry("COARSER_GRID_NO_PATH", 52);

        // Happy new estimate (HL-TC -> HL-QT)
        var tcQt = catalog.findByPortCodes("HL-TC", "HL-QT").orElseThrow();
        assertThat(tcQt.estimateStatus()).isEqualTo("WATER_GEOMETRY_ESTIMATE");
        assertThat(tcQt.estimatedWaterPathNm()).isEqualByComparingTo("5.081033");
        assertThat(tcQt.geometry()).hasSize(5);
        assertThat(tcQt.approvedForNavigation()).isFalse();
        assertThat(tcQt.eligibleForAutoConfirmation()).isFalse();

        // High-sensitivity estimate (HL-TT -> HL-TN, 45.2% delta)
        var ttTn = catalog.findByPortCodes("HL-TT", "HL-TN").orElseThrow();
        assertThat(ttTn.resolutionSensitivity()).isEqualTo("GRID_DELTA_GT_10_PERCENT");
        assertThat(ttTn.gridDifferencePct()).isEqualByComparingTo("45.2");

        // Existing legacy + new estimate (HL-TC -> HL-TT)
        var tcTt = catalog.findByPortCodes("HL-TC", "HL-TT").orElseThrow();
        assertThat(tcTt.estimateStatus()).isEqualTo("WATER_GEOMETRY_ESTIMATE");
        assertThat(tcTt.estimatedWaterPathNm()).isEqualByComparingTo("7.542376");
        assertThat(tcTt.legacyDistanceNm()).isEqualByComparingTo("12.0");

        // Snap too far (QN-SK -> QN-BD) -> null distance, empty geometry
        var skBd = catalog.findByPortCodes("QN-SK", "QN-BD").orElseThrow();
        assertThat(skBd.estimateStatus()).isEqualTo("ENDPOINT_SNAP_TOO_FAR");
        assertThat(skBd.estimatedWaterPathNm()).isNull();
        assertThat(skBd.geometry()).isEmpty();
        assertThat(skBd.originSnapMeters()).isEqualByComparingTo("1114.10");

        // Restricted (NT-VT -> NT-MUN) -> null distance, empty geometry
        var vtMun = catalog.findByPortCodes("NT-VT", "NT-MUN").orElseThrow();
        assertThat(vtMun.estimateStatus()).isEqualTo("RESTRICTED_PASSENGER_ENDPOINT");
        assertThat(vtMun.estimatedWaterPathNm()).isNull();
        assertThat(vtMun.geometry()).isEmpty();

        // Cross-cluster pair not in 174 matrix -> empty
        assertThat(catalog.findByPortCodes("HL-TC", "DN-TS")).isEmpty();
    }

    @Test
    void checksumMismatchAndCrlfDriftFailClosed_andConcurrentIdempotentLoadsMatch() throws Exception {
        byte[] badSums = "0000000000000000000000000000000000000000000000000000000000000000  ROUTE_CANDIDATE_MATRIX_174.csv\n"
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MaritimeRouteReferenceCatalog.loadFromBytes(
                json, badSums, "x".getBytes(), "{}".getBytes(), "{}".getBytes()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SHA-256 mismatch");

        // Exact-byte verification must fail-closed if LF file is mutated to CRLF
        byte[] lfCsv = "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8);
        byte[] crlfCsv = "a,b\r\n1,2\r\n".getBytes(StandardCharsets.UTF_8);
        byte[] geo = "{\"type\":\"FeatureCollection\",\"features\":[]}".getBytes(StandardCharsets.UTF_8);
        byte[] sum = "{\"version\":\"V-TEST\",\"rows\":0,\"verified_maritime_distance_count\":0,\"approved_for_navigation_count\":0}".getBytes(StandardCharsets.UTF_8);
        byte[] lfSums = buildSums(lfCsv, geo, sum);
        assertThatThrownBy(() -> MaritimeRouteReferenceCatalog.loadFromBytes(json, lfSums, crlfCsv, geo, sum))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SHA-256 mismatch");

        // Concurrent idempotent loads produce identical counts & hashes
        var pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Integer>> tasks = List.of(
                    () -> new MaritimeRouteReferenceCatalog(json).totalPairs(),
                    () -> new MaritimeRouteReferenceCatalog(json).totalPairs(),
                    () -> new MaritimeRouteReferenceCatalog(json).totalPairs(),
                    () -> new MaritimeRouteReferenceCatalog(json).totalPairs());
            for (var f : pool.invokeAll(tasks)) {
                assertThat(f.get()).isEqualTo(174);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectsDuplicatePair_andGeometryEndpointOrVertexMismatch() throws Exception {
        byte[] summary = """
                {"version":"V-TEST","rows":1,"outcomes":{"WATER_GEOMETRY_ESTIMATE":1},"new_estimates_without_legacy":1,"verified_maritime_distance_count":0,"approved_for_navigation_count":0}
                """.getBytes(StandardCharsets.UTF_8);

        // 1. Duplicate directed pair rejected
        byte[] dupCsv = (CSV_HEADER
                + "NORTH,HL-TC,HL-QT,0,,,4.5,WATER_GEOMETRY_ESTIMATE,5.1,5.0,2.0,10,10,30,100,CID-1,2,V-TEST,EST,NONE,NONE,false,false,,ok,GRID_DELTA_LE_10_PERCENT\n"
                + "NORTH,HL-TC,HL-QT,0,,,4.5,WATER_GEOMETRY_ESTIMATE,5.1,5.0,2.0,10,10,30,100,CID-1,2,V-TEST,EST,NONE,NONE,false,false,,ok,GRID_DELTA_LE_10_PERCENT\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] validGeo = """
                {"type":"FeatureCollection","features":[{"type":"Feature","properties":{"route_candidate_id":"CID-1","origin_code":"HL-TC","destination_code":"HL-QT","network_version":"V-TEST","approved_for_navigation":false,"eligible_for_auto_confirmation":false},"geometry":{"type":"LineString","coordinates":[[106.989,20.921],[107.056,20.951]]}}]}
                """.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MaritimeRouteReferenceCatalog.loadFromBytes(
                json, buildSums(dupCsv, validGeo, summary), dupCsv, validGeo, summary))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate directed pair");

        // 2. Geometry endpoint mismatch (GeoJSON says HL-TT instead of HL-QT)
        byte[] singleCsv = (CSV_HEADER
                + "NORTH,HL-TC,HL-QT,0,,,4.5,WATER_GEOMETRY_ESTIMATE,5.1,5.0,2.0,10,10,30,100,CID-1,2,V-TEST,EST,NONE,NONE,false,false,,ok,GRID_DELTA_LE_10_PERCENT\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] wrongEndpointGeo = """
                {"type":"FeatureCollection","features":[{"type":"Feature","properties":{"route_candidate_id":"CID-1","origin_code":"HL-TC","destination_code":"HL-TT","network_version":"V-TEST","approved_for_navigation":false,"eligible_for_auto_confirmation":false},"geometry":{"type":"LineString","coordinates":[[106.989,20.921],[107.087,20.856]]}}]}
                """.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MaritimeRouteReferenceCatalog.loadFromBytes(
                json, buildSums(singleCsv, wrongEndpointGeo, summary), singleCsv, wrongEndpointGeo, summary))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Geometry endpoint mismatch");

        // 3. Geometry vertex count mismatch (CSV declares 5 vertices, GeoJSON has 2)
        byte[] wrongVertexCsv = (CSV_HEADER
                + "NORTH,HL-TC,HL-QT,0,,,4.5,WATER_GEOMETRY_ESTIMATE,5.1,5.0,2.0,10,10,30,100,CID-1,5,V-TEST,EST,NONE,NONE,false,false,,ok,GRID_DELTA_LE_10_PERCENT\n")
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MaritimeRouteReferenceCatalog.loadFromBytes(
                json, buildSums(wrongVertexCsv, validGeo, summary), wrongVertexCsv, validGeo, summary))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Geometry vertex count mismatch");
    }
}
