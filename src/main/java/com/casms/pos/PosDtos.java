package com.casms.pos;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import com.casms.activity.controller.ActivityController;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import java.util.List;

public final class PosDtos {
    private PosDtos() {}

    /** Omitted permissions inherit the source; an explicit empty set denies all operations. */
    public record AssignmentInput(Set<@NotNull PosPermission> permissions, boolean enabled) {}

    public record PermissionInput(@NotNull Set<@NotNull PosPermission> permissions) {}

    public record PermissionDefinition(
            PosPermission code, PosPermission.ResourceType resourceType, String category) {}

    public record ResourcePolicy(
            UUID resourceId,
            PosPermission.ResourceType resourceType,
            boolean configured,
            Set<PosPermission> permissions) {}

    public record AreaActivity(
            UUID areaId,
            UUID activityId,
            Set<PosPermission> permissions,
            boolean enabled,
            boolean inherited) {}

    public record TerminalActivity(
            UUID terminalId,
            UUID areaId,
            UUID activityId,
            Set<PosPermission> permissions,
            boolean enabled,
            boolean inherited) {}

    public record AvailableActivity(
            ActivityController.ActivityView activity,
            Set<PosPermission> permissions) {}

    public record TerminalInput(
            UUID areaId,
            @NotBlank @Size(max = 60) String code,
            @NotBlank @Size(max = 200) String name,
            @NotNull Set<@NotNull PosPermission> permissions,
            boolean enabled) {}

    public record TerminalUpdate(
            @NotBlank @Size(max = 200) String name,
            @NotNull Set<@NotNull PosPermission> permissions,
            boolean enabled) {}

    public record TerminalRelocateInput(
            @NotNull UUID targetAreaId,
            @NotBlank @Size(max = 500) String reason,
            boolean confirmActiveCruiseImpact) {}

    public record TerminalRelocationResult(
            Terminal terminal,
            UUID previousAreaId,
            UUID targetAreaId,
            int affectedActiveCruises,
            String reason) {}

    public record LoginInput(
            @Size(max = 128) String deviceSecret,
            UUID areaId,
            UUID cruiseId,
            @Size(max = 4096) String deviceAccessToken) {
        @JsonIgnore
        @AssertTrue(message = "Provide exactly one deviceSecret or deviceAccessToken")
        public boolean isDeviceCredentialComplete() {
            return (deviceSecret != null && !deviceSecret.isBlank())
                    != (deviceAccessToken != null && !deviceAccessToken.isBlank());
        }
    }

    public record DeviceAccountInput(@NotNull UUID userId) {}

    public record DeviceAccount(UUID terminalId, UUID userId) {}

    public record StaffResource(
            UUID assignmentId,
            PosPermission.ResourceType resourceType,
            UUID resourceId,
            Set<PosPermission> permissions,
            boolean enabled,
            boolean inherited) {}

    public record AreaStaffInput(
            @NotNull UUID cruiseId, Instant startsAt, Instant endsAt, boolean enabled) {}

    public record AreaStaff(
            UUID assignmentId,
            UUID areaId,
            UUID userId,
            UUID cruiseStaffId,
            UUID cruiseId,
            boolean enabled,
            Instant startsAt,
            Instant endsAt) {}

    public record AreaLinkInput(boolean enabled) {}

    public record TerminalArea(UUID terminalId, UUID areaId, boolean enabled) {}

    public record TerminalService(
            UUID terminalId,
            UUID areaId,
            UUID serviceId,
            Set<PosPermission> permissions,
            boolean enabled,
            boolean inherited) {}

    public record Terminal(
            UUID terminalId,
            UUID shipId,
            UUID areaId,
            String code,
            String name,
            Set<PosPermission> permissions,
            boolean enabled) {
        @JsonProperty("placementStatus")
        public String placementStatus() { return areaId == null ? "UNASSIGNED" : "ASSIGNED"; }
    }

    public record Credential(Terminal terminal, String deviceSecret) {}

    public record Session(
            String sessionToken,
            Instant expiresAt,
            Terminal terminal,
            UUID cruiseId,
            UUID staffAssignmentId) {}

    public record AreaService(
            UUID areaId,
            UUID serviceId,
            Set<PosPermission> permissions,
            boolean enabled,
            boolean inherited) {}

    public record AvailableService(
            UUID serviceId,
            String code,
            String name,
            BigDecimal unitPrice,
            String currency,
            Set<PosPermission> permissions) {}

    public record Context(
            Terminal terminal,
            List<AvailableService> services,
            UUID cruiseId,
            UUID staffAssignmentId) {}

    public record TerminalChoice(
            UUID terminalId, UUID shipId, UUID areaId, UUID cruiseId, String code, String name) {}

