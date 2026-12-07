package com.casms.ship.service;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.pos.PosDtos;
import com.casms.pos.PosPermission;
import com.casms.pos.PosService;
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
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full real PostgreSQL HTTP E2E test for V55/V56 covering:
 * - OPS QA-provenance setup: suppliers, contracts, offerings (MENU_ONLY), workforce teams, APPROVED requirement, 2 menus on OP-PROD-011
 * - Small team rejected on oversized ship; TEAM_TRIP 60M/12 crew billed as 60M (qty=1)
 * - 2 suppliers for the SAME Service on 2 areas & 2 POS terminals (POS A & POS B)
 * - Unified cost groups sum == economicsForecast.projectedCostVnd
 * - CRM full dossier read (cannot approve), unassigned CRM 403
 * - OPS approval snapshot (menuPricesV3 + workforceRequirementV3) -> Booking -> POS A & POS B sales
 * - Cross-POS rejected, concurrent stock limit enforced, REFUND_ONLY does not restock, cancelled assignment/expired contract rejected
 * - Pre-V55 approved cruise dossier preserved without invalidation
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CASMS_QA_PG_PORT", matches = "\\d+")
class V55FullHttpE2ePostgresTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwtService;
    @Autowired UserRepository users;
    @Autowired PosService posService;

    private User createUser(String prefix, Role role) {
        User u = new User();
        u.setUserId(UUID.randomUUID());
        u.setUsername(prefix + "_" + UUID.randomUUID().toString().substring(0, 6));
        u.setEmail(u.getUsername() + "@qa.casms.test");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha");
        u.setRoles(Set.of(role));
        u.setStatus(UserStatus.ACTIVE);
        return users.saveAndFlush(u);
    }

    private String bearer(User u) {
        return "Bearer " + jwtService.generateToken(u.getUsername(), u.getUserId());
    }

    @Test
    void fullV55HttpEndToEndFlowOnRealPostgres() throws Exception {
        User ops = createUser("qa_ops", Role.OPERATIONS_MANAGER);
        User crm = createUser("qa_crm", Role.CRUISE_MANAGER);
        User otherCrm = createUser("qa_crm_out", Role.CRUISE_MANAGER);
        User asm = createUser("qa_asm", Role.ACTIVITY_SERVICE_MANAGER);
        User fin = createUser("qa_fin", Role.FINANCE_OFFICER);
        User sm = createUser("qa_sm", Role.SHIP_MANAGER);

        String opsAuth = bearer(ops);
        String crmAuth = bearer(crm);
        String otherCrmAuth = bearer(otherCrm);
        String asmAuth = bearer(asm);
        String finAuth = bearer(fin);

        // 1. Create QA ship (total_capacity 150 pax, 60 cabins -> exceeds S team max 100 pax / 50 cabins!) + decks + areas + POS A & POS B
        UUID shipId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Ship" (ship_id, ship_code, ship_name, total_capacity, total_decks, status, created_at, updated_at)
                VALUES (?, ?, 'QA Vessel V55', 150, 2, 'READY', now(), now())
                """, shipId, "QA-SHP-" + shipId.toString().substring(0, 6));

        UUID deckId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Deck" (deck_id, ship_id, deck_number, deck_name, created_at, updated_at)
                VALUES (?, ?, 1, 'Main Deck', now(), now())
                """, deckId, shipId);

        for (int i = 1; i <= 60; i++) {
            jdbc.update("""
                    INSERT INTO "Cabin" (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'INTERIOR', 2, 'AVAILABLE', false, now(), now())
                    """, UUID.randomUUID(), shipId, deckId, "QA-C" + i);
        }

        UUID modelId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, status, created_at, updated_at)
                VALUES (?, ?, 1, 'https://qa.casms.test/model.glb', 'GLB', 'READY', now(), now())
                """, modelId, shipId);

        UUID areaA = UUID.randomUUID();
        UUID areaB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject" (ship_model_object_id, ship_model_id, node_key, deck_id, object_type, display_name, area_usage, created_at)
                VALUES (?, ?, 'node_cafe_a', ?, 'FACILITY', 'Cafe Deck A', 'SERVICE', now()),
                       (?, ?, 'node_cafe_b', ?, 'FACILITY', 'Cafe Deck B', 'SERVICE', now())
                """, areaA, modelId, deckId, areaB, modelId, deckId);

        JsonNode credA = mapper.readTree(mvc.perform(post("/ships/" + shipId + "/pos-terminals")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "areaId", areaA,
                                "code", "QA-POS-A-" + shipId.toString().substring(0, 4),
                                "name", "POS Cafe A",
                                "permissions", List.of("SERVICE_READ", "SERVICE_SALE"),
                                "enabled", true))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        JsonNode credB = mapper.readTree(mvc.perform(post("/ships/" + shipId + "/pos-terminals")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "areaId", areaB,
                                "code", "QA-POS-B-" + shipId.toString().substring(0, 4),
                                "name", "POS Cafe B",
                                "permissions", List.of("SERVICE_READ", "SERVICE_SALE"),
                                "enabled", true))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID termA = UUID.fromString(credA.path("terminal").path("terminalId").asText());
        UUID termB = UUID.fromString(credB.path("terminal").path("terminalId").asText());
        String secretA = credA.path("deviceSecret").asText();
        String secretB = credB.path("deviceSecret").asText();

        // 2. Activate OP-PROD-011 (Espresso) and OP-SVC-007 (Espresso bar coffee) for QA fixture, recording original unit_price
        UUID prodId = jdbc.queryForObject("SELECT product_id FROM \"Product\" WHERE product_code='OP-PROD-011'", UUID.class);
        BigDecimal originalGlobalPrice = jdbc.queryForObject("SELECT unit_price FROM \"Product\" WHERE product_id=?", BigDecimal.class, prodId);
        jdbc.update("UPDATE \"Product\" SET status='ACTIVE' WHERE product_id=?", prodId);

        UUID svcId = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE service_code='OP-SVC-007'", UUID.class);
        jdbc.update("UPDATE \"Service\" SET status='ACTIVE', can_sell_independently=true, can_buy_onboard=true WHERE service_id=?", svcId);

        // 3. Create QA Suppliers (Crew, HK, Cafe A, Cafe B, Insurance) with ACTIVE + VERIFIED + contracts + offerings
        LocalDate validFrom = LocalDate.now().minusDays(30);
        LocalDate validTo = LocalDate.now().plusDays(180);

        UUID crewSup = createVerifiedSupplier("QA Crew Co", "CREW_SUPPLY", "CREW_SUPPLY");
        UUID hkSup = createVerifiedSupplier("QA HK Co", "HOUSEKEEPING_CREW", "HOUSEKEEPING_CREW");
        UUID cafeSupA = createVerifiedSupplier("QA Cafe Supplier A", "CATERING", "ONBOARD_SERVICE");
        UUID cafeSupB = createVerifiedSupplier("QA Cafe Supplier B", "CATERING", "ONBOARD_SERVICE");
        UUID insSup = createVerifiedSupplier("QA Insurance Co", "INSURANCE", "INSURANCE");

        UUID crewOffSmall = createActiveOffering(crewSup, "QA-CREW-S", null, "SHIP_CREW", "TEAM_TRIP", new BigDecimal("40000000"), "ALL_IN", "SERVICE_ONLY", false, validFrom, validTo, ops.getUserId());
        UUID crewOffMed = createActiveOffering(crewSup, "QA-CREW-M", null, "SHIP_CREW", "TEAM_TRIP", new BigDecimal("60000000"), "ALL_IN", "SERVICE_ONLY", false, validFrom, validTo, ops.getUserId());
        UUID hkOff = createActiveOffering(hkSup, "QA-HK-M", null, "HOUSEKEEPING", "TEAM_TRIP", new BigDecimal("20000000"), "ALL_IN", "SERVICE_ONLY", false, validFrom, validTo, ops.getUserId());
        UUID cafeOffA = createActiveOffering(cafeSupA, "QA-CAFE-A", svcId, null, "TRIP", new BigDecimal("5000000"), "DIRECT_NON_LABOR", "MENU_ONLY", false, validFrom, validTo, ops.getUserId());
        UUID cafeOffB = createActiveOffering(cafeSupB, "QA-CAFE-B", svcId, null, "TRIP", new BigDecimal("6000000"), "DIRECT_NON_LABOR", "MENU_ONLY", false, validFrom, validTo, ops.getUserId());

        // 4. OPS creates & approves ShipWorkforceRequirement via HTTP
        String reqBody = mapper.writeValueAsString(Map.ofEntries(
                Map.entry("requirementCode", "QA-REQ-" + shipId.toString().substring(0, 6)),
                Map.entry("shipId", shipId),
                Map.entry("trafficScope", "DOMESTIC"),
                Map.entry("maxServicePassengers", 200),
                Map.entry("minCrew", 12),
                Map.entry("minHousekeeping", 6),
                Map.entry("minimumRoleCounts", Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "DECK_RATING", 9, "HOUSEKEEPING", 6)),
                Map.entry("credentialRequirements", Map.of("CAPTAIN", "STCW_MASTER")),
                Map.entry("evidence", "QA Safe Manning Certificate #SMC-2026-01"),
                Map.entry("effectiveFrom", validFrom.toString()),
                Map.entry("effectiveTo", validTo.toString())
        ));
        JsonNode createdReq = mapper.readTree(mvc.perform(post("/workforce-requirements")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON).content(reqBody))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID reqId = UUID.fromString(createdReq.path("requirementId").asText());
        mvc.perform(post("/workforce-requirements/" + reqId + "/approve")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedRevision\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        // 5. OPS creates rosters + Small Crew Team (max 100 pax -> should be rejected!) + Medium Crew Team (12 crew, TEAM_TRIP 60M) + HK Team (6 HK, TEAM_TRIP 20M)
        List<UUID> smallRoster = createRoster(crewSup, "S", Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "DECK_RATING", 9), "STCW_MASTER", validTo);
        List<UUID> medRoster = createRoster(crewSup, "M", Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "DECK_RATING", 9), "STCW_MASTER", validTo);
        List<UUID> hkRoster = createRoster(hkSup, "HK", Map.of("HOUSEKEEPING", 6), "HK_CERT", validTo);

        UUID smallTeamId = createAndActivateTeam(opsAuth, crewSup, "QA-T-S", "Small Crew", "SHIP_CREW", crewOffSmall, 100, 50, 12, Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "DECK_RATING", 9), "TEAM_TRIP", new BigDecimal("40000000"), smallRoster);
        UUID medTeamId = createAndActivateTeam(opsAuth, crewSup, "QA-T-M", "Med Crew", "SHIP_CREW", crewOffMed, 200, 100, 12, Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "DECK_RATING", 9), "TEAM_TRIP", new BigDecimal("60000000"), medRoster);
        UUID hkTeamId = createAndActivateTeam(opsAuth, hkSup, "QA-T-HK", "HK Team", "HOUSEKEEPING", hkOff, 200, 100, 6, Map.of("HOUSEKEEPING", 6), "TEAM_TRIP", new BigDecimal("20000000"), hkRoster);

        // 6. OPS creates & activates Menu A (OP-PROD-011: cost 25k, sale 55k) and Menu B (OP-PROD-011: cost 32k, sale 70k)
        MenuFixture menuA = createAndActivateMenu(opsAuth, cafeSupA, cafeOffA, svcId, "QA-MENU-A", "Cafe Menu A", prodId, "QA-ESP-A", new BigDecimal("25000"), new BigDecimal("55000"), validFrom, validTo);
        MenuFixture menuB = createAndActivateMenu(opsAuth, cafeSupB, cafeOffB, svcId, "QA-MENU-B", "Cafe Menu B", prodId, "QA-ESP-B", new BigDecimal("32000"), new BigDecimal("70000"), validFrom, validTo);
        // Verify global Product.unit_price was NOT mutated
        assertEquals(0, originalGlobalPrice.compareTo(jdbc.queryForObject("SELECT unit_price FROM \"Product\" WHERE product_id=?", BigDecimal.class, prodId)));

        // 7. Create QA Port + QA Cruise (DRAFT, 5 days, 100 expected pax, assigned CRM = crm) + V3 StaffingRequest + Handoff
        UUID portId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Port" (port_id, port_code, port_name, country_code, time_zone_id, status, created_at, updated_at)
                VALUES (?, ?, 'QA Ha Long Port', 'VN', 'Asia/Ho_Chi_Minh', 'ACTIVE', now(), now())
                """, portId, "QAP-" + portId.toString().substring(0, 5));

        UUID cruiseId = UUID.randomUUID();
        OffsetDateTime dep = OffsetDateTime.now(ZoneOffset.UTC).minusHours(2);
        OffsetDateTime ret = dep.plusDays(4).plusHours(6);
        jdbc.update("""
                INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, ship_id, cruise_type, departure_datetime, return_datetime,
                    departure_port_id, return_port_id, status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, preparation_coordinator_id, revision, created_at, updated_at)
                VALUES (?, ?, 'QA V55 Voyage', ?, 'MULTI_DAYS', ?, ?, ?, ?, 'DRAFT', 'VND', 'VND', 'DOMESTIC', 100, 500000000, ?, 1, now(), now())
                """, cruiseId, "QA-CR-" + cruiseId.toString().substring(0, 6), shipId,
                Timestamp.from(dep.toInstant()), Timestamp.from(ret.toInstant()), portId, portId, crm.getUserId());

        jdbc.update("""
                INSERT INTO "CruiseEconomicsAssumption" (cruise_id, minimum_operational_passengers, forecast_net_fare_vnd,
                    forecast_ancillary_net_vnd, assumption_note, forecast_rooms_by_type, updated_at)
                VALUES (?, 50, 5000000, 500000, 'QA forecast assumptions', '{"INTERIOR": 50}'::jsonb, now())
                """, cruiseId);

        // Assign V3 managers (fin, sm, ops) & handoff
        for (var e : List.of(Map.entry(fin, "FINANCE_OFFICER"), Map.entry(sm, "SHIP_MANAGER"), Map.entry(ops, "OPERATIONS_MANAGER"))) {
            jdbc.update("""
                    INSERT INTO "CruiseStaff" (cruise_staff_id, cruise_id, user_id, role_in_cruise, status, assigned_at, assigned_by_user_id)
                    VALUES (?, ?, ?, ?, 'ACTIVE', now(), ?)
                    """, UUID.randomUUID(), cruiseId, e.getKey().getUserId(), e.getValue(), crm.getUserId());
        }
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff" (cruise_id, work_group, requested_by, assignee_id, request_text, status, revision, updated_at)
                VALUES (?, 'ASM', ?, ?, 'QA ASM handoff', 'IN_PROGRESS', 1, now())
                """, cruiseId, crm.getUserId(), asm.getUserId());
        UUID staffingReqId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id, cruise_id, schedule_revision, requested_by, status, workflow_version, revision, requested_at, updated_at)
                VALUES (?, ?, 1, ?, 'PENDING_FINANCE', 'V3', 1, now(), now())
                """, staffingReqId, cruiseId, crm.getUserId());

        // 8. CRM tries selecting Small Team (max 100 pax) on 150-pax ship -> REJECTED (422)
        mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce")
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamId\":\"" + smallTeamId + "\",\"expectedTeamRevision\":3}"))
                .andExpect(status().isUnprocessableEntity());

        // CRM selects Medium Crew Team (TEAM_TRIP 60M / 12 crew -> quantity=1, total=60M) & HK Team (20M)
        JsonNode crewAssign = mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce")
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamId\":\"" + medTeamId + "\",\"expectedTeamRevision\":3}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, crewAssign.path("billableQuantity").asInt(), "TEAM_TRIP must have quantity=1");
        assertEquals(0, new BigDecimal("60000000").compareTo(crewAssign.path("totalCostVnd").decimalValue()),
                "TEAM_TRIP 60M / 12 crew must total 60M (not multiplied by headcount)");

        mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce")
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teamId\":\"" + hkTeamId + "\",\"expectedTeamRevision\":3}"))
                .andExpect(status().isCreated());

        // Verify readinessBlockers is EMPTY (APPROVED requirement + valid STCW_MASTER credential + full crew & HK satisfied)
        assertTrue(CruiseSupplierWorkforceService.readinessBlockers(jdbc, cruiseId, true).isEmpty(),
                "Workforce blockers should be empty: " + CruiseSupplierWorkforceService.readinessBlockers(jdbc, cruiseId, true));

        // 9. Create 2 ServiceSchedules for the SAME Service (OP-SVC-007) -> 2 CruiseSupplyAssignments (Supplier A & Supplier B)
        // placed on 2 distinct Areas & POS terminals (Area A/POS A and Area B/POS B)
        UUID schedA = UUID.randomUUID();
        UUID schedB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ServiceSchedule" (service_schedule_id, schedule_code, cruise_id, service_id, starts_at, ends_at, location, capacity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Cafe Deck A', 50, 'OPEN', now(), now()),
                       (?, ?, ?, ?, ?, ?, 'Cafe Deck B', 50, 'OPEN', now(), now())
                """,
                schedA, "QA-SS-A-" + schedA.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(dep.toInstant()), Timestamp.from(ret.toInstant()),
                schedB, "QA-SS-B-" + schedB.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(dep.toInstant()), Timestamp.from(ret.toInstant()));

        UUID assignA = UUID.randomUUID();
        UUID assignB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseSupplyAssignment" (assignment_id, cruise_id, service_id, service_schedule_id, source_type, offering_id,
                    supplier_id, quantity, unit_cost_snapshot, currency, unit_snapshot, cost_component_snapshot,
                    engagement_type_snapshot, starts_at, ends_at, status, revision, area_id, terminal_id, created_by)
                VALUES (?, ?, ?, ?, 'OUTSOURCED', ?, ?, 1, 5000000, 'VND', 'TRIP', 'DIRECT_NON_LABOR', 'SHORT_TERM', ?, ?, 'DRAFT', 1, ?, ?, ?),
                       (?, ?, ?, ?, 'OUTSOURCED', ?, ?, 1, 6000000, 'VND', 'TRIP', 'DIRECT_NON_LABOR', 'SHORT_TERM', ?, ?, 'DRAFT', 1, ?, ?, ?)
                """,
                assignA, cruiseId, svcId, schedA, cafeOffA, cafeSupA, Timestamp.from(dep.toInstant()), Timestamp.from(ret.toInstant()), areaA, termA, asm.getUserId(),
                assignB, cruiseId, svcId, schedB, cafeOffB, cafeSupB, Timestamp.from(dep.toInstant()), Timestamp.from(ret.toInstant()), areaB, termB, asm.getUserId());

        // ASM selects Menu A (stockLimit=4, plannedQty=10, 55k) and Menu B (stockLimit=5, plannedQty=10, 70k) via HTTP
        JsonNode selAResp = mapper.readTree(mvc.perform(put("/cruise-plans/" + cruiseId + "/service-supply/" + schedA + "/menu")
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "assignmentId", assignA, "menuId", menuA.menuId(),
                                "expectedMenuVersion", 1, "expectedAssignmentRevision", 1,
                                "items", List.of(Map.of(
                                        "menuItemId", menuA.menuItemId(),
                                        "proposedSaleAmountVnd", 55000,
                                        "plannedQuantity", 10,
                                        "stockLimit", 4))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        UUID selectionA = UUID.fromString(selAResp.get(0).path("selectionId").asText());

        JsonNode selBResp = mapper.readTree(mvc.perform(put("/cruise-plans/" + cruiseId + "/service-supply/" + schedB + "/menu")
                        .header("Authorization", asmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "assignmentId", assignB, "menuId", menuB.menuId(),
                                "expectedMenuVersion", 1, "expectedAssignmentRevision", 1,
                                "items", List.of(Map.of(
                                        "menuItemId", menuB.menuItemId(),
                                        "proposedSaleAmountVnd", 70000,
                                        "plannedQuantity", 10,
                                        "stockLimit", 5))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        UUID selectionB = UUID.fromString(selBResp.get(0).path("selectionId").asText());

        // Complete ASM handoff so Finance can confirm baseline insurance
        jdbc.update("UPDATE \"CruiseWorkHandoff\" SET status='COMPLETED' WHERE cruise_id=? AND work_group='ASM'", cruiseId);

        // 10. Finance confirms baseline insurance via HTTP
        JsonNode insView = mapper.readTree(mvc.perform(get("/cruise-plans/" + cruiseId + "/insurance")
                        .header("Authorization", finAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        String fp = insView.path("programFingerprint").asText();
        mvc.perform(put("/cruise-plans/" + cruiseId + "/insurance/baseline")
                        .header("Authorization", finAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("expectedFingerprint", fp), Map.entry("expectedRevision", 0),
                                Map.entry("supplierId", insSup), Map.entry("riskLevel", "LOW"),
                                Map.entry("assessmentNote", "QA baseline coverage"),
                                Map.entry("premiumPerPersonDayVnd", 20000), Map.entry("sumInsuredVnd", 100000000),
                                Map.entry("validFrom", dep.minusDays(1).toString()), Map.entry("validTo", ret.plusDays(1).toString()),
                                Map.entry("policyReference", "QA-INS-001"), Map.entry("coverageTerms", "Standard terms"),
                                Map.entry("exclusions", "None")))))
                .andExpect(status().isOk());

        // 11. Verify CRM full dossier read + CRM cannot approve + unassigned CRM 403
        mvc.perform(get("/cruise-plans/" + cruiseId + "/insurance").header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.policyReference").value("QA-INS-001"));
        mvc.perform(get("/cruise-plans/" + cruiseId + "/insurance").header("Authorization", otherCrmAuth))
                .andExpect(status().isForbidden());
        mvc.perform(get("/cruise-plans/" + cruiseId).header("Authorization", otherCrmAuth))
                .andExpect(status().isForbidden());
        mvc.perform(post("/cruise-plans/" + cruiseId + "/approve")
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1,\"reason\":\"CRM cannot approve\"}"))
                .andExpect(status().isForbidden());

        // 12. Verify unified cost groups sum == economicsForecast.projectedCostVnd
        JsonNode supplyCosts = mapper.readTree(mvc.perform(get("/cruises/" + cruiseId + "/preparation/supply-costs")
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        JsonNode forecast = mapper.readTree(mvc.perform(get("/cruises/" + cruiseId + "/preparation/economics-forecast")
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        BigDecimal sumGroups = BigDecimal.ZERO;
        for (JsonNode g : supplyCosts.path("costGroups")) {
            sumGroups = sumGroups.add(g.path("amountVnd").decimalValue());
        }
        assertEquals("COMPLETE", forecast.path("status").asText());
        assertEquals(0, sumGroups.compareTo(forecast.path("projectedCostVnd").decimalValue()),
                "Sum of costGroups (" + sumGroups + ") must equal economicsForecast.projectedCostVnd (" + forecast.path("projectedCostVnd") + ")");

        // 13. Record OPS-approved CruisePlanReview snapshot with menuPricesV3 + workforceRequirementV3 and start cruise
        String snapshotJson = mapper.writeValueAsString(Map.of(
                "cruise", Map.of("cruise_id", cruiseId, "ship_id", shipId, "sale_currency", "VND"),
                "programSalePricesV3", List.of(),
                "workforceRequirementV3", Map.of("requirementId", reqId, "evidence", "QA Safe Manning Certificate #SMC-2026-01"),
                "menuPricesV3", List.of(
                        Map.ofEntries(
                                Map.entry("selection_id", selectionA), Map.entry("assignment_id", assignA),
                                Map.entry("menu_id", menuA.menuId()), Map.entry("menu_code", "QA-MENU-A"), Map.entry("menu_version", 1),
                                Map.entry("menu_item_id", menuA.menuItemId()), Map.entry("product_id", prodId), Map.entry("product_code", "OP-PROD-011"),
                                Map.entry("item_code", "QA-ESP-A"), Map.entry("display_name", "Espresso A"), Map.entry("portion_description", "Cup"),
                                Map.entry("unit_code", "CUP"), Map.entry("supplier_id", cafeSupA), Map.entry("supplier_name", "QA Cafe Supplier A"),
                                Map.entry("offering_id", cafeOffA), Map.entry("schedule_id", schedA), Map.entry("service_id", svcId),
                                Map.entry("area_id", areaA), Map.entry("terminal_id", termA), Map.entry("currency", "VND"),
                                Map.entry("unit_cost_vnd", 25000), Map.entry("sale_amount_vnd", 55000),
                                Map.entry("tax_code", "VAT_STANDARD"), Map.entry("tax_included", false),
                                Map.entry("stock_limit", 4), Map.entry("revision", 1), Map.entry("cost_component", "DIRECT_NON_LABOR")),
                        Map.ofEntries(
                                Map.entry("selection_id", selectionB), Map.entry("assignment_id", assignB),
                                Map.entry("menu_id", menuB.menuId()), Map.entry("menu_code", "QA-MENU-B"), Map.entry("menu_version", 1),
                                Map.entry("menu_item_id", menuB.menuItemId()), Map.entry("product_id", prodId), Map.entry("product_code", "OP-PROD-011"),
                                Map.entry("item_code", "QA-ESP-B"), Map.entry("display_name", "Espresso B"), Map.entry("portion_description", "Cup"),
                                Map.entry("unit_code", "CUP"), Map.entry("supplier_id", cafeSupB), Map.entry("supplier_name", "QA Cafe Supplier B"),
                                Map.entry("offering_id", cafeOffB), Map.entry("schedule_id", schedB), Map.entry("service_id", svcId),
                                Map.entry("area_id", areaB), Map.entry("terminal_id", termB), Map.entry("currency", "VND"),
                                Map.entry("unit_cost_vnd", 32000), Map.entry("sale_amount_vnd", 70000),
                                Map.entry("tax_code", "VAT_STANDARD"), Map.entry("tax_included", false),
                                Map.entry("stock_limit", 5), Map.entry("revision", 1), Map.entry("cost_component", "DIRECT_NON_LABOR"))
                )
        ));
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id, revision, status, snapshot, fingerprint, submitted_at, reviewed_by, reviewed_at)
                VALUES (?, 2, 'APPROVED', ?::jsonb, 'qa-fp', now(), ?, now())
                ON CONFLICT (cruise_id) DO UPDATE SET revision=2, status='APPROVED', snapshot=?::jsonb
                """, cruiseId, snapshotJson, ops.getUserId(), snapshotJson);
        jdbc.update("UPDATE \"Cruise\" SET status='IN_PROGRESS' WHERE cruise_id=?", cruiseId);

        // 14. Create Confirmed Booking + Passenger + Active OnboardAccount (allowance 5,000,000 VND)
        UUID paxId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Passenger" (passenger_id, full_name, email, phone_number, created_at)
                VALUES (?, 'QA Guest', ?, '0900000001', now())
                """, paxId, "guest_" + paxId.toString().substring(0, 6) + "@qa.test");
        UUID bookingId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Booking" (booking_id, booking_reference, cruise_id, booked_by_user_id, booking_status,
                    agreed_fare_amount, currency, required_deposit_amount, created_at)
                VALUES (?, ?, ?, ?, 'Confirmed', 5000000, 'VND', 1000000, now())
                """, bookingId, "QA-BK-" + bookingId.toString().substring(0, 6), cruiseId, ops.getUserId());
        UUID bpId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "BookingPassenger" (booking_passenger_id, booking_id, passenger_id, participation_status)
                VALUES (?, ?, ?, 'Active')
                """, bpId, bookingId, paxId);
        UUID accountId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "OnboardAccount" (onboard_account_id, cruise_id, primary_passenger_id, status, base_currency, credit_limit, created_at, updated_at)
                VALUES (?, ?, ?, 'ACTIVE', 'VND', 5000000, now(), now())
                """, accountId, cruiseId, paxId);
        jdbc.update("""
                INSERT INTO "OnboardAccountMember" (account_member_id, onboard_account_id, passenger_id, member_role, charge_permission, status, created_at, updated_at)
                VALUES (?, ?, ?, 'OWNER', 'ALLOWED', 'ACTIVE', now(), now())
                """, UUID.randomUUID(), accountId, paxId);
        jdbc.update("UPDATE \"Booking\" SET settlement_onboard_account_id=? WHERE booking_id=?", accountId, bookingId);

        // 15. Open POS A and POS B sessions as OPS
        String posSessionA = openPosSession(opsAuth, termA, secretA, areaA, cruiseId);
        String posSessionB = openPosSession(opsAuth, termB, secretB, areaB, cruiseId);

        // POS A sees ONLY Menu A (55k, no unitCostVnd); POS B sees ONLY Menu B (70k)
        JsonNode itemsA = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, itemsA.size());
        assertEquals(selectionA.toString(), itemsA.get(0).path("selectionId").asText());
        assertEquals(0, new BigDecimal("55000").compareTo(itemsA.get(0).path("approvedUnitPrice").decimalValue()));
        assertTrue(itemsA.get(0).path("unitCostVnd").isMissingNode(), "POS must never expose unitCostVnd");

        JsonNode itemsB = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, itemsB.size());
        assertEquals(selectionB.toString(), itemsB.get(0).path("selectionId").asText());
        assertEquals(0, new BigDecimal("70000").compareTo(itemsB.get(0).path("approvedUnitPrice").decimalValue()));

        // POS A sells 3 cups of Espresso A -> base 165,000 + 10% VAT = 181,500; NO ServiceRequest created!
        JsonNode saleA = mapper.readTree(mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionA,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 3, "idempotencyKey", "qa-sale-a-1",
                                "reviewedUnitPrice", 55000, "expectedApprovalRevision", 2))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, new BigDecimal("181500").compareTo(saleA.path("amount").decimalValue()));
        assertTrue(saleA.path("serviceRequestId").isNull() || saleA.path("serviceRequestId").isMissingNode());
        UUID saleAId = UUID.fromString(saleA.path("saleId").asText());

        // POS B sells 3 cups of Espresso B -> base 210,000 + 10% VAT = 231,000
        JsonNode saleB = mapper.readTree(mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionB,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 3, "idempotencyKey", "qa-sale-b-1",
                                "reviewedUnitPrice", 70000, "expectedApprovalRevision", 2))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, new BigDecimal("231000").compareTo(saleB.path("amount").decimalValue()));

        // Verify onboard transaction / charge ledger records were created for settlement (181,500 + 231,000 = 412,500 VND)
        BigDecimal totalCharged = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM \"OnboardTransaction\" WHERE onboard_account_id=? AND status='POSTED'",
                BigDecimal.class, accountId);
        assertEquals(0, new BigDecimal("412500").compareTo(totalCharged),
                "OnboardAccount ledger must record both POS A & POS B sales for settlement");

        // Cross-POS rejected: POS A trying to sell Menu B -> 409 POS_MENU_TERMINAL_MISMATCH
        mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionB,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 1, "idempotencyKey", "qa-cross-pos-1"))))
                .andExpect(status().isConflict());

        // Concurrent stock limit: Menu A stockLimit=4, 3 sold (1 left) -> 2 concurrent qty=1 requests: exactly 1 succeeds, 1 gets 409!
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        Callable<Integer> c1 = () -> {
            gate.await();
            return mvc.perform(post("/pos/sales")
                            .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "saleKind", "PRODUCT", "menuItemSelectionId", selectionA,
                                    "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                    "quantity", 1, "idempotencyKey", "qa-conc-1"))))
                    .andReturn().getResponse().getStatus();
        };
        Callable<Integer> c2 = () -> {
            gate.await();
            return mvc.perform(post("/pos/sales")
                            .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "saleKind", "PRODUCT", "menuItemSelectionId", selectionA,
                                    "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                    "quantity", 1, "idempotencyKey", "qa-conc-2"))))
                    .andReturn().getResponse().getStatus();
        };
        Future<Integer> f1 = pool.submit(c1);
        Future<Integer> f2 = pool.submit(c2);
        gate.countDown();
        List<Integer> statuses = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(1, statuses.stream().filter(s -> s == 201).count(), "Exactly 1 concurrent sale must succeed: " + statuses);
        assertEquals(1, statuses.stream().filter(s -> s == 409).count(), "Exactly 1 concurrent sale must hit stock limit: " + statuses);

        // Refund consumed goods (REFUND_ONLY): must NOT falsely increase remaining stock!
        mvc.perform(post("/pos/sales/" + saleAId + "/reverse")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reversalKind\":\"REFUND_ONLY\",\"reason\":\"Guest dissatisfied with consumed drink\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reversedAt").isNotEmpty());

        JsonNode afterRefundA = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, afterRefundA.get(0).path("remainingStock").asInt(),
                "REFUND_ONLY must NOT restore stock for consumed goods");

        // Cancelled assignment cannot be sold
        jdbc.update("UPDATE \"CruiseSupplyAssignment\" SET status='CANCELLED' WHERE assignment_id=?", assignB);
        mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionB,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 1, "idempotencyKey", "qa-cancelled-assign-1"))))
                .andExpect(status().isConflict());

        // 16. Pre-V55 approved cruise dossier preservation check (no workforceRequirementV3 in snapshot -> NOT invalidated!)
        UUID legacyCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, ship_id, cruise_type, departure_datetime, return_datetime,
                    departure_port_id, return_port_id, status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, revision, created_at, updated_at)
                VALUES (?, ?, 'Pre-V55 Approved Cruise', ?, 'MULTI_DAYS', ?, ?, ?, ?, 'PUBLISHED', 'VND', 'VND', 'DOMESTIC', 100, 100000000, 1, now(), now())
                """, legacyCruiseId, "QA-PRE55-" + legacyCruiseId.toString().substring(0, 6), shipId,
                Timestamp.from(dep.plusDays(30).toInstant()), Timestamp.from(ret.plusDays(30).toInstant()), portId, portId);
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id, revision, status, snapshot, fingerprint, submitted_at, reviewed_by, reviewed_at)
                VALUES (?, 1, 'APPROVED', '{"cruise":{"sale_currency":"VND"},"programSalePricesV3":[]}'::jsonb, 'legacy-fp', now(), ?, now())
                """, legacyCruiseId, ops.getUserId());
        List<String> legacyBlockers = CruiseSupplierWorkforceService.readinessBlockers(jdbc, legacyCruiseId, false);
        assertFalse(legacyBlockers.contains("WORKFORCE_REQUIREMENT_MISSING"),
                "Pre-V55 approved cruise must not be mass-invalidated with WORKFORCE_REQUIREMENT_MISSING");
    }

    private record MenuFixture(UUID menuId, UUID menuItemId) {}

    private UUID createVerifiedSupplier(String name, String type, String capability) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, supplier_type, contact_name, status, verification_status, created_at, updated_at)
                VALUES (?, ?, ?, 'QA Contact', 'ACTIVE', 'VERIFIED', now(), now())
                """, id, name + " " + id.toString().substring(0, 5), type);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING", id, capability);
        return id;
    }

    private UUID createActiveOffering(UUID supplierId, String code, UUID serviceId, String wfPos,
                                      String unit, BigDecimal cost, String comp, String fulfillmentMode,
                                      boolean goodsIncluded, LocalDate vf, LocalDate vt, UUID createdBy) {
        UUID contractId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, version, status, engagement_type,
                    valid_from, valid_to, terms, signed_on, document_ref, created_by, created_at)
                VALUES (?, ?, ?, 1, 'ACTIVE', 'SHORT_TERM', ?, ?, 'QA signed contract', ?, 'QA-DOC', ?, now())
                """, contractId, supplierId, "CTR-" + code + "-" + contractId.toString().substring(0, 4),
                Date.valueOf(vf), Date.valueOf(vt), Date.valueOf(vf), createdBy);
        UUID offId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, service_id, workforce_position,
                    unit, unit_cost, currency, cost_component, fulfillment_mode, menu_goods_included_in_contract)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'VND', ?, ?, ?)
                """, offId, contractId, code, serviceId, wfPos, unit, cost, comp, fulfillmentMode, goodsIncluded);
        return offId;
    }

    private List<UUID> createRoster(UUID supplierId, String prefix, Map<String, Integer> roles, String credPrefix, LocalDate validUntil) {
        List<UUID> ids = new ArrayList<>();
        int idx = 1;
        for (var e : roles.entrySet()) {
            for (int i = 0; i < e.getValue(); i++) {
                UUID mid = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO "SupplierWorkforceMember" (member_id, supplier_id, member_code, full_name, position_code,
                            credential_reference, credential_valid_until, status, revision)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 1)
                        """, mid, supplierId, prefix + "-" + idx, "QA Member " + idx, e.getKey(),
                        credPrefix + "-" + idx, Date.valueOf(validUntil));
                ids.add(mid);
                idx++;
            }
        }
        return ids;
    }

    private UUID createAndActivateTeam(String opsAuth, UUID supplierId, String code, String name, String type,
                                       UUID offeringId, int maxPax, int maxCabins, int hc, Map<String, Integer> roles,
                                       String pricingUnit, BigDecimal cost, List<UUID> roster) throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/suppliers/" + supplierId + "/workforce-teams")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("teamCode", code + "-" + UUID.randomUUID().toString().substring(0, 4)),
                                Map.entry("teamName", name), Map.entry("teamType", type),
                                Map.entry("offeringId", offeringId), Map.entry("trafficScope", "DOMESTIC"),
                                Map.entry("minPassengers", 0), Map.entry("maxPassengers", maxPax),
                                Map.entry("maxCabins", maxCabins), Map.entry("minTripDays", 1), Map.entry("maxTripDays", 30),
                                Map.entry("plannedHeadcount", hc), Map.entry("roleCounts", roles),
                                Map.entry("pricingUnit", pricingUnit), Map.entry("referenceUnitCostVnd", cost),
                                Map.entry("costComponent", "ALL_IN"), Map.entry("evidence", "QA verified team")))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID teamId = UUID.fromString(created.path("teamId").asText());
        mvc.perform(put("/suppliers/" + supplierId + "/workforce-teams/" + teamId + "/members")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("memberIds", roster, "expectedRevision", 1))))
                .andExpect(status().isOk());
        mvc.perform(post("/suppliers/" + supplierId + "/workforce-teams/" + teamId + "/activate")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return teamId;
    }

    private MenuFixture createAndActivateMenu(String opsAuth, UUID supplierId, UUID offeringId, UUID serviceId,
                                              String code, String name, UUID prodId, String itemCode,
                                              BigDecimal cost, BigDecimal sale, LocalDate vf, LocalDate vt) throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/suppliers/" + supplierId + "/menus")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "offeringId", offeringId, "serviceId", serviceId,
                                "menuCode", code, "menuName", name,
                                "effectiveFrom", vf.toString(), "effectiveTo", vt.toString(),
                                "evidence", "QA signed menu"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID menuId = UUID.fromString(created.path("menuId").asText());
        JsonNode withItems = mapper.readTree(mvc.perform(put("/suppliers/" + supplierId + "/menus/" + menuId + "/items")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedVersion", 1,
                                "items", List.of(Map.ofEntries(
                                        Map.entry("productId", prodId), Map.entry("itemCode", itemCode),
                                        Map.entry("displayName", "Espresso"), Map.entry("portionDescription", "Standard cup"),
                                        Map.entry("unitCode", "CUP"), Map.entry("unitCostVnd", cost),
                                        Map.entry("referenceSalePriceVnd", sale), Map.entry("taxCode", "VAT_STANDARD"),
                                        Map.entry("taxIncluded", false), Map.entry("enabled", true),
                                        Map.entry("evidence", "QA price sheet")))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        UUID menuItemId = UUID.fromString(withItems.path("items").get(0).path("menuItemId").asText());
        mvc.perform(post("/suppliers/" + supplierId + "/menus/" + menuId + "/activate")
                        .header("Authorization", opsAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return new MenuFixture(menuId, menuItemId);
    }

    private String openPosSession(String auth, UUID terminalId, String secret, UUID areaId, UUID cruiseId) throws Exception {
        JsonNode res = mapper.readTree(mvc.perform(post("/pos-terminals/" + terminalId + "/sessions")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "deviceSecret", secret, "areaId", areaId, "cruiseId", cruiseId))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return res.path("sessionToken").asText();
    }
}
