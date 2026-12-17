package com.casms.coreiam;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.flywaydb.core.api.Location;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * BE-FINAL-02 (BEF01-P0-03): Profile-aware PostgreSQL 17 & Flyway isolation guard.
 * - Default/test profiles enforce strict disposable loopback PostgreSQL targets.
 * - Staging/production profiles support dedicated authorized remote PostgreSQL 17 targets
 *   with authenticated TLS (sslmode=verify-full|verify-ca), strict casms_be01a_* database identity,
 *   canonical casms_be01a_ddl / casms_be01a_runtime role separation, and legacy-DB rejection.
 */
@Configuration(proxyBeanMethods = false)
class IsolatedFlywayConfiguration {
    private static final Pattern DB_NAME_PATTERN = Pattern.compile("casms_be01a_[a-z0-9_]{1,48}");
    private static final Pattern JDBC_PG_PATTERN = Pattern.compile(
            "^jdbc:postgresql://([a-zA-Z0-9._-]+)(?::([0-9]{1,5}))?/([a-zA-Z0-9_]+)(?:\\?(.*))?$");

    record ParsedJdbcUrl(String host, int port, String database, Map<String, String> params) {}

    @Bean
    FlywayMigrationStrategy isolatedMigration(
            Environment env,
            DataSource runtime,
            @Value("${spring.datasource.url}") String expectedUrl,
            @Value("${spring.flyway.url:}") String migrationUrl,
            @Value("${spring.datasource.hikari.jdbc-url:}") String poolUrl,
            @Value("${coreiam.database-name}") String expectedDatabase,
            @Value("${coreiam.database.allow-local-docker-network:false}") boolean allowLocalDockerNetwork) {
        List<String> profiles = Arrays.stream(env.getActiveProfiles())
                .map(p -> p.toLowerCase(Locale.ROOT))
                .toList();
        boolean isProd = profiles.contains("prod") || profiles.contains("production");
        boolean isStaging = profiles.contains("staging");
        boolean isRemoteProfile = isProd || isStaging;

        ParsedJdbcUrl parsedExpected = validateConfiguredUrls(
                expectedUrl, migrationUrl, poolUrl, expectedDatabase, isProd, isRemoteProfile, allowLocalDockerNetwork);

        return flyway -> {
            var configuration = flyway.getConfiguration();
            if (!"public".equals(configuration.getDefaultSchema())
                    || !Arrays.equals(new String[] {"public"}, configuration.getSchemas())
                    || !"flyway_schema_history".equals(configuration.getTable())
                    || configuration.isBaselineOnMigrate()
                    || !configuration.isCleanDisabled()
                    || !configuration.isValidateOnMigrate()
                    || !Arrays.equals(new String[] {"classpath:db/core-migration"},
                            Arrays.stream(configuration.getLocations()).map(Location::getDescriptor).toArray(String[]::new))) {
                throw new IllegalStateException("Unexpected BE01A Flyway configuration");
            }
            try (Connection runtimeConnection = runtime.getConnection();
                    Connection migrationConnection = configuration.getDataSource().getConnection()) {
                verifyIdentity(runtimeConnection, parsedExpected, expectedDatabase);
                verifyIdentity(migrationConnection, parsedExpected, expectedDatabase);
                if (!"casms_be01a_runtime".equals(runtimeConnection.getMetaData().getUserName())
                        || !"casms_be01a_ddl".equals(migrationConnection.getMetaData().getUserName())) {
                    throw new IllegalStateException("BE01A requires distinct runtime and migration login roles");
                }
                verifyRuntimePrivilegeSeparation(runtimeConnection);
                boolean requireVerifiedTls = requiresAuthenticatedTls(
                        parsedExpected.host(), isProd, isRemoteProfile, allowLocalDockerNetwork);
                if (requireVerifiedTls) {
                    verifyActiveTlsEncryption(runtimeConnection);
                    verifyActiveTlsEncryption(migrationConnection);
                }
                verifyDatabaseObjects(migrationConnection);
                verifyCompatibleFlywayHistory(migrationConnection);
            } catch (SQLException ex) {
                throw new IllegalStateException("Unable to verify BE01A PostgreSQL connection", ex);
            }
            flyway.migrate();
        };
    }

