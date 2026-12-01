package com.casms.activity.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.activity.repository.ShoreExcursionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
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
}
