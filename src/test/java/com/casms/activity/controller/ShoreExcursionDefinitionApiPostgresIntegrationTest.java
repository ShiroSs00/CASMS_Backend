package com.casms.activity.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.security.jwt.JwtService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@ActiveProfiles("dev")
@SpringBootTest(
        properties = {
            "spring.flyway.enabled=false",
            "spring.jpa.hibernate.ddl-auto=validate",
            "logging.level.root=WARN"
        })
@AutoConfigureMockMvc
class ShoreExcursionDefinitionApiPostgresIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ShoreExcursionRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private JwtService jwt;

    private UUID draftActor;
    private String draftActorUsername;

    @BeforeTransaction
    void createCommittedDraftActor() {
        draftActor = UUID.randomUUID();
        draftActorUsername = "shore-test-" + draftActor;
        jdbc.update("""
                INSERT INTO "User" (user_id, username, password_hash, status, created_at, updated_at)
                VALUES (?, ?, 'unused-test-hash', 'ACTIVE', now(), now())
                """, draftActor, draftActorUsername);
        jdbc.update("""
                INSERT INTO "UserRole" (user_id, role) VALUES (?, 'CRUISE_MANAGER')
                """, draftActor);
    }

    @AfterTransaction
    void removeDraftActor() {
        jdbc.update("DELETE FROM audit_log WHERE actor_user_id=?", draftActor);
        jdbc.update("DELETE FROM \"UserRole\" WHERE user_id=?", draftActor);
        jdbc.update("DELETE FROM \"User\" WHERE user_id=?", draftActor);
    }

    @Test
    @WithMockUser(authorities = "EXCURSION_READ")
    void definitionsApiLoadsUnfilteredPageAndAccurateCount() throws Exception {
        assertEquals(35, repository.findSelectableDefinitions(null).size());
        long expectedCount = repository.findDefinitions(null, null, null, null, null,
                PageRequest.of(0, 1)).getTotalElements();

        mockMvc.perform(get("/shore-excursions/definitions").param("page", "0").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(expectedCount))
                .andExpect(jsonPath("$.data.content[0].definitionId").isNotEmpty())
                .andExpect(jsonPath("$.data.content[0].id").isNotEmpty())
                .andExpect(jsonPath("$.data.content[0].excursionCode").isNotEmpty())
                .andExpect(jsonPath("$.data.content[0].excursionName").isNotEmpty())
                .andExpect(jsonPath("$.data.content[0].name").isNotEmpty());

        mockMvc.perform(get("/shore-excursions"))
                .andExpect(status().isOk());

        var definition = repository.findDefinitions(null, null, null, null, null,
                PageRequest.of(0, 1)).getContent().get(0);
        mockMvc.perform(get("/shore-excursions/definitions/{id}", definition.getShoreExcursionId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.definitionId").isNotEmpty())
                .andExpect(jsonPath("$.data.excursionCode").isNotEmpty())
                .andExpect(jsonPath("$.data.excursionName").isNotEmpty())
                .andExpect(jsonPath("$.data.supplierId").isNotEmpty())
                .andExpect(jsonPath("$.data.supplierName").isNotEmpty())
                .andExpect(jsonPath("$.data.defaultPrice").isNotEmpty())
                .andExpect(jsonPath("$.data.currencyCode").value("VND"))
                .andExpect(jsonPath("$.data.status").isNotEmpty());
    }

    @Test
    @WithMockUser(authorities = "EXCURSION_READ")
    void definitionsApiAcceptsIndividualAndCombinedFilters() throws Exception {
        String missingId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";

        mockMvc.perform(get("/shore-excursions/definitions").param("destinationId", missingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mockMvc.perform(get("/shore-excursions/definitions").param("supplierId", missingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mockMvc.perform(get("/shore-excursions/definitions").param("portId", missingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mockMvc.perform(get("/shore-excursions/definitions").param("status", "DRAFT"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/shore-excursions/definitions").param("keyword", "not-a-real-excursion"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mockMvc.perform(get("/shore-excursions/definitions")
                        .param("destinationId", missingId)
                        .param("supplierId", missingId)
                        .param("portId", missingId)
                        .param("status", "DRAFT")
                        .param("keyword", "not-a-real-excursion"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    @WithMockUser(authorities = "TRIP_READ")
    void everySeededTourIsSelectableThroughThePortsThatServeItsDestination() throws Exception {
        List<Map<String, Object>> links = jdbc.queryForList("""
                SELECT e.shore_excursion_id AS excursion_id, a.port_id, a.destination_id
                FROM "ShoreExcursion" e
                JOIN "PortDestinationAccess" a ON a.destination_id=e.destination_id
                JOIN "Port" p ON p.port_id=a.port_id AND p.status='ACTIVE'
                WHERE e.cruise_stop_id IS NULL AND e.excursion_code LIKE 'MD-EX-%'
                """);
        Set<String> catalogIds = links.stream()
                .map(link -> link.get("excursion_id").toString()).collect(Collectors.toSet());
        // The known catalog size also detects definitions with no active port mapping.
        assertEquals(35, catalogIds.size());
        for (var port : links.stream().collect(Collectors.groupingBy(link -> link.get("port_id").toString()))
                .entrySet()) {
            for (var destination : port.getValue().stream()
                    .collect(Collectors.groupingBy(link -> link.get("destination_id").toString())).entrySet()) {
                Set<String> expected = destination.getValue().stream()
                        .map(link -> link.get("excursion_id").toString()).collect(Collectors.toSet());
                var response = mockMvc.perform(get("/trip-planning/catalogs/sources/excursions")
                                .param("portId", port.getKey()).param("destinationId", destination.getKey()))
                        .andExpect(status().isOk()).andReturn().getResponse();
                Set<String> actual = new HashSet<>();
                for (var row : json.readTree(response.getContentAsByteArray()).path("data")) {
                    String id = row.path("excursionId").asText();
                    actual.add(id);
                    assertEquals(id, row.path("sourceExcursionId").asText());
                    assertEquals(port.getKey(), row.path("portId").asText());
                    assertEquals(destination.getKey(), row.path("destinationId").asText());
                    assertEquals("VND", row.path("currencyCode").asText());
                    assertTrue(row.path("price").isNumber());
                    for (String field : List.of("excursionCode", "excursionName", "description", "meetingPoint",
                            "portCode", "portName", "destinationName", "supplierName")) {
                        assertFalse(row.path(field).asText("").isBlank(), field + " for " + id);
                    }
                }
                assertEquals(expected, actual, "catalog selection for port " + port.getKey()
                        + ", destination " + destination.getKey());
            }
        }
    }

    @Test
    @WithMockUser(authorities = "TRIP_READ")
    void plannedPalaceToursAreSelectableFromPhuQuocCall() throws Exception {
        var port = "b1000000-0000-0000-0000-000000000013";
        var destination = "30c4e8f2-8b98-5699-8701-c84a1372426c";
        assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "PortDestinationAccess" WHERE port_id=? AND destination_id=?)
                """, Boolean.class, UUID.fromString(port), UUID.fromString(destination)));
        var body = mockMvc.perform(get("/trip-planning/catalogs/sources/excursions")
                        .param("portId", port).param("destinationId", destination))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].portId").value(port))
                .andExpect(jsonPath("$.data[1].portId").value(port))
                .andReturn().getResponse();
        Set<String> codes = new HashSet<>();
        for (var row : json.readTree(body.getContentAsByteArray()).path("data")) {
            assertEquals(destination, row.path("destinationId").asText());
            codes.add(row.path("excursionCode").asText());
        }
        assertEquals(Set.of("MD-EX-018", "MD-EX-020"), codes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Transactional
    void transferTourDerivesEndFromCatalogAndChecksAllAboard(boolean exceedsCall) throws Exception {
        var source = jdbc.queryForMap("""
                SELECT shore_excursion_id, destination_id, excursion_name, meeting_point
                FROM "ShoreExcursion" WHERE excursion_code='MD-EX-018' AND cruise_stop_id IS NULL
                """);
        UUID trip = jdbc.queryForObject("""
                INSERT INTO "Trip" (trip_code, name, duration_days, duration_nights, trip_type, planned_scope)
                VALUES (?, 'Shore draft regression', 3, 2, 'ROUND_TRIP', 'DOMESTIC') RETURNING trip_id
                """, UUID.class, "TR-T" + UUID.randomUUID().toString().substring(0, 8));
        UUID version = jdbc.queryForObject("""
                INSERT INTO "TripScheduleVersion" (trip_id, version_number, status, revision)
                VALUES (?, 1, 'DRAFT', 1) RETURNING version_id
                """, UUID.class, trip);
        var stop = Map.of("clientKey", "phuquoc-call", "portId", "b1000000-0000-0000-0000-000000000013",
                "visits", List.of(Map.of("clientKey", "palace", "destinationId", source.get("destination_id"), "sequence", 1)),
                "stopOrder", 1, "arrivalDayNumber", 2, "plannedArrivalTime", "08:00:00",
                "departureDayNumber", 2, "plannedDepartureTime", "18:00:00",
                "allAboardDayNumber", 2, "allAboardTime", "17:00:00");
        var entry = Map.of("clientKey", "saigon-tour",
                "kind", "SHORE_EXCURSION", "stopClientKey", "phuquoc-call",
                "sourceExcursionId", source.get("shore_excursion_id"),
                "plannedStartTime", exceedsCall ? "14:00:00" : "09:00:00");
        jdbc.update("UPDATE \"Trip\" SET created_by_user_id=? WHERE trip_id=?", draftActor, trip);
        var response = mockMvc.perform(put("/trip-schedule-versions/{versionId}/content", version)
                .header("Authorization", "Bearer " + jwt.generateToken(draftActorUsername, draftActor))
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("expectedRevision", 1,
                        "days", List.of(Map.of("dayNumber", 1, "dayType", "SEA_DAY"),
                                Map.of("dayNumber", 2, "dayType", "PORT_DAY"),
                                Map.of("dayNumber", 3, "dayType", "PORT_DAY")),
                        "stops", List.of(stop), "entries", List.of(entry)))));
        if (exceedsCall) {
            response.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SHORE_EXCURSION_OUTSIDE_PORT_WINDOW"));
            return;
        }
        response.andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entries[0].startDayNumber").value(2))
                .andExpect(jsonPath("$.data.entries[0].endDayNumber").value(2))
                .andExpect(jsonPath("$.data.entries[0].plannedEndTime").value("13:00:00"))
                .andExpect(jsonPath("$.data.entries[0].title").value(source.get("excursion_name")))
                .andExpect(jsonPath("$.data.entries[0].meetingPoint").value(source.get("meeting_point")))
                .andExpect(jsonPath("$.data.entries[0].destinationId").value(source.get("destination_id").toString()));
    }
}
