package com.casms.ship.dto.response;

import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Current dependency evidence, never a transferable preview authorization token. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ShipAssignmentSafetyResponse(
        UUID cruiseId, UUID currentShipId, UUID requestedShipId, String operation,
        boolean assignmentChanged, boolean canProceed,
        List<Dependency> dependencies, List<String> blockingCategories, List<String> blockers,
        ApprovalImpact approvalImpact,
        List<ActionableBlocker> actionableBlockers,
        List<String> postChangeReviewItems) {
    public ShipAssignmentSafetyResponse(
            UUID cruiseId, UUID currentShipId, UUID requestedShipId, String operation,
            boolean assignmentChanged, boolean canProceed,
            List<Dependency> dependencies, List<String> blockingCategories, List<String> blockers,
            ApprovalImpact approvalImpact) {
        this(cruiseId, currentShipId, requestedShipId, operation, assignmentChanged, canProceed,
                dependencies, blockingCategories, blockers, approvalImpact, List.of(), List.of());
    }
    public record Dependency(String category, long count, boolean blocking, boolean clarificationRequired, String reason) {}
    public record ActionableBlocker(String code, String target, long count, String reason, String recommendedAction) {}
    public record ApprovalImpact(String planStatus, boolean readyRecorded, long confirmedSignoffs,
                                 long submittedSections, boolean fingerprintWillChange, String reason) {}
}
