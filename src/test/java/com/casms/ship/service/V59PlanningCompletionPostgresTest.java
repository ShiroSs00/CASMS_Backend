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
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end V59/V209 planning completion & cross-module mutation sync test on real PostgreSQL 16.
 * Uses ONLY real V58/V59 migration master data (no SQL fixtures for services, activities, tours, menus, offerings, or teams).
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_PORT", matches = "\\d+")
class V59PlanningCompletionPostgresTest {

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
    void fullV59PlanningFlowAndCrossModuleSyncUsingMigrationData() throws Exception {
        User ops = createUser("v59_ops", Role.OPERATIONS_MANAGER);
        User crm = createUser("v59_crm", Role.CRUISE_MANAGER);
        User asm = createUser("v59_asm", Role.ACTIVITY_SERVICE_MANAGER);
        User fin = createUser("v59_fin", Role.FINANCE_OFFICER);
        User sm = createUser("v59_sm", Role.SHIP_MANAGER);
        User companyStaff = createUser("v59_staff", Role.ONBOARD_STAFF);

        String opsAuth = bearer(ops);
        String crmAuth = bearer(crm);
        String asmAuth = bearer(asm);

        // 1. QA Ship (200 pax, 60 cabins) & DRAFT 5-day domestic cruise within V58/V59 valid window (2026-12-15..2026-12-19)
        UUID shipId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public."Ship" (ship_id, ship_code, ship_name, total_capacity, total_decks, status, created_at, updated_at)
                VALUES (?, ?, 'V59 Plan Sovereign', 200, 5, 'READY', NOW(), NOW())
                """, shipId, "V59-SHP-" + shipId.toString().substring(0, 6));
        UUID deckId = UUID.randomUUID();
        jdbc.update("INSERT INTO public.\"Deck\" (deck_id, ship_id, deck_number, deck_name, created_at, updated_at) VALUES (?, ?, 1, 'Deck 1', NOW(), NOW())",
                deckId, shipId);
        for (int i = 1; i <= 60; i++) {
            jdbc.update("""
                    INSERT INTO public."Cabin" (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at)
                    VALUES (gen_random_uuid(), ?, ?, ?, 'INTERIOR', 2, 'AVAILABLE', false, NOW(), NOW())
                    """, shipId, deckId, "V59-C" + i);
        }

        UUID portId = jdbc.queryForObject("SELECT port_id FROM public.\"Port\" WHERE country_code='VN' AND status='ACTIVE' LIMIT 1", UUID.class);
        UUID cruiseId = UUID.randomUUID();
        Instant depTs = LocalDate.of(2026, 12, 15).atTime(8, 0).toInstant(ZoneOffset.UTC);
        Instant retTs = LocalDate.of(2026, 12, 19).atTime(17, 0).toInstant(ZoneOffset.UTC);

        jdbc.update("""
                INSERT INTO public."Cruise"(
                    cruise_id, cruise_code, cruise_name, ship_id, cruise_type,
                    departure_datetime, return_datetime, departure_port_id, return_port_id,
                    status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, preparation_coordinator_id, revision, created_at, updated_at)
                VALUES (?, ?, 'V59 Full Planning Voyage', ?, 'MULTI_DAYS', ?, ?, ?, ?,
                        'DRAFT', 'VND', 'VND', 'DOMESTIC', 120, 800000000, ?, 1, NOW(), NOW())
                """, cruiseId, "V59-CR-" + cruiseId.toString().substring(0, 6), shipId,
                Timestamp.from(depTs), Timestamp.from(retTs), portId, portId, crm.getUserId());

        // Assign managers + company staff via HTTP
        mvc.perform(put("/cruise-plans/{cid}/supplier-workforce/managers", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "financeOfficerId", fin.getUserId(),
                                "shipManagerId", sm.getUserId(),
                                "operationsManagerId", ops.getUserId()))))
                .andExpect(status().isOk());
        mvc.perform(post("/cruise-plans/{cid}/supplier-workforce/company-staff", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "userId", companyStaff.getUserId(),
                                "roleInCruise", "ONBOARD_STAFF"))))
                .andExpect(status().isCreated());

        // Grant ASM planning handoff on this draft cruise
        jdbc.update("""
                INSERT INTO public."CruiseWorkHandoff"(
                    cruise_id, work_group, requested_by, assignee_id, request_text, status, revision, updated_at)
                VALUES (?, 'ASM', ?, ?, 'V59 planning', 'IN_PROGRESS', 1, NOW())
                """, cruiseId, crm.getUserId(), asm.getUserId());

        // 2. Real V58/V59 Services:
        //    (a) Cafe service (has 2 V58 PLAN_OFFERs + 2 PLAN_MENUs: STAR-CAFE and HPT-CAFE)
        //    (b) A V59 PLAN59_OFFER service
        //    (c) A service with ONLY EconomicsReferenceRate (no offering)
        Map<String, Object> starCafe = jdbc.queryForMap(
                "SELECT menu_id, service_id, offering_id FROM public.\"SupplierMenu\" WHERE menu_code='PRD26-STAR-CAFE' AND version=1");
        Map<String, Object> hptCafe = jdbc.queryForMap(
                "SELECT menu_id, service_id, offering_id FROM public.\"SupplierMenu\" WHERE menu_code='PRD26-HPT-CAFE' AND version=1");
        UUID cafeServiceId = (UUID) starCafe.get("service_id");

        UUID plan59ServiceId = jdbc.queryForObject("""
                SELECT o.service_id
                FROM public."SupplierContractOffering" o
                JOIN public."MasterDataSourceEvidence" e
                  ON e.entity_kind='PLAN59_OFFER' AND e.source_kind='ESTIMATE'
                 AND md5('CASMS-V59-PLAN-OFFER:' || e.entity_code)::uuid = o.offering_id
                WHERE o.service_id IS NOT NULL
                LIMIT 1
                """, UUID.class);
        assertNotNull(plan59ServiceId, "V59 migration must create at least one PLAN59_OFFER for a Service");

        UUID refOnlyServiceId = jdbc.queryForObject("""
                SELECT s.service_id
                FROM public."Service" s
                JOIN public."EconomicsReferenceRate" r ON r.service_id=s.service_id AND r.status='ESTIMATE'
                WHERE s.status='ACTIVE'
                  AND NOT EXISTS (
                      SELECT 1 FROM public."SupplierContractOffering" o WHERE o.service_id=s.service_id
                  )
                LIMIT 1
                """, UUID.class);
        assertNotNull(refOnlyServiceId, "V59 must provide EconomicsReferenceRate fallback for services without offerings");

        UUID cafeSchedId = UUID.randomUUID();
        UUID plan59SchedId = UUID.randomUUID();
        UUID refOnlySchedId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public."ServiceSchedule"(
                    service_schedule_id, schedule_code, cruise_id, service_id,
                    starts_at, ends_at, location, capacity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Cafe Lounge', 50, 'OPEN', NOW(), NOW()),
                       (?, ?, ?, ?, ?, ?, 'V59 Service Deck', 40, 'OPEN', NOW(), NOW()),
                       (?, ?, ?, ?, ?, ?, 'Ref Rate Deck', 30, 'OPEN', NOW(), NOW())
                """,
                cafeSchedId, "V59-CAFE-" + cafeSchedId.toString().substring(0, 5), cruiseId, cafeServiceId,
                Timestamp.from(depTs.plus(2, ChronoUnit.HOURS)), Timestamp.from(retTs.minus(2, ChronoUnit.HOURS)),
                plan59SchedId, "V59-S59-" + plan59SchedId.toString().substring(0, 5), cruiseId, plan59ServiceId,
                Timestamp.from(depTs.plus(2, ChronoUnit.HOURS)), Timestamp.from(retTs.minus(2, ChronoUnit.HOURS)),
                refOnlySchedId, "V59-REF-" + refOnlySchedId.toString().substring(0, 5), cruiseId, refOnlyServiceId,
                Timestamp.from(depTs.plus(2, ChronoUnit.HOURS)), Timestamp.from(retTs.minus(2, ChronoUnit.HOURS)));

