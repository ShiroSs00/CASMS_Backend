package com.casms.coreiam;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.HashSet;
import static com.casms.coreiam.BookingDtos.*;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

/**
 * Versioned canonical representation of the persisted booking intent.
 * Null and trimmed blank optional values are identical, but nonblank values are length-prefixed.
 * Room order and passenger order within a room are not business fields.
 */
final class BookingPayload {
    private BookingPayload() {}

    static String fingerprint(BookingCreateRequest req) {
        StringBuilder out = new StringBuilder("CASMS-BOOKING-INTENT-V2");
        append(out, req.cruiseId().toString());
        append(out, req.servicePackageId().toString());
        append(out, email(req.bookerContactEmail()));
        append(out, Integer.toString(req.rooms().size()));
        var seen = new HashSet<UUID>();
        for (var r : req.rooms()) {
            if (r == null || r.cruiseCabinId() == null || r.passengers() == null
                    || r.passengers().isEmpty() || !seen.add(r.cruiseCabinId())) {
                throw new BookingRuleViolation(BAD_REQUEST, "BOOKING_ROOMS_INVALID", "rooms");
            }
        }
        req.rooms().stream().sorted(Comparator.comparing(r -> r.cruiseCabinId().toString())).forEach(r -> {
            append(out, r.cruiseCabinId().toString());
            append(out, Integer.toString(r.passengers().size()));
            r.passengers().stream().map(BookingPayload::passenger).sorted().forEach(v -> append(out, v));
        });
        try {
            return "v2:" + Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(out.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String passenger(PassengerInput p) {
        if (p == null) throw new BookingRuleViolation(BAD_REQUEST, "PASSENGER_INVALID", "rooms");
        var b = new StringBuilder();
        append(b, optional(p.fullName()));
        append(b, p.dateOfBirth() == null ? null : p.dateOfBirth().toString());
        append(b, nationality(p.nationality()));
        append(b, optional(p.identityDocumentType()));
        append(b, optional(p.identityDocumentNumber()));
        append(b, phone(p.contactPhone()));
        return b.toString();
    }

    private static void append(StringBuilder b, String value) {
        if (value == null) b.append("-1:");
        else b.append(value.length()).append(':').append(value);
    }

    static String optional(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    static String nationality(String s) {
        String v = optional(s);
        return v == null ? null : v.toUpperCase(Locale.ROOT);
    }
    // Valid phones use the identity provisioning parser. Preserve a nonblank unparseable
    // phone (within DB bounds) for the existing UNLINKED_ADULT verification workflow.
    static String phone(String s) {
        return PhoneNormalizer.tryNormalize(s).orElse(optional(s));
    }

    static String email(String raw) {
        try {
            return PhoneNormalizer.normalizeEmailOptional(raw);
        } catch (org.springframework.web.server.ResponseStatusException ex) {
            throw new BookingRuleViolation(BAD_REQUEST, "PASSENGER_INVALID", "bookerContactEmail");
        }
    }

    static void validatePassenger(PassengerInput p, LocalDate today, String field) {
        if (p == null) invalid(field);
        if (optional(p.fullName()) == null || tooLong(p.fullName(), 200)) invalid(field + ".fullName");
        if (p.dateOfBirth() == null || p.dateOfBirth().isAfter(today)) invalid(field + ".dateOfBirth");
        if (nationality(p.nationality()) == null || !nationality(p.nationality()).matches("[A-Z]{2}")) invalid(field + ".nationality");
        if (tooLong(p.identityDocumentType(), 32)) invalid(field + ".identityDocumentType");
        if (tooLong(p.identityDocumentNumber(), 80)) invalid(field + ".identityDocumentNumber");
        if (tooLong(p.contactPhone(), 40)) invalid(field + ".contactPhone");
    }

    private static boolean tooLong(String s, int max) {
        String v = optional(s);
        return v != null && (v.codePointCount(0, v.length()) > max || v.indexOf(0) >= 0);
    }

    private static void invalid(String field) {
        throw new BookingRuleViolation(BAD_REQUEST, "PASSENGER_INVALID", field);
    }
}
