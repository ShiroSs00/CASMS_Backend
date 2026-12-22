package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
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
@Import(PostgresOpsSupplierR2HardeningTest.SqlCountingConfig.class)
class PostgresOpsSupplierR2HardeningTest {
    private static final String PASSWORD = "OpsR2#Password2026!";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    static final AtomicInteger SQL_COUNTER = new AtomicInteger(0);
    static volatile boolean COUNTING_ENABLED = false;

    @TestConfiguration
    static class SqlCountingConfig {
        @Bean
        static BeanPostProcessor opsR2SqlCountingDataSourcePostProcessor() {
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
    @Autowired CatalogTime catalogTime;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private record Actor(UUID id, String username, String token) {}

    @Test
    void beS01_accentInsensitiveAndCodeSearch_shipsOfferingsProducts() throws Exception {
        var admin = seedFleetActor(HumanRole.ADMIN);
        var ops = seedFleetActor(HumanRole.OPERATIONS_MANAGER);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var sm = seedFleetActor(HumanRole.SHIP_MANAGER);
        String tag = "R2S1" + suffix().toUpperCase();

        // Provision 3 ships including Vietnamese accents + Đ/đ
        UUID ship1 = provisionShip(admin, sm, "OCV-02-" + tag, "Tàu Sóng Xanh Đà Nẵng " + tag);
        UUID ship2 = provisionShip(admin, sm, "OCV-03-" + tag, "Tàu Bình Minh Hạ Long " + tag);
        UUID ship3 = provisionShip(admin, sm, "OCV-04-" + tag, "Tàu Hoàng Hôn Phú Quốc " + tag);

        // Search ship by code (case-insensitive)
        var byCode = expect("GET", "/api/ships?q=" + enc("ocv-02-" + tag.toLowerCase()) + "&page=0&size=20", ops, null, 200);
        assertThat(byCode.path("total").asLong()).isEqualTo(1L);
        assertThat(byCode.path("items").get(0).path("id").asText()).isEqualTo(ship1.toString());

        // Search ship by accentless Vietnamese + Đ/đ folding
        var byAccentless = expect("GET", "/api/ships?q=" + enc("Song Xanh Da Nang " + tag) + "&page=0&size=20", ops, null, 200);
        assertThat(byAccentless.path("total").asLong()).isEqualTo(1L);
        assertThat(byAccentless.path("items").get(0).path("id").asText()).isEqualTo(ship1.toString());

        // Search ship by accented Vietnamese
        var byAccented = expect("GET", "/api/ships?q=" + enc("Sóng Xanh Đà Nẵng " + tag) + "&page=0&size=20", ops, null, 200);
        assertThat(byAccented.path("total").asLong()).isEqualTo(1L);
        assertThat(byAccented.path("items").get(0).path("id").asText()).isEqualTo(ship1.toString());

        // Literal % and _ must NOT act as SQL wildcards
        assertThat(expect("GET", "/api/ships?q=" + enc("%") + "&page=0&size=20", ops, null, 200).path("total").asLong()).isZero();
        assertThat(expect("GET", "/api/ships?q=" + enc("____" + tag) + "&page=0&size=20", ops, null, 200).path("total").asLong()).isZero();

        // q > 100 chars -> 400; unsupported filter -> 400
        expect("GET", "/api/ships?q=" + "a".repeat(101), ops, null, 400);
        expect("GET", "/api/ships?unknownFilter=1", ops, null, 400);

        // Paging stability (size=2 over 3 tag-matched ships -> page 0 has 2, page 1 has 1, zero overlap)
        var p0 = expect("GET", "/api/ships?q=" + enc(tag) + "&page=0&size=2", ops, null, 200);
        var p1 = expect("GET", "/api/ships?q=" + enc(tag) + "&page=1&size=2", ops, null, 200);
        assertThat(p0.path("total").asLong()).isEqualTo(3L);
        assertThat(p1.path("total").asLong()).isEqualTo(3L);
        Set<String> seen = new HashSet<>();
        p0.path("items").forEach(n -> assertThat(seen.add(n.path("id").asText())).isTrue());
        p1.path("items").forEach(n -> assertThat(seen.add(n.path("id").asText())).isTrue());
        assertThat(seen).containsExactlyInAnyOrder(ship1.toString(), ship2.toString(), ship3.toString());

        // Supplier own offerings & products search by code AND accentless Vietnamese
        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var sup = seedUser(HumanRole.SUPPLIER, supId);
        UUID offId = createOffering(sup, "FNB-" + tag, "Nhà Hàng Hải Sản Đảo Ngọc " + tag, "SERVICE", "ONBOARD", 30);
        UUID prodId = createProduct(sup, "PRD-" + tag, "Tôm Hùm Nướng Phô Mai " + tag);

        var offByCode = expect("GET", "/api/supplier/me/offerings?q=" + enc("fnb-" + tag.toLowerCase()), sup, null, 200);
        assertThat(offByCode.path("total").asLong()).isEqualTo(1L);
        assertThat(offByCode.path("items").get(0).path("id").asText()).isEqualTo(offId.toString());

        var offByAccentless = expect("GET", "/api/supplier/me/offerings?q=" + enc("Hai San Dao Ngoc " + tag), sup, null, 200);
        assertThat(offByAccentless.path("total").asLong()).isEqualTo(1L);
        assertThat(offByAccentless.path("items").get(0).path("id").asText()).isEqualTo(offId.toString());

        var prodByCode = expect("GET", "/api/supplier/me/products?q=" + enc("prd-" + tag.toLowerCase()), sup, null, 200);
        assertThat(prodByCode.path("total").asLong()).isEqualTo(1L);
        assertThat(prodByCode.path("items").get(0).path("id").asText()).isEqualTo(prodId.toString());

        var prodByAccentless = expect("GET", "/api/supplier/me/products?q=" + enc("Tom Hum Nuong Pho Mai " + tag), sup, null, 200);
        assertThat(prodByAccentless.path("total").asLong()).isEqualTo(1L);
        assertThat(prodByAccentless.path("items").get(0).path("id").asText()).isEqualTo(prodId.toString());
    }

    @Test
    void beS02_supplierMenuIntegrityAndVersioning() throws Exception {
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        UUID sup1Id = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID sup2Id = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var sup1 = seedUser(HumanRole.SUPPLIER, sup1Id);
        var sup2 = seedUser(HumanRole.SUPPLIER, sup2Id);

        LocalDate today = catalogTime.today();
        UUID contractId = createActiveContract(asm, finance, sup1Id, today.minusDays(2), today.plusMonths(6));
        UUID off1 = createActiveOfferingWithApprovedRate(finance, sup1, sup1Id, contractId, "OFF-" + suffix().toUpperCase(),
                "Dining " + suffix(), today.minusDays(2), today.plusDays(60));
        UUID p1 = createProduct(sup1, "P1-" + suffix().toUpperCase(), "Món 1");
        UUID p2 = createProduct(sup1, "P2-" + suffix().toUpperCase(), "Món 2");
        UUID foreignProd = createProduct(sup2, "FP-" + suffix().toUpperCase(), "Foreign");

        var menu = expect("POST", "/api/supplier/me/menus", sup1, Map.of(
                "offeringId", off1, "name", "Thực đơn tối",
                "effectiveFrom", today.minusDays(2).toString(),
                "effectiveTo", today.plusDays(30).toString()), 201);
        UUID menuId = UUID.fromString(menu.path("id").asText());
        long rev0 = menu.path("revision").asLong();

        // Cross-supplier isolation -> 404
        expect("GET", "/api/supplier/me/menus/" + menuId, sup2, null, 404);

        // Populate 2 items (1 enabled, 1 disabled)
        var afterPut = expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", sup1, Map.of(
                "revision", rev0,
                "items", List.of(
                        Map.of("productId", p1, "displayName", "Món 1", "sortOrder", 1, "enabled", true),
                        Map.of("productId", p2, "displayName", "Món 2", "sortOrder", 2, "enabled", false))), 200);
        long rev1 = afterPut.path("revision").asLong();

