package com.casms.v3;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.casms.booking.service.BookingService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.payment.enums.InvoiceDocumentType;
import com.casms.payment.enums.InvoiceDocumentType;
import com.casms.payment.service.InvoiceService;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.casms.pos.PosDtos;
import com.casms.pos.PosService;
import com.casms.security.jwt.JwtService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.service.ServiceRequestService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Full HTTP + PostgreSQL QA E2E acceptance test for V3 lifecycle:
 * CRM workforce/managers/budget/proposals -> V3 default staffing dispatch ->
 * ASM supply/internal guidance/sale-price/complete -> Finance baseline+optional insurance ->
 * Ship Manager inherited station placement & SHIP_CHECKED -> CRM submit (default CABIN_ONLY) ->
 * OPS approve -> OPS open-sale -> ASM V3 service bundle + 10% voucher ->
 * Public discovery -> Cabin+Package quote -> Tamper guards -> Draft booking & quota hold ->
 * Same-cabin swap & cancellation quota release -> Contract accept (regulation snapshot) ->
 * Simulated payment & Confirm -> Shared benefit grant -> POS sale (ApprovedProgramPrice + TaxRateCatalog) ->
 * Itemized Booking & Onboard Invoices + Legacy retirement guards.
 */
@SpringBootTest(properties = {
        "casms.booking-email.enabled=false",
        "casms.payment.gateway.mock.enabled=true",
        "casms.booking.cancellation-workflow.enabled=false",
        "spring.flyway.locations=classpath:db/migration",
        "jwt.secret=casms-v3-e2e-test-jwt-secret-key-must-be-at-least-64-bytes-long-1234567890"
})
@org.springframework.test.context.ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "CASMS_V3_E2E_PG_URL", matches = ".+")
class V3EndToEndHttpPostgresIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("CASMS_V3_E2E_PG_URL");
        if (url == null || !url.contains("casms_v3_e2e_qa")) {
            throw new IllegalStateException("Use only the disposable casms_v3_e2e_qa database");
        }
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USERNAME", "postgres"));
        properties.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", "12345"));
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @PersistenceContext EntityManager entityManager;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired UserRepository userRepository;
    @Autowired RolePermissionRepository rolePermissionRepository;
    @Autowired ServiceRequestService serviceRequestService;
    @Autowired PosService posService;
    @Autowired InvoiceService invoiceService;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired BookingService bookingService;

    private String tokenFor(UUID userId) {
        User u = userRepository.findById(userId).orElseThrow();
        return "Bearer " + jwt.generateToken(u.getUsername(), u.getUserId());
    }

    private UUID createUser(String prefix, Role role, String fullName) {
        UUID uid = UUID.randomUUID();
        String tag = uid.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO "User" (user_id, username, email, password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, '$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash', 'ACTIVE', now(), now())
                """, uid, prefix + "_" + tag, prefix + "_" + tag + "@casms.test");
        jdbc.update("INSERT INTO \"UserRole\" (user_id, role) VALUES (?, ?)", uid, role.name());
        jdbc.update("""
                INSERT INTO "Employee" (employee_id, user_id, employee_code, full_name, department, position, status, created_by, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'OPERATIONS', ?, 'ACTIVE', ?, now(), now())
                """, uid, "EMP-" + tag, fullName, role.name(), uid);
        return uid;
    }

    @Test
    void fullV3HttpLifecycle_endToEndOnRealPostgres() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        LocalDate depDate = LocalDate.now(ZoneOffset.UTC).plusDays(15);
        LocalDate retDate = depDate.plusDays(4);                     // 4 nights
        Instant departure = depDate.atTime(1, 0).toInstant(ZoneOffset.UTC); // 08:00 VN
        Instant ret = retDate.atTime(1, 0).toInstant(ZoneOffset.UTC);
        String insValidFrom = depDate.minusDays(1) + "T00:00:00Z";
        String insValidTo = retDate.plusDays(1) + "T00:00:00Z";

        // 1. Actors
        UUID crmId = createUser("crm", Role.CRUISE_MANAGER, "CRM Coordinator");
        UUID asmId = createUser("asm", Role.ACTIVITY_SERVICE_MANAGER, "ASM Planner");
        UUID finId = createUser("fin", Role.FINANCE_OFFICER, "Finance Officer");
        UUID shipMgrId = createUser("ship", Role.SHIP_MANAGER, "Ship Manager");
        UUID opsId = createUser("ops", Role.OPERATIONS_MANAGER, "Operations Manager");
        UUID staffId = createUser("staff", Role.ONBOARD_STAFF, "Company Guide Staff");
        UUID guestUserId = createUser("guest", Role.PASSENGER, "Guest Buyer");

        String crmAuth = tokenFor(crmId);
        String asmAuth = tokenFor(asmId);
        String finAuth = tokenFor(finId);
        String shipAuth = tokenFor(shipMgrId);
        String opsAuth = tokenFor(opsId);
        String guestAuth = tokenFor(guestUserId);

        // 2. Ship, Deck (with legacy priceMultiplier=1.50 to verify V3 ignores it!), Model, Areas, Cabins, POS
        UUID shipId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Ship" (ship_id, ship_code, ship_name, status, total_capacity, total_decks, created_at, updated_at)
                VALUES (?, ?, 'V3 Test Ship', 'READY', 200, 2, now(), now())
                """, shipId, "SH-" + tag);

        UUID deckId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Deck" (deck_id, ship_id, deck_number, deck_name, price_multiplier, created_at, updated_at)
                VALUES (?, ?, 1, 'Main Deck', 1.50, now(), now())
                """, deckId, shipId);

        UUID modelId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModel" (ship_model_id, ship_id, version, file_uri, file_format, status, created_at, updated_at)
                VALUES (?, ?, ?, '/v3-test.glb', 'glb', 'READY', now(), now())
                """, modelId, shipId, "M-" + tag);

        UUID svcAreaId = UUID.randomUUID();
        UUID actAreaId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ShipModelObject" (ship_model_object_id, ship_model_id, deck_id, node_key, display_name, object_type, area_usage, created_at)
                VALUES (?, ?, ?, ?, 'Spa Center', 'FACILITY', 'SERVICE', now()),
                       (?, ?, ?, ?, 'Sun Deck Hall', 'FACILITY', 'ACTIVITY_SPACE', now())
                """, svcAreaId, modelId, deckId, "FA-SVC-" + tag, actAreaId, modelId, deckId, "FA-ACT-" + tag);

        UUID terminalId = UUID.randomUUID();
        String posSecretHash = passwordEncoder.encode("pos-secret-123");
        jdbc.update("""
                INSERT INTO "PosTerminal" (terminal_id, ship_id, area_object_id, terminal_code, terminal_name, secret_hash, enabled, permissions)
                VALUES (?, ?, ?, ?, 'Spa POS 1', ?, true, ARRAY['SERVICE_READ','SERVICE_SALE','SERVICE_REQUEST_READ','SERVICE_REQUEST_EXECUTE'])
                """, terminalId, shipId, svcAreaId, "POS-" + tag, posSecretHash);
        jdbc.update("""
                INSERT INTO "PosTerminalArea" (terminal_id, area_object_id, enabled)
                VALUES (?, ?, true)
                """, terminalId, svcAreaId);

        UUID cabinOv1 = UUID.randomUUID();
        UUID cabinInt1 = UUID.randomUUID();
        UUID cabinOv2 = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cabin" (cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity, status, is_accessible, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'OCEAN_VIEW', 2, 'AVAILABLE', false, now(), now()),
                       (?, ?, ?, ?, 'INTERIOR', 2, 'AVAILABLE', false, now(), now()),
                       (?, ?, ?, ?, 'OCEAN_VIEW', 2, 'AVAILABLE', false, now(), now())
                """, cabinOv1, shipId, deckId, "OV1" + tag.substring(0, 4),
                cabinInt1, shipId, deckId, "IN1" + tag.substring(0, 4),
                cabinOv2, shipId, deckId, "OV2" + tag.substring(0, 4));

        // 3. Port, Cruise (DRAFT), Itinerary, Stops
        UUID portId = jdbc.queryForObject("""
                SELECT port_id FROM "Port" WHERE country_code='VN' AND status='ACTIVE' LIMIT 1
                """, UUID.class);
        String portTz = jdbc.queryForObject("SELECT time_zone_id FROM \"Port\" WHERE port_id=?", String.class, portId);
        UUID cruiseId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Cruise" (
                    cruise_id, cruise_code, cruise_name, ship_id, departure_port_id, return_port_id,
                    departure_datetime, return_datetime, status, cruise_type, planned_scope,
                    sale_currency, base_currency, expected_passenger_count, preparation_coordinator_id, revision, created_at, updated_at
                ) VALUES (?, ?, 'V3 E2E Cruise', ?, ?, ?, ?, ?, 'DRAFT', 'MULTI_DAYS', 'DOMESTIC',
                          'VND', 'VND', 6, ?, 1, now(), now())
                """, cruiseId, "CR-" + tag, shipId, portId, portId, Timestamp.from(departure), Timestamp.from(ret), crmId);

        UUID itinId = UUID.randomUUID();
        UUID day1Id = UUID.randomUUID();
        UUID day5Id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Itinerary" (itinerary_id, cruise_id, itinerary_name, start_date, end_date, itinerary_type, status, created_at, updated_at)
                VALUES (?, ?, 'V3 Itinerary', ?, ?, 'ROUND_TRIP', 'ACTIVE', now(), now())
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
                """, itinId, day1Id, day1Id, portId, Timestamp.from(departure), Timestamp.from(departure.plusSeconds(3600)), portTz,
                itinId, day5Id, day5Id, portId, Timestamp.from(ret.minusSeconds(3600)), Timestamp.from(ret), portTz);

        // 4. Service (catalog price = 500,000 VND; ASM will override to 800,000 VND!) + Schedule + Internal Guidance Activity
        UUID serviceId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (
                    service_id, service_code, service_name, service_type, price, currency_code, unit_code,
                    capacity, status, can_buy_pre_cruise, can_buy_onboard, can_sell_independently,
                    requires_schedule, pre_cruise_usage_policy, pre_cruise_usage_limit, usage_time_zone,
                    default_required_staff, created_at, updated_at
                ) VALUES (?, ?, 'V3 Luxury Spa', 'SPA', 500000, 'VND', 'SESSION',
                          50, 'ACTIVE', true, true, true,
                          false, 'UNLIMITED', NULL, 'Asia/Ho_Chi_Minh', 1, now(), now())
                """, serviceId, "SV-" + tag);
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy" (service_id, permissions, updated_by_user_id, updated_at)
                VALUES (?, ARRAY['SERVICE_READ','SERVICE_SALE','SERVICE_REQUEST_READ','SERVICE_REQUEST_EXECUTE'], ?, now())
                """, serviceId, asmId);

        UUID scheduleId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "ServiceSchedule" (
                    service_schedule_id, schedule_code, service_id, cruise_id, starts_at, ends_at,
                    location, capacity, status, required_staff_count, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, 'Spa Center', 50, 'DRAFT', 1, now(), now())
                """, scheduleId, "SCH-" + tag, serviceId, cruiseId,
                Timestamp.from(departure.plusSeconds(7200)), Timestamp.from(ret.minusSeconds(7200)));

        UUID catActId = UUID.randomUUID();
        UUID actId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "OnboardActivity" (
                    onboard_activity_id, activity_code, activity_name, price, currency_code, capacity,
                    status, catalog_entry, internal_guidance_allowed, created_at, updated_at
                ) VALUES (?, ?, 'Morning Safety Walk', 0, 'VND', 40, 'PLANNED', true, true, now(), now())
                """, catActId, "CATACT-" + tag);
        jdbc.update("""
                INSERT INTO "OnboardActivity" (
                    onboard_activity_id, cruise_id, source_activity_id, activity_code, activity_name,
                    price, currency_code, capacity, location, area_object_id, deck_id,
                    start_time, end_time, status, catalog_entry, internal_guidance_source, created_at, updated_at
                ) VALUES (?, ?, ?, ?, 'Morning Safety Walk', 0, 'VND', 40, 'Sun Deck Hall', ?, ?,
                          ?, ?, 'PLANNED', false, false, now(), now())
                """, actId, cruiseId, catActId, "ACT-" + tag, actAreaId, deckId,
                Timestamp.from(departure.plusSeconds(10800)), Timestamp.from(departure.plusSeconds(14400)));

        // 5. External Verified Suppliers, Contracts, Offerings, Station, Roster
        UUID crewSupplierId = UUID.randomUUID();
        UUID svcSupplierId = UUID.randomUUID();
        UUID insSupplierId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Supplier" (supplier_id, supplier_name, contact_name, status, verification_status, engagement_type, created_at, updated_at)
                VALUES (?, 'V3 Crew Partner', 'Ops Contact', 'ACTIVE', 'VERIFIED', 'LONG_TERM', now(), now()),
                       (?, 'V3 Spa Partner', 'Spa Contact', 'ACTIVE', 'VERIFIED', 'LONG_TERM', now(), now()),
                       (?, 'V3 Insurance Partner', 'Ins Contact', 'ACTIVE', 'VERIFIED', 'LONG_TERM', now(), now())
                """, crewSupplierId, svcSupplierId, insSupplierId);
        jdbc.update("""
                INSERT INTO "SupplierCapability" (supplier_id, capability)
                VALUES (?, 'CREW_SUPPLY'), (?, 'HOUSEKEEPING_CREW'), (?, 'ONBOARD_SERVICE'), (?, 'INSURANCE')
                """, crewSupplierId, crewSupplierId, svcSupplierId, insSupplierId);

        UUID crewContractId = UUID.randomUUID();
        UUID svcContractId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContract" (contract_id, supplier_id, contract_code, version, status, engagement_type, valid_from, valid_to, terms, signed_on, document_ref, created_by, created_at)
                VALUES (?, ?, ?, 1, 'ACTIVE', 'LONG_TERM', ?, ?, 'Standard V3 terms', CURRENT_DATE, 'DOC-CREW', ?, now()),
                       (?, ?, ?, 1, 'ACTIVE', 'LONG_TERM', ?, ?, 'Standard V3 terms', CURRENT_DATE, 'DOC-SVC', ?, now())
                """, crewContractId, crewSupplierId, "CT-C-" + tag, Date.valueOf(depDate.minusDays(10)), Date.valueOf(retDate.plusDays(10)), opsId,
                svcContractId, svcSupplierId, "CT-S-" + tag, Date.valueOf(depDate.minusDays(10)), Date.valueOf(retDate.plusDays(10)), opsId);

        UUID capOffId = UUID.randomUUID();
        UUID crewOffId = UUID.randomUUID();
        UUID hkOffId = UUID.randomUUID();
        UUID svcOffId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierContractOffering" (offering_id, contract_id, offering_code, workforce_position, service_id, unit, unit_cost, currency, cost_component, max_quantity, ship_id)
                VALUES (?, ?, ?, 'CAPTAIN', NULL, 'TRIP', 5000000, 'VND', 'ALL_IN', 2, ?),
                       (?, ?, ?, 'DECK_CREW', NULL, 'TRIP', 2000000, 'VND', 'ALL_IN', 20, ?),
                       (?, ?, ?, 'HOUSEKEEPER', NULL, 'TRIP', 1500000, 'VND', 'ALL_IN', 20, ?),
                       (?, ?, ?, NULL, ?, 'TRIP', 3000000, 'VND', 'DIRECT_NON_LABOR', 100, ?)
                """,
                capOffId, crewContractId, "OF-CAP-" + tag, shipId,
                crewOffId, crewContractId, "OF-CRW-" + tag, shipId,
                hkOffId, crewContractId, "OF-HK-" + tag, shipId,
                svcOffId, svcContractId, "OF-SVC-" + tag, serviceId, shipId);

        UUID stationId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierServiceStation" (station_id, offering_id, ship_id, area_id, terminal_id, active, revision, created_by)
                VALUES (?, ?, ?, ?, ?, true, 1, ?)
                """, stationId, svcOffId, shipId, svcAreaId, terminalId, opsId);

        UUID capMemId = UUID.randomUUID();
        UUID crewMemId = UUID.randomUUID();
        UUID hkMemId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "SupplierWorkforceMember" (member_id, supplier_id, member_code, full_name, position_code, credential_reference, credential_valid_until, status, revision)
                VALUES (?, ?, ?, 'Capt. Nguyen', 'CAPTAIN', 'SECRET-CERT-001', ?, 'ACTIVE', 1),
                       (?, ?, ?, 'Crew Tran', 'DECK_CREW', 'SECRET-CERT-002', ?, 'ACTIVE', 1),
                       (?, ?, ?, 'HK Le', 'HOUSEKEEPER', NULL, NULL, 'ACTIVE', 1)
                """,
                capMemId, crewSupplierId, "M-CAP-" + tag, Date.valueOf(retDate.plusYears(1)),
                crewMemId, crewSupplierId, "M-CRW-" + tag, Date.valueOf(retDate.plusYears(1)),
                hkMemId, crewSupplierId, "M-HK-" + tag);

        // =====================================================================
        // STEP 1 (CRM): Retired V2 guard + Options + Workforce + Managers + Budget + Economics + Cabin Proposals + Default V3 Dispatch
        // =====================================================================
        // Verify retired explicit V2 creation -> 410 STAFFING_V2_CREATION_RETIRED
        mvc.perform(post("/cruises/{id}/staffing-requests", cruiseId)
                        .header("Authorization", crmAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scheduleRevision":1,"workflowVersion":"V2"}
                                """))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("STAFFING_V2_CREATION_RETIRED"));

        // Verify CRM options endpoint returns real candidates and does NOT leak credentialReference
        String optionsJson = mvc.perform(get("/cruise-plans/{id}/supplier-workforce/options", cruiseId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.managers.finance").isNotEmpty())
                .andExpect(jsonPath("$.data.offerings").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        assertFalse(optionsJson.contains("SECRET-CERT-001"), "Options must not expose private credentialReference");

        // V55 requirement: OPS configures an APPROVED ShipWorkforceRequirement for the new cruise's ship
        jdbc.update("""
                INSERT INTO "ShipWorkforceRequirement" (
                    requirement_id, requirement_code, revision, ship_id, traffic_scope, max_service_passengers,
                    min_crew, min_housekeeping, minimum_role_counts, credential_requirements,
                    evidence, effective_from, status, approved_by, approved_at
                ) VALUES (?, ?, 1, ?, 'DOMESTIC', 500, 1, 1, '{}'::jsonb, '{}'::jsonb,
                    'V3 E2E QA safe manning certificate', CURRENT_DATE - 30, 'APPROVED', ?, now())
                """, UUID.randomUUID(), "REQ-V3-" + shipId.toString().substring(0, 6), shipId, opsId);

        // Select Captain, Ship Crew, Housekeeping, Company Staff, and 3 Managers via HTTP
        mvc.perform(post("/cruise-plans/{id}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + capOffId + "\",\"duty\":\"CAPTAIN\",\"memberIds\":[\"" + capMemId + "\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/cruise-plans/{id}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + crewOffId + "\",\"duty\":\"SHIP_CREW\",\"memberIds\":[\"" + crewMemId + "\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/cruise-plans/{id}/supplier-workforce", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + hkOffId + "\",\"duty\":\"HOUSEKEEPING\",\"memberIds\":[\"" + hkMemId + "\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/cruise-plans/{id}/supplier-workforce/company-staff", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + staffId + "\",\"roleInCruise\":\"ONBOARD_STAFF\"}"))
                .andExpect(status().isCreated());
        mvc.perform(put("/cruise-plans/{id}/supplier-workforce/managers", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"financeOfficerId\":\"" + finId + "\",\"shipManagerId\":\"" + shipMgrId + "\",\"operationsManagerId\":\"" + opsId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.blockers").isEmpty());

        // Operating budget + room-mix economics forecast (Item 5)
        mvc.perform(put("/cruises/{id}/preparation/operating-budget", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1,\"amountVnd\":50000000}"))
                .andExpect(status().isOk());

        // Propose room prices: OCEAN_VIEW = 8,000,000 VND, INTERIOR = 6,000,000 VND
        mvc.perform(put("/cruise-plans/{id}/cabin-rate-proposals/OCEAN_VIEW", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"enteredRoomAmountVnd\":8000000,\"reason\":\"V3 Ocean View rate\"}"))
                .andExpect(status().isOk());
        mvc.perform(put("/cruise-plans/{id}/cabin-rate-proposals/INTERIOR", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"enteredRoomAmountVnd\":6000000,\"reason\":\"V3 Interior rate\"}"))
                .andExpect(status().isOk());

        // Save V3 room-mix economics assumption & verify forecast computes COMPLETE without double-counting ALL_IN
        // Item 4 Guard: V3 cruise with fare-only (no forecastRoomsByType) MUST return INCOMPLETE (no fallback to fare * pax!)
        mvc.perform(put("/cruises/{id}/preparation/economics-assumption", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedRevision":0,"minimumOperationalPassengers":4,
                                 "forecastNetFareVnd":5000000,"forecastAncillaryNetVnd":0,
                                 "assumptionNote":"Fare-only must be rejected on V3"}
                                """))
                .andExpect(status().isOk());
        mvc.perform(get("/cruises/{id}/preparation/economics-forecast", cruiseId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INCOMPLETE"));

        // Valid V3 room-mix forecast (OCEAN_VIEW:2, INTERIOR:1 -> 6 pax capacity, 3 packages <= 6 pax) -> COMPLETE!
        mvc.perform(put("/cruises/{id}/preparation/economics-assumption", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedRevision":1,"minimumOperationalPassengers":4,
                                 "forecastNetFareVnd":null,"forecastAncillaryNetVnd":0,
                                 "assumptionNote":"V3 room mix",
                                 "forecastRoomsByType":{"OCEAN_VIEW":2,"INTERIOR":1},
                                 "forecastPackageCount":3,"forecastPackageNetVnd":720000,
                                 "forecastAvgOccupancy":2.00}
                                """))
                .andExpect(status().isOk());
        mvc.perform(get("/cruises/{id}/preparation/economics-forecast", cruiseId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.minimumOperationalPassengers").value(4));

        // Item 5 Legacy Regression Guards on V3 cruise: manual sale-terms tax (410) & legacy fare package selection (410)
        mvc.perform(put("/cruise-plans/{id}/cruise-packages", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedSelectionRevision\":0,\"selections\":[]}"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("LEGACY_FARE_PACKAGE_RETIRED_FOR_V3"));

        // Dispatch staffing WITHOUT passing workflowVersion -> defaults to V3!
        long cruiseRev = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);
        String staffResp = mvc.perform(post("/cruises/{id}/staffing-requests", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleRevision\":" + cruiseRev + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.workflowVersion").value("V3"))
                .andExpect(jsonPath("$.data.status").value("PENDING_ASM"))
                .andReturn().getResponse().getContentAsString();
        UUID requestId = UUID.fromString(mapper.readTree(staffResp).at("/data/id").asText());

        // =====================================================================
        // STEP 2 (ASM): Select LONG_TERM supply, configure internal free guidance, set sale price 800,000 VND, complete ASM -> PENDING_FINANCE
        // =====================================================================
        // Accept ASM work handoff
        Long asmWorkRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        mvc.perform(put("/cruise-work/{id}/ASM", cruiseId)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"ACCEPT\",\"revision\":" + asmWorkRev + "}"))
                .andExpect(status().isOk());

        mvc.perform(post("/cruise-plans/{id}/service-supply/{sch}", cruiseId, scheduleId)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offeringId\":\"" + svcOffId + "\",\"quantity\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.stationId").value(stationId.toString()));

        mvc.perform(put("/cruise-plans/{id}/service-supply/programs/ACTIVITY/{act}/internal-guidance", cruiseId, actId)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responsibleUserId\":\"" + staffId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.internalGuidanceSource").value(true));

        cruiseRev = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);
        mvc.perform(put("/cruise-plans/{id}/service-schedules/{sch}/sale-price", cruiseId, scheduleId)
                        .header("Authorization", asmAuth)
                        .header("If-Match", String.valueOf(cruiseRev))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":800000,\"reason\":\"V3 approved spa price\"}"))
                .andExpect(status().isOk());

        asmWorkRev = jdbc.queryForObject("SELECT revision FROM \"CruiseWorkHandoff\" WHERE cruise_id=? AND work_group='ASM'", Long.class, cruiseId);
        mvc.perform(put("/cruise-work/{id}/ASM", cruiseId)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"COMPLETE\",\"revision\":" + asmWorkRev + ",\"response\":\"ASM completed V3 programs\"}"))
                .andExpect(status().isOk());

        // Verify StaffingRequest moved directly to PENDING_FINANCE (NOT SENT_TO_HR!)
        assertEquals("PENDING_FINANCE",
                jdbc.queryForObject("SELECT status FROM \"StaffingRequest\" WHERE request_id=?", String.class, requestId));

        // =====================================================================
        // STEP 3 (FINANCE): Confirm baseline insurance -> promotes to PENDING_SHIP_REVIEW & auto-inherits LONG_TERM station! + Create Optional Add-on
        // =====================================================================
        String insViewJson = mvc.perform(get("/cruise-plans/{id}/insurance", cruiseId)
                        .header("Authorization", finAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String progFp = mapper.readTree(insViewJson).at("/data/programFingerprint").asText();
        int insRev = mapper.readTree(insViewJson).at("/data/revision").asInt();

        mvc.perform(put("/cruise-plans/{id}/insurance/baseline", cruiseId)
                        .header("Authorization", finAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedFingerprint":"%s",
                                  "expectedRevision":%d,
                                  "supplierId":"%s",
                                  "riskLevel":"LOW",
                                  "assessmentNote":"Baseline coverage verified",
                                  "premiumPerPersonDayVnd":50000,
                                  "sumInsuredVnd":100000000,
                                  "validFrom":"%s",
                                  "validTo":"%s",
                                  "policyReference":"POL-V3-BASE",
                                  "coverageTerms":"Standard maritime coverage",
                                  "exclusions":"None"
                                }
                                """.formatted(progFp, insRev, insSupplierId, insValidFrom, insValidTo)))
                .andExpect(status().isOk());

        assertEquals("PENDING_SHIP_REVIEW",
                jdbc.queryForObject("SELECT status FROM \"StaffingRequest\" WHERE request_id=?", String.class, requestId));

        String optInsResp = mvc.perform(post("/cruise-plans/{id}/insurance/optional-addons", cruiseId)
                        .header("Authorization", finAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "supplierId":"%s",
                                  "planCode":"PLUS-INS",
                                  "premiumPerPersonDayVnd":25000,
                                  "sumInsuredVnd":300000000,
                                  "validFrom":"%s",
                                  "validTo":"%s",
                                  "policyReference":"POL-V3-OPT",
                                  "coverageTerms":"Extended medical",
                                  "exclusions":"Pre-existing"
                                }
                                """.formatted(insSupplierId, insValidFrom, insValidTo)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID optInsId = UUID.fromString(mapper.readTree(optInsResp).at("/data/selectionId").asText());

        // =====================================================================
        // STEP 4 (SHIP MANAGER): Complete SHIP_CHECKED using inherited LONG_TERM station placement -> SHIP_REVIEWED
        // =====================================================================
        long reqRev = jdbc.queryForObject("SELECT revision FROM \"StaffingRequest\" WHERE request_id=?", Long.class, requestId);
        mvc.perform(post("/cruises/staffing-requests/{reqId}/SHIP_CHECKED", requestId)
                        .header("Authorization", shipAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":" + reqRev + ",\"comment\":\"Station inherited and verified\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SHIP_REVIEWED"));

        // =====================================================================
        // STEP 5 (CRM SUBMIT -> OPS APPROVE -> OPS OPEN SALE)
        // =====================================================================
        String planJson = mvc.perform(get("/cruise-plans/{id}", cruiseId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode planData = mapper.readTree(planJson).at("/data");
        long planRev = planData.at("/revision").asLong();
        String readinessFp = planData.at("/fingerprint").asText();

        // Read coordinator preparation sections (HOTEL_CABIN, ENTERTAINMENT_SHORE) for submit revisions
        String prepJson = mvc.perform(get("/cruises/{id}/preparation", cruiseId)
                        .header("Authorization", crmAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        java.util.Map<String, Long> prepRevs = new java.util.LinkedHashMap<>();
        for (JsonNode sec : mapper.readTree(prepJson).at("/data/sections")) {
            prepRevs.put(sec.at("/sectionCode").asText(), sec.at("/revision").asLong());
        }
        String prepRevsJson = mapper.writeValueAsString(prepRevs);

        // CRM submits WITHOUT passing saleScope -> defaults to CABIN_ONLY!
        mvc.perform(post("/cruise-plans/{id}/submit", cruiseId)
                        .header("Authorization", crmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedRevision":%d,"fingerprint":"%s","preparationEvidence":"V3 dossier verified","preparationRevisions":%s}
                                """.formatted(planRev, readinessFp, prepRevsJson)))
                .andExpect(status().isOk());

        mvc.perform(put("/cruise-plans/{id}/commercial-terms/sale", cruiseId)
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedRevision":0,"terms":{"tax":{"applicability":"APPLICABLE","value":0.10},"portFee":{"applicability":"APPLICABLE","value":100000}}}
                                """))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("SALE_TERMS_SETUP_RETIRED"));

        // OPS approves dossier
        String opsPlanJson = mvc.perform(get("/cruise-plans/{id}", cruiseId)
                        .header("Authorization", opsAuth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long opsPlanRev = mapper.readTree(opsPlanJson).at("/data/revision").asLong();
        String opsFp = mapper.readTree(opsPlanJson).at("/data/fingerprint").asText();

        String approvedPlanJson = mvc.perform(post("/cruise-plans/{id}/approve", cruiseId)
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedRevision":%d,"fingerprint":"%s"}
                                """.formatted(opsPlanRev, opsFp)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planStatus").value("APPROVED"))
                .andReturn().getResponse().getContentAsString();
        long approvedRev = mapper.readTree(approvedPlanJson).at("/data/revision").asLong();
        String approvedFp = mapper.readTree(approvedPlanJson).at("/data/fingerprint").asText();

        // OPS confirms ready for sale
        mvc.perform(post("/cruise-plans/{id}/ready", cruiseId)
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expectedRevision":%d,"fingerprint":"%s"}
                                """.formatted(approvedRev, approvedFp)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readyStatus").value("READY"));

        // Clear Hibernate L1 cache after JdbcTemplate updates in shared test transaction
        entityManager.flush();
        entityManager.clear();
        // OPS opens sale (CABIN_ONLY)
        String readyJson = mvc.perform(get("/cruise/{id}/sale-readiness?saleScope=CABIN_ONLY", cruiseId)
                        .header("Authorization", opsAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ready").value(true))
                .andReturn().getResponse().getContentAsString();
        long openRev = mapper.readTree(readyJson).at("/data/cruiseRevision").asLong();
        String openFp = mapper.readTree(readyJson).at("/data/fingerprint").asText();

        mvc.perform(post("/cruise/{id}/open-sale", cruiseId)
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"saleScope":"CABIN_ONLY","expectedRevision":%d,"fingerprint":"%s","eventIdentity":"open-%s"}
                                """.formatted(openRev, openFp, tag)))
                .andExpect(status().isOk());

        // =====================================================================
        // STEP 6 (ASM): Create V3 Service Bundle (800k, 10% auto-voucher -> 720k) + Public Discovery (Item 1 real Postgres!)
        // =====================================================================
        String bundleResp = mvc.perform(post("/cruise-plans/{id}/service-packages", cruiseId)
                        .header("Authorization", asmAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "packageCode":"SPA-PKG-%s",
                                  "packageName":"V3 Spa Wellness Pack",
                                  "description":"1x V3 Luxury Spa",
                                  "maxSaleQuantity":5,
                                  "status":"ACTIVE",
                                  "voucherType":"PERCENT",
                                  "voucherValue":10,
                                  "components":[
                                    {"kind":"SERVICE","resourceId":"%s","occurrenceId":"%s","quantityLimit":1,"unitCode":"SESSION"}
                                  ]
                                }
                                """.formatted(tag, serviceId, scheduleId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.grossPrice").value(800000))
                .andExpect(jsonPath("$.data.discountAmount").value(80000))
                .andExpect(jsonPath("$.data.netPrice").value(720000))
                .andExpect(jsonPath("$.data.quotaRemaining").value(5))
                .andReturn().getResponse().getContentAsString();
        UUID bundleId = UUID.fromString(mapper.readTree(bundleResp).at("/data/packageId").asText());

        mvc.perform(get("/cruise/{id}/service-packages/available", cruiseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].packageId").value(bundleId.toString()))
                .andExpect(jsonPath("$.data[0].quotaRemaining").value(5));

        // =====================================================================
        // STEP 7 (GUEST): Quote 3 Pax (2 in Ocean View 8M + 1 in Interior 6M + 3x 720k bundle = 16.16M) + Tamper Guard + Book + Accept + Pay + Confirm
        // =====================================================================
        String quoteResp = mvc.perform(post("/booking/quotes")
                        .header("Authorization", guestAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cruiseId":"%s",
                                  "cabinOnly":true,
                                  "currency":"VND",
                                  "paymentPlan":"FULL",
                                  "passengers":[
                                    {"cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1,"optionalInsuranceSelectionId":"%s"},
                                    {"cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1},
                                    {"cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1}
                                  ]
                                }
                                """.formatted(cruiseId, cabinOv1, bundleId, optInsId, cabinOv1, bundleId, cabinInt1, bundleId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.subtotalCabinAmount").value(14000000))
                .andExpect(jsonPath("$.data.subtotalPackageGrossAmount").value(2400000))
                .andExpect(jsonPath("$.data.packageDiscountAmount").value(240000))
                .andExpect(jsonPath("$.data.subtotalPackageAmount").value(2160000))
                .andExpect(jsonPath("$.data.subtotalAmount").value(16160000))
                .andExpect(jsonPath("$.data.subtotalInsuranceAmount").value(100000))
                .andReturn().getResponse().getContentAsString();
        UUID quoteId = UUID.fromString(mapper.readTree(quoteResp).at("/data/quoteId").asText());
        BigDecimal quotedTotal = mapper.readTree(quoteResp).at("/data/totalAmount").decimalValue();

        // Item 2 Tamper Guard: omit optionalInsuranceSelectionId on booking -> MUST reject 400 QUOTE_SELECTION_MISMATCH!
        mvc.perform(post("/booking")
                        .header("Authorization", guestAuth)
                        .header("Idempotency-Key", "tamper-" + tag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cruiseId":"%s","quoteId":"%s","cabinOnly":true,"currency":"VND","paymentPlan":"FULL",
                                  "passengers":[
                                    {"fullName":"Pax One","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1},
                                    {"fullName":"Pax Two","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1},
                                    {"fullName":"Pax Three","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1}
                                  ]
                                }
                                """.formatted(cruiseId, quoteId, cabinOv1, bundleId, cabinOv1, bundleId, cabinInt1, bundleId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("QUOTE_SELECTION_MISMATCH"));

        // Valid Booking Create (exact match to quote) -> holds cabins & 3 bundle quotas!
        String bkResp = mvc.perform(post("/booking")
                        .header("Authorization", guestAuth)
                        .header("Idempotency-Key", "book-" + tag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cruiseId":"%s","quoteId":"%s","cabinOnly":true,"currency":"VND","paymentPlan":"FULL",
                                  "passengers":[
                                    {"fullName":"Pax One","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1,"optionalInsuranceSelectionId":"%s"},
                                    {"fullName":"Pax Two","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1},
                                    {"fullName":"Pax Three","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1}
                                  ]
                                }
                                """.formatted(cruiseId, quoteId, cabinOv1, bundleId, optInsId, cabinOv1, bundleId, cabinInt1, bundleId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID bookingId = UUID.fromString(mapper.readTree(bkResp).at("/data/bookingId").asText());

        // Verify quota dropped from 5 -> 2 on real Postgres!
        mvc.perform(get("/cruise/{id}/service-packages/available", cruiseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].quotaRemaining").value(2));

        // Contract Accept -> persists BookingContract.regulation_snapshot!
        mvc.perform(post("/booking/{id}/contract/accept", bookingId)
                        .header("Authorization", guestAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        entityManager.flush();
        assertNotNull(jdbc.queryForObject(
                "SELECT regulation_snapshot::text FROM \"BookingContract\" WHERE booking_id=?", String.class, bookingId));

        // Simulated verified payment + Booking Confirm -> captures BookingServicePackageSnapshot + shared BookingFareBenefitSnapshot grants!
        jdbc.update("""
                INSERT INTO "Payment" (payment_id, booking_id, operation_type, payment_method, requested_amount, confirmed_amount, currency, requested_at, confirmed_at, status, idempotency_key, processor_reference)
                VALUES (gen_random_uuid(), ?, 'Collect', 'GatewaySandbox', ?, ?, 'VND', now(), now(), 'Confirmed', ?, ?)
                """, bookingId, quotedTotal, quotedTotal, "pay-" + tag, "SIM-GW-" + tag);
        entityManager.flush(); entityManager.clear();
        mvc.perform(post("/booking/{id}/confirm", bookingId)
                        .header("Authorization", finAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bookingStatus").value("Confirmed"));

        Integer grantCount = jdbc.queryForObject("""
                SELECT count(*) FROM "BookingFareBenefitSnapshot" g
                JOIN "BookingPassenger" bp USING (booking_passenger_id)
                WHERE bp.booking_id=? AND g.service_package_passenger_id IS NOT NULL
                """, Integer.class, bookingId);
        assertEquals(3, grantCount, "All 3 confirmed bundle passengers must receive shared benefit grants");

        // =====================================================================
        // STEP 9 (Item 2 Same-Cabin Swap + Item 1 Cancellation Quota Release)
        // =====================================================================
        UUID guest2UserId = createUser("guest2", Role.PASSENGER, "Guest Two");
        String guest2Auth = tokenFor(guest2UserId);
        String swapQuote = mvc.perform(post("/booking/quotes")
                        .header("Authorization", guest2Auth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cruiseId":"%s","cabinOnly":true,"currency":"VND","paymentPlan":"FULL",
                                  "passengers":[
                                    {"cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1},
                                    {"cabinId":"%s"}
                                  ]
                                }
                                """.formatted(cruiseId, cabinOv2, bundleId, cabinOv2)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID swapQuoteId = UUID.fromString(mapper.readTree(swapQuote).at("/data/quoteId").asText());

        // Swap order of passengers in the SAME cabin: Pax A has NO package, Pax B HAS the package
        String swapBkResp = mvc.perform(post("/booking")
                        .header("Authorization", guest2Auth)
                        .header("Idempotency-Key", "swap-" + tag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "cruiseId":"%s","quoteId":"%s","cabinOnly":true,"currency":"VND","paymentPlan":"FULL",
                                  "passengers":[
                                    {"fullName":"Pax NoPkg","cabinId":"%s"},
                                    {"fullName":"Pax WithPkg","cabinId":"%s","servicePackageId":"%s","servicePackageRevision":1}
                                  ]
                                }
                                """.formatted(cruiseId, swapQuoteId, cabinOv2, cabinOv2, bundleId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID swapBkId = UUID.fromString(mapper.readTree(swapBkResp).at("/data/bookingId").asText());

        String pkgOwnerName = jdbc.queryForObject("""
                SELECT p.full_name FROM "BookingPassengerPackage" bpp
                JOIN "BookingPassenger" bp USING (booking_passenger_id)
                JOIN "Passenger" p USING (passenger_id)
                WHERE bp.booking_id=?
                """, String.class, swapBkId);
        assertEquals("Pax WithPkg", pkgOwnerName, "Package must attach to the exact passenger who selected it after same-cabin swap");

        // Quota dropped from 2 -> 1; after cancelling swap booking, quota returns to 2!
        mvc.perform(get("/cruise/{id}/service-packages/available", cruiseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].quotaRemaining").value(1));
        mvc.perform(post("/booking/{id}/cancel", swapBkId)
                        .header("Authorization", guest2Auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Test cancellation quota release\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/cruise/{id}/service-packages/available", cruiseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].quotaRemaining").value(2));

        // =====================================================================
        // STEP 8: Entitlement Reserve + POS Sale (800k approved + 10% VAT from TaxRateCatalog = 880k) + Itemized Invoices
        // =====================================================================
        UUID firstBpId = jdbc.queryForObject("""
                SELECT bp.booking_passenger_id FROM "BookingPassenger" bp
                JOIN "Passenger" p USING (passenger_id)
                WHERE bp.booking_id=?
                ORDER BY CASE WHEN p.user_id=? THEN 0 ELSE 1 END, bp.booking_passenger_id
                LIMIT 1
                """, UUID.class, bookingId, guestUserId);
        UUID firstPaxId = jdbc.queryForObject(
                "SELECT passenger_id FROM \"BookingPassenger\" WHERE booking_passenger_id=?",
                UUID.class, firstBpId);
        // Active OnboardAccount + Member for passenger 1
        UUID onboardAcctId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "OnboardAccount" (onboard_account_id, primary_passenger_id, cruise_id, base_currency, status, credit_limit, created_at, updated_at)
                VALUES (?, ?, ?, 'VND', 'ACTIVE', 50000000, now(), now())
                """, onboardAcctId, firstPaxId, cruiseId);
        jdbc.update("""
                INSERT INTO "OnboardAccountMember" (account_member_id, onboard_account_id, passenger_id, member_role, charge_permission, status, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, ?, 'OWNER', 'ALLOWED', 'ACTIVE', now(), now())
                """, onboardAcctId, firstPaxId);
        entityManager.flush();
        entityManager.clear();

        jdbc.update("UPDATE \"ServiceSchedule\" SET status='OPEN' WHERE service_schedule_id=?", scheduleId);
        entityManager.clear();
        // 8a. Use purchased V3 bundle entitlement -> MUST consume shared grant and MUST NOT create any extra onboard Charge (no double-charge!)
        var sr = serviceRequestService.create(guestUserId, serviceId, firstBpId, scheduleId, 1, "Use V3 bundle grant", "sr-" + tag);
        assertNotNull(sr.getFareBenefitSnapshotId(), "V3 bundle passenger must consume shared grant");
        assertEquals(0, new BigDecimal("800000").compareTo(sr.getUnitPriceSnapshot()));
        entityManager.flush();
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"Charge\" WHERE passenger_id=?", Integer.class, firstPaxId),
                "Using purchased bundle entitlement must NOT double-charge OnboardAccount");
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM \"OnboardTransaction\" WHERE onboard_account_id=?", Integer.class, onboardAcctId),
                "Using purchased bundle entitlement must NOT post debit to OnboardTransaction");

        // 8b. Booking Invoice -> itemized cabin + package + insurance + tax/fees summing to quotedTotal
        var bkInv = invoiceService.generateBookingInvoice(bookingId);
        assertTrue(bkInv.getLines().size() >= 5, "V3 booking invoice must be itemized");
        BigDecimal invSum = bkInv.getLines().stream()
                .map(l -> l.getTotalAmountSnapshot())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, quotedTotal.compareTo(invSum), "Itemized invoice lines must reconcile exactly to agreed total");

        // 8c. Real Onboard POS Sale (cruise IN_PROGRESS -> POS session -> POST /pos/sales)
        // Verifies V3 approved price (800,000 VND, NOT stale catalog 500,000!) + TaxRateCatalog (VAT_REDUCED_ELIGIBLE 8% for SPA = 64,000 -> 864,000 VND)
        jdbc.update("UPDATE \"Cruise\" SET status='IN_PROGRESS' WHERE cruise_id=?", cruiseId);
        jdbc.update("""
                INSERT INTO "CruiseStaffDuty" (cruise_staff_id, service_id, assigned_by)
                SELECT cruise_staff_id, ?, ? FROM "CruiseStaff"
                WHERE cruise_id=? AND user_id=? AND status='ACTIVE' LIMIT 1
                """, serviceId, opsId, cruiseId, opsId);
        entityManager.flush();
        entityManager.clear();

        String posLoginResp = mvc.perform(post("/pos-terminals/{tid}/sessions", terminalId)
                        .header("Authorization", opsAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"deviceSecret":"pos-secret-123","areaId":"%s","cruiseId":"%s"}
                                """.formatted(svcAreaId, cruiseId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String posSessionToken = mapper.readTree(posLoginResp).at("/data/sessionToken").asText();
        assertFalse(posSessionToken.isBlank());

        mvc.perform(post("/pos/sales")
                        .header("Authorization", opsAuth)
                        .header("X-POS-Session", posSessionToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "serviceId":"%s",
                                  "bookingPassengerId":"%s",
                                  "onboardAccountId":"%s",
                                  "scheduleId":"%s",
                                  "quantity":1,
                                  "idempotencyKey":"pos-sale-%s"
                                }
                                """.formatted(serviceId, firstBpId, onboardAcctId, scheduleId, tag)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.unitPrice").value(800000));

        entityManager.flush();
        // Verify Charge snapshot (800k net + 8% VAT_REDUCED_ELIGIBLE = 64k tax -> 864k gross) & OnboardTransaction ledger
        var chargeRow = jdbc.queryForMap("""
                SELECT c.unit_price, c.net_amount, c.tax_code, c.tax_rate_snapshot, c.tax_amount, c.gross_amount
                FROM "Charge" c JOIN "OnboardTransaction" tx ON tx.transaction_id=c.transaction_id
                WHERE tx.onboard_account_id=?
                """, onboardAcctId);
        assertEquals(0, new BigDecimal("800000").compareTo((BigDecimal) chargeRow.get("unit_price")));
        assertEquals(0, new BigDecimal("800000").compareTo((BigDecimal) chargeRow.get("gross_amount")));
        assertEquals("VAT_REDUCED_ELIGIBLE", chargeRow.get("tax_code"));
        assertEquals(0, new BigDecimal("0.08").compareTo((BigDecimal) chargeRow.get("tax_rate_snapshot")));
        assertEquals(0, new BigDecimal("64000").compareTo((BigDecimal) chargeRow.get("tax_amount")));
        assertEquals(0, new BigDecimal("864000").compareTo((BigDecimal) chargeRow.get("net_amount")));

        BigDecimal ledgerDebit = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM \"OnboardTransaction\" WHERE onboard_account_id=?",
                BigDecimal.class, onboardAcctId);
        assertEquals(0, new BigDecimal("864000").compareTo(ledgerDebit), "POS ledger debit must equal gross payable 864,000 VND");

        // 8d. Real Onboard Invoice (FinalStatement) preserves exact Charge taxAmount (64k) & totalAmount (864k)
        var obInv = invoiceService.generateOnboardInvoice(onboardAcctId, InvoiceDocumentType.FinalStatement);
        BigDecimal obInvTax = obInv.getLines().stream()
                .map(l -> l.getTaxAmountSnapshot() == null ? BigDecimal.ZERO : l.getTaxAmountSnapshot())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, new BigDecimal("64000").compareTo(obInvTax), "Onboard invoice must preserve 64,000 VND tax");
        assertEquals(0, new BigDecimal("864000").compareTo(obInv.getSnapshotTotalAmount()), "Onboard invoice total must equal 864,000 VND");

        // 8e. Real Onboard Final Settlement (initiate -> process -> Completed, outstanding=0)
        entityManager.flush();
        entityManager.clear();
        String initSettleResp = mvc.perform(post("/api/v1/settlements")
                        .header("Authorization", finAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + onboardAcctId + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID settlementId = UUID.fromString(mapper.readTree(initSettleResp).at("/data/settlementId").asText());
        assertEquals(0, new BigDecimal("864000").compareTo(
                mapper.readTree(initSettleResp).at("/data/outstandingBalance").decimalValue()));

        String pmResp = mvc.perform(post("/api/v1/payment-methods")
                        .header("Authorization", finAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "passengerId":"%s",
                                  "provider":"SANDBOX",
                                  "paymentToken":"tok_sandbox_%s",
                                  "cardBrand":"VISA",
                                  "cardLast4":"4242",
                                  "cardHolderName":"Pax One",
                                  "expiryMonth":12,
                                  "expiryYear":2030,
                                  "issuingCountry":"VN",
                                  "issuingCurrency":"VND",
                                  "setAsDefault":true
                                }
                                """.formatted(firstPaxId, tag)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID pmId = UUID.fromString(mapper.readTree(pmResp).at("/data/paymentMethodId").asText());

        mvc.perform(post("/api/v1/settlements/{sid}/process", settlementId)
                        .header("Authorization", finAuth).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"registeredPaymentMethodId":"%s","paymentAmount":864000,"settlementCurrency":"VND","idempotencyKey":"settle-%s"}
                                """.formatted(pmId, tag)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.settlementStatus").value("Completed"))
                .andExpect(jsonPath("$.data.outstandingBalance").value(0));

    }
}
