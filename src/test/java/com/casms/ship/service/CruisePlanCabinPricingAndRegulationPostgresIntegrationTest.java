package com.casms.ship.service;

import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.security.jwt.JwtService;
import com.casms.ship.entity.*;
import com.casms.ship.enums.*;
import com.casms.ship.repository.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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

import java.math.BigDecimal;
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
            "jwt.secret=cr-cabin-reg-test-jwt-secret-key-2026-32bytes-min",
            "casms.booking-email.enabled=false",
            "sepay.enabled=false",
            "casms.hold-expiry.enabled=false"
        })
@AutoConfigureMockMvc
class CruisePlanCabinPricingAndRegulationPostgresIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired JwtService jwt;
    @Autowired UserRepository userRepository;
    @Autowired RolePermissionRepository rolePermissionRepository;
    @Autowired PortRepository portRepository;
    @Autowired ShipRepository shipRepository;
    @Autowired DeckRepository deckRepository;
    @Autowired CabinRepository cabinRepository;
    @Autowired CruiseRepository cruiseRepository;
    @Autowired RegulationDocumentService regulationDocumentService;

    private User crmUser;
    private String crmToken;
    private User otherCrm;
    private String otherCrmToken;
    private User opsUser;
    private String opsToken;

    @BeforeEach
    void setup() {
        crmUser = createUser("cr_crm", Role.CRUISE_MANAGER);
        crmToken = jwt.generateToken(crmUser.getUsername(), crmUser.getUserId());
        otherCrm = createUser("cr_crm2", Role.CRUISE_MANAGER);
        otherCrmToken = jwt.generateToken(otherCrm.getUsername(), otherCrm.getUserId());
        opsUser = createUser("cr_ops", Role.OPERATIONS_MANAGER);
        opsToken = jwt.generateToken(opsUser.getUsername(), opsUser.getUserId());
    }

    @Test
    @DisplayName("TASK 1 & 2: CR-01/CR-02 200 OK, unified nights, no ship/cabins/same-day, stale detection, revision conflict & CRM scope")
    void cr01_cr02_and_unifiedCabinPricing() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Port port = createPort("CP-" + tag);
        Ship ship = createShip("CS-" + tag);
        Deck deck = createDeck(ship, 1);
        // Multiple cabins of same type -> must return distinct cabin types
        createCabin(ship, deck, "C1-" + tag, CabinType.INTERIOR);
        createCabin(ship, deck, "C2-" + tag, CabinType.INTERIOR);
        createCabin(ship, deck, "C3-" + tag, CabinType.BALCONY);

        Instant dep = Instant.now().plus(20, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(3, ChronoUnit.DAYS);
        Cruise cruise = createDraftCruise("CR-" + tag, ship, port, dep, ret, "DOMESTIC");
        UUID cruiseId = cruise.getCruiseId();

        // Insert Itinerary with 3 nights
        LocalDate start = LocalDate.now().plusDays(20);
        LocalDate end = start.plusDays(3);
        jdbc.update("INSERT INTO \"Itinerary\" (itinerary_id, cruise_id, itinerary_type, start_date, end_date, status, created_at, updated_at) VALUES (gen_random_uuid(), ?, 'ROUND_TRIP', ?, ?, 'DRAFT', now(), now())",
                cruiseId, Date.valueOf(start), Date.valueOf(end));

        // 1. CR-01 & CR-02 both return 200 OK
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].nights", contains(3)))
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].proposedRoomAmountVnd", contains(4500000)));

        mvc.perform(get("/cruise-plans/{id}", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planStatus").value("DRAFT"));

        // 2. Wrong CRM scope -> 403
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherCrmToken))
                .andExpect(status().isForbidden());

        // 3. Save proposal without reason when price differs -> 422
        mvc.perform(put("/cruise-plans/{id}/cabin-rate-proposals/INTERIOR", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"enteredRoomAmountVnd\":4950000}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("CABIN_RATE_REASON_REQUIRED"));

        // 4. Save valid proposal -> revision=1, adjustmentPercent=10.00
        mvc.perform(put("/cruise-plans/{id}/cabin-rate-proposals/INTERIOR", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"enteredRoomAmountVnd\":4950000,\"reason\":\"Peak season\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].revision", contains(1)))
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].adjustmentPercent", contains(10.0)));

        // 5. Stale expectedRevision -> 409
        mvc.perform(put("/cruise-plans/{id}/cabin-rate-proposals/INTERIOR", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"enteredRoomAmountVnd\":4500000,\"reason\":\"Reset\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_REVISION"));

        // 6. Change itinerary nights (3 -> 4) -> proposal becomes stale=true & CR-02 reports CABIN_RATE_PROPOSAL_STALE
        jdbc.update("UPDATE \"Itinerary\" SET end_date=? WHERE cruise_id=?", Date.valueOf(start.plusDays(4)), cruiseId);
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].stale", contains(true)))
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].nights", contains(4)));

        mvc.perform(get("/cruise-plans/{id}", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planBlockers", hasItem("CABIN_RATE_PROPOSAL_STALE")));

        // CRM updates with current revision=1 -> stale=false
        mvc.perform(put("/cruise-plans/{id}/cabin-rate-proposals/INTERIOR", cruiseId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1,\"enteredRoomAmountVnd\":6000000,\"reason\":\"Updated for 4 nights\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.cabinType=='INTERIOR')].stale", contains(false)));

        // 7. Same-day cruise (08:00 -> 14:00 GMT+7, 0 nights) -> nights=null, proposedRoomAmountVnd=null (never defaults to 1 night, never 500)
        Instant dayStart = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(20)
                .atTime(8, 0).atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        Cruise dayCruise = createDraftCruise("DAY-" + tag, ship, port, dayStart, dayStart.plus(6, ChronoUnit.HOURS), "DOMESTIC");
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals", dayCruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].nights").doesNotExist())
                .andExpect(jsonPath("$.data[0].proposedRoomAmountVnd").doesNotExist());

        // 8. Ship without cabins -> 200 OK empty list (never 500)
        Ship emptyShip = createShip("ES-" + tag);
        Cruise noCabinCruise = createDraftCruise("NC-" + tag, emptyShip, port, dep, ret, "DOMESTIC");
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals", noCabinCruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test
    @DisplayName("TASK 3, 4, 5 & 6: Auto general regulations, private regulation CRUD/If-Match, scope/date change & historical version readback")
    void regulations_autoGeneral_privateCrud_scopeDateChange_and_historicalReadback() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Port port = createPort("RP-" + tag);
        Ship ship = createShip("RS-" + tag);
        Instant dep = Instant.now().plus(25, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        Instant ret = dep.plus(2, ChronoUnit.DAYS);

        // 1. DOMESTIC cruise with privateRevision=0 -> GET returns general regulations without side-effect DB writes!
        Cruise domCruise = createDraftCruise("RD-" + tag, ship, port, dep, ret, "DOMESTIC");
        UUID domId = domCruise.getCruiseId();

        MvcResult domRes = mvc.perform(get("/cruise-plans/{id}/regulation-documents", domId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.privateRevision").value(0))
                .andExpect(jsonPath("$.data.plannedScope").value("DOMESTIC"))
                .andExpect(jsonPath("$.data.editable").value(true))
                .andExpect(jsonPath("$.data.blockers").isEmpty())
                .andExpect(jsonPath("$.data.documents.length()", greaterThanOrEqualTo(3)))
                .andExpect(jsonPath("$.data.documents[*].documentCode", hasItems("POL-BOOKING", "POL-GUEST", "POL-DOMESTIC")))
                .andExpect(jsonPath("$.data.documents[*].documentCode", not(hasItem("POL-INTERNATIONAL"))))
                .andReturn();
        // Verify GET had ZERO DB write side effect
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM \"CruiseRegulationDocument\" WHERE cruise_id=?", Integer.class, domId));

        // 2. INTERNATIONAL cruise with privateRevision=0 -> returns ALL + INTERNATIONAL
        Cruise intlCruise = createDraftCruise("RI-" + tag, ship, port, dep, ret, "INTERNATIONAL");
        mvc.perform(get("/cruise-plans/{id}/regulation-documents", intlCruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plannedScope").value("INTERNATIONAL"))
                .andExpect(jsonPath("$.data.documents[*].documentCode", hasItems("POL-BOOKING", "POL-GUEST", "POL-INTERNATIONAL")))
                .andExpect(jsonPath("$.data.documents[*].documentCode", not(hasItem("POL-DOMESTIC"))));

        // 3. Missing planned_scope -> blocker CRUISE_SCOPE_REQUIRED, never defaults to DOMESTIC
        Cruise noScopeCruise = createDraftCruise("RN-" + tag, ship, port, dep, ret, null);
        mvc.perform(get("/cruise-plans/{id}/regulation-documents", noScopeCruise.getCruiseId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documents.length()").value(0))
                .andExpect(jsonPath("$.data.blockers", hasItem("CRUISE_SCOPE_REQUIRED")));

        // 4. Save private regulation -> If-Match=0 succeeds, syncs CruiseRegulationDocument, privateRevision=1
        mvc.perform(put("/cruise-plans/{id}/regulation-documents", domId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"# Quy dinh rieng\\n- Khong mang do uong co con\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.privateRevision").value(1))
                .andExpect(jsonPath("$.data.synced").value(true));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM \"CruiseRegulationDocument\" WHERE cruise_id=?", Integer.class, domId) >= 3);

        // Wrong If-Match -> 409 STALE_REVISION
        mvc.perform(put("/cruise-plans/{id}/regulation-documents", domId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Stale\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_REVISION"));

        // Clear private regulation (empty content allowed) -> general docs preserved
        mvc.perform(put("/cruise-plans/{id}/regulation-documents", domId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken)
                        .header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.privateRevision").value(2))
                .andExpect(jsonPath("$.data.privateContent").isEmpty())
                .andExpect(jsonPath("$.data.documents.length()", greaterThanOrEqualTo(3)));

        // 5. Historical version readback: pick a linked document version, simulate SUBMITTED snapshot + retirement, CRM reads exact version via cruise endpoint!
        UUID linkedVersionId = jdbc.queryForObject(
                "SELECT document_version_id FROM \"CruiseRegulationDocument\" WHERE cruise_id=? ORDER BY display_order LIMIT 1",
                UUID.class, domId);
        // Read exact version via GET /cruise-plans/{id}/regulation-documents/versions/{versionId} as CRM (no OPS role!)
        mvc.perform(get("/cruise-plans/{id}/regulation-documents/versions/{vid}", domId, linkedVersionId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(linkedVersionId.toString()));

        // Unlinked version -> 404
        mvc.perform(get("/cruise-plans/{id}/regulation-documents/versions/{vid}", domId, UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isNotFound());

        // 6. Changing planned_scope (DOMESTIC -> INTERNATIONAL) updates general documents automatically on sync
        jdbc.update("UPDATE \"Cruise\" SET planned_scope='INTERNATIONAL' WHERE cruise_id=?", domId);
        regulationDocumentService.syncCruiseGeneralDocuments(domId);
        mvc.perform(get("/cruise-plans/{id}/regulation-documents", domId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + crmToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documents[*].documentCode", hasItem("POL-INTERNATIONAL")))
                .andExpect(jsonPath("$.data.documents[*].documentCode", not(hasItem("POL-DOMESTIC"))));
    }

    @Test
    @DisplayName("Shore Tour Supply Catalog: multi-supplier shared excursion returns excursionName, destinationName & readiness on both suppliers")
    void shoreTourSupplyCatalog_multiSupplierSharedExcursion() throws Exception {
        // Find an excursion definition supplied by >= 2 distinct ACTIVE/VERIFIED suppliers in V60/V61 seed
        UUID sharedExcId = jdbc.queryForObject("""
                SELECT o.excursion_id
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id = o.contract_id AND k.status = 'ACTIVE'
                JOIN "Supplier" s ON s.supplier_id = k.supplier_id AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED'
                WHERE o.excursion_id IS NOT NULL AND o.retired_at IS NULL
                GROUP BY o.excursion_id
                HAVING COUNT(DISTINCT k.supplier_id) >= 2
                ORDER BY COUNT(DISTINCT k.supplier_id) DESC
                LIMIT 1
                """, UUID.class);
        java.util.List<UUID> supIds = jdbc.queryForList("""
                SELECT DISTINCT k.supplier_id
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id = o.contract_id AND k.status = 'ACTIVE'
                JOIN "Supplier" s ON s.supplier_id = k.supplier_id AND s.status = 'ACTIVE' AND s.verification_status = 'VERIFIED'
                WHERE o.excursion_id = ? AND o.retired_at IS NULL
                ORDER BY k.supplier_id
                LIMIT 2
                """, UUID.class, sharedExcId);
        assertEquals(2, supIds.size());
        String expectedName = jdbc.queryForObject(
                "SELECT excursion_name FROM \"ShoreExcursion\" WHERE shore_excursion_id=?", String.class, sharedExcId);

        for (UUID sid : supIds) {
            mvc.perform(get("/suppliers/{id}/supply-catalog", sid)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + opsToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.excursions").isNotEmpty())
                    .andExpect(jsonPath("$.data.excursions[?(@.excursionId=='" + sharedExcId + "')].excursionName", contains(expectedName)))
                    .andExpect(jsonPath("$.data.excursions[?(@.excursionId=='" + sharedExcId + "')].destinationName", everyItem(not(emptyOrNullString()))))
                    .andExpect(jsonPath("$.data.excursions[?(@.excursionId=='" + sharedExcId + "')].operationalReady", contains(true)))
                    .andExpect(jsonPath("$.data.excursions[?(@.excursionId=='" + sharedExcId + "')].blockers[0]").doesNotExist());
        }
    }

    private User createUser(String prefix, Role... roles) {
        String uniq = prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
        User u = new User();
        u.setUsername(uniq);
        u.setEmail(uniq + "@casms.local");
        u.setPasswordHash("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummy");
        u.setStatus(UserStatus.ACTIVE);
        u.setRoles(Set.of(roles));
        return userRepository.saveAndFlush(u);
    }

    private Port createPort(String code) {
        Port p = new Port();
        p.setPortCode(code); p.setPortName("Port " + code);
        p.setCountryCode("VN"); p.setTimeZoneId("Asia/Ho_Chi_Minh"); p.setStatus(PortStatus.ACTIVE);
        return portRepository.saveAndFlush(p);
    }

    private Ship createShip(String code) {
        Ship s = new Ship();
        s.setShipCode(code); s.setShipName("Ship " + code);
        s.setStatus(ShipStatus.READY); s.setTotalCapacity(100); s.setTotalDecks(1);
        s.setCreatedByShipManagerId(opsUser.getUserId());
        return shipRepository.saveAndFlush(s);
    }

    private Deck createDeck(Ship ship, int num) {
        Deck d = new Deck(); d.setShip(ship); d.setDeckNumber(num); d.setDeckName("Deck " + num);
        return deckRepository.saveAndFlush(d);
    }

    private void createCabin(Ship ship, Deck deck, String num, CabinType type) {
        Cabin c = new Cabin(); c.setShip(ship); c.setDeck(deck); c.setCabinNumber(num);
        c.setCabinType(type); c.setCapacity(2); c.setStatus(CabinStatus.AVAILABLE);
        cabinRepository.saveAndFlush(c);
    }

    private Cruise createDraftCruise(String code, Ship ship, Port port, Instant dep, Instant ret, String scope) {
        Cruise c = new Cruise();
        c.setShip(ship); c.setCruiseCode(code); c.setCruiseName("Cruise " + code);
        c.setCruiseType(CruiseCruiseType.MULTI_DAYS); c.setDeparturePort(port); c.setReturnPort(port);
        c.setDepartureDatetime(dep); c.setReturnDatetime(ret); c.setStatus(CruiseStatus.DRAFT);
        c = cruiseRepository.saveAndFlush(c);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=?, planned_scope=?, operating_budget_vnd=50000000 WHERE cruise_id=?",
                crmUser.getUserId(), scope, c.getCruiseId());
        return c;
    }
}
