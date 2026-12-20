package com.casms.coreiam;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Public booking error metadata. Never contains submitted field values. */
final class BookingRuleViolation extends ResponseStatusException {
    private final String code;
    private final String field;

    BookingRuleViolation(HttpStatus status, String code) {
        this(status, code, null);
    }

    BookingRuleViolation(HttpStatus status, String code, String field) {
        super(status);
        this.code = code;
        this.field = field;
    }

    String code() { return code; }
    String field() { return field; }
}
