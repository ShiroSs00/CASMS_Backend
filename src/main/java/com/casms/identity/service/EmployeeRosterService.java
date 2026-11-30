package com.casms.identity.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class EmployeeRosterService {
    private static final String ROSTER_QUERY = """
            SELECT employee_code, full_name, department, position, proposed_role, status
            FROM "OperationalSeedEmployee"
            WHERE employee_code LIKE 'MD-EMP-%'
            ORDER BY employee_code
            LIMIT ? OFFSET ?
            """;

    private static final RowMapper<RosterEntry> ROSTER_ROW = (rs, row) -> new RosterEntry(
            rs.getString("employee_code"),
            rs.getString("full_name"),
            rs.getString("department"),
            rs.getString("position"),
            rs.getString("proposed_role"),
            rs.getString("status"));

    private final JdbcTemplate jdbc;

    public record RosterEntry(
            String employeeCode,
            String fullName,
            String department,
            String position,
            String proposedRole,
            String status) {}

    @Transactional(readOnly = true)
    public List<RosterEntry> list(int page, int size) {
        long offset = (long) page * size;
        return jdbc.query(ROSTER_QUERY, ROSTER_ROW, size, offset);
    }
}
