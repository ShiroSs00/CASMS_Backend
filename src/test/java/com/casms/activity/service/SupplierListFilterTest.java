package com.casms.activity.service;

import com.casms.activity.controller.SupplierController;
import com.casms.activity.entity.Supplier;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SupplierListFilterTest {

    private SupplierRepository supplierRepository;
    private JdbcTemplate jdbc;
    private SupplierService supplierService;

    @BeforeEach
    void setUp() {
        supplierRepository = mock(SupplierRepository.class);
        jdbc = mock(JdbcTemplate.class);
        supplierService = new SupplierService(
                supplierRepository,
                mock(ShoreExcursionRepository.class),
                jdbc);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Default SupplierService.list() filters strictly by EXTERNAL_SUPPLIER (excludes internal/simulation/unresolved)")
    void defaultListUsesExternalSupplierPredicate() {
        UUID id1 = UUID.randomUUID();
        Supplier s1 = new Supplier();
        s1.setSupplierId(id1);
        s1.setSupplierName("Destination Asia");

        when(jdbc.queryForList(
                argThat((String sql) -> sql != null
                        && sql.contains("UNRESOLVED_SOURCE")
                        && sql.contains("INTERNAL_SHIP")
                        && sql.contains("INTERNAL_FLEET")
                        && sql.contains("CASMS_SIMULATION_ONLY")
                        && sql.contains("SupplierInternalShip")),
                eq(UUID.class)))
                .thenReturn(List.of(id1));
        when(supplierRepository.findAllById(List.of(id1))).thenReturn(List.of(s1));

        List<Supplier> result = supplierService.list();
        assertEquals(1, result.size());
        assertEquals("Destination Asia", result.getFirst().getSupplierName());
        verify(supplierRepository, never()).findAll();
    }

    @Test
    @DisplayName("Explicit supplierType filter returns requested internal/unresolved group; includeInternal=true returns all")
    void explicitFilterAndIncludeInternal() {
        UUID internalId = UUID.randomUUID();
        Supplier internal = new Supplier();
        internal.setSupplierId(internalId);
        internal.setSupplierName("Tàu nội bộ – CenLaVi (SH-1359)");

        when(jdbc.queryForList(contains("UPPER(COALESCE(s.supplier_type, '')) = ?"), eq(UUID.class), eq("INTERNAL_SHIP")))
                .thenReturn(List.of(internalId));
        when(supplierRepository.findAllById(List.of(internalId))).thenReturn(List.of(internal));

        List<Supplier> internalRes = supplierService.list("internal_ship", false);
        assertEquals(1, internalRes.size());
        assertEquals(internalId, internalRes.getFirst().getSupplierId());

        when(supplierRepository.findAll()).thenReturn(List.of(internal));
        List<Supplier> allRes = supplierService.list(null, true);
        assertEquals(1, allRes.size());
        verify(supplierRepository).findAll();
    }

    @Test
    @DisplayName("Finance-only scope in SupplierController.list ignores includeInternal/supplierType and returns only insurance-eligible")
    void financeOnlyScopeIgnoresInternalFilters() {
        SupplierService mockSvc = mock(SupplierService.class);
        SupplierController controller = new SupplierController(mockSvc);

        CasmsPrincipal fin = mock(CasmsPrincipal.class);
        when(fin.hasRole(Role.FINANCE_OFFICER)).thenReturn(true);
        when(fin.hasRole(Role.OPERATIONS_MANAGER)).thenReturn(false);
        when(fin.hasRole(Role.ADMIN)).thenReturn(false);
        when(fin.hasRole(Role.CRUISE_MANAGER)).thenReturn(false);
        when(fin.hasRole(Role.ACTIVITY_SERVICE_MANAGER)).thenReturn(false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(fin, null, List.of()));

        when(mockSvc.listInsuranceEligible()).thenReturn(List.of());
        var resp = controller.list("INTERNAL_SHIP", true);
        assertEquals(200, resp.getStatusCode().value());
        verify(mockSvc).listInsuranceEligible();
        verify(mockSvc, never()).list(any(), anyBoolean());
    }
}
