package com.casms.ship.service;

import com.casms.activity.service.SupplierService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:12345}",
            "jwt.secret=wf-sup-bundle-test-jwt-secret-key-2026-32bytes-min",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class WorkforceSupplierAndServiceBundlePostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired UserRepository userRepository;
    @Autowired PortRepository portRepository;
    @Autowired ShipRepository shipRepository;
    @Autowired CruiseRepository cruiseRepository;
    @Autowired CruiseShipAssignmentPolicy shipAssignmentPolicy;
    @Autowired SupplierService supplierService;

    @Test
    void legacyCaptainRepresentativeDoesNotRejectWholeCrewPackageOrDuplicateCaptain() throws Exception {
        String uniq=UUID.randomUUID().toString().substring(0,8);
        User crm=createUser("crm_crew",Role.CRUISE_MANAGER);
        Ship ship=createShip(uniq,crm.getUserId());
        Cruise cruise=createDraftCruise(ship,crm,uniq);
        UUID supplier=UUID.randomUUID(),contract=UUID.randomUUID(),offering=UUID.randomUUID(),team=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id,supplier_name,supplier_type,status,verification_status,
                    engagement_type,contact_name,created_at,updated_at)
                VALUES (?,?,'CREW_SUPPLY','ACTIVE','VERIFIED','SHORT_TERM','Local test',now(),now())
                """,supplier,"Local crew "+uniq);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id,capability) VALUES (?,'CREW_SUPPLY')",supplier);
        jdbc.update("""
                INSERT INTO "SupplierContract" (contract_id,supplier_id,contract_code,valid_from,valid_to,terms,
                    status,engagement_type,signed_on,document_ref)
                VALUES (?,?,?,current_date-1,current_date+365,'Local fixture','ACTIVE','SHORT_TERM',current_date-1,'Local fixture')
                """,contract,supplier,"LOCAL-CON-"+uniq);
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id,contract_id,offering_code,workforce_position,
                    unit,unit_cost,currency,max_quantity,cost_component,workforce_group,headcount_per_package,
                    role_counts,package_status)
                VALUES (?,?,?,'CAPTAIN','TEAM_DAY',10000000,'VND',1,'ALL_IN','SHIP_CREW',3,
                    '{"CAPTAIN":1,"ENGINEER":1,"DECK_OFFICER":1}'::jsonb,'ACTIVE')
                """,offering,contract,"LOCAL-OFF-"+uniq);
        jdbc.update("""
                INSERT INTO "SupplierWorkforceTeam" (team_id,supplier_id,team_code,team_name,team_type,offering_id,
                    traffic_scope,min_passengers,max_passengers,min_trip_days,max_trip_days,planned_headcount,
                    role_counts,pricing_unit,reference_unit_cost_vnd,evidence,status)
                VALUES (?,?,?,'Local crew','SHIP_CREW',?,'DOMESTIC',0,400,1,30,3,
                    '{"CAPTAIN":1,"ENGINEER":1,"DECK_OFFICER":1}'::jsonb,'TEAM_DAY',10000000,'Local fixture','ACTIVE')
                """,team,supplier,"LOCAL-TEAM-"+uniq,offering);
        String body="{\"teamId\":\""+team+"\",\"expectedTeamRevision\":1}";
        mvc.perform(post("/cruise-plans/{id}/supplier-workforce",cruise.getCruiseId())
                .header(HttpHeaders.AUTHORIZATION,tokenFor(crm)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.headcount").value(3));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"CruiseSupplyAssignment\" WHERE cruise_id=? AND workforce_team_id=?",Integer.class,cruise.getCruiseId(),team));
        // Another full crew package is still blocked by the unique-captain guard.
        UUID second=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierWorkforceTeam" (team_id,supplier_id,team_code,team_name,team_type,offering_id,
                    traffic_scope,min_passengers,max_passengers,min_trip_days,max_trip_days,planned_headcount,
                    role_counts,pricing_unit,reference_unit_cost_vnd,evidence,status)
                SELECT ?,supplier_id,team_code||'-2',team_name,team_type,offering_id,traffic_scope,min_passengers,
                    max_passengers,min_trip_days,max_trip_days,planned_headcount,role_counts,pricing_unit,
                    reference_unit_cost_vnd,evidence,status FROM "SupplierWorkforceTeam" WHERE team_id=?
                """,second,team);
        mvc.perform(post("/cruise-plans/{id}/supplier-workforce",cruise.getCruiseId())
                .header(HttpHeaders.AUTHORIZATION,tokenFor(crm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"teamId\":\""+second+"\",\"expectedTeamRevision\":1}"))
                .andExpect(status().isConflict());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"CruiseSupplyAssignment\" WHERE cruise_id=?",Integer.class,cruise.getCruiseId()));
    }

    @Test
    void simplifyAtomicSaveApplyAndSuccessorPreserveOldEvidence() throws Exception {
        String uniq=UUID.randomUUID().toString().substring(0,8);
        User ops=createUser("ops_simplify",Role.OPERATIONS_MANAGER);
        Ship ship=createShip(uniq,ops.getUserId());
        var body=mapper.createObjectNode();
        body.put("requirementCode","SIM-"+uniq);
        body.put("trafficScope","DOMESTIC"); body.put("maxServicePassengers",300);
        body.put("minCrew",20); body.put("minHousekeeping",10);
        body.putObject("minimumRoleCounts").put("CAPTAIN",1).put("DECK_RATING",19);
        body.put("evidence","Căn cứ định biên thử nghiệm");
        body.put("effectiveFrom","2036-01-01"); body.put("effectiveTo","2036-06-01");
        body.put("intent","SAVE_AND_APPLY");
        // Missing target passes request validation, fails activation after INSERT and rolls back it.
        mvc.perform(post("/workforce-requirements").header(HttpHeaders.AUTHORIZATION,tokenFor(ops))
            .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
            .andExpect(status().isUnprocessableEntity());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"ShipWorkforceRequirement\" WHERE requirement_code=?",Integer.class,"SIM-"+uniq));
        body.put("shipId",ship.getShipId().toString());
        String data=mvc.perform(post("/workforce-requirements").header(HttpHeaders.AUTHORIZATION,tokenFor(ops))
            .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.activatedBy").value(ops.getUserId().toString()))
            .andExpect(jsonPath("$.data.effectiveStatus").value("SCHEDULED"))
            .andReturn().getResponse().getContentAsString();
        JsonNode original=mapper.readTree(data).path("data");
        String id=original.path("requirementId").asText();
        body.put("requirementCode","SIM-NEXT-"+uniq);body.put("effectiveFrom","2036-06-01");body.put("effectiveTo","2036-12-01");
        body.put("expectedRevision",original.path("revision").asLong());
        mvc.perform(post("/workforce-requirements/{id}/successors",id).header(HttpHeaders.AUTHORIZATION,tokenFor(ops))
            .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.data.predecessorId").value(id))
            .andExpect(jsonPath("$.data.businessVersion").value(2));
        mvc.perform(get("/workforce-requirements/{id}",id).header(HttpHeaders.AUTHORIZATION,tokenFor(ops)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(original.path("revision").asLong()))
            .andExpect(jsonPath("$.data.effectiveTo").value("2036-06-01"));
        mvc.perform(put("/workforce-requirements/{id}",id).header(HttpHeaders.AUTHORIZATION,tokenFor(ops))
            .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isConflict());
        User hr=createUser("hr_simplify",Role.HR_MANAGER);
        mvc.perform(post("/workforce-requirements").header(HttpHeaders.AUTHORIZATION,tokenFor(hr))
            .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andExpect(status().isForbidden());
    }

    @Test
    void concurrentSaveAndApplySerializesScopeAndRollsBackTheLosingInsert() throws Exception {
        String uniq=UUID.randomUUID().toString().substring(0,8);
        User ops=createUser("ops_concurrent",Role.OPERATIONS_MANAGER);Ship ship=createShip(uniq,ops.getUserId());
        String auth=tokenFor(ops);
        var ready=new java.util.concurrent.CountDownLatch(2);
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.List<java.util.concurrent.Future<Integer>> results=new java.util.ArrayList<>();
            for(int i=0;i<2;i++) {
                final int index=i;
                results.add(executor.submit(()->{
                    var body=mapper.createObjectNode();body.put("requirementCode","R01-RACE-"+uniq+"-"+index);
                    body.put("shipId",ship.getShipId().toString());body.put("trafficScope","DOMESTIC");
                    body.put("maxServicePassengers",300);body.put("minCrew",20);body.put("minHousekeeping",10);
                    body.putObject("minimumRoleCounts").put("CAPTAIN",1).put("DECK_RATING",19);
                    body.put("evidence","Concurrency test vessel evidence");body.put("effectiveFrom","2036-01-01");
                    body.put("intent","SAVE_AND_APPLY");ready.countDown();
                    assertTrue(start.await(10,java.util.concurrent.TimeUnit.SECONDS));
                    return mvc.perform(post("/workforce-requirements").header(HttpHeaders.AUTHORIZATION,auth)
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString())).andReturn().getResponse().getStatus();
                }));
            }
            assertTrue(ready.await(10,java.util.concurrent.TimeUnit.SECONDS));start.countDown();
            var codes=new java.util.ArrayList<Integer>();
            for(var result:results)codes.add(result.get(20,java.util.concurrent.TimeUnit.SECONDS));
            codes.sort(Integer::compareTo);assertEquals(java.util.List.of(201,409),codes);
        }
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"ShipWorkforceRequirement\" WHERE requirement_code LIKE ?",Integer.class,"R01-RACE-"+uniq+"-%"));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action='WORKFORCE_REQUIREMENT_APPLIED' AND entity_id IN (SELECT requirement_id FROM \"ShipWorkforceRequirement\" WHERE requirement_code LIKE ?)",Integer.class,"R01-RACE-"+uniq+"-%"));
    }

    @Test
    void activeChronologyRequiresRealActivationBeforeHistoricalAsOf() {
        String uniq=UUID.randomUUID().toString().substring(0,8);
        User ops=createUser("ops_history",Role.OPERATIONS_MANAGER);Ship ship=createShip(uniq,ops.getUserId());
        UUID requirement=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipWorkforceRequirement" (requirement_id,requirement_code,ship_id,traffic_scope,
                    max_service_passengers,min_crew,min_housekeeping,minimum_role_counts,evidence,effective_from,status,
                    activated_by,activated_at)
                VALUES (?,?,?,'ALL',300,20,10,'{"CAPTAIN":1}'::jsonb,'Historical test vessel evidence','2000-01-01','ACTIVE',?,now())
                """,requirement,"R01-HIST-"+uniq,ship.getShipId(),ops.getUserId());
        var resolver=new com.casms.historical.HistoricalWorkforceResolver(jdbc);
        var request=new java.util.HashMap<String,Object>();
        request.put("requirement_key","R01-HIST");request.put("voyage_key","R01-V");request.put("ship_id",ship.getShipId().toString());
        request.put("requested_passengers",100);request.put("requested_cabins",0);request.put("required_as_of","2020-01-01");
        assertTrue(resolver.resolveAllWorkforceChains("r01",false,java.util.List.of(),java.util.List.of(request),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of()).resolvedRequirements().isEmpty());
        request.put("required_as_of",java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(1).toString());
        assertEquals(requirement,resolver.resolveAllWorkforceChains("r01",false,java.util.List.of(),java.util.List.of(request),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of()).resolvedRequirements().getFirst().requirementId());
        jdbc.update("UPDATE \"ShipWorkforceRequirement\" SET activated_by=NULL,activated_at=NULL WHERE requirement_id=?",requirement);
        assertTrue(resolver.resolveAllWorkforceChains("r01",false,java.util.List.of(),java.util.List.of(request),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of(),java.util.List.of()).resolvedRequirements().isEmpty());
    }

    private String tokenFor(User user) {
        return "Bearer " + jwt.generateToken(user.getUsername(), user.getUserId());
    }

    private User createUser(String prefix, Role role) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.test");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(role));
        return userRepository.saveAndFlush(u);
    }

    private Ship createShip(String suffix, UUID creatorId) {
        Ship ship = new Ship();
        ship.setShipName("Ship-" + suffix);
        ship.setShipCode("SH-" + suffix.toUpperCase());
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(300);
        ship.setTotalDecks(3);
        ship.setCreatedByShipManagerId(creatorId);
        return shipRepository.saveAndFlush(ship);
    }

    private Cruise createDraftCruise(Ship ship, User coordinator, String suffix) {
        String pUniq = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Port dep = new Port();
        dep.setPortName("Port-Dep-" + pUniq);
        dep.setPortCode("PD" + pUniq);
        dep.setCountryCode("VN");
        dep.setTimeZoneId("Asia/Ho_Chi_Minh");
        dep.setStatus(PortStatus.ACTIVE);
        dep = portRepository.saveAndFlush(dep);

        Instant start = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Cruise c = new Cruise();
        c.setCruiseCode("CR-" + suffix.toUpperCase());
        c.setCruiseName("Cruise-" + suffix);
        c.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        c.setShip(ship);
        c.setDeparturePort(dep);
        c.setReturnPort(dep);
        c.setDepartureDatetime(start);
        c.setReturnDatetime(start.plus(3, ChronoUnit.DAYS));
        c.setStatus(CruiseStatus.DRAFT);
        c = cruiseRepository.saveAndFlush(c);
        jdbc.update("""
                UPDATE "Cruise"
                SET preparation_coordinator_id=?, planned_scope='DOMESTIC', sale_currency='VND', operating_budget_vnd=50000000
                WHERE cruise_id=?
                """, coordinator.getUserId(), c.getCruiseId());
        return c;
    }

    @Test
    @DisplayName("Task 1 & 2: Workforce requirement approval (422 target blocker, direct ESTIMATE approval, overlap 409) & Supplier group lock")
    void workforceApprovalAndSupplierGroupLock() throws Exception {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User ops = createUser("ops_wf", Role.OPERATIONS_MANAGER);
        String opsToken = tokenFor(ops);
        Ship ship = createShip(uniq, ops.getUserId());
        UUID shipId = ship.getShipId();

        // 1a. ESTIMATE without shipId/shipTypeId -> canApprove=false, blocker=WORKFORCE_REQUIREMENT_TARGET_REQUIRED, approve returns 422
        UUID missingTargetReqId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipWorkforceRequirement" (
                    requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope,
                    max_service_passengers, min_crew, min_housekeeping, minimum_role_counts,
                    credential_requirements, evidence, effective_from, status
                ) VALUES (?, ?, 1, NULL, NULL, 'DOMESTIC', 300, 20, 10, '{"CAPTAIN":1,"DECK_RATING":19}'::jsonb,
                          '{}'::jsonb, 'Căn cứ thử nghiệm', ?, 'ESTIMATE')
                """, missingTargetReqId, "WF-MISS-" + uniq, Date.valueOf(LocalDate.now()));

        mvc.perform(get("/workforce-requirements/{id}", missingTargetReqId)
                        .header(HttpHeaders.AUTHORIZATION, opsToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEdit").value(true))
                .andExpect(jsonPath("$.data.canApprove").value(false))
                .andExpect(jsonPath("$.data.blockers", hasItem("WORKFORCE_REQUIREMENT_TARGET_REQUIRED")));

        mvc.perform(post("/workforce-requirements/{id}/approve", missingTargetReqId)
                        .header(HttpHeaders.AUTHORIZATION, opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("WORKFORCE_REQUIREMENT_TARGET_REQUIRED"));

        // 1b. Complete ESTIMATE with valid shipId -> canApprove=true, OPS approves directly without re-entering!
        UUID readyEstimateId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipWorkforceRequirement" (
                    requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope,
                    max_service_passengers, min_crew, min_housekeeping, minimum_role_counts,
                    credential_requirements, evidence, effective_from, status
                ) VALUES (?, ?, 1, NULL, ?, 'DOMESTIC', 300, 20, 10, '{"CAPTAIN":1,"DECK_RATING":19}'::jsonb,
                          '{}'::jsonb, 'Định biên chuẩn theo tàu', ?, 'ESTIMATE')
                """, readyEstimateId, "WF-OK-" + uniq, shipId, Date.valueOf(LocalDate.now()));

        mvc.perform(post("/workforce-requirements/{id}/approve", readyEstimateId)
                        .header(HttpHeaders.AUTHORIZATION, opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.canEdit").value(false))
                .andExpect(jsonPath("$.data.canApprove").value(false));

        // 1c. Overlapping DRAFT requirement on same shipId + scope + pax -> 409 WORKFORCE_REQUIREMENT_SCOPE_OVERLAP
        UUID overlapId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipWorkforceRequirement" (
                    requirement_id, requirement_code, revision, ship_type_id, ship_id, traffic_scope,
                    max_service_passengers, min_crew, min_housekeeping, minimum_role_counts,
                    credential_requirements, evidence, effective_from, status
                ) VALUES (?, ?, 1, NULL, ?, 'DOMESTIC', 300, 20, 10, '{"CAPTAIN":1,"DECK_RATING":19}'::jsonb,
                          '{}'::jsonb, 'Định biên trùng phạm vi', ?, 'DRAFT')
                """, overlapId, "WF-OVL-" + uniq, shipId, Date.valueOf(LocalDate.now().plusDays(1)));

        mvc.perform(post("/workforce-requirements/{id}/approve", overlapId)
                        .header(HttpHeaders.AUTHORIZATION, opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFORCE_REQUIREMENT_SCOPE_OVERLAP"));

        // 2a. Supplier WITH historical data (even an expired contract) cannot switch group -> 409 SUPPLIER_GROUP_LOCKED
        UUID lockedSupplierId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, supplier_type, status, verification_status, engagement_type, contact_name, created_at, updated_at)
                VALUES (?, ?, 'SERVICE', 'ACTIVE', 'VERIFIED', 'LONG_TERM', 'Contact A', now(), now())
                """, lockedSupplierId, "Locked Supplier " + uniq);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'ONBOARD_SERVICE')", lockedSupplierId);
        jdbc.update("""
                INSERT INTO "SupplierContract" (supplier_id, contract_code, version, status, engagement_type, valid_from, valid_to, terms, created_by)
                VALUES (?, ?, 1, 'EXPIRED', 'LONG_TERM', ?, ?, 'Historical contract terms', ?)
                """, lockedSupplierId, "CTR-EXP-" + uniq,
                Date.valueOf(LocalDate.now().minusMonths(6)), Date.valueOf(LocalDate.now().minusMonths(1)), ops.getUserId());

        var readinessLocked = supplierService.readiness(lockedSupplierId);
        assertTrue(readinessLocked.groupLocked());
        assertTrue(readinessLocked.groupLockReasons().contains("HAS_SUPPLIER_CONTRACTS"));

        mvc.perform(put("/suppliers/{id}/classification", lockedSupplierId)
                        .header(HttpHeaders.AUTHORIZATION, opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"engagementType":"LONG_TERM","capabilities":["CREW_SUPPLY"]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLIER_GROUP_LOCKED"))
                .andExpect(jsonPath("$.details.groupLocked").value(true));

        // 2b. Fresh supplier WITHOUT any business data CAN switch group cleanly
        UUID freshSupplierId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, supplier_type, status, verification_status, engagement_type, contact_name, created_at, updated_at)
                VALUES (?, ?, 'SERVICE', 'ACTIVE', 'VERIFIED', 'SHORT_TERM', 'Contact B', now(), now())
                """, freshSupplierId, "Fresh Supplier " + uniq);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, 'ONBOARD_SERVICE')", freshSupplierId);

        assertFalse(supplierService.readiness(freshSupplierId).groupLocked());
        mvc.perform(put("/suppliers/{id}/classification", freshSupplierId)
                        .header(HttpHeaders.AUTHORIZATION, opsToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"engagementType":"LONG_TERM","capabilities":["INSURANCE"]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.supplierGroup").value("INSURANCE"))
                .andExpect(jsonPath("$.data.groupLocked").value(false));
    }

    @Test
    @DisplayName("Task 3 & 4: Manager assignment idempotent no-op after dispatch & DRAFT V3 ship change policy")
    void managerAssignmentNoOpAndShipChangePolicy() throws Exception {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User crm = createUser("crm_mgr", Role.CRUISE_MANAGER);
        User fin = createUser("fin_mgr", Role.FINANCE_OFFICER);
        User shipMgr = createUser("sm_mgr", Role.SHIP_MANAGER);
        User opsMgr = createUser("ops_mgr", Role.OPERATIONS_MANAGER);
        User opsMgr2 = createUser("ops_mgr2", Role.OPERATIONS_MANAGER);
        // Current manager eligibility requires an actual active Employee, not only an active User.
        for (User manager : java.util.List.of(fin, shipMgr, opsMgr, opsMgr2)) {
            jdbc.update("""
                    INSERT INTO "Employee" (user_id,employee_code,full_name,status,created_by)
                    VALUES (?,?,?,'ACTIVE',?)
                    """,manager.getUserId(),"EMP-"+manager.getUsername(),manager.getUsername(),crm.getUserId());
        }
        String crmToken = tokenFor(crm);

        Ship ship1 = createShip(uniq + "1", opsMgr.getUserId());
        Ship ship2 = createShip(uniq + "2", opsMgr.getUserId());
        Cruise cruise = createDraftCruise(ship1, crm, uniq);

        // Assign 3 managers BEFORE dispatch -> 200 OK
        String assignBody = """
                {"financeOfficerId":"%s","shipManagerId":"%s","operationsManagerId":"%s"}
                """.formatted(fin.getUserId(), shipMgr.getUserId(), opsMgr.getUserId());
        mvc.perform(put("/cruise-plans/{id}/supplier-workforce/managers", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEditManagers").value(true));

        // Simulate dispatched StaffingRequest (PENDING_ASM)
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id, cruise_id, schedule_revision, status, revision, requested_by, workflow_version, asm_program_workflow)
                VALUES (?, ?, 1, 'PENDING_ASM', 0, ?, 'V3', true)
                """, UUID.randomUUID(), cruise.getCruiseId(), crm.getUserId());

        // Saving the EXACT SAME 3 current managers after dispatch -> 200 OK (no-op, no 409!)
        mvc.perform(put("/cruise-plans/{id}/supplier-workforce/managers", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canEditManagers").value(false))
                .andExpect(jsonPath("$.data.managerEditBlockers", hasItem("CRUISE_STAFFING_ALREADY_DISPATCHED")));

        // Trying to actually CHANGE operationsManagerId after dispatch -> 409 CRUISE_STAFFING_ALREADY_DISPATCHED
        String changeBody = """
                {"financeOfficerId":"%s","shipManagerId":"%s","operationsManagerId":"%s"}
                """.formatted(fin.getUserId(), shipMgr.getUserId(), opsMgr2.getUserId());
        mvc.perform(put("/cruise-plans/{id}/supplier-workforce/managers", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(changeBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRUISE_STAFFING_ALREADY_DISPATCHED"));

        // Task 4: Ship change policy on a clean DRAFT V3 cruise (0 bookings, no active staffing, has V3 SERVICE_BUNDLE)
        Cruise draftV3 = createDraftCruise(ship1, crm, uniq + "v3");
        jdbc.update("""
                INSERT INTO "TourPackage" (tour_package_id, package_code, package_name, price, currency_code, package_type, status, owner_cruise_id, commercial_model, max_sale_quantity, commercial_revision, created_at, updated_at)
                VALUES (?, ?, 'V3 Bundle', 500000, 'VND', 'ADD_ON', 'INACTIVE', ?, 'SERVICE_BUNDLE', 20, 1, now(), now())
                """, UUID.randomUUID(), "PK-V3-" + uniq, draftV3.getCruiseId());

        var safetyDraft = shipAssignmentPolicy.assess(draftV3.getCruiseId(), ship2.getShipId(), "CHANGE");
        assertTrue(safetyDraft.canProceed(), "DRAFT V3 cruise with 0 bookings should allow ship change: " + safetyDraft.blockers());
        assertFalse(safetyDraft.postChangeReviewItems().isEmpty());

        // Add a Confirmed booking -> MUST block with CONFIRMED_BOOKINGS in actionableBlockers
        User passenger = createUser("pax_bk", Role.PASSENGER);
        jdbc.update("""
                INSERT INTO "Booking" (booking_id, booking_reference, cruise_id, booked_by_user_id, booking_status, agreed_fare_amount, currency, required_deposit_amount, created_at)
                VALUES (?, ?, ?, ?, 'Confirmed', 1000000, 'VND', 200000, now())
                """, UUID.randomUUID(), "BK-" + uniq, draftV3.getCruiseId(), passenger.getUserId());

        var safetyBooked = shipAssignmentPolicy.assess(draftV3.getCruiseId(), ship2.getShipId(), "CHANGE");
        assertFalse(safetyBooked.canProceed());
        assertTrue(safetyBooked.blockingCategories().contains("CONFIRMED_BOOKINGS"));
        assertTrue(safetyBooked.actionableBlockers().stream().anyMatch(b -> "CONFIRMED_BOOKINGS".equals(b.code())));
    }

    @Test
    void shipReviewReadsIncompleteV3PlanThroughRealPostgresAndScopedHttp() throws Exception {
        String uniq=UUID.randomUUID().toString().substring(0,8);
        User crm=createUser("crm_review",Role.CRUISE_MANAGER);
        Ship ship=createShip(uniq,crm.getUserId());
        Cruise cruise=createDraftCruise(ship,crm,uniq);
        UUID request=UUID.randomUUID(),service=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id,cruise_id,schedule_revision,status,revision,requested_by,
                    workflow_version,asm_program_workflow,ship_review_workflow)
                VALUES (?,?,1,'PENDING_SHIP_REVIEW',0,?,'V3',true,true)
                """,request,cruise.getCruiseId(),crm.getUserId());
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,price,currency_code,
                    unit_code,status,created_at,updated_at)
                VALUES (?,?,'Local review service','SPA',250000,'VND','SESSION','ACTIVE',now(),now())
                """,service,"REV-"+uniq);
        jdbc.update("INSERT INTO \"CruisePlannedService\" (cruise_id,service_id) VALUES (?,?)",cruise.getCruiseId(),service);
        UUID model=UUID.randomUUID(),deck=UUID.randomUUID(),area=UUID.randomUUID(),terminal=UUID.randomUUID();
        jdbc.update("INSERT INTO \"Deck\" (deck_id,ship_id,deck_number,deck_name,created_at,updated_at) VALUES (?,?,1,'Review deck',now(),now())",deck,ship.getShipId());
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id,ship_id,version,file_uri,file_format,status)
                VALUES (?,?,'1','https://casms.test/review.glb','GLB','READY')
                """,model,ship.getShipId());
        jdbc.update("""
                INSERT INTO "ShipModelObject" (ship_model_object_id,ship_model_id,node_key,display_name,object_type,deck_id,area_usage)
                VALUES (?,?,'REVIEW','Review area','FACILITY',?,'SERVICE')
                """,area,model,deck);
        jdbc.update("""
                INSERT INTO "PosTerminal" (terminal_id,ship_id,area_object_id,terminal_code,terminal_name,secret_hash,permissions,enabled)
                VALUES (?,?,?,?,'Review POS','local-only',ARRAY['SERVICE_READ']::text[],true)
                """,terminal,ship.getShipId(),area,"POS-REV-"+uniq);
        jdbc.update("INSERT INTO \"PosTerminalArea\" (terminal_id,area_object_id,enabled) VALUES (?,?,true)",terminal,area);
        jdbc.update("INSERT INTO \"StaffingActiveArea\" (request_id,area_id,terminal_id) VALUES (?,?,?)",request,area,terminal);
        mvc.perform(get("/cruises/staffing-requests/{id}/review-details",request)
                .header(HttpHeaders.AUTHORIZATION,tokenFor(crm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.request.cruiseId").value(cruise.getCruiseId().toString()))
                .andExpect(jsonPath("$.data.plannedServices",hasSize(1)))
                .andExpect(jsonPath("$.data.areas",hasSize(1)))
                .andExpect(jsonPath("$.data.terminalOptions",hasSize(1)));
    }

    @Test
    @DisplayName("Tasks 5–11: V3 Service Bundle auto-code, component-options without ServiceSchedule, template reuse, revision CRUD, V3 ASM handoff & atomic service removal")
    void v3ServiceBundlesTemplatesHandoffAndRemoval() throws Exception {
        String uniq = UUID.randomUUID().toString().substring(0, 8);
        User crm = createUser("crm_bnd", Role.CRUISE_MANAGER);
        User asm = createUser("asm_bnd", Role.ACTIVITY_SERVICE_MANAGER);
        String asmToken = tokenFor(asm);

        Ship ship = createShip(uniq, crm.getUserId());
        Cruise cruise = createDraftCruise(ship, crm, uniq);

        // Assign ASM handoff IN_PROGRESS
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff" (cruise_id, work_group, status, requested_by, assignee_id, request_text, revision, updated_at)
                VALUES (?, 'ASM', 'IN_PROGRESS', ?, ?, 'Chuẩn bị chương trình V3', 1, now())
                """, cruise.getCruiseId(), crm.getUserId(), asm.getUserId());

        // Create a master Service and attach ONLY via CruisePlannedService (NO ServiceSchedule!)
        UUID serviceId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (service_id, service_code, service_name, service_type, price, currency_code, unit_code, status, created_at, updated_at)
                VALUES (?, ?, ?, 'SPA', 250000, 'VND', 'SESSION', 'ACTIVE', now(), now())
                """, serviceId, "SV-" + uniq, "Spa Signature " + uniq);
        jdbc.update("""
                INSERT INTO "CruisePlannedService" (cruise_id, service_id) VALUES (?, ?)
                """, cruise.getCruiseId(), serviceId);

        // Task 7: component-options returns this planned service as eligible even with 0 ServiceSchedules
        mvc.perform(get("/cruise-plans/{id}/service-packages/component-options", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, asmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.resourceId=='" + serviceId + "')].eligible", hasItem(true)))
                .andExpect(jsonPath("$.data[?(@.resourceId=='" + serviceId + "')].fulfillmentMode", hasItem("SERVICE_ONLY")))
                .andExpect(jsonPath("$.data[?(@.resourceId=='" + serviceId + "')].priceStatus", hasItem("ESTIMATED")));

        // Task 6 & 9: Create bundle WITHOUT packageCode -> auto-generates PK-xxxx, computes gross/discount/net
        MvcResult created = mvc.perform(post("/cruise-plans/{id}/service-packages", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, asmToken)
                        .header("Idempotency-Key", "bundle-create-" + uniq)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "packageName": "Gói Thư Giãn V3",
                                  "description": "Gói dịch vụ không cần nhập mã",
                                  "maxSaleQuantity": 30,
                                  "voucherType": "PERCENT",
                                  "voucherValue": 10,
                                  "components": [
                                    {"kind": "SERVICE", "resourceId": "%s", "quantityLimit": 2, "unitCode": "SESSION"}
                                  ]
                                }
                                """.formatted(serviceId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.packageCode", startsWith("PK-")))
                .andExpect(jsonPath("$.data.grossPrice").value(500000))
                .andExpect(jsonPath("$.data.discountAmount").value(50000))
                .andExpect(jsonPath("$.data.netPrice").value(450000))
                .andExpect(jsonPath("$.data.priceStatus").value("ESTIMATED"))
                .andReturn();

        JsonNode createdData = mapper.readTree(created.getResponse().getContentAsString()).path("data");
        UUID bundleId = UUID.fromString(createdData.path("packageId").asText());
        String generatedCode = createdData.path("packageCode").asText();

        // Task 9: Update increments commercialRevision & keeps packageCode immutable
        mvc.perform(put("/cruise-plans/{id}/service-packages/{pkgId}", cruise.getCruiseId(), bundleId)
                        .header(HttpHeaders.AUTHORIZATION, asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "packageCode": "TRY-CHANGE-CODE",
                                  "packageName": "Gói Thư Giãn V3 Updated",
                                  "description": "Updated desc",
                                  "maxSaleQuantity": 25,
                                  "expectedRevision": 1,
                                  "voucherType": "FIXED",
                                  "voucherValue": 100000,
                                  "components": [
                                    {"kind": "SERVICE", "resourceId": "%s", "quantityLimit": 2, "unitCode": "SESSION"}
                                  ]
                                }
                                """.formatted(serviceId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.packageCode").value(generatedCode))
                .andExpect(jsonPath("$.data.commercialRevision").value(2))
                .andExpect(jsonPath("$.data.netPrice").value(400000));

        // Task 8: Catalog template reuse (compatible vs incompatible)
        UUID compatTplId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "TourPackage" (tour_package_id, package_code, package_name, description, price, currency_code, package_type, status, created_at, updated_at)
                VALUES (?, ?, 'Mẫu Spa Tương Thích', 'Template desc', 250000, 'VND', 'ADD_ON', 'ACTIVE', now(), now())
                """, compatTplId, "TPL-OK-" + uniq);
        jdbc.update("""
                INSERT INTO "TourPackageService" (tour_package_id, service_id, benefit_type, quantity_limit, unit_code, owner_scope, usage_period, overage_policy)
                VALUES (?, ?, 'INCLUDED', 1, 'SESSION', 'PASSENGER', 'PER_PACKAGE', 'BLOCK')
                """, compatTplId, serviceId);

        mvc.perform(post("/cruise-plans/{id}/service-packages/from-template/{tplId}", cruise.getCruiseId(), compatTplId)
                        .header(HttpHeaders.AUTHORIZATION, asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxSaleQuantity\": 15}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.packageCode", startsWith("PK-")))
                .andExpect(jsonPath("$.data.packageName").value("Mẫu Spa Tương Thích"));

        // Incompatible template (requires a service NOT on this cruise) -> 422 SERVICE_PACKAGE_TEMPLATE_COMPONENTS_MISSING
        UUID otherSvcId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (service_id, service_code, service_name, service_type, price, currency_code, unit_code, status, created_at, updated_at)
                VALUES (?, ?, 'Other Service', 'SPA', 100000, 'VND', 'UNIT', 'ACTIVE', now(), now())
                """, otherSvcId, "SV-OTH-" + uniq);
        UUID incompatTplId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "TourPackage" (tour_package_id, package_code, package_name, price, currency_code, package_type, status, created_at, updated_at)
                VALUES (?, ?, 'Mẫu Thiếu Thành Phần', 100000, 'VND', 'ADD_ON', 'ACTIVE', now(), now())
                """, incompatTplId, "TPL-MISS-" + uniq);
        jdbc.update("""
                INSERT INTO "TourPackageService" (tour_package_id, service_id, benefit_type, quantity_limit, unit_code, owner_scope, usage_period, overage_policy)
                VALUES (?, ?, 'INCLUDED', 1, 'UNIT', 'PASSENGER', 'PER_PACKAGE', 'BLOCK')
                """, incompatTplId, otherSvcId);

        mvc.perform(post("/cruise-plans/{id}/service-packages/from-template/{tplId}", cruise.getCruiseId(), incompatTplId)
                        .header(HttpHeaders.AUTHORIZATION, asmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxSaleQuantity\": 10}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SERVICE_PACKAGE_TEMPLATE_COMPONENTS_MISSING"))
                .andExpect(jsonPath("$.details.missingComponents", hasSize(1)));

        // Task 11: DELETE /cruise-plans/{id}/services/{serviceId} blocked while referenced in active/draft bundle -> 409 CRUISE_SERVICE_IN_USE_BY_PACKAGE
        long rev = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruise.getCruiseId());
        mvc.perform(delete("/cruise-plans/{id}/services/{svcId}", cruise.getCruiseId(), serviceId)
                        .header(HttpHeaders.AUTHORIZATION, asmToken)
                        .header("If-Match", rev))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRUISE_SERVICE_IN_USE_BY_PACKAGE"))
                .andExpect(jsonPath("$.details.affectedPackages", hasSize(greaterThanOrEqualTo(1))));

        // Cancel both bundles on cruise, then DELETE /services/{serviceId} succeeds atomically & preserves master Service!
        jdbc.update("UPDATE \"TourPackage\" SET status='CANCELLED' WHERE owner_cruise_id=?", cruise.getCruiseId());
        mvc.perform(delete("/cruise-plans/{id}/services/{svcId}", cruise.getCruiseId(), serviceId)
                        .header(HttpHeaders.AUTHORIZATION, asmToken)
                        .header("If-Match", rev))
                .andExpect(status().isOk());

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"CruisePlannedService\" WHERE cruise_id=? AND service_id=?",
                Integer.class, cruise.getCruiseId(), serviceId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM \"Service\" WHERE service_id=?", Integer.class, serviceId),
                "Master Service definition must never be deleted");
    }
}
