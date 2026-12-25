package com.casms.coreiam;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Structured domain/validation error for Clean Core catalog, fleet, and planning APIs (BE-H03).
 * Never exposes raw SQL or untrusted user input values.
 */
final class CatalogRuleViolation extends ResponseStatusException {
    private final String code;
    private final String field;
    private final String detailMessage;
    private final Map<String, Object> extra;

    CatalogRuleViolation(HttpStatus status, String code, String field, String detailMessage, Map<String, Object> extra) {
        super(status);
        this.code = code;
        this.field = field;
        this.detailMessage = detailMessage;
        this.extra = extra == null ? Map.of() : Map.copyOf(extra);
    }

    String code() { return code; }
    String field() { return field; }
    String detailMessage() { return detailMessage; }
    Map<String, Object> extra() { return extra; }
}
