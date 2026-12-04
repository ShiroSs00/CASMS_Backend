package com.casms.payment.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spring profile & property isolation tests for PaymentGateway selection (BP06A-T11, BP06A-T12,
 * REV-01 mixed profiles and multiple-provider back-off).
 */
class Bp06aGatewayProfileIsolationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(PaymentGatewayConfiguration.class);

    @Test
    void bp06aT11_prodProfile_neverSelectsMockGateway_evenIfMockPropertyTrue() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=prod",
                        "casms.payment.gateway.mock.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    PaymentGateway gateway = context.getBean(PaymentGateway.class);
                    assertThat(gateway).isInstanceOf(UnavailableInternationalPaymentGateway.class);
                    assertThat(gateway.isAvailable()).isFalse();
                    assertThat(gateway.isSimulated()).isFalse();
                    assertThat(gateway.verifyWebhookSignature("{\"a\":1}", "any")).isFalse();
                    var res = gateway.charge(new PaymentGateway.GatewayPaymentRequest(
                            "tok_visa", new BigDecimal("100.00"), "USD", "k1", "desc", null));
                    assertThat(res.successful()).isFalse();
                    assertThat(res.errorCode()).isEqualTo("INTERNATIONAL_GATEWAY_UNAVAILABLE");
                });
    }

    @Test
    void rev01_mixedProdAndDevOrTestProfiles_neverSelectMockGateway() {
        for (String profiles : new String[]{"prod,dev", "prod,test", "dev,prod", "test,prod"}) {
            contextRunner
                    .withPropertyValues(
                            "spring.profiles.active=" + profiles,
                            "casms.payment.gateway.mock.enabled=true")
                    .run(context -> {
                        assertThat(context).hasSingleBean(PaymentGateway.class);
                        PaymentGateway gateway = context.getBean(PaymentGateway.class);
                        assertThat(gateway)
                                .as("profiles=%s must fail closed", profiles)
                                .isInstanceOf(UnavailableInternationalPaymentGateway.class);
                        assertThat(gateway.isAvailable()).isFalse();
                        assertThat(gateway.isSimulated()).isFalse();
                    });
        }
    }

    @Test
    void bp06aT11_defaultProfile_evenWithMockTrue_failsClosedWithUnavailableGateway() {
        contextRunner
                .withPropertyValues("casms.payment.gateway.mock.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    PaymentGateway gateway = context.getBean(PaymentGateway.class);
                    assertThat(gateway).isInstanceOf(UnavailableInternationalPaymentGateway.class);
                    assertThat(gateway.isAvailable()).isFalse();
                });
    }

    @Test
    void bp06aT12_testProfileWithoutOptInProperty_stillFailsClosed() {
        contextRunner
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    assertThat(context.getBean(PaymentGateway.class).isAvailable()).isFalse();
                });
    }

    @Test
    void bp06aT12_testProfileWithExplicitOptIn_activatesMockWithoutHardcodedWebhookSecret() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=test",
                        "casms.payment.gateway.mock.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    PaymentGateway gateway = context.getBean(PaymentGateway.class);
                    assertThat(gateway).isInstanceOf(MockInternationalPaymentGateway.class);
                    assertThat(gateway.isAvailable()).isTrue();
                    assertThat(gateway.isSimulated()).isTrue();
                    MockInternationalPaymentGateway mock = (MockInternationalPaymentGateway) gateway;
                    String forgedSig = mock.computeHmacSha256(
                            "{\"externalEventId\":\"e1\"}", "casms-webhook-secret-key-2026");
                    assertThat(mock.verifyWebhookSignature("{\"externalEventId\":\"e1\"}", forgedSig))
                            .isFalse();
                });
    }

    @Test
    void rev01_realProviderPresent_mockAndUnavailableBackOffCleanly() {
        new ApplicationContextRunner()
                .withUserConfiguration(RealStubProviderConfig.class, PaymentGatewayConfiguration.class)
                .withPropertyValues(
                        "spring.profiles.active=test",
                        "casms.payment.gateway.mock.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentGateway.class);
                    PaymentGateway gateway = context.getBean(PaymentGateway.class);
                    assertThat(gateway.getProviderName()).isEqualTo("REAL_PSP_STUB");
                    assertThat(gateway.isSimulated()).isFalse();
                });
    }

    @Configuration
    static class RealStubProviderConfig {
        @Bean
        PaymentGateway realStubGateway() {
            return new PaymentGateway() {
                @Override public String getProviderName() { return "REAL_PSP_STUB"; }
                @Override public GatewayResult authorize(GatewayPaymentRequest r) { return fail(); }
                @Override public GatewayResult capture(String ref, BigDecimal a, String c, String k) { return fail(); }
                @Override public GatewayResult charge(GatewayPaymentRequest r) { return fail(); }
                @Override public GatewayResult refund(String ref, BigDecimal a, String c, String rs, String k) { return fail(); }
                @Override public GatewayResult getPaymentStatus(String ref) { return fail(); }
                @Override public boolean verifyWebhookSignature(String p, String s) { return false; }
                private GatewayResult fail() {
                    return new GatewayResult(false, false, "FAILED", null, BigDecimal.ZERO, "USD", "STUB", "stub", Instant.now());
                }
            };
        }
    }
}
