package com.casms.coreiam;

import jakarta.mail.internet.MimeMessage;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Pluggable Email (SMTP + TEST_MEMORY + FAIL_CLOSED) & OTP Challenge transport adapter.
 * Supports real SMTP (including Gmail SMTP via STARTTLS + env credentials) with timeouts and sanitized errors.
 * Defaults to FAIL_CLOSED when unconfigured; TEST_MEMORY is forbidden in production profile.
 */
@Component
class PassengerNotificationTransport {
    private final String configuredMode;
    private final boolean productionProfile;
    private final String smtpHost;
    private final int smtpPort;
    private final String smtpUsername;
    private final String smtpPassword;
    private final String smtpFrom;
    private final boolean smtpStartTls;
    private final int smtpTimeoutMs;

    private final CopyOnWriteArrayList<SentEmail> capturedEmails = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<SentOtp> capturedOtps = new CopyOnWriteArrayList<>();
    private final AtomicBoolean simulateEmailFailure = new AtomicBoolean(false);
    private volatile String overrideMode = null;

    PassengerNotificationTransport(
            Environment environment,
            @Value("${coreiam.notifications.mode:FAIL_CLOSED}") String configuredMode,
            @Value("${coreiam.smtp.host:}") String smtpHost,
            @Value("${coreiam.smtp.port:587}") int smtpPort,
            @Value("${coreiam.smtp.username:}") String smtpUsername,
            @Value("${coreiam.smtp.password:}") String smtpPassword,
            @Value("${coreiam.smtp.from:no-reply@casms.local}") String smtpFrom,
            @Value("${coreiam.smtp.starttls:true}") boolean smtpStartTls,
            @Value("${coreiam.smtp.timeout-ms:10000}") int smtpTimeoutMs) {
        this.configuredMode = configuredMode == null ? "FAIL_CLOSED" : configuredMode.trim().toUpperCase();
        boolean isProd = false;
        for (String p : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p)) {
                isProd = true;
            }
        }
        this.productionProfile = isProd;
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.smtpPort = smtpPort;
        this.smtpUsername = smtpUsername == null ? "" : smtpUsername.trim();
        this.smtpPassword = smtpPassword == null ? "" : smtpPassword;
        this.smtpFrom = smtpFrom == null || smtpFrom.isBlank() ? "no-reply@casms.local" : smtpFrom.trim();
        this.smtpStartTls = smtpStartTls;
        this.smtpTimeoutMs = Math.max(1000, smtpTimeoutMs);
    }

    String activeMode() {
        String mode = overrideMode != null ? overrideMode : configuredMode;
        if (productionProfile && "TEST_MEMORY".equals(mode)) {
            return "FAIL_CLOSED"; // Never allow TEST_MEMORY in production profile!
        }
        return mode;
    }

    boolean isSmtpConfigured() {
        return !smtpHost.isBlank() && smtpPort > 0;
    }

    void sendEmail(UUID outboxId, String recipientEmail, String templateType, String subject, String body) {
        String mode = activeMode();
        if ("SMTP".equals(mode)) {
            if (!isSmtpConfigured()) {
                throw new ProviderNotConfiguredException("PROVIDER_CONFIGURATION_REQUIRED: SMTP host not configured");
            }
            sendViaSmtp(smtpHost, smtpPort, smtpUsername, smtpPassword, smtpFrom, smtpStartTls, smtpTimeoutMs,
                    recipientEmail, subject, body);
            return;
        }
        if ("TEST_MEMORY".equals(mode)) {
            if (simulateEmailFailure.get()) {
                throw new DeliveryFailedException("Simulated transient SMTP delivery failure");
            }
            capturedEmails.add(new SentEmail(outboxId, recipientEmail, templateType, subject, body, Instant.now()));
            return;
        }
        throw new ProviderNotConfiguredException("PROVIDER_CONFIGURATION_REQUIRED: email transport not configured");
    }

    /**
     * Real SMTP transport via Spring JavaMailSenderImpl (supports Gmail SMTP STARTTLS & local loopback SMTP tests).
     */
    void sendViaSmtp(String host, int port, String username, String password, String from,
                     boolean startTls, int timeoutMs, String recipientEmail, String subject, String body) {
        try {
            JavaMailSenderImpl sender = new JavaMailSenderImpl();
            sender.setHost(host);
            sender.setPort(port);
            sender.setDefaultEncoding("UTF-8");
            if (username != null && !username.isBlank()) {
                sender.setUsername(username);
                sender.setPassword(password);
            }
            Properties props = sender.getJavaMailProperties();
            props.put("mail.transport.protocol", "smtp");
            props.put("mail.smtp.auth", Boolean.toString(username != null && !username.isBlank()));
            props.put("mail.smtp.starttls.enable", Boolean.toString(startTls));
            props.put("mail.smtp.connectiontimeout", Integer.toString(timeoutMs));
            props.put("mail.smtp.timeout", Integer.toString(timeoutMs));
            props.put("mail.smtp.writetimeout", Integer.toString(timeoutMs));

            MimeMessage msg = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, false, "UTF-8");
            helper.setFrom(from);
            helper.setTo(recipientEmail);
            helper.setSubject(subject);
            helper.setText(body, false);
            sender.send(msg);
        } catch (Exception ex) {
            throw new DeliveryFailedException("SMTP delivery failed: " + ex.getClass().getSimpleName());
        }
    }

    void sendOtp(UUID challengeId, String channel, String destination, String purpose, String plainCode) {
        if (!"TEST_MEMORY".equals(activeMode())) {
            throw new ProviderNotConfiguredException("PROVIDER_CONFIGURATION_REQUIRED: SMS/OTP provider not configured");
        }
        capturedOtps.add(new SentOtp(challengeId, channel, destination, purpose, plainCode, Instant.now()));
    }

    // --- Test inspection hooks (never active in production profile) ---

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
