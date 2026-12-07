package com.casms.ship.service;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.dto.v1.InternationalPaymentDtos.InitiateSettlementRequest;
import com.casms.payment.enums.InvoiceDocumentType;
import com.casms.payment.service.InternationalCruisePaymentService;
import com.casms.payment.service.InvoiceService;
import com.casms.pos.PosDtos;
import com.casms.pos.PosService;
import com.casms.security.jwt.JwtService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.CruiseServiceBundleService;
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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full zero-shortcut real PostgreSQL HTTP E2E acceptance test for V55/V56/V57:
 * - OPS creates contracts, offerings (via HTTP including menuGoodsIncludedInContract),
 *   APPROVED ShipWorkforceRequirement, ACTIVE teams (structured credential_type), ACTIVE menus on OP-PROD-011
 * - CRM creates cruise workflow, selects teams (small team rejected 422, TEAM_TRIP 60M/12 crew = 60M),
 *   budget, economics forecast (sum(costGroups) == projectedCostVnd & projectedMenuRevenueVnd > 0)
 * - ASM selects supply assignments via HTTP, selects 2 menus on same Service, completes ASM handoff via HTTP
 * - Mixed MENU_ONLY & SERVICE_ONLY on the same Service: bundle rejects MENU_ONLY (422) and accepts SERVICE_ONLY
 * - Finance confirms baseline insurance via HTTP
 * - Ship Manager places 2 assignments of same Service onto Area A/POS A & Area B/POS B via HTTP
 *   (omitting supplyAssignmentId rejected 422), completes SHIP_CHECKED via HTTP
 * - CRM reads full dossier, submits via HTTP (unassigned CRM 403, CRM approve 403)
 * - OPS approves via HTTP -> ready via HTTP -> open-sale via HTTP -> start via HTTP (NO shortcut SQL!)
 * - Booking, onboard account, POS A (55k) & POS B (70k) sales (+10% VAT, NO ServiceRequest), cross-POS 409,
 *   concurrent stock race (1x201, 1x409), REFUND_ONLY (VOID + original_transaction_id + AuditLog + 0 restock + double-refund 409),
 *   PHYSICAL_RETURN (returnedQuantity=2 -> +2 stock), Onboard Invoice & FinalSettlement exact balance/tax match
 * - Pre-V55 approved published cruise preserved; re-opened DRAFT enforces current V55 requirement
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
    @Autowired RolePermissionRepository rolePermissions;
    @Autowired PosService posService;
    @Autowired InvoiceService invoiceService;
    @Autowired InternationalCruisePaymentService settlementService;
    @Autowired CruiseServiceBundleService bundleService;

    private User createUser(String prefix, Role role) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 6);
        User u = new User();
        u.setUsername(uniq);
        u.setPasswordHash("$2a$10$dummydummydummydummydummydummydummydummydummydummydum");
        u.setEmail(uniq + "@casms.qa");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(new java.util.HashSet<>(Set.of(role)));
        u = users.saveAndFlush(u);
        return u;
    }

    private String bearer(User u) {
        return "Bearer " + jwtService.generateToken(u.getUsername(), u.getUserId());
    }

    @Test
    void fullV55HttpEndToEndFlowOnRealPostgres() throws Exception {
        User ops = createUser("qa_ops", Role.OPERATIONS_MANAGER);
        User crm = createUser("qa_crm", Role.CRUISE_MANAGER);
        User otherCrm = createUser("qa_crm2", Role.CRUISE_MANAGER);
        User asm = createUser("qa_asm", Role.ACTIVITY_SERVICE_MANAGER);
        User fin = createUser("qa_fin", Role.FINANCE_OFFICER);
        User sm = createUser("qa_sm", Role.SHIP_MANAGER);
        User companyStaff = createUser("qa_staff", Role.ONBOARD_STAFF);

        String opsAuth = bearer(ops);
        String crmAuth = bearer(crm);
        String otherCrmAuth = bearer(otherCrm);
        String asmAuth = bearer(asm);
        String finAuth = bearer(fin);
        String smAuth = bearer(sm);

        // 1. Create QA Ship (total_capacity=150, 60 cabins), Deck, READY ShipModel, 3 Service Areas & 3 POS terminals via HTTP
        UUID shipId = UUID.randomUUID();
        String imo1 = validImo(shipId);
        String reg1 = "VN-HL-" + shipId.toString().substring(0, 6);
        jdbc.update("""
                INSERT INTO "Ship" (ship_id, ship_code, ship_name, total_capacity, total_decks, status, operational_profile, created_at, updated_at)
                VALUES (?, ?, 'QA Sovereign', 150, 5, 'IN_SERVICE',
                        jsonb_build_object(
                            'deliveryDate', '2024-01-15',
                            'imoNumber', ?::text,
                            'registrationCountry', 'VN',
                            'registrationNumber', ?::text,
                            'classificationSociety', 'VR',
                            'classificationDate', '2025-01-15',
                            'classificationExpiryDate', '2028-12-31'
                        ),
                        now(), now())
                """, shipId, "QA-SHP-" + shipId.toString().substring(0, 6), imo1, reg1);

        UUID deckId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Deck" (deck_id, ship_id, deck_number, deck_name, created_at, updated_at)
                VALUES (?, ?, 1, 'Main Deck', now(), now())
                """, deckId, shipId);

        UUID modelId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, status, created_at, updated_at)
                VALUES (?, ?, 1, 'https://qa.casms.test/model.glb', 'GLB', 'READY', now(), now())
                """, modelId, shipId);

        for (int i = 1; i <= 60; i++) {
            UUID cabId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "Cabin" (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'INTERIOR', 2, 'AVAILABLE', false, now(), now())
                    """, cabId, shipId, deckId, "QA-C" + i);
            jdbc.update("""
                    INSERT INTO "ShipModelObject" (ship_model_object_id, ship_model_id, node_key, deck_id, cabin_id, object_type, display_name, area_usage, created_at)
                    VALUES (?, ?, ?, ?, ?, 'CABIN', ?, 'OTHER', now())
                    """, UUID.randomUUID(), modelId, "cab_" + i, deckId, cabId, "Cabin " + i);
        }

        UUID areaA = UUID.randomUUID();
        UUID areaB = UUID.randomUUID();
        UUID areaC = UUID.randomUUID();
        UUID areaAct = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject" (ship_model_object_id, ship_model_id, node_key, deck_id, object_type, display_name, area_usage, created_at)
                VALUES (?, ?, 'node_cafe_a', ?, 'FACILITY', 'Cafe Deck A', 'SERVICE', now()),
                       (?, ?, 'node_cafe_b', ?, 'FACILITY', 'Cafe Deck B', 'SERVICE', now()),
                       (?, ?, 'node_cafe_c', ?, 'FACILITY', 'Cafe Tasting Lounge C', 'SERVICE', now()),
                       (?, ?, 'node_activity_lounge', ?, 'FACILITY', 'Main Activity Lounge', 'ACTIVITY_SPACE', now())
                """, areaA, modelId, deckId, areaB, modelId, deckId, areaC, modelId, deckId, areaAct, modelId, deckId);

        JsonNode credA = createPosViaHttp(opsAuth, shipId, areaA, "QA-POS-A-" + shipId.toString().substring(0, 4), "POS Cafe A");
        JsonNode credB = createPosViaHttp(opsAuth, shipId, areaB, "QA-POS-B-" + shipId.toString().substring(0, 4), "POS Cafe B");
        JsonNode credC = createPosViaHttp(opsAuth, shipId, areaC, "QA-POS-C-" + shipId.toString().substring(0, 4), "POS Lounge C");
        UUID termA = UUID.fromString(credA.path("terminal").path("terminalId").asText());
        UUID termB = UUID.fromString(credB.path("terminal").path("terminalId").asText());
        UUID termC = UUID.fromString(credC.path("terminal").path("terminalId").asText());
        String secretA = credA.path("deviceSecret").asText();
        String secretB = credB.path("deviceSecret").asText();

        // 2. Activate OP-PROD-011 (Espresso) & OP-SVC-007 (Espresso bar coffee) + ServiceOperationPolicy
        UUID prodId = jdbc.queryForObject("SELECT product_id FROM \"Product\" WHERE product_code='OP-PROD-011'", UUID.class);
        BigDecimal originalGlobalPrice = jdbc.queryForObject("SELECT unit_price FROM \"Product\" WHERE product_id=?", BigDecimal.class, prodId);
        jdbc.update("UPDATE \"Product\" SET status='ACTIVE' WHERE product_id=?", prodId);

        UUID svcId = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE service_code='OP-SVC-007'", UUID.class);
        jdbc.update("UPDATE \"Service\" SET status='ACTIVE', can_sell_independently=true, can_buy_onboard=true, price=150000, currency_code='VND' WHERE service_id=?", svcId);
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy" (service_id, permissions, updated_by_user_id, updated_at)
                VALUES (?, ARRAY['SERVICE_READ','SERVICE_SALE','SERVICE_REQUEST_READ','SERVICE_REQUEST_EXECUTE'], ?, now())
                ON CONFLICT (service_id) DO UPDATE SET permissions=EXCLUDED.permissions
                """, svcId, ops.getUserId());

        // 3. Create QA Suppliers & Contracts + Offerings via HTTP API (testing menuGoodsIncludedInContract!)
        LocalDate validFrom = LocalDate.now().minusDays(30);
        LocalDate validTo = LocalDate.now().plusDays(180);

        UUID crewSup = createVerifiedSupplier("QA Crew Co", "CREW_SUPPLY", "CREW_SUPPLY");
        UUID hkSup = createVerifiedSupplier("QA HK Co", "HOUSEKEEPING_CREW", "HOUSEKEEPING_CREW");
        UUID cafeSupA = createVerifiedSupplier("QA Cafe Supplier A", "CATERING", "ONBOARD_SERVICE");
        UUID cafeSupB = createVerifiedSupplier("QA Cafe Supplier B", "CATERING", "ONBOARD_SERVICE");
        UUID cafeSupC = createVerifiedSupplier("QA Cafe Experience C", "CATERING", "ONBOARD_SERVICE");
        UUID insSup = createVerifiedSupplier("QA Insurance Co", "INSURANCE", "INSURANCE");

        UUID crewOffSmall = createOfferingViaHttp(opsAuth, crewSup, "QA-CREW-S", null, "SHIP_CREW", "TEAM_TRIP", new BigDecimal("40000000"), "ALL_IN", "SERVICE_ONLY", false, validFrom, validTo);
        UUID crewOffMed = createOfferingViaHttp(opsAuth, crewSup, "QA-CREW-M", null, "SHIP_CREW", "TEAM_TRIP", new BigDecimal("60000000"), "ALL_IN", "SERVICE_ONLY", false, validFrom, validTo);
        UUID hkOff = createOfferingViaHttp(opsAuth, hkSup, "QA-HK-M", null, "HOUSEKEEPING", "TEAM_TRIP", new BigDecimal("20000000"), "ALL_IN", "SERVICE_ONLY", false, validFrom, validTo);
        UUID cafeOffA = createOfferingViaHttp(opsAuth, cafeSupA, "QA-CAFE-A", svcId, null, "TRIP", new BigDecimal("5000000"), "DIRECT_NON_LABOR", "MENU_ONLY", false, validFrom, validTo);
        UUID cafeOffB = createOfferingViaHttp(opsAuth, cafeSupB, "QA-CAFE-B", svcId, null, "TRIP", new BigDecimal("6000000"), "DIRECT_NON_LABOR", "MENU_ONLY", false, validFrom, validTo);
        // 3rd supplier on SAME Service (OP-SVC-007) using SERVICE_ONLY (verifies mixed MENU_ONLY + SERVICE_ONLY!)
        UUID cafeOffC = createOfferingViaHttp(opsAuth, cafeSupC, "QA-CAFE-C", svcId, null, "TRIP", new BigDecimal("3000000"), "DIRECT_NON_LABOR", "SERVICE_ONLY", false, validFrom, validTo);

        // 4. OPS creates & approves ShipWorkforceRequirement via HTTP (structured credential_type STCW_MASTER)
        String reqBody = mapper.writeValueAsString(Map.ofEntries(
                Map.entry("requirementCode", "QA-REQ-" + shipId.toString().substring(0, 6)),
                Map.entry("shipId", shipId),
                Map.entry("trafficScope", "DOMESTIC"),
                Map.entry("maxServicePassengers", 150),
                Map.entry("minCrew", 12),
                Map.entry("minHousekeeping", 6),
                Map.entry("minimumRoleCounts", Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "ENGINEER", 3, "SAILOR", 6)),
                Map.entry("credentialRequirements", Map.of("CAPTAIN", Map.of("requiredType", "STCW_MASTER"))),
                Map.entry("evidence", "QA Safe Manning Certificate #SMC-2026-01"),
                Map.entry("effectiveFrom", validFrom.toString()),
                Map.entry("effectiveTo", validTo.toString())));
        JsonNode createdReq = mapper.readTree(mvc.perform(post("/workforce-requirements")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON).content(reqBody))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID reqId = UUID.fromString(createdReq.path("requirementId").asText());
        mvc.perform(post("/workforce-requirements/" + reqId + "/approve")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        // 5. OPS creates & activates 3 teams (Small max 100 pax, Medium max 200 pax, HK 6) via HTTP roster API (PENDING -> ACTIVE, structured credentialType)
        List<UUID> smallRoster = createRosterViaHttp(opsAuth, crewSup, "S", Map.of("CAPTAIN", 1, "DECK_OFFICER", 1, "ENGINEER", 2, "SAILOR", 4), "STCW_MASTER", "STCW-S", validTo);
        List<UUID> medRoster = createRosterViaHttp(opsAuth, crewSup, "M", Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "ENGINEER", 3, "SAILOR", 6), "STCW_MASTER", "STCW-M", validTo);
        List<UUID> hkRoster = createRosterViaHttp(opsAuth, hkSup, "H", Map.of("HOUSEKEEPING", 6), "HK_CERT", "HK-REF", validTo);

        UUID smallTeamId = createAndActivateTeam(opsAuth, crewSup, "QA-T-S", "Small Crew", "SHIP_CREW", crewOffSmall, 100, 40, 8, Map.of("CAPTAIN", 1, "DECK_OFFICER", 1, "ENGINEER", 2, "SAILOR", 4), "TEAM_TRIP", new BigDecimal("40000000"), smallRoster);
        UUID medTeamId = createAndActivateTeam(opsAuth, crewSup, "QA-T-M", "Med Crew", "SHIP_CREW", crewOffMed, 200, 100, 12, Map.of("CAPTAIN", 1, "DECK_OFFICER", 2, "ENGINEER", 3, "SAILOR", 6), "TEAM_TRIP", new BigDecimal("60000000"), medRoster);
        UUID hkTeamId = createAndActivateTeam(opsAuth, hkSup, "QA-T-HK", "HK Team", "HOUSEKEEPING", hkOff, 200, 100, 6, Map.of("HOUSEKEEPING", 6), "TEAM_TRIP", new BigDecimal("20000000"), hkRoster);

        // 6. OPS creates & activates Menu A (OP-PROD-011: cost 25k, sale 55k) and Menu B (OP-PROD-011: cost 32k, sale 70k)
        MenuFixture menuA = createAndActivateMenu(opsAuth, cafeSupA, cafeOffA, svcId, "QA-MENU-A", "Cafe Menu A", prodId, "QA-ESP-A", new BigDecimal("25000"), new BigDecimal("55000"), validFrom, validTo);
        MenuFixture menuB = createAndActivateMenu(opsAuth, cafeSupB, cafeOffB, svcId, "QA-MENU-B", "Cafe Menu B", prodId, "QA-ESP-B", new BigDecimal("32000"), new BigDecimal("70000"), validFrom, validTo);
        assertEquals(0, originalGlobalPrice.compareTo(jdbc.queryForObject("SELECT unit_price FROM \"Product\" WHERE product_id=?", BigDecimal.class, prodId)));

        // 7. Create QA Cruise (DRAFT, 5 days, 100 pax, full itinerary + stops + windows + regulations + commercial terms)
        UUID portId = jdbc.queryForObject("SELECT port_id FROM \"Port\" WHERE country_code='VN' AND status='ACTIVE' LIMIT 1", UUID.class);
        String portTz = jdbc.queryForObject("SELECT time_zone_id FROM \"Port\" WHERE port_id=?", String.class, portId);

        ZoneId vn = ZoneId.of("Asia/Ho_Chi_Minh");
        Instant depInst = OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(65).truncatedTo(ChronoUnit.SECONDS).toInstant();
        LocalDate depDate = depInst.atZone(vn).toLocalDate();
        LocalDate retDate = depDate.plusDays(4);
        Instant retInst = retDate.atTime(18, 0).atZone(vn).toInstant();
        Instant bookingOpens = depInst.minus(10, ChronoUnit.DAYS);
        Instant bookingCloses = depInst.minus(2, ChronoUnit.HOURS);
        Instant guidanceOpens = bookingCloses.plus(10, ChronoUnit.MINUTES);
        Instant guidanceCloses = depInst.minus(10, ChronoUnit.MINUTES);

        UUID cruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cruise" (
                    cruise_id, cruise_code, cruise_name, ship_id, cruise_type, departure_datetime, return_datetime,
                    departure_port_id, return_port_id, booking_opens_at, booking_closes_at, guidance_opens_at, guidance_closes_at,
                    status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, preparation_coordinator_id, revision, created_at, updated_at
                ) VALUES (?, ?, 'QA V55 Voyage', ?, 'MULTI_DAYS', ?, ?, ?, ?, ?, ?, ?, ?,
                          'DRAFT', 'VND', 'VND', 'DOMESTIC', 100, 500000000, ?, 1, now(), now())
                """, cruiseId, "QA-CR-" + cruiseId.toString().substring(0, 6), shipId,
                Timestamp.from(depInst), Timestamp.from(retInst), portId, portId,
                Timestamp.from(bookingOpens), Timestamp.from(bookingCloses),
                Timestamp.from(guidanceOpens), Timestamp.from(guidanceCloses), crm.getUserId());

        UUID itinId = UUID.randomUUID();
        UUID day1Id = UUID.randomUUID();
        UUID day5Id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Itinerary" (itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, created_at, updated_at)
                VALUES (?, ?, 'QA V55 Itinerary', ?, ?, 'ROUND_TRIP', 'ACTIVE', now(), now())
                """, itinId, cruiseId, Date.valueOf(depDate), Date.valueOf(retDate));
        jdbc.update("""
                INSERT INTO "ItineraryDay" (itinerary_day_id, itinerary_id, day_number, date, day_type)
                VALUES (?, ?, 1, ?, 'PORT_DAY'),
                       (gen_random_uuid(), ?, 2, ?, 'SEA_DAY'),
                       (gen_random_uuid(), ?, 3, ?, 'SEA_DAY'),
                       (gen_random_uuid(), ?, 4, ?, 'SEA_DAY'),
                       (?, ?, 5, ?, 'PORT_DAY')
                """, day1Id, itinId, Date.valueOf(depDate),
                itinId, Date.valueOf(depDate.plusDays(1)),
                itinId, Date.valueOf(depDate.plusDays(2)),
                itinId, Date.valueOf(depDate.plusDays(3)),
                day5Id, itinId, Date.valueOf(retDate));
        jdbc.update("""
                INSERT INTO "CruiseStop" (cruise_stop_id, itinerary_id, arrival_itinerary_day_id, departure_itinerary_day_id, port_id, stop_order, planned_arrival, planned_departure, call_type, status, port_facts)
                VALUES (gen_random_uuid(), ?, ?, ?, ?, 1, ?, ?, 'NORMAL', 'PLANNED', jsonb_build_object('timeZoneId', ?::text)),
                       (gen_random_uuid(), ?, ?, ?, ?, 2, ?, ?, 'NORMAL', 'PLANNED', jsonb_build_object('timeZoneId', ?::text))
                """, itinId, day1Id, day1Id, portId, Timestamp.from(depInst), Timestamp.from(depInst.plusSeconds(1800)), portTz,
                itinId, day5Id, day5Id, portId, Timestamp.from(retInst.minusSeconds(1800)), Timestamp.from(retInst), portTz);
        // Add an internal-guidance OnboardActivity as part of the cruise program (satisfies ENTERTAINMENT_SHORE prep section)
        UUID guidanceSourceActId = jdbc.queryForObject(
                "SELECT onboard_activity_id FROM \"OnboardActivity\" WHERE catalog_entry=true AND internal_guidance_allowed=true LIMIT 1",
                UUID.class);
        jdbc.update("""
                INSERT INTO "OnboardActivity" (onboard_activity_id, activity_code, activity_name, start_time, end_time,
                    location, capacity, price, currency_code, status, cruise_id, area_object_id, source_activity_id,
                    responsible_user_id, required_staff_count, internal_guidance_allowed, internal_guidance_source, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, 'Welcome Briefing', ?, ?, 'Main Activity Lounge', 100, 0, 'VND', 'OPEN', ?, ?, ?,
                    ?, 1, true, true, now(), now())
                """, "QA-ACT-" + cruiseId.toString().substring(0, 6), Timestamp.from(depInst.plusSeconds(3600)),
                Timestamp.from(depInst.plusSeconds(7200)), cruiseId, areaAct, guidanceSourceActId, companyStaff.getUserId());

        // 8. CRM selects workforce teams & managers via HTTP
        // Small team (max 100 pax) on 150-pax ship -> REJECTED 422
        mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("teamId", smallTeamId, "expectedTeamRevision", 3))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CRUISE_WORKFORCE_CAPACITY_MISMATCH"));

        // Medium team (TEAM_TRIP 60M / 12 crew -> billed as 60M, qty=1, NOT 720M!)
        JsonNode crewAssign = mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("teamId", medTeamId, "expectedTeamRevision", 3))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, crewAssign.path("billableQuantity").asInt());
        assertEquals(0, new BigDecimal("60000000").compareTo(crewAssign.path("totalCostVnd").decimalValue()));

        // HK team (TEAM_TRIP 20M / 6 crew)
        mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("teamId", hkTeamId, "expectedTeamRevision", 3))))
                .andExpect(status().isCreated());

        // Company staff + 3 managers via HTTP
        mvc.perform(post("/cruise-plans/" + cruiseId + "/supplier-workforce/company-staff")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("userId", companyStaff.getUserId(), "roleInCruise", "ONBOARD_STAFF"))))
                .andExpect(status().isCreated());
        mvc.perform(put("/cruise-plans/" + cruiseId + "/supplier-workforce/managers")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "financeOfficerId", fin.getUserId(),
                                "shipManagerId", sm.getUserId(),
                                "operationsManagerId", ops.getUserId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blockers").isEmpty());

        // Economics assumption via HTTP
        mvc.perform(put("/cruises/" + cruiseId + "/preparation/economics-assumption")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("expectedRevision", 0),
                                Map.entry("minimumOperationalPassengers", 50),
                                Map.entry("forecastAncillaryNetVnd", 500000),
                                Map.entry("assumptionNote", "QA V55 room mix"),
                                Map.entry("forecastRoomsByType", Map.of("INTERIOR", 50)),
                                Map.entry("forecastAvgOccupancy", new BigDecimal("2.00"))))))
                .andExpect(status().isOk());

        // 9. Create 3 ServiceSchedules for SAME Service (OP-SVC-007): A (MENU_ONLY), B (MENU_ONLY), C (SERVICE_ONLY)
        UUID schedA = UUID.randomUUID();
        UUID schedB = UUID.randomUUID();
        UUID schedC = UUID.randomUUID();
        Instant schedStart = depInst;
        jdbc.update("""
                INSERT INTO "ServiceSchedule" (service_schedule_id, schedule_code, cruise_id, service_id, starts_at, ends_at, location, capacity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Cafe Deck A', 50, 'OPEN', now(), now()),
                       (?, ?, ?, ?, ?, ?, 'Cafe Deck B', 50, 'OPEN', now(), now()),
                       (?, ?, ?, ?, ?, ?, 'Cafe Tasting Lounge C', 30, 'OPEN', now(), now())
                """,
                schedA, "QA-SS-A-" + schedA.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(schedStart), Timestamp.from(retInst),
                schedB, "QA-SS-B-" + schedB.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(schedStart), Timestamp.from(retInst),
                schedC, "QA-SS-C-" + schedC.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(schedStart), Timestamp.from(retInst));

        // Dispatch V3 StaffingRequest via HTTP (automatically creates ASM CruiseWorkHandoff!)
        long cruiseRev = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);
        JsonNode dispatchedReq = mapper.readTree(mvc.perform(post("/cruises/" + cruiseId + "/staffing-requests")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleRevision\":" + cruiseRev + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workflowVersion").value("V3"))
                .andReturn().getResponse().getContentAsString()).path("data");
        UUID staffingReqId = UUID.fromString(dispatchedReq.path("id").asText());

        // ASM accepts ASM work handoff via HTTP
        Long asmWorkRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        mvc.perform(put("/cruise-work/" + cruiseId + "/ASM")
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("action", "ACCEPT", "revision", asmWorkRev))))
                .andExpect(status().isOk());

        // ASM selects all 3 supply assignments via HTTP (A=MENU_ONLY, B=MENU_ONLY, C=SERVICE_ONLY)
        UUID assignA = UUID.fromString(mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/service-supply/" + schedA)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("offeringId", cafeOffA, "quantity", 1))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data").path("assignmentId").asText());
        UUID assignB = UUID.fromString(mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/service-supply/" + schedB)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("offeringId", cafeOffB, "quantity", 1))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data").path("assignmentId").asText());
        UUID assignC = UUID.fromString(mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/service-supply/" + schedC)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("offeringId", cafeOffC, "quantity", 1))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data").path("assignmentId").asText());

        // ASM selects Menu A (plannedQty=4 <= stockLimit=4, 55k) and Menu B (plannedQty=5 <= stockLimit=5, 70k) via HTTP
        UUID selectionA = UUID.fromString(mapper.readTree(mvc.perform(put("/cruise-plans/" + cruiseId + "/service-supply/" + schedA + "/menu")
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "assignmentId", assignA, "menuId", menuA.menuId(),
                                "expectedMenuVersion", 1, "expectedAssignmentRevision", 1,
                                "items", List.of(Map.of(
                                        "menuItemId", menuA.menuItemId(),
                                        "proposedSaleAmountVnd", 55000,
                                        "plannedQuantity", 4, "stockLimit", 4))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").get(0).path("selectionId").asText());
        UUID selectionB = UUID.fromString(mapper.readTree(mvc.perform(put("/cruise-plans/" + cruiseId + "/service-supply/" + schedB + "/menu")
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "assignmentId", assignB, "menuId", menuB.menuId(),
                                "expectedMenuVersion", 1, "expectedAssignmentRevision", 1,
                                "items", List.of(Map.of(
                                        "menuItemId", menuB.menuItemId(),
                                        "proposedSaleAmountVnd", 70000,
                                        "plannedQuantity", 5, "stockLimit", 5))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").get(0).path("selectionId").asText());

        // Mixed MENU_ONLY vs SERVICE_ONLY check on SAME Service in CruiseServiceBundleService:
        // Adding MENU_ONLY schedA -> REJECTED 422 SERVICE_MENU_ONLY_NOT_PACKAGABLE
        CasmsPrincipal asmPrincipal = new CasmsPrincipal(asm, rolePermissions);
        var menuOnlyEx = assertThrows(com.casms.common.exception.BusinessException.class, () ->
                bundleService.create(cruiseId, new CruiseServiceBundleService.BundleInput(
                        "QA-PKG-BAD", "Invalid MenuOnly Pkg", "Should fail", 20, null, null, null,
                        null, null, null, null, null, null, null,
                        List.of(new CruiseServiceBundleService.ComponentInput(
                                CruiseServiceBundleService.ComponentKind.SERVICE, svcId, schedA, 1, "CUP"))),
                        asmPrincipal));
        assertEquals("SERVICE_MENU_ONLY_NOT_PACKAGABLE", menuOnlyEx.getCode());

        // Adding SERVICE_ONLY schedC of the SAME Service -> ALLOWED!
        var validPkg = bundleService.create(cruiseId, new CruiseServiceBundleService.BundleInput(
                "QA-PKG-OK-" + cruiseId.toString().substring(0, 4), "Coffee Tasting Pass", "Service-only tasting session",
                20, null, null, null, null, null, null, null, null, null, null,
                List.of(new CruiseServiceBundleService.ComponentInput(
                        CruiseServiceBundleService.ComponentKind.SERVICE, svcId, schedC, 1, "SESSION"))),
                asmPrincipal);
        assertNotNull(validPkg.packageId());

        // Complete ASM handoff via HTTP -> moves StaffingRequest to PENDING_FINANCE
        asmWorkRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        mvc.perform(put("/cruise-work/" + cruiseId + "/ASM")
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("action", "COMPLETE", "revision", asmWorkRev, "response", "ASM menus & supply ready"))))
                .andExpect(status().isOk());

        // 10. Finance confirms baseline insurance via HTTP -> promotes StaffingRequest to PENDING_SHIP_REVIEW
        JsonNode insView = mapper.readTree(mvc.perform(get("/cruise-plans/" + cruiseId + "/insurance").header("Authorization", finAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        mvc.perform(put("/cruise-plans/" + cruiseId + "/insurance/baseline")
                        .header("Authorization", finAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("expectedFingerprint", insView.path("programFingerprint").asText()),
                                Map.entry("expectedRevision", insView.path("revision").asInt()),
                                Map.entry("supplierId", insSup), Map.entry("riskLevel", "LOW"),
                                Map.entry("assessmentNote", "QA baseline coverage"),
                                Map.entry("premiumPerPersonDayVnd", 20000), Map.entry("sumInsuredVnd", 100000000),
                                Map.entry("validFrom", depInst.minus(1, ChronoUnit.DAYS).toString()),
                                Map.entry("validTo", retInst.plus(1, ChronoUnit.DAYS).toString()),
                                Map.entry("policyReference", "QA-INS-001"), Map.entry("coverageTerms", "Standard terms"),
                                Map.entry("exclusions", "None")))))
                .andExpect(status().isOk());

        // 11. Ship Manager activates the 3 areas via real HTTP PUT /ship-plan, then places Area A/POS A, Area B/POS B, Area C/POS C via HTTP!
        long sReqRev = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, staffingReqId);
        mvc.perform(put("/cruises/staffing-requests/" + staffingReqId + "/ship-plan")
                        .header("Authorization", smAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedRevision", sReqRev,
                                "activeAreaIds", List.of(areaA, areaB, areaC),
                                "needs", List.of()))))
                .andExpect(status().isOk());
        sReqRev = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, staffingReqId);
        // Omitting supplyAssignmentId when multiple assignments exist for OP-SVC-007 -> REJECTED 422 STAFFING_SUPPLY_ASSIGNMENT_REQUIRED
        mvc.perform(put("/cruises/staffing-requests/" + staffingReqId + "/service-placements/" + svcId)
                        .header("Authorization", smAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "areaId", areaA, "terminalId", termA, "expectedRevision", sReqRev))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("STAFFING_SUPPLY_ASSIGNMENT_REQUIRED"));

        // Place assignA -> Area A / POS A, assignB -> Area B / POS B, assignC -> Area C / POS C via HTTP!
        sReqRev = placeServiceViaHttp(smAuth, staffingReqId, svcId, areaA, termA, assignA, sReqRev);
        sReqRev = placeServiceViaHttp(smAuth, staffingReqId, svcId, areaB, termB, assignB, sReqRev);
        sReqRev = placeServiceViaHttp(smAuth, staffingReqId, svcId, areaC, termC, assignC, sReqRev);

        // Complete SHIP_CHECKED via HTTP
        mvc.perform(post("/cruises/staffing-requests/" + staffingReqId + "/SHIP_CHECKED")
                        .header("Authorization", smAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("expectedRevision", sReqRev, "comment", "All 3 supply placements verified"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SHIP_REVIEWED"));

        // 12. Verify CRM full dossier read, unassigned CRM 403, CRM cannot approve, and unified costs + menu revenue
        mvc.perform(get("/cruise-plans/" + cruiseId + "/insurance").header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.policyReference").value("QA-INS-001"));
        mvc.perform(get("/cruise-plans/" + cruiseId + "/service-supply/menus").header("Authorization", crmAuth))
                .andExpect(status().isOk());
        mvc.perform(get("/cruise-plans/" + cruiseId + "/insurance").header("Authorization", otherCrmAuth))
                .andExpect(status().isForbidden());
        mvc.perform(get("/cruise-plans/" + cruiseId).header("Authorization", otherCrmAuth))
                .andExpect(status().isForbidden());

        JsonNode supplyCosts = mapper.readTree(mvc.perform(get("/cruises/" + cruiseId + "/preparation/supply-costs").header("Authorization", crmAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        JsonNode forecast = mapper.readTree(mvc.perform(get("/cruises/" + cruiseId + "/preparation/economics-forecast").header("Authorization", crmAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        BigDecimal sumGroups = BigDecimal.ZERO;
        for (JsonNode g : supplyCosts.path("costGroups")) {
            sumGroups = sumGroups.add(g.path("amountVnd").decimalValue());
        }
        assertEquals("COMPLETE", forecast.path("status").asText());
        assertEquals(0, sumGroups.compareTo(forecast.path("projectedCostVnd").decimalValue()));
        // Menu A (4 * 55k = 220k) + Menu B (5 * 70k = 350k) = 570,000 VND projected net menu revenue!
        assertEquals(0, new BigDecimal("570000").compareTo(forecast.path("projectedMenuRevenueVnd").decimalValue()));

        // 13. REAL HTTP: CRM Submit -> OPS Approve -> OPS Ready -> OPS Open-Sale -> Start (ZERO shortcut SQL!)
        JsonNode planData = mapper.readTree(mvc.perform(get("/cruise-plans/" + cruiseId).header("Authorization", crmAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        long planRev = planData.path("revision").asLong();
        String planFp = planData.path("fingerprint").asText();

        JsonNode prepData = mapper.readTree(mvc.perform(get("/cruises/" + cruiseId + "/preparation").header("Authorization", crmAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        Map<String, Long> prepRevs = new LinkedHashMap<>();
        for (JsonNode sec : prepData.path("sections")) {
            prepRevs.put(sec.path("sectionCode").asText(), sec.path("revision").asLong());
        }

        // CRM submits via HTTP
        mvc.perform(post("/cruise-plans/" + cruiseId + "/submit")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedRevision", planRev, "fingerprint", planFp,
                                "preparationEvidence", "QA V55 dossier ready", "preparationRevisions", prepRevs))))
                .andExpect(status().isOk());

        // CRM cannot approve (403)
        mvc.perform(post("/cruise-plans/" + cruiseId + "/approve")
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("expectedRevision", planRev + 1, "fingerprint", planFp))))
                .andExpect(status().isForbidden());

        // OPS approves via HTTP -> verifies snapshot contains menuPricesV3 & workforceRequirementV3
        JsonNode opsPlan = mapper.readTree(mvc.perform(get("/cruise-plans/" + cruiseId).header("Authorization", opsAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        JsonNode approvedPlan = mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/approve")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedRevision", opsPlan.path("revision").asLong(),
                                "fingerprint", opsPlan.path("fingerprint").asText()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planStatus").value("APPROVED"))
                .andReturn().getResponse().getContentAsString()).path("data");

        String savedSnapshot = jdbc.queryForObject(
                "SELECT snapshot::text FROM \"CruisePlanReview\" WHERE cruise_id=? AND status='APPROVED' ORDER BY revision DESC LIMIT 1",
                String.class, cruiseId);
        JsonNode snapNode = mapper.readTree(savedSnapshot);
        assertEquals(2, snapNode.path("menuPricesV3").size(), "Approved snapshot must contain both Menu A & Menu B prices");
        assertFalse(snapNode.path("workforceRequirementV3").isMissingNode(), "Approved snapshot must contain workforceRequirementV3");
        // OPS marks READY via HTTP
        JsonNode readyPlan = mapper.readTree(mvc.perform(post("/cruise-plans/" + cruiseId + "/ready")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "expectedRevision", approvedPlan.path("revision").asLong(),
                                "fingerprint", approvedPlan.path("fingerprint").asText()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readyStatus").value("READY"))
                .andReturn().getResponse().getContentAsString()).path("data");
        long approvedRev = readyPlan.path("revision").asLong();

        // OPS opens sale via HTTP
        JsonNode readiness = mapper.readTree(mvc.perform(get("/cruise/" + cruiseId + "/sale-readiness?saleScope=CABIN_ONLY")
                        .header("Authorization", opsAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        mvc.perform(post("/cruise/" + cruiseId + "/open-sale")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleScope", "CABIN_ONLY",
                                "expectedRevision", readiness.path("cruiseRevision").asLong(),
                                "fingerprint", readiness.path("fingerprint").asText()))))
                .andExpect(status().isOk());

        // Satisfy Departure Gate prerequisites: submit & confirm preparation sections via HTTP & publish safety guidance
        JsonNode prepOverview = mapper.readTree(mvc.perform(get("/cruises/" + cruiseId + "/preparation")
                        .header("Authorization", opsAuth))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        for (JsonNode sec : prepOverview.path("sections")) {
            String status = sec.path("status").asText();
            if (!"CONFIRMED".equalsIgnoreCase(status)) {
                String code = sec.path("sectionCode").asText();
                long secRev = sec.path("revision").asLong();
                if (!"SUBMITTED".equalsIgnoreCase(status)) {
                    String submitAuth = "TECHNICAL_NAUTICAL".equals(code) ? smAuth : crmAuth;
                    JsonNode submitted = mapper.readTree(mvc.perform(post("/cruises/" + cruiseId + "/preparation/" + code + "/submit")
                                    .header("Authorization", submitAuth).contentType(MediaType.APPLICATION_JSON)
                                    .content(mapper.writeValueAsString(Map.of(
                                            "evidence", "QA verified section " + code,
                                            "notes", "Ready for departure",
                                            "expectedRevision", secRev))))
                            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
                    secRev = submitted.path("revision").asLong();
                }
                mvc.perform(post("/cruises/" + cruiseId + "/preparation/" + code + "/confirm")
                                .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "notes", "QA departure confirmed",
                                        "expectedRevision", secRev))))
                        .andExpect(status().isOk());
            }
        }
        jdbc.update("""
                INSERT INTO "GuidanceSession" (guidance_session_id, cruise_id, session_name, location, start_at, end_at,
                    instructor_user_id, status, content, published_at, published_by, revision)
                VALUES (gen_random_uuid(), ?, 'QA Pre-Departure Safety Briefing', 'Main Lounge', ?, ?, ?, 'Published',
                    'Mandatory safety and muster station briefing.', now(), ?, 1)
                """, cruiseId, Timestamp.from(guidanceOpens), Timestamp.from(guidanceCloses), ops.getUserId(), ops.getUserId());

        // OPS starts cruise via HTTP (PUBLISHED -> IN_PROGRESS, NO shortcut SQL!)
        mvc.perform(post("/cruise/" + cruiseId + "/start")
                        .header("Authorization", opsAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));

        // 14. Create Passenger, Confirmed Booking & Active OnboardAccount (5M allowance)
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

        // Wait until the scheduled serving window (depInst) opens in real time so POS checks live window honestly
        long waitMs = Duration.between(Instant.now(), depInst).toMillis() + 500L;
        if (waitMs > 0) {
            Thread.sleep(Math.min(waitMs, 90_000L));
        }

        // 15-18. Shared Segment 3 & 4 verification: POS A/B isolation, concurrent stock, REFUND_ONLY,
        // partial PHYSICAL_RETURN, Invoice & FinalSettlement reconciliation, cancelled assignment, relocateTerminal
        verifyPosRefundInvoiceSettlementAndRelocate(
                ops, fin, opsAuth, cruiseId, bpId, accountId, approvedRev,
                areaA, areaB, areaC, termA, termB, secretA, secretB,
                assignA, assignB, selectionA, selectionB);

        // 19. Pre-V55 approved published cruise preserved; when re-opened to DRAFT, current V55 requirement IS enforced!
        UUID legacyShipId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"Ship\" (ship_id, ship_code, ship_name, total_capacity, total_decks, status, created_at, updated_at) VALUES (?, ?, 'Legacy Ship', 100, 3, 'IN_SERVICE', now(), now())",
                legacyShipId, "QA-LSH-" + legacyShipId.toString().substring(0, 5));
        UUID legacyCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, ship_id, cruise_type, departure_datetime, return_datetime,
                    departure_port_id, return_port_id, status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, revision, created_at, updated_at)
                VALUES (?, ?, 'Pre-V55 Approved Cruise', ?, 'MULTI_DAYS', ?, ?, ?, ?, 'PUBLISHED', 'VND', 'VND', 'DOMESTIC', 80, 100000000, 1, now(), now())
                """, legacyCruiseId, "QA-PRE55-" + legacyCruiseId.toString().substring(0, 6), legacyShipId,
                Timestamp.from(depInst.plus(30, ChronoUnit.DAYS)), Timestamp.from(retInst.plus(30, ChronoUnit.DAYS)), portId, portId);
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id, revision, status, snapshot, fingerprint, submitted_at, reviewed_by, reviewed_at)
                VALUES (?, 1, 'APPROVED', '{"cruise":{"sale_currency":"VND"},"programSalePricesV3":[]}'::jsonb, 'legacy-fp', now(), ?, now())
                """, legacyCruiseId, ops.getUserId());
        assertFalse(CruiseSupplierWorkforceService.readinessBlockers(jdbc, legacyCruiseId, false).contains("WORKFORCE_REQUIREMENT_MISSING"),
                "Pre-V55 approved PUBLISHED cruise must not be mass-invalidated");

        // When re-opened to DRAFT for re-submission, current V55 requirement MUST apply!
        jdbc.update("UPDATE \"Cruise\" SET status='DRAFT' WHERE cruise_id=?", legacyCruiseId);
        assertTrue(CruiseSupplierWorkforceService.readinessBlockers(jdbc, legacyCruiseId, false).contains("WORKFORCE_REQUIREMENT_MISSING"),
                "Re-opened DRAFT cruise must apply current V55 workforce requirement");
    }

    /**
     * Focused Segment 3 & 4 integration test (uses IN_PROGRESS fixture ONLY here, never in full E2E).
     * Verifies 2-supplier POS menu isolation, cross-menu block, concurrent stock race, REFUND_ONLY,
     * partial PHYSICAL_RETURN, double-refund block, Charge/VOID/AuditLog/Tax/Invoice/FinalSettlement
     * reconciliation, cancelled assignment block, and relocateTerminal assignment sync.
     */
    @Test
    void segment3And4_posRefundInvoiceSettlementAndRelocateOnPostgres() throws Exception {
        User ops = createUser("qa_s34_ops", Role.OPERATIONS_MANAGER);
        User fin = createUser("qa_s34_fin", Role.FINANCE_OFFICER);
        String opsAuth = bearer(ops);

        UUID shipId = UUID.randomUUID();
        String imo2 = validImo(shipId);
        String reg2 = "VN-S34-" + shipId.toString().substring(0, 6);
        jdbc.update("""
                INSERT INTO "Ship" (ship_id, ship_code, ship_name, total_capacity, total_decks, status, operational_profile, created_at, updated_at)
                VALUES (?, ?, 'QA Seg34 Ship', 150, 3, 'IN_SERVICE',
                        jsonb_build_object(
                            'deliveryDate', '2024-01-15',
                            'imoNumber', ?::text,
                            'registrationCountry', 'VN',
                            'registrationNumber', ?::text,
                            'classificationSociety', 'VR',
                            'classificationDate', '2025-01-15',
                            'classificationExpiryDate', '2028-12-31'
                        ),
                        now(), now())
                """, shipId, "QA-S34-" + shipId.toString().substring(0, 5), imo2, reg2);
        UUID deckId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"Deck\" (deck_id, ship_id, deck_number, deck_name, created_at, updated_at) VALUES (?, ?, 1, 'Deck 1', now(), now())", deckId, shipId);
        UUID modelId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"ShipModel\" (ship_model_id, ship_id, version, file_uri, file_format, status, created_at, updated_at) VALUES (?, ?, 1, 'https://qa.casms.test/s34.glb', 'GLB', 'READY', now(), now())", modelId, shipId);
        UUID areaA = UUID.randomUUID();
        UUID areaB = UUID.randomUUID();
        UUID areaC = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject" (ship_model_object_id, ship_model_id, node_key, deck_id, object_type, display_name, area_usage, created_at)
                VALUES (?, ?, 's34_a', ?, 'FACILITY', 'Seg34 Cafe A', 'SERVICE', now()),
                       (?, ?, 's34_b', ?, 'FACILITY', 'Seg34 Cafe B', 'SERVICE', now()),
                       (?, ?, 's34_c', ?, 'FACILITY', 'Seg34 Lounge C', 'SERVICE', now())
                """, areaA, modelId, deckId, areaB, modelId, deckId, areaC, modelId, deckId);

        JsonNode credA = createPosViaHttp(opsAuth, shipId, areaA, "QA-S34-PA-" + shipId.toString().substring(0, 4), "POS S34 A");
        JsonNode credB = createPosViaHttp(opsAuth, shipId, areaB, "QA-S34-PB-" + shipId.toString().substring(0, 4), "POS S34 B");
        UUID termA = UUID.fromString(credA.path("terminal").path("terminalId").asText());
        UUID termB = UUID.fromString(credB.path("terminal").path("terminalId").asText());
        String secretA = credA.path("deviceSecret").asText();
        String secretB = credB.path("deviceSecret").asText();

        UUID prodId = jdbc.queryForObject("SELECT product_id FROM \"Product\" WHERE product_code='OP-PROD-011'", UUID.class);
        UUID svcId = jdbc.queryForObject("SELECT service_id FROM \"Service\" WHERE service_code='OP-SVC-007'", UUID.class);
        jdbc.update("UPDATE \"Product\" SET status='ACTIVE' WHERE product_id=?", prodId);
        jdbc.update("UPDATE \"Service\" SET status='ACTIVE', can_sell_independently=true, can_buy_onboard=true, price=150000, currency_code='VND' WHERE service_id=?", svcId);
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy" (service_id, permissions, updated_by_user_id, updated_at)
                VALUES (?, ARRAY['SERVICE_READ','SERVICE_SALE','SERVICE_REQUEST_READ','SERVICE_REQUEST_EXECUTE'], ?, now())
                ON CONFLICT (service_id) DO UPDATE SET permissions=EXCLUDED.permissions
                """, svcId, ops.getUserId());

        LocalDate validFrom = LocalDate.now().minusDays(30);
        LocalDate validTo = LocalDate.now().plusDays(180);
        UUID supA = createVerifiedSupplier("QA S34 Sup A", "CATERING", "ONBOARD_SERVICE");
        UUID supB = createVerifiedSupplier("QA S34 Sup B", "CATERING", "ONBOARD_SERVICE");
        UUID offA = createOfferingViaHttp(opsAuth, supA, "QA-S34-OA", svcId, null, "TRIP", new BigDecimal("5000000"), "DIRECT_NON_LABOR", "MENU_ONLY", false, validFrom, validTo);
        UUID offB = createOfferingViaHttp(opsAuth, supB, "QA-S34-OB", svcId, null, "TRIP", new BigDecimal("6000000"), "DIRECT_NON_LABOR", "MENU_ONLY", false, validFrom, validTo);
        MenuFixture menuA = createAndActivateMenu(opsAuth, supA, offA, svcId, "QA-S34-MA", "S34 Menu A", prodId, "S34-ESP-A", new BigDecimal("25000"), new BigDecimal("55000"), validFrom, validTo);
        MenuFixture menuB = createAndActivateMenu(opsAuth, supB, offB, svcId, "QA-S34-MB", "S34 Menu B", prodId, "S34-ESP-B", new BigDecimal("32000"), new BigDecimal("70000"), validFrom, validTo);

        UUID portId = jdbc.queryForObject("SELECT port_id FROM \"Port\" WHERE country_code='VN' AND status='ACTIVE' LIMIT 1", UUID.class);
        Instant depInst = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        Instant retInst = Instant.now().plus(Duration.ofDays(3)).truncatedTo(ChronoUnit.SECONDS);
        UUID cruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, ship_id, cruise_type, departure_datetime, return_datetime,
                    departure_port_id, return_port_id, status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, revision, created_at, updated_at)
                VALUES (?, ?, 'QA S34 Voyage', ?, 'MULTI_DAYS', ?, ?, ?, ?, 'IN_PROGRESS', 'VND', 'VND', 'DOMESTIC', 100, 100000000, 1, now(), now())
                """, cruiseId, "QA-S34-CR-" + cruiseId.toString().substring(0, 5), shipId,
                Timestamp.from(depInst), Timestamp.from(retInst), portId, portId);

        UUID schedA = UUID.randomUUID();
        UUID schedB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ServiceSchedule" (service_schedule_id, schedule_code, cruise_id, service_id, starts_at, ends_at, location, capacity, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'Seg34 Cafe A', 50, 'OPEN', now(), now()),
                       (?, ?, ?, ?, ?, ?, 'Seg34 Cafe B', 50, 'OPEN', now(), now())
                """, schedA, "S34-SA-" + schedA.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(depInst), Timestamp.from(retInst),
                schedB, "S34-SB-" + schedB.toString().substring(0, 5), cruiseId, svcId, Timestamp.from(depInst), Timestamp.from(retInst));

        UUID assignA = UUID.randomUUID();
        UUID assignB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseSupplyAssignment" (assignment_id, cruise_id, service_id, service_schedule_id, supplier_id, offering_id,
                    source_type, quantity, unit_cost_snapshot, currency, unit_snapshot, cost_component_snapshot, starts_at, ends_at,
                    status, area_id, terminal_id, revision, created_at)
                VALUES (?, ?, ?, ?, ?, ?, 'OUTSOURCED', 1, 5000000, 'VND', 'TRIP', 'DIRECT_NON_LABOR', ?, ?, 'CONFIRMED', ?, ?, 1, now()),
                       (?, ?, ?, ?, ?, ?, 'OUTSOURCED', 1, 6000000, 'VND', 'TRIP', 'DIRECT_NON_LABOR', ?, ?, 'CONFIRMED', ?, ?, 1, now())
                """, assignA, cruiseId, svcId, schedA, supA, offA, Timestamp.from(depInst), Timestamp.from(retInst), areaA, termA,
                assignB, cruiseId, svcId, schedB, supB, offB, Timestamp.from(depInst), Timestamp.from(retInst), areaB, termB);

        UUID selectionA = UUID.randomUUID();
        UUID selectionB = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseSupplierMenuItem" (selection_id, supply_assignment_id, menu_item_id, menu_version_snapshot,
                    unit_cost_snapshot_vnd, proposed_sale_amount_vnd, planned_quantity, stock_limit, status, revision)
                VALUES (?, ?, ?, 1, 25000, 55000, 4, 4, 'CONFIRMED', 1),
                       (?, ?, ?, 1, 32000, 70000, 5, 5, 'CONFIRMED', 1)
                """, selectionA, assignA, menuA.menuItemId(),
                selectionB, assignB, menuB.menuItemId());

        long approvedRev = 3L;
        String snapshotJson = mapper.writeValueAsString(Map.of(
                "cruise", Map.of("cruise_id", cruiseId.toString(), "ship_id", shipId.toString(), "sale_currency", "VND"),
                "menuPricesV3", List.of(
                        Map.ofEntries(
                                Map.entry("selection_id", selectionA.toString()),
                                Map.entry("assignment_id", assignA.toString()),
                                Map.entry("menu_id", menuA.menuId().toString()),
                                Map.entry("menu_item_id", menuA.menuItemId().toString()),
                                Map.entry("menu_version", 1),
                                Map.entry("product_id", prodId.toString()),
                                Map.entry("product_code", "OP-PROD-011"),
                                Map.entry("item_code", "S34-ESP-A"),
                                Map.entry("display_name", "S34 Menu A Espresso"),
                                Map.entry("unit_code", "CUP"),
                                Map.entry("supplier_id", supA.toString()),
                                Map.entry("offering_id", offA.toString()),
                                Map.entry("schedule_id", schedA.toString()),
                                Map.entry("service_id", svcId.toString()),
                                Map.entry("area_id", areaA.toString()),
                                Map.entry("terminal_id", termA.toString()),
                                Map.entry("currency", "VND"),
                                Map.entry("sale_amount_vnd", 55000),
                                Map.entry("tax_code", "VAT_STANDARD"),
                                Map.entry("tax_included", false),
                                Map.entry("stock_limit", 4)),
                        Map.ofEntries(
                                Map.entry("selection_id", selectionB.toString()),
                                Map.entry("assignment_id", assignB.toString()),
                                Map.entry("menu_id", menuB.menuId().toString()),
                                Map.entry("menu_item_id", menuB.menuItemId().toString()),
                                Map.entry("menu_version", 1),
                                Map.entry("product_id", prodId.toString()),
                                Map.entry("product_code", "OP-PROD-011"),
                                Map.entry("item_code", "S34-ESP-B"),
                                Map.entry("display_name", "S34 Menu B Espresso"),
                                Map.entry("unit_code", "CUP"),
                                Map.entry("supplier_id", supB.toString()),
                                Map.entry("offering_id", offB.toString()),
                                Map.entry("schedule_id", schedB.toString()),
                                Map.entry("service_id", svcId.toString()),
                                Map.entry("area_id", areaB.toString()),
                                Map.entry("terminal_id", termB.toString()),
                                Map.entry("currency", "VND"),
                                Map.entry("sale_amount_vnd", 70000),
                                Map.entry("tax_code", "VAT_STANDARD"),
                                Map.entry("tax_included", false),
                                Map.entry("stock_limit", 5)))));
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id, revision, submitted_revision, status, snapshot, fingerprint, submitted_at, reviewed_by, reviewed_at)
                VALUES (?, ?, 2, 'APPROVED', ?::jsonb, 's34-fp', now(), ?, now())
                """, cruiseId, approvedRev, snapshotJson, ops.getUserId());

        UUID paxId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"Passenger\" (passenger_id, full_name, email, phone_number, created_at) VALUES (?, 'QA S34 Guest', ?, '0900000002', now())",
                paxId, "s34_" + paxId.toString().substring(0, 6) + "@qa.test");
        UUID bookingId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Booking" (booking_id, booking_reference, cruise_id, booked_by_user_id, booking_status,
                    agreed_fare_amount, currency, required_deposit_amount, created_at)
                VALUES (?, ?, ?, ?, 'Confirmed', 5000000, 'VND', 1000000, now())
                """, bookingId, "QA-S34-BK-" + bookingId.toString().substring(0, 5), cruiseId, ops.getUserId());
        UUID bpId = UUID.randomUUID();
        jdbc.update("INSERT INTO \"BookingPassenger\" (booking_passenger_id, booking_id, passenger_id, participation_status) VALUES (?, ?, ?, 'Active')",
                bpId, bookingId, paxId);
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

        verifyPosRefundInvoiceSettlementAndRelocate(
                ops, fin, opsAuth, cruiseId, bpId, accountId, approvedRev,
                areaA, areaB, areaC, termA, termB, secretA, secretB,
                assignA, assignB, selectionA, selectionB);
    }

    private void verifyPosRefundInvoiceSettlementAndRelocate(
            User ops, User fin, String opsAuth, UUID cruiseId, UUID bpId, UUID accountId, long approvedRev,
            UUID areaA, UUID areaB, UUID areaC, UUID termA, UUID termB, String secretA, String secretB,
            UUID assignA, UUID assignB, UUID selectionA, UUID selectionB) throws Exception {
        String keyPrefix = cruiseId.toString().substring(0, 6);
        String posSessionA = openPosSession(opsAuth, termA, secretA, areaA, cruiseId);
        String posSessionB = openPosSession(opsAuth, termB, secretB, areaB, cruiseId);

        // POS A sees ONLY Menu A (55k, no unitCostVnd); POS B sees ONLY Menu B (70k)
        JsonNode itemsA = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, itemsA.size());
        assertEquals(selectionA.toString(), itemsA.get(0).path("selectionId").asText());
        assertEquals(0, new BigDecimal("55000").compareTo(itemsA.get(0).path("approvedUnitPrice").decimalValue()));
        assertTrue(itemsA.get(0).path("unitCostVnd").isMissingNode());

        JsonNode itemsB = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(1, itemsB.size());
        assertEquals(selectionB.toString(), itemsB.get(0).path("selectionId").asText());
        assertEquals(0, new BigDecimal("70000").compareTo(itemsB.get(0).path("approvedUnitPrice").decimalValue()));

        // POS A sells 3 cups of Espresso A (165k + 10% VAT = 181,500; NO ServiceRequest)
        JsonNode saleA = mapper.readTree(mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionA,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 3, "idempotencyKey", keyPrefix + "-sale-a-1",
                                "reviewedUnitPrice", 55000, "expectedApprovalRevision", approvedRev))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, new BigDecimal("181500").compareTo(saleA.path("amount").decimalValue()));
        assertTrue(saleA.path("serviceRequestId").isNull() || saleA.path("serviceRequestId").isMissingNode());
        UUID saleAId = UUID.fromString(saleA.path("saleId").asText());

        // POS B sells 3 cups of Espresso B (210k + 10% VAT = 231,000)
        JsonNode saleB = mapper.readTree(mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionB,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 3, "idempotencyKey", keyPrefix + "-sale-b-1",
                                "reviewedUnitPrice", 70000, "expectedApprovalRevision", approvedRev))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, new BigDecimal("231000").compareTo(saleB.path("amount").decimalValue()));
        UUID saleBId = UUID.fromString(saleB.path("saleId").asText());

        // Cross-POS rejected (409 POS_MENU_TERMINAL_MISMATCH)
        mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionB,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 1, "idempotencyKey", keyPrefix + "-cross-pos-1"))))
                .andExpect(status().isConflict());

        // Concurrent stock race on Menu A (stockLimit=4, 3 sold -> 1 left): 1x201 (60,500 VND), 1x409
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
                                    "quantity", 1, "idempotencyKey", keyPrefix + "-conc-1"))))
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
                                    "quantity", 1, "idempotencyKey", keyPrefix + "-conc-2"))))
                    .andReturn().getResponse().getStatus();
        };
        Future<Integer> f1 = pool.submit(c1);
        Future<Integer> f2 = pool.submit(c2);
        gate.countDown();
        List<Integer> statuses = List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(1, statuses.stream().filter(s -> s == 201).count(), "Concurrent race statuses: " + statuses);
        assertEquals(1, statuses.stream().filter(s -> s == 409).count(), "Concurrent race statuses: " + statuses);

        // REFUND_ONLY on Sale A (181,500): VOID linked to original_transaction_id, Charge preserved, AuditLog written, 0 restock!
        mvc.perform(post("/pos/sales/" + saleAId + "/reverse")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reversalKind\":\"REFUND_ONLY\",\"reason\":\"Guest dissatisfied with consumed drink\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reversedAt").isNotEmpty());

        // Double-refund rejected (409 POS_SALE_ALREADY_REVERSED)
        mvc.perform(post("/pos/sales/" + saleAId + "/reverse")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reversalKind\":\"REFUND_ONLY\",\"reason\":\"Duplicate attempt\"}"))
                .andExpect(status().isConflict());

        // Verify VOID transaction linked to original_transaction_id & Charge preserved & AuditLog recorded
        var revTxRow = jdbc.queryForMap("""
                SELECT t.transaction_type, t.amount, t.original_transaction_id, c.transaction_id AS orig_tx_id
                FROM "PosSale" s
                JOIN "OnboardTransaction" t ON t.transaction_id=s.reversal_transaction_id
                JOIN "Charge" c ON c.charge_id=s.charge_id
                WHERE s.sale_id=?
                """, saleAId);
        assertEquals("VOID", String.valueOf(revTxRow.get("transaction_type")));
        assertEquals(revTxRow.get("orig_tx_id"), revTxRow.get("original_transaction_id"),
                "Reversal transaction MUST link to original_transaction_id");
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id=? AND action='POS_PRODUCT_SALE_REVERSED'",
                Integer.class, saleAId));
        assertEquals(3, jdbc.queryForObject("""
                SELECT count(*) FROM "Charge" c
                JOIN "OnboardTransaction" t ON t.transaction_id=c.transaction_id
                WHERE t.onboard_account_id=?
                """, Integer.class, accountId), "Historical Charge rows must never be deleted");

        JsonNode afterRefundA = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(0, afterRefundA.get(0).path("remainingStock").asInt(),
                "REFUND_ONLY must NOT restore stock for consumed goods");

        // PHYSICAL_RETURN on Sale B (231,000, returnedQuantity=2 out of 3): restores EXACTLY 2 units (5 - 3 + 2 = 4)
        mvc.perform(post("/pos/sales/" + saleBId + "/reverse")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reversalKind\":\"PHYSICAL_RETURN\",\"returnedQuantity\":2,\"reason\":\"2 sealed cups returned\"}"))
                .andExpect(status().isOk());
        JsonNode afterReturnB = mapper.readTree(mvc.perform(get("/pos/menu-items")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertEquals(4, afterReturnB.get(0).path("remainingStock").asInt(),
                "PHYSICAL_RETURN must restore only the actually returned quantity (2)");

        // Onboard Invoice (FinalStatement + AdjustmentStatement) & Final Settlement exact reconciliation!
        // Total Charges = 181,500 + 231,000 + 60,500 = 473,000; Reversals = 181,500 + 231,000 = 412,500; Net due = 60,500 (base 55,000 + tax 5,500)
        var onboardInvoice = invoiceService.generateOnboardInvoice(accountId, InvoiceDocumentType.FinalStatement);
        assertEquals(0, new BigDecimal("60500").compareTo(onboardInvoice.getSnapshotNetAmountDue()),
                "Onboard FinalStatement net due must reflect POS reversals (60,500 VND)");
        BigDecimal invTaxSum = onboardInvoice.getLines().stream()
                .map(l -> l.getTaxAmountSnapshot() == null ? BigDecimal.ZERO : l.getTaxAmountSnapshot())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("5500").compareTo(invTaxSum),
                "Onboard FinalStatement net tax must equal 5,500 VND after reversals");
        assertTrue(onboardInvoice.getLines().stream().allMatch(l -> l.getTotalAmountSnapshot().signum() >= 0),
                "FinalStatement lines must remain non-negative");

        var adjustmentInvoice = invoiceService.generateOnboardInvoice(accountId, InvoiceDocumentType.AdjustmentStatement);
        assertEquals(2, adjustmentInvoice.getVersionNo(), "AdjustmentStatement must create a new version without mutating FinalStatement");
        assertEquals(0, new BigDecimal("60500").compareTo(adjustmentInvoice.getSnapshotNetAmountDue()),
                "AdjustmentStatement net due must equal 60,500 VND");
        assertTrue(adjustmentInvoice.getLines().stream().anyMatch(l -> l.getTotalAmountSnapshot().signum() < 0),
                "AdjustmentStatement must include signed negative reversal lines");
        BigDecimal adjTotalSum = adjustmentInvoice.getLines().stream()
                .map(l -> l.getTotalAmountSnapshot() == null ? BigDecimal.ZERO : l.getTotalAmountSnapshot())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("60500").compareTo(adjTotalSum),
                "AdjustmentStatement line totals must sum to net due 60,500 VND");

        CasmsPrincipal finPrincipal = new CasmsPrincipal(fin, rolePermissions);
        CasmsPrincipal opsPrincipal = new CasmsPrincipal(ops, rolePermissions);
        var settlement = settlementService.initiateSettlement(new InitiateSettlementRequest(accountId, null), finPrincipal);
        assertEquals(0, new BigDecimal("60500").compareTo(settlement.outstandingBalance()),
                "FinalSettlement outstanding balance must match Onboard Invoice net due (60,500 VND)");

        // Cancelled assignment rejected at POS
        jdbc.update("UPDATE \"CruiseSupplyAssignment\" SET status='CANCELLED' WHERE assignment_id=?", assignB);
        mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionB,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 1, "idempotencyKey", keyPrefix + "-cancelled-assign-1"))))
                .andExpect(status().isConflict());

        // Relocating POS terminal A while cruise is IN_PROGRESS must be blocked (active cruise protection)
        assertThrows(com.casms.common.exception.BusinessException.class, () ->
                posService.relocateTerminal(termA, new PosDtos.TerminalRelocateInput(areaC, "QA relocate active cruise", true), opsPrincipal));

        // Once the IN_PROGRESS cruise completes, relocating POS terminal A to areaC must clear stale terminal_id
        // on any affected DRAFT CruiseSupplyAssignment on that ship
        UUID shipIdForRelocate = jdbc.queryForObject("SELECT ship_id FROM \"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId);
        UUID portIdForRelocate = jdbc.queryForObject("SELECT departure_port_id FROM \"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId);
        UUID draftCruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cruise" (cruise_id, cruise_code, cruise_name, ship_id, cruise_type, departure_datetime, return_datetime,
                    departure_port_id, return_port_id, status, base_currency, sale_currency, planned_scope, expected_passenger_count,
                    operating_budget_vnd, revision, created_at, updated_at)
                VALUES (?, ?, 'QA Relocate Draft Cruise', ?, 'MULTI_DAYS', now() + interval '30 days', now() + interval '33 days',
                        ?, ?, 'DRAFT', 'VND', 'VND', 'DOMESTIC', 80, 100000000, 1, now(), now())
                """, draftCruiseId, "QA-REL-" + draftCruiseId.toString().substring(0, 6), shipIdForRelocate, portIdForRelocate, portIdForRelocate);
        UUID draftAssignId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseSupplyAssignment" (assignment_id, cruise_id, service_id, supplier_id, offering_id,
                    source_type, quantity, unit_cost_snapshot, currency, unit_snapshot, cost_component_snapshot,
                    status, area_id, terminal_id, revision, created_at)
                SELECT ?, ?, service_id, supplier_id, offering_id, 'OUTSOURCED', 1, 5000000, 'VND', 'TRIP', 'DIRECT_NON_LABOR',
                       'DRAFT', ?, ?, 1, now()
                FROM "CruiseSupplyAssignment" WHERE assignment_id=?
                """, draftAssignId, draftCruiseId, areaA, termA, assignA);
        jdbc.update("UPDATE \"Cruise\" SET status='COMPLETED' WHERE cruise_id=?", cruiseId);
        posService.relocateTerminal(termA, new PosDtos.TerminalRelocateInput(areaC, "QA relocate terminal A to areaC", true), opsPrincipal);
        assertNull(jdbc.queryForObject("SELECT terminal_id FROM \"CruiseSupplyAssignment\" WHERE assignment_id=?", UUID.class, draftAssignId),
                "Relocating terminal must clear stale terminal_id on affected DRAFT CruiseSupplyAssignment");
        jdbc.update("UPDATE \"Cruise\" SET status='IN_PROGRESS' WHERE cruise_id=?", cruiseId);
        mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth).header("X-POS-Session", posSessionA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "saleKind", "PRODUCT", "menuItemSelectionId", selectionA,
                                "bookingPassengerId", bpId, "onboardAccountId", accountId,
                                "quantity", 1, "idempotencyKey", keyPrefix + "-relocated-a-1"))))
                .andExpect(status().is4xxClientError());
    }

    private static String validImo(UUID seed) {
        int base6 = 100000 + Math.abs(seed.hashCode() % 899999);
        String s = String.valueOf(base6);
        int sum = 0;
        for (int i = 0; i < 6; i++) sum += (s.charAt(i) - '0') * (7 - i);
        return s + (sum % 10);
    }

    private record MenuFixture(UUID menuId, UUID menuItemId) {}

    private JsonNode createPosViaHttp(String opsAuth, UUID shipId, UUID areaId, String code, String name) throws Exception {
        return mapper.readTree(mvc.perform(post("/ships/" + shipId + "/pos-terminals")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "areaId", areaId, "code", code, "name", name,
                                "permissions", List.of("SERVICE_READ", "SERVICE_SALE"), "enabled", true))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }

    private long placeServiceViaHttp(String smAuth, UUID reqId, UUID svcId, UUID areaId, UUID termId, UUID assignId, long rev) throws Exception {
        mvc.perform(put("/cruises/staffing-requests/" + reqId + "/service-placements/" + svcId)
                        .header("Authorization", smAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "areaId", areaId, "terminalId", termId,
                                "supplyAssignmentId", assignId, "expectedRevision", rev))))
                .andExpect(status().isOk());
        return rev + 1;
    }

    private UUID createVerifiedSupplier(String name, String type, String capability) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, supplier_type, contact_name, status, verification_status, created_at, updated_at)
                VALUES (?, ?, ?, 'QA Contact', 'ACTIVE', 'VERIFIED', now(), now())
                """, id, name + " " + id.toString().substring(0, 5), type);
        jdbc.update("INSERT INTO \"SupplierCapability\" (supplier_id, capability) VALUES (?, ?) ON CONFLICT DO NOTHING", id, capability);
        return id;
    }

    private UUID createOfferingViaHttp(String opsAuth, UUID supplierId, String code, UUID serviceId, String wfPos,
                                       String unit, BigDecimal cost, String comp, String fulfillmentMode,
                                       boolean goodsIncluded, LocalDate vf, LocalDate vt) throws Exception {
        JsonNode ctr = mapper.readTree(mvc.perform(post("/suppliers/" + supplierId + "/contracts")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "code", "CTR-" + code + "-" + UUID.randomUUID().toString().substring(0, 4),
                                "engagementType", "SHORT_TERM",
                                "validFrom", vf.toString(), "validTo", vt.toString(),
                                "terms", "QA signed contract terms"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID contractId = UUID.fromString(ctr.path("contractId").asText());

        Map<String, Object> offPayload = new LinkedHashMap<>();
        offPayload.put("code", code);
        if (serviceId != null) offPayload.put("serviceId", serviceId);
        if (wfPos != null) offPayload.put("workforcePosition", wfPos);
        offPayload.put("unit", unit);
        offPayload.put("unitCost", cost);
        offPayload.put("currency", "VND");
        offPayload.put("costComponent", comp);
        offPayload.put("fulfillmentMode", fulfillmentMode);
        offPayload.put("menuGoodsIncludedInContract", goodsIncluded);

        JsonNode off = mapper.readTree(mvc.perform(post("/suppliers/" + supplierId + "/contracts/" + contractId + "/offerings")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(offPayload)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.menuGoodsIncludedInContract").value(goodsIncluded))
                .andReturn().getResponse().getContentAsString()).path("data");

        mvc.perform(post("/suppliers/" + supplierId + "/contracts/" + contractId + "/activate")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("signedOn", vf.toString(), "documentRef", "QA-DOC-" + code))))
                .andExpect(status().isOk());

        return UUID.fromString(off.path("offeringId").asText());
    }

    private List<UUID> createRosterViaHttp(String opsAuth, UUID supplierId, String prefix, Map<String, Integer> roles,
                                           String credType, String credPrefix, LocalDate validUntil) throws Exception {
        List<UUID> ids = new ArrayList<>();
        int idx = 1;
        for (var e : roles.entrySet()) {
            for (int i = 0; i < e.getValue(); i++) {
                String code = prefix + "-" + idx;
                String memberCredType = "CAPTAIN".equals(e.getKey()) ? credType : null;
                Map<String, Object> createPayload = new LinkedHashMap<>();
                createPayload.put("memberCode", code);
                createPayload.put("fullName", "QA Member " + idx);
                createPayload.put("positionCode", e.getKey());
                if (memberCredType != null) createPayload.put("credentialType", " " + memberCredType.toLowerCase(Locale.ROOT) + " ");
                createPayload.put("credentialReference", credPrefix + "-" + idx);
                createPayload.put("credentialValidUntil", validUntil.toString());
                createPayload.put("status", "PENDING");
                createPayload.put("expectedRevision", 0);

                JsonNode created = mapper.readTree(mvc.perform(post("/suppliers/" + supplierId + "/workforce")
                                .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(createPayload)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.status").value("PENDING"))
                        .andReturn().getResponse().getContentAsString()).path("data");
                UUID mid = UUID.fromString(created.path("memberId").asText());
                if (memberCredType != null) {
                    assertEquals(memberCredType, created.path("credentialType").asText(),
                            "credentialType must be canonicalized on POST");
                }

                // Activate via PUT without passing credentialType (verifies legacy update preserves existing credentialType!)
                Map<String, Object> activatePayload = new LinkedHashMap<>();
                activatePayload.put("memberCode", code);
                activatePayload.put("fullName", "QA Member " + idx);
                activatePayload.put("positionCode", e.getKey());
                activatePayload.put("credentialReference", credPrefix + "-" + idx);
                activatePayload.put("credentialValidUntil", validUntil.toString());
                activatePayload.put("status", "ACTIVE");
                activatePayload.put("expectedRevision", 1);

                JsonNode activated = mapper.readTree(mvc.perform(put("/suppliers/" + supplierId + "/workforce/" + mid)
                                .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(activatePayload)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                        .andReturn().getResponse().getContentAsString()).path("data");
                if (memberCredType != null) {
                    assertEquals(memberCredType, activated.path("credentialType").asText(),
                            "Legacy PUT omitting credentialType must preserve existing credentialType");
                }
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
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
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
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("expectedRevision", 1, "memberIds", roster))))
                .andExpect(status().isOk());
        mvc.perform(post("/suppliers/" + supplierId + "/workforce-teams/" + teamId + "/activate")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return teamId;
    }

    private MenuFixture createAndActivateMenu(String opsAuth, UUID supplierId, UUID offeringId, UUID serviceId,
                                              String code, String name, UUID productId, String itemCode,
                                              BigDecimal unitCost, BigDecimal salePrice, LocalDate vf, LocalDate vt) throws Exception {
        JsonNode created = mapper.readTree(mvc.perform(post("/suppliers/" + supplierId + "/menus")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("menuCode", code + "-" + UUID.randomUUID().toString().substring(0, 4)),
                                Map.entry("menuName", name), Map.entry("offeringId", offeringId),
                                Map.entry("serviceId", serviceId), Map.entry("effectiveFrom", vf.toString()),
                                Map.entry("effectiveTo", vt.toString()), Map.entry("evidence", "QA verified menu")))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID menuId = UUID.fromString(created.path("menuId").asText());
        JsonNode itemsResp = mapper.readTree(mvc.perform(put("/suppliers/" + supplierId + "/menus/" + menuId + "/items")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("expectedVersion", 1, "items", List.of(Map.ofEntries(
                                Map.entry("productId", productId), Map.entry("itemCode", itemCode),
                                Map.entry("displayName", name + " Espresso"), Map.entry("portionDescription", "Cup"),
                                Map.entry("unitCode", "CUP"), Map.entry("unitCostVnd", unitCost),
                                Map.entry("referenceSalePriceVnd", salePrice),
                                Map.entry("taxCode", "VAT_STANDARD"), Map.entry("taxIncluded", false),
                                Map.entry("enabled", true), Map.entry("evidence", "QA supplier price list")))))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        UUID menuItemId = UUID.fromString(itemsResp.path("items").get(0).path("menuItemId").asText());
        mvc.perform(post("/suppliers/" + supplierId + "/menus/" + menuId + "/activate")
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        return new MenuFixture(menuId, menuItemId);
    }

    private String openPosSession(String auth, UUID terminalId, String secret, UUID areaId, UUID cruiseId) throws Exception {
        JsonNode resp = mapper.readTree(mvc.perform(post("/pos-terminals/" + terminalId + "/sessions")
                        .header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "deviceSecret", secret, "areaId", areaId, "cruiseId", cruiseId))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return resp.path("sessionToken").asText();
    }
}
