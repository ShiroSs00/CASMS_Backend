package com.casms.coreiam;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class P03TestTemplateHelper {
    record TemplateRef(UUID templateId, UUID templateVersionId, UUID portId) {}

    static TemplateRef seedSingleStopTemplate(JdbcTemplate jdbc) {
        var opsList = jdbc.queryForList(
                "SELECT id FROM casms_core.app_user WHERE role = 'OPERATIONS_MANAGER' AND status = 'ACTIVE' LIMIT 1",
                UUID.class);
        UUID actorId;
        if (!opsList.isEmpty()) {
            actorId = opsList.getFirst();
        } else {
            actorId = UUID.randomUUID();
            String suf = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
            jdbc.update("""
                    INSERT INTO casms_core.app_user(id, username, password_hash, status, role)
                    VALUES (?, ?, '$2a$10$7EqJtq98hPqEX7fNZaFWoOHi6M5X0J5E7k4F1a9i9Q7Q8m6N8v4eK', 'ACTIVE', 'OPERATIONS_MANAGER')
                    """, actorId, "p03_tpl_ops_" + suf);
        }
        return seedSingleStopTemplate(jdbc, actorId);
    }

    static TemplateRef seedSingleStopTemplate(JdbcTemplate jdbc, UUID actorId) {
        UUID portId = UUID.randomUUID();
        String suf = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO casms_core.port(id, code, name, country_code, shore_access_confirmed, status, created_by)
                VALUES (?, ?, ?, 'VN', true, 'ACTIVE', ?)
                """, portId, "TPT" + suf, "Template Port " + suf, actorId);
        return seedSingleStopTemplateForPort(jdbc, actorId, portId);
    }

    static TemplateRef seedSingleStopTemplateForPort(JdbcTemplate jdbc, UUID actorId, UUID portId) {
        UUID tplId = UUID.randomUUID();
        UUID verId = UUID.randomUUID();
        String suf = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO casms_core.cruise_template(id, code, name, duration_days, status, created_by, updated_by)
                VALUES (?, ?, ?, 3, 'ACTIVE', ?, ?)
                """, tplId, "TPL-" + suf, "Template " + suf, actorId, actorId);
        String stopsJson = "[{\"seq\":1,\"portId\":\"" + portId
                + "\",\"arrivalOffsetMinutes\":0,\"departureOffsetMinutes\":240,"
                + "\"disembarkPrepMinutes\":30,\"allAboardBufferMinutes\":30,\"shipPortFeeVnd\":1000000}]";
        jdbc.update("""
                INSERT INTO casms_core.cruise_template_version(
                    id, template_id, version, duration_days, duration_nights,
                    stops_json, legs_json, standard_regulation_ids, status, source_reference, created_by)
                VALUES (?, ?, 1, 3, 2, CAST(? AS jsonb), '[]'::jsonb, '[]'::jsonb, 'ACTIVE', 'P03 fixture', ?)
                """, verId, tplId, stopsJson, actorId);
        return new TemplateRef(tplId, verId, portId);
    }

    private P03TestTemplateHelper() {}
}
