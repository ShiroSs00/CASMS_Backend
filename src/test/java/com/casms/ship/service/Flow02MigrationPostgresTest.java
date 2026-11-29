package com.casms.ship.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.sql.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Disposable databases only; never connects to casms or clones/mutates application data. */
@EnabledIfSystemProperty(named="casms.flow02.pg-admin-url",matches="jdbc:postgresql:.*")
class Flow02MigrationPostgresTest {
    @Test void migratesCleanSchemaAndUpgrades150WithoutInventingLegacyPlans() throws Exception {
        run(false);run(true);
    }
    private void run(boolean upgrade) throws Exception {
        String adminUrl=System.getProperty("casms.flow02.pg-admin-url");
        String user=System.getenv().getOrDefault("DB_USERNAME","postgres");
        String password=System.getenv().getOrDefault("DB_PASSWORD","12345");
        String database="casms_flow02_test_"+UUID.randomUUID().toString().replace("-","");
        String url=adminUrl.substring(0,adminUrl.lastIndexOf('/')+1)+database;
        try(Connection admin=DriverManager.getConnection(adminUrl,user,password);Statement adminSql=admin.createStatement()) {
            adminSql.execute("CREATE DATABASE "+database);
            try {
                if(upgrade) {
                    Flyway.configure().dataSource(url,user,password).target("150").load().migrate();
                    try(Connection c=DriverManager.getConnection(url,user,password);Statement sql=c.createStatement()) {
                        sql.execute("INSERT INTO \"Port\"(port_id,port_code,port_name,country_code,time_zone_id,status,created_at,updated_at) VALUES('85000000-0000-4000-8000-000000000501','F02-PORT','Test port','VN','Asia/Ho_Chi_Minh','ACTIVE',now(),now())");
                        sql.execute("INSERT INTO \"Trip\"(trip_id,trip_code,name,duration_days,duration_nights,trip_type) VALUES('85000000-0000-4000-8000-000000000502','F02-TRIP','Test trip',2,1,'ROUND_TRIP')");
                        sql.execute("INSERT INTO \"TripScheduleVersion\"(version_id,trip_id,version_number,status) VALUES('85000000-0000-4000-8000-000000000503','85000000-0000-4000-8000-000000000502',1,'DRAFT')");
                        sql.execute("INSERT INTO \"TripPlanStop\"(stop_id,version_id,client_key,port_id,stop_order,arrival_day_number,planned_arrival_time,departure_day_number,planned_departure_time,is_disembarkation) VALUES('85000000-0000-4000-8000-000000000504','85000000-0000-4000-8000-000000000503','last','85000000-0000-4000-8000-000000000501',1,2,'08:00',2,'14:00',true)");
                    }
                }
                var flyway=Flyway.configure().dataSource(url,user,password).load();flyway.migrate();
                assertTrue(flyway.validateWithResult().validationSuccessful);
                try(Connection c=DriverManager.getConnection(url,user,password);Statement sql=c.createStatement()) {
                    var columns=sql.executeQuery("SELECT count(*) FROM information_schema.columns WHERE table_name='TripPlanStop' AND column_name LIKE 'disembarkation_%'");
                    assertTrue(columns.next());assertEquals(3,columns.getInt(1));
                    var ownership=sql.executeQuery("SELECT count(*) FROM information_schema.columns WHERE table_name='OperationalRegulation' AND column_name='owning_cruise_id'");
                    assertTrue(ownership.next());assertEquals(1,ownership.getInt(1));
                    if(upgrade) {
                        var legacy=sql.executeQuery("SELECT disembarkation_start_time,disembarkation_minutes FROM \"TripPlanStop\" WHERE client_key='last'");
                        assertTrue(legacy.next());assertNull(legacy.getObject(1));assertNull(legacy.getObject(2));
                        assertThrows(SQLException.class,()->sql.executeUpdate("UPDATE \"TripPlanStop\" SET disembarkation_day_number=2,disembarkation_start_time='07:59',disembarkation_minutes=30 WHERE client_key='last'"));
                        sql.executeUpdate("UPDATE \"TripPlanStop\" SET disembarkation_day_number=2,disembarkation_start_time='10:00',disembarkation_minutes=30 WHERE client_key='last'");
                        assertThrows(SQLException.class,()->sql.executeUpdate("UPDATE \"TripPlanStop\" SET disembarkation_minutes=0 WHERE client_key='last'"));
                        assertThrows(SQLException.class,()->sql.executeUpdate("UPDATE \"TripPlanStop\" SET disembarkation_minutes=241 WHERE client_key='last'"));
                        assertThrows(SQLException.class,()->sql.executeUpdate("UPDATE \"TripPlanStop\" SET is_disembarkation=false WHERE client_key='last'"));
                    }
                }
            } finally { adminSql.execute("DROP DATABASE "+database+" WITH (FORCE)"); }
        }
    }
}
