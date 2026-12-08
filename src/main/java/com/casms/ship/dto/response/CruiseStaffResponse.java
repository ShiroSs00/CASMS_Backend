package com.casms.ship.dto.response;

import com.casms.notification.service.StaffAssignmentEmailService;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;

@Getter
@Builder
public class CruiseStaffResponse {
    private UUID cruiseStaffId;
    private UUID cruiseId;
    private String cruiseCode;
    private UUID userId;
    private String username;
    private String fullName;
    private String roleInCruise;
    private Instant assignedAt;
    private UUID assignedBy;
    private String assignedByName;
    private Instant endedAt;
    private UUID endedBy;
    private String endedByName;
    private String removalReason;
    private String status;
    private String notes;
    private Boolean eligibleForInternalGuidance;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String internalGuidanceBlocker;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private StaffAssignmentEmailService.Status assignmentEmailStatus;
}
