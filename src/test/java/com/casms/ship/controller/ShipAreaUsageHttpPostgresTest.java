package com.casms.ship.controller;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Full migrations, HTTP authorization, JPA ship lock, JDBC checks, database triggers and audit. */
@EnabledIfEnvironmentVariable(named="CASMS_AREA_FULL_TEST_POSTGRES_URL", matches=".+")
@SpringBootTest(properties={
    "spring.datasource.url=${CASMS_AREA_FULL_TEST_POSTGRES_URL}",
    "spring.datasource.username=casms", "spring.datasource.password=casms",
    "jwt.secret=area-classification-regression-local-only-32bytes-padding",
    "casms.booking-email.enabled=false", "casms.employee-activation-email.enabled=false",
    "sepay.enabled=false", "casms.hold-expiry.enabled=false"
})
@AutoConfigureMockMvc
@Transactional
class ShipAreaUsageHttpPostgresTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ShipRepository ships;
    @Autowired ShipModelRepository models;
    @Autowired ShipModelObjectRepository objects;
    @Autowired JdbcTemplate jdbc;

    @Test
    void readyClassificationPersistsThroughRealControllerTransaction() throws Exception {
        String tag=UUID.randomUUID().toString().substring(0,8);
        User user=new User();
        user.setUsername("area_sql_"+tag);user.setEmail("area_sql_"+tag+"@casms.local");
        user.setPasswordHash("unused-local-regression");user.setRoles(Set.of(Role.ADMIN));
        user.setStatus(UserStatus.ACTIVE);user=users.saveAndFlush(user);
        Ship ship=new Ship();ship.setShipCode("AREA-"+tag);ship.setShipName("Local area SQL regression");
        ship.setStatus(ShipStatus.READY);ship.setTotalCapacity(10);ship.setTotalDecks(1);
        ship=ships.saveAndFlush(ship);
        ShipModel model=new ShipModel();model.setShip(ship);model.setVersion("area-"+tag);
        model.setFileUri("https://casms.local/area-regression.glb");model.setFileFormat("glb");
        model.setStatus(ShipModelStatus.READY);model=models.saveAndFlush(model);
        ShipModelObject area=new ShipModelObject();area.setShipModel(model);
        area.setNodeKey("DINING_"+tag);area.setObjectType(ShipModelObjectType.FACILITY);
        area=objects.saveAndFlush(area);
        CasmsPrincipal principal=mock(CasmsPrincipal.class);
        when(principal.getUserId()).thenReturn(user.getUserId());
        when(principal.hasAuthority("SHIP_MODEL_PUBLISH")).thenReturn(true);
        var auth=new UsernamePasswordAuthenticationToken(principal,null,List.of(
            new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("SHIP_MODEL_OBJECT_UPDATE")));
        var result=mvc.perform(put("/ships/"+ship.getShipId()+"/areas/"+area.getShipModelObjectId()+"/usage")
                .with(authentication(auth)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"usage\":\"SERVICE\"}"))
            .andReturn();
        Throwable cause=result.getResolvedException();
        while(cause != null && cause.getCause() != null) cause=cause.getCause();
        assertEquals(200,result.getResponse().getStatus(),String.valueOf(cause));
        assertEquals("SERVICE",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,area.getShipModelObjectId()));
        assertEquals("READY",jdbc.queryForObject("SELECT status FROM \"ShipModel\" WHERE ship_model_id=?",String.class,model.getShipModelId()));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id=? AND action='SHIP_AREA_USAGE_UPDATED'",Integer.class,area.getShipModelObjectId()));
    }
}
