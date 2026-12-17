package com.casms.coreiam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresCruiseTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final List<Integer> IDENTITY = List.of(
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1);
    private static final List<String> FLEET = List.of("FLEET_MODEL_PROVISION", "FLEET_MODEL_VERSION",
            "SHIP_PROVISION", "SHIP_MANAGER_ASSIGN", "SHIP_MANAGER_REASSIGN", "SHIP_DECOMMISSION");

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PasswordEncoder passwords;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Flyway flyway;
    @LocalServerPort int port;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(7)).build();

    @Test
    void be04EndToEndMultiCabinPricingApprovalEconomicsAndPublicCatalogue() throws Exception {
        var opsMaker = ops(FLEET);
        var opsChecker = ops(FLEET);
        var cm = identity("CRUISE_MANAGER");
        var shipManager = identity("SHIP_MANAGER");
        var asm = identity("ACTIVITY_SERVICE_MANAGER");
        var passenger = identity("PASSENGER");
        var admin = identity("ADMIN");

        // 1. Provision ship model & ship
        var model = expect("POST", "/api/ship-models", admin,
                Map.of("code", code("M4"), "name", "BE04 Vessel", "manifest", manifest()), 201);
        String versionId = model.path("version").path("id").asText();
        String shipCode = code("S4");
        var ship = expect("POST", "/api/ships", shipManager, Map.of(
                "code", shipCode, "name", "OceVie Horizon", "modelVersionId", versionId,
                "registrationNumber", shipCode, "registrationCountry", "VN",
                "operatingCapacity", 60, "maxSpeedKnots", 20.0, "maxSpeedSource", "MANUFACTURER_SPEC",
                "managerUserId", shipManager.id().toString(),
                "reason", "BE04 QA ship"), 201);
        String shipId = ship.path("id").asText();

        // 2. Cabin Types & Physical Ship Cabins
        var stdType = expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STD"), "name", "Standard Ocean", "minOccupancy", 1, "maxOccupancy", 2), 201);
        var steType = expect("POST", "/api/cabin-types", admin,
                Map.of("code", code("STE"), "name", "Royal Suite", "minOccupancy", 1, "maxOccupancy", 2), 201);
        String stdId = stdType.path("id").asText();
        String steId = steType.path("id").asText();

        expect("POST", "/api/ships/" + shipId + "/cabins", shipManager,
                Map.of("cabinTypeId", stdId, "deckCode", "D1", "code", "C101"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", shipManager,
                Map.of("cabinTypeId", stdId, "deckCode", "D1", "code", "C102"), 201);
        expect("POST", "/api/ships/" + shipId + "/cabins", shipManager,
                Map.of("cabinTypeId", steId, "deckCode", "D1", "code", "S201"), 201);
        assertThat(expect("GET", "/api/ships/" + shipId + "/cabins", opsMaker, null, 200).size()).isEqualTo(3);

        // 3. Regulations & Cruise Template
        var commonReg = expect("POST", "/api/regulations", opsMaker,
                Map.of("code", code("REG"), "scopeKind", "COMMON", "title", "Safety Briefing", "body", "Mandatory"), 201);
        var specReg = expect("POST", "/api/regulations", opsMaker,
                Map.of("code", code("SREG"), "scopeKind", "SPECIFIC", "title", "Bay Rules", "body", "No plastic"), 201);
        var tmpl = expect("POST", "/api/cruise-templates", opsMaker, Map.of(
                "code", code("TMP"), "name", "Ha Long 2D1N", "durationDays", 2,
                "itinerarySnapshot", List.of(Map.of("seq", 1, "port", "Ha Long"), Map.of("seq", 2, "port", "Lan Ha")),
                "standardRegulationIds", List.of(specReg.path("id").asText())), 201);
        assertThat(commonReg.path("scopeKind").asText()).isEqualTo("COMMON");

        // 4. Create Cruise (DRAFT) — must NOT appear in anonymous public catalogue
        Instant dep = Instant.parse("2027-06-10T02:00:00Z"); // 2027-06-10 09:00 VN
        Instant ret = Instant.parse("2027-06-11T04:00:00Z"); // 2027-06-11 11:00 VN -> 2 inclusive VN days
        Instant saleOpen = Instant.parse("2026-01-01T00:00:00Z");
        Instant saleClose = Instant.parse("2027-06-09T00:00:00Z");

        var tplVer = P03TestTemplateHelper.seedSingleStopTemplate(jdbc, opsMaker.id());
        var cruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR")), Map.entry("title", "Summer Bay Voyage"),
                Map.entry("shipId", shipId),
                Map.entry("templateId", tplVer.templateId().toString()), Map.entry("templateVersionId", tplVer.templateVersionId().toString()),
                Map.entry("departureAt", dep.toString()), Map.entry("returnAt", ret.toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 6)), 201);
        String cruiseId = cruise.path("id").asText();
        assertThat(cruise.path("status").asText()).isEqualTo("DRAFT");
        assertThat(cruise.path("transactionReady").asBoolean()).isFalse();

        // Anonymous public catalogue excludes DRAFT
        var pubDraft = expect("GET", "/api/public/cruises", null, null, 200);
        assertThat(pubDraft.toString()).doesNotContain(cruiseId);
        expect("GET", "/api/public/cruises/" + cruiseId, null, null, 404);

        // 5. Ports (Vietnam domestic) + confirmed route leg (HITX-01) + derived SHIP_PORT_FEE
        UUID port1 = seedPort("VN", opsMaker.id());
        UUID port2 = seedPort("VN", opsMaker.id());
        expect("POST", "/api/route-legs", opsMaker, Map.ofEntries(
                Map.entry("originPortId", port1.toString()), Map.entry("destinationPortId", port2.toString()),
                Map.entry("confirmedTravelMinutes", 120), Map.entry("planningBufferMinutes", 30),
                Map.entry("distanceNauticalMiles", 25.0),
                Map.entry("effectiveFrom", "2026-01-01"), Map.entry("effectiveTo", "2028-12-31"),
                Map.entry("sourceReference", "BE04-QA-ROUTE"), Map.entry("confirmedByExternal", "OPS-QA"),
                Map.entry("confirmedAt", "2026-12-01T00:00:00Z")), 201);
        var ports = expect("PUT", "/api/cruises/" + cruiseId + "/ports", cm, List.of(
                Map.of("seq", 1, "portId", port1.toString(), "arrivalAt", dep.toString(),
                        "departureAt", dep.plusSeconds(3600).toString(), "shipPortFeeVnd", 500000),
                Map.of("seq", 2, "portId", port2.toString(), "arrivalAt", ret.minusSeconds(3600).toString(),
                        "departureAt", ret.toString(), "shipPortFeeVnd", 0)), 200);
        assertThat(ports.size()).isEqualTo(2);

        // 6. Multi-Cabin-Type Pricing: configure STD only -> readiness still blocks missing STE price!
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", stdId, "roomPriceVnd", 1900000), 200);
        var readinessMissingSte = expect("GET", "/api/cruises/" + cruiseId + "/readiness", opsMaker, null, 200);
        assertThat(readinessMissingSte.path("planningReady").asBoolean()).isFalse();
        assertThat(readinessMissingSte.path("blockers").toString()).contains("CABIN_TYPE_PRICE_MISSING");
        long revBeforeSubmit = expect("GET", "/api/cruises/" + cruiseId, opsMaker, null, 200).path("revision").asLong();
        expect("POST", "/api/cruises/" + cruiseId + "/submit", cm, Map.of("revision", revBeforeSubmit, "reason", "try"), 422);

        // Now configure STE price
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", steId, "roomPriceVnd", 4200000), 200);

        // 7. Assign Cruise Manager (ASM) — PASSENGER must be rejected (409)
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm,
                Map.of("managerUserId", passenger.id().toString()), 409);
        expect("PUT", "/api/cruises/" + cruiseId + "/manager", cm,
                Map.of("managerUserId", asm.id().toString()), 200);

        // 8. Create Approved Crew & Service Suppliers + Contracts + 2 Rental Teams + Commercial Offering + SHIP_INCLUDED Offering via real BE02/BE03 APIs
        var supplierSeed = seedSupplierCommercials(shipId, versionId, asm, opsChecker);
        var crewTeam = expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "SHIP_CREW",
                "supplierTeamId", supplierSeed.crewTeamId().toString(),
                "contractId", supplierSeed.crewContractId().toString()), 200);
        assertThat(crewTeam.path("billableDays").asInt()).isEqualTo(2);
        assertThat(crewTeam.path("totalCostVnd").asLong()).isEqualTo(2400000L); // 1,200,000 * 2 days

        var hkTeam = expect("PUT", "/api/cruises/" + cruiseId + "/teams", cm, Map.of(
                "teamRole", "HOUSEKEEPING_CREW",
                "supplierTeamId", supplierSeed.hkTeamId().toString(),
                "contractId", supplierSeed.crewContractId().toString()), 200);
        assertThat(hkTeam.path("totalCostVnd").asLong()).isEqualTo(1600000L); // 800,000 * 2 days

        var commOff = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", supplierSeed.commercialOfferingId().toString(),
                "placementId", supplierSeed.placementId().toString(),
                "rateId", supplierSeed.contractOfferingId().toString()), 201);
        String commCruiseOffId = commOff.path("id").asText();

        // Add offering window
        expect("POST", "/api/cruises/" + cruiseId + "/offerings/" + commCruiseOffId + "/windows", cm, Map.of(
                "seq", 1, "startsAt", dep.plusSeconds(7200).toString(),
                "endsAt", dep.plusSeconds(14400).toString(), "capacity", 20), 201);

        var freeOff = expect("POST", "/api/cruises/" + cruiseId + "/offerings", cm, Map.of(
                "offeringId", supplierSeed.shipIncludedOfferingId().toString()), 201);
        String freeCruiseOffId = freeOff.path("id").asText();

        // SHIP_INCLUDED offering MUST be rejected from commercial packages (400)
        expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "BAD-PKG", "name", "Includes Free Activity",
                "cruiseOfferingIds", List.of(commCruiseOffId, freeCruiseOffId)), 400);

        // Commercial service package (300,000, 20% comm -> 60,000 company / 240,000 supplier payable)
        var pkg = expect("POST", "/api/cruises/" + cruiseId + "/packages", cm, Map.of(
                "code", "STD-DINING", "name", "Standard Dining",
                "cruiseOfferingIds", List.of(commCruiseOffId)), 201);
        assertThat(pkg.path("unitPriceVnd").asLong()).isEqualTo(300000L);
        assertThat(pkg.path("commissionUnitVnd").asLong()).isEqualTo(60000L);
        assertThat(pkg.path("supplierPayableUnitVnd").asLong()).isEqualTo(240000L);

        // Manual FUEL operation cost (1,000,000) -> total op cost = 500,000 (port) + 1,000,000 (fuel) = 1,500,000
        expect("POST", "/api/cruises/" + cruiseId + "/costs", cm, Map.of(
                "costGroup", "OPERATION", "costType", "FUEL", "description", "Marine diesel", "estimatedVnd", 1000000), 201);

        // 9. Economics evaluation (exact multi-cabin-type math, actuals null!)
        var econ = expect("POST", "/api/cruises/" + cruiseId + "/economics", opsMaker, Map.of(
                "targetProfitVnd", 0,
                "scenarioRoomsByCabinType", Map.of(stdId, 2, steId, 1),
                "scenarioPassengersByPackage", Map.of(pkg.path("id").asText(), 6)), 200);
        // Room rev = 2 * 1,900,000 + 1 * 4,200,000 = 8,000,000
        // Comm = 6 * 60,000 = 360,000; Company rev = 8,360,000
        // Mgmt cost = 4,000,000; Op cost = 1,500,000; Total cost = 5,500,000 -> Profit = 2,860,000
        assertThat(econ.path("managementCostVnd").asLong()).isEqualTo(4000000L);
        assertThat(econ.path("operationCostVnd").asLong()).isEqualTo(1500000L);
        assertThat(econ.path("totalCostVnd").asLong()).isEqualTo(5500000L);
        assertThat(econ.path("actualRevenueVnd").isNull()).isTrue();
        assertThat(econ.path("actualCostVnd").isNull()).isTrue();
        assertThat(econ.path("actualProfitVnd").isNull()).isTrue();
        assertThat(econ.path("statedScenario").path("projectedRoomRevenueVnd").asLong()).isEqualTo(8000000L);
        assertThat(econ.path("statedScenario").path("projectedCommissionVnd").asLong()).isEqualTo(360000L);
        assertThat(econ.path("statedScenario").path("projectedCompanyRevenueVnd").asLong()).isEqualTo(8360000L);
        assertThat(econ.path("statedScenario").path("projectedProfitVnd").asLong()).isEqualTo(2860000L);
        assertThat(econ.path("occupancyScenarios").size()).isEqualTo(4);

        // 10. RBAC negative checks before submit
        expect("POST", "/api/cruises/" + cruiseId + "/economics", passenger, Map.of(), 403);
        expect("POST", "/api/cruises/" + cruiseId + "/economics", admin, Map.of(), 403);
        long revReady = expect("GET", "/api/cruises/" + cruiseId, opsMaker, null, 200).path("revision").asLong();
        expect("POST", "/api/cruises/" + cruiseId + "/submit", shipManager, Map.of("revision", revReady, "reason", "no"), 403);

        // 11. Submit -> PENDING_APPROVAL, Maker != Checker enforced!
        var readiness = expect("GET", "/api/cruises/" + cruiseId + "/readiness", opsMaker, null, 200);
        assertThat(readiness.path("planningReady").asBoolean()).isTrue();
        assertThat(readiness.path("approvalReady").asBoolean()).isTrue();

        var submitted = expect("POST", "/api/cruises/" + cruiseId + "/submit", cm,
                Map.of("revision", revReady, "reason", "Ready for approval"), 200);
        assertThat(submitted.path("status").asText()).isEqualTo("PENDING_APPROVAL");
        long revAfterSubmit = submitted.path("revision").asLong();

        // Maker CANNOT self-approve!
        expect("POST", "/api/cruises/" + cruiseId + "/approve", cm,
                Map.of("revision", revAfterSubmit, "reason", "Self approve attempt"), 403);

        // Different OPS approves -> APPROVED + frozen snapshot!
        var approved = expect("POST", "/api/cruises/" + cruiseId + "/approve", opsChecker,
                Map.of("revision", revAfterSubmit, "reason", "Approved by second OPS"), 200);
        assertThat(approved.path("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.path("departureReady").asBoolean()).isFalse(); // T-3 inspection not done yet
        long revAfterApprove = approved.path("revision").asLong();

        // Post-approval cabin price freeze enforced by service AND DB trigger!
        expect("PUT", "/api/cruises/" + cruiseId + "/cabin-prices", cm,
                Map.of("cabinTypeId", stdId, "roomPriceVnd", 2500000), 409);
        assertThatThrownBy(() -> jdbc.update(
                "update casms_core.cruise_cabin_price set room_price_vnd = 2500000 where cruise_id = ?",
                UUID.fromString(cruiseId)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);

        // Frozen cruise_cabin rows materialized with exact per-cabin-type prices
        var cruiseCabins = expect("GET", "/api/cruises/" + cruiseId + "/cabins", opsMaker, null, 200);
        assertThat(cruiseCabins.size()).isEqualTo(3);

        // 12. Open Sale -> visible on Public Catalogue even though T-3 inspection is still incomplete!
        var opened = expect("POST", "/api/cruises/" + cruiseId + "/sale/open", opsChecker,
                Map.of("revision", revAfterApprove, "reason", "Open public catalogue"), 200);
        assertThat(opened.path("saleControl").asText()).isEqualTo("OPEN");
        assertThat(opened.path("publicDisplayEligible").asBoolean()).isTrue();
        assertThat(opened.path("transactionReady").asBoolean()).isTrue(); // F10: unified with public catalogue!

        // Anonymous public catalogue check + zero internal data leakage!
        var pubList = expect("GET", "/api/public/cruises", null, null, 200);
        assertThat(pubList.toString()).contains(cruiseId);
        var pubDetail = expect("GET", "/api/public/cruises/" + cruiseId, null, null, 200);
        String rawPub = pubDetail.toString();
        assertThat(pubDetail.path("transactionReady").asBoolean()).isTrue();
        assertThat(pubDetail.path("cabinTypes").size()).isEqualTo(2);
        assertThat(pubDetail.path("packages").size()).isEqualTo(1);
        assertThat(pubDetail.path("packages").get(0).path("unitPriceVnd").asLong()).isEqualTo(300000L);
        assertThat(rawPub).doesNotContain("commission");
        assertThat(rawPub).doesNotContain("supplierPayable");
        assertThat(rawPub).doesNotContain("managementCost");
        assertThat(rawPub).doesNotContain("operationCost");
        assertThat(rawPub).doesNotContain("supplierId");

        // 13. T-3 Ship Inspection by assigned Ship Manager (supports both standard template & legacy scaffold)
        var currentInsp = expect("GET", "/api/cruises/" + cruiseId + "/inspection", shipManager, null, 200);
        JsonNode insp;
        if (currentInsp.path("items").isArray() && !currentInsp.path("items").isEmpty()) {
            insp = currentInsp;
            for (JsonNode it : currentInsp.path("items")) {
                insp = expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", shipManager, Map.of(
                        "itemCode", it.path("itemCode").asText(), "label", it.path("label").asText(),
                        "mandatory", it.path("mandatory").asBoolean(), "passed", true, "evidenceNote", "Verified OK"), 200);
            }
        } else {
            insp = expect("PUT", "/api/cruises/" + cruiseId + "/inspection/items", shipManager, Map.of(
                    "itemCode", "HULL_SAFETY", "label", "Hull & Lifeboat Check",
                    "mandatory", true, "passed", true, "evidenceNote", "Verified OK"), 200);
        }
        assertThat(insp.path("departureReady").asBoolean()).isTrue();

        // 14. Ship decommission blocked while committed APPROVED cruise exists!
        expect("POST", "/api/ships/" + shipId + "/decommission", opsMaker, Map.of("revision", 0, "reason", "retire"), 409);

        // 15. Independent pricing on second cruise for the same cabin type!
        var secondCruise = expect("POST", "/api/cruises", cm, Map.ofEntries(
                Map.entry("code", code("CR2")), Map.entry("title", "Independent Price Test"),
                Map.entry("shipId", shipId),
                Map.entry("templateId", tplVer.templateId().toString()), Map.entry("templateVersionId", tplVer.templateVersionId().toString()),
                Map.entry("departureAt", dep.plusSeconds(1800).toString()), Map.entry("returnAt", ret.plusSeconds(3600).toString()),
                Map.entry("saleOpenAt", saleOpen.toString()), Map.entry("saleCloseAt", saleClose.toString()),
                Map.entry("scopeCountry", "VN"), Map.entry("maxPassengers", 6)), 201);
        expect("PUT", "/api/cruises/" + secondCruise.path("id").asText() + "/cabin-prices", cm,
                Map.of("cabinTypeId", stdId, "roomPriceVnd", 2500000), 200);
        var origDetail = expect("GET", "/api/cruises/" + cruiseId, opsMaker, null, 200);
        assertThat(origDetail.path("cabinTypes").toString()).contains("1900000");

        // 16. Suspend & Cancel hide cruise from public catalogue
        var suspended = expect("POST", "/api/cruises/" + cruiseId + "/sale/suspend", opsChecker,
                Map.of("revision", opened.path("revision").asLong(), "reason", "Maintenance"), 200);
        assertThat(suspended.path("saleControl").asText()).isEqualTo("SUSPENDED");
        var cancelled = expect("POST", "/api/cruises/" + cruiseId + "/cancel", opsChecker,
                Map.of("revision", suspended.path("revision").asLong(), "reason", "Weather"), 200);
        assertThat(cancelled.path("status").asText()).isEqualTo("CANCELLED");
        expect("GET", "/api/public/cruises/" + cruiseId, null, null, 404);
    }

    private record SupplierSeed(UUID crewContractId, UUID crewTeamId, UUID hkTeamId,
                                UUID commercialOfferingId, UUID contractOfferingId,
                                UUID shipIncludedOfferingId, UUID placementId) {}

    private SupplierSeed seedSupplierCommercials(String shipId, String versionId, Actor asm, Actor opsChecker) throws Exception {
        LocalDate vf = LocalDate.of(2026, 1, 1);
        LocalDate vt = LocalDate.of(2028, 12, 31);
        LocalDate signed = LocalDate.of(2025, 12, 1);
        var finance = identity("FINANCE_OFFICER");

        // 1. Crew supplier + active contract + 2 approved teams
        UUID crewSupId = jdbc.queryForObject("""
            insert into casms_core.supplier(name, kind, status)
            values ('Ha Long Crew Co', 'CREW', 'ACTIVE') returning id
            """, UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id, capability) values (?,'SHIP_CREW'),(?,'HOUSEKEEPING_CREW')",
                crewSupId, crewSupId);
        var crewContract = expect("POST", "/api/suppliers/" + crewSupId + "/contracts", asm, Map.of(
                "code", code("CTR"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "crew-contract.pdf", "terms", "Crew rental terms"), 201);
        String ccPath = "/api/suppliers/" + crewSupId + "/contracts/" + crewContract.path("id").asText();
        var ccSub = expect("POST", ccPath + "/submit", asm, Map.of("revision", crewContract.path("revision").asLong()), 200);
        expect("POST", ccPath + "/approve", finance, Map.of("revision", ccSub.path("revision").asLong()), 200);

        var crewTeam = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm, Map.of(
                "contractId", crewContract.path("id").asText(), "code", code("CREW"),
                "name", "Deck & Engine Crew", "teamType", "SHIP_CREW", "headcount", 12, "pricePerDayVnd", 1200000), 201);
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + crewTeam.path("id").asText() + "/approve",
                asm, Map.of("revision", crewTeam.path("revision").asLong()), 200);

        var hkTeam = expect("POST", "/api/suppliers/" + crewSupId + "/teams", asm, Map.of(
                "contractId", crewContract.path("id").asText(), "code", code("HK"),
                "name", "Cabin Housekeeping", "teamType", "HOUSEKEEPING_CREW", "headcount", 8, "pricePerDayVnd", 800000), 201);
        expect("POST", "/api/suppliers/" + crewSupId + "/teams/" + hkTeam.path("id").asText() + "/approve",
                asm, Map.of("revision", hkTeam.path("revision").asLong()), 200);

        // 2. Service supplier + active contract + active offering + approved rate + active placement
        UUID svcSupId = jdbc.queryForObject("""
            insert into casms_core.supplier(name, kind, status)
            values ('Ha Long Dining Co', 'SERVICE_ACTIVITY', 'ACTIVE') returning id
            """, UUID.class);
        jdbc.update("insert into casms_core.supplier_capability(supplier_id, capability) values (?,'ONBOARD_ACTIVITY')", svcSupId);
        Actor supplierActor = identity("SUPPLIER", svcSupId);

        var svcContract = expect("POST", "/api/suppliers/" + svcSupId + "/contracts", asm, Map.of(
                "code", code("SCTR"), "validFrom", vf.toString(), "validTo", vt.toString(),
                "signedOn", signed.toString(), "documentRef", "svc-contract.pdf", "terms", "Dining service terms"), 201);
        String scPath = "/api/suppliers/" + svcSupId + "/contracts/" + svcContract.path("id").asText();
        var scSub = expect("POST", scPath + "/submit", asm, Map.of("revision", svcContract.path("revision").asLong()), 200);
        expect("POST", scPath + "/approve", finance, Map.of("revision", scSub.path("revision").asLong()), 200);

        var offDraft = expect("POST", "/api/supplier/me/offerings", supplierActor, Map.of(
                "code", code("OFF"), "name", "Seafood Buffet", "kind", "ACTIVITY",
                "locationType", "ONBOARD", "capacity", 20, "durationMinutes", 90, "requiresReservation", true), 201);
        var offActive = expect("POST", "/api/supplier/me/offerings/" + offDraft.path("id").asText() + "/activate",
                supplierActor, Map.of("revision", offDraft.path("revision").asLong()), 200);

        var rate = expect("POST", "/api/supplier/me/contracts/" + svcContract.path("id").asText() + "/rates", supplierActor, Map.of(
                "offeringId", offActive.path("id").asText(), "priceVnd", 300000,
                "commissionRate", new BigDecimal("0.20"),
                "effectiveFrom", vf.toString(), "effectiveTo", vt.toString()), 201);
        expect("POST", scPath + "/rates/" + rate.path("id").asText() + "/approve",
                finance, Map.of("revision", rate.path("revision").asLong()), 200);

        UUID areaId = jdbc.queryForObject(
                "select id from casms_core.ship_area where ship_id = ? limit 1", UUID.class, UUID.fromString(shipId));
        var placement = expect("POST", "/api/ships/" + shipId + "/offering-placements", asm, Map.of(
                "offeringId", offActive.path("id").asText(), "modelVersionId", versionId, "shipAreaId", areaId.toString()), 201);

        // 3. Ship-included free activity offering (starts DRAFT, then activated by ASM)
        UUID freeOffId = UUID.randomUUID();
        jdbc.update("""
            insert into casms_core.offering(
                id, supplier_id, source_type, kind, code, name, location_type, capacity, requires_reservation,
                status, created_by, updated_by)
            values (?, null, 'SHIP_INCLUDED', 'ACTIVITY', ?, 'Sunset Tai Chi', 'ONBOARD', 20, false, 'DRAFT', ?, ?)
            """, freeOffId, code("FREE"), asm.id(), asm.id());
        jdbc.update("update casms_core.offering set status = 'ACTIVE', updated_by = ? where id = ?", asm.id(), freeOffId);

        return new SupplierSeed(
                UUID.fromString(crewContract.path("id").asText()),
                UUID.fromString(crewTeam.path("id").asText()),
                UUID.fromString(hkTeam.path("id").asText()),
                UUID.fromString(offActive.path("id").asText()),
                UUID.fromString(rate.path("id").asText()),
                freeOffId,
                UUID.fromString(placement.path("id").asText()));
    }

    private UUID seedPort(String countryCode, UUID actorId) {
        UUID portId = UUID.randomUUID();
        jdbc.update("""
            insert into casms_core.port(id, code, name, country_code, created_by)
            values (?, ?, ?, ?, ?)
            """, portId, code("PRT"), "Port " + countryCode, countryCode, actorId);
        return portId;
    }

    private record Actor(UUID id, String jwt) {}

    private Actor ops(List<String> grants) throws Exception {
        Actor actor = identity("OPERATIONS_MANAGER");
        var ddl = new JdbcTemplate(flyway.getConfiguration().getDataSource());
        for (String grant : grants) {
            ddl.update("insert into casms_core.fleet_capability(user_id, capability) values (?, ?)", actor.id(), grant);
        }
        return actor;
    }

    private Actor identity(String role) throws Exception {
        return identity(role, null);
    }

    private Actor identity(String role, UUID supplierId) throws Exception {
        UUID id = UUID.randomUUID();
        String username = "cruise-" + id;
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("insert into casms_core.app_user(id, username, role, status, password_hash) values (?, ?, ?, 'ACTIVE', ?)",
                    id, username, role, passwords.encode(PASSWORD));
            if (supplierId != null) {
                jdbc.update("insert into casms_core.supplier_account(user_id, supplier_id) values (?, ?)", id, supplierId);
            }
        });
        var login = expect("POST", "/api/auth/login", null, Map.of("username", username, "password", PASSWORD), 200);
        return new Actor(id, login.path("accessToken").asText());
    }

    private JsonNode expect(String method, String path, Actor actor, Object body, int expectedStatus) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(25));
        if (actor != null) {
            builder.header("Authorization", "Bearer " + actor.jwt());
        }
        if (body != null) {
            builder.header("Content-Type", "application/json");
            P03TestTemplateHelper.attachCruiseIfMatch(builder, jdbc, method, path);
        builder.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        } else {
            P03TestTemplateHelper.attachCruiseIfMatch(builder, jdbc, method, path);
        builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode())
                .withFailMessage("%s %s expected %d but got %d: %s", method, path, expectedStatus, resp.statusCode(), resp.body())
                .isEqualTo(expectedStatus);
        return resp.body() == null || resp.body().isBlank() ? json.createObjectNode() : json.readTree(resp.body());
    }

    private static String code(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    private static Map<String, Object> manifest() {
        return Map.of("schemaVersion", 1, "lengthMeters", 80, "beamMeters", 15, "capacity", 80,
                "coordinateSystem", "MODEL_LOCAL", "coordinateUnit", "model_unit", "modelUnitsPerMeter", 1,
                "decks", List.of(Map.of("code", "D1", "name", "Deck", "ordinal", 1)),
                "areas", List.of(area("ROOM", "D1", IDENTITY), area("HALL", "D1", IDENTITY)));
    }

    private static Map<String, Object> area(String code, String deck, List<Integer> matrix) {
        return Map.of("code", code, "deckCode", deck, "name", code, "areaType", "ACTIVITY_SPACE", "capacity", 35,
                "geometry", Map.of("worldMatrix", matrix));
    }
}
