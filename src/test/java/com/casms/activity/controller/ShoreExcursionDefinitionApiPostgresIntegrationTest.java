package com.casms.activity.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.activity.repository.ShoreExcursionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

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
}
