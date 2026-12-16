package com.casms.coreiam;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class AccountDirectory {
    private static final String ACCOUNT = """
            SELECT u.id, u.username, u.password_hash, u.role, u.status, u.auth_version,
                   u.normalized_phone, u.phone_verified,
                   b.supplier_id, s.status AS supplier_status
            FROM casms_core.app_user u
            LEFT JOIN casms_core.supplier_account b ON b.user_id = u.id
            LEFT JOIN casms_core.supplier s ON s.id = b.supplier_id
            """;

    private final JdbcTemplate jdbc;

    AccountDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Account byName(String name) {
        return find(" WHERE lower(u.username) = lower(?)", name);
    }

    Account byNormalizedPhone(String normalizedPhone) {
        return find(" WHERE u.normalized_phone = ?", normalizedPhone);
    }

    Account byId(UUID id) {
        return find(" WHERE u.id = ?", id);
    }

    private Account find(String clause, Object key) {
        return jdbc.query(ACCOUNT + clause, (rs, row) -> new Account(
                rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("password_hash"),
                HumanRole.valueOf(rs.getString("role")), rs.getString("status"), rs.getLong("auth_version"),
                rs.getString("normalized_phone"), rs.getBoolean("phone_verified"),
                rs.getObject("supplier_id", UUID.class), rs.getString("supplier_status")), key)
                .stream().findFirst().orElse(null);
    }

    record Account(UUID id, String username, String passwordHash, HumanRole role, String status,
                   long authVersion, String normalizedPhone, boolean phoneVerified,
                   UUID supplierId, String supplierStatus) {
        boolean permitsLogin() {
            return "ACTIVE".equals(status) && (role != HumanRole.SUPPLIER
                    || supplierId != null && "ACTIVE".equals(supplierStatus));
        }

        CorePrincipal principal() {
            return new CorePrincipal(id, username, role, authVersion, supplierId);
        }
    }
}

