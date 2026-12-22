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
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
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
@Import(PostgresP02WebAdminHandoffTest.SqlCountingConfig.class)
class PostgresP02WebAdminHandoffTest {
    private static final String PASSWORD = "P02Test#Password2026!";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    static final AtomicInteger SQL_COUNTER = new AtomicInteger(0);
    static volatile boolean COUNTING_ENABLED = false;

    @TestConfiguration
    static class SqlCountingConfig {
        @Bean
        static BeanPostProcessor sqlCountingDataSourcePostProcessor() {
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
                                                        SQL_COUNTER.incrementAndGet();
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
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private record Actor(UUID id, String username, String token) {}

    @Test
    void be01_suppliersSearchByCodeAndName_T01ToT05() throws Exception {
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);
        String tag = "P02S" + suffix().toUpperCase();

        // T01 & T05: Seed 247 isolated SERVICE_ACTIVITY suppliers with unique tag prefix (247th has code SUP-247-<tag>)
        UUID sup247Id = null;
        for (int i = 1; i <= 247; i++) {
            String code = (i == 247) ? ("SUP-247-" + tag) : (tag + "-" + String.format("%03d", i));
            String name = (i == 247) ? ("Đối tác Hạ Long Đặc Biệt " + tag) : ("Đối tác " + tag + " số " + i);
            UUID id = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO casms_core.supplier(id, code, name, kind, status, created_by, updated_by)
                    VALUES (?, ?, ?, 'SERVICE_ACTIVITY', 'DRAFT', ?, ?)
                    """, id, code, name, asm.id(), asm.id());
            if (i == 247) sup247Id = id;
        }

        // T01: ASM searches lowercase with spaces for code-only token "  sup-247-<tag>  "
        var t01 = expect("GET", "/api/suppliers?q=" + enc("  sup-247-" + tag.toLowerCase() + "  ") + "&page=0&size=20", asm, null, 200);
        assertThat(t01.path("total").asLong()).isEqualTo(1L);
        assertThat(t01.path("items").size()).isEqualTo(1);
        assertThat(t01.path("items").get(0).path("id").asText()).isEqualTo(sup247Id.toString());
        // ASM still receives PROFILE fields (contact_email present)
        assertThat(t01.path("items").get(0).has("contact_email")).isTrue();

        // T02: Finance searches token matching BOTH name and code -> 1 unique row, BASIC projection only
        String bothToken = "BOTH" + suffix().toUpperCase();
        UUID bothId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.supplier(id, code, name, kind, contact_email, status, created_by, updated_by)
                VALUES (?, ?, ?, 'SERVICE_ACTIVITY', 'secret@example.com', 'DRAFT', ?, ?)
                """, bothId, bothToken + "-CODE", "Name " + bothToken + " Co", asm.id(), asm.id());
        var t02 = expect("GET", "/api/suppliers?q=" + enc(bothToken) + "&page=0&size=20", finance, null, 200);
        assertThat(t02.path("total").asLong()).isEqualTo(1L);
        assertThat(t02.path("items").size()).isEqualTo(1);
        assertThat(t02.path("items").get(0).path("id").asText()).isEqualTo(bothId.toString());
        assertThat(t02.path("items").get(0).has("contact_email")).isFalse();

        // T03: SHIP_MANAGER searches non-CREW supplier code -> 0 leaked records and total=0
        var t03 = expect("GET", "/api/suppliers?q=" + enc("SUP-247-" + tag) + "&page=0&size=20", shipMgr, null, 200);
        assertThat(t03.path("total").asLong()).isZero();
        assertThat(t03.path("items")).isEmpty();

        // T04: Vietnamese name, blank q skips filter, literal % and _ do not act as SQL wildcards
        var t04Vi = expect("GET", "/api/suppliers?q=" + enc("Hạ Long Đặc Biệt " + tag) + "&page=0&size=20", asm, null, 200);
        assertThat(t04Vi.path("total").asLong()).isEqualTo(1L);

        var t04Blank = expect("GET", "/api/suppliers?q=" + enc("   ") + "&page=0&size=20", asm, null, 200);
        var t04NoQ = expect("GET", "/api/suppliers?page=0&size=20", asm, null, 200);
        assertThat(t04Blank.path("total").asLong()).isEqualTo(t04NoQ.path("total").asLong());

        var t04Pct = expect("GET", "/api/suppliers?q=" + enc("%") + "&page=0&size=20", asm, null, 200);
        assertThat(t04Pct.path("total").asLong()).isZero();
        var t04Underscore = expect("GET", "/api/suppliers?q=" + enc("____" + tag) + "&page=0&size=20", asm, null, 200);
        assertThat(t04Underscore.path("total").asLong()).isZero();

        // T05: Paginate all 247 tag-matched records (size=20 -> page 12 has 7 rows, total=247, 0 dupes)
        Set<String> seenIds = new HashSet<>();
        for (int p = 0; p <= 12; p++) {
            var pg = expect("GET", "/api/suppliers?q=" + enc(tag) + "&page=" + p + "&size=20", asm, null, 200);
            assertThat(pg.path("total").asLong()).isEqualTo(247L);
            int expectedRows = (p == 12) ? 7 : 20;
            assertThat(pg.path("items").size()).isEqualTo(expectedRows);
            for (JsonNode it : pg.path("items")) {
                assertThat(seenIds.add(it.path("id").asText())).isTrue();
            }
        }
        assertThat(seenIds).hasSize(247);
    }

