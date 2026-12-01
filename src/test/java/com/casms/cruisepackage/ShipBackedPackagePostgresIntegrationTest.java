package com.casms.cruisepackage;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Set;
import java.util.UUID;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CASMS_PACKAGE_TEST_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms_package_check(?:\\?.*)?")
@SpringBootTest(properties = {
        "spring.datasource.url=${CASMS_PACKAGE_TEST_URL}",
        "spring.datasource.username=${CASMS_PACKAGE_TEST_USER}",
        "spring.datasource.password=${CASMS_PACKAGE_TEST_PASSWORD}",
        "spring.flyway.url=${CASMS_PACKAGE_TEST_URL}",
        "spring.flyway.user=${CASMS_PACKAGE_TEST_USER}",
        "spring.flyway.password=${CASMS_PACKAGE_TEST_PASSWORD}",
        "casms.booking-email.enabled=false",
        "casms.staff-assignment-email.enabled=false",
        "casms.employee-activation-email.enabled=false",
        "casms.payment.sepay.enabled=false"
})
@AutoConfigureMockMvc
class ShipBackedPackagePostgresIntegrationTest {
    private static final String ROOT = "/cruise-package-templates";
    private static final String OPTIONS = ROOT + "/ship-options";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserRepository users;
    @Autowired private RolePermissionRepository permissions;
    @Autowired private JdbcTemplate jdbc;

    private User shipManager;
    private User asmUser;
    private RequestPostProcessor asm;
    private RequestPostProcessor crm;
    private User coordinator;
    private UUID firstShip;
    private UUID secondShip;
    private UUID emptyShip;

    @BeforeEach
    void prepare() {
        shipManager = user(Role.SHIP_MANAGER);
        asmUser = user(Role.ACTIVITY_SERVICE_MANAGER);
        asm = actor(asmUser);
        coordinator = user(Role.CRUISE_MANAGER);
        crm = actor(coordinator);
        firstShip = ship();
        secondShip = ship();
        emptyShip = ship();
        cabin(firstShip, "BALCONY");
        cabin(secondShip, "INTERIOR");
    }

