package com.casms.cruisepackage.controller;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.GlobalExceptionHandler;
import com.casms.cruisepackage.dto.CruisePackageContracts.*;
import com.casms.cruisepackage.service.CruisePackageService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CruisePackageProgramMvcTest {
    private final CruisePackageService service = mock(CruisePackageService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DepartureCruisePackageController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    private final UUID cruiseId = UUID.randomUUID();
    private final String route = "/cruise/" + cruiseId + "/cruise-package-offers";

    @Test
    void serializesProgramGroupsAndNamesForTheModal() throws Exception {
        UUID serviceId = UUID.randomUUID();
        var target = new ProgramTarget(UUID.randomUUID(), 2L, UUID.randomUUID(), "Premium");
        when(service.programCheck(cruiseId)).thenReturn(new ProgramCheck(5L, true, List.of(
                new ProgramItem(ResourceType.SERVICE, serviceId, "Wi-Fi", false, List.of(target)))));

        mvc.perform(get(route + "/program-check"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cruiseRevision").value(5))
                .andExpect(jsonPath("$.data.items[0].resourceType").value("SERVICE"))
                .andExpect(jsonPath("$.data.items[0].requiresSchedule").value(false))
                .andExpect(jsonPath("$.data.items[0].targets[0].offerName").value("Premium"));
    }

    @Test
    void rejectsInvalidNestedScheduleWithIndexedField() throws Exception {
        String content = """
                {"expectedCruiseRevision":5,"items":[{"resourceType":"ACTIVITY","resourceId":"%s",
                 "targets":[{"offerId":"%s","offerRevision":2,"benefitId":"%s"}],
                 "activitySchedule":{"location":"Sảnh"}}]}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        mvc.perform(post(route + "/program-update").contentType(MediaType.APPLICATION_JSON).content(content))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details['items[0].activitySchedule.startTime']").exists());
        verify(service, never()).programUpdate(any(), any());
    }

    @Test
    void preservesBusinessErrorDetailsForTheComponentAndField() throws Exception {
        UUID serviceId = UUID.randomUUID();
        when(service.programUpdate(eq(cruiseId), any())).thenThrow(new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY, "FARE_PROGRAM_ACTION_INVALID", "Chọn boong phục vụ.",
                Map.of("resourceType", ResourceType.SERVICE, "resourceId", serviceId, "field", "serviceDeckId")));
        String content = """
                {"expectedCruiseRevision":5,"items":[{"resourceType":"SERVICE","resourceId":"%s",
                 "targets":[{"offerId":"%s","offerRevision":2,"benefitId":"%s"}]}]}
                """.formatted(serviceId, UUID.randomUUID(), UUID.randomUUID());

        mvc.perform(post(route + "/program-update").contentType(MediaType.APPLICATION_JSON).content(content))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("FARE_PROGRAM_ACTION_INVALID"))
                .andExpect(jsonPath("$.details.resourceId").value(serviceId.toString()))
                .andExpect(jsonPath("$.details.field").value("serviceDeckId"));
    }
}
