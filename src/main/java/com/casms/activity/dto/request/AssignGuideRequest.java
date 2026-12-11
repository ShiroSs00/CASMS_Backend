package com.casms.activity.dto.request;

import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AssignGuideRequest(
        UUID guideId,
        UUID coordinatorUserId,
        UUID supplierGuideMemberId,
        UUID supplierGuideAssignmentId,
        @Size(max = 160) String evidenceRef,
        @Size(max = 250) String supplierGuideReference
) {
    public AssignGuideRequest(UUID guideId) {
        this(guideId, null, null, null, null, null);
    }
}