    @Test
    void be02_portsSearchByCodeAndName_T06ToT10() throws Exception {
        var ops = seedOps();
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        String tag = "P02P" + suffix().toUpperCase();

        var p1 = expect("POST", "/api/ports", ops, Map.of(
                "code", "VN-P001-" + tag, "name", "Cảng Tuần Châu " + tag, "countryCode", "VN"), 201);
        UUID p1Id = UUID.fromString(p1.path("id").asText());
        var p2 = expect("POST", "/api/ports", ops, Map.of(
                "code", "BOTH-" + tag, "name", "Cảng BOTH-" + tag + " Hạ Long", "countryCode", "VN"), 201);
        UUID p2Id = UUID.fromString(p2.path("id").asText());

        // T06: OPS searches lowercase code-only token "vn-p001-<tag>"
        var t06 = expect("GET", "/api/ports?q=" + enc("vn-p001-" + tag.toLowerCase()) + "&page=0&size=20", ops, null, 200);
        assertThat(t06.path("total").asLong()).isEqualTo(1L);
        assertThat(t06.path("items").get(0).path("id").asText()).isEqualTo(p1Id.toString());

        // T07: ASM searches Vietnamese port name, then clears q -> total restored
        var allPorts = expect("GET", "/api/ports?page=0&size=20", asm, null, 200);
        var t07 = expect("GET", "/api/ports?q=" + enc("Tuần Châu " + tag) + "&page=0&size=20", asm, null, 200);
        assertThat(t07.path("total").asLong()).isEqualTo(1L);
        var t07Cleared = expect("GET", "/api/ports?q=&page=0&size=20", asm, null, 200);
        assertThat(t07Cleared.path("total").asLong()).isEqualTo(allPorts.path("total").asLong());

        // T08: Non-existent code -> 0; token matching both code and name -> 1 unique row
        var t08Miss = expect("GET", "/api/ports?q=" + enc("NO-SUCH-PORT-" + tag) + "&page=0&size=20", ops, null, 200);
        assertThat(t08Miss.path("total").asLong()).isZero();
        var t08Both = expect("GET", "/api/ports?q=" + enc("BOTH-" + tag) + "&page=0&size=20", ops, null, 200);
        assertThat(t08Both.path("total").asLong()).isEqualTo(1L);
        assertThat(t08Both.path("items").get(0).path("id").asText()).isEqualTo(p2Id.toString());

        // T09: Unauthorized role FINANCE_OFFICER -> 403; size=101 by OPS -> 400
        expect("GET", "/api/ports?page=0&size=20", finance, null, 403);
        expect("GET", "/api/ports?page=0&size=101", ops, null, 400);

        // T10: Regression on destinations per port (no scope change, no cross-port leak)
        var d1 = expect("POST", "/api/ports/" + p1Id + "/destinations", ops, Map.of(
                "code", "DST1-" + tag, "name", "Điểm đến P1 " + tag, "details", "D1"), 201);
        expect("POST", "/api/ports/" + p2Id + "/destinations", ops, Map.of(
                "code", "DST2-" + tag, "name", "Điểm đến P2 " + tag, "details", "D2"), 201);
        var t10ByName = expect("GET", "/api/ports/" + p1Id + "/destinations?q=" + enc("Điểm đến P1 " + tag), ops, null, 200);
        assertThat(t10ByName.path("total").asLong()).isEqualTo(1L);
        assertThat(t10ByName.path("items").get(0).path("id").asText()).isEqualTo(d1.path("id").asText());
        // Destination search NOT expanded to code (T10 requirement)
        var t10ByCode = expect("GET", "/api/ports/" + p1Id + "/destinations?q=" + enc("DST1-" + tag), ops, null, 200);
        assertThat(t10ByCode.path("total").asLong()).isZero();
    }

