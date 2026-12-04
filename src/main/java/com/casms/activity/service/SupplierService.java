package com.casms.activity.service;

import com.casms.activity.dto.request.SupplierRequest;
import com.casms.activity.dto.request.SupplierVerificationRequest;
import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;

import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@Transactional
public class SupplierService {

    private final SupplierRepository supplierRepository;
    private final ShoreExcursionRepository shoreExcursionRepository;

    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public enum Engagement { LONG_TERM, SHORT_TERM }
    public enum Capability { SHORE_TOUR, ONBOARD_SERVICE, ONBOARD_ACTIVITY, CREW_SUPPLY,
        HOUSEKEEPING_CREW, INSURANCE, INTERNAL_SHIP, UNCLASSIFIED }

    public record Classification(UUID supplierId, String supplierName, String status,
                                 String verificationStatus, Engagement engagementType,
                                 List<String> capabilities) {}

    private static final String EXTERNAL_SUPPLIER = """
             AND COALESCE(s.supplier_type, '') NOT IN ('UNRESOLVED_SOURCE', 'INTERNAL_SHIP', 'INTERNAL_FLEET')
             AND NOT EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
            """;

    public List<Classification> classifications(Capability capability, Engagement engagement) {
        return classifications(null, capability, engagement);
    }

    private List<Classification> classifications(UUID supplierId, Capability capability, Engagement engagement) {
        return jdbc.query("""
                SELECT s.supplier_id,s.supplier_name,s.status,s.verification_status,s.engagement_type,
                    ARRAY(SELECT c.capability FROM "SupplierCapability" c
                          WHERE c.supplier_id=s.supplier_id ORDER BY c.capability)
                FROM "Supplier" s WHERE (?::uuid IS NULL OR s.supplier_id=?)
                  AND (?::text IS NULL OR s.engagement_type=?)
                  AND (?::text IS NULL OR EXISTS (SELECT 1 FROM "SupplierCapability" c
                       WHERE c.supplier_id=s.supplier_id AND c.capability=?))
                """ + EXTERNAL_SUPPLIER + " ORDER BY s.supplier_name,s.supplier_id", (rs, row) -> {
                    String type = rs.getString(5);
                    return new Classification(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            rs.getString(4), type == null ? null : Engagement.valueOf(type),
                            java.util.Arrays.asList((String[]) rs.getArray(6).getArray()));
                }, supplierId, supplierId, engagement == null ? null : engagement.name(),
                engagement == null ? null : engagement.name(), capability == null ? null : capability.name(),
                capability == null ? null : capability.name());
    }

