package com.casms.ship.service;

import com.casms.CASMSApplication;
import com.casms.identity.entity.User;
import com.casms.identity.enums.*;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.net.URI;
import java.net.http.*;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import com.casms.identity.repository.RolePermissionRepository;
import org.springframework.context.ApplicationContext;

/** HTTP authorization and transaction regression in an independently created disposable database. */
@EnabledIfSystemProperty(named="casms.flow02.pg-admin-url",matches="jdbc:postgresql:.*")
class Flow02HttpPostgresTest {
    private final HttpClient client=HttpClient.newHttpClient();
    private final ObjectMapper json=new ObjectMapper();
    private String base;
    private record Actor(UUID id,String token) {}
    private Actor actor(ApplicationContext context,Role role) {
        var user=new User();user.setUsername("f02-"+UUID.randomUUID());user.setStatus(UserStatus.ACTIVE);user.setRoles(Set.of(role));
        user.setPasswordHash(context.getBean(PasswordEncoder.class).encode("Flow02-test-only!"));
        user=context.getBean(UserRepository.class).save(user);
        return new Actor(user.getUserId(),context.getBean(JwtService.class).generateToken(user.getUsername(),user.getUserId()));
    }
    private HttpResponse<String> request(String method,String path,Actor actor,Object body) throws Exception {
        var builder=HttpRequest.newBuilder(URI.create(base+path)).header("Authorization","Bearer "+actor.token()).header("Content-Type","application/json");
        return client.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
    }
    private JsonNode success(HttpResponse<String> response) throws Exception {
        assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body()).path("data");
    }
    @Test void privateScopeBudgetPrecisionFreezeAndAtomicCreation() throws Exception {
        String adminUrl=System.getProperty("casms.flow02.pg-admin-url"),user=System.getenv().getOrDefault("DB_USERNAME","postgres"),password=System.getenv().getOrDefault("DB_PASSWORD","12345");
        String database="casms_flow02_http_test_"+UUID.randomUUID().toString().replace("-","");
        String url=adminUrl.substring(0,adminUrl.lastIndexOf('/')+1)+database;
        try(Connection admin=DriverManager.getConnection(adminUrl,user,password);Statement adminSql=admin.createStatement()) {
            adminSql.execute("CREATE DATABASE "+database);
            try(var context=new SpringApplicationBuilder(CASMSApplication.class).run(
                    "--server.port=0","--server.servlet.context-path=/api","--spring.profiles.active=flow02-isolated",
                    "--spring.datasource.url="+url+"?stringtype=unspecified","--spring.datasource.username="+user,"--spring.datasource.password="+password,
                    "--spring.jpa.hibernate.ddl-auto=validate","--spring.flyway.enabled=true","--spring.flyway.clean-disabled=true",
                    "--spring.mail.username=","--spring.mail.password=","--logging.level.root=ERROR","--spring.main.banner-mode=off",
                    "--jwt.secret=flow02-isolated-test-only-secret-at-least-64-characters-long-20261129")) {
                base="http://127.0.0.1:"+((ServletWebServerApplicationContext)context).getWebServer().getPort()+"/api";
                var jdbc=context.getBean(JdbcTemplate.class);var planner=actor(context,Role.CRUISE_MANAGER);var other=actor(context,Role.CRUISE_MANAGER);var operations=actor(context,Role.OPERATIONS_MANAGER);
                UUID port=UUID.randomUUID(),cruise=UUID.randomUUID();
                jdbc.update("INSERT INTO \"Port\"(port_id,port_code,port_name,country_code,time_zone_id,status,created_at,updated_at) VALUES(?,?,'Test port','VN','Asia/Ho_Chi_Minh','ACTIVE',now(),now())",port,"F02-"+port);
                jdbc.update("INSERT INTO \"Cruise\"(cruise_id,cruise_code,cruise_name,cruise_type,departure_datetime,return_datetime,departure_port_id,return_port_id,status,created_at,updated_at,preparation_coordinator_id) VALUES(?,?,'Test cruise','MULTI_DAYS',now()+interval '10 days',now()+interval '12 days',?,?,'DRAFT',now(),now(),?)",cruise,"F02-"+cruise.toString().substring(0,8),port,port,planner.id());
                UUID trip=UUID.randomUUID(),version=UUID.randomUUID();
                jdbc.update("INSERT INTO \"Trip\"(trip_id,trip_code,name,duration_days,duration_nights,trip_type) VALUES(?,?,'Test source',2,1,'ROUND_TRIP')",trip,"F02-"+trip.toString().substring(0,8));
                jdbc.update("INSERT INTO \"TripScheduleVersion\"(version_id,trip_id,version_number,status) VALUES(?,?,1,'PUBLISHED')",version,trip);
                jdbc.update("UPDATE \"Cruise\" SET source_trip_id=?,source_version_id=?,source_version_revision=1 WHERE cruise_id=?",trip,version,cruise);
                String root="/cruise/"+cruise;String regulations=root+"/regulations/private";
                var planningQueue=success(request("GET","/cruise-preparation-reviews/planning-tasks?keyword="+cruise.toString().substring(0,8),operations,null));
                assertEquals(cruise.toString(),planningQueue.path("content").get(0).path("cruiseId").asText());
                assertEquals(403,request("GET","/cruise-preparation-reviews/planning-tasks",planner,null).statusCode());

                var input=Map.of("name","Private safety rule","regulationType","SAFETY","value","Test rule","effectiveFrom","2020-01-01T00:00:00Z");
                assertEquals(403,request("POST",regulations,other,input).statusCode());
                var created=success(request("POST",regulations,planner,input));UUID regulation=UUID.fromString(created.path("regulationId").asText());
                assertEquals(cruise.toString(),created.path("owningCruiseId").asText());assertEquals("DRAFT",created.path("status").asText());
                var opsPermissions=context.getBean(RolePermissionRepository.class).findByRole(Role.OPERATIONS_MANAGER).orElseThrow().getPermissions();
                assertTrue(opsPermissions.contains(Permission.REGULATION_ACTIVATE),"OPS activation permission");
                assertEquals("ACTIVE",success(request("POST",regulations+"/"+regulation+"/activate",operations,Map.of("expectedRevision",created.path("revision").asLong()))).path("status").asText());
                assertEquals(409,request("DELETE",regulations+"/"+regulation,planner,Map.of("expectedRevision",1)).statusCode());
                var budget=success(request("PUT",root+"/preparation/operating-budget",planner,Map.of("expectedRevision",1,"amountVnd","999999999999999999")));
                assertEquals("999999999999999999",budget.path("amountVnd").asText());assertTrue(budget.path("amountVnd").isTextual());
                var submittedContent=json.readTree(context.getBean(CruiseMainflowService.class).planSnapshot(cruise));
                assertEquals("999999999999999999",submittedContent.path("cruise").path("operating_budget_vnd").asText());
                assertTrue(submittedContent.path("cruise").path("operating_budget_vnd").isTextual());
                assertEquals(regulation.toString(),submittedContent.path("regulations").get(0).path("regulation_id").asText());
                assertEquals(410,request("POST",root+"/preparation/operating-budget/submit",planner,Map.of("expectedRevision",2,"expectedReviewRevision",0)).statusCode());
                assertEquals(410,request("POST",root+"/preparation/operating-budget/review",operations,Map.of("expectedReviewRevision",0,"decision","APPROVE")).statusCode());
                // Trigger failure after regulation persistence proves that the public HTTP operation rolls back both objects.
                jdbc.execute("CREATE FUNCTION flow02_fail_link() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Isolated rollback probe'; END $$");
                jdbc.execute("CREATE TRIGGER flow02_fail_link BEFORE INSERT ON \"CruiseRegulation\" FOR EACH ROW EXECUTE FUNCTION flow02_fail_link()");
                var rollback=new HashMap<String,Object>(input);rollback.put("name","Must roll back");
                assertTrue(request("POST",regulations,planner,rollback).statusCode()>=400);
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"OperationalRegulation\" WHERE name='Must roll back'",Integer.class));
                jdbc.execute("DROP TRIGGER flow02_fail_link ON \"CruiseRegulation\"");jdbc.execute("DROP FUNCTION flow02_fail_link()");
                jdbc.update("INSERT INTO \"CruisePlanReview\"(cruise_id,status) VALUES(?,'SUBMITTED') ON CONFLICT(cruise_id) DO UPDATE SET status='SUBMITTED'",cruise);
                assertEquals(403,request("PUT",root+"/preparation/operating-budget",planner,Map.of("expectedRevision",budget.path("revision").asLong(),"amountVnd","123456")).statusCode());
                assertEquals(409,request("POST",regulations,planner,input).statusCode());
            } finally {adminSql.execute("DROP DATABASE "+database+" WITH (FORCE)");}
        }
    }
}
