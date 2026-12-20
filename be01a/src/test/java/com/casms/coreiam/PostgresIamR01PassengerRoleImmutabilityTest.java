package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresIamR01PassengerRoleImmutabilityTest {
    private static final String PASSWORD = "IamR01#Password2026!";

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void passengerRoleIsStrictlyImmutableAcrossApiAndDirectSql() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, "ACTIVE", null);
        UUID supplierId = jdbc.queryForObject("""
                INSERT INTO casms_core.supplier(name, kind, status)
                VALUES (?, 'SERVICE_ACTIVITY', 'ACTIVE') RETURNING id
                """, UUID.class, "IAM-R01 Sup " + suffix());

        // 1. Register an ACTIVE PASSENGER via phone registration (creates passenger_profile)
        String rand4 = String.format("%04d", Math.abs(UUID.randomUUID().hashCode() % 10000));
        String paxPhone = "091388" + rand4;
        var regPax = expect("POST", "/api/auth/register-phone", null, Map.of(
                "phone", paxPhone, "password", PASSWORD, "fullName", "Immutable Passenger",
                "dateOfBirth", "1994-08-20", "nationality", "VN"), 201);
        UUID activePaxId = UUID.fromString(regPax.path("userId").asText());
        String paxJwt = expect("POST", "/api/auth/login", null,
                Map.of("username", paxPhone, "password", PASSWORD), 200).path("accessToken").asText();
        Actor activePax = new Actor(activePaxId, paxJwt);

        long initialAuthVersion = jdbc.queryForObject(
                "SELECT auth_version FROM casms_core.app_user WHERE id = ?", Long.class, activePaxId);
        long initialProfileCount = jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.passenger_profile WHERE user_id = ?", Long.class, activePaxId);
        assertThat(initialProfileCount).isEqualTo(1L);

        // 2. ADMIN attempting to convert ACTIVE PASSENGER to EVERY one of the other 8 HumanRoles -> 409 PASSENGER_ROLE_IMMUTABLE
        for (HumanRole target : HumanRole.values()) {
            if (target == HumanRole.PASSENGER) continue;
            Map<String, Object> body = target == HumanRole.SUPPLIER
                    ? Map.of("role", target.name(), "supplierId", supplierId.toString())
                    : Map.of("role", target.name());
            var err = expect("PUT", "/api/admin/users/" + activePaxId + "/role", admin, body, 409);
            assertThat(err.path("code").asText()).isEqualTo("PASSENGER_ROLE_IMMUTABLE");
        }

        // 3. Verify ACTIVE PASSENGER state (role, auth_version, profile) is completely unchanged
        assertThat(jdbc.queryForObject("SELECT role FROM casms_core.app_user WHERE id = ?", String.class, activePaxId))
                .isEqualTo("PASSENGER");
        assertThat(jdbc.queryForObject("SELECT auth_version FROM casms_core.app_user WHERE id = ?", Long.class, activePaxId))
                .isEqualTo(initialAuthVersion);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.passenger_profile WHERE user_id = ?", Long.class, activePaxId))
                .isEqualTo(1L);

        // 4. PENDING PASSENGER & DISABLED PASSENGER -> 409 PASSENGER_ROLE_IMMUTABLE
        var pendingInv = expect("POST", "/api/admin/users", admin,
                Map.of("username", "pending_pax_" + suffix(), "role", "PASSENGER"), 201);
        UUID pendingPaxId = jdbc.queryForObject(
                "SELECT user_id FROM casms_core.user_invite WHERE token_hash = encode(digest(?, 'sha256'), 'hex')",
                UUID.class, pendingInv.path("token").asText());
        assertThat(expect("PUT", "/api/admin/users/" + pendingPaxId + "/role", admin,
                Map.of("role", "STAFF_MANAGER"), 409).path("code").asText())
                .isEqualTo("PASSENGER_ROLE_IMMUTABLE");

        var disabledPax = seedUser(HumanRole.PASSENGER, "DISABLED", null);
        assertThat(expect("PUT", "/api/admin/users/" + disabledPax.id() + "/role", admin,
                Map.of("role", "OPERATIONS_MANAGER"), 409).path("code").asText())
                .isEqualTo("PASSENGER_ROLE_IMMUTABLE");

        // 5. PASSENGER trying to change own role -> 403 Forbidden
        expect("PUT", "/api/admin/users/" + activePaxId + "/role", activePax,
                Map.of("role", "ADMIN"), 403);

        // 6. Identity separation: internal/partner accounts CANNOT be converted to PASSENGER
        var staffUser = seedUser(HumanRole.STAFF_MANAGER, "ACTIVE", null);
        var supplierUser = seedUser(HumanRole.SUPPLIER, "ACTIVE", supplierId);
        long supAuthBefore = jdbc.queryForObject(
                "SELECT auth_version FROM casms_core.app_user WHERE id = ?", Long.class, supplierUser.id());

        assertThat(expect("PUT", "/api/admin/users/" + staffUser.id() + "/role", admin,
                Map.of("role", "PASSENGER"), 409).path("code").asText())
                .isEqualTo("PASSENGER_ROLE_IMMUTABLE");
        assertThat(expect("PUT", "/api/admin/users/" + supplierUser.id() + "/role", admin,
                Map.of("role", "PASSENGER"), 409).path("code").asText())
                .isEqualTo("PASSENGER_ROLE_IMMUTABLE");

        // Supplier binding & auth_version MUST remain intact after rejected conversion to PASSENGER
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.supplier_account WHERE user_id = ?",
                Long.class, supplierUser.id())).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT auth_version FROM casms_core.app_user WHERE id = ?",
                Long.class, supplierUser.id())).isEqualTo(supAuthBefore);

        // 7. Direct SQL UPDATE via runtime DB role (jdbc) MUST be blocked by V44 trigger in both directions
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.app_user SET role = 'STAFF_MANAGER' WHERE id = ?", activePaxId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("PASSENGER_ROLE_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE casms_core.app_user SET role = 'PASSENGER' WHERE id = ?", staffUser.id()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("PASSENGER_ROLE_IMMUTABLE");

        // 8. PASSENGER lifecycle still works: view trips, bookings history, change password, activation
        expect("GET", "/api/passenger/me/trips", activePax, null, 200);
        expect("GET", "/api/bookings/me", activePax, null, 200);
        String newPw = "IamR01#NewPass2026!";
        expect("POST", "/api/auth/change-password", activePax,
                Map.of("currentPassword", PASSWORD, "newPassword", newPw), 204);
        expect("POST", "/api/auth/login", null, Map.of("username", paxPhone, "password", newPw), 200);
        expect("POST", "/api/auth/activate", null,
                Map.of("token", pendingInv.path("token").asText(), "password", PASSWORD), 204);

        // 9. Valid internal role change still succeeds (STAFF_MANAGER -> SHIP_MANAGER -> SUPPLIER -> STAFF_MANAGER)
        var changed = expect("PUT", "/api/admin/users/" + staffUser.id() + "/role", admin,
                Map.of("role", "SHIP_MANAGER"), 200);
        assertThat(changed.path("role").asText()).isEqualTo("SHIP_MANAGER");
        var toSup = expect("PUT", "/api/admin/users/" + staffUser.id() + "/role", admin,
                Map.of("role", "SUPPLIER", "supplierId", supplierId.toString()), 200);
        assertThat(toSup.path("role").asText()).isEqualTo("SUPPLIER");
        var backToStaff = expect("PUT", "/api/admin/users/" + staffUser.id() + "/role", admin,
                Map.of("role", "STAFF_MANAGER"), 200);
        assertThat(backToStaff.path("role").asText()).isEqualTo("STAFF_MANAGER");
    }

    private record Actor(UUID id, String jwt) {}

    private Actor seedUser(HumanRole role, String status, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "iamr01_" + role.name().toLowerCase() + "_" + suffix();
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, username, passwords.encode(PASSWORD), role.name(), status);
            if (supplierId != null) {
                jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
            }
        });
        String jwt = "ACTIVE".equals(status)
                ? expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200)
                        .path("accessToken").asText()
                : null;
        return new Actor(id, jwt);
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expected) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "application/json");
        if (actor != null && actor.jwt() != null) {
            b.header("Authorization", "Bearer " + actor.jwt());
        }
        if (body != null) {
            b.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode())
                .as("%s %s -> expected %d, got %d body=%s", method, path, expected, res.statusCode(), res.body())
                .isEqualTo(expected);
        return res.body() == null || res.body().isBlank() ? json.createObjectNode() : json.readTree(res.body());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