    public Classification classify(UUID supplierId, Engagement engagement, java.util.Set<Capability> capabilities) {
        if (capabilities.contains(Capability.INTERNAL_SHIP) || capabilities.contains(Capability.UNCLASSIFIED)) {
            throw new com.casms.common.exception.BusinessException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "SUPPLIER_CAPABILITY_INVALID", "Chọn năng lực cung ứng bên ngoài đã xác định.");
        }
        jdbc.query("""
                SELECT s.supplier_id FROM "Supplier" s WHERE s.supplier_id=?
                """ + EXTERNAL_SUPPLIER + " FOR UPDATE", (rs, row) -> rs.getObject(1, UUID.class), supplierId)
                .stream().findFirst().orElseThrow(() -> new com.casms.common.exception.ResourceNotFoundException(
                        "External supplier", supplierId));
        jdbc.update("""
                UPDATE "Supplier" SET engagement_type=?, updated_at=now() WHERE supplier_id=?
                """, engagement.name(), supplierId);
        jdbc.update("""
                DELETE FROM "SupplierCapability" WHERE supplier_id=?
                """, supplierId);
        for (var capability : capabilities) {
            jdbc.update("""
                    INSERT INTO "SupplierCapability" (supplier_id,capability) VALUES (?,?)
                    """, supplierId, capability.name());
        }
        return classifications(supplierId, null, null).getFirst();
    }

    public SupplierService(
            SupplierRepository supplierRepository,
            ShoreExcursionRepository shoreExcursionRepository, org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.supplierRepository = supplierRepository;
        this.shoreExcursionRepository = shoreExcursionRepository;
        this.jdbc = jdbc;
    }

    // CREATE
    public Supplier create(SupplierRequest request) {
        validateRequest(request);

        String name = request.supplierName().trim();

        if (supplierRepository.existsBySupplierNameIgnoreCase(name)) {
            throw new IllegalStateException("Supplier name already exists");
        }

        Supplier supplier = new Supplier();
        applyRequest(supplier, request);

        supplier.setStatus(SupplierStatus.INACTIVE);
        supplier.setVerificationStatus(SupplierVerificationStatus.PENDING);

        return supplierRepository.save(supplier);
    }

    // READ ALL
    @Transactional(Transactional.TxType.SUPPORTS)
    public List<Supplier> list() {
        return supplierRepository.findAll();
    }

    // READ DETAIL
    @Transactional(Transactional.TxType.SUPPORTS)
    public Supplier detail(UUID supplierId) {
        return findSupplier(supplierId);
    }

    // UPDATE
    public Supplier update(UUID supplierId, SupplierRequest request) {
        validateRequest(request);

        Supplier supplier = findSupplier(supplierId);
        String name = request.supplierName().trim();

        if (supplierRepository.existsBySupplierNameIgnoreCaseAndSupplierIdNot(name, supplierId)) {
            throw new IllegalStateException("Supplier name already exists");
        }

        // RG-09: Only downgrade VERIFIED -> PENDING when critical identity fields change.
        // Routine internal notes or contact updates preserve VERIFIED status.
        boolean criticalIdentityChanged =
                !Objects.equals(supplier.getSupplierName(), name)
                        || !Objects.equals(supplier.getSupplierType(), request.supplierType());

        applyRequest(supplier, request);

        if (criticalIdentityChanged
                && supplier.getVerificationStatus() == SupplierVerificationStatus.VERIFIED) {
            supplier.setVerificationStatus(SupplierVerificationStatus.PENDING);
            supplier.setVerifiedAt(null);
            supplier.setVerifiedBy(null);
            if (supplier.getStatus() == SupplierStatus.ACTIVE) {
                supplier.setStatus(SupplierStatus.INACTIVE);
            }
        }

        return supplierRepository.save(supplier);
    }

    // DELETE ONLY WHEN UNUSED
    public void deleteUnused(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        if (shoreExcursionRepository.existsBySupplier_SupplierId(supplierId)) {
            throw new IllegalStateException(
                    "Cannot delete supplier because it is referenced " + "by a shore excursion");
        }

        supplierRepository.delete(supplier);
    }

    // ACTIVATE
    public Supplier activate(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        validateSupplier(supplierId);

        if (supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED) {
            throw new IllegalStateException("Supplier must be verified before activation");
        }

        supplier.setStatus(SupplierStatus.ACTIVE);
        return supplierRepository.save(supplier);
    }

    // DEACTIVATE (RG-09: allow recording real-world loss of validity without deleting linked excursions)
    public Supplier deactivate(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        long activeExcursions =
                shoreExcursionRepository.findBySupplier_SupplierId(supplierId).stream()
                        .filter(
                                ex ->
                                        ex.getStatus()
                                                        != com.casms.activity.enums
                                                                .ShoreExcursionStatus.COMPLETED
                                                && ex.getStatus()
                                                        != com.casms.activity.enums
                                                                .ShoreExcursionStatus.CANCELLED)
                        .count();
        if (activeExcursions > 0) {
            log.warn(
                    "Deactivating supplier {} ({}) while {} active/upcoming shore excursion(s)"
                        + " reference it; linked excursions and bookings are preserved for"
                        + " operational review.",
                    supplierId,
                    supplier.getSupplierName(),
                    activeExcursions);
        }

        supplier.setStatus(SupplierStatus.INACTIVE);
        return supplierRepository.save(supplier);
    }

    // RECORD EMPLOYEE VERIFICATION RESULT
    public Supplier recordVerification(
            UUID supplierId, SupplierVerificationRequest request, UUID employeeId) {
        if (request == null) {
            throw new IllegalArgumentException("Verification request must not be null");
        }

        if (employeeId == null) {
            throw new IllegalArgumentException("Employee ID must not be null");
        }

        Supplier supplier = findSupplier(supplierId);

        validateSupplier(supplierId);

        SupplierVerificationStatus newStatus = request.verificationStatus();

        supplier.setVerificationStatus(newStatus);
        supplier.setVerificationNotes(request.verificationNotes());
        supplier.setVerifiedBy(employeeId);
        supplier.setVerifiedAt(Instant.now());

        // Nếu kết quả xác minh không còn hợp lệ,
        // không để nhà cung cấp tiếp tục ở trạng thái ACTIVE.
        if (newStatus != SupplierVerificationStatus.VERIFIED) {
            supplier.setStatus(SupplierStatus.INACTIVE);
        }

        return supplierRepository.save(supplier);
    }

    // VALIDATE SUPPLIER INFORMATION
    @Transactional(Transactional.TxType.SUPPORTS)
    public void validateSupplier(UUID supplierId) {
        Supplier supplier = findSupplier(supplierId);

        validateRequiredFields(supplier);
    }

    private Supplier findSupplier(UUID supplierId) {
        if (supplierId == null) {
            throw new IllegalArgumentException("Supplier ID must not be null");
        }

        return supplierRepository
                .findById(supplierId)
                .orElseThrow(
                        () -> new EntityNotFoundException("Supplier not found: " + supplierId));
    }

    private void validateRequest(SupplierRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Supplier request must not be null");
        }

        if (request.supplierName() == null || request.supplierName().isBlank()) {
            throw new IllegalArgumentException("Supplier name is required");
        }

        if (request.contactName() == null || request.contactName().isBlank()) {
            throw new IllegalArgumentException("Contact name is required");
        }
    }

    private void validateRequiredFields(Supplier supplier) {
        if (supplier.getSupplierName() == null || supplier.getSupplierName().isBlank()) {
            throw new IllegalStateException("Supplier name is required");
        }

        if (supplier.getContactName() == null || supplier.getContactName().isBlank()) {
            throw new IllegalStateException("Contact name is required");
        }
    }

    private void applyRequest(Supplier supplier, SupplierRequest request) {
        supplier.setSupplierName(request.supplierName().trim());
        supplier.setSupplierType(request.supplierType());
        supplier.setContactName(request.contactName().trim());
        supplier.setContactPhone(request.contactPhone());
        supplier.setContactEmail(request.contactEmail());
        supplier.setNotes(request.notes());
    }
}
