package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.MimeMessage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Pluggable Email (SMTP + TEST_MEMORY + FAIL_CLOSED) & separate SMS/OTP Challenge transport adapter.
 *
 * IAM-R02:
 * - Email config (`coreiam.notifications.mode` / `coreiam.smtp.*`) is strictly separated from
 *   OTP SMS config (`coreiam.otp.mode` / `coreiam.otp.http.*`).
 * - Both default to FAIL_CLOSED when unconfigured.
 * - TEST_MEMORY is strictly forbidden in production profile (`prod` / `production`).
 * - Real SMS/OTP delivery supports HTTPS JSON gateway (`HTTP_WEBHOOK`) with allowlisted host,
 *   TLS enforcement, bounded timeouts, and sanitized error reporting (never leaks secrets or OTPs).
 */
@Component
class PassengerNotificationTransport {
    private static final Set<String> LOOPBACK_HOSTS = Set.of("127.0.0.1", "localhost", "::1");

    private final ObjectMapper json;
    private final String configuredMode;
    private final String configuredOtpMode;
    private final boolean productionProfile;

    // SMTP config
    private final String smtpHost;
    private final int smtpPort;
    private final String smtpUsername;
    private final String smtpPassword;
    private final String smtpFrom;
    private final boolean smtpStartTls;
    private final int smtpTimeoutMs;

    // Separate SMS/OTP HTTP gateway config
    private final String otpEndpointUrl;
    private final String otpApiKey;
    private final String otpAuthHeader;
    private final String otpAuthPrefix;
    private final String otpSenderId;
    private final Set<String> otpAllowedHosts;
    private final int otpTimeoutMs;
    private final int otpTtlSeconds;
    private final HttpClient sharedHttpClient;

    private final CopyOnWriteArrayList<SentEmail> capturedEmails = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<SentOtp> capturedOtps = new CopyOnWriteArrayList<>();
    private final AtomicBoolean simulateEmailFailure = new AtomicBoolean(false);
    private final AtomicBoolean simulateOtpFailure = new AtomicBoolean(false);
    private final AtomicBoolean simulateOtpTimeout = new AtomicBoolean(false);
    private volatile String overrideMode = null;
    private volatile String overrideOtpMode = null;
    private volatile String overrideOtpEndpointUrl = null;
    private volatile String overrideOtpApiKey = null;

