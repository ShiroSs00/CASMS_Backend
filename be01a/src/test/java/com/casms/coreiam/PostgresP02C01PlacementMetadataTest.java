package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresP02C01PlacementMetadataTest.SqlCountingConfig.class)
class PostgresP02C01PlacementMetadataTest {
    private static final String PASSWORD = "P02C01#Password2026!";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final Set<String> FORBIDDEN_COMMERCIAL_FIELDS = Set.of(
            "priceVnd", "price", "commissionRate", "commission", "contractId", "contractStatus",
            "contactEmail", "contactPhone", "taxCode");

    static final CopyOnWriteArrayList<String> CAPTURED_SQL = new CopyOnWriteArrayList<>();
    static volatile boolean COUNTING_ENABLED = false;

    @TestConfiguration
    static class SqlCountingConfig {
        @Bean
        static BeanPostProcessor c01SqlCountingDataSourcePostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof DataSource ds && !Proxy.isProxyClass(bean.getClass())) {
                        return Proxy.newProxyInstance(
                                DataSource.class.getClassLoader(),
                                new Class<?>[]{DataSource.class},
                                (proxy, method, args) -> {
                                    Object res = method.invoke(ds, args);
                                    if ("getConnection".equals(method.getName()) && res instanceof Connection conn) {
                                        return Proxy.newProxyInstance(
                                                Connection.class.getClassLoader(),
                                                new Class<?>[]{Connection.class},
                                                (cProxy, cMethod, cArgs) -> {
                                                    String mn = cMethod.getName();
                                                    if (COUNTING_ENABLED && ("prepareStatement".equals(mn) || "createStatement".equals(mn))) {
                                                        String sql = (cArgs != null && cArgs.length > 0 && cArgs[0] instanceof String s)
                                                                ? s : "<statement>";
                                                        CAPTURED_SQL.add(sql);
                                                    }
                                                    return cMethod.invoke(conn, cArgs);
                                                });
                                    }
                                    return res;
                                });
                    }
                    return bean;
                }
            };
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private record Actor(UUID id, String username, String token) {}
    private record ShipFixture(UUID shipId, UUID versionId, UUID actAreaId, UUID svcAreaId) {}
    private record SqlCounts(int totalRequestSql, int placementPagingSql) {}

    @Test
    void p02C01_placementOfferingMetadataAndStatus_C01_01ToC01_11() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var shipMgrA = seedUser(HumanRole.SHIP_MANAGER, null);
        var shipMgrB = seedUser(HumanRole.SHIP_MANAGER, null);

        var shipA = provisionShipWithAreas(admin, shipMgrA, 40);
        var shipB = provisionShipWithAreas(admin, shipMgrB, 40);

        String tag = "C01" + suffix().toUpperCase();
        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_ACTIVITY", "ONBOARD_SERVICE"));
        var supUser = seedUser(HumanRole.SUPPLIER, supId);

        // 1. SHIP_INCLUDED ACTIVITY (ACTIVE, operationallyEligible=true)
        String shipActCode = "SHP-" + tag;
        String shipActName = "Yoga Bình Minh " + tag;
        var shipAct = expect("POST", "/api/internal/ship-activities", asm, Map.of(
                "code", shipActCode, "name", shipActName, "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 10, "requiresReservation", false), 201);
        UUID shipActId = UUID.fromString(shipAct.path("id").asText());
        expect("POST", "/api/internal/ship-activities/" + shipActId + "/activate", asm, Map.of("revision", 0), 200);

        // 2. SUPPLIER ACTIVITY (DRAFT -> operationallyEligible=false, placed in SAME actAreaId!)
        String supDraftActCode = "DRF-" + tag;
        String supDraftActName = "Workshop Đèn Lồng " + tag;
        UUID supDraftActId = createOffering(supUser, supDraftActCode, supDraftActName, "ACTIVITY", "ONBOARD", 12);

        // 3. SUPPLIER SERVICE (ACTIVE, no approved contract -> operationallyEligible=false, placed in svcAreaId)
        String supSvcCode = "SVC-" + tag;
        String supSvcName = "Nhà hàng Hải Âu " + tag;
        UUID supSvcId = createOffering(supUser, supSvcCode, supSvcName, "SERVICE", "ONBOARD", 15);
        expect("POST", "/api/supplier/me/offerings/" + supSvcId + "/activate", supUser, Map.of("revision", 0), 200);

        // C01-09 (POST) + C01-01/C01-03/C01-05: Place all 3 offerings on shipA (2 in same actAreaId!)
        var placedShipAct = expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", shipActId, "modelVersionId", shipA.versionId(),
                "shipAreaId", shipA.actAreaId(), "operatingConditions", "06:00 - 07:30"), 201);
        UUID pShipActId = UUID.fromString(placedShipAct.path("id").asText());
        assertMetadata(placedShipAct, shipActId, shipActName, shipActCode, "SHIP_INCLUDED", "ACTIVE");
        assertThat(placedShipAct.path("operationallyEligible").asBoolean()).isTrue();

        var placedDraftAct = expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", supDraftActId, "modelVersionId", shipA.versionId(),
                "shipAreaId", shipA.actAreaId(), "operatingConditions", "15:00 - 17:00"), 201);
        UUID pDraftActId = UUID.fromString(placedDraftAct.path("id").asText());
        assertMetadata(placedDraftAct, supDraftActId, supDraftActName, supDraftActCode, "SUPPLIER", "ACTIVE");
        assertThat(placedDraftAct.path("operationallyEligible").asBoolean()).isFalse();

        var placedSvc = expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", supSvcId, "modelVersionId", shipA.versionId(),
                "shipAreaId", shipA.svcAreaId(), "operatingConditions", "18:00 - 22:00"), 201);
        UUID pSvcId = UUID.fromString(placedSvc.path("id").asText());
        assertMetadata(placedSvc, supSvcId, supSvcName, supSvcCode, "SUPPLIER", "ACTIVE");

        // C01-01 + C01-03 + C01-05 + C01-10: List ACTIVE placements on shipA
        var activeList = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements?page=0&size=20", asm, null, 200);
        assertThat(activeList.path("total").asLong()).isEqualTo(3L);
        var itemShipAct = findById(activeList.path("items"), pShipActId);
        var itemDraftAct = findById(activeList.path("items"), pDraftActId);
        var itemSvc = findById(activeList.path("items"), pSvcId);
        assertMetadata(itemShipAct, shipActId, shipActName, shipActCode, "SHIP_INCLUDED", "ACTIVE");
        assertMetadata(itemDraftAct, supDraftActId, supDraftActName, supDraftActCode, "SUPPLIER", "ACTIVE");
        assertThat(itemDraftAct.path("operationallyEligible").asBoolean()).isFalse();
        assertMetadata(itemSvc, supSvcId, supSvcName, supSvcCode, "SUPPLIER", "ACTIVE");
        assertThat(itemShipAct.path("shipAreaId").asText()).isEqualTo(itemDraftAct.path("shipAreaId").asText());
        assertThat(itemShipAct.path("offeringName").asText()).isNotEqualTo(itemDraftAct.path("offeringName").asText());

        // C01-02 + C01-05 + C01-10: PlacementDetail matches List 100%
        var detailShipAct = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements/" + pShipActId, asm, null, 200);
        assertMetadata(detailShipAct, shipActId, shipActName, shipActCode, "SHIP_INCLUDED", "ACTIVE");
        var detailDraftAct = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements/" + pDraftActId, asm, null, 200);
        assertMetadata(detailDraftAct, supDraftActId, supDraftActName, supDraftActCode, "SUPPLIER", "ACTIVE");
        assertThat(detailDraftAct.path("operationallyEligible").asBoolean()).isFalse();

        // C01-09 (PATCH): Update placement preserves metadata & status consistently
        var patched = expect("PATCH", "/api/ships/" + shipA.shipId() + "/offering-placements/" + pSvcId, asm, Map.of(
                "operatingConditions", "18:30 - 22:30", "revision", 0), 200);
        assertMetadata(patched, supSvcId, supSvcName, supSvcCode, "SUPPLIER", "ACTIVE");

        // C01-09 (RETIRE) + C01-04 + C01-11: Retire pSvcId while pShipActId & pDraftActId remain ACTIVE
        var retired = expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements/" + pSvcId + "/retire", asm,
                Map.of("revision", patched.path("revision").asLong()), 200);
        assertMetadata(retired, supSvcId, supSvcName, supSvcCode, "SUPPLIER", "RETIRED");

        var retiredList = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements?status=RETIRED&page=0&size=20", asm, null, 200);
        assertThat(retiredList.path("total").asLong()).isEqualTo(1L);
        assertMetadata(findById(retiredList.path("items"), pSvcId), supSvcId, supSvcName, supSvcCode, "SUPPLIER", "RETIRED");

        // C01-11: GET with status=ALL returns exact status for both ACTIVE and RETIRED,
        // keeps ACTIVE when operationallyEligible=false, and matches PlacementDetail.status
        var allList = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements?status=ALL&page=0&size=20", asm, null, 200);
        assertThat(allList.path("total").asLong()).isEqualTo(3L);
        var allShipAct = findById(allList.path("items"), pShipActId);
        var allDraftAct = findById(allList.path("items"), pDraftActId);
        var allRetiredSvc = findById(allList.path("items"), pSvcId);
        assertMetadata(allShipAct, shipActId, shipActName, shipActCode, "SHIP_INCLUDED", "ACTIVE");
        assertMetadata(allDraftAct, supDraftActId, supDraftActName, supDraftActCode, "SUPPLIER", "ACTIVE");
        assertThat(allDraftAct.path("operationallyEligible").asBoolean()).isFalse();
        assertMetadata(allRetiredSvc, supSvcId, supSvcName, supSvcCode, "SUPPLIER", "RETIRED");

        var detailRetiredSvc = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements/" + pSvcId, asm, null, 200);
        assertMetadata(detailRetiredSvc, supSvcId, supSvcName, supSvcCode, "SUPPLIER", "RETIRED");
        assertThat(allShipAct.path("status").asText()).isEqualTo(detailShipAct.path("status").asText());
        assertThat(allDraftAct.path("status").asText()).isEqualTo(detailDraftAct.path("status").asText());
        assertThat(allRetiredSvc.path("status").asText()).isEqualTo(detailRetiredSvc.path("status").asText());

        // C01-06: Search (q), status, pagination do not regress
        var searched = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placements?status=ALL&q="
                + enc("Đèn Lồng") + "&page=0&size=1", asm, null, 200);
        assertThat(searched.path("total").asLong()).isEqualTo(1L);
        assertThat(searched.path("items").size()).isEqualTo(1);
        assertMetadata(searched.path("items").get(0), supDraftActId, supDraftActName, supDraftActCode, "SUPPLIER", "ACTIVE");

        // C01-07: Authorization & wrong-ship denial without leaking offeringName or offeringCode
        assertDeniedNoLeak("GET", "/api/ships/" + shipA.shipId() + "/offering-placements", supUser, 403, shipActName, shipActCode);
        assertDeniedNoLeak("GET", "/api/ships/" + shipA.shipId() + "/offering-placements/" + pShipActId, supUser, 403, shipActName, shipActCode);
        assertDeniedNoLeak("GET", "/api/ships/" + shipA.shipId() + "/offering-placements", admin, 403, shipActName, shipActCode);
        assertDeniedNoLeak("GET", "/api/ships/" + shipA.shipId() + "/offering-placements", shipMgrB, 403, shipActName, shipActCode);
        assertDeniedNoLeak("GET", "/api/ships/" + shipB.shipId() + "/offering-placements/" + pShipActId, asm, 404, shipActName, shipActCode);

        // C01-10: BE04 candidates endpoint still works without regression
        var candidates = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placement-candidates?modelVersionId="
                + shipA.versionId() + "&shipAreaId=" + shipA.actAreaId() + "&q=" + enc(tag), asm, null, 200);
        assertThat(candidates.path("total").asLong()).isGreaterThanOrEqualTo(2L);

        // C01-08: Constant SQL count (both total request SQL and placement paging SQL) for 1 vs 20 placements on shipB
        UUID firstOffB = createOffering(supUser, "B01-" + tag, "Bench Offering 01 " + tag, "ACTIVITY", "ONBOARD", 10);
        expect("POST", "/api/ships/" + shipB.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", firstOffB, "modelVersionId", shipB.versionId(),
                "shipAreaId", shipB.actAreaId(), "operatingConditions", "Bench 1"), 201);

        SqlCounts sql1Row = countSqlDuring(() -> {
            var r1 = expect("GET", "/api/ships/" + shipB.shipId() + "/offering-placements?page=0&size=20", asm, null, 200);
            assertThat(r1.path("items").size()).isEqualTo(1);
            assertThat(r1.path("items").get(0).path("offeringName").asText()).isEqualTo("Bench Offering 01 " + tag);
            assertThat(r1.path("items").get(0).path("status").asText()).isEqualTo("ACTIVE");
        });

        for (int i = 2; i <= 20; i++) {
            String idx = String.format("%02d", i);
            UUID offId = createOffering(supUser, "B" + idx + "-" + tag, "Bench Offering " + idx + " " + tag, "ACTIVITY", "ONBOARD", 10);
            expect("POST", "/api/ships/" + shipB.shipId() + "/offering-placements", asm, Map.of(
                    "offeringId", offId, "modelVersionId", shipB.versionId(),
                    "shipAreaId", shipB.actAreaId(), "operatingConditions", "Bench " + i), 201);
        }

        SqlCounts sql20Rows = countSqlDuring(() -> {
            var r20 = expect("GET", "/api/ships/" + shipB.shipId() + "/offering-placements?page=0&size=20", asm, null, 200);
            assertThat(r20.path("items").size()).isEqualTo(20);
            for (JsonNode n : r20.path("items")) {
                assertThat(n.path("offeringName").asText()).isNotBlank();
                assertThat(n.path("offeringCode").asText()).isNotBlank();
                assertThat(n.path("offeringSourceType").asText()).isEqualTo("SUPPLIER");
                assertThat(n.path("status").asText()).isEqualTo("ACTIVE");
            }
        });
        System.out.printf(
                "P02_C01_BENCHMARK (C01-08): 1_row[total_request_sql=%d, placement_paging_sql=%d], 20_rows[total_request_sql=%d, placement_paging_sql=%d]%n",
                sql1Row.totalRequestSql(), sql1Row.placementPagingSql(),
                sql20Rows.totalRequestSql(), sql20Rows.placementPagingSql());
        assertThat(sql1Row.placementPagingSql()).isEqualTo(2);
        assertThat(sql20Rows.placementPagingSql()).isEqualTo(sql1Row.placementPagingSql());
        assertThat(sql20Rows.totalRequestSql()).isEqualTo(sql1Row.totalRequestSql());
    }

    private void assertMetadata(JsonNode node, UUID offeringId, String expectedName, String expectedCode,
                                String expectedSourceType, String expectedStatus) {
        assertThat(node.path("offeringId").asText()).isEqualTo(offeringId.toString());
        assertThat(node.path("offeringName").asText()).isEqualTo(expectedName);
        assertThat(node.path("offeringCode").asText()).isEqualTo(expectedCode);
        assertThat(node.path("offeringSourceType").asText()).isEqualTo(expectedSourceType);
        assertThat(node.path("status").asText()).isEqualTo(expectedStatus);
        for (String forbidden : FORBIDDEN_COMMERCIAL_FIELDS) {
            assertThat(node.has(forbidden))
                    .withFailMessage("Placement response must not expose commercial/contact field %s", forbidden)
                    .isFalse();
        }
    }

    private void assertDeniedNoLeak(String method, String path, Actor actor, int expectedStatus,
                                    String secretName, String secretCode) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + actor.token())
                .method(method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(expectedStatus);
        String body = res.body() == null ? "" : res.body();
        assertThat(body).doesNotContain(secretName).doesNotContain(secretCode);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private SqlCounts countSqlDuring(ThrowingRunnable action) throws Exception {
        CAPTURED_SQL.clear();
        COUNTING_ENABLED = true;
        try {
            action.run();
            int total = CAPTURED_SQL.size();
            int paging = (int) CAPTURED_SQL.stream()
                    .filter(s -> s.toLowerCase(Locale.ROOT).contains("casms_core.offering_placement"))
                    .count();
            return new SqlCounts(total, paging);
        } finally {
            COUNTING_ENABLED = false;
        }
    }

    private ShipFixture provisionShipWithAreas(Actor admin, Actor shipMgr, int shipCap) throws Exception {
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", shipCap,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(
                        Map.of("code", "ACT1", "deckCode", "D1", "name", "Activity Deck", "areaType", "ACTIVITY_SPACE",
                                "capacity", 25, "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "SVC1", "deckCode", "D1", "name", "Spa Zone", "areaType", "SERVICE",
                                "capacity", 20, "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "MC1-" + suffix().toUpperCase(), "name", "C01 Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "SC1-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "C01 Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", shipCap), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());

        var areas = expect("GET", "/api/ships/" + shipId + "/areas?page=0&size=20", shipMgr, null, 200).path("items");
        UUID actId = null, svcId = null;
        for (JsonNode a : areas) {
            String code = a.path("code").asText();
            UUID aid = UUID.fromString(a.path("id").asText());
            long rev = a.path("revision").asLong();
            if ("ACT1".equals(code)) {
                expect("PATCH", "/api/ships/" + shipId + "/areas/" + aid, shipMgr,
                        Map.of("operatingCapacity", 20, "status", "ACTIVE", "revision", rev), 200);
                actId = aid;
            } else if ("SVC1".equals(code)) {
                expect("PATCH", "/api/ships/" + shipId + "/areas/" + aid, shipMgr,
                        Map.of("operatingCapacity", 15, "status", "ACTIVE", "revision", rev), 200);
                svcId = aid;
            }
        }
        return new ShipFixture(shipId, verId, actId, svcId);
    }

    private UUID createActiveSupplier(Actor asm, String kind, List<String> capabilities) throws Exception {
        var sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "SP-" + suffix().toUpperCase(), "name", "Supplier " + suffix(), "kind", kind), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", capabilities, "revision", 0), 200);
        expect("POST", "/api/suppliers/" + id + "/activate", asm,
                Map.of("revision", capRes.path("revision").asLong()), 200);
        return id;
    }

    private UUID createOffering(Actor supUser, String code, String name, String kind, String loc, Integer cap) throws Exception {
        var body = new java.util.HashMap<String, Object>();
        body.put("code", code);
        body.put("name", name);
        body.put("kind", kind);
        body.put("locationType", loc);
        body.put("requiresReservation", false);
        if (cap != null) body.put("capacity", cap);
        var res = expect("POST", "/api/supplier/me/offerings", supUser, body, 201);
        return UUID.fromString(res.path("id").asText());
    }

    private Actor seedUser(HumanRole role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "c01_" + role.name().toLowerCase() + "_" + suffix();
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, id, username, passwords.encode(PASSWORD), role.name());
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        return new Actor(id, username, login(username, PASSWORD));
    }

    private String login(String username, String password) throws Exception {
        var res = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", password), 200);
        return res.path("accessToken").asText();
    }

    private JsonNode findById(JsonNode items, UUID id) {
        for (JsonNode n : items) {
            if (id.toString().equals(n.path("id").asText())) return n;
        }
        throw new AssertionError("Missing item " + id);
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null && actor.token() != null) {
            req.header("Authorization", "Bearer " + actor.token());
        }
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        req.method(method, pub);
        HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode())
                .withFailMessage("%s %s expected %d but was %d: %s", method, path, expectedStatus, res.statusCode(), res.body())
                .isEqualTo(expectedStatus);
        return (res.body() == null || res.body().isBlank()) ? json.createObjectNode() : json.readTree(res.body());
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