    static ParsedJdbcUrl validateConfiguredUrls(
            String expectedUrl,
            String migrationUrl,
            String poolUrl,
            String expectedDatabase,
            boolean isProd,
            boolean isRemoteProfile,
            boolean allowLocalDockerNetwork) {
        if (expectedDatabase == null || !DB_NAME_PATTERN.matcher(expectedDatabase).matches()) {
            throw new IllegalStateException("BE01A requires a dedicated casms_be01a_* PostgreSQL database name");
        }
        ParsedJdbcUrl parsed = parseJdbcUrl(expectedUrl);
        if (!expectedDatabase.equals(parsed.database())) {
            throw new IllegalStateException("BE01A JDBC URL database does not match coreiam.database-name");
        }
        if (migrationUrl != null && !migrationUrl.isBlank()) {
            ParsedJdbcUrl parsedMig = parseJdbcUrl(migrationUrl);
            if (!sameTarget(parsed, parsedMig)) {
                throw new IllegalStateException("BE01A migration and runtime JDBC URLs must target the same database");
            }
        }
        if (poolUrl != null && !poolUrl.isBlank()) {
            ParsedJdbcUrl parsedPool = parseJdbcUrl(poolUrl);
            if (!sameTarget(parsed, parsedPool)) {
                throw new IllegalStateException("BE01A Hikari pool and runtime JDBC URLs must target the same database");
            }
        }

        boolean loopback = isLoopbackHost(parsed.host());
        if (!isRemoteProfile && !loopback) {
            throw new IllegalStateException("BE01A requires the same named disposable PostgreSQL database on loopback");
        }
        if (requiresAuthenticatedTls(parsed.host(), isProd, isRemoteProfile, allowLocalDockerNetwork)) {
            String sslMode = parsed.params().getOrDefault("sslmode", "").toLowerCase(Locale.ROOT);
            if (!"verify-full".equals(sslMode) && !"verify-ca".equals(sslMode)) {
                throw new IllegalStateException(
                        "BE01A remote staging/production PostgreSQL connections require sslmode=verify-full or verify-ca");
            }
        }
        return parsed;
    }