    @Test
    void be03_supplierMenuItemCountAndEnabledCount_T11ToT15() throws Exception {
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        UUID sup1Id = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID sup2Id = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var sup1 = seedUser(HumanRole.SUPPLIER, sup1Id);
        var sup2 = seedUser(HumanRole.SUPPLIER, sup2Id);

        // Create offering & 3 products for sup1
        UUID off1 = createOffering(sup1, "SVC-" + suffix().toUpperCase(), "Dining " + suffix(), "SERVICE", "ONBOARD", 20);
        UUID prod1 = createProduct(sup1, "PR1-" + suffix().toUpperCase(), "Món 1");
        UUID prod2 = createProduct(sup1, "PR2-" + suffix().toUpperCase(), "Món 2");
        UUID prod3 = createProduct(sup1, "PR3-" + suffix().toUpperCase(), "Món 3");

        // T11: Menu with 0 items -> item_count=0, enabled_item_count=0, menu still appears
        LocalDate d0 = LocalDate.now().plusDays(10);
        var mEmpty = expect("POST", "/api/supplier/me/menus", sup1, Map.of(
                "offeringId", off1, "name", "Empty Menu",
                "effectiveFrom", d0.toString(), "effectiveTo", d0.plusDays(30).toString()), 201);
        UUID mEmptyId = UUID.fromString(mEmpty.path("id").asText());

        var list1 = expect("GET", "/api/supplier/me/menus?page=0&size=20", sup1, null, 200);
        JsonNode emptyRow = findById(list1.path("items"), mEmptyId);
        assertThat(emptyRow.path("item_count").asInt()).isZero();
        assertThat(emptyRow.path("enabled_item_count").asInt()).isZero();
        assertThat(emptyRow.has("items")).isFalse();

        // T12: 2 enabled + 1 disabled -> item_count=3, enabled_item_count=2, matches detail items.length
        var putRes = expect("PUT", "/api/supplier/me/menus/" + mEmptyId + "/items", sup1, Map.of(
                "revision", mEmpty.path("revision").asLong(),
                "items", List.of(
                        Map.of("productId", prod1, "displayName", "Món 1", "sortOrder", 1, "enabled", true),
                        Map.of("productId", prod2, "displayName", "Món 2", "sortOrder", 2, "enabled", true),
                        Map.of("productId", prod3, "displayName", "Món 3", "sortOrder", 3, "enabled", false))), 200);
        var detail12 = expect("GET", "/api/supplier/me/menus/" + mEmptyId, sup1, null, 200);
        var list12 = expect("GET", "/api/supplier/me/menus?page=0&size=20", sup1, null, 200);
        JsonNode row12 = findById(list12.path("items"), mEmptyId);
        assertThat(row12.path("item_count").asInt()).isEqualTo(3);
        assertThat(row12.path("enabled_item_count").asInt()).isEqualTo(2);
        assertThat(row12.path("item_count").asInt()).isEqualTo(detail12.path("items").size());
        assertThat(row12.path("enabled_item_count").asInt()).isLessThanOrEqualTo(row12.path("item_count").asInt());

        // T13: Second menu version on same offering + another tenant's menu -> isolated counts
        var mV2 = expect("POST", "/api/supplier/me/menus", sup1, Map.of(
                "offeringId", off1, "name", "Menu V2",
                "effectiveFrom", d0.plusDays(40).toString(), "effectiveTo", d0.plusDays(70).toString()), 201);
        UUID mV2Id = UUID.fromString(mV2.path("id").asText());
        expect("PUT", "/api/supplier/me/menus/" + mV2Id + "/items", sup1, Map.of(
                "revision", mV2.path("revision").asLong(),
                "items", List.of(Map.of("productId", prod1, "displayName", "Món V2", "sortOrder", 1, "enabled", false))), 200);

        UUID off2 = createOffering(sup2, "SVC2-" + suffix().toUpperCase(), "Tenant2 Dining", "SERVICE", "ONBOARD", 10);
        UUID p2a = createProduct(sup2, "T2P1-" + suffix().toUpperCase(), "T2 Món 1");
        var mT2 = expect("POST", "/api/supplier/me/menus", sup2, Map.of(
                "offeringId", off2, "name", "Tenant2 Menu",
                "effectiveFrom", d0.toString(), "effectiveTo", d0.plusDays(30).toString()), 201);
        expect("PUT", "/api/supplier/me/menus/" + mT2.path("id").asText() + "/items", sup2, Map.of(
                "revision", mT2.path("revision").asLong(),
                "items", List.of(Map.of("productId", p2a, "displayName", "T2 Món 1", "sortOrder", 1, "enabled", true))), 200);

        var list13 = expect("GET", "/api/supplier/me/menus?page=0&size=20", sup1, null, 200);
        assertThat(list13.path("total").asLong()).isEqualTo(2L);
        assertThat(findById(list13.path("items"), mEmptyId).path("item_count").asInt()).isEqualTo(3);
        assertThat(findById(list13.path("items"), mV2Id).path("item_count").asInt()).isEqualTo(1);
        assertThat(findById(list13.path("items"), mV2Id).path("enabled_item_count").asInt()).isZero();

        // T14: Replace items on mEmptyId (1 enabled item) -> reload list matches detail, total unchanged (2)
        expect("PUT", "/api/supplier/me/menus/" + mEmptyId + "/items", sup1, Map.of(
                "revision", putRes.path("revision").asLong(),
                "items", List.of(Map.of("productId", prod1, "displayName", "Món 1 Updated", "sortOrder", 1, "enabled", true))), 200);
        var list14 = expect("GET", "/api/supplier/me/menus?page=0&size=20", sup1, null, 200);
        assertThat(list14.path("total").asLong()).isEqualTo(2L);
        assertThat(findById(list14.path("items"), mEmptyId).path("item_count").asInt()).isEqualTo(1);
        assertThat(findById(list14.path("items"), mEmptyId).path("enabled_item_count").asInt()).isEqualTo(1);

        // T15: Measure exact SQL count on 1-menu page vs 20-menu page (must be constant, no N+1!)
        int sql1Menu = countSqlDuring(() -> expect("GET", "/api/supplier/me/menus?page=0&size=1", sup1, null, 200));
        for (int i = 3; i <= 20; i++) {
            var mi = expect("POST", "/api/supplier/me/menus", sup1, Map.of(
                    "offeringId", off1, "name", "Perf Menu " + i,
                    "effectiveFrom", d0.plusDays(i * 40L).toString(),
                    "effectiveTo", d0.plusDays(i * 40L + 30).toString()), 201);
            expect("PUT", "/api/supplier/me/menus/" + mi.path("id").asText() + "/items", sup1, Map.of(
                    "revision", mi.path("revision").asLong(),
                    "items", List.of(Map.of("productId", prod1, "displayName", "Perf Item " + i, "sortOrder", 1, "enabled", true))), 200);
        }
        int sql20Menus = countSqlDuring(() -> {
            var r20 = expect("GET", "/api/supplier/me/menus?page=0&size=20", sup1, null, 200);
            assertThat(r20.path("items").size()).isEqualTo(20);
            for (JsonNode n : r20.path("items")) {
                assertThat(n.has("items")).isFalse();
                assertThat(n.path("item_count").asInt()).isGreaterThanOrEqualTo(1);
            }
        });
        System.out.printf("P02_BENCHMARK T15 (BE03): sql_1_menu=%d, sql_20_menus=%d%n", sql1Menu, sql20Menus);
        assertThat(sql20Menus).isEqualTo(sql1Menu);
    }

