package com.casms.catalog;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.service.RolePermissionInitializer;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_PORT", matches = "[0-9]{1,5}")
@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_DATABASE", matches = "casms_qa_upgrade|casms_qa_fresh")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:${CASMS_QA_PG_PORT}/${CASMS_QA_PG_DATABASE}",
        "spring.datasource.username=${CASMS_QA_PG_USER:postgres}",
        "spring.datasource.password=${CASMS_QA_PG_PASSWORD:}",
        "spring.datasource.hikari.read-only=true",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.sql.init.mode=never",
        "spring.mvc.log-request-details=false",
        "logging.level.org.springframework.test.web.servlet.result=WARN"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional(readOnly = true)
class CatalogDisplayCopyApiPostgresIntegrationTest {
    private static final String ACTIVITY = "OP-ACT-013";
    private static final String SERVICE = "MD-SVC-001";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RolePermissionRepository rolePermissions;
    @MockBean private RolePermissionInitializer rolePermissionInitializer;

    @Test
    @EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_DATABASE", matches = "casms_qa_upgrade")
    void readsCruiseProgramAfterModelBUpgrade() throws Exception {
        var cruiseId = UUID.fromString("6e48faf9-68fc-429d-bae4-3dddc553c34d");
        var auth = assignedAsmAuthentication();
        for (var path : new String[]{"program-options", "activities", "excursions",
                "serving-windows", "operational-windows"}) {
            mvc.perform(get("/api/cruise-plans/{cruiseId}/" + path, cruiseId)
                            .contextPath("/api").with(authentication(auth)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_DATABASE", matches = "casms_qa_upgrade")
    void coverageUsesAppliedPackagesWithoutPlanSelection() throws Exception {
        var cruiseId = UUID.fromString("6e48faf9-68fc-429d-bae4-3dddc553c34d");
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"CruisePackageIntent\" WHERE cruise_id=?", Integer.class, cruiseId));
        var response = mvc.perform(get("/api/cruise-plans/{cruiseId}/package-coverage", cruiseId)
                        .contextPath("/api").with(authentication(assignedAsmAuthentication())))
                .andExpect(status().isOk()).andReturn().getResponse();
        var data = json.readTree(response.getContentAsByteArray()).path("data");
        assertTrue(data.path("summary").path("requiredCount").asInt() > 0);
        assertEquals(data.path("requiredItems").size(), data.path("summary").path("requiredCount").asInt());
    }

    @Test
    void serviceLabelsReturnSpecificDescriptionsInBothLocales() throws Exception {
        int offset = jdbc.queryForObject("""
                SELECT count(*)::integer FROM "Service" WHERE service_code < ?
                """, Integer.class, SERVICE);
        assertServiceLabel("vi", offset, "Buffet sáng", "Bữa sáng tự chọn");
        assertServiceLabel("en", offset, "Breakfast buffet", "A self-service breakfast");
    }

    @Test
    void activityLabelsAndCatalogReadModelsDisplayCleanDescriptions() throws Exception {
        int offset = jdbc.queryForObject("""
                SELECT count(*)::integer FROM "OnboardActivity" WHERE catalog_entry AND activity_code < ?
                """, Integer.class, ACTIVITY);
        JsonNode vi = label("ACTIVITY", "vi", offset);
        JsonNode en = label("ACTIVITY", "en", offset);
        assertEquals(ACTIVITY, vi.path("code").asText());
        assertEquals(ACTIVITY, en.path("code").asText());
        assertEquals("Vẽ tranh cát", vi.path("displayName").asText());
        assertEquals("Sand art", en.path("displayName").asText());
        assertEquals("en", en.path("resolvedLocale").asText());
        assertClean(vi.path("description").asText());
        assertClean(en.path("description").asText());
        assertTrue(vi.path("description").asText().contains("cát màu"));
        assertTrue(en.path("description").asText().contains("sand"));

        JsonNode activity = byCode(read(get("/api/activities/catalog")), ACTIVITY);
        JsonNode detail = read(get("/api/activities/{id}", activity.path("id").asText()));
        assertTrue(activity.path("catalogEntry").asBoolean());
        assertEquals(ACTIVITY, detail.path("code").asText());
        assertEquals("PLANNED", detail.path("status").asText());
        assertClean(detail.path("description").asText());
    }

    @Test
    void serviceListAndDetailKeepTheSeededPriceAndIndication() throws Exception {
        JsonNode service = byCode(read(get("/api/servicepackage/services")), SERVICE);
        JsonNode detail = read(get("/api/servicepackage/services/{id}", service.path("id").asText()));
        assertEquals(SERVICE, detail.path("code").asText());
        assertEquals("VND", detail.path("currency").asText());
        assertEquals(180000, detail.path("price").asInt());
        String description = detail.path("description").asText();
        assertClean(description);
        assertTrue(description.contains("Bữa sáng tự chọn"));
    }

    private void assertServiceLabel(String locale, int offset, String name, String expectedCopy) throws Exception {
        JsonNode row = label("SERVICE", locale, offset);
        assertEquals(SERVICE, row.path("code").asText());
        assertEquals(locale, row.path("resolvedLocale").asText());
        String description = row.path("description").asText();
        assertClean(description);
        assertEquals(name, row.path("displayName").asText());
        assertTrue(description.contains(expectedCopy));
    }

    private JsonNode label(String kind, String locale, int offset) throws Exception {
        JsonNode rows = read(get("/api/catalog/labels/{kind}", kind)
                .param("locale", locale).param("page", Integer.toString(offset)).param("size", "1"));
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        var user = new User();
        user.setUserId(UUID.randomUUID());
        user.setUsername("catalog-copy-qa");
        user.setStatus(UserStatus.ACTIVE);
        user.addRole(Role.ACTIVITY_SERVICE_MANAGER);
        var principal = new CasmsPrincipal(user, null);
        var auth = new UsernamePasswordAuthenticationToken(principal, null, AuthorityUtils.createAuthorityList(
                "ROLE_ACTIVITY_SERVICE_MANAGER", "ACTIVITY_READ", "SERVICE_READ", "CRUISE_READ"));
        var response = mvc.perform(request.contextPath("/api").with(authentication(auth)))
                .andExpect(status().isOk()).andReturn().getResponse();
        var body = json.readTree(response.getContentAsByteArray());
        assertTrue(body.path("success").asBoolean());
        return body.path("data");
    }

    private UsernamePasswordAuthenticationToken assignedAsmAuthentication() {
        var user = new User();
        user.setUserId(jdbc.queryForObject("SELECT user_id FROM \"User\" WHERE username=?",
                UUID.class, "activity_manager"));
        user.setUsername("activity_manager");
        user.setStatus(UserStatus.ACTIVE);
        user.addRole(Role.ACTIVITY_SERVICE_MANAGER);
        var principal = new CasmsPrincipal(user, rolePermissions);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }

    private JsonNode byCode(JsonNode rows, String code) {
        for (JsonNode row : rows) {
            if (code.equals(row.path("code").asText())) {
                return row;
            }
        }
        throw new AssertionError("Missing seeded code " + code);
    }

    private void assertClean(String description) {
        String normalized = description.toLowerCase(Locale.ROOT);
        assertFalse(normalized.contains("mô phỏng"));
        assertFalse(normalized.contains("simulation"));
        assertFalse(normalized.contains("simulated"));
        assertFalse(normalized.contains("đồ án"));
    }
}