    static ParsedJdbcUrl parseJdbcUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("BE01A JDBC URL is required");
        }
        Matcher m = JDBC_PG_PATTERN.matcher(url.trim());
        if (!m.matches()) {
            throw new IllegalStateException("Invalid BE01A PostgreSQL JDBC URL format");
        }
        String host = m.group(1).toLowerCase(Locale.ROOT);
        int port = m.group(2) != null ? Integer.parseInt(m.group(2)) : 5432;
        if (port < 1 || port > 65535) {
            throw new IllegalStateException("Invalid BE01A PostgreSQL port");
        }
        String database = m.group(3);
        Map<String, String> params = new LinkedHashMap<>();
        String query = m.group(4);
        if (query != null && !query.isBlank()) {
            for (String pair : query.split("&")) {
                if (pair.isBlank()) continue;
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    params.put(pair.substring(0, eq).toLowerCase(Locale.ROOT), pair.substring(eq + 1));
                } else {
                    params.put(pair.toLowerCase(Locale.ROOT), "");
                }
            }
        }
        return new ParsedJdbcUrl(host, port, database, params);
    }

    static boolean sameTarget(ParsedJdbcUrl a, ParsedJdbcUrl b) {
        return a.host().equals(b.host())
                && a.port() == b.port()
                && a.database().equals(b.database());
    }

    static boolean isLoopbackHost(String host) {
        return "127.0.0.1".equals(host) || "localhost".equals(host);
    }

    static boolean requiresAuthenticatedTls(
            String host, boolean isProd, boolean isRemoteProfile, boolean allowLocalDockerNetwork) {
        if (!isRemoteProfile || isLoopbackHost(host)) {
            return false;
        }
        if (isProd) {
            return true;
        }
        // In staging profile, allow container-internal Docker bridge host only when explicitly opted in
        return !allowLocalDockerNetwork;
    }

    private void verifyIdentity(Connection connection, ParsedJdbcUrl expected, String expectedDatabase) throws SQLException {
        ParsedJdbcUrl actual = parseJdbcUrl(connection.getMetaData().getURL());
        if (!sameTarget(expected, actual)
                || connection.getMetaData().getDatabaseMajorVersion() != 17
                || !expectedDatabase.equals(connection.getCatalog())) {
            throw new IllegalStateException("Unexpected BE01A PostgreSQL connection identity");
        }
        try (var ps = connection.prepareStatement("SELECT current_database()");
                var rs = ps.executeQuery()) {
            if (!rs.next() || !expectedDatabase.equals(rs.getString(1))) {
                throw new IllegalStateException("Unexpected BE01A active PostgreSQL database");
            }
        }
    }

    private void verifyRuntimePrivilegeSeparation(Connection runtimeConnection) throws SQLException {
        try (var ps = runtimeConnection.prepareStatement("""
                SELECT
                    NOT (SELECT rolsuper FROM pg_catalog.pg_roles WHERE rolname = current_user)
                    AND (pg_catalog.to_regnamespace('casms_core') IS NULL
                         OR NOT has_schema_privilege(current_user, 'casms_core', 'CREATE'))
                    AND (pg_catalog.to_regclass('public.flyway_schema_history') IS NULL
                         OR (NOT has_table_privilege(current_user, 'public.flyway_schema_history', 'INSERT')
                             AND NOT has_table_privilege(current_user, 'public.flyway_schema_history', 'UPDATE')
                             AND NOT has_table_privilege(current_user, 'public.flyway_schema_history', 'DELETE')))
                """);
                var rs = ps.executeQuery()) {
            if (!rs.next() || !rs.getBoolean(1)) {
                throw new IllegalStateException("BE01A runtime role violates least-privilege separation");
            }
        }
    }

    private void verifyActiveTlsEncryption(Connection connection) throws SQLException {
        try (var ps = connection.prepareStatement(
                "SELECT ssl FROM pg_catalog.pg_stat_ssl WHERE pid = pg_backend_pid()");
                var rs = ps.executeQuery()) {
            if (!rs.next() || !rs.getBoolean(1)) {
                throw new IllegalStateException("BE01A remote PostgreSQL connection is not encrypted with TLS");
            }
        }
    }

    private void verifyDatabaseObjects(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT
                    NOT EXISTS (
                        SELECT 1 FROM pg_catalog.pg_class c
                        JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
                        WHERE n.nspname = 'public' AND c.relkind IN ('r','p','v','m','f','S')
                          AND c.relname <> 'flyway_schema_history'
                    ) AND (
                        pg_catalog.to_regnamespace('casms_core') IS NULL
                        OR pg_catalog.to_regclass('public.flyway_schema_history') IS NOT NULL
                    )
                """);
                var result = statement.executeQuery()) {
            if (!result.next() || !result.getBoolean(1)) {
                throw new IllegalStateException("BE01A refused pre-existing public or core objects");
            }
        }
    }

    private void verifyCompatibleFlywayHistory(Connection connection) throws SQLException {
        try (var check = connection.prepareStatement("SELECT pg_catalog.to_regclass('public.flyway_schema_history') IS NOT NULL");
                var rs = check.executeQuery()) {
            if (!rs.next() || !rs.getBoolean(1)) {
                return;
            }
        }
        try (var ps = connection.prepareStatement("""
                SELECT count(*) FROM public.flyway_schema_history
                WHERE success = false
                   OR (type <> 'SCHEMA' AND (
                        version IS NULL
                        OR version !~ '^[0-9]+$'
                        OR CAST(version AS integer) > 100
                   ))
                """);
                var rs = ps.executeQuery()) {
            if (rs.next() && rs.getLong(1) > 0) {
                throw new IllegalStateException("BE01A refused incompatible or failed Flyway migration history");
            }
        }
    }
}
