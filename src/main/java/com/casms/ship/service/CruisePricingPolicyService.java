package com.casms.ship.service;

import com.casms.booking.repository.BookingQuoteRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruisePricingPolicyRequest;
import com.casms.ship.dto.response.CruisePricingPolicyResponse;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruisePricingPolicy;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.PricingPolicyStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruisePricingPolicyRepository;
import com.casms.ship.repository.CruiseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import com.casms.identity.enums.Permission;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.springframework.security.access.AccessDeniedException;

@Slf4j
@Service
@RequiredArgsConstructor
public class CruisePricingPolicyService {

    private final CruisePricingPolicyRepository pricingPolicyRepository;
    private final CruiseRepository cruiseRepository;
    private final CabinRepository cabinRepository;
    private final BookingQuoteRepository bookingQuoteRepository;
    private final UserRepository userRepository;
    private final CruisePreparationService cruisePreparationService;

    @Transactional(readOnly = true)
    public CruisePricingPolicyResponse getPricingPolicy(UUID cruiseId) {
        Cruise cruise =
                cruiseRepository
                        .findById(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        CruisePricingPolicy policy =
                pricingPolicyRepository
                        .findByCruise_CruiseId(cruiseId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                HttpStatus.NOT_FOUND,
                                                "PRICING_POLICY_NOT_FOUND",
                                                "Chính sách giá cho chuyến khởi hành "
                                                        + cruise.getCruiseCode()
                                                        + " chưa được thiết lập"));

        return toResponse(policy);
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CruiseMainflowService plans;

    private void actor(UUID actorId, boolean review) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !(auth.getPrincipal()
                        instanceof CasmsPrincipal principal)
                || !Objects.equals(actorId, principal.getUserId())
                || !principal.hasRole(
                        review
                                ? Role.OPERATIONS_MANAGER
                                : Role.CRUISE_MANAGER)
                || !principal.hasPermission(
                        review
                                ? Permission.CRUISE_PRICING_APPROVE
                                : Permission.CRUISE_UPDATE_DRAFT))
            throw new AccessDeniedException(
                    "Pricing actor requires role and effective permission");
    }

    private BusinessException conflict(String code) {
        return new BusinessException(
                HttpStatus.CONFLICT, code, "Pricing policy state or revision changed");
    }

    private void revision(CruisePricingPolicy policy, Long expected) {
        if (expected == null || expected != (policy == null ? 0 : policy.getRevision()))
            throw conflict("STALE_REVISION");
    }

    private String amount(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private String snapshot(CruisePricingPolicy p) {
        var values = new TreeMap<String, Object>();
        values.put("currency", p.getCurrency());
        values.put("policyNumber", p.getPolicyNumber());
        values.put("policyVersion", p.getPolicyVersion());
        values.put("interiorBaseFare", amount(p.getInteriorBaseFare()));
        values.put("oceanViewBaseFare", amount(p.getOceanViewBaseFare()));
        values.put("balconyBaseFare", amount(p.getBalconyBaseFare()));
        values.put("suiteBaseFare", amount(p.getSuiteBaseFare()));
        values.put("portFeePerPassenger", amount(p.getPortFeePerPassenger()));
        values.put("taxRate", amount(p.getTaxRate()));
        values.put("depositPercentage", amount(p.getDepositPercentage()));
        values.put("finalPaymentDueDays", p.getFinalPaymentDueDays());
        values.put("fullPaymentCutoffDays", p.getFullPaymentCutoffDays());
        values.put("cancellationPolicy", p.getCancellationPolicy());
        try {
            return mapper.writeValueAsString(values);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String hash(String content) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(
                                            content.getBytes(
                                                    StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void event(CruisePricingPolicy p, String action, UUID actor, String reason) {
        pricingPolicyRepository.flush();
        jdbc.update(
                "INSERT INTO"
                    + " \"CruisePricingEvent\"(event_id,pricing_policy_id,cruise_id,revision,action,actor_id,reason,snapshot)"
                    + " VALUES(?,?,?,?,?,?,?,?)",
                UUID.randomUUID(),
                p.getPricingPolicyId(),
                p.getCruise().getCruiseId(),
                p.getRevision(),
                action,
                actor,
                reason,
                snapshot(p));
    }

    /** Compatibility Java overload; approval flags have no authority. */
    @Transactional
    public CruisePricingPolicyResponse savePricingPolicy(
            UUID cruiseId, CruisePricingPolicyRequest request, UUID actorId, boolean ignored) {
        return savePricingPolicy(cruiseId, request, actorId);
    }

    @Transactional
    public CruisePricingPolicyResponse savePricingPolicy(
            UUID cruiseId, CruisePricingPolicyRequest request, UUID actorId) {
        actor(actorId, false);
        if (jdbc != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3')
                    OR EXISTS(SELECT 1 FROM "CruiseRoomPriceProposal" WHERE cruise_id=?)
                """, Boolean.class, cruiseId, cruiseId))) {
            throw new BusinessException(HttpStatus.GONE, "LEGACY_PRICING_POLICY_RETIRED_FOR_V3",
                    "Chính sách giá cũ (fare/hệ số boong) đã ngừng áp dụng cho chuyến V3. Sử dụng đề xuất giá phòng V3.");
        }
        plans.assertEditable(cruiseId);
        var cruise =
                cruiseRepository
                        .findByIdForUpdate(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
        var current = pricingPolicyRepository.findByCruise_CruiseId(cruiseId).orElse(null);
        revision(current, request.getExpectedRevision());
        String currency = cruise.getSaleCurrency();
        if (!currency.equals(request.getCurrency()))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CURRENCY_MISMATCH",
                    "Đơn vị tiền tệ phải khớp với tour (" + currency + ").");
        if ("VND".equals(currency) && Stream.of(request.getInteriorBaseFare(),
                request.getOceanViewBaseFare(), request.getBalconyBaseFare(), request.getSuiteBaseFare(),
                request.getPortFeePerPassenger()).filter(Objects::nonNull).anyMatch(amount -> amount.stripTrailingZeros().scale() > 0))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "VND_WHOLE_AMOUNT_REQUIRED", "Nhập giá theo số đồng nguyên.");
        if (current != null && current.getStatus() == PricingPolicyStatus.PENDING_APPROVAL)
            throw conflict("PRICING_POLICY_PENDING");
        boolean successor =
                current == null
                        || !currency.equals(current.getCurrency())
                        || current.getStatus() == PricingPolicyStatus.APPROVED
                        || current.getStatus() == PricingPolicyStatus.RETURNED
                        || current.getStatus() == PricingPolicyStatus.ARCHIVED;
        var policy = successor ? new CruisePricingPolicy() : current;
        long nextRevision = current == null ? 1 : current.getRevision() + 1;
        if (successor) {
            policy.setCruise(cruise);
            policy.setPolicyNumber(current == null ? 1 : current.getPolicyNumber() + 1);
        }
        policy.setPolicyVersion("PRC-" + cruise.getCruiseCode() + "-V" + policy.getPolicyNumber());
        policy.setRevision(nextRevision);
        policy.setCurrency(currency);
        policy.setInteriorBaseFare(request.getInteriorBaseFare());
        policy.setOceanViewBaseFare(request.getOceanViewBaseFare());
        policy.setBalconyBaseFare(request.getBalconyBaseFare());
        policy.setSuiteBaseFare(request.getSuiteBaseFare());
        policy.setPortFeePerPassenger(request.getPortFeePerPassenger());
        policy.setTaxRate(request.getTaxRate());
        policy.setDepositPercentage(request.getDepositPercentage());
        policy.setFinalPaymentDueDays(request.getFinalPaymentDueDays());
        policy.setFullPaymentCutoffDays(request.getFullPaymentCutoffDays());
        policy.setCancellationPolicy(request.getCancellationPolicy());
        policy.setStatus(PricingPolicyStatus.DRAFT);
        policy.setUpdatedAt(Instant.now());
        policy = pricingPolicyRepository.saveAndFlush(policy);
        jdbc.update(
                "INSERT INTO \"CruisePricingMaker\"(pricing_policy_id,user_id) VALUES(?,?) ON"
                    + " CONFLICT DO NOTHING",
                policy.getPricingPolicyId(),
                actorId);
        bookingQuoteRepository.invalidateActiveQuotesByCruiseId(cruiseId);
        event(policy, "SAVE_DRAFT", actorId, null);
        cruisePreparationService.invalidateSignoffs(cruiseId, "Pricing draft revision changed");
        return toResponse(policy);
    }

    public record Review(Long expectedRevision, String reason) {}

    @Transactional
    public CruisePricingPolicyResponse review(
            UUID cruiseId, String action, Review request, UUID actorId) {
        boolean submit = action.equals("submit");
        actor(actorId, !submit);
        cruiseRepository
                .findByIdForUpdate(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
        var p =
                pricingPolicyRepository
                        .findByCruise_CruiseId(cruiseId)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Pricing policy", cruiseId));
        revision(p, request.expectedRevision());
        if (submit) {
            if (p.getStatus() != PricingPolicyStatus.DRAFT)
                throw conflict("INVALID_PRICING_TRANSITION");
            if (!p.getCruise().getSaleCurrency().equals(p.getCurrency()))
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "CURRENCY_MISMATCH",
                        "Đơn vị tiền tệ phải khớp với tour.");
            validateFaresForApproval(p.getCruise(), p);
            p.setSubmittedSnapshot(snapshot(p));
            p.setSnapshotHash(hash(p.getSubmittedSnapshot()));
            p.setSubmittedBy(actorId);
            p.setSubmittedAt(Instant.now());
            p.setStatus(PricingPolicyStatus.PENDING_APPROVAL);
        } else {
            if (p.getStatus() != PricingPolicyStatus.PENDING_APPROVAL)
                throw conflict("INVALID_PRICING_TRANSITION");
            if (Objects.equals(p.getSubmittedBy(), actorId)
                    || Boolean.TRUE.equals(
                            jdbc.queryForObject(
                                    "SELECT EXISTS(SELECT 1 FROM \"CruisePricingMaker\" WHERE"
                                        + " pricing_policy_id=? AND user_id=?)",
                                    Boolean.class,
                                    p.getPricingPolicyId(),
                                    actorId)))
                throw new BusinessException(
                        HttpStatus.FORBIDDEN,
                        "SELF_APPROVAL_FORBIDDEN",
                        "Pricing maker cannot review own revision");
            if (!Objects.equals(p.getSubmittedSnapshot(), snapshot(p))
                    || !Objects.equals(p.getSnapshotHash(), hash(snapshot(p))))
                throw conflict("PRICING_SNAPSHOT_STALE");
            if (action.equals("return")) {
                if (request.reason() == null || request.reason().isBlank())
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "REASON_REQUIRED",
                            "Pricing return requires reason");
                p.setStatus(PricingPolicyStatus.RETURNED);
                p.setDecisionReason(request.reason().trim());
            } else if (action.equals("approve")) {
                validateFaresForApproval(p.getCruise(), p);
                p.setStatus(PricingPolicyStatus.APPROVED);
                p.setApprovedBy(userRepository.findById(actorId).orElseThrow());
                p.setApprovedAt(Instant.now());
            } else throw new IllegalArgumentException("Unsupported pricing action");
            p.setReviewedBy(actorId);
            p.setReviewedAt(Instant.now());
        }
        p.setRevision(p.getRevision() + 1);
        event(p, action.toUpperCase(Locale.ROOT), actorId, request.reason());
        return toResponse(p);
    }

    @Transactional
    public void recallForPlan(UUID cruiseId, UUID actorId, boolean reviewer) {
        var auth =
                SecurityContextHolder.getContext()
                        .getAuthentication();
        if (auth == null
                || !(auth.getPrincipal()
                        instanceof CasmsPrincipal principal)
                || !Objects.equals(actorId, principal.getUserId())
                || !principal.hasRole(
                        reviewer
                                ? Role.OPERATIONS_MANAGER
                                : Role.CRUISE_MANAGER)
                || !principal.hasPermission(
                        reviewer
                                ? Permission.ITINERARY_APPROVE
                                : Permission.CRUISE_UPDATE_DRAFT))
            throw new AccessDeniedException(
                    "Plan recall requires role and effective permission");
        cruiseRepository
                .findByIdForUpdate(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
        var p = pricingPolicyRepository.findByCruise_CruiseId(cruiseId).orElse(null);
        if (p == null || p.getStatus() != PricingPolicyStatus.PENDING_APPROVAL) return;
        p.setStatus(PricingPolicyStatus.DRAFT);
        p.setSubmittedBy(null);
        p.setSubmittedAt(null);
        p.setSubmittedSnapshot(null);
        p.setSnapshotHash(null);
        p.setRevision(p.getRevision() + 1);
        event(p, "PLAN_RECALL", actorId, null);
    }

    /** Legacy no-revision route cannot approve. */
    @Transactional
    public CruisePricingPolicyResponse approvePricingPolicy(UUID cruiseId, UUID actorId) {
        actor(actorId, true);
        throw conflict("STALE_REVISION");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(UUID id) {
        cruiseRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", id));
        return jdbc.queryForList(
                "SELECT pricing_policy_id,revision,action,actor_id,reason,snapshot,created_at FROM"
                    + " \"CruisePricingEvent\" WHERE cruise_id=? ORDER BY created_at,event_id",
                id);
    }

    private void validateFaresForApproval(Cruise cruise, CruisePricingPolicy policy) {
        // If ship is assigned, verify all cabin types on ship have configured (non-null) base fares
        if (cruise.getShip() != null) {
            UUID shipId = cruise.getShip().getShipId();
            for (CabinType type : CabinType.values()) {
                long count = cabinRepository.countByShipShipIdAndCabinType(shipId, type);
                if (count > 0 && policy.getBaseFareForCabinType(type) == null) {
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "PRICING_POLICY_FARE_MISSING",
                            "Tàu có hạng phòng "
                                    + type
                                    + " nhưng chưa được cấu hình giá cơ sở trong chính sách");
                }
            }
        } else {
            // General validation: at least Interior base fare must be configured
            if (policy.getInteriorBaseFare() == null) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "PRICING_POLICY_FARE_MISSING",
                        "Chính sách giá phải cấu hình ít nhất giá cơ sở phòng Interior");
            }
        }

        if (policy.getDepositPercentage() == null
                || policy.getDepositPercentage().compareTo(BigDecimal.ZERO) < 0
                || policy.getDepositPercentage().compareTo(BigDecimal.ONE) > 0) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_DEPOSIT_PERCENTAGE",
                    "Tỷ lệ đặt cọc không hợp lệ (phải từ 0 đến 1.0)");
        }
    }

    private String bumpVersion(String currentVersion) {
        if (currentVersion == null || currentVersion.isBlank()) {
            return "PRC-V2";
        }
        try {
            int lastV = currentVersion.lastIndexOf("-V");
            if (lastV != -1) {
                String numStr = currentVersion.substring(lastV + 2);
                int num = Integer.parseInt(numStr);
                return currentVersion.substring(0, lastV + 2) + (num + 1);
            }
        } catch (Exception ignored) {
        }
        return currentVersion + "-rev" + (System.currentTimeMillis() % 10000);
    }

    public CruisePricingPolicyResponse toResponse(CruisePricingPolicy policy) {
        Cruise cruise = policy.getCruise();
        User approver = policy.getApprovedBy();

        return CruisePricingPolicyResponse.builder()
                .pricingPolicyId(policy.getPricingPolicyId())
                .policyNumber(policy.getPolicyNumber())
                .revision(policy.getRevision())
                .submittedBy(policy.getSubmittedBy())
                .submittedAt(policy.getSubmittedAt())
                .reviewedBy(policy.getReviewedBy())
                .reviewedAt(policy.getReviewedAt())
                .decisionReason(policy.getDecisionReason())
                .snapshotHash(policy.getSnapshotHash())
                .cruiseId(cruise != null ? cruise.getCruiseId() : null)
                .cruiseCode(cruise != null ? cruise.getCruiseCode() : null)
                .cruiseName(cruise != null ? cruise.getCruiseName() : null)
                .policyVersion(policy.getPolicyVersion())
                .status(policy.getStatus())
                .currency(policy.getCurrency())
                .interiorBaseFare(policy.getInteriorBaseFare())
                .oceanViewBaseFare(policy.getOceanViewBaseFare())
                .balconyBaseFare(policy.getBalconyBaseFare())
                .suiteBaseFare(policy.getSuiteBaseFare())
                .portFeePerPassenger(policy.getPortFeePerPassenger())
                .taxRate(policy.getTaxRate())
                .depositPercentage(policy.getDepositPercentage())
                .finalPaymentDueDays(policy.getFinalPaymentDueDays())
                .fullPaymentCutoffDays(policy.getFullPaymentCutoffDays())
                .cancellationPolicy(policy.getCancellationPolicy())
                .approvedBy(approver != null ? approver.getUserId() : null)
                .approvedByName(approver != null ? approver.getUsername() : null)
                .approvedAt(policy.getApprovedAt())
                .createdAt(policy.getCreatedAt())
                .updatedAt(policy.getUpdatedAt())
                .build();
    }
}