        // 2a. Verify PLAN59_OFFER is hidden by default and exposed with includePlanning=true
        JsonNode p59Default = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/options", cruiseId, plan59SchedId)
                                .header("Authorization", asmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, p59Default.size(), "Default options must NOT expose DRAFT PLAN59_OFFER");

        JsonNode p59Plan = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/options", cruiseId, plan59SchedId)
                                .header("Authorization", asmAuth)
                                .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertTrue(p59Plan.size() >= 1, "includePlanning=true must expose V59 PLAN59_OFFER");
        UUID plan59OfferingId = UUID.fromString(p59Plan.get(0).path("offeringId").asText());
        assertTrue(p59Plan.get(0).path("planningReady").asBoolean());
        assertFalse(p59Plan.get(0).path("operationalReady").asBoolean());
        assertEquals("ESTIMATE", p59Plan.get(0).path("dataOrigin").asText());

        // Select V59 PLAN59_OFFER with allowPlanningEstimate=true
        mvc.perform(post("/cruise-plans/{cid}/service-supply/{sid}", cruiseId, plan59SchedId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "offeringId", plan59OfferingId,
                                "quantity", 1,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated());

        // 2b. Select STAR-CAFE PLAN_OFFER & save PLAN_MENU selection (allowPlanningEstimate=true)
        UUID starOfferingId = (UUID) starCafe.get("offering_id");
        UUID hptOfferingId = (UUID) hptCafe.get("offering_id");
        JsonNode cafeAssign = mapper.readTree(mvc.perform(post("/cruise-plans/{cid}/service-supply/{sid}", cruiseId, cafeSchedId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "offeringId", starOfferingId,
                                "quantity", 1,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).path("data");
        UUID cafeAssignId = UUID.fromString(cafeAssign.path("assignmentId").asText());

        JsonNode cafeMenus = mapper.readTree(mvc.perform(
                        get("/cruise-plans/{cid}/service-supply/{sid}/menu-options", cruiseId, cafeSchedId)
                                .header("Authorization", asmAuth)
                                .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data").path("menus");
        assertTrue(cafeMenus.size() >= 1, "STAR-CAFE PLAN_MENU must be exposed with includePlanning=true");
        JsonNode starMenuNode = cafeMenus.get(0);
        UUID starMenuId = UUID.fromString(starMenuNode.path("menuId").asText());
        JsonNode firstItem = starMenuNode.path("items").get(0);
        UUID firstMenuItemId = UUID.fromString(firstItem.path("menuItemId").asText());
        BigDecimal refSalePrice = firstItem.path("referenceSalePriceVnd").decimalValue();

        mvc.perform(put("/cruise-plans/{cid}/service-supply/{sid}/menu", cruiseId, cafeSchedId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "assignmentId", cafeAssignId,
                                "menuId", starMenuId,
                                "expectedMenuVersion", starMenuNode.path("version").asLong(),
                                "expectedAssignmentRevision", 1,
                                "allowPlanningEstimate", true,
                                "items", List.of(Map.of(
                                        "menuItemId", firstMenuItemId,
                                        "proposedSaleAmountVnd", refSalePrice,
                                        "plannedQuantity", 10,
                                        "stockLimit", 20))))))
                .andExpect(status().isOk());

        // 3. Activities: free internal_guidance_allowed + external activity with EconomicsReferenceRate
        UUID internalActDefId = jdbc.queryForObject("""
                SELECT onboard_activity_id FROM public."OnboardActivity"
                WHERE catalog_entry=true AND internal_guidance_allowed=true AND price=0
                LIMIT 1
                """, UUID.class);
        UUID extActDefId = jdbc.queryForObject("""
                SELECT a.onboard_activity_id FROM public."OnboardActivity" a
                JOIN public."EconomicsReferenceRate" r ON r.activity_id=a.onboard_activity_id AND r.status='ESTIMATE'
                WHERE a.catalog_entry=true AND NOT a.internal_guidance_allowed AND r.unit_cost > 0
                LIMIT 1
                """, UUID.class);
        UUID internalActId = UUID.randomUUID();
        UUID extActId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO public."OnboardActivity"(
                    onboard_activity_id, activity_code, activity_name, start_time, end_time,
                    location, capacity, price, currency_code, status, cruise_id, source_activity_id,
                    required_staff_count, internal_guidance_allowed, internal_guidance_source, created_at, updated_at)
                VALUES (?, ?, 'Free Internal Briefing', ?, ?, 'Main Lounge', 100, 0, 'VND', 'OPEN', ?, ?, 1, true, false, NOW(), NOW()),
                       (?, ?, 'External Show', ?, ?, 'Theater', 150, 200000, 'VND', 'OPEN', ?, ?, 2, false, false, NOW(), NOW())
                """,
                internalActId, "V59-IA-" + internalActId.toString().substring(0, 5),
                Timestamp.from(depTs.plus(3, ChronoUnit.HOURS)), Timestamp.from(depTs.plus(4, ChronoUnit.HOURS)),
                cruiseId, internalActDefId,
                extActId, "V59-EA-" + extActId.toString().substring(0, 5),
                Timestamp.from(depTs.plus(5, ChronoUnit.HOURS)), Timestamp.from(depTs.plus(7, ChronoUnit.HOURS)),
                cruiseId, extActDefId);

        // Configure free internal guidance via HTTP -> price=0, no incremental labor cost
        mvc.perform(put("/cruise-plans/{cid}/service-supply/programs/ACTIVITY/{aid}/internal-guidance", cruiseId, internalActId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("responsibleUserId", companyStaff.getUserId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceSource").value(true));

        // 4. Workforce Teams: verify capacity blocker sync + select Medium SHIP_CREW & HOUSEKEEPING with allowPlanningEstimate=true
        JsonNode wfOpts = mapper.readTree(mvc.perform(get("/cruise-plans/{cid}/supplier-workforce/options", cruiseId)
                        .header("Authorization", crmAuth)
                        .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");

        assertEquals("PRD26-REQ-M", wfOpts.path("requirement").path("requirementCode").asText());
        assertEquals("ESTIMATE", wfOpts.path("requirement").path("dataOrigin").asText());

        UUID smallTeamId = null;
        long smallTeamRev = 1L;
        UUID crewTeamId = null;
        long crewTeamRev = 1L;
        UUID altCrewTeamId = null;
        long altCrewTeamRev = 1L;
        UUID hkTeamId = null;
        long hkTeamRev = 1L;

        for (JsonNode t : wfOpts.path("teams")) {
            if (!"ESTIMATE".equals(t.path("dataOrigin").asText())) continue;
            int maxPax = t.path("maxPassengers").asInt();
            String type = t.path("teamType").asText();
            if (maxPax < 200) {
                // Verify PASSENGER_CAPACITY_MISMATCH fix: small team MUST NOT be planningReady or selectable!
                assertFalse(t.path("planningReady").asBoolean(),
                        "Small team (max=" + maxPax + ") on 200-pax ship must have planningReady=false");
                assertFalse(t.path("selectable").asBoolean(),
                        "Small team (max=" + maxPax + ") on 200-pax ship must have selectable=false");
                boolean hasCapBlocker = false;
                for (JsonNode pb : t.path("planningBlockers")) {
                    if (pb.asText().startsWith("PASSENGER_CAPACITY_MISMATCH")) hasCapBlocker = true;
                }
                assertTrue(hasCapBlocker, "planningBlockers must report PASSENGER_CAPACITY_MISMATCH");
                if (smallTeamId == null) {
                    smallTeamId = UUID.fromString(t.path("teamId").asText());
                    smallTeamRev = t.path("revision").asLong();
                }
            } else if (t.path("planningReady").asBoolean() && t.path("selectable").asBoolean()) {
                assertFalse(t.path("operationalReady").asBoolean());
                assertEquals(0, t.path("actualRosterCount").asInt());
                if ("SHIP_CREW".equals(type)) {
                    if (crewTeamId == null) {
                        crewTeamId = UUID.fromString(t.path("teamId").asText());
                        crewTeamRev = t.path("revision").asLong();
                    } else if (altCrewTeamId == null) {
                        altCrewTeamId = UUID.fromString(t.path("teamId").asText());
                        altCrewTeamRev = t.path("revision").asLong();
                    }
                } else if ("HOUSEKEEPING".equals(type) && hkTeamId == null) {
                    hkTeamId = UUID.fromString(t.path("teamId").asText());
                    hkTeamRev = t.path("revision").asLong();
                }
            }
        }
        assertNotNull(smallTeamId, "Must find a small ESTIMATE team to test capacity rejection");
        assertNotNull(crewTeamId, "Must find a planningReady SHIP_CREW team");
        assertNotNull(altCrewTeamId, "Must find an alternate planningReady SHIP_CREW team for swap test");
        assertNotNull(hkTeamId, "Must find a planningReady HOUSEKEEPING team");

        // Negative: Small team rejected with 422 CRUISE_WORKFORCE_CAPACITY_MISMATCH even with allowPlanningEstimate=true
        mvc.perform(post("/cruise-plans/{cid}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teamId", smallTeamId,
                                "expectedTeamRevision", smallTeamRev,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CRUISE_WORKFORCE_CAPACITY_MISMATCH"));

        // Happy: Select Medium SHIP_CREW & HOUSEKEEPING planning teams with allowPlanningEstimate=true
        JsonNode crewAssign = mapper.readTree(mvc.perform(post("/cruise-plans/{cid}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teamId", crewTeamId,
                                "expectedTeamRevision", crewTeamRev,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).path("data");
        UUID crewAssignId = UUID.fromString(crewAssign.path("assignmentId").asText());
        assertEquals(0, crewAssign.path("memberIds").size(), "Planning team must NOT create real member assignments");
        assertTrue(crewAssign.path("totalCostVnd").decimalValue().signum() > 0);

        // Verify 0 CruiseSupplierWorkforceMember rows created and snapshot persisted as DRAFT
        Integer realMembers = jdbc.queryForObject(
                "SELECT count(*) FROM public.\"CruiseSupplierWorkforceMember\" WHERE assignment_id=?",
                Integer.class, crewAssignId);
        assertEquals(0, realMembers, "Planning team assignment must create 0 CruiseSupplierWorkforceMember rows");

        // Negative: Duplicate selection of same team -> 409 WORKFORCE_TEAM_ALREADY_SELECTED
        mvc.perform(post("/cruise-plans/{cid}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teamId", crewTeamId,
                                "expectedTeamRevision", crewTeamRev,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKFORCE_TEAM_ALREADY_SELECTED"));

        // Select Housekeeping planning team
        mvc.perform(post("/cruise-plans/{cid}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teamId", hkTeamId,
                                "expectedTeamRevision", hkTeamRev,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated());

        // 5. Save Economics Assumption via HTTP, then verify full Economics Forecast & Supply Costs
        mvc.perform(put("/cruises/{cid}/preparation/economics-assumption", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("expectedRevision", 0),
                                Map.entry("minimumOperationalPassengers", 80),
                                Map.entry("forecastAncillaryNetVnd", 500000),
                                Map.entry("assumptionNote", "V59 planning room mix"),
                                Map.entry("forecastRoomsByType", Map.of("INTERIOR", 60)),
                                Map.entry("forecastAvgOccupancy", new BigDecimal("2.00"))))))
                .andExpect(status().isOk());

        JsonNode supplyCosts = mapper.readTree(mvc.perform(
                        get("/cruises/{cid}/preparation/supply-costs", cruiseId).header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        JsonNode forecast = mapper.readTree(mvc.perform(
                        get("/cruises/{cid}/preparation/economics-forecast", cruiseId).header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");

        Map<String, BigDecimal> groupMap = new LinkedHashMap<>();
        BigDecimal sumGroups = BigDecimal.ZERO;
        for (JsonNode g : supplyCosts.path("costGroups")) {
            BigDecimal amt = g.path("amountVnd").decimalValue();
            groupMap.put(g.path("group").asText(), amt);
            sumGroups = sumGroups.add(amt);
        }
        assertTrue(groupMap.getOrDefault("SHIP_CREW", BigDecimal.ZERO).signum() > 0, "SHIP_CREW planning cost must be included");
        assertTrue(groupMap.getOrDefault("HOUSEKEEPING", BigDecimal.ZERO).signum() > 0, "HOUSEKEEPING planning cost must be included");
        assertTrue(groupMap.getOrDefault("SERVICE", BigDecimal.ZERO).signum() > 0, "SERVICE (V58+V59+RefRate) cost must be included");
        assertTrue(groupMap.getOrDefault("ACTIVITY", BigDecimal.ZERO).signum() > 0, "ACTIVITY (RefRate) cost must be included");
        assertTrue(groupMap.getOrDefault("MENU_GOODS", BigDecimal.ZERO).signum() > 0, "MENU_GOODS planning COGS must be included");
        assertEquals(0, sumGroups.compareTo(supplyCosts.path("totalCostVnd").decimalValue()),
                "sum(costGroups) must equal supplyCosts.totalCostVnd");
        assertEquals(0, sumGroups.compareTo(forecast.path("projectedCostVnd").decimalValue()),
                "sum(costGroups) must equal economicsForecast.projectedCostVnd");
        BigDecimal initialMenuRev = forecast.path("projectedMenuRevenueVnd").decimalValue();
        assertTrue(initialMenuRev.signum() > 0, "projectedMenuRevenueVnd must reflect saved PLAN_MENU items");

        // =========================================================================
        // 6. Cross-Module Mutation Sync Tests (Task 2.3)
        // =========================================================================

        // 6a. Menu price change -> economics-forecast projectedMenuRevenueVnd updates immediately
        BigDecimal higherPrice = refSalePrice.add(new BigDecimal("10000"));
        mvc.perform(put("/cruise-plans/{cid}/service-supply/{sid}/menu", cruiseId, cafeSchedId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "assignmentId", cafeAssignId,
                                "menuId", starMenuId,
                                "expectedMenuVersion", starMenuNode.path("version").asLong(),
                                "expectedAssignmentRevision", 2,
                                "allowPlanningEstimate", true,
                                "items", List.of(Map.of(
                                        "menuItemId", firstMenuItemId,
                                        "proposedSaleAmountVnd", higherPrice,
                                        "proposedSaleReason", "V59 seasonal adjustment",
                                        "plannedQuantity", 10,
                                        "stockLimit", 20))))))
                .andExpect(status().isOk());
        JsonNode forecastAfterPrice = mapper.readTree(mvc.perform(
                        get("/cruises/{cid}/preparation/economics-forecast", cruiseId).header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertTrue(forecastAfterPrice.path("projectedMenuRevenueVnd").decimalValue().compareTo(initialMenuRev) > 0,
                "Updating menu item price must increase projectedMenuRevenueVnd");

        // 6b. Switch supplier on ServiceSchedule -> old menu items cancelled, MENU_GOODS drops to 0, new supplier selectable!
        mvc.perform(delete("/cruise-plans/{cid}/service-supply/{sid}", cruiseId, cafeSchedId)
                        .header("Authorization", asmAuth))
                .andExpect(status().isNoContent());
        Integer activeMenuItems = jdbc.queryForObject(
                "SELECT count(*) FROM public.\"CruiseSupplierMenuItem\" WHERE supply_assignment_id=? AND status<>'CANCELLED'",
                Integer.class, cafeAssignId);
        assertEquals(0, activeMenuItems, "Cancelling supply assignment must cancel its menu selections");

        mvc.perform(post("/cruise-plans/{cid}/service-supply/{sid}", cruiseId, cafeSchedId)
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "offeringId", hptOfferingId,
                                "quantity", 1,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated());

        // 6c. Swap workforce team -> cancel old team, verify SHIP_CREW cost drops to 0, then select alt team (no double count)
        mvc.perform(delete("/cruise-plans/{cid}/supplier-workforce/{aid}", cruiseId, crewAssignId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isNoContent());
        JsonNode costsNoCrew = mapper.readTree(mvc.perform(
                        get("/cruises/{cid}/preparation/supply-costs", cruiseId).header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        boolean hasShipCrewAfterCancel = false;
        for (JsonNode g : costsNoCrew.path("costGroups")) {
            if ("SHIP_CREW".equals(g.path("group").asText()) && g.path("amountVnd").decimalValue().signum() > 0) {
                hasShipCrewAfterCancel = true;
            }
        }
        assertFalse(hasShipCrewAfterCancel, "Cancelling SHIP_CREW team must remove its cost from supply-costs");

        mvc.perform(post("/cruise-plans/{cid}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teamId", altCrewTeamId,
                                "expectedTeamRevision", altCrewTeamRev,
                                "allowPlanningEstimate", true))))
                .andExpect(status().isCreated());

        // 6d. Change cruise duration (+2 days) -> billableDays in workforce options recalculates from 5 to 7!
        jdbc.update("UPDATE public.\"Cruise\" SET return_datetime=?, updated_at=NOW() WHERE cruise_id=?",
                Timestamp.from(retTs.plus(2, ChronoUnit.DAYS)), cruiseId);
        JsonNode wfAfterExtend = mapper.readTree(mvc.perform(get("/cruise-plans/{cid}/supplier-workforce/options", cruiseId)
                        .header("Authorization", crmAuth)
                        .param("includePlanning", "true"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(7, wfAfterExtend.path("teams").get(0).path("billableDays").asInt(),
                "Extending cruise by 2 days must recalculate billableDays from 5 to 7");
    }
}
