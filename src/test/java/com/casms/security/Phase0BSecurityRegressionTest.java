package com.casms.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.casms.common.exception.BusinessException;
import com.casms.config.CorsConfig;
import com.casms.payment.config.SepayProperties;
import com.casms.payment.dto.guest.CreditCardPaymentRequest;
import com.casms.payment.dto.request.SepayWebhookPayload;
import com.casms.payment.service.GuestPaymentExperienceService;
import com.casms.payment.service.SepayService;
import com.casms.payment.service.SepayWebhookIngestionService;
import com.casms.security.jwt.JwtService;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;

import java.time.Instant;
import java.util.UUID;

class Phase0BSecurityRegressionTest {

    @Test
    void corsConfigRejectsWildcardOriginWithCredentials() {
        CorsConfig corsConfig = new CorsConfig();
        ReflectionTestUtils.setField(
                corsConfig,
                "allowedOrigins",
                "http://localhost:5173, *, http://localhost:5174");
        CorsConfiguration cfg =
                corsConfig.corsConfigurationSource().getCorsConfiguration(new MockHttpServletRequest());
        assertThat(cfg).isNotNull();
        assertThat(cfg.getAllowCredentials()).isTrue();
        assertThat(cfg.getAllowedOriginPatterns()).isNullOrEmpty();
        assertThat(cfg.getAllowedOrigins())
                .containsExactly("http://localhost:5173", "http://localhost:5174")
                .doesNotContain("*");
    }

    @Test
    void jwtServiceRevokesTokenAndEnforcesBoundedRefreshWindow() {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(
                jwtService, "secret", "unit-test-jwt-secret-key-at-least-32-bytes-long");
        ReflectionTestUtils.setField(jwtService, "expirationMs", 3_600_000L);
        ReflectionTestUtils.setField(jwtService, "maxSessionMs", 7_200_000L);

        UUID userId = UUID.randomUUID();
        String token = jwtService.generateToken("tester", userId);
        assertThat(jwtService.findValidUserId(token)).contains(userId);
        assertThat(jwtService.findRefreshableSessionStart(token)).isPresent();

        // Logout revocation
        jwtService.revokeToken(token);
        assertThat(jwtService.isRevoked(token)).isTrue();
        assertThat(jwtService.findValidUserId(token)).isEmpty();
        assertThat(jwtService.isValid(token)).isFalse();

        // Expired max session window cannot refresh
        String expiredWindowToken =
                jwtService.generateToken("tester", userId, Instant.now().minusSeconds(10_000));
        assertThat(jwtService.findRefreshableSessionStart(expiredWindowToken)).isEmpty();
    }

    @Test
    void jwtServiceFailsClosedWhenSecretBlank() {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secret", "");
        assertThatThrownBy(() -> jwtService.generateToken("tester", UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sepayWebhookFailsClosedWhenApiKeyBlank() {
        SepayProperties props = new SepayProperties();
        props.setEnabled(true);
        props.setApiKey("   ");
        SepayService sepayService =
                new SepayService(props, null, null, null, null, null, null, null, null, null);

        SepayWebhookPayload payload = new SepayWebhookPayload();
        payload.setId(12345L);

        assertThatThrownBy(() -> sepayService.processWebhook(payload, "Apikey anything"))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                            assertThat(be.getCode()).isEqualTo("SEPAY_API_KEY_NOT_CONFIGURED");
                        });
    }

    @Test
    void sepayWebhookRejectsNullIdToPreventReplayBypass() {
        SepayWebhookIngestionService ingestion =
                new SepayWebhookIngestionService(null, null, null, null, null, null, null);
        SepayWebhookPayload payload = new SepayWebhookPayload();
        payload.setId(null);

        assertThatThrownBy(() -> ingestion.ingestEvent(payload))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                            assertThat(be.getCode()).isEqualTo("INVALID_WEBHOOK_ID");
                        });
    }

    @Test
    void guestCardSimulationIsDisabledByDefault() {
        GuestPaymentExperienceService service =
                new GuestPaymentExperienceService(
                        null, null, null, null, null, null, null, null, null, null, null, null);
        ReflectionTestUtils.setField(service, "guestCardSimulationEnabled", false);

        assertThatThrownBy(() -> service.processCreditCardPayment(new CreditCardPaymentRequest(), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                            assertThat(be.getCode()).isEqualTo("CARD_SIMULATION_DISABLED");
                        });
    }
}