        // Stale revision -> 409
        expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", sup1, Map.of(
                "revision", rev1 + 99,
                "items", List.of(Map.of("productId", p1, "displayName", "Stale", "sortOrder", 1, "enabled", true))), 409);

        // Foreign productId -> rejected AND existing 2 items preserved (atomic rollback)
        expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", sup1, Map.of(
                "revision", rev1,
                "items", List.of(Map.of("productId", foreignProd, "displayName", "Bad", "sortOrder", 1, "enabled", true))), 404);
        var afterFailedPut = expect("GET", "/api/supplier/me/menus/" + menuId, sup1, null, 200);
        assertThat(afterFailedPut.path("items").size()).isEqualTo(2);

        // Publish v1 -> ACTIVE; editing items on ACTIVE menu must return 409
        var published = expect("POST", "/api/supplier/me/menus/" + menuId + "/publish", sup1, Map.of("revision", rev1), 200);
        assertThat(published.path("status").asText()).isEqualTo("ACTIVE");
        long revPub = published.path("revision").asLong();
        expect("PUT", "/api/supplier/me/menus/" + menuId + "/items", sup1, Map.of(
                "revision", revPub,
                "items", List.of(Map.of("productId", p1, "displayName", "MutateActive", "sortOrder", 1, "enabled", true))), 409);

        // Create v2 from published v1 -> independent DRAFT while v1 stays ACTIVE
        var v2 = expect("POST", "/api/supplier/me/menus/" + menuId + "/versions", sup1, Map.of("revision", revPub), 201);
        assertThat(v2.path("status").asText()).isEqualTo("DRAFT");
        assertThat(v2.path("version").asInt()).isEqualTo(2);
        var v1Check = expect("GET", "/api/supplier/me/menus/" + menuId, sup1, null, 200);
        assertThat(v1Check.path("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void beS03_roleObjectScopeAndNegativeApiGuards() throws Exception {
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        UUID svcSupId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID crewSupId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW"));
        var svcSup = seedUser(HumanRole.SUPPLIER, svcSupId);
        var crewSup = seedUser(HumanRole.SUPPLIER, crewSupId);

        // Create an active contract (> 3 months) for SERVICE_ACTIVITY supplier so proposeTeam hits guard_team DB trigger
        LocalDate today = catalogTime.today();
        UUID contractId = createActiveContract(asm, finance, svcSupId, today.minusDays(2), today.plusMonths(6));

        // SERVICE_ACTIVITY supplier proposing a CREW team -> blocked by DB guard_team (409)
        expect("POST", "/api/supplier/me/teams", svcSup, Map.of(
                "contractId", contractId,
                "code", "TM-" + suffix().toUpperCase(),
                "name", "Illegal Crew",
                "teamType", "SHIP_CREW",
                "headcount", 5,
                "pricePerDayVnd", 1000000), 409);

        // CREW supplier creating product or offering -> blocked by DB guards (409)
        expect("POST", "/api/supplier/me/products", crewSup, Map.of(
                "code", "PR-" + suffix().toUpperCase(), "name", "Illegal Product", "unit", "pcs"), 409);
        expect("POST", "/api/supplier/me/offerings", crewSup, Map.of(
                "code", "OF-" + suffix().toUpperCase(), "name", "Illegal Offering",
                "kind", "SERVICE", "locationType", "ONBOARD", "requiresReservation", false, "capacity", 10), 409);

        // Cross-supplier raw ID denial -> 404
        UUID svcProd = createProduct(svcSup, "OWN-" + suffix().toUpperCase(), "Own Product");
        UUID svcOff = createOffering(svcSup, "OWN-" + suffix().toUpperCase(), "Own Offering", "SERVICE", "ONBOARD", 10);
        expect("GET", "/api/supplier/me/products/" + svcProd, crewSup, null, 404);
        expect("GET", "/api/supplier/me/offerings/" + svcOff, crewSup, null, 404);

        // /api/supplier/me/shore-confirmation-cruises returns 0 cruises for brand-new isolated suppliers
        var svcCruises = expect("GET", "/api/supplier/me/shore-confirmation-cruises", svcSup, null, 200);
        assertThat(svcCruises.path("total").asLong()).isZero();
        assertThat(svcCruises.path("items")).isEmpty();
    }

    @Test
    void beS04_supplierAnalyticsActiveMenusBoundary() throws Exception {
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        UUID sup1Id = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        UUID sup2Id = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var sup1 = seedUser(HumanRole.SUPPLIER, sup1Id);
        var sup2 = seedUser(HumanRole.SUPPLIER, sup2Id);

        LocalDate today = catalogTime.today();
        UUID c1 = createActiveContract(asm, finance, sup1Id, today.minusDays(2), today.plusMonths(6));
        UUID c2 = createActiveContract(asm, finance, sup2Id, today.minusDays(2), today.plusMonths(6));

        UUID off1Current = createActiveOfferingWithApprovedRate(finance, sup1, sup1Id, c1, "AN1A-" + suffix().toUpperCase(), "Analytics Dining 1A", today.minusDays(2), today.plusDays(60));
        UUID off1Draft = createActiveOfferingWithApprovedRate(finance, sup1, sup1Id, c1, "AN1C-" + suffix().toUpperCase(), "Analytics Dining 1C", today.minusDays(2), today.plusDays(60));
        UUID off1Retired = createActiveOfferingWithApprovedRate(finance, sup1, sup1Id, c1, "AN1D-" + suffix().toUpperCase(), "Analytics Dining 1D", today.minusDays(2), today.plusDays(60));
        UUID off2Current = createActiveOfferingWithApprovedRate(finance, sup2, sup2Id, c2, "AN2A-" + suffix().toUpperCase(), "Analytics Dining 2A", today.minusDays(2), today.plusDays(60));

        UUID p1 = createProduct(sup1, "AP1-" + suffix().toUpperCase(), "Dish 1");
        UUID p2 = createProduct(sup2, "AP2-" + suffix().toUpperCase(), "Dish 2");

        // 1) ACTIVE menu within effective window [today-2, today+10] -> MUST BE COUNTED
        var mCurrent = createAndPopulateMenu(sup1, off1Current, p1, "Active Current", today.minusDays(2), today.plusDays(10));
        expect("POST", "/api/supplier/me/menus/" + mCurrent.id() + "/publish", sup1, Map.of("revision", mCurrent.rev()), 200);

        // 2) DRAFT menu within window -> MUST NOT BE COUNTED
        createAndPopulateMenu(sup1, off1Draft, p1, "Draft Current", today.minusDays(2), today.plusDays(10));

        // 3) RETIRED menu within window -> MUST NOT BE COUNTED
        var mRetired = createAndPopulateMenu(sup1, off1Retired, p1, "Retired Current", today.minusDays(2), today.plusDays(10));
        var pubRet = expect("POST", "/api/supplier/me/menus/" + mRetired.id() + "/publish", sup1, Map.of("revision", mRetired.rev()), 200);
        expect("POST", "/api/supplier/me/menus/" + mRetired.id() + "/retire", sup1, Map.of("revision", pubRet.path("revision").asLong()), 200);

        // 4) Second supplier's ACTIVE menu within window -> MUST NOT leak into sup1
        var mOther = createAndPopulateMenu(sup2, off2Current, p2, "Other Supplier Active", today.minusDays(2), today.plusDays(10));
        expect("POST", "/api/supplier/me/menus/" + mOther.id() + "/publish", sup2, Map.of("revision", mOther.rev()), 200);

        // Verify BOTH /api/supplier/me/analytics AND /api/internal/suppliers/{id}/dashboard report activeMenus == 1
        var ownAnalytics = expect("GET", "/api/supplier/me/analytics", sup1, null, 200);
        assertThat(ownAnalytics.path("activeMenus").asInt()).isEqualTo(1);

        var asmDash = expect("GET", "/api/internal/suppliers/" + sup1Id + "/dashboard", asm, null, 200);
        assertThat(asmDash.path("activeMenus").asInt()).isEqualTo(1);
    }

    @Test
    void beO01_cruiseSummaryParityPerformanceAndValidation() throws Exception {
        var admin = seedFleetActor(HumanRole.ADMIN);
        var ops = seedFleetActor(HumanRole.OPERATIONS_MANAGER);
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var sm1 = seedFleetActor(HumanRole.SHIP_MANAGER);
        var sm2 = seedFleetActor(HumanRole.SHIP_MANAGER);
        String tag = "R2O1" + suffix().toUpperCase();

        UUID modelVerId = createShipModelVersion(admin);
        UUID ship1 = provisionShipOnVersion(sm1, modelVerId, "SH1-" + tag, "Ship One " + tag);
        UUID ship2 = provisionShipOnVersion(sm2, modelVerId, "SH2-" + tag, "Ship Two " + tag);

        var port1 = expect("POST", "/api/ports", ops, Map.of(
                "code", "PT1-" + tag, "name", "Cảng R2 Một " + tag, "countryCode", "VN"), 201);
        var port2 = expect("POST", "/api/ports", ops, Map.of(
                "code", "PT2-" + tag, "name", "Cảng R2 Hai " + tag, "countryCode", "VN"), 201);
        UUID port1Id = UUID.fromString(port1.path("id").asText());
        UUID port2Id = UUID.fromString(port2.path("id").asText());
        expect("PATCH", "/api/ports/" + port1Id, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.950000"), "longitude", new BigDecimal("107.070000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth 1"), 200);
        expect("PATCH", "/api/ports/" + port2Id, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.720000"), "longitude", new BigDecimal("107.050000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth 2"), 200);
        LocalDate d0 = catalogTime.today().plusDays(30);
        UUID legVerId = UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", port1Id.toString()),
                Map.entry("destinationPortId", port2Id.toString()),
                Map.entry("shipModelVersionId", modelVerId.toString()),
                Map.entry("confirmedTravelMinutes", 120),
                Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", new BigDecimal("18.5")),
                Map.entry("effectiveFrom", d0.minusDays(20).toString()),
                Map.entry("effectiveTo", d0.plusDays(120).toString()),
                Map.entry("sourceReference", "VN-CHART-R2"),
                Map.entry("confirmedByExternal", "Maritime Bureau"),
                Map.entry("confirmedAt", Instant.now().toString())), 201).path("id").asText());
        UUID tplId = UUID.fromString(expect("POST", "/api/cruise-templates", ops, Map.of(
                "code", "TPL-" + tag, "name", "Template R2 " + tag, "durationDays", 3), 201).path("id").asText());
        UUID tplVerId = UUID.fromString(expect("POST", "/api/cruise-templates/" + tplId + "/versions", ops, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", port1Id.toString(),
                                "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 2040,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30,
                                "shipPortFeeVnd", 1_000_000L),
                        Map.of("seq", 2, "portId", port2Id.toString(),
                                "arrivalOffsetMinutes", 2220, "departureOffsetMinutes", 3480,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30,
                                "shipPortFeeVnd", 1_000_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2,
                        "routeLegVersionId", legVerId.toString()))), 201).path("id").asText());

        Instant base = d0.atTime(8, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        UUID c1 = createDraftCruise(cm, ship1, tplId, tplVerId, "CR1-" + tag, "Hành trình Sóng Xanh Đà Nẵng " + tag, base, base.plus(3480, ChronoUnit.MINUTES));
        UUID c2 = createDraftCruise(cm, ship1, tplId, tplVerId, "CR2-" + tag, "Hành trình Hạ Long " + tag, base.plus(5, ChronoUnit.DAYS), base.plus(5, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID c3 = createDraftCruise(cm, ship1, tplId, tplVerId, "CR3-" + tag, "Hành trình Nha Trang " + tag, base.plus(10, ChronoUnit.DAYS), base.plus(10, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID c4 = createDraftCruise(cm, ship2, tplId, tplVerId, "CR4-" + tag, "Hành trình Phú Quốc " + tag, base.plus(15, ChronoUnit.DAYS), base.plus(15, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID c5 = createDraftCruise(cm, ship2, tplId, tplVerId, "CR5-" + tag, "Hành trình Côn Đảo " + tag, base.plus(20, ChronoUnit.DAYS), base.plus(20, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));

        // 1) Parity between GET /api/cruises/summary and GET /api/cruises for SHIP_MANAGER (sm1 sees only ship1's 3 cruises)
        var legacySm1 = expect("GET", "/api/cruises", sm1, null, 200);
        var summarySm1 = expect("GET", "/api/cruises/summary?page=0&size=50", sm1, null, 200);
        assertThat(summarySm1.path("total").asLong()).isEqualTo(legacySm1.size());
        Set<String> legacySm1Ids = new HashSet<>();
        legacySm1.forEach(n -> legacySm1Ids.add(n.path("id").asText()));
        Set<String> summarySm1Ids = new HashSet<>();
        summarySm1.path("items").forEach(n -> summarySm1Ids.add(n.path("id").asText()));
        assertThat(summarySm1Ids).isEqualTo(legacySm1Ids);
        assertThat(summarySm1Ids).contains(c1.toString(), c2.toString(), c3.toString());
        assertThat(summarySm1Ids).doesNotContain(c4.toString(), c5.toString());

        // 2) Accentless Vietnamese search & code search on /api/cruises/summary
        var byAccentless = expect("GET", "/api/cruises/summary?q=" + enc("Song Xanh Da Nang " + tag) + "&page=0&size=20", ops, null, 200);
        assertThat(byAccentless.path("total").asLong()).isEqualTo(1L);
        assertThat(byAccentless.path("items").get(0).path("id").asText()).isEqualTo(c1.toString());

        var byCode = expect("GET", "/api/cruises/summary?q=" + enc("cr4-" + tag.toLowerCase()) + "&page=0&size=20", ops, null, 200);
        assertThat(byCode.path("total").asLong()).isEqualTo(1L);
        assertThat(byCode.path("items").get(0).path("id").asText()).isEqualTo(c4.toString());

        // 3) Status filter & validation errors (400)
        var draftOnly = expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&status=DRAFT&page=0&size=20", ops, null, 200);
        assertThat(draftOnly.path("total").asLong()).isEqualTo(5L);
        expect("GET", "/api/cruises/summary?status=BOGUS", ops, null, 400);
        expect("GET", "/api/cruises/summary?size=101", ops, null, 400);
        expect("GET", "/api/cruises/summary?q=" + "x".repeat(101), ops, null, 400);

        // 4) Pagination stability across 3 pages (size=2 over 5 cruises -> 2 + 2 + 1 = 5 unique)
        Set<String> pagedIds = new HashSet<>();
        for (int p = 0; p < 3; p++) {
            var pg = expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&page=" + p + "&size=2&sort=DEPARTURE_ASC", ops, null, 200);
            assertThat(pg.path("total").asLong()).isEqualTo(5L);
            pg.path("items").forEach(n -> assertThat(pagedIds.add(n.path("id").asText())).isTrue());
        }
        assertThat(pagedIds).containsExactlyInAnyOrder(c1.toString(), c2.toString(), c3.toString(), c4.toString(), c5.toString());

        // 5) Constant SQL query count check (zero N+1: auth + 2 summary queries <= 6 statements total)
        SQL_COUNTER.set(0);
        COUNTING_ENABLED = true;
        try {
            var res = expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&page=0&size=20", ops, null, 200);
            assertThat(res.path("items").size()).isEqualTo(5);
        } finally {
            COUNTING_ENABLED = false;
        }
        assertThat(SQL_COUNTER.get()).isLessThanOrEqualTo(6);
    }

    @Test
    void beR2Final_cruiseSummaryShipNameSearchAndCanonicalSaleStateParity() throws Exception {
        var admin = seedFleetActor(HumanRole.ADMIN);
        var ops = seedFleetActor(HumanRole.OPERATIONS_MANAGER);
        var cm = seedUser(HumanRole.CRUISE_MANAGER, null);
        var sm1 = seedFleetActor(HumanRole.SHIP_MANAGER);
        var sm2 = seedFleetActor(HumanRole.SHIP_MANAGER);
        var pax = seedUser(HumanRole.PASSENGER, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        UUID supId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var sup = seedUser(HumanRole.SUPPLIER, supId);
        String tag = "R2FN" + suffix().toUpperCase();

        // Negative role checks on GET /api/cruises/summary -> 403
        expect("GET", "/api/cruises/summary", pax, null, 403);
        expect("GET", "/api/cruises/summary", sup, null, 403);
        expect("GET", "/api/cruises/summary", admin, null, 403);

        // B1: Ship names contain Vietnamese accents & Đ/đ; cruise codes/titles do NOT contain ship name
        UUID modelVerId = createShipModelVersion(admin);
        UUID ship1 = provisionShipOnVersion(sm1, modelVerId, "FN1-" + tag, "Tàu Đại Dương Phượng Hoàng " + tag);
        UUID ship2 = provisionShipOnVersion(sm2, modelVerId, "FN2-" + tag, "Tàu Đại Dương Bạch Đằng " + tag);

        var port1 = expect("POST", "/api/ports", ops, Map.of(
                "code", "FP1-" + tag, "name", "Cảng Final Một " + tag, "countryCode", "VN"), 201);
        var port2 = expect("POST", "/api/ports", ops, Map.of(
                "code", "FP2-" + tag, "name", "Cảng Final Hai " + tag, "countryCode", "VN"), 201);
        UUID port1Id = UUID.fromString(port1.path("id").asText());
        UUID port2Id = UUID.fromString(port2.path("id").asText());
        expect("PATCH", "/api/ports/" + port1Id, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.950000"), "longitude", new BigDecimal("107.070000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth 1"), 200);
        expect("PATCH", "/api/ports/" + port2Id, ops, Map.of(
                "pointKind", "PORT", "shoreAccessConfirmed", true,
                "latitude", new BigDecimal("20.720000"), "longitude", new BigDecimal("107.050000"),
                "sourceReference", "VN-MARITIME", "confirmedByExternal", "Port Auth 2"), 200);
        LocalDate d0 = catalogTime.today().plusDays(30);
        UUID legVerId = UUID.fromString(expect("POST", "/api/route-legs", ops, Map.ofEntries(
                Map.entry("originPortId", port1Id.toString()),
                Map.entry("destinationPortId", port2Id.toString()),
                Map.entry("shipModelVersionId", modelVerId.toString()),
                Map.entry("confirmedTravelMinutes", 120),
                Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", new BigDecimal("18.5")),
                Map.entry("effectiveFrom", d0.minusDays(20).toString()),
                Map.entry("effectiveTo", d0.plusDays(120).toString()),
                Map.entry("sourceReference", "VN-CHART-FN"),
                Map.entry("confirmedByExternal", "Maritime Bureau"),
                Map.entry("confirmedAt", Instant.now().toString())), 201).path("id").asText());
        UUID tplId = UUID.fromString(expect("POST", "/api/cruise-templates", ops, Map.of(
                "code", "FTPL-" + tag, "name", "Template Final " + tag, "durationDays", 3), 201).path("id").asText());
        UUID tplVerId = UUID.fromString(expect("POST", "/api/cruise-templates/" + tplId + "/versions", ops, Map.of(
                "durationDays", 3, "durationNights", 2,
                "stops", List.of(
                        Map.of("seq", 1, "portId", port1Id.toString(),
                                "arrivalOffsetMinutes", 0, "departureOffsetMinutes", 2040,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30,
                                "shipPortFeeVnd", 1_000_000L),
                        Map.of("seq", 2, "portId", port2Id.toString(),
                                "arrivalOffsetMinutes", 2220, "departureOffsetMinutes", 3480,
                                "disembarkPrepMinutes", 30, "allAboardBufferMinutes", 30,
                                "shipPortFeeVnd", 1_000_000L)),
                "legs", List.of(Map.of("seq", 1, "fromStopSeq", 1, "toStopSeq", 2,
                        "routeLegVersionId", legVerId.toString()))), 201).path("id").asText());

        Instant base = d0.atTime(8, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        UUID cDraft = createDraftCruise(cm, ship1, tplId, tplVerId, "VOY1-" + tag, "Alpha Voyage " + tag, base, base.plus(3480, ChronoUnit.MINUTES));
        UUID cOpen = createDraftCruise(cm, ship1, tplId, tplVerId, "VOY2-" + tag, "Beta Voyage " + tag, base.plus(5, ChronoUnit.DAYS), base.plus(5, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID cSusp = createDraftCruise(cm, ship1, tplId, tplVerId, "VOY3-" + tag, "Gamma Voyage " + tag, base.plus(10, ChronoUnit.DAYS), base.plus(10, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID cClosedTime = createDraftCruise(cm, ship2, tplId, tplVerId, "VOY4-" + tag, "Delta Voyage " + tag, base.plus(15, ChronoUnit.DAYS), base.plus(15, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID cNotYet = createDraftCruise(cm, ship2, tplId, tplVerId, "VOY5-" + tag, "Epsilon Voyage " + tag, base.plus(20, ChronoUnit.DAYS), base.plus(20, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));
        UUID cCancelled = createDraftCruise(cm, ship2, tplId, tplVerId, "VOY6-" + tag, "Zeta Voyage " + tag, base.plus(25, ChronoUnit.DAYS), base.plus(25, ChronoUnit.DAYS).plus(3480, ChronoUnit.MINUTES));

        // B1: Search ONLY matching ship.name (accented + accentless + Đ/đ)
        var byShipAccented = expect("GET", "/api/cruises/summary?q=" + enc("Phượng Hoàng " + tag), ops, null, 200);
        assertThat(byShipAccented.path("total").asLong()).isEqualTo(3L);
        var byShipAccentless = expect("GET", "/api/cruises/summary?q=" + enc("Phuong Hoang " + tag), ops, null, 200);
        assertThat(byShipAccentless.path("total").asLong()).isEqualTo(3L);
        var byShipD = expect("GET", "/api/cruises/summary?q=" + enc("Bach Dang " + tag), ops, null, 200);
        assertThat(byShipD.path("total").asLong()).isEqualTo(3L);

        // B1: Shared ship name prefix across 2 SHIP_MANAGER scopes -> exact role isolation & total parity
        var sharedOps = expect("GET", "/api/cruises/summary?q=" + enc("Dai Duong"), ops, null, 200);
        assertThat(sharedOps.path("total").asLong()).isGreaterThanOrEqualTo(6L);
        var sharedSm1 = expect("GET", "/api/cruises/summary?q=" + enc("Dai Duong"), sm1, null, 200);
        assertThat(sharedSm1.path("total").asLong()).isEqualTo(3L);
        var sharedSm2 = expect("GET", "/api/cruises/summary?q=" + enc("Dai Duong"), sm2, null, 200);
        assertThat(sharedSm2.path("total").asLong()).isEqualTo(3L);

        // B1: Constant JDBC statement count for size=1 vs size=20 (0 growth per row)
        SQL_COUNTER.set(0);
        COUNTING_ENABLED = true;
        try {
            expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&page=0&size=1", ops, null, 200);
        } finally {
            COUNTING_ENABLED = false;
        }
        int sqlSize1 = SQL_COUNTER.get();
        SQL_COUNTER.set(0);
        COUNTING_ENABLED = true;
        try {
            var r20 = expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&page=0&size=20", ops, null, 200);
            assertThat(r20.path("items").size()).isEqualTo(6);
        } finally {
            COUNTING_ENABLED = false;
        }
        int sqlSize20 = SQL_COUNTER.get();
        assertThat(sqlSize20).isEqualTo(sqlSize1);

        // B2: Set canonical DB states (with valid maker-checker audit fields) for pure saleState projection parity test
        Instant now = Instant.now();
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        ddl.update("UPDATE casms_core.cruise SET status = 'APPROVED', sale_control = 'OPEN', sale_open_at = ?, sale_close_at = ?, submitted_by = ?, approved_by = ?, approved_at = now(), updated_by = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(2, ChronoUnit.DAYS)), java.sql.Timestamp.from(now.plus(10, ChronoUnit.DAYS)), cm.id(), ops.id(), ops.id(), cOpen);
        ddl.update("UPDATE casms_core.cruise SET status = 'APPROVED', sale_control = 'SUSPENDED', sale_open_at = ?, sale_close_at = ?, submitted_by = ?, approved_by = ?, approved_at = now(), updated_by = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(2, ChronoUnit.DAYS)), java.sql.Timestamp.from(now.plus(10, ChronoUnit.DAYS)), cm.id(), ops.id(), ops.id(), cSusp);
        ddl.update("UPDATE casms_core.cruise SET status = 'APPROVED', sale_control = 'OPEN', sale_open_at = ?, sale_close_at = ?, submitted_by = ?, approved_by = ?, approved_at = now(), updated_by = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(10, ChronoUnit.DAYS)), java.sql.Timestamp.from(now.minus(1, ChronoUnit.DAYS)), cm.id(), ops.id(), ops.id(), cClosedTime);
        ddl.update("UPDATE casms_core.cruise SET status = 'APPROVED', sale_control = 'OPEN', sale_open_at = ?, sale_close_at = ?, submitted_by = ?, approved_by = ?, approved_at = now(), updated_by = ? WHERE id = ?",
                java.sql.Timestamp.from(now.plus(2, ChronoUnit.DAYS)), java.sql.Timestamp.from(now.plus(10, ChronoUnit.DAYS)), cm.id(), ops.id(), ops.id(), cNotYet);
        ddl.update("UPDATE casms_core.cruise SET status = 'CANCELLED', updated_by = ? WHERE id = ?", ops.id(), cCancelled);

        // B2: Verify exact bit-for-bit saleState parity between GET /api/cruises (CruiseDetail) and GET /api/cruises/summary
        var allSummary = expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&page=0&size=20", ops, null, 200);
        java.util.Map<String, String> summaryStates = new java.util.HashMap<>();
        allSummary.path("items").forEach(n -> summaryStates.put(n.path("id").asText(), n.path("saleState").asText()));
        assertThat(summaryStates.get(cDraft.toString())).isEqualTo("NOT_YET_OPEN");
        assertThat(summaryStates.get(cOpen.toString())).isEqualTo("OPEN");
        assertThat(summaryStates.get(cSusp.toString())).isEqualTo("SUSPENDED");
        assertThat(summaryStates.get(cClosedTime.toString())).isEqualTo("CLOSED");
        assertThat(summaryStates.get(cNotYet.toString())).isEqualTo("NOT_YET_OPEN");
        assertThat(summaryStates.get(cCancelled.toString())).isEqualTo("CLOSED");

        for (UUID cid : List.of(cDraft, cOpen, cSusp, cClosedTime, cNotYet, cCancelled)) {
            var det = expect("GET", "/api/cruises/" + cid, ops, null, 200);
            assertThat(summaryStates.get(cid.toString())).isEqualTo(det.path("saleState").asText());
        }

        // B2: Server-side saleState filter & exact total counts
        assertThat(expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&saleState=OPEN", ops, null, 200).path("total").asLong()).isEqualTo(1L);
        assertThat(expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&saleState=SUSPENDED", ops, null, 200).path("total").asLong()).isEqualTo(1L);
        assertThat(expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&saleState=CLOSED", ops, null, 200).path("total").asLong()).isEqualTo(2L);
        assertThat(expect("GET", "/api/cruises/summary?q=" + enc(tag) + "&saleState=NOT_YET_OPEN", ops, null, 200).path("total").asLong()).isEqualTo(2L);

        // B2: Reject public-only SOLD_OUT and unknown saleState with 400
        expect("GET", "/api/cruises/summary?saleState=SOLD_OUT", ops, null, 400);
        expect("GET", "/api/cruises/summary?saleState=BOGUS", ops, null, 400);
    }

    // --- Helpers ---

    private record MenuRef(UUID id, long rev) {}

    private UUID createActiveContract(Actor asm, Actor finance, UUID supplierId, LocalDate from, LocalDate to) throws Exception {
        var contract = expect("POST", "/api/suppliers/" + supplierId + "/contracts", asm, Map.of(
                "code", "CTR-" + suffix().toUpperCase(),
                "validFrom", from.toString(),
                "validTo", to.toString(),
                "signedOn", from.toString(),
                "documentRef", "DOC-" + suffix().toUpperCase(),
                "terms", "Standard commercial contract terms"), 201);
        UUID contractId = UUID.fromString(contract.path("id").asText());
        var submitted = expect("POST", "/api/suppliers/" + supplierId + "/contracts/" + contractId + "/submit",
                asm, Map.of("revision", 0), 200);
        expect("POST", "/api/suppliers/" + supplierId + "/contracts/" + contractId + "/approve",
                finance, Map.of("revision", submitted.path("revision").asLong()), 200);
        return contractId;
    }

    private UUID createActiveOfferingWithApprovedRate(Actor finance, Actor sup, UUID supId, UUID contractId,
                                                      String code, String name, LocalDate from, LocalDate to) throws Exception {
        UUID offId = createOffering(sup, code, name, "SERVICE", "ONBOARD", 20);
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", sup, Map.of("revision", 0), 200);
        var rate = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", sup, Map.of(
                "offeringId", offId,
                "priceVnd", new BigDecimal("500000"),
                "commissionRate", new BigDecimal("0.1"),
                "effectiveFrom", from.toString(),
                "effectiveTo", to.toString()), 201);
        UUID rateId = UUID.fromString(rate.path("id").asText());
        expect("POST", "/api/suppliers/" + supId + "/contracts/" + contractId + "/rates/" + rateId + "/approve",
                finance, Map.of("revision", rate.path("revision").asLong()), 200);
        return offId;
    }

    private MenuRef createAndPopulateMenu(Actor sup, UUID offId, UUID prodId, String name, LocalDate from, LocalDate to) throws Exception {
        var m = expect("POST", "/api/supplier/me/menus", sup, Map.of(
                "offeringId", offId, "name", name,
                "effectiveFrom", from.toString(), "effectiveTo", to.toString()), 201);
        UUID id = UUID.fromString(m.path("id").asText());
        var afterPut = expect("PUT", "/api/supplier/me/menus/" + id + "/items", sup, Map.of(
                "revision", m.path("revision").asLong(),
                "items", List.of(Map.of("productId", prodId, "displayName", name + " Dish", "sortOrder", 1, "enabled", true))), 200);
        return new MenuRef(id, afterPut.path("revision").asLong());
    }

    private UUID createDraftCruise(Actor cm, UUID shipId, UUID tplId, UUID tplVerId, String code, String title, Instant dep, Instant ret) throws Exception {
        var res = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code),
                Map.entry("title", title),
                Map.entry("shipId", shipId.toString()),
                Map.entry("templateId", tplId.toString()),
                Map.entry("templateVersionId", tplVerId.toString()),
                Map.entry("departureAt", dep.toString()),
                Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", dep.minus(20, ChronoUnit.DAYS).toString()),
                Map.entry("saleCloseAt", dep.minus(1, ChronoUnit.DAYS).toString()),
                Map.entry("scopeCountry", "VN"),
                Map.entry("maxPassengers", 100)), 201);
        return UUID.fromString(res.path("id").asText());
    }

    private UUID createShipModelVersion(Actor admin) throws Exception {
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 100,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(
                        Map.of("code", "SVC1", "deckCode", "D1", "name", "Main Zone", "areaType", "SERVICE",
                                "capacity", 20, "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin, Map.of(
                "code", "MDL-" + suffix().toUpperCase(),
                "name", "Model " + suffix(),
                "manifest", manifest), 201);
        return UUID.fromString(model.path("version").path("id").asText());
    }

    private UUID provisionShipOnVersion(Actor shipMgr, UUID verId, String code, String name) throws Exception {
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", code,
                "name", name,
                "modelVersionId", verId,
                "registrationNumber", code,
                "registrationCountry", "VN",
                "operatingCapacity", 100,
                "maxSpeedKnots", 20.0,
                "maxSpeedSource", "MANUFACTURER_SPEC"), 201);
        return UUID.fromString(ship.path("id").asText());
    }

    private UUID provisionShip(Actor admin, Actor shipMgr, String code, String name) throws Exception {
        return provisionShipOnVersion(shipMgr, createShipModelVersion(admin), code, name);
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
        String username = "r2_" + role.name().toLowerCase() + "_" + suffix();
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

    private Actor seedFleetActor(HumanRole role) throws Exception {
        var actor = seedUser(role, null);
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String cap : FLEET) {
            ddl.update("INSERT INTO casms_core.fleet_capability(user_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    actor.id(), cap);
        }
        return actor;
    }

    private String login(String username, String password) throws Exception {
        var res = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", password), 200);
        return res.path("accessToken").asText();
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
