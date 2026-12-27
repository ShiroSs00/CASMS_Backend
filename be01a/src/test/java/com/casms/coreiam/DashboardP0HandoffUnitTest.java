package com.casms.coreiam;

import static com.casms.coreiam.HumanRole.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class DashboardP0HandoffUnitTest {
    private JdbcTemplate jdbc;
    private CatalogStore store;
    private BookingClock clock;
    private BookingPaymentService bookingPaymentService;
    private ReportingSettlementService service;
    private CorePrincipal ops;
    private CorePrincipal finance;

    private AccountDirectory accounts;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        accounts = mock(AccountDirectory.class);
        store = new CatalogStore(jdbc, accounts);
        clock = new BookingClock();
        clock.setFixed(Instant.parse("2026-12-27T03:00:00Z"));
        bookingPaymentService = mock(BookingPaymentService.class);
        when(bookingPaymentService.isPaymentInfrastructureReady()).thenReturn(true);
        service = new ReportingSettlementService(store, clock, bookingPaymentService);
        ops = registerActive("operations", OPERATIONS_MANAGER);
        finance = registerActive("finance", FINANCE_OFFICER);
    }

    private CorePrincipal registerActive(String username, HumanRole role) {
        CorePrincipal p = new CorePrincipal(UUID.randomUUID(), username, role, 1L, null);
        AccountDirectory.Account rec = new AccountDirectory.Account(
                p.id(), p.username(), "hash", p.role(), "ACTIVE", p.authVersion(), null, false, null, null);
        when(accounts.byId(p.id())).thenReturn(rec);
        return p;
    }

    @Test
    void p01_operationsWindowValidationRejectsIncompleteInvertedEqualOrMixedParams() {
        Instant w1 = Instant.parse("2026-12-26T17:00:00Z");
        Instant w2 = Instant.parse("2026-12-27T17:00:00Z");

        // Missing windowToExclusive
        assertThatThrownBy(() -> service.operationsDashboard(ops, null, null, w1, null, null, null, null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");
        // Missing windowFrom
        assertThatThrownBy(() -> service.operationsDashboard(ops, null, null, null, w2, null, null, null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");
        // Equal endpoints
        assertThatThrownBy(() -> service.operationsDashboard(ops, null, null, w1, w1, null, null, null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");
        // Inverted endpoints
        assertThatThrownBy(() -> service.operationsDashboard(ops, null, null, w2, w1, null, null, null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");
        // Mixing legacy from/to with windowFrom/windowToExclusive
        assertThatThrownBy(() -> service.operationsDashboard(ops, LocalDate.of(2026, 12, 27), null, w1, w2, null, null, null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");
    }

    @Test
    void p01_and_p02_operationsWindowUsesOverlapPredicateConstantQueryCountAndEnrichesFields() {
        UUID shipId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID asmId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        UUID c1 = UUID.randomUUID(); // APPROVED, OPEN, transactionReady=true
        UUID c2 = UUID.randomUUID(); // APPROVED, OPEN, NO feasible package -> transactionReady=false

        Instant wFrom = Instant.parse("2026-12-26T17:00:00Z");
        Instant wToEx = Instant.parse("2026-12-27T17:00:00Z");

        List<Map<String, Object>> cruiseRows = List.of(
                cruiseRow(c1, "OV-261", "Ha Long 3D2N", "APPROVED", "OPEN",
                        Instant.parse("2026-12-26T02:00:00Z"), Instant.parse("2026-12-28T04:00:00Z"),
                        Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-28T00:00:00Z"),
                        100, shipId, "OCV-01", "Hải Vân"),
                cruiseRow(c2, "OV-281", "Lan Ha 2D1N", "APPROVED", "OPEN",
                        Instant.parse("2026-12-27T02:00:00Z"), Instant.parse("2026-12-28T04:00:00Z"),
                        Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-28T00:00:00Z"),
                        80, shipId, "OCV-01", "Hải Vân")
        );

        when(jdbc.queryForList(contains("FROM casms_core.cruise c"), any(Object[].class))).thenReturn(cruiseRows);
        when(jdbc.queryForList(contains("FROM casms_core.cruise_manager cm"), any(Object[].class))).thenReturn(List.of(
                Map.of("cruise_id", c1, "assignment_type", "CRUISE_MANAGER", "manager_user_id", ownerId, "username", "cruise.north", "user_status", "ACTIVE", "user_role", "CRUISE_MANAGER"),
                Map.of("cruise_id", c1, "assignment_type", "ACTIVITY_SERVICE_MANAGER", "manager_user_id", asmId, "username", "service.north", "user_status", "ACTIVE", "user_role", "ACTIVITY_SERVICE_MANAGER"),
                Map.of("cruise_id", c1, "assignment_type", "STAFF_MANAGER", "manager_user_id", staffId, "username", "staff.north", "user_status", "ACTIVE", "user_role", "STAFF_MANAGER"),
                Map.of("cruise_id", c2, "assignment_type", "CRUISE_MANAGER", "manager_user_id", ownerId, "username", "cruise.north", "user_status", "ACTIVE", "user_role", "CRUISE_MANAGER"),
                Map.of("cruise_id", c2, "assignment_type", "ACTIVITY_SERVICE_MANAGER", "manager_user_id", asmId, "username", "service.north", "user_status", "ACTIVE", "user_role", "ACTIVITY_SERVICE_MANAGER")
        ));
        when(jdbc.queryForList(contains("FROM casms_core.ship_inspection"), any(Object[].class))).thenReturn(List.of(
                Map.of("cruise_id", c1, "status", "READY"),
                Map.of("cruise_id", c2, "status", "IN_PROGRESS")
        ));
        when(jdbc.queryForList(contains("FROM casms_core.offline_event_inbox"), any(Object[].class))).thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM casms_core.cruise_cabin cc"), any(Object[].class))).thenReturn(List.of(
                Map.of("cruise_id", c1, "total_types", 2, "priced_types", 2, "total_cabin_cap", 120, "min_avail_occ", 1),
                Map.of("cruise_id", c2, "total_types", 2, "priced_types", 2, "total_cabin_cap", 100, "min_avail_occ", 1)
        ));
        when(jdbc.queryForList(contains("FROM casms_core.cruise_team"), any(Object[].class))).thenReturn(List.of(
                Map.of("cruise_id", c1, "cnt", 2),
                Map.of("cruise_id", c2, "cnt", 2)
        ));
        when(jdbc.queryForList(contains("FROM casms_core.cruise_port"), any(Object[].class))).thenReturn(List.of(
                Map.of("cruise_id", c1, "cnt", 3),
                Map.of("cruise_id", c2, "cnt", 2)
        ));
        when(jdbc.queryForList(contains("sum(passenger_count)"), any(Object[].class))).thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM casms_core.cruise_review_event"), any(Object[].class))).thenReturn(List.of());
        UUID pkg1 = UUID.randomUUID();
        UUID pkg2 = UUID.randomUUID();
        // Both c1 & c2 have active packages, but c2's shared offering has 0 remaining capacity -> NO_FEASIBLE_SERVICE_PACKAGE
        when(jdbc.queryForList(contains("SELECT id, cruise_id FROM casms_core.service_package"), any(Object[].class))).thenReturn(List.of(
                Map.of("id", pkg1, "cruise_id", c1),
                Map.of("id", pkg2, "cruise_id", c2)
        ));
        when(jdbc.queryForList(contains("FROM casms_core.service_package sp"), any(Object[].class))).thenReturn(List.of(
                Map.of("pkg_id", pkg2, "min_rem", 0)
        ));

        var res = service.operationsDashboard(ops, null, null, wFrom, wToEx, null, null, null, null, null);

        assertThat(res.meta().dateBasis()).isEqualTo("SCHEDULE_WINDOW_OVERLAP");
        assertThat(res.meta().metricSemantics()).isEqualTo("OVERLAPPING_SCHEDULE_WINDOW");
        assertThat(res.openSaleCount()).isEqualTo(2);
        assertThat(res.sellableTransactionReadyCount()).isEqualTo(1);
        assertThat(res.openSaleNotTransactionReadyCount()).isEqualTo(1);

        var item1 = res.cruises().get(0);
        assertThat(item1.code()).isEqualTo("OV-261");
        assertThat(item1.shipName()).isEqualTo("Hải Vân");
        assertThat(item1.planningOwnerName()).isEqualTo("cruise.north");
        assertThat(item1.asmName()).isEqualTo("service.north");
        assertThat(item1.staffManagerName()).isEqualTo("staff.north");
        assertThat(item1.saleState()).isEqualTo("OPEN");
        assertThat(item1.sellable()).isTrue();
        assertThat(item1.transactionReady()).isTrue();
        assertThat(item1.transactionNotReadyReason()).isNull();

        var item2 = res.cruises().get(1);
        assertThat(item2.code()).isEqualTo("OV-281");
        assertThat(item2.saleControl()).isEqualTo("OPEN");
        assertThat(item2.sellable()).isTrue();
        assertThat(item2.transactionReady()).isFalse();
        assertThat(item2.transactionNotReadyReason()).isEqualTo("NO_FEASIBLE_SERVICE_PACKAGE");

        // Verify overlap predicate was sent in SQL & total JDBC query count is O(1) = 11 (constant for N cruises)
        verify(jdbc, times(1)).queryForList(
                argThat((String s) -> s.contains("c.departure_at < ? AND c.return_at > ?")),
                any(Object[].class));
        assertThat(mockingDetails(jdbc).getInvocations().stream()
                .filter(inv -> "queryForList".equals(inv.getMethod().getName())).count()).isEqualTo(11L);
    }

    @Test
    void p02_operationsDashboardExecutesConstant11SqlQueriesFor1Vs20Cruises() {
        Instant wFrom = Instant.parse("2026-12-26T17:00:00Z");
        Instant wToEx = Instant.parse("2026-12-27T17:00:00Z");
        UUID shipId = UUID.randomUUID();

        // Measure SQL count for 1 cruise
        when(jdbc.queryForList(contains("FROM casms_core.cruise c"), any(Object[].class)))
                .thenReturn(List.of(cruiseRow(UUID.randomUUID(), "OV-01", "Cruise 1", "APPROVED", "OPEN",
                        Instant.parse("2026-12-26T02:00:00Z"), Instant.parse("2026-12-28T04:00:00Z"),
                        Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-28T00:00:00Z"),
                        80, shipId, "OCV-01", "Hải Vân")));
        service.operationsDashboard(ops, null, null, wFrom, wToEx, null, null, null, null, null);
        long sqlCountFor1 = mockingDetails(jdbc).getInvocations().stream()
                .filter(inv -> "queryForList".equals(inv.getMethod().getName())).count();

        // Reset invocations and measure SQL count for 20 cruises
        clearInvocations(jdbc);
        List<Map<String, Object>> twenty = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            twenty.add(cruiseRow(UUID.randomUUID(), "OV-" + i, "Cruise " + i, "APPROVED", "OPEN",
                    Instant.parse("2026-12-26T02:00:00Z"), Instant.parse("2026-12-28T04:00:00Z"),
                    Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-28T00:00:00Z"),
                    80, shipId, "OCV-01", "Hải Vân"));
        }
        when(jdbc.queryForList(contains("FROM casms_core.cruise c"), any(Object[].class))).thenReturn(twenty);
        var res20 = service.operationsDashboard(ops, null, null, wFrom, wToEx, null, null, null, null, null);
        long sqlCountFor20 = mockingDetails(jdbc).getInvocations().stream()
                .filter(inv -> "queryForList".equals(inv.getMethod().getName())).count();

        assertThat(res20.cruises()).hasSize(20);
        assertThat(sqlCountFor1).isEqualTo(11L);
        assertThat(sqlCountFor20).isEqualTo(11L);
    }

    @Test
    void p03_financeReconciliationsValidatesParamsEnforcesRbacAndReportsIgnoredFilters() {
        CorePrincipal nonFinance = registerActive("ops2", OPERATIONS_MANAGER);
        assertThatThrownBy(() -> service.financeReconciliations(nonFinance, null, null, null, null, null, null, null, 0, 20))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");

        assertThatThrownBy(() -> service.financeReconciliations(finance, "invalidMetric", null, null, null, null, null, null, 0, 20))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");

        assertThatThrownBy(() -> service.financeReconciliations(finance, "unallocatedReceiptsVnd",
                LocalDate.of(2026, 12, 26), LocalDate.of(2026, 12, 21), null, null, null, null, 0, 20))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("400");

        UUID recId = UUID.randomUUID();
        UUID evId = UUID.randomUUID();
        UUID shipFilter = UUID.randomUUID();
        when(jdbc.queryForList(contains("SELECT count(*) AS cnt"), any(Object[].class)))
                .thenReturn(List.of(Map.of("cnt", 2L, "total_contrib", 2_500_000L)));
        Map<String, Object> row1 = new HashMap<>();
        row1.put("id", recId);
        row1.put("provider_event_id", evId);
        row1.put("external_event_id", "SEPAY-1001");
        row1.put("created_at", Timestamp.from(Instant.parse("2026-12-24T05:00:00Z")));
        row1.put("exception_type", "OVERPAID");
        row1.put("status", "OPEN");
        row1.put("received_amount_vnd", 1_500_000L);
        row1.put("expected_amount_vnd", 1_000_000L);
        row1.put("contribution_vnd", 500_000L);
        row1.put("refund_required", true);
        row1.put("booking_id", null);
        row1.put("booking_code", null);
        row1.put("cruise_id", null);
        row1.put("cruise_code", null);
        row1.put("ship_id", null);
        row1.put("ship_name", null);
        row1.put("resolution_note", null);
        row1.put("resolved_at", null);
        when(jdbc.queryForList(contains("SELECT pr.id, pr.provider_event_id"), any(Object[].class)))
                .thenReturn(List.of(row1));

        var page = service.financeReconciliations(finance, "unallocatedReceiptsVnd",
                LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 26), "PLANNED_DEPARTURE",
                null, shipFilter, "APPROVED", 0, 1);

        assertThat(page.metric()).isEqualTo("unallocatedReceiptsVnd");
        assertThat(page.appliedScope()).isEqualTo("SYSTEM_WIDE_BY_RECONCILIATION_CREATED_AT");
        assertThat(page.appliedFilters()).containsExactly("from", "to");
        assertThat(page.ignoredFilters()).containsExactly("shipId", "status", "dateBasis");
        assertThat(page.totalElements()).isEqualTo(2L);
        assertThat(page.totalContributionVnd()).isEqualTo(2_500_000L);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).contributionVnd()).isEqualTo(500_000L);
        verify(jdbc, atLeastOnce()).queryForList(
                argThat((String s) -> s.contains(" WHERE pr.exception_type IN ") && !s.contains("WHEREpr.")),
                any(Object[].class));
    }

    private static Map<String, Object> cruiseRow(UUID id, String code, String title, String status, String saleControl,
                                                 Instant dep, Instant ret, Instant saleOpen, Instant saleClose,
                                                 int maxPax, UUID shipId, String shipCode, String shipName) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", id);
        m.put("code", code);
        m.put("title", title);
        m.put("status", status);
        m.put("sale_control", saleControl);
        m.put("departure_at", Timestamp.from(dep));
        m.put("return_at", Timestamp.from(ret));
        m.put("sale_open_at", Timestamp.from(saleOpen));
        m.put("sale_close_at", Timestamp.from(saleClose));
        m.put("max_passengers", maxPax);
        m.put("ship_id", shipId);
        m.put("ship_code", shipCode);
        m.put("ship_name", shipName);
        m.put("ship_status", "ACTIVE");
        m.put("ship_operating_capacity", Math.max(maxPax, 120));
        m.put("has_active_ship_mgr", true);
        return m;
    }
}