    public enum ReversalKind { REFUND_ONLY, PHYSICAL_RETURN }

    public record ReverseSaleInput(
            ReversalKind reversalKind,
            @Min(1) @Max(500) Integer returnedQuantity,
            @Size(max = 500) String reason) {
        public ReverseSaleInput(ReversalKind reversalKind, String reason) {
            this(reversalKind, null, reason);
        }
    }

    public enum SaleKind { SERVICE, PRODUCT }

    public record AvailableMenuItem(
            UUID selectionId,
            UUID menuId,
            String menuCode,
            long menuVersion,
            UUID menuItemId,
            UUID productId,
            String productCode,
            String itemCode,
            String displayName,
            String portionDescription,
            String unitCode,
            UUID supplierId,
            String supplierName,
            UUID serviceId,
            UUID areaId,
            UUID terminalId,
            BigDecimal approvedUnitPrice,
            String currency,
            String taxCode,
            boolean taxIncluded,
            Integer stockLimit,
            int soldQuantity,
            Integer remainingStock,
            boolean available,
            long approvalRevision) {}

    public record SaleInput(
            UUID serviceId,
            @NotNull UUID bookingPassengerId,
            @NotNull UUID onboardAccountId,
            UUID scheduleId,
            @NotNull @Min(1) @Max(500) Integer quantity,
            @NotBlank @Size(max = 100) String idempotencyKey,
            @DecimalMin(value = "0", inclusive = false)
            @Digits(integer = 15, fraction = 4)
            BigDecimal expectedUnitPrice,
            @Size(max = 3) String expectedCurrency,
            SaleKind saleKind,
            UUID menuItemSelectionId,
            @DecimalMin(value = "0", inclusive = false)
            @Digits(integer = 15, fraction = 4)
            BigDecimal reviewedUnitPrice,
            Long expectedApprovalRevision) {
        public SaleInput(UUID serviceId, UUID bookingPassengerId, UUID onboardAccountId,
                         UUID scheduleId, Integer quantity, String idempotencyKey) {
            this(serviceId, bookingPassengerId, onboardAccountId, scheduleId, quantity,
                    idempotencyKey, null, null, SaleKind.SERVICE, null, null, null);
        }
        public SaleInput(UUID serviceId, UUID bookingPassengerId, UUID onboardAccountId,
                         UUID scheduleId, Integer quantity, String idempotencyKey,
                         BigDecimal expectedUnitPrice, String expectedCurrency) {
            this(serviceId, bookingPassengerId, onboardAccountId, scheduleId, quantity,
                    idempotencyKey, expectedUnitPrice, expectedCurrency, SaleKind.SERVICE, null, null, null);
        }
    }

    public record Sale(
            UUID saleId,
            UUID terminalId,
            UUID areaId,
            UUID serviceId,
            UUID serviceRequestId,
            UUID onboardAccountId,
            UUID bookingPassengerId,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal amount,
            String currency,
            UUID employeeId,
            UUID chargeId,
            Instant createdAt,
            Instant reversedAt,
            SaleKind saleKind,
            UUID productId,
            UUID menuItemSelectionId,
            java.util.Map<String, Object> menuItemSnapshot) {
        public Sale(UUID saleId, UUID terminalId, UUID areaId, UUID serviceId, UUID serviceRequestId,
                    UUID onboardAccountId, UUID bookingPassengerId, int quantity, BigDecimal unitPrice,
                    BigDecimal amount, String currency, UUID employeeId, UUID chargeId,
                    Instant createdAt, Instant reversedAt) {
            this(saleId, terminalId, areaId, serviceId, serviceRequestId, onboardAccountId,
                    bookingPassengerId, quantity, unitPrice, amount, currency, employeeId,
                    chargeId, createdAt, reversedAt, SaleKind.SERVICE, null, null, null);
        }
    }

    public record Budget(
            UUID accountId,
            UUID passengerId,
            BigDecimal allocatedAmount,
            BigDecimal usedAmount,
            BigDecimal accountRemaining,
            BigDecimal remainingAmount,
            String currency) {}

    public record History(
            UUID transactionId,
            String type,
            BigDecimal amount,
            String sourceType,
            UUID sourceReferenceId,
            UUID employeeId,
            Instant recordedAt) {}

    public record Statement(Budget budget, List<History> history) {}

    public record MemberLimit(
            @NotNull UUID bookingPassengerId,
            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal amount) {}

    public record AllowanceInput(
            @NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal amount,
            @NotNull @Size(max = 1000)
                    List<@NotNull @Valid MemberLimit> memberLimits) {}

    public record Allowance(UUID bookingId, UUID onboardAccountId, BigDecimal allocatedAmount) {}
}
