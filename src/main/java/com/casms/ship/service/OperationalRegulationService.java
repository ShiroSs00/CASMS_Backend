package com.casms.ship.service;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.ship.dto.request.OperationalRegulationRequest;
import com.casms.ship.dto.response.OperationalRegulationResponse;
import com.casms.ship.dto.response.RegulationConflictComparedItem;
import com.casms.ship.dto.response.RegulationConflictResponse;
import com.casms.ship.entity.OperationalRegulation;
import com.casms.ship.enums.RegulationStatus;
import com.casms.ship.enums.RegulationUnit;
import com.casms.ship.enums.RegulationScope;
import com.casms.ship.repository.CruiseRegulationRepository;
import com.casms.ship.repository.OperationalRegulationRepository;
import com.casms.ship.repository.ShipRegulationRepository;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.Arrays;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class OperationalRegulationService {

    private final OperationalRegulationRepository regulationRepository;
    private final ShipRegulationRepository shipRegulationRepository;
    private final CruiseRegulationRepository cruiseRegulationRepository;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final AuditRepository auditRepository;

    // ==================== CREATE ====================

    public OperationalRegulationResponse createRegulation(
            @Valid OperationalRegulationRequest request) {
        validateRequest(request);

        OperationalRegulation regulation = new OperationalRegulation();
        applyRequest(regulation, request);
        regulation.setRegulationCode(businessCodeGenerator.next("RG"));
        regulation.setStatus(RegulationStatus.DRAFT);

        return toResponse(regulationRepository.save(regulation));
    }

    // ==================== LIST ====================

    @Transactional(readOnly = true)
    public List<OperationalRegulationResponse> listRegulations() {
        return regulationRepository.findAll().stream().filter(r -> r.getOwningCruiseId() == null).map(this::toResponse).toList();
    }

    // ==================== DETAIL ====================

    @Transactional(readOnly = true)
    public OperationalRegulationResponse getRegulationDetail(UUID regulationId) {
        return toResponse(findRegulation(regulationId));
    }

    // ==================== UPDATE ====================

    public OperationalRegulationResponse updateRegulation(
            UUID regulationId, @Valid OperationalRegulationRequest request) {
        OperationalRegulation regulation = findRegulation(regulationId);
        requireShared(regulation);
        if (regulation.getStatus() == RegulationStatus.ACTIVE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVE_REGULATION_IMMUTABLE",
                    "Quy định đang có hiệu lực không thể sửa trực tiếp. Hãy tạo phiên bản mới để"
                        + " thay thế.");
        }
        validateRequest(request);
        applyRequest(regulation, request);

        return toResponse(regulationRepository.save(regulation));
    }

    // ==================== CREATE NEW VERSION (RG-07) ====================

    public OperationalRegulationResponse createNewVersion(UUID sourceRegulationId) {
        OperationalRegulation source = findRegulation(sourceRegulationId);
        requireShared(source);

        OperationalRegulation nextVersion = new OperationalRegulation();
        nextVersion.setRegulationCode(businessCodeGenerator.next("RG"));
        nextVersion.setName(source.getName());
        nextVersion.setDescription(source.getDescription());
        nextVersion.setRegulationType(source.getRegulationType());
        nextVersion.setScope(source.getScope());
        nextVersion.setValue(source.getValue());
        nextVersion.setUnit(source.getUnit());
        nextVersion.setEffectiveFrom(source.getEffectiveFrom());
        nextVersion.setEffectiveTo(source.getEffectiveTo());
        nextVersion.setStatus(RegulationStatus.DRAFT);

        OperationalRegulation saved = regulationRepository.save(nextVersion);

        if (auditRepository != null) {
            AuditLog entry = new AuditLog();
            entry.setAction("REGULATION_NEW_VERSION");
            entry.setEntityType("OperationalRegulation");
            entry.setResult("SUCCESS");
            entry.setDetail(
                    "Created draft version "
                            + saved.getRegulationCode()
                            + " from "
                            + source.getRegulationCode()
                            + " ("
                            + source.getRegulationId()
                            + ")");
            auditRepository.save(entry);
        }

        return toResponse(saved);
    }

    // ==================== DELETE ====================

    public void deleteUnusedRegulation(UUID regulationId) {
        OperationalRegulation regulation = findRegulation(regulationId);
        requireShared(regulation);

        if (regulation.getStatus() == RegulationStatus.ACTIVE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVE_REGULATION_DELETE_FORBIDDEN",
                    "Không thể xóa quy định đang có hiệu lực. Hãy ngừng kích hoạt hoặc tạo phiên"
                        + " bản mới.");
        }

        boolean assignedToShip =
                shipRegulationRepository.existsByRegulation_RegulationId(regulationId);

        boolean assignedToCruise =
                cruiseRegulationRepository.existsByRegulation_RegulationId(regulationId);

        if (assignedToShip || assignedToCruise) {
            throw new IllegalStateException(
                    "Cannot delete a regulation assigned to a ship or cruise.");
        }

        regulationRepository.delete(regulation);
    }

    // ==================== ACTIVATE ====================

    public OperationalRegulationResponse activateRegulation(UUID regulationId) {
        OperationalRegulation regulation = findRegulation(regulationId);
        requireShared(regulation);

        validateDateRange(regulation.getEffectiveFrom(), regulation.getEffectiveTo());

        Instant now = Instant.now();

        if (regulation.getEffectiveFrom().isAfter(now)) {
            throw new IllegalStateException(
                    "Cannot activate a regulation before its effective date.");
        }

        if (regulation.getEffectiveTo() != null && regulation.getEffectiveTo().isBefore(now)) {
            throw new IllegalStateException("Cannot activate an expired regulation.");
        }

        RegulationConflictResponse verdict = getConflictVerdict(regulationId, "ACTIVATE");
        if (Boolean.FALSE.equals(verdict.getCanProceed())) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    verdict.getCode() != null ? verdict.getCode() : "REGULATION_CONFLICT_BLOCKING",
                    verdict.getMessage());
        }

        regulation.setStatus(RegulationStatus.ACTIVE);

        return toResponse(regulationRepository.save(regulation));
    }

    // ==================== DEACTIVATE ====================

    public OperationalRegulationResponse deactivateRegulation(UUID regulationId) {
        OperationalRegulation regulation = findRegulation(regulationId);
        requireShared(regulation);

        if (regulation.getStatus() != RegulationStatus.ACTIVE) {
            throw new IllegalStateException("Only active regulations can be deactivated.");
        }

        regulation.setStatus(RegulationStatus.INACTIVE);

        return toResponse(regulationRepository.save(regulation));
    }

    // ==================== EFFECTIVE REGULATIONS ====================

    @Transactional(readOnly = true)
    public List<OperationalRegulationResponse> getEffectiveRegulations() {
        return getEffectiveRegulations(Instant.now());
    }

    @Transactional(readOnly = true)
    public List<OperationalRegulationResponse> getEffectiveRegulations(Instant at) {
        if (at == null) {
            throw new IllegalArgumentException("Effective date must not be null.");
        }

        return regulationRepository.findAll().stream()
                .filter(regulation -> regulation.getOwningCruiseId() == null)
                .filter(regulation -> regulation.getStatus() == RegulationStatus.ACTIVE)
                .filter(regulation -> !regulation.getEffectiveFrom().isAfter(at))
                .filter(
                        regulation ->
                                regulation.getEffectiveTo() == null
                                        || !regulation.getEffectiveTo().isBefore(at))
                .map(this::toResponse)
                .toList();
    }

    // ==================== VALIDATE REGULATION ====================

    @Transactional(readOnly = true)
    public void validateRegulation(UUID regulationId) {
        OperationalRegulation regulation = findRegulation(regulationId);

        validateRequiredFields(regulation);
        validateDateRange(regulation.getEffectiveFrom(), regulation.getEffectiveTo());

        if (regulationRepository.existsByRegulationCodeAndRegulationIdNot(
                regulation.getRegulationCode(), regulationId)) {
            throw new IllegalArgumentException("Regulation code already exists.");
        }
    }

    // ==================== CONFLICT VERDICT ====================

    @Transactional(readOnly = true)
    public RegulationConflictResponse getConflictVerdict(UUID regulationId, String context) {
        String effectiveContext =
                (context != null && !context.isBlank()) ? context.trim().toUpperCase() : "ACTIVATE";

        OperationalRegulation target = findRegulation(regulationId);

        List<OperationalRegulation> candidates =
                regulationRepository
                        .findByRegulationTypeAndScope(target.getRegulationType(), target.getScope())
                        .stream()
                        .filter(other -> !other.getRegulationId().equals(target.getRegulationId()))
                        .filter(
                                other ->
                                        other.getStatus() != RegulationStatus.INACTIVE
                                                && other.getStatus() != RegulationStatus.EXPIRED)
                        .filter(
                                other ->
                                        overlaps(
                                                target.getEffectiveFrom(),
                                                target.getEffectiveTo(),
                                                other.getEffectiveFrom(),
                                                other.getEffectiveTo()))
                        .toList();

        if (candidates.isEmpty()) {
            return RegulationConflictResponse.builder()
                    .context(effectiveContext)
                    .severity("CLEAR")
                    .canProceed(true)
                    .code("CLEAR")
                    .message("Không phát hiện xung đột quy định.")
                    .comparedWith(List.of())
                    .build();
        }

        List<RegulationConflictComparedItem> comparedItems =
                candidates.stream()
                        .map(
                                cand ->
                                        RegulationConflictComparedItem.builder()
                                                .regulationId(cand.getRegulationId())
                                                .code(cand.getRegulationCode())
                                                .scope(cand.getScope())
                                                .value(cand.getValue())
                                                .unit(
                                                        cand.getUnit() != null
                                                                ? cand.getUnit().name()
                                                                : null)
                                                .build())
                        .toList();

        boolean hasConflictingValue =
                candidates.stream().anyMatch(c -> !equivalentValue(c.getValue(), c.getUnit(),
                        target.getValue(), target.getUnit()));

        if (hasConflictingValue) {
            return RegulationConflictResponse.builder()
                    .context(effectiveContext)
                    .severity("BLOCKING")
                    .canProceed(false)
                    .code("REGULATION_CONFLICT_BLOCKING")
                    .message("Xung đột giá trị với quy định hiện hành đang có hiệu lực.")
                    .comparedWith(comparedItems)
                    .build();
        }

        return RegulationConflictResponse.builder()
                .context(effectiveContext)
                .severity("WARNING")
                .canProceed(true)
                .code("REGULATION_OVERLAP_REVIEW")
                .message("Có các khoảng hiệu lực cần được rà soát.")
                .comparedWith(comparedItems)
                .build();
    }

    public record ComplianceSummary(RegulationScope scope, long active, long upcoming, long expired) {}

    @Transactional(readOnly = true)
    public List<ComplianceSummary> complianceSummary(Instant at, RegulationScope selectedScope) {
        var records = regulationRepository.findAll();
        return Arrays.stream(RegulationScope.values())
                .filter(scope -> selectedScope == null || scope == selectedScope)
                .map(scope -> {
            var scoped = records.stream().filter(regulation -> regulation.getScope() == scope).toList();
            long active = scoped.stream().filter(regulation -> regulation.getStatus() == RegulationStatus.ACTIVE
                    && !regulation.getEffectiveFrom().isAfter(at)
                    && (regulation.getEffectiveTo() == null || !regulation.getEffectiveTo().isBefore(at))).count();
            long upcoming = scoped.stream().filter(regulation -> regulation.getStatus() == RegulationStatus.DRAFT
                    && regulation.getEffectiveFrom().isAfter(at)).count();
            long expired = scoped.stream().filter(regulation -> regulation.getStatus() == RegulationStatus.EXPIRED
                    || regulation.getStatus() == RegulationStatus.ACTIVE && regulation.getEffectiveTo() != null
                    && regulation.getEffectiveTo().isBefore(at)).count();
            return new ComplianceSummary(scope, active, upcoming, expired);
        }).toList();
    }

    public String exportComplianceSummary(Instant at, RegulationScope scope, UUID actorId) {
        var csv = new StringBuilder("scope,active,upcoming,expired\r\n");
        for (var row : complianceSummary(at, scope)) {
            csv.append(row.scope()).append(',').append(row.active()).append(',').append(row.upcoming())
                    .append(',').append(row.expired()).append("\r\n");
        }
        var entry = new AuditLog();
        entry.setActorUserId(actorId);
        entry.setAction("REGULATION_COMPLIANCE_EXPORT");
        entry.setEntityType("OperationalRegulation");
        entry.setResult("SUCCESS");
        entry.setDetail("Effective at " + at + ", scope " + (scope == null ? "ALL" : scope.name()));
        auditRepository.saveAndFlush(entry);
        return csv.toString();
    }

    static boolean equivalentValue(String first, RegulationUnit firstUnit, String second, RegulationUnit secondUnit) {
        boolean firstDistance = firstUnit == RegulationUnit.KM || firstUnit == RegulationUnit.METER;
        boolean secondDistance = secondUnit == RegulationUnit.KM || secondUnit == RegulationUnit.METER;
        if (firstUnit != secondUnit && !(firstDistance && secondDistance)) return false;
        if (first == null || second == null) return Objects.equals(first, second) && firstUnit == secondUnit;
        try {
            var left = new BigDecimal(first.strip());
            var right = new BigDecimal(second.strip());
            if (firstUnit == RegulationUnit.KM) left = left.scaleByPowerOfTen(3);
            if (secondUnit == RegulationUnit.KM) right = right.scaleByPowerOfTen(3);
            return left.compareTo(right) == 0;
        } catch (NumberFormatException | ArithmeticException ignored) {
            return firstUnit == secondUnit && first.strip().equals(second.strip());
        }
    }

    // ==================== PRIVATE HELPERS ====================

    public OperationalRegulation findRegulation(UUID regulationId) {
        if (regulationId == null) {
            throw new IllegalArgumentException("Regulation ID must not be null.");
        }

        return regulationRepository
                .findById(regulationId)
                .orElseThrow(
                        () ->
                                new EntityNotFoundException(
                                        "Operational regulation not found: " + regulationId));
    }

    private void requireShared(OperationalRegulation regulation) {
        if (regulation.getOwningCruiseId() != null)
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_PRIVATE_REGULATION",
                    "Quy định riêng chỉ được thay đổi trong chuyến sở hữu.");
    }

    public OperationalRegulation updatePrivateDraft(OperationalRegulation regulation, OperationalRegulationRequest request) {
        request.setScope(RegulationScope.CRUISE); validateRequest(request); applyRequest(regulation, request);
        return regulationRepository.saveAndFlush(regulation);
    }

    public OperationalRegulation createPrivateDraft(UUID cruiseId, OperationalRegulationRequest request) {
        request.setScope(RegulationScope.CRUISE);
        validateRequest(request);
        var regulation = new OperationalRegulation();
        applyRequest(regulation, request);
        regulation.setOwningCruiseId(cruiseId);
        regulation.setRegulationCode(businessCodeGenerator.next("RG"));
        regulation.setStatus(RegulationStatus.DRAFT);
        return regulationRepository.saveAndFlush(regulation);
    }

    private void validateRequest(OperationalRegulationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Regulation request must not be null.");
        }

        validateRequiredFields(
                request.getName(),
                request.getRegulationType(),
                request.getScope(),
                request.getValue(),
                request.getEffectiveFrom());

        validateDateRange(request.getEffectiveFrom(), request.getEffectiveTo());
    }

    private void validateRequiredFields(OperationalRegulation regulation) {
        if (regulation.getRegulationCode() == null || regulation.getRegulationCode().isBlank()) {
            throw new IllegalArgumentException("Regulation code is required.");
        }
        if (regulation.getRegulationCode().trim().length() > 30) {
            throw new IllegalArgumentException("Regulation code must not exceed 30 characters.");
        }
        validateRequiredFields(
                regulation.getName(),
                regulation.getRegulationType(),
                regulation.getScope(),
                regulation.getValue(),
                regulation.getEffectiveFrom());
    }

    private void validateRequiredFields(
            String name, Object type, Object scope, String value, Instant effectiveFrom) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Regulation name is required.");
        }

        if (name.trim().length() > 150) {
            throw new IllegalArgumentException("Regulation name must not exceed 150 characters.");
        }

        if (type == null) {
            throw new IllegalArgumentException("Regulation type is required.");
        }

        if (scope == null) {
            throw new IllegalArgumentException("Regulation scope is required.");
        }

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Regulation value is required.");
        }

        if (effectiveFrom == null) {
            throw new IllegalArgumentException("Effective-from date is required.");
        }
    }

    private void validateDateRange(Instant effectiveFrom, Instant effectiveTo) {
        if (effectiveFrom == null) {
            throw new IllegalArgumentException("Effective-from date is required.");
        }

        if (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom)) {
            throw new IllegalArgumentException(
                    "Effective-to date must be later than effective-from date.");
        }
    }

    private boolean overlaps(Instant start1, Instant end1, Instant start2, Instant end2) {
        Instant normalizedEnd1 = end1 == null ? Instant.MAX : end1;

        Instant normalizedEnd2 = end2 == null ? Instant.MAX : end2;

        return !start1.isAfter(normalizedEnd2) && !start2.isAfter(normalizedEnd1);
    }

    private void applyRequest(OperationalRegulation target, OperationalRegulationRequest request) {
        target.setName(request.getName().trim());
        target.setDescription(request.getDescription());
        target.setRegulationType(request.getRegulationType());
        target.setScope(request.getScope());
        target.setValue(request.getValue().trim());
        target.setUnit(request.getUnit());
        target.setEffectiveFrom(request.getEffectiveFrom());
        target.setEffectiveTo(request.getEffectiveTo());
    }

    public OperationalRegulationResponse toResponse(OperationalRegulation regulation) {
        return OperationalRegulationResponse.builder()
                .regulationId(regulation.getRegulationId())
                .owningCruiseId(regulation.getOwningCruiseId())
                .revision(regulation.getRevision())
                .regulationCode(regulation.getRegulationCode())
                .name(regulation.getName())
                .description(regulation.getDescription())
                .regulationType(regulation.getRegulationType())
                .scope(regulation.getScope())
                .value(regulation.getValue())
                .unit(regulation.getUnit())
                .effectiveFrom(regulation.getEffectiveFrom())
                .effectiveTo(regulation.getEffectiveTo())
                .status(regulation.getStatus())
                .createdAt(regulation.getCreatedAt())
                .updatedAt(regulation.getUpdatedAt())
                .build();
    }
}
