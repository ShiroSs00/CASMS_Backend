package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresRbacRealignmentTest {
    private static final String PASSWORD = "RbacTest#Password2026!";
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void rbacR1NineRolesAndSignupHardening() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        UUID supplierId = jdbc.queryForObject("""
                INSERT INTO casms_core.supplier(name, kind, status)
                VALUES (?, 'SERVICE_ACTIVITY', 'ACTIVE') RETURNING id
                """, UUID.class, "RBAC Sup " + suffix());

        // 1. Admin creates accounts across the 8 internal/partner HumanRoles; PASSENGER is blocked by IAM-R02 (409)
        assertThat(HumanRole.values()).hasSize(9);
        for (HumanRole r : HumanRole.values()) {
            Map<String, Object> body = r == HumanRole.SUPPLIER
                    ? Map.of("username", "rbac_" + r.name().toLowerCase() + "_" + suffix(), "role", r.name(), "supplierId", supplierId)
                    : Map.of("username", "rbac_" + r.name().toLowerCase() + "_" + suffix(), "role", r.name());
            if (r == HumanRole.PASSENGER) {
                var err = expect("POST", "/api/admin/users", admin, body, 409);
                assertThat(err.path("code").asText()).isEqualTo("PASSENGER_SELF_SERVICE_REQUIRED");
                continue;
            }
            var inv = expect("POST", "/api/admin/users", admin, body, 201);
            assertThat(inv.path("token").asText()).isNotBlank();
            expect("POST", "/api/auth/activate", null, Map.of("token", inv.path("token").asText(), "password", PASSWORD), 204);
        }

        // 2. Public registration ONLY allows PASSENGER; all 8 privileged roles rejected 400
        for (HumanRole r : HumanRole.values()) {
            int expectedStatus = r == HumanRole.PASSENGER ? 201 : 400;
            expect("POST", "/api/auth/register", null,
                    Map.of("username", "pub_" + r.name().toLowerCase() + "_" + suffix(), "password", PASSWORD, "role", r.name()),
                    expectedStatus);
        }
    }

    @Test
    void rbacR1MakerCheckerOwnershipFinanceStaffAndRevocation() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var ops = seedOps();
        var cmA = seedUser(HumanRole.CRUISE_MANAGER, null);
        var cmB = seedUser(HumanRole.CRUISE_MANAGER, null);
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var shipMgr = seedUser(HumanRole.SHIP_MANAGER, null);
        var otherShipMgr = seedUser(HumanRole.SHIP_MANAGER, null);
        var staffA = seedUser(HumanRole.STAFF_MANAGER, null);
        var staffB = seedUser(HumanRole.STAFF_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var passenger = seedUser(HumanRole.PASSENGER, null);

        // Provision ship model via ADMIN & self-provision ship via SHIP_MANAGER (RBAC-R2)
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 50,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "MR-" + suffix().toUpperCase(), "name", "RBAC Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "SR-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", shipMgr, Map.of(
                "code", shipCode, "name", "RBAC Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());

        // Cruise Manager has READ projection on ships/models/cabin-types, DENIED write on ship master
        expect("GET", "/api/ships", cmA, null, 200);
        expect("POST", "/api/ships", cmA, Map.of(
                "code", "IL-" + suffix().toUpperCase(), "name", "Illegal", "modelVersionId", verId,
                "registrationNumber", "IL1", "registrationCountry", "VN",
                "operatingCapacity", 50, "managerUserId", shipMgr.id(), "reason", "Illegal"), 403);

        // Ship Manager B denied access to Ship Manager A's ship
        expect("GET", "/api/ships/" + shipId, shipMgr, null, 200);
        expect("GET", "/api/ships/" + shipId, otherShipMgr, null, 403);

        // 3. Cruise Manager A creates a draft cruise; OPS CANNOT create draft cruise (SQL + Java Maker=CM)
        expect("POST", "/api/cruises", ops, Map.of(
                "code", "OPS-" + suffix().toUpperCase(), "title", "No Ops Draft", "shipId", shipId,
                "departureAt", "2027-08-01T08:00:00Z", "returnAt", "2027-08-03T08:00:00Z",
                "saleOpenAt", "2027-07-01T00:00:00Z", "saleCloseAt", "2027-07-31T00:00:00Z",
                "scopeCountry", "VN", "maxPassengers", 20), 403);

        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        var cruiseA = expect("POST", "/api/cruises", cmA, Map.ofEntries(
                Map.entry("code", "CMA-" + suffix().toUpperCase()), Map.entry("title", "CM A Cruise"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", "2027-08-01T08:00:00Z"), Map.entry("returnAt", "2027-08-03T08:00:00Z"),
                Map.entry("saleOpenAt", "2027-07-01T00:00:00Z"), Map.entry("saleCloseAt", "2027-07-31T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 20)), 201);
        UUID cruiseId = UUID.fromString(cruiseA.path("id").asText());

        // 8. Cruise Manager B CANNOT read or edit Cruise Manager A's cruise (403)
        expect("GET", "/api/cruises/" + cruiseId, cmB, null, 403);
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cmB,
                Map.of("costGroup", "OPERATION", "costType", "FUEL", "description", "Illegal", "estimatedVnd", 100000), 403);

        // 4. Cruise Manager A cannot approve or open sale
        expect("POST", "/api/cruises/" + cruiseId + "/approve", cmA, Map.of("revision", 0, "reason", "self"), 403);
        expect("POST", "/api/cruises/" + cruiseId + "/sale/open", cmA, Map.of("revision", 0, "reason", "self"), 403);

        // 7. SQL Maker/Checker guard blocks direct INSERT by non-CRUISE_MANAGER
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO casms_core.cruise(code, title, ship_id, model_version_id,
                    departure_at, return_at, sale_open_at, sale_close_at, scope_country, max_passengers,
                    created_by, updated_by)
                VALUES (?, 'SQL Bypass', ?, ?, '2027-09-01T08:00:00Z', '2027-09-02T08:00:00Z',
                    '2027-08-01T00:00:00Z', '2027-08-31T00:00:00Z', 'VN', 10, ?, ?)
                """, "SQL-" + suffix(), shipId, verId, ops.id(), ops.id()))
                .isInstanceOf(DataAccessException.class);

        // 12 & 13. CM A assigns ASM & OPS assigns STAFF_MANAGER to cruiseA; verify assignment scoping & history
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cmA,
                Map.of("managerUserId", asm.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staffA.id(), "assignmentType", "STAFF_MANAGER"), 200);

        var assignments = expect("GET", "/api/cruises/" + cruiseId + "/assignments", ops, null, 200);
        assertThat(assignments.size()).isEqualTo(3); // CRUISE_MANAGER + ASM + STAFF_MANAGER

        // Staff A accesses assigned cruise & bookings (payment masked); Staff B denied (403)
        expect("GET", "/api/cruises/" + cruiseId, staffA, null, 200);
        expect("GET", "/api/internal/cruises/" + cruiseId + "/bookings", staffA, null, 200);
        expect("GET", "/api/cruises/" + cruiseId, staffB, null, 403);
        expect("GET", "/api/internal/cruises/" + cruiseId + "/bookings", staffB, null, 403);
        // Staff A denied raw bank reconciliations & finance summary
        expect("GET", "/api/internal/payment-reconciliations", staffA, null, 403);
        expect("GET", "/api/internal/cruises/" + cruiseId + "/finance-summary", staffA, null, 403);

        // 16 & 17. Finance Officer accesses finance-summary & payment-reconciliations, DENIED booking creation & aggregate supplier dashboard
        expect("GET", "/api/internal/cruises/" + cruiseId + "/finance-summary", finance, null, 200);
        expect("GET", "/api/internal/payment-reconciliations", finance, null, 200);
        expect("GET", "/api/internal/supplier-dashboards", finance, null, 403);
        expect("GET", "/api/internal/supplier-dashboards", ops, null, 403);
        expect("GET", "/api/internal/supplier-dashboards", asm, null, 200);
        expect("POST", "/api/bookings", finance, Map.of("cruiseId", cruiseId), 403);
        expect("POST", "/api/bookings", staffA, Map.of("cruiseId", cruiseId), 403);
        expect("POST", "/api/payments/sepay/webhook", finance, Map.of("id", 999L), 401);

        // 20. Assignment reassignment revokes Staff A's operational scope immediately
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staffB.id(), "assignmentType", "STAFF_MANAGER"), 200);
        expect("GET", "/api/cruises/" + cruiseId, staffA, null, 403);
        expect("GET", "/api/cruises/" + cruiseId, staffB, null, 200);

        // 19. Role change blocked while assigned to active cruise; after handoff, role change succeeds & invalidates old JWT (401)
        expect("PUT", "/api/admin/users/" + staffB.id() + "/role", admin,
                Map.of("role", "FINANCE_OFFICER"), 409);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staffA.id(), "assignmentType", "STAFF_MANAGER"), 200);
        expect("PUT", "/api/admin/users/" + staffB.id() + "/role", admin,
                Map.of("role", "FINANCE_OFFICER"), 200);
        expect("GET", "/api/cruises/" + cruiseId, staffB, null, 401); // Old JWT rejected!

        // Re-login with new role works as FINANCE_OFFICER
        String newJwt = login(staffB.username());
        var staffBAsFinance = new Actor(staffB.id(), staffB.username(), newJwt);
        expect("GET", "/api/internal/payment-reconciliations", staffBAsFinance, null, 200);
        // Passenger still cannot access internal finance or admin endpoints
        expect("GET", "/api/internal/payment-reconciliations", passenger, null, 403);
    }

    private record Actor(UUID id, String username, String token) {}

    private Actor seedUser(HumanRole role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = role.name().toLowerCase() + "_" + suffix();
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, password_hash, role, status)
                VALUES (?, ?, ?, ?, 'ACTIVE')
                """, id, username, passwords.encode(PASSWORD), role.name());
        if (supplierId != null) {
            jdbc.update("INSERT INTO casms_core.supplier_account(user_id, supplier_id) VALUES (?, ?)", id, supplierId);
        }
        return new Actor(id, username, login(username));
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

    private String login(String username) throws Exception {
        var res = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200);
        return res.path("accessToken").asText();
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json");
        if (actor != null) {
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

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
