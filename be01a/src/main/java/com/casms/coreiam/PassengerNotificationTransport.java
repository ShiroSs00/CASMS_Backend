package com.casms.coreiam;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Pluggable email & OTP challenge delivery adapter.
 * Defaults to FAIL_CLOSED in production when no real SMTP/SMS provider is configured.
 * Automated tests may opt into TEST_MEMORY mode to capture deliveries without external calls.
 */
@Component
class PassengerNotificationTransport {
    private final String configuredMode;
    private final CopyOnWriteArrayList<SentEmail> capturedEmails = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<SentOtp> capturedOtps = new CopyOnWriteArrayList<>();
    private final AtomicBoolean simulateEmailFailure = new AtomicBoolean(false);
    private volatile String overrideMode = null;

    PassengerNotificationTransport(
            @Value("${coreiam.notifications.mode:FAIL_CLOSED}") String configuredMode) {
        this.configuredMode = configuredMode == null ? "FAIL_CLOSED" : configuredMode.trim().toUpperCase();
    }

    String activeMode() {
        return overrideMode != null ? overrideMode : configuredMode;
    }

    boolean isProviderConfigured() {
        return "TEST_MEMORY".equals(activeMode());
    }

    void sendEmail(UUID outboxId, String recipientEmail, String templateType, String subject, String body) {
        if (!"TEST_MEMORY".equals(activeMode())) {
            throw new ProviderNotConfiguredException("PROVIDER_CONFIGURATION_REQUIRED: email transport not configured");
        }
        if (simulateEmailFailure.get()) {
            throw new DeliveryFailedException("Simulated transient SMTP delivery failure");
        }
        capturedEmails.add(new SentEmail(outboxId, recipientEmail, templateType, subject, body, Instant.now()));
    }

    void sendOtp(UUID challengeId, String channel, String destination, String purpose, String plainCode) {
        if (!"TEST_MEMORY".equals(activeMode())) {
            throw new ProviderNotConfiguredException("PROVIDER_CONFIGURATION_REQUIRED: OTP verification provider not configured");
        }
        capturedOtps.add(new SentOtp(challengeId, channel, destination, purpose, plainCode, Instant.now()));
    }

    // --- Test inspection hooks (no-op in production) ---

    void setTestMemoryMode(boolean enabled) {
        this.overrideMode = enabled ? "TEST_MEMORY" : null;
    }

    void setSimulateEmailFailure(boolean fail) {
        this.simulateEmailFailure.set(fail);
    }

    void clearCaptured() {
        capturedEmails.clear();
        capturedOtps.clear();
        simulateEmailFailure.set(false);
    }

    List<SentEmail> capturedEmails() {
        return List.copyOf(capturedEmails);
    }

    List<SentOtp> capturedOtps() {
        return List.copyOf(capturedOtps);
    }

    record SentEmail(UUID outboxId, String recipientEmail, String templateType, String subject, String body, Instant sentAt) {}
    record SentOtp(UUID challengeId, String channel, String destination, String purpose, String plainCode, Instant sentAt) {}

    static class ProviderNotConfiguredException extends RuntimeException {
        ProviderNotConfiguredException(String message) { super(message); }
    }

    static class DeliveryFailedException extends RuntimeException {
        DeliveryFailedException(String message) { super(message); }
    }
}
