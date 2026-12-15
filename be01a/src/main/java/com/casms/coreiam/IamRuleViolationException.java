package com.casms.coreiam;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;

public class IamRuleViolationException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final List<OperationalBlocker> blockers;

    public IamRuleViolationException(HttpStatus status, String code, String message,
                                     List<OperationalBlocker> blockers) {
        super(message);
        this.status = status;
        this.code = code;
        this.blockers = blockers == null ? List.of() : List.copyOf(blockers);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public List<OperationalBlocker> getBlockers() {
        return blockers;
    }

    public record OperationalBlocker(
            String entityType,
            UUID entityId,
            String entityCode,
            String assignmentType,
            String entityStatus,
            String reason) {}
}
