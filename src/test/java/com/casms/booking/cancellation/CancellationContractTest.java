package com.casms.booking.cancellation;

import com.casms.booking.cancellation.controller.CancellationController;
import com.casms.booking.cancellation.service.CancellationWorkflowService;
import com.casms.common.exception.GlobalExceptionHandler;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CancellationContractTest {
    @Test
    void rejectsClientMoneyAndRequiresIdempotencyKey() throws Exception {
        var workflow = mock(CancellationWorkflowService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new CancellationController(workflow))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        String path = "/booking/" + UUID.randomUUID() + "/cancellations";
        mvc.perform(post(path).header("Idempotency-Key", "fixture").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"scenario":"CUSTOMER","reason":"Fixture","refundAmount":100}
                        """)).andExpect(status().isBadRequest());
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"scenario":"CUSTOMER","reason":"Fixture"}
                        """)).andExpect(status().isBadRequest());
        verifyNoInteractions(workflow);
    }
}
