package com.casms.ship.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs real PostgreSQL QA verification for:
 * 1) Consolidated V1..V54 -> V55 upgrade + idempotency
 * 2) Fresh Consolidated V1..V55
 * 3) Legacy V1..V204 -> V205 upgrade
 *
 * Enabled only when CASMS_QA_PG_PORT is set (e.g. 55432).
 */
@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_PORT", matches = "\\d+")
class V55FlywayMigrationQaTest {

    private String url(String db) {
        String port = System.getenv("CASMS_QA_PG_PORT");
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + db;
    }

    @Test
    void verifyConsolidatedUpgradeAndFreshAndLegacyUpgrade() throws Exception {
        String user = System.getenv().getOrDefault("DB_USERNAME", "postgres");
        String pass = System.getenv().getOrDefault("DB_PASSWORD", "12345");

        // 1. Consolidated V1..V54
        Flyway cons54 = Flyway.configure()
                .dataSource(url("qa_cons_upgrade"), user, pass)
                .locations("classpath:db/migration")
                .target("54")
                .load();
        var res54 = cons54.migrate();
        assertTrue(res54.success);
        assertEquals("54", res54.targetSchemaVersion);

        // 2. Consolidated V54 -> V57 -> V58
        Flyway cons57 = Flyway.configure()
                .dataSource(url("qa_cons_upgrade"), user, pass)
                .locations("classpath:db/migration")
                .target("57")
                .load();
        var res57 = cons57.migrate();
        assertTrue(res57.success);
        assertEquals("57", res57.targetSchemaVersion);

        Flyway cons58 = Flyway.configure()
                .dataSource(url("qa_cons_upgrade"), user, pass)
                .locations("classpath:db/migration")
                .target("58")
                .load();
        var res58 = cons58.migrate();
        assertTrue(res58.success);
        assertEquals("58", res58.targetSchemaVersion);

        Flyway cons59 = Flyway.configure()
                .dataSource(url("qa_cons_upgrade"), user, pass)
                .locations("classpath:db/migration")
                .load();
        var res59 = cons59.migrate();
        assertTrue(res59.success);
        assertEquals("59", res59.targetSchemaVersion);

        // 3. Fresh Consolidated V1..V59
        Flyway fresh59 = Flyway.configure()
                .dataSource(url("qa_cons_fresh"), user, pass)
                .locations("classpath:db/migration")
                .load();
        var resFresh = fresh59.migrate();
        assertTrue(resFresh.success);
        assertEquals("59", resFresh.targetSchemaVersion);

        // 4. Legacy V1..V204 -> V207 -> V208
        Flyway leg204 = Flyway.configure()
                .dataSource(url("qa_legacy_upgrade"), user, pass)
                .locations("classpath:db/legacy-migration")
                .target("204")
                .load();
        var res204 = leg204.migrate();
        assertTrue(res204.success);
        assertEquals("204", res204.targetSchemaVersion);

        Flyway leg207 = Flyway.configure()
                .dataSource(url("qa_legacy_upgrade"), user, pass)
                .locations("classpath:db/legacy-migration")
                .target("207")
                .load();
        var res207 = leg207.migrate();
        assertTrue(res207.success);
        assertEquals("207", res207.targetSchemaVersion);

        Flyway leg208 = Flyway.configure()
                .dataSource(url("qa_legacy_upgrade"), user, pass)
                .locations("classpath:db/legacy-migration")
                .target("208")
                .load();
        var res208 = leg208.migrate();
        assertTrue(res208.success);
        assertEquals("208", res208.targetSchemaVersion);

        Flyway leg209 = Flyway.configure()
                .dataSource(url("qa_legacy_upgrade"), user, pass)
                .locations("classpath:db/legacy-migration")
                .load();
        var res209 = leg209.migrate();
        assertTrue(res209.success);
        assertEquals("209", res209.targetSchemaVersion);

        // Verify key seeded records remain ESTIMATE / INACTIVE (never auto-activated)
        try (Connection c = DriverManager.getConnection(url("qa_cons_upgrade"), user, pass);
             Statement st = c.createStatement()) {
            var rs1 = st.executeQuery("SELECT count(*) FROM \"SupplierWorkforceTeam\" WHERE status='ACTIVE'");
            rs1.next();
            assertEquals(0, rs1.getInt(1), "No seeded workforce team may be ACTIVE");

            var rs2 = st.executeQuery("SELECT count(*) FROM \"SupplierMenu\" WHERE status='ACTIVE'");
            rs2.next();
            assertEquals(0, rs2.getInt(1), "No seeded supplier menu may be ACTIVE");

            var rs3 = st.executeQuery("SELECT count(*) FROM \"ShipWorkforceRequirement\" WHERE status='APPROVED'");
            rs3.next();
            assertEquals(0, rs3.getInt(1), "No seeded workforce requirement may be APPROVED");

            var rs4 = st.executeQuery("SELECT count(*) FROM \"SupplierMenuItem\"");
            rs4.next();
            assertEquals(230, rs4.getInt(1), "All 230 reference menu items must be seeded");

            var rs5 = st.executeQuery("SELECT count(*) FROM \"SupplierWorkforceTeam\"");
            rs5.next();
            assertEquals(18, rs5.getInt(1), "All 18 reference workforce teams must be seeded");
        }
    }
}
