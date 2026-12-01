package com.casms.ship.controller;

import com.casms.common.exception.GlobalExceptionHandler;
import com.casms.config.JacksonConfig;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.casms.ship.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real MVC, application Jackson, method-security proxies and ship-scope interceptor; no DB/context boot. */
class ShipAreaReadControllerTest {
    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean ObjectMapper mapper() { return new JacksonConfig().objectMapper(); }
        @Bean ShipModelRepository models() { return mock(ShipModelRepository.class); }
        @Bean ShipModelObjectRepository objects() { return mock(ShipModelObjectRepository.class); }
        @Bean JdbcTemplate jdbc() { return mock(JdbcTemplate.class); }
        @Bean ShipService ships() { return mock(ShipService.class); }
        @Bean ShipArchiveService archives() { return mock(ShipArchiveService.class); }
        @Bean ShipAreaService areas(ShipModelRepository models, ShipModelObjectRepository objects, ObjectMapper mapper) {
            return new ShipAreaService(models, objects, mapper);
        }
        @Bean ShipController shipController(ShipService ships, ShipAreaService areas, ShipArchiveService archives) {
            return new ShipController(ships, areas, archives);
        }
        @Bean ShipAreaUsageController usageController(JdbcTemplate jdbc, ShipModelRepository models) {
            return new ShipAreaUsageController(jdbc, models);
        }
    }

    AnnotationConfigApplicationContext context;
    MockMvc mvc;
    ObjectMapper mapper;
    ShipModelRepository models;
    ShipModelObjectRepository objects;
    JdbcTemplate jdbc;
    UUID ship = UUID.randomUUID(), model = UUID.randomUUID(), draft = UUID.randomUUID();
    UUID area = UUID.randomUUID(), draftArea = UUID.randomUUID(), deckId = UUID.randomUUID();

    @BeforeEach void setup() {
        context = new AnnotationConfigApplicationContext(Config.class);
        mapper = context.getBean(ObjectMapper.class);
        models = context.getBean(ShipModelRepository.class);
        objects = context.getBean(ShipModelObjectRepository.class);
        jdbc = context.getBean(JdbcTemplate.class);
        var scope = new CruisePlanOperationsAccess(jdbc, mock(DepartureSaleTermsService.class));
        mvc = MockMvcBuilders.standaloneSetup(context.getBean(ShipController.class), context.getBean(ShipAreaUsageController.class))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addInterceptors(scope).build();
        when(models.existsByShipModelIdAndShip_ShipId(model, ship)).thenReturn(true);
        when(models.existsByShipModelIdAndShip_ShipId(draft, ship)).thenReturn(true);
        var ready = new ShipModel(); ready.setShipModelId(model); ready.setStatus(ShipModelStatus.READY);
        when(models.findByShipShipIdOrderByCreatedAtDesc(ship)).thenReturn(List.of(ready));
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(model, ShipModelObjectType.FACILITY))
                .thenReturn(List.of(object(area)));
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(draft, ShipModelObjectType.FACILITY))
                .thenReturn(List.of(object(draftArea)));
        doAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains("AND m.ship_model_id=?")) {
                UUID selected = invocation.getArgument(2);
                return selected.equals(model) ? List.of(usage(area, "READY"))
                        : selected.equals(draft) ? List.of(usage(draftArea, "DRAFT")) : List.of();
            }
            return List.of(usage(area, "READY"), usage(draftArea, "DRAFT"));
        }).when(jdbc).queryForList(anyString(), any(Object[].class));
        authenticate(Role.ADMIN, "SHIP_CONFIGURATION_READ");
        // Exclude Spring's InitializingBean callback, not request/query interactions.
        clearInvocations(jdbc);
    }

    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); context.close(); }

    ShipModelObject object(UUID id) {
        var vessel = new Ship(); vessel.setShipId(ship);
        var deck = new Deck(); deck.setShip(vessel); deck.setDeckId(deckId);
        deck.setDeckNumber(3); deck.setDeckName("Main");
        var object = new ShipModelObject(); object.setShipModelObjectId(id);
        object.setDisplayName("Same name"); object.setDeck(deck); object.setMetadataJson("{\"kind\":\"lounge\"}");
        return object;
    }

    Map<String,Object> usage(UUID id, String status) {
        Map<String,Object> value = new LinkedHashMap<>();
        value.put("id", id); value.put("display_name", "Same name"); value.put("area_usage", "OTHER");
        value.put("deck_id", deckId); value.put("cabin_id", null); value.put("model_status", status);
        value.put("has_services", false); return value;
    }

    void authenticate(Role role, String... permissions) {
        var user = new User(); user.setUserId(UUID.randomUUID()); user.setUsername("reader");
        user.setStatus(UserStatus.ACTIVE); user.setRoles(Set.of(role));
        var actor = new CasmsPrincipal(user, mock(RolePermissionRepository.class));
        var authorities = new ArrayList<SimpleGrantedAuthority>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + role.name()));
        for (String permission : permissions) authorities.add(new SimpleGrantedAuthority(permission));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, authorities));
    }

    String path(boolean usages) { return "/ships/" + ship + "/areas" + (usages ? "/usages" : ""); }

    JsonNode read(String path) throws Exception {
        return mapper.readTree(mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test void explicitAndLegacyAreasPreserveJsonAndShipDetailValidation() throws Exception {
        JsonNode old = read(path(false)).get("data"), exact = read(path(false) + "?shipModelId=" + model).get("data");
        assertEquals(old, exact);
        assertEquals(Set.of("shipId", "id", "name", "kind", "deckId", "deckName", "deckNumber"), keys(exact.get(0)));
        assertTrue(exact.get(0).get("deckNumber").isIntegralNumber());
        assertEquals(draftArea.toString(), read(path(false) + "?shipModelId=" + draft).at("/data/0/id").asText());
        verify(context.getBean(ShipService.class), times(3)).detail(ship);
    }

    @Test void explicitUsagesUseBoundModelWhileLegacyCrmStillReadsBothVersions() throws Exception {
        authenticate(Role.CRUISE_MANAGER, "CRUISE_UPDATE_DRAFT");
        JsonNode legacy = read(path(true)).get("data"), exact = read(path(true) + "?shipModelId=" + model).get("data");
        assertEquals(2, legacy.size()); assertEquals(1, exact.size()); assertEquals(legacy.get(0), exact.get(0));
        assertEquals(draftArea.toString(), read(path(true) + "?shipModelId=" + draft).at("/data/0/id").asText());
        assertEquals(Set.of("id", "display_name", "area_usage", "deck_id", "cabin_id", "model_status", "has_services"), keys(exact.get(0)));
        assertTrue(exact.get(0).get("cabin_id").isNull());
        assertTrue(exact.get(0).get("has_services").isBoolean());
        verify(jdbc).queryForList(contains("AND m.ship_model_id=?"), eq(ship), eq(model));
        verify(jdbc).queryForList(contains("AND m.ship_model_id=?"), eq(ship), eq(draft));
    }

    @Test void applicationJacksonKeepsNullableAreaFieldsInBothReadModes() throws Exception {
        var unnamed = object(area); unnamed.setDisplayName(null); unnamed.setMetadataJson(null);
        when(objects.findByShipModelShipModelIdAndObjectTypeAndDeckIsNotNull(model, ShipModelObjectType.FACILITY))
                .thenReturn(List.of(unnamed));
        JsonNode legacy = read(path(false)).get("data"), exact = read(path(false) + "?shipModelId=" + model).get("data");
        assertEquals(legacy, exact);
        assertTrue(exact.get(0).get("name").isNull());
        assertTrue(exact.get(0).get("kind").isNull());
    }

    @Test void validEmptyModelReturnsEmptyArraysWithoutFallback() throws Exception {
        UUID empty = UUID.randomUUID();
        when(models.existsByShipModelIdAndShip_ShipId(empty, ship)).thenReturn(true);
        for (boolean usages : List.of(false, true)) assertEquals(0, read(path(usages) + "?shipModelId=" + empty).get("data").size());
        verify(models, never()).findByShipShipIdOrderByCreatedAtDesc(any());
    }

    @Test void nonexistentAndForeignModelsHaveSame404WithoutReadingAreaData() throws Exception {
        for (UUID invalid : List.of(UUID.randomUUID(), UUID.randomUUID())) {
            for (boolean usages : List.of(false, true)) {
                mvc.perform(get(path(usages)).param("shipModelId", invalid.toString()))
                        .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                        .andExpect(jsonPath("$.error").value("Ship model not found with id: " + invalid));
            }
        }
        verifyNoInteractions(objects, jdbc);
    }

    @Test void malformedUuidAndMissingAuthoritiesPreserveErrorContracts() throws Exception {
        for (boolean usages : List.of(false, true)) mvc.perform(get(path(usages)).param("shipModelId", "invalid"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        authenticate(Role.CRUISE_MANAGER);
        for (boolean usages : List.of(false, true)) mvc.perform(get(path(usages)).param("shipModelId", model.toString()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(objects, jdbc);
    }

    @Test void shipManagerReadScopeStillRequiresAssignedShip() throws Exception {
        authenticate(Role.SHIP_MANAGER, "SHIP_CONFIGURATION_READ");
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(false);
        for (boolean usages : List.of(false, true)) mvc.perform(get(path(usages)).param("shipModelId", model.toString()))
                .andExpect(status().isForbidden());
        verify(models, never()).existsByShipModelIdAndShip_ShipId(any(), any());
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);
        for (boolean usages : List.of(false, true)) read(path(usages) + "?shipModelId=" + model);
    }

    private Set<String> keys(JsonNode node) {
        Set<String> keys = new HashSet<>(); node.fieldNames().forEachRemaining(keys::add); return keys;
    }
}
