package com.casms.servicepackage.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.DatabasePopulatorUtils;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;

/**
 * Loads the version-controlled, idempotent sample catalogue only in explicitly selected demo
 * profiles.
 */
@Component
@Profile("demo")
public class DemoCatalogSeeder implements ApplicationRunner {
    private final DataSource dataSource;
    private final String allowedDatabaseName;

    @Autowired
    public DemoCatalogSeeder(DataSource dataSource) {
        this(dataSource, "casms_demo");
    }

    public DemoCatalogSeeder(DataSource dataSource, String allowedDatabaseName) {
        this.dataSource = dataSource;
        this.allowedDatabaseName = allowedDatabaseName;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (var connection = dataSource.getConnection()) {
            String actualDatabaseName = connection.getCatalog();
            if (!allowedDatabaseName.equals(actualDatabaseName)) {
                throw new IllegalStateException(
                        "Demo catalog seeding is restricted to database '"
                                + allowedDatabaseName
                                + "'; the configured datasource targets '"
                                + actualDatabaseName
                                + "'.");
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to verify the demo database target.", exception);
        }

        ResourceDatabasePopulator populator =
                new ResourceDatabasePopulator(
                        new ClassPathResource("db/demo/casms-85-catalog.sql"));
        populator.setContinueOnError(false);
        populator.setIgnoreFailedDrops(false);
        DatabasePopulatorUtils.execute(populator, dataSource);
    }
}
