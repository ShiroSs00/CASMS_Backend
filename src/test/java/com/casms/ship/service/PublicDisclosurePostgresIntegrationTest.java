package com.casms.ship.service;

import com.casms.audit.AuditRepository;
import com.casms.identity.entity.User;
import com.casms.identity.enums.*;
import com.casms.identity.repository.*;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.fasterxml.jackson.databind.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic, declared public-safe test bundles; never certify a real model pack as safe. */
@SpringBootTest(properties = {"spring.flyway.clean-disabled=true", "casms.booking-email.enabled=false", "casms.employee-activation-email.enabled=false", "casms.staff-assignment-email.enabled=false"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="CASMS_TEST_POSTGRES_URL", matches="jdbc:postgresql://127\\.0\\.0\\.1:55475/casms75_test")
class PublicDisclosurePostgresIntegrationTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        String url=System.getenv("CASMS_TEST_POSTGRES_URL");
        if (!"jdbc:postgresql://127.0.0.1:55475/casms75_test".equals(url)) throw new IllegalStateException("Disposable WP01 database only");
        properties.add("spring.datasource.url",()->url); properties.add("spring.datasource.username",()->"postgres"); properties.add("spring.datasource.password",()->"");
    }
    @Autowired MockMvc mvc;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired ShipModelAssetStore assets;
    @Autowired ShipModelRepository models;
    @Autowired ShipModelObjectRepository objects;
    @Autowired RolePermissionRepository roles;
    @Autowired ShipModelPublicDisclosureService disclosure;
    @Autowired com.casms.security.jwt.JwtService jwt;
    @SpyBean AuditRepository audits;
    UUID shipId, modelId, cabinId, publicArea, internalArea;
    String key, root;
    CasmsPrincipal admin;
    RequestPostProcessor adminAuth;

    @BeforeEach void fixture() {
        var tx=new TransactionTemplate(transactions); tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.executeWithoutResult(status -> {
            try {
                key="ux70-"+UUID.randomUUID().toString().substring(0,12);
                var user=new User(); user.setUsername(key); user.setPasswordHash("non-login-synthetic-fixture"); user.setStatus(UserStatus.ACTIVE); user.setRoles(Set.of(Role.ADMIN)); em.persist(user); em.flush();
                admin=new CasmsPrincipal(user,roles);
                String token=jwt.generateToken(user.getUsername(), user.getUserId());
                adminAuth=request->{request.addHeader("Authorization","Bearer "+token);return request;};
                var ship=new Ship(); ship.setShipCode("UX70-"+UUID.randomUUID().toString().substring(0,8)); ship.setShipName("Isolated disclosure fixture"); ship.setStatus(ShipStatus.READY); ship.setTotalCapacity(10); ship.setTotalDecks(1); em.persist(ship); em.flush(); shipId=ship.getShipId();
                var deck=new Deck(); deck.setShip(ship); deck.setDeckNumber(1); deck.setDeckName("Boong chính"); deck.setPriceMultiplier(java.math.BigDecimal.ONE); em.persist(deck);
                var cabin=new Cabin(); cabin.setShip(ship); cabin.setDeck(deck); cabin.setCabinNumber("101"); cabin.setCabinType(CabinType.INTERIOR); cabin.setCapacity(2); cabin.setStatus(CabinStatus.AVAILABLE); em.persist(cabin); em.flush(); cabinId=cabin.getCabinId();
                assets.storeZip(key,"v1",new ByteArrayInputStream(bundle("v1",true,true)));
                var model=new ShipModel(); model.setShip(ship); model.setVersion(key+"@v1"); model.setStatus(ShipModelStatus.READY); model.setModelKey(key); model.setAssetVersion("v1"); model.setAssetRevision("r1"); model.setFileUri("database://model-assets/"+key+"/v1/manifest.json"); model.setFileFormat("glb"); em.persist(model); em.flush(); modelId=model.getShipModelId();
                for(String node:List.of("pool","crew","unreviewed")) {
                    var area=new ShipModelObject(); area.setShipModel(model); area.setDeck(deck); area.setNodeKey(node); area.setObjectType(ShipModelObjectType.FACILITY); area.setDisplayName("INTERNAL "+node); area.setMetadataJson("{\"internal\":\"not public\"}"); em.persist(area); em.flush();
                    if(node.equals("pool")) publicArea=area.getShipModelObjectId(); if(node.equals("crew")) internalArea=area.getShipModelObjectId();
                }
                var mapping=new ShipModelObject(); mapping.setShipModel(model); mapping.setDeck(deck); mapping.setCabin(cabin); mapping.setNodeKey("cabin1"); mapping.setObjectType(ShipModelObjectType.CABIN); em.persist(mapping); em.flush();
                root="/ships/"+shipId+"/models/"+modelId;
            } catch(Exception failure) { throw new IllegalStateException(failure); }
        });
    }

    JsonNode area(UUID id,long revision,String visibility,String label,int expected) throws Exception {
        var body=mapper.createObjectNode().put("visibility",visibility); if(label!=null)body.put("publicLabel",label); else body.putNull("publicLabel");
        var result=mvc.perform(put(root+"/areas/"+id+"/public-disclosure").with(adminAuth).header("If-Match",revision).contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().is(expected)).andReturn();
        return result.getResponse().getContentAsString().isBlank()?null:mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }
    long approve(long revision) throws Exception {
        var result=mvc.perform(post(root+"/public-release/approve").with(adminAuth).header("If-Match",revision).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Synthetic public-safe fixture reviewed\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.snapshotMatches").value(true)).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).path("data").path("revision").asLong();
    }

    @Test void publicProjectionAssetsRevocationAndLiveCabinIdentity() throws Exception {
        mvc.perform(get("/ships/"+shipId+"/public-model")).andExpect(status().isNotFound()).andExpect(header().string("Cache-Control","no-store"));
        area(publicArea,0,"PUBLIC","Hồ bơi",200); area(internalArea,1,"INTERNAL",null,200); long revision=approve(2);
        var result=mvc.perform(get("/ships/"+shipId+"/public-model")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.data.manifest.areas.length()").value(1)).andExpect(jsonPath("$.data.manifest.areas[0].publicLabel").value("Hồ bơi"))
                .andExpect(jsonPath("$.data.cabinMappings[0].cabinId").value(cabinId.toString())).andReturn();
        String body=result.getResponse().getContentAsString();
        for(String secret:List.of("INTERNAL","interiorDetails","metadataJson","serviceDecks","referenceSource","full.glb")) assertFalse(body.contains(secret),secret);
        for(String raw:List.of("full.glb","exterior.glb","deck.glb","public/not-approved.glb"))
            mvc.perform(get("/ships/"+shipId+"/public-model/"+modelId+"/assets/"+raw)).andExpect(status().isNotFound());
        var download=mvc.perform(get("/ships/"+shipId+"/public-model/"+modelId+"/assets/public/exterior.glb"))
                .andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(download)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
        assertTrue(download.getResponse().getContentAsByteArray().length>20);
        mvc.perform(post(root+"/public-release/revoke").with(adminAuth).header("If-Match",revision)).andExpect(status().isOk());
        mvc.perform(get("/ships/"+shipId+"/public-model")).andExpect(status().isNotFound());
        mvc.perform(get("/ships/"+shipId+"/public-model/"+modelId+"/assets/public/exterior.glb")).andExpect(status().isNotFound());
        assertEquals(2,jdbc.queryForObject("SELECT capacity FROM \"Cabin\" WHERE cabin_id=?",Integer.class,cabinId));
        assertEquals("OTHER",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,publicArea));
        assertEquals(4,audits.findByEntityIdOrderByOccurredAtDesc(modelId).size());
    }
    @Test void staleRevisionInvalidLabelsOwnershipAndAdminRoleAreEnforced() throws Exception {
        area(publicArea,0,"PUBLIC","Hồ bơi",200); area(publicArea,0,"PUBLIC","Stale overwrite",409);
        area(publicArea,1,"PUBLIC"," ",422); area(publicArea,1,"INTERNAL","Not null",422);
        assertEquals("Hồ bơi",objects.findById(publicArea).orElseThrow().getPublicLabel());
        assertEquals(1,models.findById(modelId).orElseThrow().getPublicDisclosureRevision());
        mvc.perform(post("/ships/"+UUID.randomUUID()+"/models/"+modelId+"/public-release/approve").with(adminAuth).header("If-Match",1)).andExpect(status().isNotFound());
        var forged=authentication(UsernamePasswordAuthenticationToken.authenticated("non-admin",null,List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("SHIP_MODEL_PUBLIC_REVIEW"))));
        mvc.perform(post(root+"/public-release/approve").with(forged).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()).header("If-Match",1)).andExpect(status().isForbidden());
        mvc.perform(put(root+"/areas/"+publicArea+"/public-disclosure").header("Authorization","Bearer invalid").header("If-Match",1).contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"INTERNAL\"}"))
                .andExpect(status().isUnauthorized());
    }
    @Test void approvalRequiresPublicSafeAssetAndNewerReadyNeverFallsBack() throws Exception {
        var tx=new TransactionTemplate(transactions);
        tx.executeWithoutResult(status->{var model=models.findById(modelId).orElseThrow(); model.setAssetVersion("private-only");
            try { assets.storeZip(key,"private-only",new ByteArrayInputStream(bundle("private-only",false,true))); } catch(Exception e){throw new IllegalStateException(e);} models.save(model);});
        mvc.perform(post(root+"/public-release/approve").with(adminAuth).header("If-Match",0)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PUBLIC_RELEASE_NOT_READY"));
        tx.executeWithoutResult(status->{var model=models.findById(modelId).orElseThrow();model.setAssetVersion("v1");models.save(model);});
        approve(0);
        tx.executeWithoutResult(status->{var source=models.findById(modelId).orElseThrow();source.setStatus(ShipModelStatus.ARCHIVED);models.saveAndFlush(source);var newer=new ShipModel();newer.setShip(source.getShip());newer.setVersion(key+"-new");newer.setStatus(ShipModelStatus.READY);newer.setModelKey(key);newer.setAssetVersion("v2");newer.setAssetRevision("r1");newer.setFileUri(source.getFileUri());newer.setFileFormat("glb");models.saveAndFlush(newer);});
        mvc.perform(get("/ships/"+shipId+"/public-model")).andExpect(status().isNotFound());
        mvc.perform(get("/ships/"+shipId+"/public-model/"+modelId+"/assets/public/exterior.glb")).andExpect(status().isNotFound());
    }
    @Test void publicAssetsNeedAllFilesChecksumsAndSeparateValidPaths() {
        var tx=new TransactionTemplate(transactions);
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(status->{try {assets.storeZip(key,"bad-checksums",new ByteArrayInputStream(bundle("bad-checksums",true,false)));}catch(Exception e){throw new IllegalStateException(e);}}));
        var raw=mapper.createObjectNode(); raw.putObject("assets").put("full","public/raw.glb").put("exterior","exterior.glb");raw.putArray("decks");raw.putObject("publicAssets").put("exterior","public/raw.glb");
        assertThrows(RuntimeException.class,()->assets.publicAssets(raw));
        raw.withObject("/publicAssets").put("exterior","public/../full.glb"); assertThrows(RuntimeException.class,()->assets.publicAssets(raw));
    }
    @Test @Transactional void auditFailureRollsBackAlreadyFlushedBusinessMutation() {
        doAnswer(invocation->{em.flush();throw new org.springframework.dao.DataIntegrityViolationException("Injected audit persistence failure");}).when(audits).saveAndFlush(any());
        try {
            assertThrows(RuntimeException.class,()->disclosure.approve(shipId,modelId,0,"rollback fixture",admin));
            TestTransaction.flagForRollback(); TestTransaction.end(); TestTransaction.start();
            var model=models.findById(modelId).orElseThrow();
            assertEquals(ShipModelPublicReleaseStatus.UNREVIEWED,model.getPublicReleaseStatus()); assertEquals(0,model.getPublicDisclosureRevision()); assertNull(model.getPublicReleaseDigest());
            assertTrue(jdbc.queryForList("SELECT action FROM audit_log WHERE entity_id=?",String.class,modelId).isEmpty());
        } finally { reset(audits); }
    }

    private byte[] bundle(String version,boolean publicAssets,boolean completeChecksums) throws Exception {
        var manifest=mapper.readTree("""
          {"modelId":"PLACEHOLDER","revision":"r1","units":"metre","gltfAxes":{"up":"+Y"},
           "assets":{"full":"full.glb","exterior":"exterior.glb"},
           "decks":[{"id":"deck1","number":1,"name":"Main Deck","nodeName":"deck1","asset":"deck.glb","cabinIds":["cabin1"]}],
           "cabins":[{"id":"cabin1","nodeName":"cabin1","deckId":"deck1","deckNumber":1,"cabinNumber":"101","cabinType":"INTERIOR","capacity":2}],
           "areas":[{"id":"pool","nodeName":"pool","deckId":"deck1","deckNumber":1,"name":"INTERNAL pool","kind":"pool","interiorDetails":["PRIVATE"]},
                    {"id":"crew","nodeName":"crew","deckId":"deck1","deckNumber":1,"name":"INTERNAL crew","kind":"crew"},
                    {"id":"unreviewed","nodeName":"unreviewed","deckId":"deck1","deckNumber":1,"name":"INTERNAL unreviewed","kind":"technical"}]}
          """);
        ((com.fasterxml.jackson.databind.node.ObjectNode)manifest).put("modelId",key);
        if(publicAssets){var section=((com.fasterxml.jackson.databind.node.ObjectNode)manifest).putObject("publicAssets");section.put("exterior","public/exterior.glb");section.putArray("decks").addObject().put("deckId","deck1").put("asset","public/decks/deck1.glb");}
        Map<String,byte[]> entries=new LinkedHashMap<>();entries.put("manifest.json",mapper.writeValueAsBytes(manifest));
        for(String path:List.of("full.glb","exterior.glb","deck.glb"))entries.put(path,glb(path,false));
        if(publicAssets)for(String path:List.of("public/exterior.glb","public/decks/deck1.glb"))entries.put(path,glb(path,true));
        var sums=mapper.createObjectNode();for(var entry:entries.entrySet())if(completeChecksums||!entry.getKey().startsWith("public/"))sums.put(entry.getKey(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(entry.getValue())));
        entries.put("checksums.json",mapper.writeValueAsBytes(sums));
        var output=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(output)){for(var entry:entries.entrySet()){zip.putNextEntry(new ZipEntry("model-assets/"+key+"/"+version+"/"+entry.getKey()));zip.write(entry.getValue());zip.closeEntry();}}
        return output.toByteArray();
    }
    private byte[] glb(String generator,boolean safe) throws Exception {
        var doc=mapper.createObjectNode();doc.putObject("asset").put("version","2.0").put("generator",key+"/"+generator);var nodes=doc.putArray("nodes");for(String name:safe?List.of("pool","cabin1","deck1"):List.of("pool","crew","unreviewed","cabin1","deck1"))nodes.addObject().put("name",name);
        byte[] json=mapper.writeValueAsBytes(doc);int padded=(json.length+3)/4*4;var bytes=ByteBuffer.allocate(20+padded).order(ByteOrder.LITTLE_ENDIAN);bytes.putInt(0x46546c67).putInt(2).putInt(20+padded).putInt(padded).putInt(0x4e4f534a).put(json);while(bytes.hasRemaining())bytes.put((byte)' ');return bytes.array();
    }
}
