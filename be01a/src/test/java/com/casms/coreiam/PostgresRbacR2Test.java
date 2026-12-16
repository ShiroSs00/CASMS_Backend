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
import java.time.LocalDate;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresRbacR2Test {
    private static final String PASSWORD = "RbacR2#Password2026!";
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
    void a01ToA11AdminTechnicalModelsAndShipManagerSelfProvisionAndOpsReassign() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var ops = seedOps();
        var sm1 = seedUser(HumanRole.SHIP_MANAGER, null);
        var sm2 = seedUser(HumanRole.SHIP_MANAGER, null);

        Map<String, Object> m1 = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 50,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
        Map<String, Object> m2 = Map.of(
                "schemaVersion", 1, "lengthMeters", 85, "beamMeters", 16, "capacity", 90,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 60,
                        "geometry", Map.of("worldMatrix", IDENTITY))));

        // A03 & A04: OPS (even with legacy fleet_capability rows!) and SHIP_MANAGER CANNOT create ship models
        expect("POST", "/api/ship-models", ops,
                Map.of("code", "NO-OPS-" + suffix().toUpperCase(), "name", "No Ops Model", "manifest", m1), 403);
        expect("POST", "/api/ship-models", sm1,
                Map.of("code", "NO-SM-" + suffix().toUpperCase(), "name", "No SM Model", "manifest", m1), 403);

        // A01 & A02: ADMIN creates ship model and creates new model version
        String modelCode = "ADM-" + suffix().toUpperCase();
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", modelCode, "name", "Admin Technical Model", "manifest", m1), 201);
        UUID modelId = UUID.fromString(model.path("id").asText());
        UUID ver1Id = UUID.fromString(model.path("version").path("id").asText());

        // OPS & SHIP_MANAGER cannot create model version
        expect("POST", "/api/ship-models/" + modelId + "/versions", ops, Map.of("manifest", m2), 403);
        expect("POST", "/api/ship-models/" + modelId + "/versions", sm1, Map.of("manifest", m2), 403);
        var ver2 = expect("POST", "/api/ship-models/" + modelId + "/versions", admin, Map.of("manifest", m2), 201);
        UUID ver2Id = UUID.fromString(ver2.path("id").asText());

        // A05: SHIP_MANAGER with ZERO ships can read ACTIVE model catalog and its versions to self-provision
        var smModels = expect("GET", "/api/ship-models?q=" + modelCode, sm1, null, 200);
        assertThat(smModels.path("total").asLong()).isGreaterThanOrEqualTo(1L);
        var smVersions = expect("GET", "/api/ship-models/" + modelId + "/versions", sm1, null, 200);
        assertThat(smVersions.path("total").asLong()).isEqualTo(2L);
        expect("GET", "/api/ship-models/" + modelId + "/versions/" + ver1Id, sm1, null, 200);

        // A06 & A07 & A08: OPS and ADMIN cannot provision ships; SM1 cannot assign SM2 on create; SM1 self-provisions!
        String shipCode = "SH-" + suffix().toUpperCase();
        expect("POST", "/api/ships", ops, Map.of(
                "code", shipCode, "name", "Ops Ship", "modelVersionId", ver1Id,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80, "managerUserId", sm1.id(), "reason", "Legacy"), 403);
        expect("POST", "/api/ships", admin, Map.of(
                "code", shipCode, "name", "Admin Ship", "modelVersionId", ver1Id,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 403);
        // A08: SM1 attempting to assign SM2 as manager on provision -> 403 Forbidden
        expect("POST", "/api/ships", sm1, Map.of(
                "code", shipCode, "name", "Spoofed Ship", "modelVersionId", ver1Id,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80, "managerUserId", sm2.id(), "reason", "Spoof"), 403);

        // A06 & A07: SM1 self-provisions ship without needing managerUserId -> auto-creates ACTIVE assignment for SM1
        var ship = expect("POST", "/api/ships", sm1, Map.of(
                "code", shipCode, "name", "SM1 Vessel", "modelVersionId", ver1Id,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 201);
        UUID shipId = UUID.fromString(ship.path("id").asText());
        UUID activeMgr = jdbc.queryForObject(
                "SELECT manager_user_id FROM casms_core.ship_manager_assignment WHERE ship_id = ? AND assignment_status = 'ACTIVE'",
                UUID.class, shipId);
        assertThat(activeMgr).isEqualTo(sm1.id());

        // A09: SM2 cannot read or edit SM1's ship (403)
        expect("GET", "/api/ships/" + shipId, sm1, null, 200);
        expect("GET", "/api/ships/" + shipId, sm2, null, 403);
        expect("PATCH", "/api/ships/" + shipId, sm2, Map.of(
                "name", "Hijack", "operatingCapacity", 70, "status", "ACTIVE", "revision", 0), 403);

        // A10 & A11: OPS reassigns ship from SM1 -> SM2; history preserved (CLOSED + ACTIVE)
        expect("POST", "/api/ships/" + shipId + "/manager/reassign", ops, Map.of(
                "managerUserId", sm2.id(), "reason", "OPS handoff", "revision", 0), 200);
        expect("GET", "/api/ships/" + shipId, sm1, null, 403);
        expect("GET", "/api/ships/" + shipId, sm2, null, 200);
        var hist = expect("GET", "/api/ships/" + shipId + "/manager/history", ops, null, 200);
        assertThat(hist.path("total").asLong()).isEqualTo(2L);

        // A34: Direct SQL bypass by OPS for ship_model INSERT or SM1 assigning SM2 rejected by V25 SQL guards
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO casms_core.ship_model(code, name, created_by) VALUES (?, 'SQL Bypass', ?)",
                "SQLM-" + suffix().toUpperCase(), ops.id()))
                .isInstanceOf(DataAccessException.class);
        assertThat(ver2Id).isNotNull();
    }

    @Test
    void a12ToA17CruiseOwnershipAsmAssignmentStaffAssignmentAndCandidateDirectory() throws Exception {
        var admin = seedUser(HumanRole.ADMIN, null);
        var ops = seedOps();
        var sm = seedUser(HumanRole.SHIP_MANAGER, null);
        var cm1 = seedUser(HumanRole.CRUISE_MANAGER, null);
        var cm2 = seedUser(HumanRole.CRUISE_MANAGER, null);
        var asm1 = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var asm2 = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var staff1 = seedUser(HumanRole.STAFF_MANAGER, null);

        UUID shipId = provisionShip(admin, sm);
        LocalDate today = LocalDate.now(CatalogTime.BUSINESS_ZONE);
        var tplRef = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, ops.id());
        var cruise = expect("POST", "/api/cruises", cm1, Map.ofEntries(
                Map.entry("code", "R2C-" + suffix().toUpperCase()), Map.entry("title", "RBAC-R2 Cruise"), Map.entry("shipId", shipId),
                Map.entry("templateId", tplRef.templateId().toString()), Map.entry("templateVersionId", tplRef.templateVersionId().toString()),
                Map.entry("departureAt", today.plusDays(40) + "T01:00:00Z"), Map.entry("returnAt", today.plusDays(42) + "T10:00:00Z"),
                Map.entry("saleOpenAt", today.plusDays(10) + "T00:00:00Z"), Map.entry("saleCloseAt", today.plusDays(39) + "T00:00:00Z"),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 30)), 201);
        UUID cruiseId = UUID.fromString(cruise.path("id").asText());

        // A12: CM1 automatically receives active CRUISE_MANAGER assignment
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_manager
                WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = 'CRUISE_MANAGER' AND active = true
                """, Integer.class, cruiseId, cm1.id())).isEqualTo(1);

        // A13: CM1 assigns ASM1, then reassigns to ASM2 (history preserved); OPS CANNOT assign ASM (403)
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", asm1.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 403);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm1,
                Map.of("managerUserId", asm1.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm1,
                Map.of("managerUserId", asm2.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 200);

        // A14: CM2 CANNOT assign ASM to CM1's cruise (403)
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm2,
                Map.of("managerUserId", asm1.id(), "assignmentType", "ACTIVITY_SERVICE_MANAGER"), 403);

        // A15 & A16: CM1 CANNOT assign STAFF_MANAGER (403); OPS assigns STAFF_MANAGER (200)
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm1,
                Map.of("managerUserId", staff1.id(), "assignmentType", "STAFF_MANAGER"), 403);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", ops,
                Map.of("managerUserId", staff1.id(), "assignmentType", "STAFF_MANAGER"), 200);

        // A17: Candidate directory strictly scoped by caller role & zero credential leakage
        var cmCands = expect("GET", "/api/assignments/candidates?role=ACTIVITY_SERVICE_MANAGER&q=" + asm1.username(), cm1, null, 200);
        assertThat(cmCands.path("total").asLong()).isEqualTo(1L);
        assertThat(cmCands.toString()).doesNotContain("passwordHash", "password_hash", "token", "authVersion");
        // CM cannot query STAFF_MANAGER or ADMIN or /api/admin/users
        expect("GET", "/api/assignments/candidates?role=STAFF_MANAGER", cm1, null, 403);
        expect("GET", "/api/assignments/candidates?role=ADMIN", cm1, null, 403);
        expect("GET", "/api/admin/users", cm1, null, 403);

        // OPS can query CRUISE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, but NOT ADMIN or FINANCE_OFFICER
        expect("GET", "/api/assignments/candidates?role=CRUISE_MANAGER", ops, null, 200);
        expect("GET", "/api/assignments/candidates?role=SHIP_MANAGER", ops, null, 200);
        expect("GET", "/api/assignments/candidates?role=STAFF_MANAGER", ops, null, 200);
        expect("GET", "/api/assignments/candidates?role=ADMIN", ops, null, 403);
        expect("GET", "/api/assignments/candidates?role=FINANCE_OFFICER", ops, null, 403);

        // A28: ADMIN cannot bypass business approval or assign cruise managers
        expect("POST", "/api/cruises/" + cruiseId + "/approve", admin, Map.of("revision", 0, "reason", "bypass"), 403);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", admin,
                Map.of("managerUserId", staff1.id(), "assignmentType", "STAFF_MANAGER"), 403);
    }

    @Test
    void a18ToA26AndA34FinanceContractAndRateAuthorityAndAsmCrewPackageAuthority() throws Exception {
        var asm = seedUser(HumanRole.ACTIVITY_SERVICE_MANAGER, null);
        var finance = seedUser(HumanRole.FINANCE_OFFICER, null);
        var ops = seedOps();

        // A18, A19, A20: ASM creates & submits contract; OPS rejected (403); FINANCE approves & terminates (200)
        UUID svcId = createActiveSupplier(asm, "SERVICE_ACTIVITY", List.of("ONBOARD_SERVICE"));
        var supUser = seedUser(HumanRole.SUPPLIER, svcId);
        LocalDate today = LocalDate.now(CatalogTime.BUSINESS_ZONE);
        var c = expect("POST", "/api/suppliers/" + svcId + "/contracts", asm, Map.of(
                "code", "R2K-" + suffix().toUpperCase(),
                "validFrom", today.minusDays(5).toString(), "validTo", today.plusDays(180).toString(),
                "signedOn", today.minusDays(6).toString(),
                "documentRef", "DOC-R2", "terms", "Finance verified terms"), 201);
        UUID contractId = UUID.fromString(c.path("id").asText());
        var sub = expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/submit",
                asm, Map.of("revision", 0), 200);
        long subRev = sub.path("revision").asLong();

        // A20: OPS denied contract approve (403)
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/approve",
                ops, Map.of("revision", subRev), 403);
        // A19: FINANCE approves contract (200)
        var approvedC = expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/approve",
                finance, Map.of("revision", subRev), 200);
        assertThat(approvedC.path("status").asText()).isEqualTo("ACTIVE");

        // A21, A22, A23: SUPPLIER proposes rate; ASM & OPS denied (403); FINANCE approves & retires (200)
        var off = expect("POST", "/api/supplier/me/offerings", supUser, Map.of(
                "code", "R2O-" + suffix().toUpperCase(), "name", "Sunset Lounge",
                "kind", "SERVICE", "locationType", "ONBOARD",
                "capacity", 40, "durationMinutes", 60, "requiresReservation", true), 201);
        UUID offId = UUID.fromString(off.path("id").asText());
        expect("POST", "/api/supplier/me/offerings/" + offId + "/activate", supUser, Map.of("revision", 0), 200);

        var rate = expect("POST", "/api/supplier/me/contracts/" + contractId + "/rates", supUser, Map.of(
                "offeringId", offId, "priceVnd", new BigDecimal("500000"), "commissionRate", new BigDecimal("0.15"),
                "effectiveFrom", today.minusDays(2).toString(), "effectiveTo", today.plusDays(150).toString()), 201);
        UUID rateId = UUID.fromString(rate.path("id").asText());

        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/rates/" + rateId + "/approve",
                asm, Map.of("revision", 0), 403);
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/rates/" + rateId + "/approve",
                ops, Map.of("revision", 0), 403);
        var approvedRate = expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/rates/" + rateId + "/approve",
                finance, Map.of("revision", 0), 200);
        assertThat(approvedRate.path("status").asText()).isEqualTo("APPROVED");

        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/rates/" + rateId + "/retire",
                asm, Map.of("revision", approvedRate.path("revision").asLong()), 403);
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/rates/" + rateId + "/retire",
                finance, Map.of("revision", approvedRate.path("revision").asLong()), 200);

        // OPS denied contract terminate (403); FINANCE terminates contract (200)
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/terminate",
                ops, Map.of("revision", approvedC.path("revision").asLong()), 403);
        expect("POST", "/api/suppliers/" + svcId + "/contracts/" + contractId + "/terminate",
                finance, Map.of("revision", approvedC.path("revision").asLong()), 200);

        // A24, A25, A26: Crew package authority -> ASM approves/retires (200), OPS rejected (403); TeamType strictly 2
        assertThat(CatalogInput.TeamType.values()).containsExactlyInAnyOrder(
                CatalogInput.TeamType.SHIP_CREW, CatalogInput.TeamType.HOUSEKEEPING_CREW);
        UUID crewId = createActiveSupplier(asm, "CREW", List.of("SHIP_CREW", "HOUSEKEEPING_CREW"));
        var crewC = expect("POST", "/api/suppliers/" + crewId + "/contracts", asm, Map.of(
                "code", "R2CK-" + suffix().toUpperCase(),
                "validFrom", today.minusDays(5).toString(), "validTo", today.plusDays(180).toString(),
                "signedOn", today.minusDays(6).toString(),
                "documentRef", "DOC-CREW", "terms", "Crew terms"), 201);
        UUID crewCId = UUID.fromString(crewC.path("id").asText());
        var crewSub = expect("POST", "/api/suppliers/" + crewId + "/contracts/" + crewCId + "/submit",
                asm, Map.of("revision", 0), 200);
        expect("POST", "/api/suppliers/" + crewId + "/contracts/" + crewCId + "/approve",
                finance, Map.of("revision", crewSub.path("revision").asLong()), 200);

        var team = expect("POST", "/api/suppliers/" + crewId + "/teams", asm, Map.of(
                "contractId", crewCId, "code", "R2T-" + suffix().toUpperCase(), "name", "Crew Alpha",
                "teamType", "SHIP_CREW", "headcount", 15, "pricePerDayVnd", 4500000), 201);
        UUID teamId = UUID.fromString(team.path("id").asText());

        // A25: OPS denied crew package approve (403); A24: ASM approves & retires (200)
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + teamId + "/approve",
                ops, Map.of("revision", 0), 403);
        var approvedTeam = expect("POST", "/api/suppliers/" + crewId + "/teams/" + teamId + "/approve",
                asm, Map.of("revision", 0), 200);
        assertThat(approvedTeam.path("status").asText()).isEqualTo("APPROVED");
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + teamId + "/retire",
                ops, Map.of("revision", approvedTeam.path("revision").asLong()), 403);
        expect("POST", "/api/suppliers/" + crewId + "/teams/" + teamId + "/retire",
                asm, Map.of("revision", approvedTeam.path("revision").asLong()), 200);

        // A34: Direct SQL mutation with wrong role rejected by V25 guard_team
        var team2 = expect("POST", "/api/suppliers/" + crewId + "/teams", asm, Map.of(
                "contractId", crewCId, "code", "R2T2-" + suffix().toUpperCase(), "name", "Crew Beta",
                "teamType", "HOUSEKEEPING_CREW", "headcount", 10, "pricePerDayVnd", 2500000), 201);
        UUID team2Id = UUID.fromString(team2.path("id").asText());
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE casms_core.supplier_team SET status = 'APPROVED', approved_by = ?, approved_at = now(), updated_by = ?
                WHERE id = ?
                """, ops.id(), ops.id(), team2Id))
                .isInstanceOf(DataAccessException.class);
    }

    private record Actor(UUID id, String username, String token) {}

    private UUID provisionShip(Actor admin, Actor sm) throws Exception {
        Map<String, Object> manifest = Map.of(
                "schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck 1", "ordinal", 1)),
                "areas", List.of(Map.of("code", "HALL", "deckCode", "D1", "name", "Hall",
                        "areaType", "ACTIVITY_SPACE", "capacity", 50,
                        "geometry", Map.of("worldMatrix", IDENTITY))));
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", "MR2-" + suffix().toUpperCase(), "name", "Model " + suffix(), "manifest", manifest), 201);
        UUID verId = UUID.fromString(model.path("version").path("id").asText());
        String shipCode = "SR2-" + suffix().toUpperCase();
        var ship = expect("POST", "/api/ships", sm, Map.of(
                "code", shipCode, "name", "Ship " + suffix(), "modelVersionId", verId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 80), 201);
        return UUID.fromString(ship.path("id").asText());
    }

    private UUID createActiveSupplier(Actor asm, String kind, List<String> capabilities) throws Exception {
        var sup = expect("POST", "/api/suppliers", asm, Map.of(
                "code", "SR2-" + suffix().toUpperCase(), "name", "Sup " + suffix(), "kind", kind), 201);
        UUID id = UUID.fromString(sup.path("id").asText());
        var capRes = expect("PUT", "/api/suppliers/" + id + "/capabilities", asm,
                Map.of("capabilities", capabilities, "revision", 0), 200);
        expect("POST", "/api/suppliers/" + id + "/activate", asm,
                Map.of("revision", capRes.path("revision").asLong()), 200);
        return id;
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

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
