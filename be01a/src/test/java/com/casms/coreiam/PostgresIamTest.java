package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresIamTest {
    private static final String PASSWORD = randomCredential();
    private final HttpClient client = HttpClient.newHttpClient();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private Flyway flyway;
    @Autowired @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping routes;
    @Autowired private ObjectMapper json;
    @Autowired private PlatformTransactionManager transactionManager;
    @LocalServerPort private int port;

    @Test
    void validatesMigrationOnSecondRunAndUsesPostgres17() {
        assertThat(jdbc.queryForObject("show server_version_num", Integer.class) / 10000).isEqualTo(17);
        assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo("casms_be01a_runtime");
        boolean isBaselineLineage = Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists (select 1 from public.flyway_schema_history where success and type = 'SQL_BASELINE' and version ~ '^[0-9]+$' and CAST(version AS integer) >= 39)
            """, Boolean.class));
        if (!isBaselineLineage) {
            assertThat(jdbc.queryForObject("""
                select count(*) from public.flyway_schema_history where success and version in ('1', '2', '3', '4')
                """, Integer.class)).isEqualTo(4);
        }
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("""
            select count(*) from information_schema.tables
            where table_schema = 'casms_core' and table_type = 'BASE TABLE'
            """, Integer.class)).isGreaterThan(4);
        assertThat(jdbc.queryForObject("""
            select has_table_privilege(current_user, 'public.flyway_schema_history', 'UPDATE')
                or has_table_privilege(current_user, 'casms_core.identity_write_lock', 'UPDATE')
                or has_schema_privilege(current_user, 'public', 'CREATE')
                or has_schema_privilege(current_user, 'casms_core', 'CREATE')
            """, Boolean.class)).isFalse();
    }

    @Test
    void directSqlEnforcesDeferredLifecycleAndRollsBackFailedChanges() {
        var tx = new TransactionTemplate(transactionManager);
        UUID supplier = supplier();
        UUID invalid = UUID.randomUUID();
        assertThatThrownBy(() -> tx.executeWithoutResult(status ->
            insertUser(invalid, "unbound-" + invalid, "SUPPLIER", "ACTIVE")))
            .hasStackTraceContaining("Invalid supplier account lifecycle");
        assertThat(jdbc.queryForObject("select count(*) from casms_core.app_user where id = ?",
            Integer.class, invalid)).isZero();

        UUID bound = account("SUPPLIER", supplier).id();
        assertThatThrownBy(() -> jdbc.update("delete from casms_core.supplier_account where user_id = ?", bound))
            .hasStackTraceContaining("Invalid supplier account lifecycle");
        assertThatThrownBy(() -> jdbc.update("update casms_core.app_user set role = 'ADMIN' where id = ?", bound))
            .hasStackTraceContaining("Invalid supplier account lifecycle");
        assertThatThrownBy(() -> jdbc.update("update casms_core.supplier set status = 'INACTIVE' where id = ?", supplier))
            .hasStackTraceContaining("Invalid supplier account lifecycle");
        assertThatThrownBy(() -> insertUser(invalid, "pos-" + invalid, "POS", "ACTIVE"))
            .hasStackTraceContaining("app_user_role_check");

        assertThat(jdbc.queryForObject("select supplier_id from casms_core.supplier_account where user_id = ?",
            UUID.class, bound)).isEqualTo(supplier);
        tx.executeWithoutResult(status -> {
            jdbc.update("update casms_core.app_user set status = 'DISABLED' where id = ?", bound);
            jdbc.update("update casms_core.supplier set status = 'INACTIVE' where id = ?", supplier);
        });
    }

    @Test
    void httpEnforcesSixRolesAndSupplierIsolation() throws Exception {
        UUID a = supplier();
        UUID b = supplier();
        assertThat(request("GET", "/api/auth/me", null, null).code()).isEqualTo(401);
        for (String role : new String[] {"ADMIN", "OPERATIONS_MANAGER", "SHIP_MANAGER",
                "ACTIVITY_SERVICE_MANAGER", "SUPPLIER", "PASSENGER"}) {
            var actor = account(role, role.equals("SUPPLIER") ? a : null);
            String token = login(actor.username(), PASSWORD);
            assertThat(request("GET", "/api/auth/me", token, null).code()).isEqualTo(200);
            int ownRead = request("GET", "/api/suppliers/" + a, token, null).code();
            assertThat(ownRead).isEqualTo(switch (role) {
                case "SUPPLIER", "ACTIVITY_SERVICE_MANAGER", "OPERATIONS_MANAGER" -> 200;
                case "SHIP_MANAGER" -> 404;
                default -> 403;
            });
            int otherRead = request("GET", "/api/suppliers/" + b, token, null).code();
            assertThat(otherRead).isEqualTo(switch (role) {
                case "ACTIVITY_SERVICE_MANAGER", "OPERATIONS_MANAGER" -> 200;
                case "SUPPLIER", "SHIP_MANAGER" -> 404;
                default -> 403;
            });
            assertThat(request("POST", "/api/suppliers", token, Map.of("code", "profile-" + UUID.randomUUID(), "name", "New supplier", "kind", "SERVICE_ACTIVITY")).code())
                .isEqualTo(role.equals("ACTIVITY_SERVICE_MANAGER") ? 201 : 403);
        }
        String bToken = login(account("SUPPLIER", b).username(), PASSWORD);
        assertThat(request("GET", "/api/suppliers/" + a, bToken, null).code()).isEqualTo(404);
    }

    @Test
    void staleTokensStayInvalidAfterAccountReactivationAndSupplierRebinding() throws Exception {
        UUID a = supplier();
        UUID b = supplier();
        var actor = account("SUPPLIER", a);
        String original = login(actor.username(), PASSWORD);
        jdbc.update("update casms_core.supplier_account set supplier_id = ? where user_id = ?", b, actor.id());
        assertThat(request("GET", "/api/auth/me", original, null).code()).isEqualTo(401);
        String rebound = login(actor.username(), PASSWORD);
        jdbc.update("update casms_core.app_user set status = 'DISABLED' where id = ?", actor.id());
        assertThat(request("GET", "/api/auth/me", rebound, null).code()).isEqualTo(401);
        jdbc.update("update casms_core.app_user set status = 'ACTIVE' where id = ?", actor.id());
        assertThat(request("GET", "/api/auth/me", rebound, null).code()).isEqualTo(401);
    }

    @Test
    void registrationRequiresExplicitPassengerRole() throws Exception {
        String username = "registration-" + UUID.randomUUID();
        assertThat(request("POST", "/api/auth/register", null,
            Map.of("username", username, "password", PASSWORD)).code()).isEqualTo(400);
        assertThat(request("POST", "/api/auth/register", null,
            Map.of("username", username, "password", PASSWORD, "role", "ADMIN")).code()).isEqualTo(400);
        assertThat(request("POST", "/api/auth/register", null,
            Map.of("username", username, "password", PASSWORD, "role", "PASSENGER")).code()).isEqualTo(201);
        assertThat(request("GET", "/api/auth/me", login(username, PASSWORD), null).code()).isEqualTo(200);
    }

    @Test
    void supplierPermissionsDenyCrossTenantWritesAndNonAsmAggregate() {
        var policy = new IamPolicy();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        for (HumanRole role : HumanRole.values()) {
            var actor = new CorePrincipal(UUID.randomUUID(), "fixture", role, 0, a);
            if (role == HumanRole.SUPPLIER) {
                policy.requireSupplierWrite(actor, a);
                assertThatThrownBy(() -> policy.requireSupplierWrite(actor, b))
                    .hasMessageContaining("404");
            } else {
                assertThatThrownBy(() -> policy.requireSupplierWrite(actor, a))
                    .hasMessageContaining("403");
            }
            if (role == HumanRole.ACTIVITY_SERVICE_MANAGER) {
                policy.requireSupplierAggregate(actor);
            } else {
                assertThatThrownBy(() -> policy.requireSupplierAggregate(actor))
                    .hasMessageContaining("403");
            }
        }
    }

    @Test
    void administratorInvitesSupplierAndActivationIsSingleUse() throws Exception {
        var admin = account("ADMIN", null);
        var ops = account("OPERATIONS_MANAGER", null);
        UUID owner = supplier();
        String username = "invite-" + UUID.randomUUID();
        var data = Map.of("username", username, "role", "SUPPLIER", "supplierId", owner.toString());
        assertThat(request("POST", "/api/admin/users", login(ops.username(), PASSWORD), data).code())
            .isEqualTo(403);
        String adminToken = login(admin.username(), PASSWORD);
        Reply accepted = request("POST", "/api/admin/users", adminToken, data);
        assertThat(accepted.code()).isEqualTo(201);
        String token = accepted.body().get("token").asText();
        var activation = Map.of("token", token, "password", PASSWORD);
        assertThat(request("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD)).code())
            .isEqualTo(401);
        assertThat(request("POST", "/api/auth/activate", null, activation).code()).isEqualTo(204);
        assertThat(request("POST", "/api/auth/activate", null, activation).code()).isEqualTo(400);
        String accessToken = login(username, PASSWORD);
        assertThat(request("GET", "/api/suppliers/" + owner, accessToken, null).code()).isEqualTo(200);
        String resetToken = request("POST", "/api/admin/users/" + accepted.body().get("userId").asText() +
            "/reset", adminToken, null).body().get("token").asText();
        assertThat(request("POST", "/api/auth/activate", null,
            Map.of("token", resetToken, "password", randomCredential())).code()).isEqualTo(204);
        assertThat(request("GET", "/api/auth/me", accessToken, null).code()).isEqualTo(401);

        UUID disabled = supplier();
        jdbc.update("update casms_core.supplier set status = 'INACTIVE' where id = ?", disabled);
        String rejected = "invite-" + UUID.randomUUID();
        assertThat(request("POST", "/api/admin/users", adminToken,
            Map.of("username", rejected, "role", "SUPPLIER", "supplierId", disabled.toString())).code())
            .isEqualTo(404);
        assertThat(jdbc.queryForObject("select count(*) from casms_core.app_user where username = ?",
            Integer.class, rejected)).isZero();
    }

    @Test
    void runtimeExposesOnlyDocumentedCoreApiMappings() {
        var coreRoutes = routes.getHandlerMethods().entrySet().stream()
            
            .flatMap(entry -> entry.getKey().getMethodsCondition().getMethods().stream()
                .flatMap(method -> entry.getKey().getPatternValues().stream()
                    .map(pattern -> method + " " + pattern)))
            .filter(route -> route.contains("/api/auth/") || route.contains("/api/admin/users")
                || route.equals("POST /api/suppliers") || route.equals("GET /api/suppliers/{id}"))
            .toList();
        assertThat(coreRoutes).containsExactlyInAnyOrder(
            "POST /api/auth/register", "POST /api/auth/register-phone", "POST /api/auth/login",
            "POST /api/auth/activate", "POST /api/auth/activate-passenger",
            "POST /api/auth/activate-passenger/resend",
            "POST /api/auth/forgot-password", "POST /api/auth/reset-password",
            "POST /api/auth/change-password",
            "GET /api/auth/me", "GET /api/admin/users", "POST /api/admin/users",
            "POST /api/admin/users/{id}/reset", "PUT /api/admin/users/{id}/role",
            "POST /api/admin/users/{id}/disable", "POST /api/admin/users/{id}/enable",
            "POST /api/suppliers", "GET /api/suppliers/{id}");
    }

    private Account account(String role, UUID supplier) {
        UUID id = UUID.randomUUID();
        String username = "test-" + id;
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            insertUser(id, username, role, "ACTIVE");
            if (supplier != null) {
                jdbc.update("insert into casms_core.supplier_account values (?, ?)", id, supplier);
            }
        });
        return new Account(id, username);
    }

    private void insertUser(UUID id, String username, String role, String status) {
        jdbc.update("""
            insert into casms_core.app_user (id, username, role, status, password_hash)
            values (?, ?, ?, ?, ?)
            """, id, username, role, status, new BCryptPasswordEncoder().encode(PASSWORD));
    }

    private UUID supplier() {
        return jdbc.queryForObject("""
            insert into casms_core.supplier (name, status) values ('Supplier fixture', 'ACTIVE') returning id
            """, UUID.class);
    }

    private String login(String username, String password) throws Exception {
        Reply reply = request("POST", "/api/auth/login", null, Map.of("username", username, "password", password));
        assertThat(reply.code()).isEqualTo(200);
        return reply.body().get("accessToken").asText();
    }

    private Reply request(String method, String path, String bearer, Map<String, String> body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
        }
        var payload = body == null ? HttpRequest.BodyPublishers.noBody() :
            HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        var response = client.send(builder.method(method, payload).build(), HttpResponse.BodyHandlers.ofString());
        JsonNode document = response.body().isBlank() ? json.nullNode() : json.readTree(response.body());
        return new Reply(response.statusCode(), document);
    }

    private static String randomCredential() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private record Account(UUID id, String username) {}
    private record Reply(int code, JsonNode body) {}
}








