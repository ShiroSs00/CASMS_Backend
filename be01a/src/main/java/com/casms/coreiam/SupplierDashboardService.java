package com.casms.coreiam;

import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.FleetDtos.*;
import static com.casms.coreiam.HumanRole.ACTIVITY_SERVICE_MANAGER;

@Service
class SupplierDashboardService {
    private static final String COUNTS = """
            s.id, (SELECT count(*) FROM casms_core.product p WHERE p.supplier_id = s.id) AS product_count,
            (SELECT count(*) FROM casms_core.offering o WHERE o.supplier_id = s.id) AS offering_count,
            (SELECT count(*) FROM casms_core.supplier_menu m WHERE m.supplier_id = s.id) AS menu_count
            """;
    private final CatalogStore store;

    SupplierDashboardService(CatalogStore store) {
        this.store = store;
    }

    @Transactional(readOnly = true)
    SupplierDashboard own(CorePrincipal actor) {
        UUID supplier = store.own(actor);
        return dashboard(store.one("SELECT " + COUNTS + " FROM casms_core.supplier s WHERE s.id = ?", supplier));
    }

    @Transactional(readOnly = true)
    DashboardAggregate aggregate(CorePrincipal actor, Map<String, String> filters) {
        store.authorize(actor, ACTIVITY_SERVICE_MANAGER);
        var totals = store.one("""
                SELECT (SELECT count(*) FROM casms_core.supplier) AS supplier_count,
                    (SELECT count(*) FROM casms_core.product) AS product_count,
                    (SELECT count(*) FROM casms_core.offering WHERE supplier_id IS NOT NULL) AS offering_count,
                    (SELECT count(*) FROM casms_core.supplier_menu) AS menu_count
                """);
        var page = store.page(COUNTS, "casms_core.supplier s", "true", "s.name", filters);
        return new DashboardAggregate(count(totals, "supplier_count"), count(totals, "product_count"),
                count(totals, "offering_count"), count(totals, "menu_count"),
                page.items().stream().map(this::dashboard).toList());
    }

    private SupplierDashboard dashboard(Map<String, Object> row) {
        return new SupplierDashboard(uuid(row, "id"), count(row, "product_count"),
                count(row, "offering_count"), count(row, "menu_count"));
    }
}

