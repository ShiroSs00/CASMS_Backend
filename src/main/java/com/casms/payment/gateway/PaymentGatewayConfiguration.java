package com.casms.payment.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Spring configuration guaranteeing:
 * 1. MockInternationalPaymentGateway can ONLY activate when prod is NOT active AND (dev or test is
 *    active) AND casms.payment.gateway.mock.enabled=true AND no real PaymentGateway bean exists
 *    (REV-01 / BP-013 / OQ-03).
 * 2. UnavailableInternationalPaymentGateway is always registered as the fail-closed fallback when
 *    no other PaymentGateway bean is active.
 */
@Configuration
public class PaymentGatewayConfiguration {

    @Bean
    @Profile("!prod & (dev | test)")
    @ConditionalOnProperty(
            prefix = "casms.payment.gateway.mock",
            name = "enabled",
            havingValue = "true")
    @ConditionalOnMissingBean(PaymentGateway.class)
    public PaymentGateway mockInternationalPaymentGateway(
            @Value("${casms.payment.gateway.webhook-secret:}") String webhookSecret) {
        MockInternationalPaymentGateway gateway = new MockInternationalPaymentGateway();
        gateway.setWebhookSecret(webhookSecret != null ? webhookSecret : "");
        return gateway;
    }

    @Bean
    @ConditionalOnMissingBean(PaymentGateway.class)
    public PaymentGateway unavailableInternationalPaymentGateway() {
        return new UnavailableInternationalPaymentGateway();
    }
}
