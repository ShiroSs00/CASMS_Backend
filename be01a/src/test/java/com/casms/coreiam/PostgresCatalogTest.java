package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.time.LocalDate;
import java.time.Clock;
import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresCatalogTest.TestClockConfig.class)
class PostgresCatalogTest {
    private static final String OWN = "/api/supplier/me";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final String PASSWORD = UUID.randomUUID().toString();
    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestClock clock;
    @Autowired private ObjectMapper json;
    @Autowired private PasswordEncoder passwords;
    @Autowired private PlatformTransactionManager transactions;
    @LocalServerPort private int port;
    @Autowired @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping routes;

    @Test
    void be02OwnershipAndRoleDenialAcrossCatalogMutations() throws Exception {
        UUID a = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        UUID b = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String owner = token(HumanRole.SUPPLIER, a);
        String outsider = token(HumanRole.SUPPLIER, b);
        var product = product(owner);
        var productPath = OWN + "/products/" + id(product);
        expect("GET", productPath, outsider, null, 404);
        expect("PATCH", productPath, outsider, productPatch(), 404);
        assertThat(expect("GET", OWN + "/products", outsider, null, 200).path("total").asInt()).isZero();
        assertThat(expect("GET", OWN + "/products", owner, null, 200).path("total").asInt()).isOne();
        expect("POST", OWN + "/products", owner,
            Map.of("code", code(), "name", "forged", "unit", "piece", "supplierId", b.toString()), 400);
        expect("POST", OWN + "/products", owner,
            Map.of("code", code(), "name", "forged", "unit", "piece", "price", 45), 400);

        var fakeMenu = OWN + "/menus/" + UUID.randomUUID();
        for (var role : List.of(HumanRole.ADMIN, HumanRole.OPERATIONS_MANAGER, HumanRole.SHIP_MANAGER,
                HumanRole.ACTIVITY_SERVICE_MANAGER, HumanRole.PASSENGER)) {
            String token = token(role, null);
            expect("POST", OWN + "/products", token, productDraft(), 403);
            expect("PATCH", productPath, token, productPatch(), 403);
            expect("POST", OWN + "/menus", token, menuDraft(UUID.randomUUID()), 403);
            expect("PATCH", fakeMenu, token, Map.of("name", "Menu", "revision", 0,
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.toString()), 403);
            expect("PUT", fakeMenu + "/items", token, Map.of("revision", 0, "items", List.of()), 403);
            for (String action : List.of("publish", "retire", "versions")) {
                expect("POST", fakeMenu + "/" + action, token, Map.of("revision", 0), 403);
            }
        }
        expect("GET", "/api/suppliers/" + a + "/products",
            token(HumanRole.ACTIVITY_SERVICE_MANAGER, null), null, 200);
        expect("GET", OWN + "/products", null, null, 401);
        expect("GET", OWN + "/products?supplierId=" + b, owner, null, 400);
        var forged = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + OWN + "/products"))
            .header("Authorization", "Bearer " + owner).header("X-Supplier-Id", b.toString()).GET().build();
        assertThat(http.send(forged, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(400);
    }

    @Test
    void be02PublishesOwnedMenuAndFreezesSnapshotAtDatabaseBoundary() throws Exception {
        UUID a = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        UUID b = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String owner = token(HumanRole.SUPPLIER, a);
        String other = token(HumanRole.SUPPLIER, b);
        var product = product(owner);
        var foreign = product(other);
        var offering = offering(owner);
        var withoutRate = expect("POST", OWN + "/menus", owner, menuDraft(UUID.fromString(id(offering))), 201);
        String noRatePath = OWN + "/menus/" + id(withoutRate);
        var noRateItems = expect("PUT", noRatePath + "/items", owner, Map.of(
            "revision", withoutRate.path("revision").asLong(), "items", List.of(Map.of("productId", id(product),
                "displayName", "Needs approved rate", "sortOrder", 0, "enabled", true))), 200);
        expect("POST", noRatePath + "/publish", owner, revision(noRateItems), 409);
        var contract = approvedContract(a);
        String rates = OWN + "/contracts/" + id(contract) + "/rates";
        expect("POST", rates, owner, Map.of("offeringId", id(offering), "priceVnd", new BigDecimal("1.01"),
            "commissionRate", 0, "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.toString()), 400);
        expect("POST", rates, owner, Map.of("offeringId", id(offering), "priceVnd", 1,
            "commissionRate", 2, "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.toString()), 400);
        var rate = expect("POST", rates, owner, Map.of("offeringId", id(offering), "priceVnd", 300000,
            "commissionRate", new BigDecimal("0.20"), "effectiveFrom", TODAY.minusDays(1).toString(),
            "effectiveTo", TODAY.plusMonths(1).toString()), 201);
        expect("POST", "/api/suppliers/" + a + "/contracts/" + id(contract) + "/rates/" + id(rate) + "/approve",
            token(HumanRole.FINANCE_OFFICER, null), revision(rate), 200);

        var menu = expect("POST", OWN + "/menus", owner, menuDraft(UUID.fromString(id(offering))), 201);
        String path = OWN + "/menus/" + id(menu);
        expect("GET", path, other, null, 404);
        expect("POST", path + "/publish", other, revision(menu), 404);
        expect("PUT", path + "/items", other, Map.of("revision", 0, "items", List.of()), 404);
        expect("POST", OWN + "/menus", other, menuDraft(UUID.fromString(id(offering))), 404);
        expect("POST", OWN + "/contracts/" + id(contract) + "/rates", other,
            Map.of("offeringId", id(offering), "priceVnd", 1, "commissionRate", 0,
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.toString()), 404);
        expect("POST", path + "/publish", owner, revision(menu), 409);
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.supplier_menu_item(menu_id,supplier_id,product_id,display_name,sort_order,enabled)
            values (?,?,?,'foreign',0,true)
            """, UUID.fromString(id(menu)), a, UUID.fromString(id(foreign))))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);
        var withItems = expect("PUT", path + "/items", owner, Map.of("revision", menu.path("revision").asLong(),
            "items", List.of(Map.of("productId", id(product), "displayName", "Frozen display",
                "portionDescription", "One serving", "sortOrder", 0, "enabled", true))), 200);
        expect("POST", path + "/publish", owner, revision(menu), 409);
        var published = expect("POST", path + "/publish", owner, revision(withItems), 200);
        assertThat(published.path("status").asText()).isEqualTo("ACTIVE");
        UUID menuId = UUID.fromString(id(menu));
        for (String sql : List.of(
                "update casms_core.supplier_menu_item set display_name='changed' where menu_id=?",
                "delete from casms_core.supplier_menu_item where menu_id=?")) {
            assertThatThrownBy(() -> jdbc.update(sql, menuId)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
        UUID anotherProduct = UUID.fromString(id(product(owner)));
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.supplier_menu_item(menu_id,supplier_id,product_id,display_name,sort_order,enabled)
            values (?,?,?,'new item',1,true)
            """, menuId, a, anotherProduct)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("select display_name from casms_core.supplier_menu_item where menu_id=?",
            String.class, menuId)).isEqualTo("Frozen display");
        String productPath = OWN + "/products/" + id(product);
        expect("PATCH", productPath, owner,
            Map.of("name", "Renamed product", "unit", "cup", "revision", product.path("revision").asLong()), 200);
        assertThat(jdbc.queryForObject("select display_name from casms_core.supplier_menu_item where menu_id=?",
            String.class, menuId)).isEqualTo("Frozen display");
        var successor = expect("POST", path + "/versions", owner, revision(published), 201);
        var successorPath = OWN + "/menus/" + id(successor);
        expect("PUT", successorPath + "/items", owner,
            Map.of("revision", successor.path("revision").asLong(), "items", List.of()), 200);
        var invalid = expect("GET", successorPath, owner, null, 200);
        expect("POST", successorPath + "/publish", owner, revision(invalid), 409);
        assertThat(jdbc.queryForObject("select status from casms_core.supplier_menu where id=?",
            String.class, menuId)).isEqualTo("ACTIVE");
        var enabledAgain = expect("PUT", successorPath + "/items", owner, Map.of(
            "revision", invalid.path("revision").asLong(),
            "items", List.of(Map.of("productId", id(product), "displayName", "Successor display", "sortOrder", 0,
                "enabled", true))), 200);
        var raceA = CompletableFuture.supplyAsync(() -> status("POST", successorPath + "/publish", owner, revision(enabledAgain)));
        var raceB = CompletableFuture.supplyAsync(() -> status("POST", successorPath + "/publish", owner, revision(enabledAgain)));
        assertThat(List.of(raceA.join(), raceB.join())).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.queryForObject("select status from casms_core.supplier_menu where id=?",
            String.class, menuId)).isEqualTo("RETIRED");
        assertThat(jdbc.queryForObject("select display_name from casms_core.supplier_menu_item where menu_id=?",
            String.class, menuId)).isEqualTo("Frozen display");
    }

    @Test
    void be02CalendarBoundariesAndMoneyFixture() throws Exception {
        UUID a = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        var asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String contracts = "/api/suppliers/" + a + "/contracts";
        var boundary = LocalDate.of(2024, 1, 31);
        expect("POST", contracts, asm, contractDraft(boundary, boundary.plusMonths(3)), 400);
        var valid = expect("POST", contracts, asm, contractDraft(boundary, boundary.plusMonths(3).plusDays(1)), 201);
        assertThat(valid.path("status").asText()).isEqualTo("DRAFT");
        var feb = LocalDate.of(2023, 11, 30);
        expect("POST", contracts, asm, contractDraft(feb, LocalDate.of(2024, 2, 29)), 400);
        expect("POST", contracts, asm, contractDraft(feb, LocalDate.of(2024, 3, 1)), 201);
        var unsigned = expect("POST", contracts, asm, Map.of("code", code(), "validFrom", TODAY.toString(),
            "validTo", TODAY.plusMonths(4).toString(), "terms", "Unsigned"), 201);
        String unsignedPath = contracts + "/" + id(unsigned);
        expect("POST", unsignedPath + "/submit", asm, revision(unsigned), 409);
        expect("POST", unsignedPath + "/approve", token(HumanRole.FINANCE_OFFICER, null), revision(unsigned), 409);
        var active = approvedContract(a);
        var terminated = expect("POST", contracts + "/" + id(active) + "/terminate",
            token(HumanRole.FINANCE_OFFICER, null), revision(active), 200);
        assertThat(terminated.path("status").asText()).isEqualTo("TERMINATED");
        var historic = expect("GET", contracts + "?q=" + active.path("code").asText(), asm, null, 200).path("items").get(0);
        assertThat(historic.path("eligible").asBoolean()).isFalse();
        var gross = new BigDecimal("300000");
        var commission = gross.multiply(new BigDecimal("0.20"));
        assertThat(commission).isEqualByComparingTo("60000");
        assertThat(gross.subtract(commission)).isEqualByComparingTo("240000");
    }

    @Test
    void be02TeamNeedsCrewCapabilityAndOpsCommercialApproval() throws Exception {
        UUID crew = supplier("CREW", "SHIP_CREW");
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var contract = approvedContract(crew);
        String teams = "/api/suppliers/" + crew + "/teams";
        var team = expect("POST", teams, asm, Map.of("contractId", id(contract), "code", code(),
            "name", "Crew rental", "teamType", "SHIP_CREW", "headcount", 1, "pricePerDayVnd", 300000), 201);
        var approve = teams + "/" + id(team) + "/approve";
        assertThat(expect("GET", teams, asm, null, 200).path("items").get(0).path("eligible").asBoolean()).isFalse();
        expect("POST", approve, token(HumanRole.OPERATIONS_MANAGER, null), revision(team), 403);
        expect("POST", approve, asm, revision(team), 200);
        assertThat(expect("GET", teams, asm, null, 200).path("items").get(0).path("eligible").asBoolean()).isTrue();
        jdbc.update("insert into casms_core.supplier_capability(supplier_id, capability) values (?, 'HOUSEKEEPING_CREW')", crew);
        expect("POST", teams, asm, Map.of("contractId", id(contract), "code", code(), "name", "Cabin crew",
            "teamType", "HOUSEKEEPING_CREW", "headcount", 2, "pricePerDayVnd", 200000), 201);
        expect("POST", teams, asm, Map.of("contractId", id(contract), "code", code(), "name", "Zero",
            "teamType", "SHIP_CREW", "headcount", 0, "pricePerDayVnd", 200000), 400);
        UUID other = supplier("CREW", "SHIP_CREW");
        expect("POST", "/api/suppliers/" + other + "/teams", asm, Map.of("contractId", id(contract), "code", code(),
            "name", "Cross-contract", "teamType", "SHIP_CREW", "headcount", 2, "pricePerDayVnd", 200000), 404);
        assertThatThrownBy(() -> jdbc.update("update casms_core.supplier_team set price_per_day_vnd=1 where id=?",
            UUID.fromString(id(team)))).isInstanceOf(org.springframework.dao.DataAccessException.class);
        expect("POST", teams, asm, Map.of("contractId", id(contract), "code", code(), "name", "Wrong crew",
            "teamType", "CAPTAIN", "headcount", 1, "pricePerDayVnd", 300000), 400);
    }

    @Test
    void be02ConcurrentApprovalsAcrossContractsOnlyAcceptOneInclusiveRange() throws Exception {
        UUID tenant = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String owner = token(HumanRole.SUPPLIER, tenant);
        String finance = token(HumanRole.FINANCE_OFFICER, null);
        var offering = offering(owner);
        var a = approvedContract(tenant);
        var b = approvedContract(tenant);
        // BE-02 (UI-07): Concurrent direct rate creation across two active contracts only accepts one inclusive range
        var x = CompletableFuture.supplyAsync(() ->
            status("POST", OWN + "/contracts/" + id(a) + "/rates", owner, Map.of(
                "offeringId", id(offering), "priceVnd", 300000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.plusDays(7).toString())));
        var y = CompletableFuture.supplyAsync(() ->
            status("POST", OWN + "/contracts/" + id(b) + "/rates", owner, Map.of(
                "offeringId", id(offering), "priceVnd", 300000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", TODAY.plusDays(7).toString(), "effectiveTo", TODAY.plusDays(14).toString())));
        assertThat(List.of(x.join(), y.join())).containsExactlyInAnyOrder(201, 409);

        var approvedContract = x.join() == 201 ? id(a) : id(b);
        assertThatThrownBy(() -> jdbc.update("update casms_core.supplier_contract set valid_to=valid_to+30 where id=?",
            UUID.fromString(approvedContract))).isInstanceOf(org.springframework.dao.DataAccessException.class);

        // Legacy PROPOSED -> APPROVED maker-checker concurrency guard at SQL layer remains intact
        UUID ownerUid = UUID.fromString(id(expect("GET", "/api/auth/me", owner, null, 200)));
        UUID sqlAId = UUID.randomUUID();
        UUID sqlBId = UUID.randomUUID();
        jdbc.update("""
            insert into casms_core.contract_offering(id,contract_id,supplier_id,offering_id,price_vnd,
                commission_rate,effective_from,effective_to,status,activation_mode,proposed_by,updated_by)
            values (?,?,?,?,300000,0.20,?,?,'PROPOSED','LEGACY_APPROVAL',?,?)
            """, sqlAId, UUID.fromString(id(a)), tenant, UUID.fromString(id(offering)),
            TODAY.plusDays(15), TODAY.plusDays(20), ownerUid, ownerUid);
        jdbc.update("""
            insert into casms_core.contract_offering(id,contract_id,supplier_id,offering_id,price_vnd,
                commission_rate,effective_from,effective_to,status,activation_mode,proposed_by,updated_by)
            values (?,?,?,?,300000,0.20,?,?,'PROPOSED','LEGACY_APPROVAL',?,?)
            """, sqlBId, UUID.fromString(id(b)), tenant, UUID.fromString(id(offering)),
            TODAY.plusDays(20), TODAY.plusDays(24), ownerUid, ownerUid);
        UUID approver = UUID.fromString(id(expect("GET", "/api/auth/me", finance, null, 200)));
        var sqlX = CompletableFuture.supplyAsync(() -> approveRateDirectly(json.createObjectNode().put("id", sqlAId.toString()), approver));
        var sqlY = CompletableFuture.supplyAsync(() -> approveRateDirectly(json.createObjectNode().put("id", sqlBId.toString()), approver));
        assertThat(List.of(sqlX.join(), sqlY.join())).containsExactlyInAnyOrder(true, false);
    }

    private boolean approveRateDirectly(JsonNode rate, UUID actor) {
        try {
            return jdbc.update("""
                update casms_core.contract_offering
                set status='APPROVED', approved_by=?, approved_at=now(), updated_by=?
                where id=?
                """, actor, actor, UUID.fromString(id(rate))) == 1;
        } catch (org.springframework.dao.DataIntegrityViolationException rejected) {
            return false;
        }
    }

    @Test
    void be02MutationRechecksBindingAfterContendingIamWrite() throws Exception {
        UUID a = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        UUID b = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String owner = token(HumanRole.SUPPLIER, a);
        UUID subject = UUID.fromString(id(expect("GET", "/api/auth/me", owner, null, 200)));
        String attempted = code();
        var write = new TransactionTemplate(transactions).execute(ignored -> {
            jdbc.update("update casms_core.supplier_account set supplier_id=? where user_id=?", b, subject);
            var pending = CompletableFuture.supplyAsync(() ->
                status("POST", OWN + "/products", owner, Map.of("code", attempted, "name", "Race", "unit", "piece")));
            long deadline = System.nanoTime() + java.time.Duration.ofSeconds(8).toNanos();
            boolean contending = false;
            while (!pending.isDone() && System.nanoTime() < deadline) {
                contending = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from pg_stat_activity where pid <> pg_backend_pid()
                        and usename = current_user and wait_event_type = 'Lock'
                        and query like 'UPDATE casms_core.app_user SET auth_version = auth_version%')
                    """, Boolean.class));
                if (contending) break;
                java.util.concurrent.locks.LockSupport.parkNanos(java.time.Duration.ofMillis(25).toNanos());
                jdbc.execute("select pg_stat_clear_snapshot()");
            }
            assertThat(contending).as("catalog write waiting for IAM serialization lock").isTrue();
            return pending;
        });
        assertThat(write.join()).isEqualTo(401);
        assertThat(jdbc.queryForObject("select count(*) from casms_core.product where code=upper(?)",
            Integer.class, attempted)).isZero();
    }

    @Test
    void be02CapabilityAndRateConstraintsAlsoRejectDirectSql() throws Exception {
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var draft = expect("POST", "/api/suppliers", asm,
            Map.of("code", code(), "name", "Profile", "kind", "SERVICE_ACTIVITY"), 201);
        UUID tenant = UUID.fromString(id(draft));
        assertThat(draft.path("status").asText()).isEqualTo("DRAFT");
        assertThatThrownBy(() -> jdbc.update("update casms_core.supplier set status='ACTIVE' where id=?", tenant))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("insert into casms_core.supplier_capability values (?,'SHIP_CREW')", tenant))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);
        var caps = expect("PUT", "/api/suppliers/" + tenant + "/capabilities", asm,
            Map.of("capabilities", List.of("ONBOARD_SERVICE"), "revision", draft.path("revision").asLong()), 200);
        expect("POST", "/api/suppliers/" + tenant + "/activate", asm, revision(caps), 200);
        assertThatThrownBy(() -> jdbc.update("delete from casms_core.supplier_capability where supplier_id=?", tenant))
            .isInstanceOf(org.springframework.dao.DataAccessException.class);

        String owner = token(HumanRole.SUPPLIER, tenant);
        var offering = offering(owner);
        var contract = approvedContract(tenant);
        var proposed = proposeRate(owner, contract, offering, TODAY, TODAY.plusDays(9));
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.contract_offering(contract_id,supplier_id,offering_id,price_vnd,
                commission_rate,effective_from,effective_to,proposed_by,updated_by)
            select contract_id,supplier_id,offering_id,'NaN'::numeric,commission_rate,
                effective_from,effective_to,proposed_by,updated_by
            from casms_core.contract_offering where id=?
            """, UUID.fromString(id(proposed)))).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test
    void be02RecordsRuntimeApiAndRejectsLegacyMappings() throws Exception {
        var found = new TreeMap<String, Map<String, Object>>();
        for (var entry : routes.getHandlerMethods().entrySet()) {
            var handler = entry.getValue();
            if (handler.getBeanType() != CoreApi.class && handler.getBeanType() != CatalogApi.class) {
                continue;
            }
            var body = new ArrayList<Map<String, Object>>();
            for (var parameter : handler.getMethodParameters()) {
                if (!parameter.hasParameterAnnotation(RequestBody.class) || !parameter.getParameterType().isRecord()) {
                    continue;
                }
                for (var part : parameter.getParameterType().getRecordComponents()) {
                    body.add(Map.of("field", part.getName(), "type", part.getGenericType().getTypeName()));
                }
            }
            for (var path : entry.getKey().getPatternValues()) {
                for (var method : entry.getKey().getMethodsCondition().getMethods()) {
                    assertThat(found.put(method + " " + path, Map.of("handler", handler.getMethod().getName(),
                        "controller", handler.getBeanType().getSimpleName(), "requestFields", body))).isNull();
                }
            }
        }
        assertThat(found.keySet()).contains("POST /api/auth/login", "POST /api/supplier/me/products",
            "POST /api/supplier/me/menus/{id}/publish");
        var retired = found.keySet().stream()
            .filter(key -> key.contains("workforce") || key.contains("tour-groups") || key.contains("/api/dashboard"))
            .collect(Collectors.toList());
        assertThat(retired).isEmpty();
        assertOpenApiAndSequences(found.keySet());
        Files.createDirectories(Path.of("target"));
        json.writerWithDefaultPrettyPrinter().writeValue(Path.of("target/core-runtime-routes.json").toFile(), found);
    }

    @Test
    void close01RegistrationRejectsEveryElevatedRole() throws Exception {
        for (HumanRole role : HumanRole.values()) {
            if (role == HumanRole.PASSENGER) continue;
            String username = "elevated-" + UUID.randomUUID();
            expect("POST", "/api/auth/register", null,
                Map.of("username", username, "password", PASSWORD, "role", role.name()), 400);
            assertThat(jdbc.queryForObject("select count(*) from casms_core.app_user where username=?", Integer.class,
                username)).isZero();
        }
        expect("POST", "/api/auth/register", null, Map.of("username", "device-" + UUID.randomUUID(),
            "password", PASSWORD, "role", "POS"), 400);
    }

    @Test
    void close02EveryCatalogGetChecksRoleAndTenantScope() throws Exception {
        UUID a = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        UUID b = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        UUID crew = supplier("CREW", "SHIP_CREW");
        String aToken = token(HumanRole.SUPPLIER, a);
        String bToken = token(HumanRole.SUPPLIER, b);
        String crewToken = token(HumanRole.SUPPLIER, crew);
        var actors = new java.util.LinkedHashMap<String, String>();
        actors.put("ANONYMOUS", null);
        for (HumanRole role : HumanRole.values()) {
            if (role != HumanRole.SUPPLIER) actors.put(role.name(), token(role, null));
        }
        actors.put("SUPPLIER_A", aToken);
        actors.put("SUPPLIER_B", bToken);
        actors.put("SUPPLIER_CREW", crewToken);

        var aOffer = offering(aToken);
        var bOffer = offering(bToken);
        var aProduct = product(aToken);
        var bProduct = product(bToken);
        var aMenu = expect("POST", OWN + "/menus", aToken, menuDraft(UUID.fromString(id(aOffer))), 201);
        var bMenu = expect("POST", OWN + "/menus", bToken, menuDraft(UUID.fromString(id(bOffer))), 201);
        var aContract = approvedContract(a);
        var bContract = approvedContract(b);
        var crewContract = approvedContract(crew);
        proposeRate(aToken, aContract, aOffer, TODAY, TODAY.plusDays(1));
        proposeRate(bToken, bContract, bOffer, TODAY, TODAY.plusDays(1));
        expect("POST", "/api/suppliers/" + crew + "/teams", actors.get("ACTIVITY_SERVICE_MANAGER"),
            Map.of("contractId", id(crewContract), "code", code(), "name", "Matrix crew",
                "teamType", "SHIP_CREW", "headcount", 1, "pricePerDayVnd", 100), 201);

        List<ReadCase> cases = new ArrayList<>();
        cases.add(new ReadCase("/api/suppliers", "/api/suppliers", "directory", "internal", null, false));
        cases.add(new ReadCase("/api/internal/ship-activities", "/api/internal/ship-activities", "internal activity", "internal", null, false));
        for (UUID tenant : List.of(a, b, crew)) {
            cases.add(new ReadCase("/api/suppliers/{id}", "/api/suppliers/" + tenant,
                "profile", tenant.equals(crew) ? "crew" : "profile", tenant, false));
        }
        for (String family : List.of("contracts", "offerings", "products", "menus", "teams")) {
            String template = "/api/suppliers/{id}/" + family;
            for (UUID tenant : List.of(a, b, crew)) cases.add(new ReadCase(template,
                "/api/suppliers/" + tenant + "/" + family, family, "internal", tenant, false));
            cases.add(new ReadCase(OWN + "/" + family, OWN + "/" + family, family, "own-list", null, false));
        }
        for (var family : Map.of("offerings", List.of(aOffer,bOffer), "products", List.of(aProduct,bProduct),
                "menus", List.of(aMenu,bMenu)).entrySet()) {
            String part = family.getKey();
            var objects = family.getValue();
            for (int index = 0; index < 2; index++) {
                UUID tenant = index == 0 ? a : b;
                UUID other = index == 0 ? b : a;
                String rowId = id(objects.get(index));
                String route = "/api/suppliers/{id}/" + part + "/{resourceId}";
                cases.add(new ReadCase(route, "/api/suppliers/" + tenant + "/" + part + "/" + rowId,
                    part, "internal-detail", tenant, false));
                cases.add(new ReadCase(route, "/api/suppliers/" + other + "/" + part + "/" + rowId,
                    part, "internal-detail", other, true));
                cases.add(new ReadCase(OWN + "/" + part + "/{id}", OWN + "/" + part + "/" + rowId,
                    part, "own-object", tenant, false));
            }
        }
        for (int index = 0; index < 2; index++) {
            UUID tenant = index == 0 ? a : b;
            UUID other = index == 0 ? b : a;
            String contract = id(index == 0 ? aContract : bContract);
            String nested = "/api/suppliers/{id}/contracts/{contractId}/rates";
            cases.add(new ReadCase(nested, "/api/suppliers/" + tenant + "/contracts/" + contract + "/rates",
                "rates", "internal", tenant, false));
            cases.add(new ReadCase(nested, "/api/suppliers/" + other + "/contracts/" + contract + "/rates",
                "rates", "internal", other, true));
            cases.add(new ReadCase(OWN + "/contracts/{contractId}/rates", OWN + "/contracts/" + contract + "/rates",
                "rates", "own-object", tenant, false));
        }
        var covered = cases.stream().map(ReadCase::template).collect(Collectors.toSet());
        var registered = routes.getHandlerMethods().entrySet().stream()
            .filter(e -> e.getValue().getBeanType() == CatalogApi.class)
            .filter(e -> e.getKey().getMethodsCondition().getMethods().contains(
                org.springframework.web.bind.annotation.RequestMethod.GET))
            .flatMap(e -> e.getKey().getPatternValues().stream()).collect(Collectors.toSet());
        assertThat(covered).isEqualTo(registered);
        List<String> csv = new ArrayList<>();
        csv.add("method,route,request_path,resource,role,tenant_scope,status");
        for (ReadCase check : cases) {
            for (var actor : actors.entrySet()) {
                String role = actor.getKey();
                UUID binding = switch(role) {
                    case "SUPPLIER_A" -> a;
                    case "SUPPLIER_B" -> b;
                    case "SUPPLIER_CREW" -> crew;
                    default -> null;
                };
                int expected = readStatus(check, role, binding);
                JsonNode result = expect("GET", check.path(), actor.getValue(), null, expected);
                if (expected == 200) {
                    if (binding != null && result.has("items")) {
                        assertThat(result.findValuesAsText("supplier_id")).allMatch(binding.toString()::equals);

                    }
                    if (binding != null && result.has("supplier_id")) {
                        assertThat(result.path("supplier_id").asText()).isEqualTo(binding.toString());
                    }
                    if (role.equals("OPERATIONS_MANAGER") || role.equals("SHIP_MANAGER")) {
                        assertThat(result.findValues("contact_email")).isEmpty();
                        if (check.resource().equals("menus")) assertThat(result.findValues("display_name")).isEmpty();
                    }
                }
                String scope = check.mismatch() ? "wrong-parent" : check.tenant() == null ? check.scope()
                    : binding == null ? check.scope() : binding.equals(check.tenant()) ? "same-tenant" : "other-tenant";
                csv.add(String.join(",", "GET", check.template(), check.path(), check.resource(), role, scope,
                    Integer.toString(expected)));
            }
        }
        Files.createDirectories(Path.of("target"));
        Files.write(Path.of("target/BE02_CLOSE_ROLE_MATRIX.csv"), csv);
    }

    private int readStatus(ReadCase row, String role, UUID binding) {
        if (role.equals("ANONYMOUS")) return 401;
        if (row.scope().equals("own-list") || row.scope().equals("own-object")) {
            if (binding == null) return 403;
            return row.tenant() == null || row.tenant().equals(binding) ? 200 : 404;
        }
        boolean asm = role.equals("ACTIVITY_SERVICE_MANAGER");
        boolean ops = role.equals("OPERATIONS_MANAGER");
        boolean ship = role.equals("SHIP_MANAGER");
        boolean cm = role.equals("CRUISE_MANAGER");
        boolean fin = role.equals("FINANCE_OFFICER");
        boolean staff = role.equals("STAFF_MANAGER");
        if (row.resource().equals("profile")) {
            if (binding != null) return binding.equals(row.tenant()) ? 200 : 404;
            if (ship) return row.scope().equals("crew") ? 200 : 404;
            return asm || ops || cm || fin ? 200 : 403;
        }
        if (row.scope().equals("internal-detail")) return !asm ? 403 : row.mismatch() ? 404 : 200;
        if (row.resource().equals("contracts") || row.resource().equals("rates")) {
            return !(asm || ops || cm || fin) ? 403 : row.mismatch() ? 404 : 200;
        }
        if (row.template().equals("/api/internal/ship-activities")) {
            return asm || ops || cm || ship || staff ? 200 : 403;
        }
        return asm || ops || cm || ship || fin ? 200 : 403;
    }

    private record ReadCase(String template, String path, String resource, String scope, UUID tenant, boolean mismatch) {}

    @Test
    void close03ContractValidToIsInclusiveAndHistoricalRowsSurviveExpiry() throws Exception {
        UUID supplier = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String owner = token(HumanRole.SUPPLIER, supplier);
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String ops = token(HumanRole.FINANCE_OFFICER, null);
        var contract = approveContract(supplier, TODAY.minusMonths(4), TODAY, asm, ops);
        var offering = offering(owner);
        var proposed = proposeRate(owner, contract, offering, TODAY, TODAY);
        var expired = expect("POST", "/api/suppliers/" + supplier + "/contracts", asm,
            contractDraft(TODAY.minusMonths(5), TODAY.minusDays(1)), 201);
        UUID asmId = UUID.fromString(id(expect("GET", "/api/auth/me", asm, null, 200)));
        UUID ownerId = UUID.fromString(id(expect("GET", "/api/auth/me", owner, null, 200)));
        assertThatThrownBy(() -> jdbc.update("""
            update casms_core.supplier_contract set submitted_by=?,submitted_at=now(),updated_by=? where id=?
            """, asmId, asmId, UUID.fromString(id(expired))))
            .hasStackTraceContaining("Expired contract cannot be submitted or approved");
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.contract_offering (contract_id,supplier_id,offering_id,price_vnd,
                commission_rate,effective_from,effective_to,proposed_by,updated_by)
            values (?,?,?,1,0,?,?,?,?)
            """, UUID.fromString(id(expired)), supplier, UUID.fromString(id(offering)),
                TODAY.minusDays(1), TODAY.minusDays(1), ownerId, ownerId))
            .hasStackTraceContaining("Expired or unavailable contract cannot accept a commercial rate");
        String contractPath = "/api/suppliers/" + supplier + "/contracts/" + id(contract);
        String ratePath = contractPath + "/rates/" + id(proposed) + "/approve";
        String finance = token(HumanRole.FINANCE_OFFICER, null);
        var unapproved = proposeRate(owner, contract, offering(owner), TODAY, TODAY);
        expect("POST", ratePath, finance, revision(proposed), 200);
        try {
            for (LocalDate date : List.of(TODAY.minusMonths(4).minusDays(1), TODAY.minusDays(1),
                    TODAY, TODAY.plusDays(1))) {
                clock.setDate(date);
                var listing = expect("GET", OWN + "/contracts?q=" + contract.path("code").asText(), owner, null, 200).path("items").get(0);
                assertThat(listing.path("status").asText()).isEqualTo("ACTIVE");
                assertThat(listing.path("eligible").asBoolean()).isEqualTo(!date.isAfter(TODAY)
                    && !date.isBefore(TODAY.minusMonths(4)));
                var rates = expect("GET", OWN + "/contracts/" + id(contract) + "/rates", owner, null, 200);
                assertThat(rates.path("items").size()).isEqualTo(2);
                for (JsonNode rate : rates.path("items")) {
                    if (id(rate).equals(id(proposed))) {
                        assertThat(rate.path("price_vnd").asInt()).isEqualTo(300000);
                        assertThat(rate.path("eligible").asBoolean()).isEqualTo(date.equals(TODAY));
                    }
                }
            }
            expect("POST", OWN + "/contracts/" + id(contract) + "/rates", owner,
                Map.of("offeringId", id(offering), "priceVnd", 1, "commissionRate", 0,
                    "effectiveFrom", TODAY.toString(), "effectiveTo", TODAY.toString()), 409);
            expect("POST", contractPath + "/rates/" + id(unapproved) + "/approve", finance, revision(unapproved), 409);
            assertThat(jdbc.queryForObject("select status from casms_core.contract_offering where id=?",
                String.class, UUID.fromString(id(proposed)))).isEqualTo("APPROVED");
        } finally {
            clock.reset();
        }
    }

    @Test
    void close04InactiveProductsBlockItemWritesAndNewPublicationButKeepActiveSnapshot() throws Exception {
        UUID supplier = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String owner = token(HumanRole.SUPPLIER, supplier);
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var offering = offering(owner);
        var product = product(owner);
        var contract = approvedContract(supplier);
        var proposal = proposeRate(owner, contract, offering, TODAY, TODAY.plusDays(10));
        expect("POST", "/api/suppliers/" + supplier + "/contracts/" + id(contract) + "/rates/" + id(proposal) +
            "/approve", token(HumanRole.FINANCE_OFFICER, null), revision(proposal), 200);
        var menu = expect("POST", OWN + "/menus", owner, menuDraft(UUID.fromString(id(offering))), 201);
        String path = OWN + "/menus/" + id(menu);
        var entry = Map.of("productId", id(product), "displayName", "Original service", "sortOrder", 0, "enabled", true);
        var ready = expect("PUT", path + "/items", owner,
            Map.of("revision", menu.path("revision").asLong(), "items", List.of(entry)), 200);
        var active = expect("POST", path + "/publish", owner, revision(ready), 200);
        var successor = expect("POST", path + "/versions", owner, revision(active), 201);
        String nextPath = OWN + "/menus/" + id(successor);
        expect("PATCH", OWN + "/products/" + id(product), owner,
            Map.of("name", "Discontinued", "unit", "piece", "status", "INACTIVE",
                "revision", product.path("revision").asLong()), 200);
        var newDraft = expect("POST", OWN + "/menus", owner, menuDraft(UUID.fromString(id(offering))), 201);
        expect("PUT", OWN + "/menus/" + id(newDraft) + "/items", owner,
            Map.of("revision", newDraft.path("revision").asLong(), "items", List.of(entry)), 409);
        expect("PUT", nextPath + "/items", owner,
            Map.of("revision", successor.path("revision").asLong(), "items", List.of(entry)), 409);
        assertThat(expect("GET", nextPath, owner, null, 200).path("items").get(0).path("display_name").asText())
            .isEqualTo("Original service");
        expect("POST", nextPath + "/publish", owner, revision(successor), 409);
        expect("POST", path + "/publish", owner, revision(active), 409);
        var read = expect("GET", path, owner, null, 200);
        assertThat(read.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(read.path("items").get(0).path("display_name").asText()).isEqualTo("Original service");
    }

    @Test
    void close06ShipIncludedCannotCarrySupplierOrCommercialTermsInPostgres() throws Exception {
        UUID tenant = supplier("SERVICE_ACTIVITY", "ONBOARD_SERVICE");
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String owner = token(HumanRole.SUPPLIER, tenant);
        var ship = expect("POST", "/api/internal/ship-activities", asm, Map.of("code", code(), "name", "Internal tour",
            "kind", "ACTIVITY", "locationType", "ONBOARD", "requiresReservation", false), 201);
        UUID shipId = UUID.fromString(id(ship));
        assertThat(ship.path("supplier_id").isNull()).isTrue();
        UUID asmId = UUID.fromString(id(expect("GET", "/api/auth/me", asm, null, 200)));
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.offering(supplier_id,source_type,kind,code,name,location_type,requires_reservation,created_by,updated_by)
            values (?,'SHIP_INCLUDED','ACTIVITY','INVALID_SHIP_SUPPLIER','Bad','ONBOARD',false,?,?)
            """, tenant, asmId, asmId)).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        for (String kind : List.of("SERVICE", "ACTIVITY")) {
            String location = kind.equals("SERVICE") ? "ONBOARD" : "ONSHORE";
            assertThatThrownBy(() -> jdbc.update("""
                insert into casms_core.offering(supplier_id,source_type,kind,code,name,location_type,requires_reservation,created_by,updated_by)
                values (null,'SHIP_INCLUDED',?,'INVALID_SHIP_LOCATION','Bad',?,false,?,?)
                """, kind, location, asmId, asmId)).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        }
        UUID supplierActor = UUID.fromString(id(expect("GET", "/api/auth/me", owner, null, 200)));
        UUID contract = UUID.fromString(id(approvedContract(tenant)));
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.contract_offering(contract_id,supplier_id,offering_id,price_vnd,commission_rate,
                effective_from,effective_to,proposed_by,updated_by)
            values (?,?,?,300000,0.20,?,?,?,?)
            """, contract, tenant, shipId, TODAY, TODAY, supplierActor, supplierActor))
            .rootCause().isInstanceOfSatisfying(java.sql.SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23503"));
        assertThatThrownBy(() -> jdbc.update("""
            insert into casms_core.supplier_menu(supplier_id,offering_id,name,version,effective_from,effective_to,created_by,updated_by)
            values (?,?,'Bad',1,?,?,?,?)
            """, tenant, shipId, TODAY, TODAY, supplierActor, supplierActor))
            .rootCause().isInstanceOfSatisfying(java.sql.SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        assertThat(jdbc.queryForObject("select count(*) from casms_core.contract_offering where offering_id=?",
            Integer.class, shipId)).isZero();
    }

    private JsonNode approveContract(UUID supplier, LocalDate from, LocalDate to, String asm, String ops) throws Exception {
        String path = "/api/suppliers/" + supplier + "/contracts";
        var contract = expect("POST", path, asm, contractDraft(from, to), 201);
        var submitted = expect("POST", path + "/" + id(contract) + "/submit", asm, revision(contract), 200);
        return expect("POST", path + "/" + id(contract) + "/approve", ops, revision(submitted), 200);
    }

    @TestConfiguration
    static class TestClockConfig {
        @Bean @Primary
        TestClock testClock() { return new TestClock(); }
    }

    static final class TestClock extends Clock {
        private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
        private final Clock system = Clock.systemUTC();
        private volatile Instant fixed;

        void setDate(LocalDate date) { fixed = date.atTime(12, 0).atZone(ZONE).toInstant(); }
        void reset() { fixed = null; }
        @Override public ZoneId getZone() { return ZONE; }
        @Override public Clock withZone(ZoneId zone) {
            return fixed == null ? system.withZone(zone) : Clock.fixed(fixed, zone);
        }
        @Override public Instant instant() { return fixed == null ? system.instant() : fixed; }
    }

    @Test
    void close05TeamSuccessorIsSingleVersionAndPreservesHistoricalPrice() throws Exception {
        UUID crew = supplier("CREW", "SHIP_CREW");
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        String finance = token(HumanRole.FINANCE_OFFICER, null);
        String owner = token(HumanRole.SUPPLIER, crew);
        String path = "/api/suppliers/" + crew + "/teams";
        var original = approveContract(crew, TODAY.minusDays(10), TODAY.plusMonths(4), asm, finance);
        var next = approveContract(crew, TODAY.minusDays(1), TODAY.plusMonths(5), asm, finance);
        String code = code();
        var prev = expect("POST", path, asm, Map.of("contractId", id(original), "code", code,
            "name", "Team original", "teamType", "SHIP_CREW", "headcount", 2, "pricePerDayVnd", 123000), 201);
        var approved = expect("POST", path + "/" + id(prev) + "/approve", asm, revision(prev), 200);
        var nextBody = Map.of("contractId", id(next), "code", code, "name", "Team successor",
            "teamType", "SHIP_CREW", "headcount", 2, "pricePerDayVnd", 234000, "previousTeamId", id(approved));
        var first = CompletableFuture.supplyAsync(() -> status("POST", OWN + "/teams", owner, nextBody));
        var second = CompletableFuture.supplyAsync(() -> status("POST", OWN + "/teams", owner, nextBody));
        assertThat(List.of(first.join(), second.join())).containsExactlyInAnyOrder(201, 409);
        var successor = expect("GET", OWN + "/teams?q=Team%20successor", owner, null, 200).path("items").get(0);
        assertThat(successor.path("previous_team_id").asText()).isEqualTo(id(approved));
        assertThat(successor.path("version").asInt()).isEqualTo(2);
        assertThat(successor.path("eligible").asBoolean()).isFalse();
        String approval = path + "/" + id(successor) + "/approve";
        try {
            clock.setDate(TODAY.minusDays(2));
            expect("POST", approval, asm, revision(successor), 409);
            assertThat(jdbc.queryForObject("select status from casms_core.supplier_team where id=?", String.class,
                UUID.fromString(id(approved)))).isEqualTo("APPROVED");
            clock.setDate(TODAY);
            var approveA = CompletableFuture.supplyAsync(() -> status("POST", approval, asm, revision(successor)));
            var approveB = CompletableFuture.supplyAsync(() -> status("POST", approval, asm, revision(successor)));
            assertThat(List.of(approveA.join(), approveB.join())).containsExactlyInAnyOrder(200, 409);
            expect("POST", OWN + "/teams", owner, nextBody, 409);
            for (LocalDate date : List.of(TODAY.minusDays(1), TODAY, TODAY.plusMonths(5), TODAY.plusMonths(5).plusDays(1))) {
                clock.setDate(date);
                var rows = expect("GET", OWN + "/teams", owner, null, 200).path("items");
                assertThat(rows.size()).isEqualTo(2);
                for (JsonNode row : rows) {
                    if (id(row).equals(id(successor))) {
                        assertThat(row.path("price_per_day_vnd").asInt()).isEqualTo(234000);
                        assertThat(row.path("eligible").asBoolean()).isEqualTo(!date.isBefore(TODAY)
                            && !date.isAfter(TODAY.plusMonths(5)));
                    } else {
                        assertThat(row.path("status").asText()).isEqualTo("RETIRED");
                        assertThat(row.path("price_per_day_vnd").asInt()).isEqualTo(123000);
                    }
                }
            }
            assertThatThrownBy(() -> jdbc.update("update casms_core.supplier_team set price_per_day_vnd=4 where id=?",
                UUID.fromString(id(approved)))).isInstanceOf(org.springframework.dao.DataAccessException.class);
        } finally {
            clock.reset();
        }
    }

    private JsonNode proposeRate(String owner, JsonNode contract, JsonNode offering, LocalDate from, LocalDate to)
            throws Exception {
        return expect("POST", OWN + "/contracts/" + id(contract) + "/rates", owner,
            Map.of("offeringId", id(offering), "priceVnd", 300000, "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", from.toString(), "effectiveTo", to.toString()), 201);
    }

    private int status(String method, String path, String token, Object body) {
        try {
            return send(method, path, token, body).statusCode();
        } catch (Exception ex) {
            throw new CompletionException(ex);
        }
    }

    private JsonNode approvedContract(UUID owner) throws Exception {
        String path = "/api/suppliers/" + owner + "/contracts";
        String asm = token(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var draft = expect("POST", path, asm, contractDraft(TODAY.minusDays(3), TODAY.plusMonths(4)), 201);
        path += "/" + id(draft);
        var submitted = expect("POST", path + "/submit", asm, revision(draft), 200);
        expect("POST", path + "/approve", asm, revision(submitted), 403);
        return expect("POST", path + "/approve", token(HumanRole.FINANCE_OFFICER, null), revision(submitted), 200);
    }

    private JsonNode offering(String token) throws Exception {
        JsonNode draft = expect("POST", OWN + "/offerings", token, Map.of("code", code(), "name", "Tasting",
            "kind", "SERVICE", "locationType", "ONBOARD", "capacity", 50, "durationMinutes", 60, "requiresReservation", false), 201);
        return expect("POST", OWN + "/offerings/" + id(draft) + "/activate", token, revision(draft), 200);
    }

    private JsonNode product(String token) throws Exception {
        return expect("POST", OWN + "/products", token, productDraft(), 201);
    }

    private Map<String, Object> productDraft() {
        return Map.of("code", code(), "name", "Tea", "unit", "cup");
    }

    private Map<String, Object> productPatch() {
        return Map.of("name", "Tea", "unit", "cup", "revision", 0);
    }

    private Map<String, Object> menuDraft(UUID offering) {
        return Map.of("offeringId", offering, "name", "Tasting menu", "effectiveFrom", TODAY.toString(),
            "effectiveTo", TODAY.plusDays(7).toString());
    }

    private Map<String, Object> contractDraft(LocalDate from, LocalDate to) {
        return Map.of("code", code(), "validFrom", from.toString(), "validTo", to.toString(),
            "signedOn", from.toString(), "documentRef", "fixture.pdf", "terms", "Test conditions");
    }

    private UUID supplier(String kind, String capability) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("insert into casms_core.supplier(id,name,kind,status) values (?,?,?,'ACTIVE')", id, "Supplier fixture", kind);
            jdbc.update("insert into casms_core.supplier_capability(supplier_id,capability) values (?,?)", id, capability);
        });
        return id;
    }

    private String token(HumanRole role, UUID supplier) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "fixture-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("insert into casms_core.app_user(id,username,role,status,password_hash) values (?,?,?,'ACTIVE',?)",
                id, username, role.name(), passwords.encode(PASSWORD));
            if (supplier != null) {
                jdbc.update("insert into casms_core.supplier_account(user_id,supplier_id) values (?,?)", id, supplier);
            }
        });
        return expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200)
            .path("accessToken").asText();
    }

    private JsonNode expect(String method, String path, String token, Object data, int expected) throws Exception {
        var response = send(method, path, token, data);
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(expected);
        return response.body().isBlank() ? json.nullNode() : json.readTree(response.body());
    }

    private HttpResponse<String> send(String method, String path, String token, Object data) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (data != null) request.header("Content-Type", "application/json");
        var body = data == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data));
        return http.send(request.method(method, body).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void assertOpenApiAndSequences(java.util.Set<String> runtime) throws Exception {
        var paths = json.readTree(Path.of("docs/BE02_OPENAPI.json").toFile()).path("paths");
        var documented = new java.util.TreeSet<String>();
        paths.fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(operation -> {
            documented.add(operation.getKey().toUpperCase(java.util.Locale.ROOT) + " " + path.getKey());
            operation.getValue().path("responses").fields().forEachRemaining(response -> {
                if (response.getKey().equals("200") || response.getKey().equals("201")) {
                    JsonNode shape = response.getValue().path("content").path("application/json").path("schema");
                    assertThat(shape.has("$ref") || shape.has("anyOf")).isTrue();
                }
            });
        }));
        assertThat(runtime).hasSize(61).isEqualTo(documented);
        Path diagrams = Path.of("docs/sequence-diagrams");
        var lines = Files.readAllLines(diagrams.resolve("API-INVENTORY.md"));
        var indexed = new java.util.TreeSet<String>();
        var entry = java.util.regex.Pattern.compile("^\\| (GET|POST|PUT|PATCH|DELETE) \\| ([^ ]+) \\| .*\\(([^)]+\\.md)\\) \\|$");
        for (String line : lines) {
            var match = entry.matcher(line);
            if (!match.matches()) continue;
            String route = match.group(1) + " " + match.group(2);
            indexed.add(route);
            String diagram = Files.readString(diagrams.resolve(match.group(3))).replace("\r\n", "\n");
            assertThat(diagram).contains(route).contains("```mermaid\nsequenceDiagram");
            int depth = 0;
            String mermaid = diagram.split("```", -1)[1];
            for (String content : mermaid.lines().toList()) {
                if (content.strip().matches("(alt|opt|loop|par|critical) .*")) depth++;
                if (content.strip().equals("end")) depth--;
                assertThat(depth).isNotNegative();
            }
            assertThat(depth).isZero();
        }
        assertThat(indexed).isEqualTo(runtime);
    }

    private String id(JsonNode object) { return object.path("id").asText(); }
    private Map<String, Long> revision(JsonNode object) { return Map.of("revision", object.path("revision").asLong()); }
    private String code() { return "test-" + UUID.randomUUID(); }
}



