    PassengerNotificationTransport(
            Environment environment,
            ObjectMapper json,
            @Value("${coreiam.notifications.mode:FAIL_CLOSED}") String configuredMode,
            @Value("${coreiam.smtp.host:}") String smtpHost,
            @Value("${coreiam.smtp.port:587}") int smtpPort,
            @Value("${coreiam.smtp.username:}") String smtpUsername,
            @Value("${coreiam.smtp.password:}") String smtpPassword,
            @Value("${coreiam.smtp.from:no-reply@casms.local}") String smtpFrom,
            @Value("${coreiam.smtp.starttls:true}") boolean smtpStartTls,
            @Value("${coreiam.smtp.timeout-ms:10000}") int smtpTimeoutMs,
            @Value("${coreiam.otp.mode:FAIL_CLOSED}") String configuredOtpMode,
            @Value("${coreiam.otp.http.endpoint-url:}") String otpEndpointUrl,
            @Value("${coreiam.otp.http.api-key:}") String otpApiKey,
            @Value("${coreiam.otp.http.auth-header:Authorization}") String otpAuthHeader,
            @Value("${coreiam.otp.http.auth-prefix:Bearer }") String otpAuthPrefix,
            @Value("${coreiam.otp.http.sender-id:OceVie}") String otpSenderId,
            @Value("${coreiam.otp.http.allowed-hosts:}") String otpAllowedHostsRaw,
            @Value("${coreiam.otp.http.timeout-ms:5000}") int otpTimeoutMs,
            @Value("${coreiam.otp.ttl-minutes:10}") int otpTtlMinutes) {
        this.json = json;
        this.configuredMode = configuredMode == null ? "FAIL_CLOSED" : configuredMode.trim().toUpperCase(Locale.ROOT);
        this.configuredOtpMode = configuredOtpMode == null ? "FAIL_CLOSED" : configuredOtpMode.trim().toUpperCase(Locale.ROOT);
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

        this.otpEndpointUrl = otpEndpointUrl == null ? "" : otpEndpointUrl.trim();
        this.otpApiKey = otpApiKey == null ? "" : otpApiKey.trim();
        this.otpAuthHeader = otpAuthHeader == null || otpAuthHeader.isBlank() ? "Authorization" : otpAuthHeader.trim();
        this.otpAuthPrefix = otpAuthPrefix == null ? "" : otpAuthPrefix;
        this.otpSenderId = otpSenderId == null || otpSenderId.isBlank() ? "OceVie" : otpSenderId.trim();
        this.otpAllowedHosts = parseAllowedHosts(otpAllowedHostsRaw);
        this.otpTimeoutMs = Math.max(1000, Math.min(15000, otpTimeoutMs));
        this.otpTtlSeconds = Math.max(60, otpTtlMinutes * 60);
        // BE-27: Reuse a single shared HttpClient instance to prevent thread/selector leaks
        this.sharedHttpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(this.otpTimeoutMs))
                .build();
    }

    private static Set<String> parseAllowedHosts(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        return java.util.Arrays.stream(raw.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isBlank())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    String activeMode() {
        String mode = overrideMode != null ? overrideMode : configuredMode;
        if (productionProfile && "TEST_MEMORY".equals(mode)) {
            return "FAIL_CLOSED";
        }
        return mode;
    }

    String activeOtpMode() {
        String mode = overrideOtpMode != null ? overrideOtpMode : configuredOtpMode;
        if (productionProfile && "TEST_MEMORY".equals(mode)) {
            return "FAIL_CLOSED";
        }
        return mode;
    }

    boolean isSmtpConfigured() {
        return !smtpHost.isBlank() && smtpPort > 0;
    }

    boolean isOtpProviderConfigured() {
        String mode = activeOtpMode();
        if ("TEST_MEMORY".equals(mode)) {
            return !productionProfile;
        }
        if ("HTTP_WEBHOOK".equals(mode)) {
            String url = effectiveOtpEndpointUrl();
            String key = effectiveOtpApiKey();
            return !url.isBlank() && !key.isBlank();
        }
        return false;
    }

    private String effectiveOtpEndpointUrl() {
        return overrideOtpEndpointUrl != null ? overrideOtpEndpointUrl : otpEndpointUrl;
    }

    private String effectiveOtpApiKey() {
        return overrideOtpApiKey != null ? overrideOtpApiKey : otpApiKey;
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

    /**
     * Dispatches a 6-digit OTP via the configured OTP transport (strictly separated from SMTP).
     * Returns provider acceptance metadata; throws ProviderNotConfiguredException or DeliveryFailedException on error.
     */
    OtpDispatchResult sendOtp(UUID challengeId, String channel, String destination, String purpose, String plainCode) {
        String mode = activeOtpMode();
        if ("TEST_MEMORY".equals(mode)) {
            if (productionProfile) {
                throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: TEST_MEMORY forbidden in production");
            }
            if (simulateOtpTimeout.get()) {
                throw new DeliveryFailedException("OTP gateway timeout (simulated)");
            }
            if (simulateOtpFailure.get()) {
                throw new DeliveryFailedException("OTP gateway rejected request (simulated)");
            }
            capturedOtps.add(new SentOtp(challengeId, channel, destination, purpose, plainCode, Instant.now()));
            return new OtpDispatchResult("test-mem-" + challengeId);
        }
        if ("HTTP_WEBHOOK".equals(mode)) {
            return sendOtpViaHttpWebhook(challengeId, channel, destination, purpose, plainCode);
        }
        throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: SMS/OTP provider not configured");
    }

    private OtpDispatchResult sendOtpViaHttpWebhook(UUID challengeId, String channel, String destination,
                                                    String purpose, String plainCode) {
        String url = effectiveOtpEndpointUrl();
        String apiKey = effectiveOtpApiKey();
        if (url.isBlank() || apiKey.isBlank()) {
            throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: OTP HTTP endpoint or API key missing");
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException ex) {
            throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: invalid OTP endpoint URI");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isBlank()) {
            throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: OTP endpoint host missing");
        }
        boolean isLoopback = LOOPBACK_HOSTS.contains(host);
        if (!"https".equals(scheme)) {
            if (productionProfile || !isLoopback) {
                throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: OTP gateway must use HTTPS");
            }
        }
        if (!otpAllowedHosts.isEmpty() && !otpAllowedHosts.contains(host) && !(isLoopback && !productionProfile)) {
            throw new ProviderNotConfiguredException("PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED: OTP gateway host not allowlisted");
        }

        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("challengeId", challengeId.toString());
            payload.put("channel", channel);
            payload.put("to", destination);
            payload.put("purpose", purpose);
            payload.put("sender", otpSenderId);
            payload.put("code", plainCode);
            payload.put("ttlSeconds", otpTtlSeconds);
            String body = json.writeValueAsString(payload);

            HttpClient client = sharedHttpClient;
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(otpTimeoutMs))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("X-Idempotency-Key", challengeId.toString())
                    .header(otpAuthHeader, otpAuthPrefix + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));

            HttpResponse<String> resp = client.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new DeliveryFailedException("OTP gateway HTTP " + resp.statusCode());
            }
            String messageId = "http-" + challengeId;
            if (resp.body() != null && !resp.body().isBlank()) {
                try {
                    JsonNode node = json.readTree(resp.body());
                    if (node.hasNonNull("messageId") && !node.path("messageId").asText().isBlank()) {
                        messageId = node.path("messageId").asText();
                    } else if (node.hasNonNull("id") && !node.path("id").asText().isBlank()) {
                        messageId = node.path("id").asText();
                    }
                } catch (Exception ignored) {
                    // Keep deterministic sanitized fallback ID
                }
            }
            if (messageId.length() > 128) {
                messageId = messageId.substring(0, 128);
            }
            return new OtpDispatchResult(messageId);
        } catch (DeliveryFailedException | ProviderNotConfiguredException ex) {
            throw ex;
        } catch (Exception ex) {
            // Never leak credentials, phone numbers, or OTP codes in exception messages
            throw new DeliveryFailedException("OTP gateway transport error: " + ex.getClass().getSimpleName());
        }
    }

    // --- Test inspection hooks (never active in production profile) ---

    void setTestMemoryMode(boolean enabled) {
        this.overrideMode = enabled ? "TEST_MEMORY" : null;
        this.overrideOtpMode = enabled ? "TEST_MEMORY" : null;
    }

    void setOtpOverrideMode(String mode) {
        this.overrideOtpMode = mode == null ? null : mode.trim().toUpperCase(Locale.ROOT);
    }

    void setOtpHttpOverride(String endpointUrl, String apiKey) {
        this.overrideOtpEndpointUrl = endpointUrl;
        this.overrideOtpApiKey = apiKey;
    }

    void setSimulateEmailFailure(boolean fail) {
        this.simulateEmailFailure.set(fail);
    }

    void setSimulateOtpFailure(boolean fail) {
        this.simulateOtpFailure.set(fail);
    }

    void setSimulateOtpTimeout(boolean timeout) {
        this.simulateOtpTimeout.set(timeout);
    }

    void clearCaptured() {
        capturedEmails.clear();
        capturedOtps.clear();
        simulateEmailFailure.set(false);
        simulateOtpFailure.set(false);
        simulateOtpTimeout.set(false);
        overrideOtpEndpointUrl = null;
        overrideOtpApiKey = null;
    }

    List<SentEmail> capturedEmails() {
        return List.copyOf(capturedEmails);
    }

    List<SentOtp> capturedOtps() {
        return List.copyOf(capturedOtps);
    }

    record OtpDispatchResult(String providerMessageId) {}
    record SentEmail(UUID outboxId, String recipientEmail, String templateType, String subject, String body, Instant sentAt) {}
    record SentOtp(UUID challengeId, String channel, String destination, String purpose, String plainCode, Instant sentAt) {}

    static class ProviderNotConfiguredException extends RuntimeException {
        ProviderNotConfiguredException(String message) { super(message); }
    }

    static class DeliveryFailedException extends RuntimeException {
        DeliveryFailedException(String message) { super(message); }
    }
}
