package com.casms.historical;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Streaming/batch reader over staging schema casms_history_input (all baseline + 9 V3 overlay + 8 V4 workforce tables).
 */
@Component
@Profile("historical-import")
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
            throw new IllegalStateException("Staging schema casms_history_input not found. Load CASMS_Historical_Operations_2026_06_11_V4.sql first.");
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

    public List<Map<String, Object>> readTable(String tableName) {
        if (!tableName.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid staging table name: " + tableName);
        }
        return jdbc.queryForList("SELECT * FROM casms_history_input.\"" + tableName + "\"");
    }

    public List<Map<String, Object>> readV4WorkforceRequirements() {
        return readTable("v4_workforce_requirement");
    }

    public List<Map<String, Object>> readV4WorkforceOfferings() {
        return readTable("v4_workforce_offering");
    }

    public List<Map<String, Object>> readV4WorkforceCapacityPools() {
        return readTable("v4_workforce_capacity_pool");
    }

    public List<Map<String, Object>> readV4WorkforceOrders() {
        return readTable("v4_workforce_order");
    }

    public List<Map<String, Object>> readV4WorkforceCostSnapshots() {
        return readTable("v4_workforce_cost_snapshot");
    }

    public List<Map<String, Object>> readV4WorkforceHandovers() {
        return readTable("v4_workforce_handover");
    }

    public List<Map<String, Object>> readV4WorkforceSafetyEvidence() {
        return readTable("v4_workforce_safety_evidence");
    }

    public List<Map<String, Object>> readV4InternalStaffAssignments() {
        return readTable("v4_internal_staff_assignment");
    }
}
