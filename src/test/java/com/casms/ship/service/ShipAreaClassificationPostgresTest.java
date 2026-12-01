package com.casms.ship.service;

import com.casms.identity.entity.User;
import com.casms.identity.enums.*;
import com.casms.security.jwt.JwtService;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.ShipModelRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** WS3 regression of approved UX06-DEC-07 only; no proposed WP02 request fields. */
@SpringBootTest(properties={"spring.flyway.clean-disabled=true","casms.booking-email.enabled=false","casms.employee-activation-email.enabled=false","casms.staff-assignment-email.enabled=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="CASMS_TEST_POSTGRES_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:55475/casms75_test")
class ShipAreaClassificationPostgresTest {
    @DynamicPropertySource static void datasource(DynamicPropertyRegistry properties) {
        String url=System.getenv("CASMS_TEST_POSTGRES_URL");
        if(!"jdbc:postgresql://127.0.0.1:55475/casms75_test".equals(url))throw new IllegalStateException("Isolated database only");
        properties.add("spring.datasource.url",()->url);properties.add("spring.datasource.username",()->"postgres");properties.add("spring.datasource.password",()->"");
    }
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired ShipModelRepository models;
    UUID ship,model,area;String admin,manager;
    @BeforeEach void fixture(){new TransactionTemplate(transactions).executeWithoutResult(status->{
        var vessel=new Ship();vessel.setShipCode("UX06-"+UUID.randomUUID().toString().substring(0,8));vessel.setShipName("Isolated classification guard");vessel.setStatus(ShipStatus.READY);vessel.setTotalCapacity(10);vessel.setTotalDecks(1);em.persist(vessel);
        var design=new ShipModel();design.setShip(vessel);design.setVersion(UUID.randomUUID().toString());design.setStatus(ShipModelStatus.READY);design.setFileUri("synthetic-classification-test.glb");design.setFileFormat("glb");em.persist(design);
        var deck=new Deck();deck.setShip(vessel);deck.setDeckNumber(1);deck.setDeckName("Fixture deck");deck.setPriceMultiplier(java.math.BigDecimal.ONE);em.persist(deck);
        var object=new ShipModelObject();object.setShipModel(design);object.setDeck(deck);object.setNodeKey("isolated-area");object.setObjectType(ShipModelObjectType.FACILITY);object.setDisplayName("Test area");em.persist(object);em.flush();ship=vessel.getShipId();model=design.getShipModelId();area=object.getShipModelObjectId();
        admin=actor(Role.ADMIN);manager=actor(Role.SHIP_MANAGER);
    });}
    String actor(Role role){var user=new User();user.setUsername("ux06-"+UUID.randomUUID());user.setPasswordHash("non-login-synthetic-fixture");user.setStatus(UserStatus.ACTIVE);user.setRoles(Set.of(role));em.persist(user);em.flush();return jwt.generateToken(user.getUsername(),user.getUserId());}
    private void modelStatus(ShipModelStatus status) {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            var value=models.findById(model).orElseThrow();value.setStatus(status);models.saveAndFlush(value);
        });
    }
    private UUID assignedService() throws Exception {
        UUID service=new TransactionTemplate(transactions).execute(tx -> {
            var value=new com.casms.servicepackage.entity.Service();value.setServiceCode("UX06-"+UUID.randomUUID());
            value.setServiceName("Synthetic dependency regression");value.setServiceType("DINING");
            value.setStatus(com.casms.servicepackage.enums.ServiceStatus.ACTIVE);em.persist(value);em.flush();return value.getServiceId();
        });
        mvc.perform(put("/ships/"+ship+"/areas/"+area+"/services/"+service)
                .header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"permissions\":null,\"enabled\":true}")).andExpect(status().isOk());
        assertEquals("SERVICE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        return service;
    }
    private int usageAuditCount() {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id=? AND action='SHIP_AREA_USAGE_UPDATED'",Integer.class,area);
    }
    @Test void draftCannotLeaveServiceWhileEnabledServiceDependencyRemains() throws Exception {
        assignedService();modelStatus(ShipModelStatus.DRAFT);
        mvc.perform(put("/ships/"+ship+"/areas/"+area+"/usage").header("Authorization","Bearer "+admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"usage\":\"OTHER\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AREA_HAS_SERVICES"));
        assertEquals("SERVICE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        assertEquals(0,usageAuditCount());
    }
    @Test void explicitDraftServiceTransitionAfterDisableRecordsActorAndIdentityAudit() throws Exception {
        UUID service=assignedService();
        mvc.perform(put("/ships/"+ship+"/areas/"+area+"/services/"+service)
                .header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"permissions\":null,\"enabled\":false}")).andExpect(status().isOk());
        assertEquals("SERVICE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        assertEquals(0,usageAuditCount());modelStatus(ShipModelStatus.DRAFT);
        mvc.perform(put("/ships/"+ship+"/areas/"+area+"/usage").header("Authorization","Bearer "+admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"usage\":\"OTHER\"}")).andExpect(status().isOk());
        assertEquals("OTHER",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        assertEquals(1,usageAuditCount());
        var audit=jdbc.queryForMap("SELECT actor_user_id,entity_type,result,detail,occurred_at FROM audit_log WHERE entity_id=? AND action='SHIP_AREA_USAGE_UPDATED'",area);
        assertEquals(jwt.extractUserId(admin),audit.get("actor_user_id"));
        assertEquals("ShipModelObject",audit.get("entity_type"));assertEquals("SUCCESS",audit.get("result"));
        assertEquals("shipId="+ship+"|shipModelId="+model+"|before=SERVICE|after=OTHER",audit.get("detail"));assertNotNull(audit.get("occurred_at"));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"AreaServiceAssignment\" WHERE area_object_id=? AND service_id=? AND NOT enabled",Integer.class,area,service));
    }
    @Test void readyMutationIsDeniedThenAuthorizedDraftRetainsExistingActivityClassificationCommand()throws Exception{
        String route="/ships/"+ship+"/areas/"+area+"/usage";
        mvc.perform(put(route).header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON).content("{\"usage\":\"ACTIVITY_SPACE\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHIP_MODEL_NOT_DRAFT"));
        assertEquals("OTHER",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        new TransactionTemplate(transactions).executeWithoutResult(status->{var value=models.findById(model).orElseThrow();value.setStatus(ShipModelStatus.DRAFT);models.saveAndFlush(value);});
        mvc.perform(put(route).header("Authorization","Bearer "+manager).contentType(MediaType.APPLICATION_JSON).content("{\"usage\":\"ACTIVITY_SPACE\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(route).header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON).content("{\"usage\":\"ACTIVITY_SPACE\"}"))
                .andExpect(status().isOk());
        assertEquals("ACTIVITY_SPACE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        mvc.perform(put("/ships/"+UUID.randomUUID()+"/areas/"+area+"/usage").header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON).content("{\"usage\":\"OTHER\"}"))
                .andExpect(status().isNotFound());
        assertEquals("ACTIVITY_SPACE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
    }
    @Test void lastServiceUnassignmentRetainsServiceClassificationAndDraftCannotAssignService()throws Exception{
        UUID service=new TransactionTemplate(transactions).execute(status->{
            var value=new com.casms.servicepackage.entity.Service();value.setServiceCode("UX04-"+UUID.randomUUID());value.setServiceName("Isolated assignment regression");value.setServiceType("DINING");value.setStatus(com.casms.servicepackage.enums.ServiceStatus.ACTIVE);em.persist(value);em.flush();return value.getServiceId();
        });
        String route="/ships/"+ship+"/areas/"+area+"/services/"+service;
        mvc.perform(put(route).header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON).content("{\"permissions\":null,\"enabled\":true}"))
                .andExpect(status().isOk());
        assertEquals("SERVICE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        mvc.perform(delete(route).header("Authorization","Bearer "+admin)).andExpect(status().isNoContent());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"AreaServiceAssignment\" WHERE area_object_id=?",Integer.class,area));
        assertEquals("SERVICE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area));
        new TransactionTemplate(transactions).executeWithoutResult(status->{var value=models.findById(model).orElseThrow();value.setStatus(ShipModelStatus.DRAFT);models.saveAndFlush(value);});
        mvc.perform(put(route).header("Authorization","Bearer "+admin).contentType(MediaType.APPLICATION_JSON).content("{\"permissions\":null,\"enabled\":true}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("POS_AREA_NOT_PUBLISHED"));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"AreaServiceAssignment\" WHERE area_object_id=?",Integer.class,area));
    }
}
