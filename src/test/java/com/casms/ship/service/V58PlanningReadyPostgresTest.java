package com.casms.ship.service;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real PostgreSQL HTTP integration tests for V58/V208 planning-ready master data & APIs:
 * 1. 35 draft shore excursions readable by port with planningReady=true, operationalReady=false, dataOrigin=ESTIMATE
 * 2. 5 supplier menus & 230 supplier-specific items (PRD26-STAR-CAFE vs PRD26-HPT-CAFE different prices for same Product)
 * 3. 18 workforce teams & 330 planningSlots (actualPerson=false, actualRosterCount=0) + PLAN_REQUIREMENT fallback
 * 4. Service supply options & menu options with includePlanning=true vs default false + allowPlanningEstimate on DRAFT cruise
 * 5. credentialType HTTP round-trip (canonicalization, legacy PUT preservation, mismatch rejection)
 * 6. Strict negative gates: unauthorized role 403, ESTIMATE team selection 422, planning draft cannot publish/approve/start
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_PORT", matches = "\\d+")
class V58PlanningReadyPostgresTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwtService;
    @Autowired UserRepository users;

    private User createUser(String prefix, Role role) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 6);
        User u = new User();
        u.setUsername(uniq);
        u.setPasswordHash("$2a$10$dummydummydummydummydummydummydummydummydummydummydum");
        u.setEmail(uniq + "@casms.qa");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(new HashSet<>(Set.of(role)));
        return users.saveAndFlush(u);
    }

    private String bearer(User u) {
        return "Bearer " + jwtService.generateToken(u.getUsername(), u.getUserId());
    }

    @Test
    void v58PlanningReadyReadsAndStrictLiveGates() throws Exception {
        User ops = createUser("v58_ops", Role.OPERATIONS_MANAGER);
        User crm = createUser("v58_crm", Role.CRUISE_MANAGER);
        User asm = createUser("v58_asm", Role.ACTIVITY_SERVICE_MANAGER);
        User passenger = createUser("v58_pax", Role.PASSENGER);

        String opsAuth = bearer(ops);
        String crmAuth = bearer(crm);
        String asmAuth = bearer(asm);
        String paxAuth = bearer(passenger);

        // =========================================================================
        // 1. Shore excursion draft definitions by port (35 planning-ready definitions)
        // =========================================================================
        UUID samplePortId = jdbc.queryForObject("""
                SELECT DISTINCT pda.port_id
                FROM public."ShoreExcursion" se
                JOIN public."MasterDataSourceEvidence" e
                  ON e.entity_kind='PLAN_SHORE' AND e.entity_code=se.excursion_code
                JOIN public."PortDestinationAccess" pda ON pda.destination_id=se.destination_id
                LIMIT 1
                """, UUID.class);
        assertNotNull(samplePortId, "V58 must have at least one port with PLAN_SHORE definitions");

        JsonNode allDefs = mapper.readTree(mvc.perform(get("/shore-excursions/definitions")
                        .header("Authorization", crmAuth)
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data").path("content");
        int planningReadyCount = 0;
        for (JsonNode d : allDefs) {
            if (d.path("planningReady").asBoolean()) {
                planningReadyCount++;
                assertFalse(d.path("operationalReady").asBoolean(), "Estimate-only shore tour without ACTIVE contract must not be operationalReady");
                assertEquals("ESTIMATE", d.path("dataOrigin").asText());
                assertTrue(d.path("returnBufferMinutes").asInt(0) > 0, "returnBufferMinutes must come from schedule template");
            }
        }
        assertEquals(35, planningReadyCount, "All 35 V58 shore tours must be planningReady");

        JsonNode portDefs = mapper.readTree(mvc.perform(get("/shore-excursions/definitions")
                        .header("Authorization", asmAuth)
                        .param("portId", samplePortId.toString())
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data").path("content");
        assertTrue(portDefs.size() >= 1, "Port filter must return planning-ready tours");

        // Negative: PASSENGER cannot read internal shore definitions
        mvc.perform(get("/shore-excursions/definitions")
                        .header("Authorization", paxAuth))
                .andExpect(status().isForbidden());

        // =========================================================================
        // 2. Supplier menus (5 menus, 230 items, supplier-specific prices on same Product)
        // =========================================================================
        Map<String, Object> starCafe = jdbc.queryForMap(
                "SELECT menu_id, supplier_id, service_id FROM public.\"SupplierMenu\" WHERE menu_code='PRD26-STAR-CAFE' AND version=1");
        Map<String, Object> hptCafe = jdbc.queryForMap(
                "SELECT menu_id, supplier_id, service_id FROM public.\"SupplierMenu\" WHERE menu_code='PRD26-HPT-CAFE' AND version=1");

        JsonNode starMenu = mapper.readTree(mvc.perform(get("/suppliers/{sid}/menus/{mid}",
                        starCafe.get("supplier_id"), starCafe.get("menu_id"))
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertTrue(starMenu.path("planningReady").asBoolean());
        assertFalse(starMenu.path("operationalReady").asBoolean());
        assertEquals("ESTIMATE", starMenu.path("dataOrigin").asText());

        JsonNode hptMenu = mapper.readTree(mvc.perform(get("/suppliers/{sid}/menus/{mid}",
                        hptCafe.get("supplier_id"), hptCafe.get("menu_id"))
                        .header("Authorization", asmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertTrue(hptMenu.path("planningReady").asBoolean());
        assertFalse(hptMenu.path("operationalReady").asBoolean());

        // Compare supplier-specific prices on shared Product (OP-PROD-001)
        BigDecimal starPrice = findItemPriceByProductCode(starMenu.path("items"), "OP-PROD-001");
        BigDecimal hptPrice = findItemPriceByProductCode(hptMenu.path("items"), "OP-PROD-001");
        assertNotNull(starPrice, "PRD26-STAR-CAFE must price OP-PROD-001");
        assertNotNull(hptPrice, "PRD26-HPT-CAFE must price OP-PROD-001");
        assertNotEquals(0, starPrice.compareTo(hptPrice), "Two suppliers must hold distinct prices for same Product");

        // Negative: PASSENGER cannot read supplier menus
        mvc.perform(get("/suppliers/{sid}/menus", starCafe.get("supplier_id"))
                        .header("Authorization", paxAuth))
                .andExpect(status().isForbidden());

        // =========================================================================
        // 3. Workforce teams (18 teams, 330 planningSlots with actualPerson=false & actualRosterCount=0)
        // =========================================================================
        Map<String, Object> sampleTeam = jdbc.queryForMap("""
                SELECT team_id, supplier_id, team_code, planned_headcount
                FROM public."SupplierWorkforceTeam"
                WHERE team_code LIKE 'PRD26-%' AND status='ESTIMATE'
                ORDER BY team_code
                LIMIT 1
                """);
        JsonNode teamDetail = mapper.readTree(mvc.perform(get("/suppliers/{sid}/workforce-teams/{tid}",
                        sampleTeam.get("supplier_id"), sampleTeam.get("team_id"))
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertTrue(teamDetail.path("planningReady").asBoolean());
        assertFalse(teamDetail.path("operationalReady").asBoolean());
        assertEquals("ESTIMATE", teamDetail.path("dataOrigin").asText());
        assertEquals(0, teamDetail.path("actualRosterCount").asInt(), "Planning slots must NEVER be counted as active roster");
        assertEquals(((Number) sampleTeam.get("planned_headcount")).intValue(),
                teamDetail.path("planningSlots").size(), "Planning slots count must match plannedHeadcount");
        for (JsonNode slot : teamDetail.path("planningSlots")) {
            assertFalse(slot.path("actualPerson").asBoolean(), "Every planning slot must have actualPerson=false");
        }

        // Verify total 330 planning slots across all 18 PRD26 teams
        Integer totalSlots = jdbc.queryForObject(
                "SELECT count(*) FROM public.\"MasterDataSourceEvidence\" WHERE entity_kind='WORKFORCE_PLAN_SLOT'", Integer.class);
        assertEquals(330, totalSlots);

        // =========================================================================
        // 4. Draft Cruise Planning Flow: includePlanning=true vs false, PLAN_OFFER, PLAN_MENU, PLAN_TEAM, PLAN_REQUIREMENT
        // =========================================================================
        UUID shipId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public."Ship" (ship_id, ship_code, ship_name, total_capacity, total_decks, status, created_at, updated_at)
                VALUES (?, ?, 'V58 Plan Ship 200', 200, 4, 'READY', NOW(), NOW())
                """, shipId, "V58-SHP-" + shipId.toString().substring(0, 6));
        UUID portId = jdbc.queryForObject("SELECT port_id FROM public.\"Port\" WHERE country_code='VN' AND status='ACTIVE' LIMIT 1", UUID.class);
        UUID cafeServiceId = (UUID) starCafe.get("service_id");
        UUID cruiseId = UUID.randomUUID();
        UUID scheduleId = UUID.randomUUID();
        Instant depTs = LocalDate.of(2026, 12, 15).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);
        Instant retTs = LocalDate.of(2026, 12, 20).atStartOfDay().toInstant(java.time.ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO public."Cruise"(
                    cruise_id, cruise_code, cruise_name, ship_id, cruise_type,
                    departure_datetime, return_datetime, departure_port_id, return_port_id,
                    status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, preparation_coordinator_id, revision, created_at, updated_at)
                VALUES (?, ?, 'V58 Planning Draft Cruise', ?, 'MULTI_DAYS', ?, ?, ?, ?,
                        'DRAFT', 'VND', 'VND', 'DOMESTIC', 120, 500000000, ?, 1, NOW(), NOW())
                """, cruiseId, "V58-PLAN-" + cruiseId.toString().substring(0, 6), shipId,
                Timestamp.from(depTs), Timestamp.from(retTs), portId, portId, crm.getUserId());

        jdbc.update("""
                INSERT INTO public."ServiceSchedule"(
                    service_schedule_id, schedule_code, cruise_id, service_id,
                    starts_at, ends_at, location, capacity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Planning Cafe Deck', 50, 'OPEN', NOW(), NOW())
                """, scheduleId, "V58-SS-" + scheduleId.toString().substring(0, 5), cruiseId, cafeServiceId,
                Timestamp.from(depTs.plus(2, ChronoUnit.HOURS)), Timestamp.from(retTs.minus(2, ChronoUnit.HOURS)));

        // Assign Finance/Ship/Operations managers to the draft cruise via HTTP
        User fin = createUser("v58_fin", Role.FINANCE_OFFICER);
        User sm = createUser("v58_sm", Role.SHIP_MANAGER);
        mvc.perform(put("/cruise-plans/{cid}/supplier-workforce/managers", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "financeOfficerId", fin.getUserId(),
                                "shipManagerId", sm.getUserId(),
                                "operationsManagerId", ops.getUserId()))))
                .andExpect(status().isOk());

        // 4a. Workforce options: default (includePlanning=false) excludes ESTIMATE teams; includePlanning=true exposes PLAN_TEAM + PLAN_REQUIREMENT
        JsonNode wfDefault = mapper.readTree(mvc.perform(get("/cruise-plans/{cid}/supplier-workforce/options", cruiseId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        for (JsonNode t : wfDefault.path("teams")) {
            assertNotEquals("ESTIMATE", t.path("dataOrigin").asText(), "Default workforce options must not return ESTIMATE teams");
        }

        JsonNode wfPlan = mapper.readTree(mvc.perform(get("/cruise-plans/{cid}/supplier-workforce/options", cruiseId)
                        .header("Authorization", crmAuth)
                        .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertTrue(wfPlan.path("teams").size() > wfDefault.path("teams").size(),
                "includePlanning=true must expose V58 PLAN_TEAM options on DRAFT cruise");
        boolean foundPlanTeam = false;
        for (JsonNode t : wfPlan.path("teams")) {
            if ("ESTIMATE".equals(t.path("dataOrigin").asText()) && t.path("planningReady").asBoolean()) {
                foundPlanTeam = true;
                assertFalse(t.path("operationalReady").asBoolean());
                assertEquals(0, t.path("actualRosterCount").asInt());
                assertEquals(0, t.path("members").size());
            }
        }
        assertTrue(foundPlanTeam, "At least one PLAN_TEAM option must be present with includePlanning=true");
        assertFalse(wfPlan.path("requirement").isNull(), "PLAN_REQUIREMENT fallback must resolve when no APPROVED requirement matches");

        // Negative: Selecting an ESTIMATE team via live workforce endpoint must be rejected (422)
        UUID planTeamId = (UUID) sampleTeam.get("team_id");
        Long planTeamRev = jdbc.queryForObject(
                "SELECT revision FROM public.\"SupplierWorkforceTeam\" WHERE team_id=?", Long.class, planTeamId);
        mvc.perform(post("/cruise-plans/{cid}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teamId", planTeamId,
                                "expectedTeamRevision", planTeamRev))))
                .andExpect(status().isUnprocessableEntity());

        // Fixture: grant ASM accepted handoff (status=IN_PROGRESS) on this draft cruise so ASM can plan service supply & menus
        jdbc.update("""
                INSERT INTO public."CruiseWorkHandoff"(
                    cruise_id, work_group, requested_by, assignee_id, request_text, status, revision, updated_at)
                VALUES (?, 'ASM', ?, ?, 'V58 draft planning', 'IN_PROGRESS', 1, NOW())
                """, cruiseId, crm.getUserId(), asm.getUserId());

        // 4b. Service supply options: default excludes DRAFT PLAN_OFFER; includePlanning=true exposes PLAN_OFFER
        JsonNode supplyDefault = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/options", cruiseId, scheduleId)
                                .header("Authorization", asmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        for (JsonNode opt : supplyDefault) {
            assertNotEquals("ESTIMATE", opt.path("dataOrigin").asText());
        }

        JsonNode supplyPlan = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/options", cruiseId, scheduleId)
                                .header("Authorization", asmAuth)
                                .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        UUID planOfferId = null;
        for (JsonNode opt : supplyPlan) {
            if ("ESTIMATE".equals(opt.path("dataOrigin").asText()) && opt.path("planningReady").asBoolean()) {
                assertFalse(opt.path("operationalReady").asBoolean());
                planOfferId = UUID.fromString(opt.path("offeringId").asText());
                break;
            }
        }
        assertNotNull(planOfferId, "includePlanning=true must return PLAN_OFFER for cafe service");

        // Negative: Selecting PLAN_OFFER without allowPlanningEstimate=true must be rejected (422)
        mvc.perform(post("/cruise-plans/{cid}/service-supply/{sid}", cruiseId, scheduleId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "offeringId", planOfferId,
                                "quantity", 1))))
                .andExpect(status().isUnprocessableEntity());

        // Happy: Selecting PLAN_OFFER with allowPlanningEstimate=true on DRAFT cruise succeeds
        mvc.perform(post("/cruise-plans/{cid}/service-supply/{sid}", cruiseId, scheduleId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "offeringId", planOfferId,
                                "quantity", 1,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated());

        // 4c. Menu options: default excludes ESTIMATE menu; includePlanning=true exposes PLAN_MENU
        JsonNode menuDefault = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/menu-options", cruiseId, scheduleId)
                                .header("Authorization", asmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data").path("menus");
        for (JsonNode m : menuDefault) {
            assertNotEquals("ESTIMATE", m.path("dataOrigin").asText());
        }

        JsonNode menuPlan = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/menu-options", cruiseId, scheduleId)
                                .header("Authorization", asmAuth)
                                .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data").path("menus");
        boolean foundPlanMenu = false;
        for (JsonNode m : menuPlan) {
            if ("ESTIMATE".equals(m.path("dataOrigin").asText()) && m.path("planningReady").asBoolean()) {
                assertFalse(m.path("operationalReady").asBoolean());
                foundPlanMenu = true;
            }
        }
        assertTrue(foundPlanMenu, "includePlanning=true must expose PLAN_MENU for cafe service");

        // 4d. Strict live gates: DRAFT cruise with PLAN_OFFER cannot submit, approve, open-sale, or start
        long planRev = jdbc.queryForObject("SELECT revision FROM public.\"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);

        // Gate 1: Submit -> 409/422 (business readiness blocked, never 400/404/200)
        int submitStatus = mvc.perform(post("/cruise-plans/{cid}/submit", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedRevision", planRev,
                                "fingerprint", "v58-draft-check",
                                "preparationEvidence", "Attempt submit with planning estimates",
                                "preparationRevisions", Map.of()))))
                .andReturn().getResponse().getStatus();
        assertTrue(submitStatus == 409 || submitStatus == 422,
                "Submit on DRAFT with PLAN_OFFER must return 409/422, got: " + submitStatus);

        // Gate 2: Approve on unsubmitted DRAFT -> 403/409/422 (never 404/200)
        int approveStatus = mvc.perform(post("/cruise-plans/{cid}/approve", cruiseId)
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedRevision", planRev,
                                "fingerprint", "v58-draft-check"))))
                .andReturn().getResponse().getStatus();
        assertTrue(approveStatus == 403 || approveStatus == 409 || approveStatus == 422,
                "Approve on unsubmitted DRAFT must return 403/409/422, got: " + approveStatus);

        // Gate 3: Open-sale on DRAFT -> 403/409/422 (real endpoint /cruise/{cid}/open-sale, never 404/200)
        int openSaleStatus = mvc.perform(post("/cruise/{cid}/open-sale", cruiseId)
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleScope", "CABIN_ONLY",
                                "expectedRevision", planRev))))
                .andReturn().getResponse().getStatus();
        assertTrue(openSaleStatus == 403 || openSaleStatus == 409 || openSaleStatus == 422,
                "Open-sale on DRAFT must return 403/409/422, got: " + openSaleStatus);

        // Gate 4: Start on DRAFT -> 403/409/422 (real endpoint /cruise/{cid}/start, never 404/200!)
        int startStatus = mvc.perform(post("/cruise/{cid}/start", cruiseId)
                        .header("Authorization", opsAuth))
                .andReturn().getResponse().getStatus();
        assertTrue(startStatus == 403 || startStatus == 409 || startStatus == 422,
                "Start on DRAFT must return 403/409/422 at real /cruise/{cid}/start, got: " + startStatus);

        // =========================================================================
        // 5. Supplier Roster credentialType HTTP round-trip & validation
        // =========================================================================
        UUID supplierId = (UUID) sampleTeam.get("supplier_id");
        String uniqueCode = "V58M-" + UUID.randomUUID().toString().substring(0, 6);
        String uniqueRef = "STCW-V58-" + UUID.randomUUID().toString().substring(0, 6);

        // Negative: credentialType provided without credentialReference -> 422
        mvc.perform(post("/suppliers/{sid}/workforce", supplierId)
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "memberCode", uniqueCode + "-BAD",
                                "fullName", "Invalid Missing Ref",
                                "positionCode", "CREW",
                                "credentialType", "STCW_BASIC",
                                "status", "PENDING",
                                "expectedRevision", 0))))
                .andExpect(status().isUnprocessableEntity());

        // Happy: POST with lowercase credentialType -> canonicalized to STCW_BASIC
        JsonNode createdMember = mapper.readTree(mvc.perform(post("/suppliers/{sid}/workforce", supplierId)
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "memberCode", uniqueCode,
                                "fullName", "V58 Roster Test Member",
                                "positionCode", "CREW",
                                "status", "PENDING",
                                "credentialType", "  stcw_basic  ",
                                "credentialReference", uniqueRef,
                                "credentialValidUntil", "2028-12-31",
                                "expectedRevision", 0))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).path("data");
        UUID memberId = UUID.fromString(createdMember.path("memberId").asText());
        assertEquals("STCW_BASIC", createdMember.path("credentialType").asText());

        // Legacy PUT omitting credentialType -> preserves existing STCW_BASIC
        JsonNode updatedMember = mapper.readTree(mvc.perform(put("/suppliers/{sid}/workforce/{mid}", supplierId, memberId)
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "memberCode", uniqueCode,
                                "fullName", "V58 Roster Test Member Updated",
                                "positionCode", "CREW",
                                "status", "PENDING",
                                "credentialReference", uniqueRef,
                                "credentialValidUntil", "2028-12-31",
                                "expectedRevision", createdMember.path("revision").asLong()))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals("STCW_BASIC", updatedMember.path("credentialType").asText(),
                "Legacy PUT omitting credentialType must preserve existing credentialType");

        // Negative: activating a roster member on an unverified V58 supplier is rejected (422)
        mvc.perform(put("/suppliers/{sid}/workforce/{mid}", supplierId, memberId)
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "memberCode", uniqueCode,
                                "fullName", "V58 Roster Test Member Active Attempt",
                                "positionCode", "CREW",
                                "status", "ACTIVE",
                                "credentialReference", uniqueRef,
                                "credentialValidUntil", "2028-12-31",
                                "expectedRevision", updatedMember.path("revision").asLong()))))
                .andExpect(status().isUnprocessableEntity());

        // GET list exposes credentialType
        JsonNode rosterList = mapper.readTree(mvc.perform(get("/suppliers/{sid}/workforce", supplierId)
                        .header("Authorization", opsAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        boolean foundMember = false;
        for (JsonNode m : rosterList) {
            if (memberId.toString().equals(m.path("memberId").asText())) {
                assertEquals("STCW_BASIC", m.path("credentialType").asText());
                foundMember = true;
            }
        }
        assertTrue(foundMember, "GET /suppliers/{sid}/workforce must return credentialType");

        // Cleanup synthetic roster member so V58 supplier roster stays at 0
        jdbc.update("DELETE FROM public.\"SupplierWorkforceMember\" WHERE member_id=?", memberId);
    }

    private BigDecimal findItemPriceByProductCode(JsonNode items, String productCode) {
        if (items == null || !items.isArray()) return null;
        for (JsonNode item : items) {
            if (productCode.equals(item.path("productCode").asText())) {
                assertEquals("VAT_STANDARD", item.path("taxCode").asText());
                return item.path("referenceSalePriceVnd").decimalValue();
            }
        }
        return null;
    }
}
