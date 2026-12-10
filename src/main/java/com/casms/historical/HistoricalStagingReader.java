package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Streaming/batch reader over staging schema casms_history_input (all baseline + 9 V3 overlay + 8 V4 workforce tables).
 */
@Component
@Profile({"historical-import", "historical-deploy"})
@RequiredArgsConstructor
public class HistoricalStagingReader {

    public static final List<String> V4_WORKFORCE_TABLES = List.of(
            "v4_workforce_requirement",
            "v4_workforce_offering",
            "v4_workforce_capacity_pool",
            "v4_workforce_order",
            "v4_workforce_cost_snapshot",
            "v4_workforce_handover",
            "v4_workforce_safety_evidence",
            "v4_internal_staff_assignment"
    );

    public static final List<String> V3_OVERLAY_TABLES = List.of(
            "v3_voyage_phase",
            "v3_voyage_requirement",
            "v3_booking_case",
            "v3_payment_channel",
            "v3_passenger_operation",
            "v3_demand",
            "v3_feedback",
            "v3_issue",
            "v3_scenario_target"
    );

    private final JdbcTemplate jdbc;

    public void assertStagingSchemaPresent() {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM information_schema.schemata WHERE schema_name='casms_history_input')",
                Boolean.class);
        if (!Boolean.TRUE.equals(exists)) {
            throw new IllegalStateException(
                    "Staging schema casms_history_input not found. Load CASMS_Historical_Operations_2026_06_11_V4_1.sql first.");
        }
        for (String table : V4_WORKFORCE_TABLES) {
            Boolean tblExists = jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema='casms_history_input' AND table_name=?)",
                    Boolean.class, table);
            if (!Boolean.TRUE.equals(tblExists)) {
                throw new IllegalStateException("Missing required V4 staging table: casms_history_input." + table);
            }
        }
    }

    public Map<String, Long> stagingTableCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        var tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema='casms_history_input' AND table_type='BASE TABLE'
                ORDER BY table_name
                """, String.class);
        for (String t : tables) {
            if ("import_journal".equals(t) || "import_checkpoint".equals(t)) continue;
            Long c = jdbc.queryForObject("SELECT COUNT(*) FROM casms_history_input.\"" + t + "\"", Long.class);
            counts.put(t, c == null ? 0L : c);
        }
        return counts;
    }

    /**
     * Canonical content digest over staging aggregates, voyage keys, monetary totals, and all 8 v4_* tables.
     */
    public String computeStagingContentDigest() {
        StringBuilder sb = new StringBuilder();
        stagingTableCounts().forEach((k, v) -> sb.append(k).append('=').append(v).append(';'));
        BigDecimal grossFare = jdbc.queryForObject(
                "SELECT COALESCE(SUM(expected_fare_gross_vnd), 0) FROM casms_history_input.booking WHERE target_status='CONFIRMED'",
                BigDecimal.class);
        BigDecimal onboardNet = jdbc.queryForObject(
                "SELECT COALESCE(SUM(signed_amount_vnd), 0) FROM casms_history_input.ledger",
                BigDecimal.class);
        sb.append("|fare=").append(grossFare).append("|onboard=").append(onboardNet);
        var voyages = jdbc.queryForList(
                "SELECT voyage_key, ship_id, departure_at, return_at, reserved_passengers, reserved_rooms FROM casms_history_input.voyage ORDER BY voyage_key");
        for (var v : voyages) {
            sb.append("|v:").append(v.get("voyage_key")).append(':').append(v.get("ship_id"))
                    .append(':').append(v.get("departure_at")).append(':').append(v.get("return_at"))
                    .append(':').append(v.get("reserved_passengers")).append(':').append(v.get("reserved_rooms"));
        }
        for (String tbl : V4_WORKFORCE_TABLES) {
            var rows = readTable(tbl);
            sb.append("|t:").append(tbl).append('=').append(rows.size());
            String keys = rows.stream()
                    .map(r -> r.values().stream().map(x -> x == null ? "" : x.toString()).collect(Collectors.joining(",")))
                    .sorted()
                    .collect(Collectors.joining(";"));
            sb.append(':').append(HistoricalImportJournal.sha256(keys));
        }
        return HistoricalImportJournal.sha256(sb.toString());
    }

    public List<Map<String, Object>> readTable(String tableName) {
        if (!tableName.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid staging table name: " + tableName);
        }
        return jdbc.queryForList("SELECT * FROM casms_history_input.\"" + tableName + "\"");
    }

    public List<Map<String, Object>> readVoyages() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.voyage ORDER BY departure_at, voyage_key");
    }

    public List<Map<String, Object>> readBookings() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.booking ORDER BY created_at, booking_key");
    }

    public List<Map<String, Object>> readRooms() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.room ORDER BY booking_key, room_key");
    }

    public List<Map<String, Object>> readPassengers() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.passenger ORDER BY booking_key, passenger_key");
    }

    public List<Map<String, Object>> readCustomerIdentities() {
        return readTable("customer_identity");
    }

    public List<Map<String, Object>> readCancelledParties() {
        return readTable("cancelled_party");
    }

    public List<Map<String, Object>> readOnboardAccounts() {
        return readTable("onboard_account");
    }

    public List<Map<String, Object>> readOnboardMembers() {
        return readTable("onboard_member");
    }

    public List<Map<String, Object>> readPayments() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.payment ORDER BY paid_at, payment_key");
    }

    public List<Map<String, Object>> readLedger() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.ledger ORDER BY event_at, ledger_key");
    }

    public List<Map<String, Object>> readSettlements() {
        return readTable("settlement");
    }

    public List<Map<String, Object>> readInvoiceExpectations() {
        return readTable("invoice_expectation");
    }

    public List<Map<String, Object>> readV4WorkforceRequirements() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_requirement ORDER BY requirement_key");
    }

    public List<Map<String, Object>> readV4WorkforceOfferings() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_offering ORDER BY offering_request_key");
    }

    public List<Map<String, Object>> readV4WorkforceCapacityPools() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_capacity_pool ORDER BY pool_request_key");
    }

    public List<Map<String, Object>> readV4WorkforceOrders() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_order ORDER BY order_set_key");
    }

    public List<Map<String, Object>> readV4WorkforceCostSnapshots() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_cost_snapshot ORDER BY cost_request_key");
    }

    public List<Map<String, Object>> readV4WorkforceHandovers() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_handover ORDER BY handover_request_key");
    }

    public List<Map<String, Object>> readV4WorkforceSafetyEvidence() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_workforce_safety_evidence ORDER BY evidence_request_key");
    }

    public List<Map<String, Object>> readV4InternalStaffAssignments() {
        return jdbc.queryForList("SELECT * FROM casms_history_input.v4_internal_staff_assignment ORDER BY staff_request_key");
    }
}
