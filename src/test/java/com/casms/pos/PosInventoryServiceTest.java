package com.casms.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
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
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class PosInventoryServiceTest {
    @Mock
    private JdbcTemplate jdbc;

    @InjectMocks
    private PosInventoryService service;

    @Test
    void listsInventoryWithoutExposingCredentialsAndUsesBoundPagination() {
        var expected = new PosInventoryService.InventoryItem(
                UUID.randomUUID(), "OP-POS-DINING-01", "POS DINING 01", "DINING", "HANDHELD",
                "MD-DINING", List.of("SERVICE_READ", "SERVICE_SALE"), "READY_UNASSIGNED", null,
                "SYNTHETIC_INVENTORY");
        when(jdbc.query(any(String.class), any(RowMapper.class), eq(10), eq(20L))).thenReturn(List.of(expected));

        List<PosInventoryService.InventoryItem> result = service.list(2, 10);

        assertEquals(List.of(expected), result);
        verify(jdbc).query(
                argThat(sql -> sql.contains("\"PosDeviceInventory\"")
                        && sql.contains("LIMIT ? OFFSET ?")
                        && !sql.toLowerCase().contains("password")
                        && !sql.toLowerCase().contains("secret")),
                any(RowMapper.class), eq(10), eq(20L));
    }
}
