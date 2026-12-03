package com.casms.staffing;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Port;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseCruiseType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.ship.repository.ShipRepository;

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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Phase 02 real PostgreSQL 16 + Spring Security HTTP + concurrency integration tests:
 * - P02-AC01: ASM proposes service without suggested deck (deckId=null); visible in view & Ship inbox; wrong-ship deck rejected
 * - P02-AC02: ASM edits & withdraws PENDING proposal with revision check, preserving history (status=WITHDRAWN) & allowing re-propose
 * - P02-AC03: Concurrent HR assignment of one staff member to two services in the same cruise allows at most 1 assignment
 * - P02-AC04: Resource health reports shared physical resource identity (capacityPoolCount=1) and preserves/reports historical staff conflicts
 */
@EnabledIfEnvironmentVariable(named = "CASMS_TEST_POSTGRES_URL", matches = ".+")
@SpringBootTest(
        properties = {
            "spring.datasource.url=${CASMS_TEST_POSTGRES_URL}",
            "spring.datasource.username=${CASMS_TEST_POSTGRES_USERNAME:postgres}",
            "spring.datasource.password=${CASMS_TEST_POSTGRES_PASSWORD:p02-qa-pass}",
            "jwt.secret=p02-test-jwt-secret-key-2026-32bytes-minimum-padding",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class Phase02ShipPlacementAndHrExclusivityPostgresTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private PortRepository portRepository;
    @Autowired private ShipRepository shipRepository;
    @Autowired private DeckRepository deckRepository;
    @Autowired private CruiseRepository cruiseRepository;
    @Autowired private ServiceRepository serviceRepository;

    private User createUser(String prefix, Role role) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(role));
        return userRepository.saveAndFlush(u);
    }

    private String bearer(User u) {
        return "Bearer " + jwt.generateToken(u.getUsername(), u.getUserId());
    }

    private Service createService(String tag) {
        Service s = new Service();
        s.setServiceCode("SVC-" + tag);
        s.setServiceName("Service " + tag);
        s.setServiceType("MD-WELLNESS");
        s.setPrice(new BigDecimal("250000"));
        s.setCurrencyCode("VND");
        s.setStatus(ServiceStatus.ACTIVE);
        s.setRequiresStaff(true);
        s.setDefaultRequiredStaff(2);
        return serviceRepository.saveAndFlush(s);
    }

    @Test
    @DisplayName("P02-AC01 & P02-AC02: Nullable deck proposal, Ship inbox visibility, edit/withdraw history preservation")
    void nullableDeckProposalAndEditWithdrawPreserveRevisionAndHistory() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        User crm = createUser("p02_crm", Role.CRUISE_MANAGER);
        User asm = createUser("p02_asm", Role.ACTIVITY_SERVICE_MANAGER);
        User shipMgr = createUser("p02_shm", Role.SHIP_MANAGER);

        Port port = new Port();
        port.setPortCode("P2-" + tag);
        port.setPortName("Port P02 " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("SP2-" + tag);
        ship.setShipName("Ship P02 " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(120);
        ship.setTotalDecks(2);
        ship = shipRepository.saveAndFlush(ship);

        Ship otherShip = new Ship();
        otherShip.setShipCode("SO2-" + tag);
        otherShip.setShipName("Other Ship " + tag);
        otherShip.setStatus(ShipStatus.READY);
        otherShip.setTotalCapacity(120);
        otherShip.setTotalDecks(1);
        otherShip = shipRepository.saveAndFlush(otherShip);

        Deck otherDeck = new Deck();
        otherDeck.setShip(otherShip);
        otherDeck.setDeckNumber(1);
        otherDeck.setDeckName("Other Deck");
        otherDeck = deckRepository.saveAndFlush(otherDeck);

        Instant dep = Instant.now().plus(15, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-P02-" + tag);
        cruise.setCruiseName("Cruise P02 " + tag);
        cruise.setShip(ship);
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep);
        cruise.setReturnDatetime(dep.plus(3, ChronoUnit.DAYS));
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);

        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", crm.getUserId(), cruise.getCruiseId());
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(cruise_id, work_group, requested_by, assignee_id, request_text, status, revision)
                VALUES (?, 'ASM', ?, ?, 'Phase 02 ASM', 'IN_PROGRESS', 1)
                """, cruise.getCruiseId(), crm.getUserId(), asm.getUserId());
        jdbc.update("""
                INSERT INTO "CruiseStaff"(cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (gen_random_uuid(), ?, ?, 'SHIP_MANAGER', 'ACTIVE', now())
                """, cruise.getCruiseId(), shipMgr.getUserId());

        Service svc = createService("N1-" + tag);

        // Wrong-ship deck rejected
        mvc.perform(post("/cruise/{cruiseId}/service-locations", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(asm))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceId\":\"" + svc.getServiceId() + "\",\"deckId\":\"" + otherDeck.getDeckId() + "\",\"note\":\"Wrong ship\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SERVICE_LOCATION_INVALID"));

        // P02-AC01: Propose WITHOUT deckId (nullable) -> 200 PENDING, deckName null
        mvc.perform(post("/cruise/{cruiseId}/service-locations", cruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(asm))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"serviceId\":\"" + svc.getServiceId() + "\",\"note\":\"Cần khu vực yên tĩnh cho spa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requests[0].serviceId").value(svc.getServiceId().toString()))
                .andExpect(jsonPath("$.data.requests[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.requests[0].deckName").doesNotExist());

        // Visible in Ship Manager inbox despite deck_id IS NULL
        mvc.perform(get("/cruise/service-locations/inbox")
                        .header(HttpHeaders.AUTHORIZATION, bearer(shipMgr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cruiseId == '" + cruise.getCruiseId() + "')].pending").value(1));

        // P02-AC02: Stale revision on updatePending -> 409
        long rev0 = jdbc.queryForObject(
                "SELECT revision FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=? AND service_id=?",
                Long.class, cruise.getCruiseId(), svc.getServiceId());
        mvc.perform(put("/cruise/{cruiseId}/service-locations/{serviceId}", cruise.getCruiseId(), svc.getServiceId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(asm))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":99,\"note\":\"Stale edit\"}"))
                .andExpect(status().isConflict());

        // Valid edit increments revision
        mvc.perform(put("/cruise/{cruiseId}/service-locations/{serviceId}", cruise.getCruiseId(), svc.getServiceId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(asm))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + rev0 + ",\"note\":\"Cập nhật nhu cầu spa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requests[0].note").value("Cập nhật nhu cầu spa"))
                .andExpect(jsonPath("$.data.requests[0].revision").value(rev0 + 1));

        // Withdraw preserves row with status=WITHDRAWN and incremented revision
        mvc.perform(delete("/cruise/{cruiseId}/service-locations/{serviceId}", cruise.getCruiseId(), svc.getServiceId())
                        .param("expectedRevision", String.valueOf(rev0 + 1))
                        .header(HttpHeaders.AUTHORIZATION, bearer(asm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requests[0]").doesNotExist());

        assertEquals("WITHDRAWN", jdbc.queryForObject(
                "SELECT status FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=? AND service_id=?",
                String.class, cruise.getCruiseId(), svc.getServiceId()));
        assertEquals(rev0 + 2, jdbc.queryForObject("""
                SELECT revision FROM "CruiseServiceLocationRequest" WHERE cruise_id=? AND service_id=?
                """, Long.class, cruise.getCruiseId(), svc.getServiceId()));
    }

    @Test
    @DisplayName("P02-AC03 & P02-AC04: Concurrent HR 1-staff-1-service-1-cruise enforcement & shared resource health report")
    void concurrentHrExclusivityAndSharedResourceHealth() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        User crm = createUser("p02h_crm", Role.CRUISE_MANAGER);
        User shm = createUser("p02h_shm", Role.SHIP_MANAGER);
        User hr = createUser("p02h_hr", Role.HR_MANAGER);
        User staff1 = createUser("p02h_st1", Role.ONBOARD_STAFF);
        User legacyConflictStaff = createUser("p02h_leg", Role.ONBOARD_STAFF);

        Port port = new Port();
        port.setPortCode("H2-" + tag);
        port.setPortName("Port H2 " + tag);
        port.setCountryCode("VN");
        port.setTimeZoneId("Asia/Ho_Chi_Minh");
        port.setStatus(PortStatus.ACTIVE);
        port = portRepository.saveAndFlush(port);

        Ship ship = new Ship();
        ship.setShipCode("SH2-" + tag);
        ship.setShipName("Ship H2 " + tag);
        ship.setStatus(ShipStatus.READY);
        ship.setTotalCapacity(150);
        ship.setTotalDecks(2);
        ship = shipRepository.saveAndFlush(ship);

        Deck deck = new Deck();
        deck.setShip(ship);
        deck.setDeckNumber(2);
        deck.setDeckName("Deck 2");
        deck = deckRepository.saveAndFlush(deck);
        jdbc.update("""
                INSERT INTO "Cabin"(cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, is_accessible, status, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'INTERIOR', 2, false, 'AVAILABLE', now(), now())
                """, ship.getShipId(), deck.getDeckId(), "H2C" + tag.substring(0, 4));

        Instant dep = Instant.now().plus(20, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Cruise cruise = new Cruise();
        cruise.setCruiseCode("CR-H2-" + tag);
        cruise.setCruiseName("Cruise H2 " + tag);
        cruise.setShip(ship);
        cruise.setDeparturePort(port);
        cruise.setReturnPort(port);
        cruise.setDepartureDatetime(dep);
        cruise.setReturnDatetime(dep.plus(3, ChronoUnit.DAYS));
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS);
        cruise.setStatus(CruiseStatus.DRAFT);
        cruise = cruiseRepository.saveAndFlush(cruise);

        Service svc1 = createService("H1-" + tag);
        Service svc2 = createService("H2-" + tag);
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy"(service_id, permissions)
                VALUES (?, ARRAY['SERVICE_READ']::text[]), (?, ARRAY['SERVICE_READ']::text[])
                ON CONFLICT (service_id) DO NOTHING
                """, svc1.getServiceId(), svc2.getServiceId());
        jdbc.update("""
                INSERT INTO "CruisePlannedService"(cruise_id, service_id, created_by)
                VALUES (?, ?, ?), (?, ?, ?)
                """, cruise.getCruiseId(), svc1.getServiceId(), crm.getUserId(),
                cruise.getCruiseId(), svc2.getServiceId(), crm.getUserId());
        jdbc.update("""
                INSERT INTO "CruiseServiceOperationalWindow"(cruise_id, service_id, starts_at, ends_at, required_staff_count, status, created_by)
                VALUES (?, ?, ?, ?, 2, 'ACTIVE', ?), (?, ?, ?, ?, 2, 'ACTIVE', ?)
                """, cruise.getCruiseId(), svc1.getServiceId(), java.sql.Timestamp.from(dep.plus(2, ChronoUnit.HOURS)), java.sql.Timestamp.from(dep.plus(4, ChronoUnit.HOURS)), crm.getUserId(),
                cruise.getCruiseId(), svc2.getServiceId(), java.sql.Timestamp.from(dep.plus(2, ChronoUnit.HOURS)), java.sql.Timestamp.from(dep.plus(4, ChronoUnit.HOURS)), crm.getUserId());

        UUID modelId = UUID.randomUUID();
        UUID areaId = UUID.randomUUID();
        UUID terminalId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel"(ship_model_id, ship_id, version, file_uri, file_format, status)
                VALUES (?, ?, '1.0', 's3://p02/model.glb', 'GLB', 'READY')
                """, modelId, ship.getShipId());
        jdbc.update("""
                INSERT INTO "ShipModelObject"(ship_model_object_id, ship_model_id, node_key, display_name, object_type, deck_id, area_usage)
                VALUES (?, ?, ?, 'Shared Wellness Area', 'FACILITY', ?, 'SERVICE')
                """, areaId, modelId, "area_h2_" + tag, deck.getDeckId());
        jdbc.update("""
                INSERT INTO "PosTerminal"(terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, permissions, enabled)
                VALUES (?, ?, ?, ?, 'POS H2', 'hash', ARRAY['SERVICE_READ','SERVICE_REQUEST_EXECUTE']::text[], true)
                """, terminalId, ship.getShipId(), areaId, "POS-" + tag);
        jdbc.update("""
                INSERT INTO "PosTerminalArea"(terminal_id, area_object_id, enabled)
                VALUES (?, ?, true) ON CONFLICT DO NOTHING
                """, terminalId, areaId);

        jdbc.update("""
                INSERT INTO "CruiseStaff"(cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (gen_random_uuid(), ?, ?, 'SHIP_MANAGER', 'ACTIVE', now())
                """, cruise.getCruiseId(), shm.getUserId());
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(cruise_id, work_group, requested_by, assignee_id, request_text, response_text, status, revision)
                VALUES (?, 'ASM', ?, ?, 'Phase 02 H2 ASM', 'Completed', 'COMPLETED', 2)
                """, cruise.getCruiseId(), crm.getUserId(), crm.getUserId());

        UUID reqId = jdbc.queryForObject("""
                INSERT INTO "StaffingRequest"(cruise_id, schedule_revision, requested_by, status, revision, ship_review_workflow, asm_program_workflow, workflow_version)
                VALUES (?, 0, ?, 'PENDING_SHIP_REVIEW', 1, true, true, 'V2')
                RETURNING request_id
                """, UUID.class, cruise.getCruiseId(), crm.getUserId());

        // Ship Manager saves ship plan, places POS, places svc1 & svc2 in the SAME physical area, and advances to SENT_TO_HR
        String shmToken = bearer(shm);
        mvc.perform(put("/cruises/staffing-requests/{reqId}/ship-plan", reqId)
                        .header(HttpHeaders.AUTHORIZATION, shmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1,\"activeAreaIds\":[\"" + areaId + "\"],\"needs\":[{\"areaId\":\"" + areaId + "\",\"positionCode\":\"ONBOARD_STAFF\",\"requiredCount\":1}]}"))
                .andExpect(status().isOk());
        long revAfterPlan = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, reqId);
        mvc.perform(put("/cruises/staffing-requests/{reqId}/area-pos/{areaId}", reqId, areaId)
                        .header(HttpHeaders.AUTHORIZATION, shmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"terminalId\":\"" + terminalId + "\",\"expectedRevision\":" + revAfterPlan + "}"))
                .andExpect(status().isOk());
        long revAfterPos = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, reqId);
        mvc.perform(put("/cruises/staffing-requests/{reqId}/service-placements/{svcId}", reqId, svc1.getServiceId())
                        .header(HttpHeaders.AUTHORIZATION, shmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"areaId\":\"" + areaId + "\",\"terminalId\":\"" + terminalId + "\",\"expectedRevision\":" + revAfterPos + "}"))
                .andExpect(status().isOk());
        long revAfterSvc1 = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, reqId);
        mvc.perform(put("/cruises/staffing-requests/{reqId}/service-placements/{svcId}", reqId, svc2.getServiceId())
                        .header(HttpHeaders.AUTHORIZATION, shmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"areaId\":\"" + areaId + "\",\"terminalId\":\"" + terminalId + "\",\"expectedRevision\":" + revAfterSvc1 + "}"))
                .andExpect(status().isOk());
        long revAfterSvc2 = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, reqId);
        mvc.perform(post("/cruises/staffing-requests/{reqId}/SHIP_CHECKED", reqId)
                        .header(HttpHeaders.AUTHORIZATION, shmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + revAfterSvc2 + ",\"comment\":\"Ship placement ready\"}"))
                .andExpect(status().isOk());
        long hrRev = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, reqId);

        // Seed cross-table historical conflict (StaffingServiceAssignment on svc1 + active CruiseStaffDuty on svc2) -> reported, NOT deleted!
        UUID legacyStaffRow = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseStaff"(cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (?, ?, ?, 'ONBOARD_STAFF', 'ACTIVE', now())
                """, legacyStaffRow, cruise.getCruiseId(), legacyConflictStaff.getUserId());
        jdbc.update("""
                INSERT INTO "StaffingServiceAssignment"(request_id, service_id, cruise_staff_id)
                VALUES (?, ?, ?)
                """, reqId, svc1.getServiceId(), legacyStaffRow);
        jdbc.update("""
                INSERT INTO "CruiseStaffDuty"(duty_id, cruise_staff_id, service_id, assigned_by, assigned_at)
                VALUES (gen_random_uuid(), ?, ?, ?, now())
                """, legacyStaffRow, svc2.getServiceId(), crm.getUserId());

        // Pre-create CruiseStaff membership for staff1 so concurrent threads race directly on service assignment
        jdbc.update("""
                INSERT INTO "CruiseStaff"(cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at)
                VALUES (gen_random_uuid(), ?, ?, 'ONBOARD_STAFF', 'ACTIVE', now())
                """, cruise.getCruiseId(), staff1.getUserId());

        // P02-AC03: Two concurrent HR requests trying to assign staff1 to svc1 AND svc2
        String hrToken = bearer(hr);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> assign1 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mvc.perform(put("/cruises/staffing-requests/{reqId}/service-assignments/{svcId}/{uid}",
                            reqId, svc1.getServiceId(), staff1.getUserId())
                            .header(HttpHeaders.AUTHORIZATION, hrToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedRevision\":" + hrRev + ",\"assigned\":true}"))
                    .andReturn().getResponse().getStatus();
        };
        Callable<Integer> assign2 = () -> {
            ready.countDown();
            start.await(5, TimeUnit.SECONDS);
            return mvc.perform(put("/cruises/staffing-requests/{reqId}/service-assignments/{svcId}/{uid}",
                            reqId, svc2.getServiceId(), staff1.getUserId())
                            .header(HttpHeaders.AUTHORIZATION, hrToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"expectedRevision\":" + hrRev + ",\"assigned\":true}"))
                    .andReturn().getResponse().getStatus();
        };
        Future<Integer> f1 = pool.submit(assign1);
        Future<Integer> f2 = pool.submit(assign2);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        int s1 = f1.get(15, TimeUnit.SECONDS);
        int s2 = f2.get(15, TimeUnit.SECONDS);
        pool.shutdownNow();

        // At most 1 succeeds (200), the other MUST be rejected (409 conflict)
        assertTrue((s1 == 200 && s2 == 409) || (s1 == 409 && s2 == 200),
                "Expected one 200 and one 409, got s1=" + s1 + ", s2=" + s2);

        long staff1ServiceCount = jdbc.queryForObject("""
                SELECT count(*) FROM "StaffingServiceAssignment" sa
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE sa.request_id=? AND cs.user_id=?
                """, Long.class, reqId, staff1.getUserId());
        assertEquals(1L, staff1ServiceCount, "One staff member must only be assigned to 1 service in the same cruise");

        // Even with fresh revision, sequential attempt to assign staff1 to the OTHER service is rejected with 409 STAFF_VOYAGE_SERVICE_CONFLICT
        long latestRev = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, reqId);
        UUID otherSvc = s1 == 200 ? svc2.getServiceId() : svc1.getServiceId();
        mvc.perform(put("/cruises/staffing-requests/{reqId}/service-assignments/{svcId}/{uid}",
                        reqId, otherSvc, staff1.getUserId())
                        .header(HttpHeaders.AUTHORIZATION, hrToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + latestRev + ",\"assigned\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STAFF_VOYAGE_SERVICE_CONFLICT"));

        // P02-AC04: Resource health reports shared physical resource (capacityPoolCount=1) and historical staff conflict (preserved!)
        mvc.perform(get("/cruises/staffing-requests/{reqId}/resource-health", reqId)
                        .header(HttpHeaders.AUTHORIZATION, hrToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sharedPhysicalResources[0].physicalResourceId").value(areaId.toString()))
                .andExpect(jsonPath("$.data.sharedPhysicalResources[0].capacityPoolCount").value(1))
                .andExpect(jsonPath("$.data.sharedPhysicalResources[0].serviceIds.length()").value(2))
                .andExpect(jsonPath("$.data.historicalStaffConflicts[0].userId").value(legacyConflictStaff.getUserId().toString()));

        // Historical cross-table conflict rows were preserved (not auto-deleted)
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM \"StaffingServiceAssignment\" WHERE request_id=? AND cruise_staff_id=?",
                Long.class, reqId, legacyStaffRow));
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM \"CruiseStaffDuty\" WHERE cruise_staff_id=? AND ended_at IS NULL",
                Long.class, legacyStaffRow));
    }
}
