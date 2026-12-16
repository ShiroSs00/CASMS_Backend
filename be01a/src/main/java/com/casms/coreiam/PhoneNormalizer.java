package com.casms.coreiam;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class PhoneNormalizer {
    private static final Pattern E164 = Pattern.compile("^\\+[1-9][0-9]{7,14}$");
    private static final Pattern VN_LOCAL = Pattern.compile("^0([35789][0-9]{8})$");
    private static final Pattern VN_NO_PLUS = Pattern.compile("^84([35789][0-9]{8})$");
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");

    private PhoneNormalizer() {}

    static Optional<String> tryNormalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String cleaned = raw.trim().replaceAll("[\\s().-]+", "");
        if (cleaned.startsWith("00") && cleaned.length() > 4) {
            cleaned = "+" + cleaned.substring(2);
        }
        var vnLocal = VN_LOCAL.matcher(cleaned);
        if (vnLocal.matches()) {
            return Optional.of("+84" + vnLocal.group(1));
        }
        var vnNoPlus = VN_NO_PLUS.matcher(cleaned);
        if (vnNoPlus.matches()) {
            return Optional.of("+84" + vnNoPlus.group(1));
        }
        if (E164.matcher(cleaned).matches()) {
            return Optional.of(cleaned);
        }
        return Optional.empty();
    }

    static String normalizeRequired(String raw) {
        return tryNormalize(raw).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
    }

    static String normalizeOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return normalizeRequired(raw);
    }

    static String normalizeEmailOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.length() > 254 || !EMAIL.matcher(trimmed).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return trimmed;
    }

    static String normalizeEmailRequired(String raw) {
        String e = normalizeEmailOptional(raw);
        if (e == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return e;
    }

    static String maskPhone(String e164) {
        if (e164 == null || e164.length() < 6) return "****";
        return e164.substring(0, 3) + "****" + e164.substring(e164.length() - 3);
    }

    static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "****";
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String prefix = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return prefix + "***" + email.substring(at);
    }
}
