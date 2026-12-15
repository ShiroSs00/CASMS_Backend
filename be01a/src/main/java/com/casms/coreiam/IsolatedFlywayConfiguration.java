package com.casms.coreiam;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import javax.sql.DataSource;
import org.flywaydb.core.api.Location;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class IsolatedFlywayConfiguration {
    @Bean
    FlywayMigrationStrategy isolatedMigration(DataSource runtime,
            @Value("${spring.datasource.url}") String expectedUrl,
            @Value("${spring.flyway.url:}") String migrationUrl,
            @Value("${spring.datasource.hikari.jdbc-url:}") String poolUrl,
            @Value("${coreiam.database-name}") String expectedDatabase) {
        if (!expectedDatabase.matches("casms_be01a_[a-z0-9_]{1,48}")
                || !expectedUrl.matches("jdbc:postgresql://(?:127\\.0\\.0\\.1|localhost):[0-9]{1,5}/"
                        + expectedDatabase)
                || (!migrationUrl.isBlank() && !expectedUrl.equals(migrationUrl))
                || (!poolUrl.isBlank() && !expectedUrl.equals(poolUrl))) {
            throw new IllegalStateException("BE01A requires the same named disposable PostgreSQL database on loopback");
        }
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
                verifyIdentity(runtimeConnection, expectedUrl, expectedDatabase);
                verifyIdentity(migrationConnection, expectedUrl, expectedDatabase);
                if (!"casms_be01a_runtime".equals(runtimeConnection.getMetaData().getUserName())
                        || !"casms_be01a_ddl".equals(migrationConnection.getMetaData().getUserName())) {
                    throw new IllegalStateException("BE01A requires distinct runtime and migration login roles");
                }
                verifyDatabaseObjects(migrationConnection);
            } catch (SQLException ex) {
                throw new IllegalStateException("Unable to verify BE01A PostgreSQL connection");
            }
            flyway.migrate();
        };
    }

    private void verifyIdentity(Connection connection, String expectedUrl, String expectedDatabase) throws SQLException {
        if (!expectedUrl.equals(connection.getMetaData().getURL())
                || connection.getMetaData().getDatabaseMajorVersion() != 17
                || !expectedDatabase.equals(connection.getCatalog())) {
            throw new IllegalStateException("Unexpected BE01A PostgreSQL connection identity");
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
}


