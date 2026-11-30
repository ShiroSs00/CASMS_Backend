package com.casms.pos;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class PosInventoryService {
    private static final String INVENTORY_QUERY = """
            SELECT i.inventory_id, i.device_code, i.device_name, i.device_group, i.device_type,
                   c.category_code, i.permissions, i.status, i.terminal_id, i.data_origin
            FROM public."PosDeviceInventory" i
            LEFT JOIN public."ServiceCategory" c USING (service_category_id)
            ORDER BY i.device_code
            LIMIT ? OFFSET ?
            """;

    private static final RowMapper<InventoryItem> INVENTORY_ROW = (rs, row) -> {
        var sqlArray = rs.getArray("permissions");
        List<String> permissions = sqlArray == null
                ? List.of()
                : Arrays.asList((String[]) sqlArray.getArray());
        return new InventoryItem(
                rs.getObject("inventory_id", UUID.class),
                rs.getString("device_code"),
                rs.getString("device_name"),
                rs.getString("device_group"),
                rs.getString("device_type"),
                rs.getString("category_code"),
                permissions,
                rs.getString("status"),
                rs.getObject("terminal_id", UUID.class),
                rs.getString("data_origin"));
    };

    private final JdbcTemplate jdbc;

    public record InventoryItem(
            UUID inventoryId,
            String deviceCode,
            String deviceName,
            String deviceGroup,
            String deviceType,
            String serviceCategoryCode,
            List<String> permissions,
            String status,
            UUID terminalId,
            String dataOrigin) {}

    @Transactional(readOnly = true)
    public List<InventoryItem> list(int page, int size) {
        return jdbc.query(INVENTORY_QUERY, INVENTORY_ROW, size, (long) page * size);
    }
}
