package com.casms.ship.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.sql.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Requires an explicit test server. Creates its own database; never opens the application database. */
@EnabledIfSystemProperty(named="casms.flow01.pg-admin-url", matches="jdbc:postgresql:.*")
class ShipOperationalMigrationPostgresTest {
    @Test
    void forwardMigrationPreservesLegacyAndEnforcesNewProfilesAndHistory() throws Exception {
        String adminUrl = System.getProperty("casms.flow01.pg-admin-url");
        String username = System.getProperty("casms.flow01.pg-user","postgres");
        String password = System.getProperty("casms.flow01.pg-password","");
        String database = "casms_flow01_migration_" + UUID.randomUUID().toString().replace("-","");
        String url = adminUrl.substring(0,adminUrl.lastIndexOf('/')+1) + database;
        try (Connection admin = DriverManager.getConnection(adminUrl,username,password)) {
            admin.createStatement().execute("CREATE DATABASE " + database);
            try {
                Flyway.configure().dataSource(url,username,password).target("148").load().migrate();
                try (Connection c = DriverManager.getConnection(url,username,password); Statement sql=c.createStatement()) {
                    sql.execute("""
                            INSERT INTO "ShipModelAssetBlob"(asset_id,model_key,asset_version,asset_path,blob_oid,byte_size,sha256)
                            VALUES(gen_random_uuid(),'migration-test','v1','manifest.json',lo_from_bytea(0,'{}'),2,repeat('0',64));
                            INSERT INTO "ShipType"(ship_type_id,type_code,type_name,model_key,asset_version,
                                manufacturer_name,engine_type,total_capacity,total_decks,length_meters,beam_meters)
                            VALUES('85000000-0000-4000-8000-000000000400','migration-test','Design','migration-test','v1','Yard','Diesel',100,8,100,20);
                            INSERT INTO "Ship"(ship_id,ship_code,ship_name,status,total_capacity,total_decks,created_at,updated_at,ship_type_id)
                            VALUES('85000000-0000-4000-8000-000000000401','LEGACY','Legacy','READY',100,8,now(),now(),'85000000-0000-4000-8000-000000000400');
                            INSERT INTO "Ship"(ship_id,ship_code,ship_name,status,total_capacity,total_decks,created_at,updated_at,ship_type_id,operational_profile)
                            VALUES(gen_random_uuid(),'LEGACY-DATES','Legacy dates','MAINTENANCE',100,8,now(),now(),'85000000-0000-4000-8000-000000000400',
                                '{"deliveryDate":[2020,1,1],"imoNumber":"9387425","registrationCountry":"VN","registrationNumber":"R2","classificationSociety":"Registry","classificationDate":[2020,2,1],"classificationExpiryDate":[2099,1,1]}'::jsonb);
                            """);
                }
                var flyway = Flyway.configure().dataSource(url,username,password).load();
                assertEquals(2,flyway.migrate().migrationsExecuted);
                assertTrue(flyway.validateWithResult().validationSuccessful);
                try(Connection c=DriverManager.getConnection(url,username,password); Statement sql=c.createStatement()) {
                    var legacy=sql.executeQuery("SELECT status,operational_profile FROM \"Ship\" WHERE ship_code='LEGACY'");
                    assertTrue(legacy.next());
                    assertEquals("READY",legacy.getString(1));
                    assertNull(legacy.getObject(2));
                    sql.executeUpdate("UPDATE \"Ship\" SET ship_name='Preserved legacy' WHERE ship_code='LEGACY'");
                    assertThrows(SQLException.class,()->sql.executeUpdate("""
                            INSERT INTO "Ship"(ship_id,ship_code,ship_name,status,total_capacity,total_decks,created_at,updated_at,ship_type_id)
                            VALUES(gen_random_uuid(),'INVALID','Invalid','READY',100,8,now(),now(),'85000000-0000-4000-8000-000000000400')
                            """));
                    sql.executeUpdate("UPDATE \"Ship\" SET status='MAINTENANCE' WHERE ship_code='LEGACY'");
                    assertThrows(SQLException.class,()->sql.executeUpdate("UPDATE \"Ship\" SET status='READY' WHERE ship_code='LEGACY'"));
                    sql.executeUpdate("""
                            UPDATE "Ship" SET operational_profile='{"deliveryDate":"2020-01-01","imoNumber":"9074729",
                            "registrationCountry":"VN","registrationNumber":"R1","classificationSociety":"Registry",
                            "classificationDate":"2020-02-01","classificationExpiryDate":"2099-01-01"}'::jsonb WHERE ship_code='LEGACY'
                            """);
                    sql.executeUpdate("UPDATE \"Ship\" SET status='READY' WHERE ship_code='LEGACY'");
                    var history=sql.executeQuery("SELECT count(*) FROM ship_operational_profile_history");
                    assertTrue(history.next()); assertEquals(1,history.getInt(1));
                    assertThrows(SQLException.class,()->sql.executeUpdate("""
                            UPDATE "Ship" SET operational_profile=operational_profile || '{"classificationExpiryDate":"2020-02-01"}'::jsonb
                            WHERE ship_code='LEGACY'
                            """));
                    assertThrows(SQLException.class,()->sql.executeUpdate("""
                            UPDATE "Ship" SET operational_profile=operational_profile || '{"imoNumber":"9074728"}'::jsonb
                            WHERE ship_code='LEGACY'
                            """));
                    sql.executeUpdate("UPDATE \"Ship\" SET status='READY' WHERE ship_code='LEGACY-DATES'");
                    var dates=sql.executeQuery("SELECT operational_profile->>'classificationExpiryDate' FROM \"Ship\" WHERE ship_code='LEGACY-DATES'");
                    assertTrue(dates.next());assertEquals("2099-01-01",dates.getString(1));
                }
            } finally {
                admin.createStatement().execute("DROP DATABASE " + database + " WITH (FORCE)");
            }
        }
    }
}
