package com.casms.coreiam;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class CatalogStore {
    enum Table {
        SUPPLIER("supplier"), CONTRACT("supplier_contract"), OFFERING("offering"),
        RATE("contract_offering"), PRODUCT("product"), MENU("supplier_menu"), TEAM("supplier_team");

        final String sqlName;

        Table(String name) {
            this.sqlName = "casms_core." + name;
        }
    }

    final JdbcTemplate jdbc;
    private final AccountDirectory accounts;

    CatalogStore(JdbcTemplate jdbc, AccountDirectory accounts) {
        this.jdbc = jdbc;
        this.accounts = accounts;
    }

    CorePrincipal authorize(CorePrincipal principal, HumanRole... roles) {
        if (principal == null) {
            throw error(HttpStatus.UNAUTHORIZED);
        }
        var account = accounts.byId(principal.id());
        if (account == null || !account.permitsLogin() || !account.principal().equals(principal)) {
            throw error(HttpStatus.UNAUTHORIZED);
        }
        for (HumanRole role : roles) {
            if (principal.role() == role) {
                return principal;
            }
        }
        throw error(HttpStatus.FORBIDDEN);
    }

    CorePrincipal lock(CorePrincipal principal, HumanRole... roles) {
        authorize(principal, roles);
        // V1 statement-level lock serializes the role/binding check with all catalog writes.
        if (jdbc.update("UPDATE casms_core.app_user SET auth_version = auth_version WHERE id = ?", principal.id()) != 1) {
            throw error(HttpStatus.UNAUTHORIZED);
        }
        return authorize(principal, roles);
    }

    UUID own(CorePrincipal principal) {
        return authorize(principal, HumanRole.SUPPLIER).supplierId();
    }

    UUID lockOwn(CorePrincipal principal) {
        return lock(principal, HumanRole.SUPPLIER).supplierId();
    }

    Map<String, Object> row(Table table, UUID id, UUID supplier) {
        return one("SELECT * FROM " + table.sqlName + " WHERE id = ? AND supplier_id = ?", id, supplier);
    }

    Map<String, Object> one(String sql, Object... args) {
        return jdbc.queryForList(sql, args).stream().findFirst().orElseThrow(() -> error(HttpStatus.NOT_FOUND));
    }

    Page list(Table table, UUID supplier, Map<String, String> query) {
        return page("*", table.sqlName, "supplier_id = ?", "name",
                query, supplier);
    }

    // QA-B: Include uppercase Vietnamese accented characters so translate(lower(col), ...) works identically under LC_CTYPE=C and C.utf8
    static final String VN_ACCENT_FROM = "àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ"
            + "ÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ";
    static final String VN_ACCENT_TO   = "aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyyd"
            + "aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyyd";

    static String normalizeSearchQuery(String raw) {
        if (raw == null) return "";
        return java.text.Normalizer.normalize(raw.strip(), java.text.Normalizer.Form.NFC);
    }

    static String foldVietnamese(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String lower = normalizeSearchQuery(raw).toLowerCase(java.util.Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            int idx = VN_ACCENT_FROM.indexOf(c);
            sb.append(idx >= 0 ? VN_ACCENT_TO.charAt(idx) : c);
        }
        return sb.toString();
    }

    static String accentFoldSqlExpr(String colExpr) {
        return "translate(lower(" + colExpr + "), '" + VN_ACCENT_FROM + "', '" + VN_ACCENT_TO + "')";
    }

    private static final java.util.Set<String> ALLOWED_SEARCH_COLUMNS = java.util.Set.of(
            "name", "code", "o.name", "o.code", "m.name", "m.code", "c.code", "r.status", "t.name",
            "d.code", "s.name", "manifest_sha256", "reason", "title", "username",
            "CAST(ship_area_id AS text)");

    Page page(String fields, String table, String where, String searchField,
              Map<String, String> query, Object... keys) {
        return pageOrdered(fields, table, where, List.of(searchField), "id", query, keys);
    }

    Page page(String fields, String table, String where, List<String> searchFields,
              Map<String, String> query, Object... keys) {
        return pageOrdered(fields, table, where, searchFields, "id", query, keys);
    }

    Page pageOrdered(String fields, String table, String where, String searchField, String orderBy,
                     Map<String, String> query, Object... keys) {
        return pageOrdered(fields, table, where, List.of(searchField), orderBy, query, keys);
    }

    Page pageOrdered(String fields, String table, String where, List<String> searchFields, String orderBy,
                     Map<String, String> query, Object... keys) {
        var extra = new HashSet<>(query.keySet());
        extra.removeAll(List.of("q", "page", "size"));
        if (!extra.isEmpty() || query.getOrDefault("q", "").length() > 100) {
            throw error(HttpStatus.BAD_REQUEST);
        }
        int pageNumber;
        int pageSize;
        try {
            pageNumber = Integer.parseInt(query.getOrDefault("page", "0"));
            pageSize = Integer.parseInt(query.getOrDefault("size", "20"));
        } catch (NumberFormatException ex) {
            throw error(HttpStatus.BAD_REQUEST);
        }
        if (pageNumber < 0 || pageSize < 1 || pageSize > 100) {
            throw error(HttpStatus.BAD_REQUEST);
        }
        String criteria = where;
        var parameters = new java.util.ArrayList<>(java.util.Arrays.asList(keys));
        String trimmedQuery = query.containsKey("q") ? normalizeSearchQuery(query.get("q")) : "";
        if (!trimmedQuery.isEmpty()) {
            var clauses = new java.util.ArrayList<String>(searchFields.size());
            for (String col : searchFields) {
                if (!ALLOWED_SEARCH_COLUMNS.contains(col)) {
                    throw new IllegalArgumentException("Unsupported search column: " + col);
                }
                clauses.add("strpos(" + accentFoldSqlExpr(col) + ", " + accentFoldSqlExpr("?") + ") > 0");
                parameters.add(trimmedQuery);
            }
            criteria += " AND (" + String.join(" OR ", clauses) + ")";
        }
        long count = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + criteria,
                Long.class, parameters.toArray());
        parameters.add(pageSize);
        parameters.add((long) pageNumber * pageSize);
        var items = jdbc.queryForList("SELECT " + fields + " FROM " + table + " WHERE " + criteria
                + " ORDER BY " + orderBy + " LIMIT ? OFFSET ?", parameters.toArray());
        return new Page(items, count, pageNumber, pageSize);
    }

    void changed(int rows) {
        if (rows != 1) {
            throw error(HttpStatus.CONFLICT, "REVISION_CONFLICT", "revision",
                    "Record was modified concurrently. Please reload and retry.");
        }
    }

    void revision(Map<String, Object> record, Long expected) {
        if (expected == null || expected < 0) {
            throw error(HttpStatus.BAD_REQUEST, "INVALID_REVISION", "revision",
                    "Revision must be a non-negative integer.");
        }
        if (((Number) record.get("revision")).longValue() != expected) {
            throw error(HttpStatus.CONFLICT, "REVISION_CONFLICT", "revision",
                    "Record revision does not match the latest state. Please reload and retry.");
        }
    }

    void state(Map<String, Object> record, String expected) {
        if (!expected.equals(record.get("status"))) {
            throw error(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "status",
                    "Operation requires status " + expected + ".");
        }
    }

    static ResponseStatusException error(HttpStatus status) {
        return new ResponseStatusException(status);
    }

    static CatalogRuleViolation error(HttpStatus status, String code) {
        return new CatalogRuleViolation(status, code, null, null, null);
    }

    static CatalogRuleViolation error(HttpStatus status, String code, String field) {
        return new CatalogRuleViolation(status, code, field, null, null);
    }

    static CatalogRuleViolation error(HttpStatus status, String code, String field, String message) {
        return new CatalogRuleViolation(status, code, field, message, null);
    }

    static CatalogRuleViolation error(HttpStatus status, String code, String field, String message,
                                      Map<String, Object> extra) {
        return new CatalogRuleViolation(status, code, field, message, extra);
    }

    record Page(List<Map<String, Object>> items, long total, int page, int size) {}
}

