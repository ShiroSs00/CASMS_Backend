package com.casms.payment.gateway;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Fail-closed fallback PaymentGateway active whenever no real international payment service
 * provider (and no explicitly opted-in dev/test mock gateway) is configured. Ensures production
 * startup succeeds without silently falling back to simulated settlement (BP-013 / OQ-03).
 */
public class UnavailableInternationalPaymentGateway implements PaymentGateway {

    public static final String PROVIDER_NAME = "INTERNATIONAL_GATEWAY_UNAVAILABLE";
    public static final String ERROR_CODE = "INTERNATIONAL_GATEWAY_UNAVAILABLE";
    public static final String ERROR_MESSAGE =
            "Cổng thanh toán quốc tế chưa được kích hoạt trong môi trường này.";

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public boolean isSimulated() {
        return false;
    }

    @Override
    public GatewayResult authorize(GatewayPaymentRequest request) {
        return unavailable(request != null ? request.currency() : null);
    }

    @Override
    public GatewayResult capture(
            String providerAuthorizationReference,
            BigDecimal amount,
            String currency,
            String idempotencyKey) {
        return unavailable(currency);
    }

    @Override
    public GatewayResult charge(GatewayPaymentRequest request) {
        return unavailable(request != null ? request.currency() : null);
    }

    @Override
    public GatewayResult refund(
            String providerTransactionReference,
            BigDecimal amount,
            String currency,
            String reason,
            String idempotencyKey) {
        return unavailable(currency);
    }

    @Override
    public GatewayResult getPaymentStatus(String providerTransactionReference) {
        return unavailable(null);
    }

    @Override
    public boolean verifyWebhookSignature(String payloadJson, String signatureHeader) {
        return false;
    }

    private GatewayResult unavailable(String currency) {
        return new GatewayResult(
                false,
                false,
                "UNAVAILABLE",
                null,
                BigDecimal.ZERO,
                currency,
                ERROR_CODE,
                ERROR_MESSAGE,
                Instant.now());
    }
}
