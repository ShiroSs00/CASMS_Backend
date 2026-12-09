package com.casms.activity.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;
import com.casms.common.exception.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;

import jakarta.persistence.EntityNotFoundException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class SupplierServiceTest {

    @Mock private SupplierRepository supplierRepository;

    @Mock private ShoreExcursionRepository shoreExcursionRepository;

    @Mock private JdbcTemplate jdbc;

    @InjectMocks private SupplierService supplierService;

    private UUID supplierId;
    private Supplier supplier;

    @BeforeEach
    void setUp() {
        supplierId = UUID.randomUUID();

        supplier = new Supplier();
        supplier.setSupplierId(supplierId);
        supplier.setSupplierName("Local Travel");
        supplier.setContactName("Nguyen Van A");
        supplier.setStatus(SupplierStatus.INACTIVE);
        supplier.setVerificationStatus(SupplierVerificationStatus.PENDING);
    }

    @Test
    void list_returnsAllSuppliers() {
        when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(List.of(supplierId));
        when(supplierRepository.findAllById(List.of(supplierId))).thenReturn(List.of(supplier));

        List<Supplier> result = supplierService.list();

        assertEquals(1, result.size());
        verify(supplierRepository).findAllById(List.of(supplierId));
    }

    @Test
    void detail_existingSupplier_returnsSupplier() {
        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));

        assertSame(supplier, supplierService.detail(supplierId));
    }

    @Test
    void detail_missingSupplier_throwsException() {
        when(supplierRepository.findById(supplierId)).thenReturn(Optional.empty());

        assertThrows(EntityNotFoundException.class, () -> supplierService.detail(supplierId));
    }

    @Test
    void detail_nullId_throwsException() {
        assertThrows(IllegalArgumentException.class, () -> supplierService.detail(null));
    }

    @Test
    void deleteUnused_supplierInUse_throwsException() {
        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));
        when(shoreExcursionRepository.existsBySupplier_SupplierId(supplierId)).thenReturn(true);
        lenient().when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class, () -> supplierService.deleteUnused(supplierId));
        assertEquals("SUPPLIER_IN_USE", ex.getCode());

        verify(supplierRepository, never()).delete(any(Supplier.class));
    }

    @Test
    void deleteUnused_supplierNotInUse_deletesSupplier() {
        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));
        when(shoreExcursionRepository.existsBySupplier_SupplierId(supplierId)).thenReturn(false);
        lenient().when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);

        supplierService.deleteUnused(supplierId);

        verify(supplierRepository).delete(supplier);
    }

    @Test
    void activate_unverifiedSupplier_throwsException() {
        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));

        assertThrows(IllegalStateException.class, () -> supplierService.activate(supplierId));

        verify(supplierRepository, never()).save(any(Supplier.class));
    }

    @Test
    void activate_verifiedSupplier_setsActiveStatus() {
        supplier.setVerificationStatus(SupplierVerificationStatus.VERIFIED);

        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));
        when(supplierRepository.save(supplier)).thenReturn(supplier);

        Supplier result = supplierService.activate(supplierId);

        assertEquals(SupplierStatus.ACTIVE, result.getStatus());
        verify(supplierRepository).save(supplier);
    }

    @Test
    void deactivate_activeSupplier_setsInactiveStatus() {
        supplier.setStatus(SupplierStatus.ACTIVE);

        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));
        when(supplierRepository.save(supplier)).thenReturn(supplier);

        Supplier result = supplierService.deactivate(supplierId);

        assertEquals(SupplierStatus.INACTIVE, result.getStatus());
    }

    @Test
    void validateSupplier_missingRequiredName_throwsException() {
        supplier.setSupplierName(" ");

        when(supplierRepository.findById(supplierId)).thenReturn(Optional.of(supplier));

        assertThrows(
                IllegalStateException.class, () -> supplierService.validateSupplier(supplierId));
    }
}