    @Test
    void be04_onboardPlacementCandidatesAndAsIsEdgeCases_T16ToT24() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var ops = seedOps();
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var staff = seedUser(HumanRole.STAFF_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var passenger = seedUser(HumanRole.PASSENGER, null);

        // Provision 2 ships: shipA (operatingCapacity=40, areas: ACT_AREA cap=20/model=25, SVC_AREA cap=15/model=20, INACT_AREA)
        var shipA = provisionShipWithAreas(admin, shipMgr, 40);
        var shipB = provisionShipWithAreas(admin, shipMgr, 40);

        String tag = "P02C" + suffix().toUpperCase();

        // Active SERVICE_ACTIVITY supplier + Crew supplier + Inactive SERVICE_ACTIVITY supplier
        UUID activeSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_ACTIVITY", "ONBOARD_SERVICE", "SHORE_ACTIVITY"));
        var activeSupUser = seedUser(HumanRole.SUPPLIER, activeSupId);
        UUID inactiveSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_ACTIVITY", "ONBOARD_SERVICE"));
        var inactiveSupUser = seedUser(HumanRole.SUPPLIER, inactiveSupId);
        UUID crewSupId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW"));

        // Seed offerings:
        // 1. SHIP_INCLUDED ACTIVITY ACTIVE cap=10
        var shipAct = expect("POST", "/api/internal/ship-activities", asm, Map.of(
                "code", "SHPACT-" + tag, "name", "Yoga Nội Bộ " + tag, "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 10, "requiresReservation", false), 201);
        UUID shipActId = UUID.fromString(shipAct.path("id").asText());
        expect("POST", "/api/internal/ship-activities/" + shipActId + "/activate", asm, Map.of("revision", 0), 200);

        // 2. SUPPLIER ACTIVITY ACTIVE cap=20 (exact boundary == area cap 20)
        UUID supActActiveId = createOffering(activeSupUser, "SUPACT-" + tag, "Kayak Biển " + tag, "ACTIVITY", "ONBOARD", 20);
        expect("POST", "/api/supplier/me/offerings/" + supActActiveId + "/activate", activeSupUser, Map.of("revision", 0), 200);

        // 3. SUPPLIER ACTIVITY DRAFT cap=null (Option A: DRAFT kept, null capacity preserved!)
        UUID supActDraftNullId = createOffering(activeSupUser, "DRFACT-" + tag, "Workshop Nháp " + tag, "ACTIVITY", "ONBOARD", null);

        // 4. SUPPLIER ACTIVITY RETIRED -> must be excluded
        UUID supActRetiredId = createOffering(activeSupUser, "RETACT-" + tag, "Retired Act " + tag, "ACTIVITY", "ONBOARD", 5);
        expect("POST", "/api/supplier/me/offerings/" + supActRetiredId + "/retire", activeSupUser, Map.of("revision", 0), 200);

        // 5. SUPPLIER ONSHORE ACTIVITY -> must be excluded
        UUID supOnshoreId = createOffering(activeSupUser, "SHORE-" + tag, "Shore Tour " + tag, "ACTIVITY", "ONSHORE", 10);

        // 6. SUPPLIER ACTIVITY exceeding area cap by 1 (cap=21 > area cap 20) -> excluded
        UUID supActOverAreaId = createOffering(activeSupUser, "OVRAREA-" + tag, "Over Area " + tag, "ACTIVITY", "ONBOARD", 21);

        // 7. SUPPLIER SERVICE ACTIVE cap=15 (exact boundary == svc area cap 15)
        UUID supSvcId = createOffering(activeSupUser, "SUPSVC-" + tag, "Spa Thư Giãn " + tag, "SERVICE", "ONBOARD", 15);
        expect("POST", "/api/supplier/me/offerings/" + supSvcId + "/activate", activeSupUser, Map.of("revision", 0), 200);

        // 8. Inactive supplier offering -> deactivate supplier after creating offering
        UUID inactOffId = createOffering(inactiveSupUser, "INACT-" + tag, "Inactive Sup Act " + tag, "ACTIVITY", "ONBOARD", 8);
        var inactProfile = expect("GET", "/api/suppliers/" + inactiveSupId, asm, null, 200);
        expect("POST", "/api/suppliers/" + inactiveSupId + "/deactivate", asm, Map.of("revision", inactProfile.path("revision").asLong()), 200);

        // T16 & T18 & T21: Query ACTIVITY_SPACE with q=tag
        String baseActUrl = "/api/ships/" + shipA.shipId() + "/offering-placement-candidates?modelVersionId="
                + shipA.versionId() + "&shipAreaId=" + shipA.actAreaId();
        var t16 = expect("GET", baseActUrl + "&q=" + enc(tag) + "&page=0&size=20", asm, null, 200);
        Set<String> actIds = new HashSet<>();
        for (JsonNode n : t16.path("items")) {
            assertThat(actIds.add(n.path("id").asText())).isTrue();
            // Zero price, commission, contract, or contact fields leaked
            assertThat(n.has("priceVnd")).isFalse();
            assertThat(n.has("commissionRate")).isFalse();
            assertThat(n.has("contactEmail")).isFalse();
        }
        assertThat(actIds).containsExactlyInAnyOrder(
                shipActId.toString(), supActActiveId.toString(), supActDraftNullId.toString());
        assertThat(actIds).doesNotContain(
                supActRetiredId.toString(), supOnshoreId.toString(), supActOverAreaId.toString(),
                supSvcId.toString(), inactOffId.toString());
        // Verify null capacity preserved (not 0) & SHIP_INCLUDED has null supplier fields
        JsonNode shipNode = findById(t16.path("items"), shipActId);
        assertThat(shipNode.path("sourceType").asText()).isEqualTo("SHIP_INCLUDED");
        assertThat(shipNode.path("supplierId").isNull()).isTrue();
        assertThat(shipNode.path("supplierName").isNull()).isTrue();
        JsonNode draftNode = findById(t16.path("items"), supActDraftNullId);
        assertThat(draftNode.path("status").asText()).isEqualTo("DRAFT");
        assertThat(draftNode.path("capacity").isNull()).isTrue();

        // T17: Switch to SERVICE area -> returns SERVICE offering only, excludes ACTIVITY/ONSHORE/RETIRED
        String baseSvcUrl = "/api/ships/" + shipA.shipId() + "/offering-placement-candidates?modelVersionId="
                + shipA.versionId() + "&shipAreaId=" + shipA.svcAreaId();
        var t17 = expect("GET", baseSvcUrl + "&q=" + enc(tag) + "&page=0&size=20", asm, null, 200);
        assertThat(t17.path("total").asLong()).isEqualTo(1L);
        assertThat(t17.path("items").get(0).path("id").asText()).isEqualTo(supSvcId.toString());
        assertThat(t17.path("items").get(0).path("kind").asText()).isEqualTo("SERVICE");

        // T19: Wrong modelVersionId, area from another ship, inactive area -> ACTIVITY_AREA_MODEL_MISMATCH (422); unknown ship -> 404; size=101 -> 400
        var wrongVer = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placement-candidates?modelVersionId="
                + UUID.randomUUID() + "&shipAreaId=" + shipA.actAreaId(), asm, null, 422);
        assertThat(wrongVer.path("code").asText()).isEqualTo("ACTIVITY_AREA_MODEL_MISMATCH");

        var wrongShipArea = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placement-candidates?modelVersionId="
                + shipA.versionId() + "&shipAreaId=" + shipB.actAreaId(), asm, null, 422);
        assertThat(wrongShipArea.path("code").asText()).isEqualTo("ACTIVITY_AREA_MODEL_MISMATCH");

        var inactArea = expect("GET", "/api/ships/" + shipA.shipId() + "/offering-placement-candidates?modelVersionId="
                + shipA.versionId() + "&shipAreaId=" + shipA.inactAreaId(), asm, null, 422);
        assertThat(inactArea.path("code").asText()).isEqualTo("ACTIVITY_AREA_MODEL_MISMATCH");

        expect("GET", "/api/ships/" + UUID.randomUUID() + "/offering-placement-candidates?modelVersionId="
                + shipA.versionId() + "&shipAreaId=" + shipA.actAreaId(), asm, null, 404);
        expect("GET", baseActUrl + "&size=101", asm, null, 400);

        // T20: Reject ALL non-ASM roles including OPS, ADMIN, SUPPLIER, SHIP_MANAGER, CRUISE_MANAGER, STAFF_MANAGER, FINANCE, PASSENGER
        for (Actor denied : List.of(admin, ops, shipMgr, cm, staff, finance, activeSupUser, passenger)) {
            expect("GET", baseActUrl, denied, null, 403);
        }

        // T21 + AS-IS Edge Case 1: Place supActActiveId in shipA.actAreaId -> 201; duplicate POST same (ship, offering, area) -> 409 Conflict!
        expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", supActActiveId, "modelVersionId", shipA.versionId(), "shipAreaId", shipA.actAreaId()), 201);
        expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", supActActiveId, "modelVersionId", shipA.versionId(), "shipAreaId", shipA.actAreaId()), 409);
        // Offering already placed on shipA still appears as candidate on shipB (not auto-excluded across areas/ships)
        var t21OtherShip = expect("GET", "/api/ships/" + shipB.shipId() + "/offering-placement-candidates?modelVersionId="
                + shipB.versionId() + "&shipAreaId=" + shipB.actAreaId() + "&q=" + enc("SUPACT-" + tag), asm, null, 200);
        assertThat(t21OtherShip.path("total").asLong()).isEqualTo(1L);

        // AS-IS Edge Case 2: Supplier deactivated between GET and POST -> POST currently returns 201 with operationallyEligible=false
        var edge2 = expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", inactOffId, "modelVersionId", shipA.versionId(), "shipAreaId", shipA.actAreaId()), 201);
        assertThat(edge2.path("operationallyEligible").asBoolean()).isFalse();

        // T22: Search by code & non-matching query returns 200 with empty items and total=0
        var t22Code = expect("GET", baseActUrl + "&q=" + enc("DRFACT-" + tag) + "&page=0&size=20", asm, null, 200);
        assertThat(t22Code.path("total").asLong()).isEqualTo(1L);
        assertThat(t22Code.path("items").get(0).path("id").asText()).isEqualTo(supActDraftNullId.toString());
        var t22Empty = expect("GET", baseActUrl + "&q=" + enc("NO-MATCH-" + tag) + "&page=0&size=20", asm, null, 200);
        assertThat(t22Empty.path("total").asLong()).isZero();
        assertThat(t22Empty.path("items")).isEmpty();

        // T23: Offering retired after GET before POST -> POST re-validates and rejects with 409
        expect("POST", "/api/supplier/me/offerings/" + supActDraftNullId + "/retire", activeSupUser, Map.of("revision", 0), 200);
        expect("POST", "/api/ships/" + shipA.shipId() + "/offering-placements", asm, Map.of(
                "offeringId", supActDraftNullId, "modelVersionId", shipA.versionId(), "shipAreaId", shipA.actAreaId()), 409);

        // T24: Measure exact SQL count with 1 supplier vs 50 suppliers (must NOT grow linearly!)
        int sql1Sup = countSqlDuring(() -> expect("GET", baseActUrl + "&q=" + enc(tag) + "&page=0&size=20", asm, null, 200));
        String benchTag = "B50" + suffix().toUpperCase();
        String encodedBenchPw = passwords.encode(PASSWORD);
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            for (int i = 1; i <= 50; i++) {
                UUID sid = UUID.randomUUID();
                UUID suid = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO casms_core.supplier(id, code, name, kind, status, created_by, updated_by)
                        VALUES (?, ?, ?, 'SERVICE_ACTIVITY', 'DRAFT', ?, ?)
                        """, sid, benchTag + "-S" + i, "Bench Supplier " + i, asm.id(), asm.id());
                jdbc.update("INSERT INTO casms_core.supplier_capability(supplier_id, capability) VALUES (?, 'ONBOARD_ACTIVITY')", sid);
                jdbc.update("UPDATE casms_core.supplier SET status = 'ACTIVE', updated_by = ? WHERE id = ?", asm.id(), sid);
                jdbc.update("""
                        INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                        VALUES (?, ?, ?, 'SUPPLIER', 'ACTIVE')
                        """, suid, "bench_" + benchTag.toLowerCase() + "_" + i, encodedBenchPw);
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", suid, sid);
                UUID oid = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO casms_core.offering(id, supplier_id, source_type, kind, code, name,
                            location_type, capacity, requires_reservation, status, created_by, updated_by)
                        VALUES (?, ?, 'SUPPLIER', 'ACTIVITY', ?, ?, 'ONBOARD', 10, false, 'DRAFT', ?, ?)
                        """, oid, sid, benchTag + "-O" + i, "Bench Act " + benchTag + " " + i, suid, suid);
                jdbc.update("UPDATE casms_core.offering SET status = 'ACTIVE', updated_by = ? WHERE id = ?", suid, oid);
            }
        });
        int sql50Sups = countSqlDuring(() -> {
            var r50 = expect("GET", baseActUrl + "&q=" + enc(benchTag) + "&page=0&size=20", asm, null, 200);
            assertThat(r50.path("total").asLong()).isEqualTo(50L);
            assertThat(r50.path("items").size()).isEqualTo(20);
        });
        System.out.printf("P02_BENCHMARK T24 (BE04): sql_1_supplier=%d, sql_50_suppliers=%d%n", sql1Sup, sql50Sups);
        assertThat(sql50Sups).isEqualTo(sql1Sup);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private int countSqlDuring(ThrowingRunnable action) throws Exception {
        SQL_COUNTER.set(0);
        COUNTING_ENABLED = true;
        try {
            action.run();
            return SQL_COUNTER.get();
        } finally {
            COUNTING_ENABLED = false;
        }
    }

    private record ShipFixture(UUID shipId, UUID versionId, UUID actAreaId, UUID svcAreaId, UUID inactAreaId) {}

    private ShipFixture provisionShipWithAreas(Actor admin, Actor shipMgr, int shipCap) throws Exception {
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", shipCap,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(
                        Map.of("code", "ACT1", "deckCode", "D1", "name", "Activity Deck", "areaType", "ACTIVITY_SPACE",
                                "capacity", 25, "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "SVC1", "deckCode", "D1", "name", "Spa Zone", "areaType", "SERVICE",
                                "capacity", 20, "geometry", Map.of("worldMatrix", IDENTITY)),
                        Map.of("code", "INA1", "deckCode", "D1", "name", "Closed Hall", "areaType", "ACTIVITY_SPACE",
                                "capacity", 20, "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "MP2-" + suffix().toUpperCase(), "name", "P02 Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "SP2-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "P02 Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", shipCap), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());

        var areas = expect("GET", "/api/ships/" + shipId + "/areas?page=0&size=20", shipMgr, null, 200).path("items");
        UUID actId = null, svcId = null, inactId = null;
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
            } else if ("INA1".equals(code)) {
                expect("PATCH", "/api/ships/" + shipId + "/areas/" + aid, shipMgr,
                        Map.of("operatingCapacity", 15, "status", "INACTIVE", "revision", rev), 200);
                inactId = aid;
            }
        }
        return new ShipFixture(shipId, verId, actId, svcId, inactId);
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

    private UUID createProduct(Actor supUser, String code, String name) throws Exception {
        var res = expect("POST", "/api/supplier/me/products", supUser, Map.of(
                "code", code, "name", name, "unit", "portion"), 201);
        return UUID.fromString(res.path("id").asText());
    }

    private Actor seedUser(HumanRole role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "p02_" + role.name().toLowerCase() + "_" + suffix();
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

    private Actor seedOps() throws Exception {
        var ops = seedUser(HumanRole.OPERATIONS_MANAGER, null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : FLEET) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    ops.id(), cap);
        }
        return ops;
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
