package com.casms.payment.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.common.exception.GlobalExceptionHandler;
import com.casms.payment.service.RefundService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class RefundContractTest {
    @Test
    void refundMutationsRequireReplayKeyAndRejectionReason() throws Exception {
        var refunds = mock(RefundService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new RefundController(refunds))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(post("/refunds").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"originalPaymentId":"%s","refundReason":"Fixture","requestedAmount":20}
                        """.formatted(UUID.randomUUID()))).andExpect(status().isBadRequest());
        mvc.perform(post("/refunds/" + UUID.randomUUID() + "/reject")).andExpect(status().isBadRequest());
        verifyNoInteractions(refunds);
    }
}