    @Test
    void selectsOnlyExistingShipTypesAndDoesNotLeaveAnEmptyTemplate() throws Exception {
        mvc.perform(get(OPTIONS + "/{id}/cabin-types", firstShip).with(asm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].type").value("BALCONY"))
                .andExpect(jsonPath("$.data[0].count").value(1));
        mvc.perform(get(OPTIONS + "/{id}/cabin-types", secondShip).with(asm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].type").value("INTERIOR"));
        mvc.perform(get(OPTIONS + "/{id}/cabin-types", emptyShip).with(asm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get(OPTIONS + "/{id}/cabin-types", firstShip).with(crm))
                .andExpect(status().isForbidden());

        String code = code();
        mvc.perform(post(ROOT + "/with-version").with(asm).with(csrf()).contentType(APPLICATION_JSON)
                        .content(template(code, secondShip, "BALCONY")))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.code").value("FARE_CABIN_TYPE_NOT_ON_SHIP"));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM \"FarePackageTemplate\" WHERE template_code=?", Long.class, code));
    }

    @Test
    void publishesOnlyForSourceShipAndReusesStableCabinCategory() throws Exception {
        JsonNode first = create(firstShip);
        JsonNode second = create(firstShip);
        assertEquals(first.at("/logicalCategoryReferences/0/id"), second.at("/logicalCategoryReferences/0/id"));
        assertSuggestions(firstShip, 0);
        assertSuggestions(secondShip, 0);

        publish(first.path("version"));
        assertSuggestions(firstShip, 1);
        assertSuggestions(secondShip, 0);
    }

    @Test
    void rejectsPublicationWhenTheCabinTypeDisappeared() throws Exception {
        JsonNode version = create(firstShip).path("version");
        jdbc.update("DELETE FROM \"Cabin\" WHERE ship_id=?", firstShip);
        mvc.perform(post(ROOT + "/versions/{id}/publish", version.path("id").asText()).with(asm)
                        .with(csrf()).contentType(APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + version.path("revision").asLong() + "}"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.code").value("FARE_CABIN_TYPE_NOT_ON_SHIP"));
        assertSuggestions(firstShip, 0);
    }

    @Test
    void restrictsManagedShipInCombinedRoleAndRestrictsSuggestionsToCrmOrAsm() throws Exception {
        var combined = actor(user(Role.SHIP_MANAGER, Role.ACTIVITY_SERVICE_MANAGER));
        mvc.perform(get(OPTIONS + "/{id}/cabin-types", firstShip).with(combined))
                .andExpect(status().isNotFound());
        for (Role role : Set.of(Role.HR_MANAGER, Role.OPERATIONS_MANAGER, Role.SHIP_MANAGER)) {
            mvc.perform(get(OPTIONS + "/{id}/published-templates", firstShip).with(actor(user(role))))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void offerMustUseItsShipsPublishedTemplateAndExactCabinType() throws Exception {
        JsonNode created = create(firstShip);
        publish(created.path("version"));
        UUID firstCruise = cruise(firstShip);
        UUID otherCruise = cruise(secondShip);
        var offerPath = "/cruise/{id}/cruise-package-offers";
        mvc.perform(post(offerPath, otherCruise).with(asm).with(csrf()).contentType(APPLICATION_JSON)
                        .content(offer(created,"BALCONY")))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.code").value("FARE_TEMPLATE_WRONG_SHIP"));
        mvc.perform(post(offerPath, firstCruise).with(asm).with(csrf()).contentType(APPLICATION_JSON)
                        .content(offer(created,"INTERIOR")))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.code").value("FARE_CATEGORY_UNSUPPORTED"));
        mvc.perform(post(offerPath, firstCruise).with(asm).with(csrf()).contentType(APPLICATION_JSON)
                        .content(offer(created,"BALCONY")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.offer.shipId").value(firstShip.toString()));
    }

    @Test
    void readsPublishedLegacyTemplateWithoutSuggestingItForAShip() throws Exception {
        UUID templateId = jdbc.queryForObject("""
                INSERT INTO "FarePackageTemplate"(template_id,template_code,created_at,created_by)
                VALUES (gen_random_uuid(),?,now(),?) RETURNING template_id
                """,UUID.class,code(),coordinator.getUserId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"(template_version_id,template_id,version_number,
                    name,logical_categories,status,created_at)
                VALUES (gen_random_uuid(),?,1,'Legacy','["Legacy"]'::jsonb,'PUBLISHED',now())
                """,templateId);
        mvc.perform(get(ROOT + "/{id}/versions", templateId).with(asm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].version.name").value("Legacy"));
        assertSuggestions(firstShip, 0);
    }

    private JsonNode create(UUID shipId) throws Exception {
        var response = mvc.perform(post(ROOT + "/with-version").with(asm).with(csrf()).contentType(APPLICATION_JSON)
                        .content(template(code(), shipId, "BALCONY")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version.sourceShipId").value(shipId.toString()))
                .andExpect(jsonPath("$.data.logicalCategoryReferences[0].cabinType").value("BALCONY"))
                .andReturn();
        return json.readTree(response.getResponse().getContentAsByteArray()).path("data");
    }

    private void assertSuggestions(UUID shipId, int count) throws Exception {
        mvc.perform(get(OPTIONS + "/{id}/published-templates", shipId).with(crm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(count));
    }

    private void publish(JsonNode version) throws Exception {
        mvc.perform(post(ROOT + "/versions/{id}/publish", version.path("id").asText()).with(asm)
                        .with(csrf()).contentType(APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + version.path("revision").asLong() + "}"))
                .andExpect(status().isOk());
    }

    private String offer(JsonNode data, String type) {
        return """
                {"templateVersionId":"%s","logicalCategory":"%s","logicalCategoryId":"%s",
                 "proposedCabinType":"%s","salesStart":"%s","salesEnd":"%s"}
                """.formatted(data.at("/version/id").asText(), data.at("/logicalCategoryReferences/0/name").asText(),
                        data.at("/logicalCategoryReferences/0/id").asText(), type,
                        Instant.now().plus(3, ChronoUnit.DAYS), Instant.now().plus(4, ChronoUnit.DAYS));
    }

    private UUID cruise(UUID shipId) {
        UUID portId = jdbc.queryForObject("""
                INSERT INTO "Port"(port_id,port_code,port_name,country_code,time_zone_id,status,created_at,updated_at)
                VALUES (gen_random_uuid(),?,'Cảng thử mẫu gói','VN','Asia/Ho_Chi_Minh','ACTIVE',now(),now())
                RETURNING port_id
                """,UUID.class,code());
        UUID cruiseId = jdbc.queryForObject("""
                INSERT INTO "Cruise"(cruise_id,cruise_code,cruise_name,ship_id,cruise_type,departure_datetime,
                    return_datetime,departure_port_id,return_port_id,status,preparation_coordinator_id,operating_budget_vnd,
                    booking_opens_at,booking_closes_at,created_at,updated_at)
                VALUES (gen_random_uuid(),?,'Tour thử mẫu gói',?,'MULTI_DAYS',now()+interval '8 days',
                    now()+interval '10 days',?,?,'DRAFT',?,1000000,now(),now()+interval '6 days',now(),now())
                RETURNING cruise_id
                """,UUID.class,code(),shipId,portId,portId,coordinator.getUserId());
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(cruise_id,work_group,requested_by,assignee_id,request_text,status)
                VALUES (?,'ASM',?,?,'Chuẩn bị gói cho chuyến','IN_PROGRESS')
                """, cruiseId, coordinator.getUserId(), asmUser.getUserId());
        return cruiseId;
    }

    private String template(String code, UUID shipId, String cabinType) {
        return """
                {"code":"%s","version":{"expectedTemplateRevision":0,"name":"Mẫu thử",
                    "sourceShipId":"%s","cabinTypes":["%s"],"benefits":[]}}
                """.formatted(code, shipId, cabinType);
    }

    private User user(Role... roles) {
        var user = new User();
        user.setUsername("package-" + code());
        user.setPasswordHash("{noop}test");
        user.setStatus(UserStatus.ACTIVE);
        user.setRoles(Set.of(roles));
        return users.save(user);
    }

    private RequestPostProcessor actor(User user) {
        var principal = new CasmsPrincipal(user, permissions);
        return authentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private UUID ship() {
        return jdbc.queryForObject("""
                INSERT INTO "Ship"(ship_id,ship_code,ship_name,status,total_capacity,total_decks,
                    created_by_ship_manager_id,created_at,updated_at)
                VALUES (gen_random_uuid(),?,'Tàu thử mẫu gói','READY',10,1,?,now(),now()) RETURNING ship_id
                """, UUID.class, code(), shipManager.getUserId());
    }

    private void cabin(UUID shipId, String type) {
        UUID deck = jdbc.queryForObject("""
                INSERT INTO "Deck"(deck_id,ship_id,deck_number,deck_name,created_at,updated_at)
                VALUES (gen_random_uuid(),?,1,'Boong 1',now(),now()) RETURNING deck_id
                """, UUID.class, shipId);
        jdbc.update("""
                INSERT INTO "Cabin"(cabin_id,ship_id,deck_id,cabin_number,cabin_type,capacity,status,is_accessible,created_at,updated_at)
                VALUES (gen_random_uuid(),?,?,'101',?::"Cabin_cabin_type",2,'AVAILABLE',false,now(),now())
                """, shipId, deck, type);
    }

    private String code() {
        return UUID.randomUUID().toString().substring(0, 12);
    }
}
