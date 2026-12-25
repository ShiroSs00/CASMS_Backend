package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresClean01IamRbacTest {
    private static final String PASSWORD = "Clean01#Password2026!";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager txManager;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void a01ToA04AdminDirectoryRbacFilterSearchSortPaginationAndNoSecrets() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        UUID supplierId = seedSupplier("ACTIVE");
        String tag = "dir" + suffix();
        var u1 = seedNamedUser(tag + "_alpha", HumanRole.CRUISE_MANAGER, "ACTIVE", null);
        var u2 = seedNamedUser(tag + "_beta", HumanRole.FINANCE_OFFICER, "ACTIVE", null);
        var u3 = seedNamedUser(tag + "_gamma", HumanRole.SUPPLIER, "ACTIVE", supplierId);

        // A01: ADMIN reads directory
        var page0 = expect("GET", "/api/admin/users?q=" + enc(tag) + "&page=0&size=2&sort=username,asc", admin, null, 200);
        assertThat(page0.path("total").asLong()).isEqualTo(3L);
        assertThat(page0.path("page").asInt()).isEqualTo(0);
        assertThat(page0.path("size").asInt()).isEqualTo(2);
        assertThat(page0.path("items").size()).isEqualTo(2);
        assertThat(page0.path("items").get(0).path("username").asText()).isEqualTo(u1.username());
        assertThat(page0.path("items").get(1).path("username").asText()).isEqualTo(u2.username());

        // A03: Page 1, desc sort, role filter, status filter, SQL wildcard escape, invalid params -> 400
        var page1 = expect("GET", "/api/admin/users?q=" + enc(tag) + "&page=1&size=2&sort=username,asc", admin, null, 200);
        assertThat(page1.path("items").size()).isEqualTo(1);
        assertThat(page1.path("items").get(0).path("username").asText()).isEqualTo(u3.username());
        assertThat(page1.path("items").get(0).path("supplierId").asText()).isEqualTo(supplierId.toString());

        var desc = expect("GET", "/api/admin/users?q=" + enc(tag) + "&sort=username,desc", admin, null, 200);
        assertThat(desc.path("items").get(0).path("username").asText()).isEqualTo(u3.username());

        var roleFiltered = expect("GET", "/api/admin/users?q=" + enc(tag) + "&role=FINANCE_OFFICER&status=ACTIVE", admin, null, 200);
        assertThat(roleFiltered.path("total").asLong()).isEqualTo(1L);
        assertThat(roleFiltered.path("items").get(0).path("id").asText()).isEqualTo(u2.id().toString());

        // Wildcard '%' must be escaped, not match all users
        var wildcard = expect("GET", "/api/admin/users?q=" + enc("%"), admin, null, 200);
        assertThat(wildcard.path("total").asLong()).isZero();

        expect("GET", "/api/admin/users?size=101", admin, null, 400);
        expect("GET", "/api/admin/users?page=-1", admin, null, 400);
        expect("GET", "/api/admin/users?status=INVALID", admin, null, 400);
        expect("GET", "/api/admin/users?sort=password_hash,asc", admin, null, 400);

        // A04: No credential or token leakage in JSON response
        String raw = page0.toString();
        assertThat(raw).doesNotContain("passwordHash", "password_hash", "tokenHash", "authVersion", "secret");

        // A02: Unauthenticated -> 401; all 8 non-ADMIN roles -> 403
        expect("GET", "/api/admin/users", null, null, 401);
        for (HumanRole r : HumanRole.values()) {
            if (r == HumanRole.ADMIN) continue;
            var actor = seedUser(r, r == HumanRole.SUPPLIER ? supplierId : null);
            expect("GET", "/api/admin/users", actor, null, 403);
            expect("POST", "/api/admin/users/" + u2.id() + "/disable", actor, null, 403);
            expect("POST", "/api/admin/users/" + u2.id() + "/enable", actor, null, 403);
        }
    }

    @Test
    void a05ToA09AndA17ToA19AccountLifecycleTokensAndSessionInvalidation() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        String oldJwt = finance.token();

        // A05: Disable valid account -> 200, idempotent repeat -> 200
        var disabled = expect("POST", "/api/admin/users/" + finance.id() + "/disable", admin, null, 200);
        assertThat(disabled.path("status").asText()).isEqualTo("DISABLED");
        var disabledAgain = expect("POST", "/api/admin/users/" + finance.id() + "/disable", admin, null, 200);
        assertThat(disabledAgain.path("status").asText()).isEqualTo("DISABLED");

        // Hard-delete blocked at SQL layer
        assertThatThrownBy(() -> jdbc.update("DELETE FROM casms_core.app_user WHERE id = ?", finance.id()))
                .isInstanceOf(DataAccessException.class);

        // A06: DISABLED account cannot login
        expect("POST", "/api/auth/login", null, Map.of("username", finance.username(), "password", PASSWORD), 401);

        // A07: JWT issued before disable is rejected immediately
        expect("GET", "/api/auth/me", finance, null, 401);

        // A08: Enable restores ACTIVE, new login succeeds, OLD JWT stays invalid (401)
        var enabled = expect("POST", "/api/admin/users/" + finance.id() + "/enable", admin, null, 200);
        assertThat(enabled.path("status").asText()).isEqualTo("ACTIVE");
        expect("GET", "/api/auth/me", new Actor(finance.id(), finance.username(), oldJwt), null, 401);
        String postEnableJwt = login(finance.username(), PASSWORD);
        expect("GET", "/api/auth/me", new Actor(finance.id(), finance.username(), postEnableJwt), null, 200);

        // A09: Cannot enable PENDING account or DISABLED account without password_hash
        var inv = expect("POST", "/api/admin/users", admin,
                Map.of("username", "pend_" + suffix(), "role", "FINANCE_OFFICER"), 201);
        UUID pendingId = UUID.fromString(inv.path("userId").asText());
        String pendingToken = inv.path("token").asText();
        var pendingEnableErr = expect("POST", "/api/admin/users/" + pendingId + "/enable", admin, null, 409);
        assertThat(pendingEnableErr.path("code").asText()).isEqualTo("ACCOUNT_PENDING_ACTIVATION");

        // A18: Disable PENDING user revokes invitation token and prevents enable without credential
        expect("POST", "/api/admin/users/" + pendingId + "/disable", admin, null, 200);
        expect("POST", "/api/auth/activate", null, Map.of("token", pendingToken, "password", PASSWORD), 400);
        var noCredErr = expect("POST", "/api/admin/users/" + pendingId + "/enable", admin, null, 409);
        assertThat(noCredErr.path("code").asText()).isEqualTo("CREDENTIAL_REQUIRED");

        // A09 (Supplier): Cannot enable SUPPLIER account when supplier is DISABLED
        UUID supId = seedSupplier("ACTIVE");
        var supUser = seedUser(HumanRole.SUPPLIER, supId);
        expect("POST", "/api/admin/users/" + supUser.id() + "/disable", admin, null, 200);
        jdbc.update("UPDATE casms_core.supplier SET status = 'INACTIVE' WHERE id = ?", supId);
        var supInactiveErr = expect("POST", "/api/admin/users/" + supUser.id() + "/enable", admin, null, 409);
        assertThat(supInactiveErr.path("code").asText()).isEqualTo("SUPPLIER_INACTIVE");

        // A17 & A18 & A19: Reset token single-use, replacement invalidation, expiry, post-disable rejection, JWT invalidation
        var reset1 = expect("POST", "/api/admin/users/" + finance.id() + "/reset", admin, null, 200);
        String t1 = reset1.path("token").asText();
        var reset2 = expect("POST", "/api/admin/users/" + finance.id() + "/reset", admin, null, 200);
        String t2 = reset2.path("token").asText();
        // Old token t1 invalidated by issuing t2
        expect("POST", "/api/auth/activate", null, Map.of("token", t1, "password", "NewPass#123456!"), 400);
        // Expiry check
        jdbc.update("UPDATE casms_core.user_invite SET expires_at = now() - interval '5 minutes' WHERE user_id = ?", finance.id());
        expect("POST", "/api/auth/activate", null, Map.of("token", t2, "password", "NewPass#123456!"), 400);
        // Fresh reset token redeemed once, invalidates previous JWT (A19), second use rejected (A17)
        var reset3 = expect("POST", "/api/admin/users/" + finance.id() + "/reset", admin, null, 200);
        String t3 = reset3.path("token").asText();
        String newPwd = "RotatedPass#2026!";
        expect("POST", "/api/auth/activate", null, Map.of("token", t3, "password", newPwd), 204);
        expect("POST", "/api/auth/activate", null, Map.of("token", t3, "password", newPwd), 400);
        expect("GET", "/api/auth/me", new Actor(finance.id(), finance.username(), postEnableJwt), null, 401);
        login(finance.username(), newPwd);

        // A18: Pending reset token revoked on disable
        var reset4 = expect("POST", "/api/admin/users/" + finance.id() + "/reset", admin, null, 200);
        String t4 = reset4.path("token").asText();
        expect("POST", "/api/admin/users/" + finance.id() + "/disable", admin, null, 200);
        expect("POST", "/api/auth/activate", null, Map.of("token", t4, "password", "Illegal#2026!"), 400);
    }

    @Test
    void a10ToA12AndA16OperationalBlockersHandoffHistoricalPreservationAndRoleChange() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var ops = seedOps();
        var shipMgr1 = seedUser(HumanRole.SHIP_MANAGER, null);
        var shipMgr2 = seedUser(HumanRole.SHIP_MANAGER, null);
        var cm1 = seedUser(HumanRole.CRUISE_MANAGER, null);
        var cm2 = seedUser(HumanRole.CRUISE_MANAGER, null);
        var asm1 = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var asm2 = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var staff1 = seedUser(HumanRole.STAFF_MANAGER, null);
        var staff2 = seedUser(HumanRole.STAFF_MANAGER, null);

        UUID shipId = provisionShip(admin, shipMgr1);
        UUID cruiseId = createDraftCruise(cm1, shipId);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm1,
                Map.of("managerUserId", asm1.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staff1.id(), "assignmentType", "STAFF_MANAGER"), 200);

        // A10: Disable blocked with 409 OPERATIONAL_BLOCKER + blockers[] for all 4 assigned roles
        var shipErr = expect("POST", "/api/admin/users/" + shipMgr1.id() + "/disable", admin, null, 409);
        assertThat(shipErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");
        assertThat(shipErr.path("blockers").get(0).path("entityType").asText()).isEqualTo("SHIP");
        assertThat(shipErr.path("blockers").get(0).path("entityId").asText()).isEqualTo(shipId.toString());

        for (var assigned : List.of(cm1, asm1, staff1)) {
            var err = expect("POST", "/api/admin/users/" + assigned.id() + "/disable", admin, null, 409);
            assertThat(err.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");
            assertThat(err.path("blockers").get(0).path("entityType").asText()).isEqualTo("CRUISE");
            assertThat(err.path("blockers").get(0).path("entityId").asText()).isEqualTo(cruiseId.toString());
        }

        // A16: Role change blocked while assigned to active cruise/ship
        var cmRoleErr = expect("PUT", "/api/admin/users/" + cm1.id() + "/role", admin,
                Map.of("role", "FINANCE_OFFICER"), 409);
        assertThat(cmRoleErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");
        var staffRoleErr = expect("PUT", "/api/admin/users/" + staff1.id() + "/role", admin,
                Map.of("role", "FINANCE_OFFICER"), 409);
        assertThat(staffRoleErr.path("code").asText()).isEqualTo("OPERATIONAL_BLOCKER");

        // A11: After valid handoff, disable succeeds and re-enable does NOT restore old assignments
        expect("POST", "/api/ships/" + shipId + "/manager/reassign", ops,
                Map.of("managerUserId", shipMgr2.id(), "reason", "Handoff before disable", "revision", 0), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm1,
                Map.of("managerUserId", asm2.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", cm2.id(), "assignmentType", "CRUISE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staff2.id(), "assignmentType", "STAFF_MANAGER"), 200);

        expect("POST", "/api/admin/users/" + shipMgr1.id() + "/disable", admin, null, 200);
        expect("POST", "/api/admin/users/" + cm1.id() + "/disable", admin, null, 200);
        expect("POST", "/api/admin/users/" + asm1.id() + "/disable", admin, null, 200);
        expect("POST", "/api/admin/users/" + staff1.id() + "/disable", admin, null, 200);

        // Disabled user cannot change role (409 ACCOUNT_DISABLED) or receive new assignment (409)
        var disabledRoleErr = expect("PUT", "/api/admin/users/" + staff1.id() + "/role", admin,
                Map.of("role", "FINANCE_OFFICER"), 409);
        assertThat(disabledRoleErr.path("code").asText()).isEqualTo("ACCOUNT_DISABLED");
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staff1.id(), "assignmentType", "STAFF_MANAGER"), 409);

        // Re-enabling does NOT restore revoked assignments
        expect("POST", "/api/admin/users/" + staff1.id() + "/enable", admin, null, 200);
        String staff1NewJwt = login(staff1.username(), PASSWORD);
        expect("GET", "/api/cruises/" + cruiseId, new Actor(staff1.id(), staff1.username(), staff1NewJwt), null, 403);

        // A12: Historical assignments preserved (not deleted), and COMPLETED cruise does NOT block disable
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.ship_manager_assignment WHERE manager_user_id = ? AND assignment_status = 'CLOSED'",
                Integer.class, shipMgr1.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_manager WHERE manager_user_id = ? AND active = false",
                Integer.class, cm1.id())).isEqualTo(1);

        // Mark cruise COMPLETED directly to verify completed-cruise assignment is NOT a blocker
        jdbc.update("UPDATE casms_core.cruise SET status = 'COMPLETED' WHERE id = ?", cruiseId);
        expect("POST", "/api/admin/users/" + cm2.id() + "/disable", admin, null, 200);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_manager WHERE cruise_id = ? AND manager_user_id = ?",
                Integer.class, cruiseId, cm2.id())).isEqualTo(1);
    }

    @Test
    void a13ToA15LastActiveAdminProtectionAndConcurrency() throws Exception {
        // Disable any pre-existing active ADMINs from prior test classes except 2 fresh ADMINs for deterministic check
        var adminA = seedUser(HumanRole.ADMIN, null);
        var adminB = seedUser(HumanRole.ADMIN, null);
        jdbc.update("UPDATE casms_core.app_user SET status = 'DISABLED' WHERE role = 'ADMIN' AND status = 'ACTIVE' AND id NOT IN (?, ?)",
                adminA.id(), adminB.id());

        // A15: Concurrent disable of the last two ACTIVE ADMINs -> exactly 1 succeeds, 1 fails with 409, >=1 ACTIVE ADMIN survives
        var pool = Executors.newFixedThreadPool(2);
        try {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            var f1 = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/admin/users/" + adminA.id() + "/disable", adminB, null);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            var f2 = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/admin/users/" + adminB.id() + "/disable", adminA, null);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int s1 = f1.get(10, TimeUnit.SECONDS);
            int s2 = f2.get(10, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).contains(200);
            assertThat(List.of(s1, s2)).anyMatch(c -> c == 409 || c == 401);

            Long activeAdmins = jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.app_user WHERE role = 'ADMIN' AND status = 'ACTIVE'", Long.class);
            assertThat(activeAdmins).isEqualTo(1L);

            // Identify surviving active ADMIN
            UUID survivorId = jdbc.queryForObject(
                    "SELECT id FROM casms_core.app_user WHERE role = 'ADMIN' AND status = 'ACTIVE' LIMIT 1", UUID.class);
            Actor survivor = survivorId.equals(adminA.id()) ? adminA : adminB;

            // A13: Cannot disable last active ADMIN
            var disableLastErr = expect("POST", "/api/admin/users/" + survivor.id() + "/disable", survivor, null, 409);
            assertThat(disableLastErr.path("code").asText()).isEqualTo("LAST_ACTIVE_ADMIN");

            // A14: Cannot demote last active ADMIN
            var demoteLastErr = expect("PUT", "/api/admin/users/" + survivor.id() + "/role", survivor,
                    Map.of("role", "OPERATIONS_MANAGER"), 409);
            assertThat(demoteLastErr.path("code").asText()).isEqualTo("LAST_ACTIVE_ADMIN");

            // Direct SQL also cannot disable or demote last active ADMIN
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE casms_core.app_user SET status = 'DISABLED' WHERE id = ?", survivor.id()))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE casms_core.app_user SET role = 'FINANCE_OFFICER' WHERE id = ?", survivor.id()))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void a20ToA23SupplierIsolationIdorConcurrentDisableVsAssignAndCanonicalRoles() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var ops = seedOps();
        UUID supAId = seedSupplier("ACTIVE");
        UUID supBId = seedSupplier("ACTIVE");
        var supA = seedUser(HumanRole.SUPPLIER, supAId);
        var supB = seedUser(HumanRole.SUPPLIER, supBId);

        // A20: Supplier data isolation & header/query spoofing blocked
        expect("GET", "/api/suppliers/" + supAId, supA, null, 200);
        expect("GET", "/api/suppliers/" + supBId, supA, null, 404);
        expect("GET", "/api/supplier/me/dashboard?supplierId=" + supBId, supA, null, 400);

        // A21: Object-level IDOR isolation + ADMIN cannot bypass business approval
        var shipMgrA = seedUser(HumanRole.SHIP_MANAGER, null);
        var shipMgrB = seedUser(HumanRole.SHIP_MANAGER, null);
        var cmA = seedUser(HumanRole.CRUISE_MANAGER, null);
        var cmB = seedUser(HumanRole.CRUISE_MANAGER, null);
        UUID shipId = provisionShip(admin, shipMgrA);
        UUID cruiseId = createDraftCruise(cmA, shipId);

        expect("GET", "/api/ships/" + shipId, shipMgrA, null, 200);
        expect("GET", "/api/ships/" + shipId, shipMgrB, null, 403);
        expect("GET", "/api/cruises/" + cruiseId, cmA, null, 200);
        expect("GET", "/api/cruises/" + cruiseId, cmB, null, 403);
        expect("POST", "/api/cruises/" + cruiseId + "/approve", admin, Map.of("revision", 0, "reason", "bypass"), 403);

        // A22: Concurrent disable(staffTarget) vs assignManager(cruiseId, staffTarget) preserves invariant
        var staffTarget = seedUser(HumanRole.STAFF_MANAGER, null);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            var fDisable = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("POST", "/api/admin/users/" + staffTarget.id() + "/disable", admin, null);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            var fAssign = CompletableFuture.supplyAsync(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    return rawStatus("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                            Map.of("managerUserId", staffTarget.id(), "assignmentType", "STAFF_MANAGER"));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, pool);
            ready.await(5, TimeUnit.SECONDS);
            start.countDown();
            int disableCode = fDisable.get(10, TimeUnit.SECONDS);
            int assignCode = fAssign.get(10, TimeUnit.SECONDS);
            // Strictly one wins (200) and the other fails with 409; invariant NEVER broken
            assertThat(Set.of(disableCode, assignCode)).isEqualTo(Set.of(200, 409));

            String finalStatus = jdbc.queryForObject(
                    "SELECT status FROM casms_core.app_user WHERE id = ?", String.class, staffTarget.id());
            Integer activeAssign = jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.cruise_manager cm
                    JOIN casms_core.cruise c ON c.id = cm.cruise_id
                    WHERE cm.manager_user_id = ? AND cm.active = true AND c.status NOT IN ('COMPLETED','CANCELLED')
                    """, Integer.class, staffTarget.id());
            assertThat("DISABLED".equals(finalStatus) && activeAssign != null && activeAssign > 0).isFalse();
        } finally {
            pool.shutdownNow();
        }

        // A23: Exactly 9 canonical roles; legacy roles rejected at DB & API
        assertThat(HumanRole.values()).containsExactlyInAnyOrder(
                HumanRole.ADMIN, HumanRole.CRUISE_MANAGER, HumanRole.OPERATIONS_MANAGER,
                HumanRole.ACTIVITY_SERVICE_MANAGER, HumanRole.SHIP_MANAGER, HumanRole.STAFF_MANAGER,
                HumanRole.FINANCE_OFFICER, HumanRole.SUPPLIER, HumanRole.PASSENGER);
        for (String legacy : List.of("HR_MANAGER", "BOOKING_AGENT", "ONBOARD_STAFF", "CAPTAIN", "TOUR_GUIDE", "RECEPTIONIST")) {
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, 'ACTIVE')
                    """, UUID.randomUUID(), "leg_" + suffix(), passwords.encode(PASSWORD), legacy))
                    .isInstanceOf(DataAccessException.class);
        }
    }

    private record Actor(UUID id, String username, String token) {}

    private UUID seedSupplier(String status) {
        return jdbc.queryForObject("""
                INSERT INTO casms_core.supplier(name, kind, status)
                VALUES (?, 'SERVICE_ACTIVITY', ?) RETURNING id
                """, UUID.class, "Clean01 Sup " + suffix(), status);
    }

    private Actor seedUser(HumanRole role, UUID supplierId) throws Exception {
        return seedNamedUser(role.name().toLowerCase() + "_" + suffix(), role, "ACTIVE", supplierId);
    }

    private Actor seedNamedUser(String username, HumanRole role, String status, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, username, passwords.encode(PASSWORD), role.name(), status);
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        return new Actor(id, username, "ACTIVE".equals(status) ? login(username, PASSWORD) : null);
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

    private UUID provisionShip(Actor admin, Actor shipMgr) throws Exception {
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 50,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "MC-" + suffix().toUpperCase(), "name", "Clean01 Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "SC-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "Clean01 Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 201);
        return UUID.fromString(ship.path("id").asText());
    }

    private UUID createDraftCruise(Actor cm, UUID shipId) throws Exception {
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc);
        var cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", "CC-" + suffix().toUpperCase()), Map.entry("title", "Clean01 Cruise " + suffix()), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", "2027-08-10T08:00:00Z"), Map.entry("returnAt", "2027-08-12T08:00:00Z"),
                Map.entry("saleOpenAt", "2027-07-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-07-31T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201);
        return UUID.fromString(cruise.path("id").asText());
    }

    private String login(String username, String password) throws Exception {
        var res = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", password), 200);
        return res.path("accessToken").asText();
    }

    private int rawStatus(String method, String path, Actor actor, Object body) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null && actor.token() != null) {
            req.header("Authorization", "Bearer " + actor.token());
        }
        HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body));
        P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        req.method(method, pub);
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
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
        P03TestTemplateHelper.attachCruiseIfMatch(req, jdbc, method, path);
        req.method(method, pub);
        HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode())
                .withFailMessage("%s %s expected %d but was %d: %s", method, path, expectedStatus, res.statusCode(), res.body())
                .isEqualTo(expectedStatus);
        return (res.body() == null || res.body().isBlank()) ? json.createObjectNode() : json.readTree(res.body());
    }

    @Test
    void iam04AndIam05_pendingResetAndActivationEmailContract() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        String uname = "iam05-" + suffix();
        String email = uname + "@ocevie.vn";

        // Invalid email format rejected with 400 INVALID_EMAIL
        var badEmail = expect("POST", "/api/admin/users", admin,
                Map.of("username", "bad-" + suffix(), "role", "CRUISE_MANAGER", "email", "not-an-email"), 400);
        assertThat(badEmail.path("code").asText()).isEqualTo("INVALID_EMAIL");
        assertThat(badEmail.path("field").asText()).isEqualTo("email");

        // Invite with valid email -> PENDING user, stores contact_email, returns delivery metadata
        var invited = expect("POST", "/api/admin/users", admin,
                Map.of("username", uname, "role", "CRUISE_MANAGER", "email", "  " + email.toUpperCase() + "  "), 201);
        UUID userId = UUID.fromString(invited.path("userId").asText());
        String firstToken = invited.path("token").asText();
        assertThat(invited.path("emailDeliveryStatus").asText()).isIn("SENT", "SKIPPED", "FAILED");
        assertThat(invited.path("recipientEmailMasked").asText()).isEqualTo("i***@ocevie.vn");

        // GET /api/admin/users returns email field
        var listed = expect("GET", "/api/admin/users?q=" + enc(uname), admin, null, 200);
        assertThat(listed.path("items")).hasSize(1);
        assertThat(listed.path("items").get(0).path("email").asText()).isEqualTo(email);

        // IAM-05: Reset on PENDING account succeeds (200 OK) and invalidates first token
        var pendingReset = expect("POST", "/api/admin/users/" + userId + "/reset", admin, null, 200);
        String secondToken = pendingReset.path("token").asText();
        assertThat(secondToken).isNotBlank().isNotEqualTo(firstToken);
        assertThat(pendingReset.path("recipientEmailMasked").asText()).isEqualTo("i***@ocevie.vn");
        expect("POST", "/api/auth/activate", null, Map.of("token", firstToken, "password", "PendingPass#2026!"), 400);
        expect("POST", "/api/auth/activate", null, Map.of("token", secondToken, "password", "PendingPass#2026!"), 204);

        // Reset with override email updates contact_email on ACTIVE account
        String nextEmail = "updated-" + suffix() + "@ocevie.vn";
        var activeReset = expect("POST", "/api/admin/users/" + userId + "/reset", admin,
                Map.of("email", nextEmail), 200);
        assertThat(activeReset.path("recipientEmailMasked").asText()).isEqualTo("u***@ocevie.vn");

        // Reset on DISABLED account strictly rejected (404)
        expect("POST", "/api/admin/users/" + userId + "/disable", admin, null, 200);
        expect("POST", "/api/admin/users/" + userId + "/reset", admin, null, 404);
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
