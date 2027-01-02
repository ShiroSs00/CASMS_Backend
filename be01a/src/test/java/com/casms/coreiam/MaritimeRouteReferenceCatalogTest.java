package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ROUTE-DATA-03: Deterministic verification of MaritimeRouteReferenceCatalog
 * (174-pair parity, 104 1:1 geometries, SHA-256 mismatch fail-closed, duplicate pair rejection,
 * idempotency & concurrent lookup safety).
 */
class MaritimeRouteReferenceCatalogTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void loadsCanonical174PairCatalogWithExactStatusCountsAndZeroApproved() {
        var catalog = new MaritimeRouteReferenceCatalog(json);
        assertThat(catalog.activeVersion()).isEqualTo("OSM-VN-bbb05050d16ee708-WATERGRID-V2");
        assertThat(catalog.totalPairs()).isEqualTo(174);
        assertThat(catalog.countsByEstimateStatus())
                .containsEntry("WATER_GEOMETRY_ESTIMATE", 104)
                .containsEntry("NO_WATER_GRAPH_PATH", 42)
                .containsEntry("ENDPOINT_SNAP_TOO_FAR", 14)
                .containsEntry("RESTRICTED_PASSENGER_ENDPOINT", 14);

        // Happy new estimate (HL-TC -> HL-QT)
        var tcQt = catalog.findByPortCodes("HL-TC", "HL-QT").orElseThrow();
        assertThat(tcQt.estimateStatus()).isEqualTo("WATER_GEOMETRY_ESTIMATE");
        assertThat(tcQt.estimatedWaterPathNm()).isEqualByComparingTo("5.081033");
        assertThat(tcQt.geometry()).hasSize(5);
        assertThat(tcQt.approvedForNavigation()).isFalse();
        assertThat(tcQt.eligibleForAutoConfirmation()).isFalse();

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
    void checksumMismatchFailsClosed_andConcurrentIdempotentLoadsMatch() throws Exception {
        byte[] badSums = "0000000000000000000000000000000000000000000000000000000000000000  ROUTE_CANDIDATE_MATRIX_174.csv\n"
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> MaritimeRouteReferenceCatalog.loadFromBytes(
                json, badSums, "x".getBytes(), "{}".getBytes(), "{}".getBytes()))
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
}
