package com.casms.identity.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

@ExtendWith(MockitoExtension.class)
class EmployeeRosterServiceTest {
    @Mock
    private JdbcTemplate jdbc;

    @InjectMocks
    private EmployeeRosterService service;

    @Test
    void listsOnlySeedRosterWithBoundPagination() {
        var expected = new EmployeeRosterService.RosterEntry(
                "MD-EMP-0001", "Synthetic Crew Member", "Dining", "Steward", "ONBOARD_STAFF", "DRAFT");
        when(jdbc.query(anyString(), any(RowMapper.class), eq(25), eq(50L))).thenReturn(List.of(expected));

        List<EmployeeRosterService.RosterEntry> result = service.list(2, 25);

        assertEquals(List.of(expected), result);
        verify(jdbc).query(
                argThat(sql -> sql.contains("\"OperationalSeedEmployee\"")
                        && sql.contains("employee_code LIKE 'MD-EMP-%'")
                        && sql.contains("LIMIT ? OFFSET ?")
                        && !sql.contains("proposed_email")),
                any(RowMapper.class), eq(25), eq(50L));
    }
}
