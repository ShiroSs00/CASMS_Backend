package com.casms.ship.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.Passenger;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.servicepackage.service.ServiceRequestService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruisePreparationConfirmRequest;
import com.casms.ship.dto.request.CruisePreparationSubmitRequest;
import com.casms.ship.dto.request.CruiseStaffRequest;
import com.casms.staffing.StaffingWorkflowService;
import com.casms.staffing.StaffingWorkflowService.*;
import com.casms.ship.entity.*;
import com.casms.ship.repository.ShipModelRepository;
import com.casms.ship.enums.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.casms.security.jwt.JwtService;
import org.hamcrest.Matchers;

/** Never falls back to the application database. Fixtures use only a disposable local database. */
@SpringBootTest(properties = "casms.booking-email.enabled=false")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named="CASMS_TEST_POSTGRES_URL", matches=".+")
class ItineraryProgramsPostgresIntegrationTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry properties) {
        String url = System.getenv("CASMS_TEST_POSTGRES_URL");
        if (url == null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:(?:55475|56559)/casms75_test"))
            throw new IllegalStateException("Use only the disposable CASMS-75 database");
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.username", () -> "postgres");
        properties.add("spring.datasource.password", () -> "");
    }
    @Autowired com.casms.servicepackage.service.FixedServiceSlotService fixedSlots;
    @Autowired ServiceScheduleRepository slotRepository;
    @Autowired ServiceRequestService serviceRequests;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ItineraryProgramService programs;
    @Autowired ItineraryProgramPolicy policy;
    @Autowired CruiseMainflowService plans;
    @Autowired StaffingWorkflowService staffing;
    @Autowired CruiseWorkHandoffService handoffs;
    @Autowired CruiseStaffService cruiseStaff;
    @Autowired CruisePreparationService preparation;
    @Autowired RolePermissionRepository roles;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ShipModelRepository readModels;
    @Autowired ShipModelService shipModels;
    @Autowired com.casms.pos.PosService pos;
    private UUID cruiseId, itineraryId, stopId, areaId, serviceAreaId, sourceActivity, sourceExcursion, destinationId, shipId;
    private final Instant departure = Instant.parse("2030-02-01T00:00:00Z");
    private final Instant arrival = departure.plusSeconds(8*3600);
    private final Instant portDeparture = departure.plusSeconds(18*3600);

    @BeforeEach void fixture() {
        String code = UUID.randomUUID().toString().substring(0,8);
        Ship ship = new Ship(); ship.setShipCode("SH-"+code); ship.setShipName("Test vessel");
        ship.setStatus(ShipStatus.READY); ship.setTotalCapacity(100); ship.setTotalDecks(1); em.persist(ship);
        shipId=ship.getShipId();
        Deck deck = new Deck(); deck.setShip(ship); deck.setDeckNumber(1); deck.setDeckName("Open deck");
        deck.setPriceMultiplier(BigDecimal.ONE); em.persist(deck);
        ShipModel model = new ShipModel(); model.setShip(ship); model.setVersion(code);
        model.setFileUri("/fixture.glb"); model.setFileFormat("glb"); model.setStatus(ShipModelStatus.READY); em.persist(model);
        areaId=area(model,deck,"Event space"); serviceAreaId=area(model,deck,"Service space");
        Port port = new Port(); port.setPortCode("VN-"+code); port.setPortName("Test port");
        port.setCountryCode("VN"); port.setTimeZoneId("Asia/Ho_Chi_Minh"); port.setStatus(PortStatus.ACTIVE); em.persist(port);
        Destination destination = new Destination(); destination.setDestinationName("Planned visit");
        destination.setCountryCode("VN"); destination.setStatus(DestinationStatus.ACTIVE); em.persist(destination);
        destinationId=destination.getDestinationId();
        Cruise cruise=new Cruise(); cruise.setCruiseCode("CR-"+code); cruise.setCruiseName("Staged program test");
        cruise.setShip(ship); cruise.setDeparturePort(port); cruise.setReturnPort(port);
        cruise.setDepartureDatetime(departure); cruise.setReturnDatetime(departure.plusSeconds(2*86400));
        cruise.setCruiseType(CruiseCruiseType.MULTI_DAYS); cruise.setStatus(CruiseStatus.DRAFT); em.persist(cruise);
        cruiseId=cruise.getCruiseId();
        em.flush();
        UUID sourceTrip = jdbc.queryForObject("""
                INSERT INTO "Trip" (trip_code, name, duration_days, duration_nights, trip_type)
                VALUES (?, 'Program fixture itinerary', 3, 2, 'ROUND_TRIP') RETURNING trip_id
                """, UUID.class, "TR-" + code);
        UUID sourceVersion = jdbc.queryForObject("""
                INSERT INTO "TripScheduleVersion" (trip_id, version_number, status)
                VALUES (?, 1, 'PUBLISHED') RETURNING version_id
                """, UUID.class, sourceTrip);
        jdbc.update("""
                UPDATE "Cruise" SET source_trip_id=?, source_version_id=? WHERE cruise_id=?
                """, sourceTrip, sourceVersion, cruiseId);
        Itinerary itinerary = new Itinerary(); itinerary.setCruise(cruise); itinerary.setItineraryName("Draft");
        itinerary.setStartDate(LocalDate.of(2030,2,1)); itinerary.setEndDate(LocalDate.of(2030,2,3));
        itinerary.setItineraryType(ItineraryType.ROUND_TRIP); itinerary.setStatus(ItineraryStatus.DRAFT); em.persist(itinerary);
        itineraryId=itinerary.getItineraryId();
        ItineraryDay first = null;
        for(int n=1;n<=3;n++) {
            ItineraryDay day=new ItineraryDay(); day.setItinerary(itinerary); day.setDayNumber(n);
            day.setDate(LocalDate.of(2030,2,n)); day.setDayType(n==1?ItineraryDayType.PORT_DAY:ItineraryDayType.SEA_DAY);
            em.persist(day); if(n==1) first=day;
        }
        CruiseStop stop=new CruiseStop(); stop.setItinerary(itinerary); stop.setPort(port); stop.setDestination(destination);
        stop.setArrivalItineraryDay(first); stop.setDepartureItineraryDay(first); stop.setStopOrder(1);
        stop.setPlannedArrival(arrival); stop.setPlannedDeparture(portDeparture); stop.setAllAboardTime(portDeparture.minusSeconds(3600));
        // Complete the final-port fixture required by the active disembarkation contract.
        stop.setDisembarkationStartsAt(portDeparture.minusSeconds(3600));
        stop.setDisembarkationMinutes(30); stop.setDisembarkationPlannedArrival(arrival);
        stop.setCallType(CruiseStopCallType.NORMAL); stop.setArrivalMethod(CruiseStopArrivalMethod.BERTH);
        stop.setStatus(CruiseStopStatus.PLANNED); em.persist(stop); stopId=stop.getCruiseStopId();
        em.flush(); em.clear();
        // The current final-port contract requires an explicit, arrival-matched
        // disembarkation window before any shore excursion may be assigned.
        jdbc.update("""
                UPDATE "CruiseStop" SET disembarkation_starts_at=?, disembarkation_minutes=60,
                    disembarkation_planned_arrival=? WHERE cruise_stop_id=?
                """, java.sql.Timestamp.from(portDeparture.minusSeconds(3600)), java.sql.Timestamp.from(arrival), stopId);
        jdbc.update("INSERT INTO \"PortDestinationAccess\" (port_id,destination_id) VALUES (?,?)",
                port.getPortId(),destinationId);
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='ACTIVITY_SPACE' WHERE ship_model_object_id=?",areaId);
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='SERVICE' WHERE ship_model_object_id=?",serviceAreaId);
        sourceActivity=UUID.randomUUID(); sourceExcursion=UUID.randomUUID(); UUID supplier=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO "OnboardActivity"(onboard_activity_id,activity_code,activity_name,status,catalog_entry,created_at,updated_at)
            VALUES (?,?,'Catalog activity','PLANNED',true,now(),now())
            """,sourceActivity,"AC-T"+code);
        jdbc.update("""
            INSERT INTO "Supplier"(supplier_id,supplier_name,contact_name,status,verification_status,created_at,updated_at)
            VALUES (?,'Synthetic provider','Test contact','ACTIVE','VERIFIED',now(),now())
            """,supplier);
        jdbc.update("""
            INSERT INTO "ShoreExcursion"(shore_excursion_id,excursion_code,excursion_name,supplier_id,destination_id,meeting_point,status,created_at,updated_at)
            VALUES (?,?,'Catalog excursion',?,?,'Pier','PLANNED',now(),now())
            """,sourceExcursion,"EX-T"+code,supplier,destinationId);
    }
    private UUID area(ShipModel model,Deck deck,String name) {
        ShipModelObject area=new ShipModelObject(); area.setShipModel(model); area.setDeck(deck);
        area.setNodeKey(UUID.randomUUID().toString()); area.setDisplayName(name); area.setObjectType(ShipModelObjectType.FACILITY);
        em.persist(area); return area.getShipModelObjectId();
    }

    private Map<String,Object> asm03Input() {
        UUID supplier=jdbc.queryForObject("SELECT supplier_id FROM \"ShoreExcursion\" WHERE shore_excursion_id=?",UUID.class,sourceExcursion);
        var input=new LinkedHashMap<String,Object>();
        input.put("cruiseStopId",stopId); input.put("destinationId",destinationId);input.put("supplierId",supplier);
        input.put("excursionName","ASM03 tour");input.put("meetingPoint","Port gate");
        input.put("startTime",arrival.plusSeconds(3600).toString());input.put("plannedReturnTime",arrival.plusSeconds(10800).toString());
        input.put("minimumParticipants",2);input.put("maximumCapacity",20);input.put("requiredStaffCount",2);
        input.put("price",100000);input.put("currencyCode","VND");return input;
    }

    private UUID locationService(String name) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,requires_schedule,created_at,updated_at)
                VALUES (?,?,?,'FOOD','ACTIVE',false,now(),now())
                """,id,"LOC-"+id,name);
        return id;
    }

    private String locationActor() {
        var asm=actor(Role.ACTIVITY_SERVICE_MANAGER);var crm=actor(Role.CRUISE_MANAGER);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?",crm.getUserId(),cruiseId);
        jdbc.update("INSERT INTO \"CruiseWorkHandoff\" (cruise_id,work_group,requested_by,assignee_id,request_text,status,revision,updated_at) VALUES (?,'ASM',?,?,'Location test','IN_PROGRESS',2,now())",cruiseId,crm.getUserId(),asm.getUserId());
        return token(asm);
    }

    @Test void locationBatchReplayIsAtomicAndRejectsPayloadReuse() throws Exception {
        String auth=locationActor(),key="location-"+UUID.randomUUID();UUID service=locationService("Location service A");
        var input=new LinkedHashMap<String,Object>();input.put("expectedCruiseRevision",revision());input.put("idempotencyKey",key);
        input.put("items",List.of(new CruiseServiceLocationService.BatchItem(service,null,"Near reception")));
        TestTransaction.flagForCommit();TestTransaction.end();
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();String body=mapper.writeValueAsString(input);
        String route="/cruise/{id}/service-locations/batch";
        var first=mvc.perform(post(route,cruiseId).header("Authorization",auth).contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn();
        long rowRevision=jdbc.queryForObject("SELECT revision FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=? AND service_id=?",Long.class,cruiseId,service);
        jdbc.update("UPDATE \"Cruise\" SET revision=revision+1 WHERE cruise_id=?",cruiseId);
        var replay=mvc.perform(post(route,cruiseId).header("Authorization",auth).contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn();
        assertEquals(mapper.readTree(first.getResponse().getContentAsString()).get("data"),mapper.readTree(replay.getResponse().getContentAsString()).get("data"));
        assertEquals(rowRevision,jdbc.queryForObject("SELECT revision FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=? AND service_id=?",Long.class,cruiseId,service));
        input.put("items",List.of(new CruiseServiceLocationService.BatchItem(service,null,"Different requirement")));
        mvc.perform(post(route,cruiseId).header("Authorization",auth).contentType("application/json").content(mapper.writeValueAsString(input)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertEquals("Near reception",jdbc.queryForObject("SELECT note FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=? AND service_id=?",String.class,cruiseId,service));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"IdempotencyRecord\" WHERE operation='SERVICE_LOCATION_BATCH' AND idempotency_key=?",Integer.class,key));
    }

    @Test void locationBatchValidationRollsBackReservationAndAllowsCorrectedRetry() throws Exception {
        String auth=locationActor(),key="location-"+UUID.randomUUID();UUID a=locationService("Service A"),b=locationService("Service B");
        jdbc.update("UPDATE \"Service\" SET status='INACTIVE' WHERE service_id=?",b);
        var input=Map.of("expectedCruiseRevision",revision(),"idempotencyKey",key,"items",List.of(new CruiseServiceLocationService.BatchItem(a,null,"Near reception"),new CruiseServiceLocationService.BatchItem(b,null,"Near restaurant")));
        TestTransaction.flagForCommit();TestTransaction.end();
        String body=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(input);
        mvc.perform(post("/cruise/{id}/service-locations/batch",cruiseId).header("Authorization",auth).contentType("application/json").content(body))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.details.rowErrors[0].code").value("SERVICE_INACTIVE_OR_INVALID"));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=?",Integer.class,cruiseId));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"IdempotencyRecord\" WHERE operation='SERVICE_LOCATION_BATCH' AND idempotency_key=?",Integer.class,key));
        jdbc.update("UPDATE \"Service\" SET status='ACTIVE' WHERE service_id=?",b);
        mvc.perform(post("/cruise/{id}/service-locations/batch",cruiseId).header("Authorization",auth).contentType("application/json").content(body)).andExpect(status().isOk());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=?",Integer.class,cruiseId));
    }

    @Test void locationBatchConcurrentReplayCreatesOneReceiptAndOneProposal() throws Exception {
        String auth=locationActor(),key="location-"+UUID.randomUUID();UUID service=locationService("Concurrent service");
        String body=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("expectedCruiseRevision",revision(),"idempotencyKey",key,"items",List.of(new CruiseServiceLocationService.BatchItem(service,null,"Near reception"))));
        TestTransaction.flagForCommit();TestTransaction.end();
        var pool=Executors.newFixedThreadPool(2);var ready=new CountDownLatch(2);var go=new CountDownLatch(1);
        java.util.concurrent.Callable<Integer> send=()->{ready.countDown();assertTrue(go.await(10,TimeUnit.SECONDS));return mvc.perform(post("/cruise/{id}/service-locations/batch",cruiseId).header("Authorization",auth).contentType("application/json").content(body)).andReturn().getResponse().getStatus();};
        try {var first=pool.submit(send);var second=pool.submit(send);assertTrue(ready.await(10,TimeUnit.SECONDS));go.countDown();assertEquals(200,first.get(20,TimeUnit.SECONDS));assertEquals(200,second.get(20,TimeUnit.SECONDS));}
        finally{pool.shutdownNow();}
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"CruiseServiceLocationRequest\" WHERE cruise_id=?",Integer.class,cruiseId));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"IdempotencyRecord\" WHERE operation='SERVICE_LOCATION_BATCH' AND idempotency_key=?",Integer.class,key));
    }

    @Test
    @EnabledIfEnvironmentVariable(named="CASMS_TEST_POSTGRES_CONTAINER", matches="casms-asm02-.+")
    void asm03PrepareIsolatedBrowserFixture() throws Exception {
        var asm=actor(Role.ACTIVITY_SERVICE_MANAGER);var crm=actor(Role.CRUISE_MANAGER);
        String password=UUID.randomUUID().toString()+"Aa1!";
        var user=em.find(User.class,asm.getUserId());
        user.setPasswordHash(new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password));em.flush();
        jdbc.update("UPDATE \"Cruise\" SET itinerary_mode='FIXED',preparation_coordinator_id=? WHERE cruise_id=?",crm.getUserId(),cruiseId);
        jdbc.update("INSERT INTO \"CruiseWorkHandoff\" (cruise_id,work_group,requested_by,assignee_id,request_text,status,revision,updated_at) VALUES (?,'ASM',?,?,'ASM03 isolated browser','IN_PROGRESS',2,now())",cruiseId,crm.getUserId(),asm.getUserId());
        UUID otherDestination=UUID.randomUUID(),otherStop=UUID.randomUUID();
        jdbc.update("INSERT INTO \"Destination\" (destination_id,destination_name,country_code,status,created_at,updated_at) VALUES (?,'ASM03 second visit','VN','ACTIVE',now(),now())",otherDestination);
        jdbc.update("INSERT INTO \"PortDestinationAccess\"(port_id,destination_id) VALUES (?,?)",stopPortId(),otherDestination);
        jdbc.update("""
                INSERT INTO "CruiseStop" (cruise_stop_id,itinerary_id,arrival_itinerary_day_id,departure_itinerary_day_id,port_id,destination_id,
                    stop_order,planned_arrival,planned_departure,call_type,arrival_method,all_aboard_time,status,
                    disembarkation_starts_at,disembarkation_minutes,disembarkation_planned_arrival)
                SELECT ?,s.itinerary_id,d.itinerary_day_id,d.itinerary_day_id,s.port_id,?,2,
                    s.planned_arrival+interval '1 day',s.planned_departure+interval '1 day',s.call_type,s.arrival_method,s.all_aboard_time+interval '1 day',s.status,
                    s.disembarkation_starts_at+interval '1 day',s.disembarkation_minutes,s.disembarkation_planned_arrival+interval '1 day'
                FROM "CruiseStop" s JOIN "ItineraryDay" d ON d.itinerary_id=s.itinerary_id AND d.day_number=2 WHERE s.cruise_stop_id=?
                """,otherStop,otherDestination,stopId);
        var fixture=new LinkedHashMap<String,Object>();
        fixture.put("cruise_id",cruiseId.toString());fixture.put("ship_id",shipId.toString());fixture.put("username",asm.getUsername());
        fixture.put("stop_id",stopId.toString());fixture.put("other_stop_id",otherStop.toString());fixture.put("destination_id",destinationId.toString());
        fixture.put("other_destination_id",otherDestination.toString());fixture.put("supplier_id",asm03Input().get("supplierId").toString());
        fixture.put("departure_datetime",departure.toString());fixture.put("arrival_datetime",arrival.toString());fixture.put("port_departure_datetime",portDeparture.toString());
        fixture.put("location_service_a",locationService("Dịch vụ bố trí A").toString());
        fixture.put("location_service_b",locationService("Dịch vụ bố trí B").toString());
        var session=Map.of("fixture",fixture,"password",password,"container",System.getenv("CASMS_TEST_POSTGRES_CONTAINER"));
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/asm03-live-session.json"),new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(session));
        TestTransaction.flagForCommit();TestTransaction.end(); // Synthetic data, guarded disposable PostgreSQL URL only.
    }

    @Test void asm03CreatesCustomAndFixedToursWithoutChangingPlannedCalls() throws Exception {
        String auth=token(Role.ACTIVITY_SERVICE_MANAGER);
        String before=jdbc.queryForObject("SELECT to_jsonb(s)::text FROM \"CruiseStop\" s WHERE cruise_stop_id=?",String.class,stopId);
        for(String mode:List.of("CUSTOM","FIXED")) {
            jdbc.update("UPDATE \"Cruise\" SET itinerary_mode=? WHERE cruise_id=?",mode,cruiseId);
            mvc.perform(get("/cruise-plans/{id}/program-options",cruiseId).header("Authorization",auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.itineraryMode").value(mode))
                .andExpect(jsonPath("$.data.destinations[0].id").value(destinationId.toString()))
                .andExpect(jsonPath("$.data.stops[0].arrivalTime").exists());
            long beforeRevision=revision();
            var created=mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth)
                .header("If-Match",beforeRevision).contentType("application/json").content(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(asm03Input())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.cruiseStopId").value(stopId.toString()))
                .andExpect(jsonPath("$.data.minimumParticipants").value(2)).andReturn();
            UUID id=UUID.fromString(new com.fasterxml.jackson.databind.ObjectMapper().readTree(created.getResponse().getContentAsString()).at("/data/shoreExcursionId").asText());
            assertEquals(beforeRevision+1,revision());
            mvc.perform(get("/cruise-plans/{cruise}/excursions/{id}",cruiseId,id).header("Authorization",auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.destinationId").value(destinationId.toString()));
            mvc.perform(patch("/cruise-plans/{cruise}/excursions/{id}/commercial",cruiseId,id).header("Authorization",auth)
                .header("If-Match",revision()).contentType("application/json")
                .content("{\"maximumCapacity\":25,\"price\":200000,\"currencyCode\":\"VND\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.maximumCapacity").value(25));
        }
        assertEquals(before,jdbc.queryForObject("SELECT to_jsonb(s)::text FROM \"CruiseStop\" s WHERE cruise_stop_id=?",String.class,stopId));
    }

    @Test void asm03RejectsInvalidInputsStaleRevisionAndFrozenWorkspace() throws Exception {
        String auth=token(Role.ACTIVITY_SERVICE_MANAGER);
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        jdbc.update("UPDATE \"Cruise\" SET itinerary_mode='CUSTOM' WHERE cruise_id=?",cruiseId);
        var invalid=new LinkedHashMap<>(asm03Input()); invalid.put("plannedReturnTime",arrival.toString());
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision())
            .contentType("application/json").content(mapper.writeValueAsString(invalid)))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("EXCURSION_OUTSIDE_PORT_CALL"));
        invalid=new LinkedHashMap<>(asm03Input());invalid.put("plannedReturnTime",portDeparture.toString());
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision())
            .contentType("application/json").content(mapper.writeValueAsString(invalid))).andExpect(status().is4xxClientError());
        invalid=new LinkedHashMap<>(asm03Input());invalid.put("minimumParticipants",21);
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision())
            .contentType("application/json").content(mapper.writeValueAsString(invalid)))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("EXCURSION_MINIMUM_EXCEEDS_CAPACITY"));
        UUID unrelated=UUID.randomUUID();
        jdbc.update("INSERT INTO \"Destination\" (destination_id,destination_name,country_code,status,created_at,updated_at) VALUES (?,'Unplanned','VN','ACTIVE',now(),now())",unrelated);
        invalid=new LinkedHashMap<>(asm03Input());invalid.put("destinationId",unrelated);
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision())
            .contentType("application/json").content(mapper.writeValueAsString(invalid)))
            .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("EXCURSION_DESTINATION_NOT_PLANNED"));
        UUID supplier=(UUID)asm03Input().get("supplierId");
        for(String update:List.of("status='INACTIVE'","status='ACTIVE',verification_status='PENDING'")) {
            jdbc.update("UPDATE \"Supplier\" SET "+update+" WHERE supplier_id=?",supplier);em.clear();
            mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision())
                .contentType("application/json").content(mapper.writeValueAsString(asm03Input())))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("EXCURSION_SUPPLIER_INVALID"));
        }
        jdbc.update("UPDATE \"Supplier\" SET status='ACTIVE',verification_status='VERIFIED' WHERE supplier_id=?",supplier);em.clear();
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision()+1)
            .contentType("application/json").content(mapper.writeValueAsString(asm03Input())))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_REVISION"));
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",token(Role.HR_MANAGER)).header("If-Match",revision())
            .contentType("application/json").content(mapper.writeValueAsString(asm03Input()))).andExpect(status().isForbidden());
        jdbc.update("INSERT INTO \"CruisePlanReview\"(cruise_id,status) VALUES (?,'SUBMITTED') ON CONFLICT(cruise_id) DO UPDATE SET status='SUBMITTED'",cruiseId);
        mvc.perform(post("/cruise-plans/{id}/excursions",cruiseId).header("Authorization",auth).header("If-Match",revision())
            .contentType("application/json").content(mapper.writeValueAsString(asm03Input()))).andExpect(status().is4xxClientError());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"ShoreExcursion\" WHERE cruise_stop_id=?",Integer.class,stopId));
    }
    private ItineraryProgramService.AssignmentResult assignBoth() {
        return programs.assign(itineraryId,revision(),List.of(sourceActivity),
                List.of(new ItineraryProgramService.ShoreSelection(sourceExcursion,stopId,destinationId)));
    }
    private long revision() {
        return jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, cruiseId);
    }

    private UUID stopPortId() {
        return jdbc.queryForObject(
                "SELECT port_id FROM \"CruiseStop\" WHERE cruise_stop_id=?", UUID.class, stopId);
    }

    private ItineraryProgramService.AssignmentResult assignExcursion(UUID source, UUID destination) {
        return programs.assign(itineraryId, revision(), List.of(),
                List.of(new ItineraryProgramService.ShoreSelection(source, stopId, destination)));
    }
    private ItineraryProgramService.ActivitySchedule activitySchedule(UUID area) {
        return new ItineraryProgramService.ActivitySchedule(arrival,arrival.plusSeconds(7200),area,"Event deck",20,BigDecimal.ZERO);
    }
    private void assertCode(String expected, Executable action) {
        assertEquals(expected,assertThrows(BusinessException.class,action).getCode());
    }
    private User createUser(Role... roles) {
        var user=new User();
        user.setUsername("casms75-"+UUID.randomUUID()); user.setPasswordHash("unused-synthetic-password-hash");
        user.setStatus(UserStatus.ACTIVE); user.setRoles(Set.of(roles));
        em.persist(user); em.flush();
        return user;
    }

    private String token(Role role) {
        var user = createUser(role);
        return "Bearer " + jwt.generateToken(user.getUsername(), user.getUserId());
    }

    private String coordinatorToken() {
        var user = createUser(Role.CRUISE_MANAGER);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", user.getUserId(), cruiseId);
        return "Bearer " + jwt.generateToken(user.getUsername(), user.getUserId());
    }

    private String token(CasmsPrincipal actor) {
        return "Bearer " + jwt.generateToken(actor.getUsername(), actor.getUserId());
    }

    private CasmsPrincipal actor(Role... role) {
        return new CasmsPrincipal(createUser(role), roles);
    }

    private void staffingFixture(CasmsPrincipal crm, CasmsPrincipal ship, CasmsPrincipal hr) {
        staffingFixture(crm, ship, hr, false);
    }

    private void staffingFixture(CasmsPrincipal crm, CasmsPrincipal ship, CasmsPrincipal hr, boolean vesselOwnerOnly) {
        var cabin = new Cabin();
        cabin.setShip(em.getReference(Ship.class, shipId));
        cabin.setDeck(em.getReference(Deck.class, serviceDeck()));
        cabin.setCabinNumber("101");
        cabin.setCabinType(CabinType.INTERIOR);
        cabin.setCapacity(2);
        cabin.setStatus(CabinStatus.AVAILABLE);
        em.persist(cabin);
        em.flush();
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", crm.getUserId(), cruiseId);
        em.clear();
        preparation.saveOperatingBudget(cruiseId, revision(), BigDecimal.valueOf(1000), crm);
        if (vesselOwnerOnly) {
            jdbc.update("UPDATE \"Ship\" SET created_by_ship_manager_id=? WHERE ship_id=?", ship.getUserId(), shipId);
        } else {
            var membership = new CruiseStaffRequest();
            membership.setUserId(ship.getUserId());
            membership.setRoleInCruise("SHIP_MANAGER");
            cruiseStaff.assignStaff(cruiseId, membership, hr);
        }
    }

    private UUID serviceDeck() {
        return jdbc.queryForObject("SELECT deck_id FROM \"ShipModelObject\" WHERE ship_model_object_id=?",
                UUID.class, serviceAreaId);
    }

    private Snapshot completeAsm(Snapshot request, CasmsPrincipal asm, CasmsPrincipal crm) {
        var pending = handoffs.inbox(asm).stream()
                .filter(task -> task.cruiseId().equals(cruiseId)).findFirst().orElseThrow();
        var task = handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, pending.revision(), null, asm);
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.COMPLETE, task.revision(), "QA program complete", asm);
        var promoted = staffing.detail(request.id(), crm);
        assertEquals("PENDING_SHIP_REVIEW", promoted.status());
        return promoted;
    }

    @Autowired DepartureChargeResolver departureCharges;

    @Test void unusedPortCanBeDeletedWithItsGeneratedFeeDefaults() throws Exception {
        var ops = actor(Role.OPERATIONS_MANAGER);
        UUID portId = jdbc.queryForObject("""
                INSERT INTO "Port" (port_id,port_code,port_name,country_code,status,created_at,updated_at,time_zone_id)
                VALUES (gen_random_uuid(),?,'QA New Port','SG','ACTIVE',now(),now(),'Asia/Singapore')
                RETURNING port_id
                """, UUID.class, "QA-" + UUID.randomUUID().toString().substring(0, 8));
        assertEquals(4, jdbc.queryForObject("""
                SELECT count(*) FROM "PortPassengerFeeCatalog" WHERE port_id=? AND active
                """, Integer.class, portId));
        mvc.perform(delete("/ports/{id}/unused", portId).header("Authorization", token(ops)))
                .andExpect(status().is2xxSuccessful());
        assertEquals(0, jdbc.queryForObject("""
                SELECT count(*) FROM "PortPassengerFeeCatalog" WHERE port_id=?
                """, Integer.class, portId));
    }


    @Test void sharedTaxAndPortFeesUseEffectiveScopeAndDeduplicateEndpointCalls() throws Exception {
        var ops = actor(Role.OPERATIONS_MANAGER);
        var crm = actor(Role.CRUISE_MANAGER);
        var date = LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        var tax = new PassengerChargeCatalogService.TaxInput("QA_CATALOG_EXPIRY", "VN",
                "QA tax", "QA tax", new BigDecimal("0.10"), date.minusDays(1), date.plusDays(1), true,
                "QA source", "https://example.test/tax", "QA homogeneous fare exclusive of VAT");
        String taxJson = staffingJson.writeValueAsString(tax);
        mvc.perform(post("/tax-rates").header("Authorization", token(crm)).contentType("application/json")
                        .content(taxJson)).andExpect(status().isForbidden());
        mvc.perform(post("/tax-rates").header("Authorization", token(ops)).contentType("application/json")
                        .content(taxJson)).andExpect(status().isCreated());
        mvc.perform(get("/tax-rates").param("taxCode", "QA_CATALOG_EXPIRY")
                        .param("effectiveOn", date.plusDays(1).toString()).header("Authorization", token(ops)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());

        assertEquals(4, jdbc.queryForObject("""
                SELECT count(*) FROM "PortPassengerFeeCatalog" fee
                JOIN "Cruise" c ON c.departure_port_id=fee.port_id
                WHERE c.cruise_id=? AND fee.active AND fee.source_kind='INTERNAL_POLICY'
                """, Integer.class, cruiseId));
        var resolved = departureCharges.resolve(cruiseId);
        assertTrue(resolved.ready(), () -> resolved.blockers().toString());
        assertEquals(4, resolved.fees().size(), "Distinct mid-voyage same-port calls remain chargeable");
        assertEquals(0, new BigDecimal("176000").compareTo(resolved.totalFeePerPassenger()));

        jdbc.update("""
                UPDATE "CruiseStop" SET planned_arrival=?, disembarkation_planned_arrival=?
                WHERE cruise_stop_id=?
                """, Timestamp.from(departure), Timestamp.from(departure), stopId);
        var endpoint = departureCharges.resolve(cruiseId);
        assertTrue(endpoint.ready(), () -> endpoint.blockers().toString());
        assertEquals(2, endpoint.fees().size(), "Endpoint already represented in CruiseStop is counted once");
        assertEquals(0, new BigDecimal("88000").compareTo(endpoint.totalFeePerPassenger()));

        var departureFee = endpoint.fees().stream()
                .filter(line -> line.event() == PassengerChargeCatalogService.Event.DEPARTURE).findFirst().orElseThrow().tariff();
        var replacement = new PassengerChargeCatalogService.FeeInput(departureFee.data().portId(), "QA-PUBLISHED",
                "QA published", "QA published", PassengerChargeCatalogService.Traffic.DOMESTIC,
                PassengerChargeCatalogService.Passenger.CRUISE_PASSENGER, PassengerChargeCatalogService.Event.DEPARTURE,
                new BigDecimal("50000"), "VND", true, LocalDate.of(2029, 1, 1), null, true,
                "QA reference", "https://example.test/tariff", "QA applicable published fare",
                PassengerChargeCatalogService.SourceKind.PUBLISHED);
        mvc.perform(put("/port-passenger-fees/{id}", departureFee.id()).header("Authorization", token(ops))
                        .contentType("application/json").content(staffingJson.writeValueAsString(replacement)))
                .andExpect(status().isOk());
        var updated = departureCharges.resolve(cruiseId);
        assertTrue(updated.ready(), () -> updated.blockers().toString());
        assertEquals(2, updated.fees().size());
        assertEquals(0, new BigDecimal("94000").compareTo(updated.totalFeePerPassenger()));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM "PortPassengerFeeCatalog"
                WHERE port_fee_id=? AND amount=40000 AND effective_to=DATE '2029-01-01'
                """, Integer.class, departureFee.id()));

        UUID foreignPort = jdbc.queryForObject("""
                SELECT port_id FROM "Port" WHERE country_code='SG' ORDER BY port_code LIMIT 1
                """, UUID.class);
        jdbc.update("UPDATE \"Cruise\" SET return_port_id=? WHERE cruise_id=?", foreignPort, cruiseId);
        var foreignTax = new PassengerChargeCatalogService.TaxInput("VAT_CRUISE_INTL_FARE_EXCLUSIVE", "VN",
                "QA international tax", "QA international tax", BigDecimal.ZERO,
                date.minusDays(1), date.plusDays(1), true, "QA source", "https://example.test/international",
                "QA international fare policy");
        mvc.perform(post("/tax-rates").header("Authorization", token(ops)).contentType("application/json")
                        .content(staffingJson.writeValueAsString(foreignTax))).andExpect(status().isCreated());
        var international = departureCharges.resolve(cruiseId);
        assertTrue(international.ready(), () -> international.blockers().toString());
        assertEquals(PassengerChargeCatalogService.Traffic.INTERNATIONAL, international.trafficScope());
        assertEquals(2, international.fees().size());
        assertEquals(0, new BigDecimal("220000").compareTo(international.totalFeePerPassenger()));

    }

    @Test void newStaffingRequestsGoFromAsmToHrThenOnlyToSelectedShipManager() throws Exception {
        runAssignedStaffingWorkflow(false);
    }

    @Test void coordinatorReadsNightlyRoomPriceWithoutDeckMultiplier() throws Exception {
        var crm = actor(Role.CRUISE_MANAGER);
        staffingFixture(crm,actor(Role.SHIP_MANAGER),actor(Role.HR_MANAGER),true);
        jdbc.update("""
                UPDATE "Deck" SET price_multiplier=2 WHERE ship_id=?
                """,shipId);
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals",cruiseId)
                        .header("Authorization",token(crm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].cabinType").value("INTERIOR"))
                .andExpect(jsonPath("$.data[0].nights").value(2))
                .andExpect(jsonPath("$.data[0].proposedRoomAmountVnd").value(3000000));
        String route = "/cruise-plans/{id}/cabin-rate-proposals/INTERIOR";
        mvc.perform(put(route,cruiseId).header("Authorization",token(crm)).contentType("application/json")
                        .content("""
                             {"expectedRevision":0,"enteredRoomAmountVnd":3300000}
                             """))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("CABIN_RATE_REASON_REQUIRED"));
        String payload = """
                {"expectedRevision":0,"enteredRoomAmountVnd":3300000,"reason":"QA adjustment"}
                """;
        mvc.perform(put(route,cruiseId).header("Authorization",token(crm))
                        .contentType("application/json").content(payload))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].revision").value(1))
                .andExpect(jsonPath("$.data[0].enteredRoomAmountVnd").value(3300000));
        mvc.perform(put(route,cruiseId).header("Authorization",token(crm))
                        .contentType("application/json").content(payload))
                .andExpect(status().isConflict());
        var roomPrice = staffingJson.readTree(plans.planSnapshot(cruiseId)).path("roomPriceProposals").get(0);
        assertEquals(10, roomPrice.path("adjustment_percent").intValue());
        assertFalse(roomPrice.path("stale").asBoolean());
        assertFalse(staffingJson.readTree(plans.planSnapshot(cruiseId)).has("roomRatesV3"));
        var suite = new Cabin();
        suite.setShip(em.getReference(Ship.class, shipId));
        suite.setDeck(em.getReference(Deck.class, serviceDeck()));
        suite.setCabinNumber("102");
        suite.setCabinType(CabinType.SUITE);
        suite.setCapacity(2);
        suite.setStatus(CabinStatus.AVAILABLE);
        em.persist(suite);
        em.flush();
        jdbc.update("""
                INSERT INTO "StaffingRequest" (cruise_id,schedule_revision,requested_by,status,workflow_version,
                    ship_review_workflow,asm_program_workflow)
                VALUES (?,?,?,'PENDING_ASM','V3',true,true)
                """, cruiseId,revision(),crm.getUserId());
        jdbc.update("""
                UPDATE "Cruise" SET sale_currency='VND' WHERE cruise_id=?
                """, cruiseId);
        String snapshot = plans.planSnapshot(cruiseId);
        var rates = staffingJson.readTree(snapshot).path("roomRatesV3");
        assertEquals(2,rates.size());
        assertEquals("INTERIOR",rates.get(0).path("cabin_type").asText());
        assertEquals("PROPOSAL",rates.get(0).path("rate_source").asText());
        assertEquals(3300000,rates.get(0).path("room_amount_vnd").intValue());
        assertEquals("SUITE",rates.get(1).path("cabin_type").asText());
        assertEquals("REFERENCE",rates.get(1).path("rate_source").asText());
        assertEquals(10000000,rates.get(1).path("room_amount_vnd").intValue());
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id,status,revision,submitted_revision,submitted_by,submitted_at,snapshot)
                VALUES (?,'SUBMITTED',3,3,?,now(),?::jsonb)
                ON CONFLICT (cruise_id) DO UPDATE SET status='SUBMITTED',revision=3,submitted_revision=3,
                    submitted_by=excluded.submitted_by,submitted_at=excluded.submitted_at,snapshot=excluded.snapshot
                """, cruiseId,crm.getUserId(),snapshot);
        assertTrue(plans.approvedRoomRates(cruiseId).isEmpty());
        var ops = actor(Role.OPERATIONS_MANAGER);
        jdbc.update("""
                UPDATE "CruisePlanReview" SET status='APPROVED',revision=4,reviewed_at=now(),reviewed_by=? WHERE cruise_id=?
                """, ops.getUserId(),cruiseId);
        assertEquals(3,plans.approvedRoomRates(cruiseId).get(CabinType.INTERIOR).approvedRevision());
        jdbc.update("""
                UPDATE "CruisePlanReview" SET snapshot=snapshot-'roomRatesV3' WHERE cruise_id=?
                """, cruiseId);
        assertTrue(plans.approvedRoomRates(cruiseId).isEmpty());
        assertTrue(plans.isPlanApproved(cruiseId));
        jdbc.update("""
                UPDATE "CruisePlanReview" SET snapshot=?::jsonb WHERE cruise_id=?
                """, snapshot,cruiseId);
        jdbc.update("""
                UPDATE "CruisePlanReview" SET snapshot=jsonb_set(snapshot,'{cruise,ship_id}',to_jsonb(?::text))
                WHERE cruise_id=?
                """, UUID.randomUUID(),cruiseId);
        assertTrue(plans.approvedRoomRates(cruiseId).isEmpty());
        jdbc.update("""
                UPDATE "CruisePlanReview" SET snapshot=?::jsonb WHERE cruise_id=?
                """, snapshot,cruiseId);
        jdbc.update("""
                UPDATE "Itinerary" SET end_date=end_date+1 WHERE itinerary_id=?
                """,itineraryId);
        mvc.perform(get("/cruise-plans/{id}/cabin-rate-proposals",cruiseId).header("Authorization",token(crm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].stale").value(true));
        assertTrue(plans.get(cruiseId).planBlockers().contains("CABIN_RATE_PROPOSAL_STALE"));
        var pinned = plans.approvedRoomRates(cruiseId);
        assertEquals(3300000,pinned.get(CabinType.INTERIOR).roomAmountVnd().intValueExact());
        assertEquals(10000000,pinned.get(CabinType.SUITE).roomAmountVnd().intValueExact());

        var exactAmount = new BigDecimal("9007199254740993.00");
        String updateSnapshotAmount = """
                UPDATE "CruisePlanReview"
                SET snapshot = jsonb_set(snapshot, '{roomRatesV3,0,room_amount_vnd}', to_jsonb(?::numeric))
                WHERE cruise_id = ?
                """;
        jdbc.update(updateSnapshotAmount, exactAmount, cruiseId);
        assertEquals(0, exactAmount.compareTo(plans.approvedRoomRates(cruiseId)
                .get(CabinType.INTERIOR).roomAmountVnd()));
        jdbc.update(updateSnapshotAmount, exactAmount.add(new BigDecimal("0.01")), cruiseId);
        assertTrue(plans.approvedRoomRates(cruiseId).isEmpty());


    }

    @Test void assignedFinanceConfirmsInsuranceForCurrentProgram() throws Exception {
        var crm = actor(Role.CRUISE_MANAGER);
        var asm = actor(Role.ACTIVITY_SERVICE_MANAGER);
        var finance = actor(Role.FINANCE_OFFICER);
        var ship = actor(Role.SHIP_MANAGER);
        var ops = actor(Role.OPERATIONS_MANAGER);
        var hr = actor(Role.HR_MANAGER);
        staffingFixture(crm, ship, hr, true);
        var request = staffingHttp(post("/cruises/{id}/staffing-requests",cruiseId),crm,
                java.util.Map.of("scheduleRevision",revision(),"workflowVersion","V3","requirements",List.of(),
                        "managers",java.util.Map.of("financeOfficerId",finance.getUserId(),"shipManagerId",ship.getUserId(),
                                "operationsManagerId",ops.getUserId())));
        assertEquals("V3",request.path("workflowVersion").asText());
        assertEquals("PENDING_ASM",request.path("status").asText());
        UUID staffingId = UUID.fromString(request.path("id").asText());
        var pending = handoffs.inbox(asm).stream().filter(task -> cruiseId.equals(task.cruiseId())).findFirst().orElseThrow();
        var accepted = staffingHttp(put("/cruise-work/{id}/ASM",cruiseId),asm,
                java.util.Map.of("revision",pending.revision(),"action","ACCEPT"));
        UUID standardService = jdbc.queryForObject("""
                SELECT service_id FROM "Service" WHERE status='ACTIVE' AND price>0 ORDER BY service_id LIMIT 1
                """, UUID.class);
        UUID missingSupply = jdbc.queryForObject("""
                INSERT INTO "ServiceSchedule"(schedule_code,service_id,cruise_id,starts_at,ends_at,location,capacity)
                VALUES (?,?,?,?,?,'QA missing supply',5) RETURNING service_schedule_id
                """, UUID.class, "QA-"+UUID.randomUUID(),standardService,cruiseId,
                Timestamp.from(departure.plusSeconds(3600)),Timestamp.from(departure.plusSeconds(7200)));
        var programPrices = staffingJson.readTree(plans.planSnapshot(cruiseId)).path("programSalePricesV3");
        assertTrue(java.util.stream.StreamSupport.stream(programPrices.spliterator(), false)
                .anyMatch(rate -> missingSupply.toString().equals(rate.path("occurrence_id").asText())
                        && "SERVICE".equals(rate.path("kind").asText()) && rate.path("amount").decimalValue().signum()>0));
        jdbc.update("UPDATE \"Cruise\" SET sale_currency='VND' WHERE cruise_id=?", cruiseId);
        mvc.perform(put("/cruise-plans/{id}/service-schedules/{schedule}/sale-price", cruiseId, missingSupply)
                        .header("Authorization", token(asm)).header("If-Match", revision())
                        .contentType("application/json").content("""
                        {"amount":0,"reason":"Đã bao gồm trong chuyến"}
                        """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.amount").value(0));
        var adjustedPrices = staffingJson.readTree(plans.planSnapshot(cruiseId)).path("programSalePricesV3");
        assertTrue(java.util.stream.StreamSupport.stream(adjustedPrices.spliterator(), false)
                .anyMatch(rate -> missingSupply.toString().equals(rate.path("occurrence_id").asText())
                        && rate.path("amount").decimalValue().signum() == 0
                        && !rate.path("adjustment_reason").asText().isBlank()));
        mvc.perform(put("/cruise-work/{id}/ASM",cruiseId).header("Authorization",token(asm))
                        .contentType("application/json").content(staffingJson.writeValueAsBytes(java.util.Map.of(
                                "revision",accepted.path("revision").asLong(),"action","COMPLETE","response","QA supply guard"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.issues[*].code",org.hamcrest.Matchers.hasItem("V3_PROGRAM_SUPPLY_REQUIRED")));
        jdbc.update("""
                UPDATE "ServiceSchedule" SET status='CANCELLED' WHERE service_schedule_id=?
                """,missingSupply);
        staffingHttp(put("/cruise-work/{id}/ASM",cruiseId),asm,
                java.util.Map.of("revision",accepted.path("revision").asLong(),"action","COMPLETE","response","QA program complete"));
        assertEquals("PENDING_FINANCE",staffing.detail(staffingId,crm).status());
        assertTrue(staffing.inbox(hr).stream().noneMatch(task -> task.id().equals(staffingId)));
        UUID supplier = jdbc.queryForObject("""
                SELECT supplier_id FROM "Supplier" WHERE supplier_name='Synthetic provider'
                ORDER BY created_at DESC LIMIT 1
                """, UUID.class);
        jdbc.update("""
                INSERT INTO "SupplierCapability" (supplier_id,capability) VALUES (?,'INSURANCE')
                """, supplier);
        String route = "/cruise-plans/{id}/insurance";
        mvc.perform(get(route, cruiseId).header("Authorization", token(actor(Role.FINANCE_OFFICER))))
                .andExpect(status().isForbidden());
        var before = mvc.perform(get(route, cruiseId).header("Authorization", token(finance)))
                .andExpect(status().isOk()).andReturn().getResponse();
        String fingerprint = staffingJson.readTree(before.getContentAsByteArray()).path("data").path("programFingerprint").asText();
        var input = java.util.Map.ofEntries(
                java.util.Map.entry("expectedFingerprint", fingerprint), java.util.Map.entry("expectedRevision", 0),
                java.util.Map.entry("supplierId", supplier), java.util.Map.entry("riskLevel", "LOW"),
                java.util.Map.entry("assessmentNote", "QA assessment"), java.util.Map.entry("premiumPerPersonDayVnd", 100),
                java.util.Map.entry("sumInsuredVnd", 10000), java.util.Map.entry("validFrom", "2030-01-01T00:00:00Z"),
                java.util.Map.entry("validTo", "2030-12-31T00:00:00Z"), java.util.Map.entry("policyReference", "QA policy"),
                java.util.Map.entry("coverageTerms", "QA coverage"), java.util.Map.entry("exclusions", "QA exclusions"));
        var confirmed = staffingHttp(put(route + "/baseline", cruiseId), finance, input);
        assertTrue(confirmed.path("current").asBoolean());
        assertEquals("PENDING_SHIP_REVIEW",staffing.detail(staffingId,crm).status());
        assertTrue(staffing.inbox(ship).stream().anyMatch(task -> task.id().equals(staffingId)));
        assertTrue(staffing.inbox(actor(Role.SHIP_MANAGER)).stream().noneMatch(task -> task.id().equals(staffingId)));
        assertNull(jdbc.queryForObject("""
                SELECT hr_submitted_by FROM "StaffingRequest" WHERE request_id=?
                """,UUID.class,staffingId));
        mvc.perform(put(route + "/baseline", cruiseId).header("Authorization", token(finance))
                        .contentType("application/json").content(staffingJson.writeValueAsBytes(input)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSURANCE_PROGRAM_STALE"));
        var shipTask = staffing.detail(staffingId,ship);
        String shipPlanRoute = "/cruises/staffing-requests/{id}/ship-plan";
        var layout = staffingHttp(put(shipPlanRoute,staffingId),ship,
                new ShipPlanInput(shipTask.revision(),List.of(),List.of()));
        assertEquals(shipTask.revision()+1,layout.path("request").path("revision").asLong());
        shipTask = staffing.detail(staffingId,ship);
        var returned = staffingHttpAction(shipTask,"SHIP_RETURN_FINANCE","QA review evidence",ship);
        assertEquals("PENDING_FINANCE",returned.status());
        var updatedInput = new java.util.HashMap<>(input);
        updatedInput.put("expectedRevision",1);
        var revised = staffingHttp(put(route + "/baseline",cruiseId),finance,updatedInput);
        assertEquals(2,revised.path("revision").asInt());
        assertEquals("PENDING_SHIP_REVIEW",staffing.detail(staffingId,crm).status());
        var checked = staffingHttpAction(staffing.detail(staffingId, ship), "SHIP_CHECKED", null, ship);
        assertEquals("SHIP_REVIEWED", checked.status());
        staffing.confirmForPlanSubmission(cruiseId, crm.getUserId(), true);
        assertEquals("PLANNER_CONFIRMED", staffing.detail(staffingId, crm).status());
        var unassignedOps = actor(Role.OPERATIONS_MANAGER);
        assertCode("STAFFING_OPS_SCOPE_FORBIDDEN",
                () -> staffing.approveForPlanReview(cruiseId, unassignedOps.getUserId(), "QA unauthorized"));
        assertEquals(staffingId, staffing.approveForPlanReview(cruiseId, ops.getUserId(), "QA authorized"));
        assertEquals("OPS_APPROVED", staffing.detail(staffingId, crm).status());


    }

    @Test void coordinatorPinsPublishedRegulationVersionsForCruise() throws Exception {
        var ops = actor(Role.OPERATIONS_MANAGER);
        String crm = coordinatorToken();
        var draft = staffingHttp(post("/regulation-documents"), ops, java.util.Map.of(
                "documentCode", "QA-" + UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT),
                "titleVi", "QA policy", "scope", "ALL", "contentVi", "# QA policy", "effectiveFrom", "2026-01-01"));
        String id = draft.path("id").asText();
        mvc.perform(post("/regulation-documents/{id}/publish", id).header("Authorization", token(ops))
                        .header("If-Match", draft.path("revision").asText()))
                .andExpect(status().isOk());
        String route = "/cruise-plans/{id}/regulation-documents";
        mvc.perform(put(route, cruiseId).header("Authorization", crm).header("If-Match", "0")
                        .contentType("application/json").content("{\"content\":\"# Private draft\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.privateRevision").value(1));
        mvc.perform(get(route, cruiseId).header("Authorization", crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.documents[*].id",
                        org.hamcrest.Matchers.hasItem(id)));
    }

    @Test void opsClassifiesExternalSupplierForV3() throws Exception {
        var ops = actor(Role.OPERATIONS_MANAGER);
        var asm = actor(Role.ACTIVITY_SERVICE_MANAGER);
        UUID supplier = jdbc.queryForObject("""
                SELECT supplier_id FROM "Supplier" WHERE supplier_name='Synthetic provider'
                ORDER BY created_at DESC LIMIT 1
                """, UUID.class);
        String body = """
                {"engagementType":"LONG_TERM","capabilities":["HOUSEKEEPING_CREW","ONBOARD_SERVICE","ONBOARD_ACTIVITY","SHORE_TOUR"]}
                """;
        mvc.perform(put("/suppliers/{id}/classification", supplier).header("Authorization", token(asm))
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(put("/suppliers/{id}/classification", supplier).header("Authorization", token(ops))
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.engagementType").value("LONG_TERM"));
        mvc.perform(get("/suppliers/classifications").header("Authorization", token(asm))
                        .param("capability", "HOUSEKEEPING_CREW").param("engagementType", "LONG_TERM"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].supplierId").value(supplier.toString()));
        String roster = "/suppliers/{id}/workforce";
        var member = staffingHttp(post(roster, supplier), ops, java.util.Map.of(
                "memberCode", "QA-01", "fullName", "QA member", "positionCode", "HOUSEKEEPER",
                "status", "PENDING", "expectedRevision", 0));
        assertEquals("PENDING", member.path("status").asText());
        String memberId = member.path("memberId").asText();
        mvc.perform(get(roster, supplier).header("Authorization", token(asm)))
                .andExpect(status().isForbidden());
        String edit = """
                {"memberCode":"QA-01","fullName":"QA member","positionCode":"HOUSEKEEPER",
                 "status":"ACTIVE","expectedRevision":1}
                """;
        mvc.perform(put(roster + "/{memberId}", supplier, memberId).header("Authorization", token(ops))
                        .contentType("application/json").content(edit))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(put(roster + "/{memberId}", supplier, memberId).header("Authorization", token(ops))
                        .contentType("application/json").content(edit))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_REVISION"));
        mvc.perform(get(roster, supplier).param("status", "ACTIVE").header("Authorization", token(ops)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].memberId").value(memberId));
        String contracts = "/suppliers/{id}/contracts";
        var draft = staffingHttp(post(contracts, supplier), ops, java.util.Map.of(
                "code", "QA-V3", "engagementType", "LONG_TERM",
                "validFrom", "2029-01-01", "validTo", "2030-12-31", "terms", "QA draft"));
        assertEquals("DRAFT", draft.path("status").asText());
        var contractId = UUID.fromString(draft.path("contractId").asText());
        String offerings = contracts + "/{contractId}/offerings";
        var offering = staffingHttp(post(offerings, supplier, contractId), ops, java.util.Map.of(
                "code", "HOUSEKEEPING", "workforcePosition", "HOUSEKEEPER", "unit", "DAY", "unitCost", 900000,
                "currency", "VND", "costComponent", "ALL_IN"));
        assertEquals("ALL_IN", offering.path("costComponent").asText());
        mvc.perform(get(offerings, supplier, contractId).header("Authorization", token(ops)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].code").value("HOUSEKEEPING"));
        mvc.perform(get(contracts, supplier).header("Authorization", token(ops)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].code").value("QA-V3"));

        UUID service = jdbc.queryForObject("""
                SELECT service_id FROM "Service" WHERE status='ACTIVE' ORDER BY service_id LIMIT 1
                """, UUID.class);
        var onboard = staffingHttp(post(offerings, supplier, contractId), ops, java.util.Map.of(
                "code", "SERVICE", "serviceId", service, "unit", "DAY", "unitCost", 500000,
                "currency", "VND", "costComponent", "ALL_IN"));
        var activityOffer = staffingHttp(post(offerings, supplier, contractId), ops, java.util.Map.of(
                "code", "ACTIVITY", "activityId", sourceActivity, "unit", "SESSION", "unitCost", 200000,
                "currency", "VND", "costComponent", "ALL_IN"));
        var shoreOffer = staffingHttp(post(offerings, supplier, contractId), ops, java.util.Map.of(
                "code", "SHORE", "excursionId", sourceExcursion, "unit", "PERSON", "unitCost", 150000,
                "currency", "VND", "costComponent", "ALL_IN"));
        String activation = contracts + "/{contractId}/activate";
        String evidence = """
                {"signedOn":"2026-01-01","documentRef":"QA-only evidence"}
                """;
        mvc.perform(post(activation, supplier, contractId).header("Authorization", token(asm))
                        .contentType("application/json").content(evidence))
                .andExpect(status().isForbidden());
        var active = staffingHttp(post(activation, supplier, contractId), ops, staffingJson.readTree(evidence));
        assertEquals("ACTIVE", active.path("status").asText());
        UUID terminal = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "PosTerminal" (terminal_id,ship_id,area_object_id,terminal_code,terminal_name,secret_hash,permissions)
                VALUES (?,?,?,?,'QA station POS','unused',ARRAY['SERVICE_READ'])
                """, terminal, shipId, serviceAreaId, "QA-" + terminal);
        jdbc.update("""
                INSERT INTO "PosTerminalArea" (terminal_id,area_object_id,enabled) VALUES (?,?,true)
                ON CONFLICT DO NOTHING
                """, terminal, serviceAreaId);
        String stations = offerings + "/{offeringId}/stations";
        String onboardId = onboard.path("offeringId").asText();
        var input = java.util.Map.of("areaId", serviceAreaId, "terminalId", terminal, "expectedRevision", 0);
        var station = staffingHttp(put(stations + "/{shipId}", supplier, contractId, onboardId, shipId), ops, input);
        assertTrue(station.path("placementReady").asBoolean());
        mvc.perform(put(stations + "/{shipId}", supplier, contractId, onboardId, shipId)
                        .header("Authorization", token(ops)).contentType("application/json")
                        .content(staffingJson.writeValueAsString(input)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_REVISION"));
        jdbc.update("UPDATE \"PosTerminal\" SET enabled=false WHERE terminal_id=?", terminal);
        mvc.perform(get(stations, supplier, contractId, onboardId).header("Authorization", token(ops)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].placementReady").value(false));
        jdbc.update("""
                UPDATE "PosTerminal" SET enabled=true WHERE terminal_id=?
                """, terminal);
        var crm = actor(Role.CRUISE_MANAGER);
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff" (cruise_id,work_group,requested_by,assignee_id,request_text,status)
                VALUES (?,'ASM',?,?,'QA supply','IN_PROGRESS')
                """, cruiseId, crm.getUserId(), asm.getUserId());
        UUID schedule = jdbc.queryForObject("""
                INSERT INTO "ServiceSchedule" (schedule_code,service_id,cruise_id,starts_at,ends_at,location,capacity)
                VALUES (?,?,?,?,?,'QA service schedule',10) RETURNING service_schedule_id
                """, UUID.class, "QA-" + UUID.randomUUID(), service, cruiseId,
                Timestamp.from(departure.plusSeconds(3600)), Timestamp.from(departure.plusSeconds(7200)));
        String supply = "/cruise-plans/{id}/service-supply";
        mvc.perform(get(supply + "/{scheduleId}/options", cruiseId, schedule).header("Authorization", token(asm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].offeringId").value(onboardId));
        var picked = staffingHttp(post(supply + "/{scheduleId}", cruiseId, schedule), asm,
                java.util.Map.of("offeringId", onboardId, "quantity", 2));
        assertEquals(station.path("stationId").asText(), picked.path("stationId").asText());
        assertEquals("DRAFT", picked.path("status").asText());
        mvc.perform(delete(supply + "/{scheduleId}", cruiseId, schedule).header("Authorization", token(asm)))
                .andExpect(status().isNoContent());
        mvc.perform(get(supply, cruiseId).header("Authorization", token(asm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].status").value("CANCELLED"));
        UUID activity = jdbc.queryForObject("""
                INSERT INTO "OnboardActivity" (onboard_activity_id,activity_code,activity_name,cruise_id,
                    source_activity_id,start_time,end_time,status,created_at,updated_at)
                VALUES (gen_random_uuid(),?,'QA activity occurrence',?,?,?,?,'PLANNED',now(),now())
                RETURNING onboard_activity_id
                """, UUID.class, "QA-" + UUID.randomUUID(), cruiseId, sourceActivity,
                Timestamp.from(departure.plusSeconds(3600)), Timestamp.from(departure.plusSeconds(7200)));
        UUID excursion = jdbc.queryForObject("""
                INSERT INTO "ShoreExcursion" (shore_excursion_id,excursion_code,excursion_name,cruise_stop_id,
                    source_excursion_id,supplier_id,destination_id,start_time,planned_return_time,meeting_point,
                    status,created_at,updated_at)
                VALUES (gen_random_uuid(),?,'QA tour occurrence',?,?,?,?,?,?,'QA pier','PLANNED',now(),now())
                RETURNING shore_excursion_id
                """, UUID.class, "QA-" + UUID.randomUUID(), stopId, sourceExcursion, supplier, destinationId,
                Timestamp.from(arrival.plusSeconds(60)), Timestamp.from(arrival.plusSeconds(600)));
        String programsRoute = supply + "/programs/{kind}/{programId}";
        mvc.perform(get(programsRoute + "/options", cruiseId, "SHORE", excursion).header("Authorization", token(asm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].offeringId").value(shoreOffer.path("offeringId").asText()));
        var pickedShore = staffingHttp(post(programsRoute, cruiseId, "SHORE", excursion), asm, java.util.Map.of(
                "offeringId", shoreOffer.path("offeringId").asText(), "quantity", 2));
        assertEquals(excursion.toString(), pickedShore.path("excursionId").asText());
        var pickedActivity = staffingHttp(post(programsRoute, cruiseId, "ACTIVITY", activity), asm, java.util.Map.of(
                "offeringId", activityOffer.path("offeringId").asText(), "quantity", 1));
        assertEquals(activity.toString(), pickedActivity.path("activityId").asText());
        mvc.perform(delete(programsRoute, cruiseId, "ACTIVITY", activity).header("Authorization", token(asm)))
                .andExpect(status().isNoContent());
        String workforce = "/cruise-plans/{id}/supplier-workforce";
        String crmToken = coordinatorToken();
        mvc.perform(get("/cruises/{id}/preparation/supply-costs",cruiseId)
                        .header("Authorization",crmToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.totals[0].component").value("ALL_IN"))
                .andExpect(jsonPath("$.data.totals[0].amount").value(300000));
        String workforceBody = staffingJson.writeValueAsString(java.util.Map.of(
                "offeringId", offering.path("offeringId").asText(), "duty", "HOUSEKEEPING", "memberIds", List.of(memberId)));
        var crewResponse = mvc.perform(post(workforce, cruiseId).header("Authorization", crmToken)
                        .contentType("application/json").content(workforceBody))
                .andExpect(status().isCreated()).andReturn().getResponse();
        String assignmentId = staffingJson.readTree(crewResponse.getContentAsByteArray()).path("data").path("assignmentId").asText();
        mvc.perform(post(workforce, cruiseId).header("Authorization", crmToken)
                        .contentType("application/json").content(workforceBody))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CRUISE_WORKFORCE_OVERLAP"));
        mvc.perform(delete(workforce + "/{assignmentId}", cruiseId, assignmentId).header("Authorization", crmToken))
                .andExpect(status().isNoContent());
        String renewal = contracts + "/{contractId}/renew";
        var next = staffingHttp(post(renewal, supplier, contractId), ops, java.util.Map.of(
                "engagementType", "SHORT_TERM", "validFrom", "2031-01-01",
                "validTo", "2031-12-31", "terms", "QA renewal"));
        assertEquals(2, next.path("version").asInt());
        assertEquals("DRAFT", next.path("status").asText());
        assertEquals(contractId.toString(), next.path("previousContractId").asText());
        mvc.perform(post(activation, supplier, next.path("contractId").asText()).header("Authorization", token(ops))
                        .contentType("application/json").content(evidence))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SUPPLIER_CONTRACT_NOT_READY"));

    }

    @Test void coordinatorSavesForecastAssumptionsAndReadsEconomics() throws Exception {
        String crm = coordinatorToken();
        jdbc.update("""
                UPDATE "Cruise" SET expected_passenger_count=20, planned_scope='DOMESTIC',
                    sale_currency='VND' WHERE cruise_id=?
                """, cruiseId);
        String route = "/cruises/{id}/preparation/economics-assumption";
        mvc.perform(get(route, cruiseId).header("Authorization", crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(0));
        String body = """
                {"expectedRevision":0,"minimumOperationalPassengers":5,"forecastNetFareVnd":200,
                 "forecastAncillaryNetVnd":0,"assumptionNote":"QA forecast"}
                """;
        mvc.perform(put(route, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        mvc.perform(put(route, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_REVISION"));
        String forecast = "/cruises/{id}/preparation/economics-forecast";
        mvc.perform(get(forecast, cruiseId).header("Authorization", crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("INCOMPLETE"));
        String cost = "/cruises/{id}/preparation/cost-lines";
        String fixed = """
                {"expectedRevision":0,"category":"SHIP","description":"QA ship","unit":"TRIP",
                 "basis":"FIXED","quantity":1,"unitCost":900,"estimateBasis":"QA estimate"}
                """;
        var result = mvc.perform(put(cost, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content(fixed))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1))
                .andReturn().getResponse();
        String key = staffingJson.readTree(result.getContentAsByteArray()).path("data").path("lineKey").asText();
        String update = """
                {"lineKey":"%s","expectedRevision":1,"category":"SHIP","description":"QA ship","unit":"TRIP",
                 "basis":"FIXED","quantity":1,"unitCost":1000,"estimateBasis":"QA estimate",
                 "changeReason":"QA revision"}
                """.formatted(key);
        mvc.perform(put(cost, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content(update))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(put(cost, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content(update))
                .andExpect(status().isConflict());
        mvc.perform(put(cost, cruiseId).header("Authorization", crm).contentType("application/json").content("""
                {"expectedRevision":0,"category":"SUPPLY","description":"QA materials","unit":"PERSON",
                 "basis":"VARIABLE","quantity":20,"unitCost":50,"estimateBasis":"QA estimate"}
                """)).andExpect(status().isOk());
        mvc.perform(get(cost, cruiseId).header("Authorization", crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(get(forecast, cruiseId).header("Authorization", crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("COMPLETE"))
                .andExpect(jsonPath("$.data.projectedCostVnd").value(2000))
                .andExpect(jsonPath("$.data.breakEvenPassengers").value(7));
    }

    @Test void approvedDomesticFareRunsThroughAssignedDossierHttpWorkflow() throws Exception {
        runAssignedStaffingWorkflow(true);
    }

    private void runAssignedStaffingWorkflow(boolean submitCompleteDossier) throws Exception {
        var crm = actor(Role.CRUISE_MANAGER);
        var asm = actor(Role.ACTIVITY_SERVICE_MANAGER);
        var hr = actor(Role.HR_MANAGER);
        var vesselCreator = actor(Role.SHIP_MANAGER);
        var selected = actor(Role.SHIP_MANAGER);
        var ops = actor(Role.OPERATIONS_MANAGER);
        var otherOps = actor(Role.OPERATIONS_MANAGER);
        var captain = actor(Role.ONBOARD_STAFF);
        staffingFixture(crm, vesselCreator, hr, true);
        if (submitCompleteDossier) {
            var windows = plans.get(cruiseId).windows();
            staffingHttp(put("/cruise-plans/{id}/windows", cruiseId), crm,
                    new CruiseMainflowService.Windows(windows.expectedRevision(), Instant.now().minusSeconds(3600),
                            windows.bookingClosesAt(), windows.guidanceOpensAt(), windows.guidanceClosesAt()));
        }
        jdbc.update("""
                INSERT INTO "Employee" (user_id, employee_code, full_name, department, position,
                    captain_profile_verified, status, created_by)
                VALUES (?, ?, 'QA Captain', 'Hàng hải', 'Thuyền trưởng', true, 'ACTIVE', ?)
                """, captain.getUserId(), "CAPTAIN-" + UUID.randomUUID(), hr.getUserId());
        var worker = actor(Role.ONBOARD_STAFF);
        UUID service = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,
                    requires_schedule,requires_staff,created_at,updated_at)
                VALUES (?,?,'QA staffing service','FOOD','ACTIVE',true,true,now(),now())
                """, service, "QA-" + service);
        jdbc.update("""
                INSERT INTO "ServiceSchedule" (schedule_code,service_id,cruise_id,starts_at,ends_at,location,capacity)
                VALUES (?,?,?,?,?,'Fixture location',10)
                """, "QA-" + service, service, cruiseId, Timestamp.from(arrival), Timestamp.from(arrival.plusSeconds(900)));
        var created = staffingHttp(post("/cruises/{id}/staffing-requests", cruiseId), crm,
                new CreateRequest(revision(), List.of()));
        var request = staffing.detail(UUID.fromString(created.path("id").asText()), crm);
        assertTrue(request.hrBeforeShip());
        var pending = handoffs.inbox(asm).stream().filter(task -> cruiseId.equals(task.cruiseId())).findFirst().orElseThrow();
        staffingHttp(put("/cruise-work/{id}/ASM", cruiseId), asm,
                java.util.Map.of("action", "ACCEPT", "revision", pending.revision()));
        if (submitCompleteDossier) prepareCommercialDossier(crm, asm);
        var task = handoffs.inbox(asm).stream().filter(item -> cruiseId.equals(item.cruiseId())).findFirst().orElseThrow();
        staffingHttp(put("/cruise-work/{id}/ASM", cruiseId), asm,
                java.util.Map.of("action", "COMPLETE", "revision", task.revision(), "response", "QA program complete"));
        var hrTask = staffing.inbox(hr).stream().filter(item -> request.id().equals(item.id())).findFirst().orElseThrow();
        assertEquals("SENT_TO_HR", hrTask.status());
        assertFalse(hrTask.shipPlanStale());
        assertTrue(staffing.inbox(vesselCreator).stream().noneMatch(item -> request.id().equals(item.id())));
        for (var member : List.of(selected, ops, captain)) {
            var input = new CruiseStaffRequest();
            input.setUserId(member.getUserId());
            input.setRoleInCruise(member == selected ? "SHIP_MANAGER" : member == ops ? "OPERATIONS_MANAGER" : "CAPTAIN");
            staffingHttp(post("/cruise/{id}/staff", cruiseId), hr, input);
        }
        assertCode("STAFFING_REVISION_CONFLICT", () -> staffing.transition(request.id(), "HR_SUBMITTED",
                new ReviewRequest(hrTask.revision() - 1, null), hr));
        var candidates = mvc.perform(get("/cruise/{id}/staff/candidates", cruiseId)
                        .param("kind", "SERVICE").param("resourceId", service.toString())
                        .header("Authorization", token(hr)))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertTrue(java.util.stream.StreamSupport.stream(
                        staffingJson.readTree(candidates.getContentAsByteArray()).path("data").spliterator(), false)
                .anyMatch(option -> worker.getUserId().toString().equals(option.path("userId").asText())
                        && "AVAILABLE".equals(option.path("status").asText())));
        staffingHttp(put("/cruises/staffing-requests/{id}/service-assignments/{service}/{user}",
                request.id(), service, worker.getUserId()), hr, new NeedAssignmentInput(hrTask.revision(), true));
        var assigned = staffing.detail(request.id(), hr);
        assertNull(assigned.serviceNeeds().getFirst().areaId());
        assertEquals(List.of(worker.getUserId()), assigned.serviceNeeds().getFirst().assignedUserIds());
        var reviewed = staffingHttpAction(assigned, "HR_SUBMITTED", null, hr);
        assertEquals("PENDING_SHIP_REVIEW", reviewed.status());
        assertTrue(staffing.inbox(selected).stream().anyMatch(item -> request.id().equals(item.id())));
        assertTrue(staffing.inbox(vesselCreator).stream().noneMatch(item -> request.id().equals(item.id())));
        assertCode("STAFFING_READ_FORBIDDEN", () -> staffing.detail(request.id(), vesselCreator));
        assertCode("STAFFING_RETURN_REASON_REQUIRED", () -> staffing.transition(request.id(), "SHIP_RETURN_HR",
                new ReviewRequest(reviewed.revision(), null), selected));
        assertEquals(reviewed.revision(), staffing.detail(request.id(), selected).revision());
        var returned = staffingHttpAction(reviewed, "SHIP_RETURN_HR", "QA verify roster", selected);
        assertEquals("SENT_TO_HR", returned.status());
        assertEquals(List.of(worker.getUserId()), returned.serviceNeeds().getFirst().assignedUserIds());
        var resubmitted = staffingHttpAction(returned, "HR_SUBMITTED", null, hr);
        jdbc.update("""
                INSERT INTO "DeckServiceAssignment" (assignment_id,deck_id,service_id,created_at)
                VALUES (gen_random_uuid(),?,?,now())
                """, serviceDeck(), service);
        jdbc.update("""
                INSERT INTO "AreaServiceAssignment" (assignment_id,area_object_id,service_id,inherit_permissions)
                VALUES (gen_random_uuid(),?,?,true)
                """, serviceAreaId, service);
        var unplaced = staffingHttp(post("/ships/{id}/pos-terminals", shipId), ops, java.util.Map.of(
                "code", "QA-" + UUID.randomUUID(), "name", "QA terminal",
                "permissions", List.of("SERVICE_READ"), "enabled", true)).path("terminal");
        var terminal = UUID.fromString(unplaced.path("terminalId").asText());
        assertEquals("UNASSIGNED", unplaced.path("placementStatus").asText());
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy" (service_id,permissions) VALUES (?,ARRAY['SERVICE_READ'])
                ON CONFLICT (service_id) DO UPDATE SET permissions=excluded.permissions
                """, service);
        String workflow = "/cruises/staffing-requests/{id}";
        var plan = staffingHttp(put(workflow + "/ship-plan", request.id()), selected,
                new ShipPlanInput(resubmitted.revision(), List.of(serviceAreaId), List.of()));
        var position = staffingHttp(put(workflow + "/area-pos/{area}", request.id(), serviceAreaId), selected,
                new AreaPosInput(terminal, plan.path("request").path("revision").asLong()));
        assertTrue(java.util.stream.StreamSupport.stream(position.path("terminalOptions").spliterator(), false)
                .anyMatch(option -> terminal.toString().equals(option.path("terminalId").asText())
                        && "ASSIGNED".equals(option.path("placementStatus").asText())));
        staffingHttp(put(workflow + "/service-placements/{service}", request.id(), service), selected,
                new ServicePlacementInput(serviceAreaId, terminal, position.path("request").path("revision").asLong()));
        var checked = staffingHttpAction(staffing.detail(request.id(), selected), "SHIP_CHECKED", null, selected);
        assertEquals(serviceAreaId, checked.serviceNeeds().getFirst().areaId());
        assertEquals(List.of(worker.getUserId()), checked.serviceNeeds().getFirst().assignedUserIds());
        assertEquals("SHIP_REVIEWED", checked.status());
        mvc.perform(get(workflow + "/review-details", request.id()).header("Authorization", token(ops)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/cruises/{id}/staffing-requests", cruiseId)
                        .header("Authorization", token(actor(Role.CRUISE_MANAGER))))
                .andExpect(status().isForbidden());
        var overview = mvc.perform(get("/cruises/{id}/staffing-requests", cruiseId)
                        .header("Authorization", token(crm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.request.status").value("SHIP_REVIEWED"))
                .andExpect(jsonPath("$.data.departmentProgress").isArray())
                .andReturn().getResponse().getContentAsString();
        var summary = mvc.perform(get(workflow, request.id()).header("Authorization", token(crm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeAreaIds").isEmpty())
                .andExpect(jsonPath("$.data.needs").isEmpty())
                .andExpect(jsonPath("$.data.serviceNeeds").isEmpty())
                .andReturn().getResponse().getContentAsString();
        for (UUID protectedId : List.of(worker.getUserId(), serviceAreaId, terminal)) {
            assertFalse(overview.contains(protectedId.toString()));
            assertFalse(summary.contains(protectedId.toString()));
        }
        for (String route : List.of(workflow + "/review-details", workflow + "/resource-health")) {
            mvc.perform(get(route, request.id()).header("Authorization", token(crm)))
                    .andExpect(status().isForbidden());
        }
        for (String route : List.of("/cruise/{id}/service-locations", "/cruise/{id}/staff",
                "/cruise/{id}/staff/work-plan")) {
            mvc.perform(get(route, cruiseId).header("Authorization", token(crm)))
                    .andExpect(status().isForbidden());
        }
        var returnedToShip = staffingHttpAction(checked, "CRM_RETURN_SHIP", "QA check service placement", crm);
        assertEquals("PENDING_SHIP_REVIEW", returnedToShip.status());
        var checkedAgain = staffingHttpAction(returnedToShip, "SHIP_CHECKED", null, selected);
        assertEquals("SHIP_REVIEWED", checkedAgain.status());
        var crmReturned = staffingHttpAction(checkedAgain, "CRM_RETURN_HR", "QA confirm staffing", crm);
        assertEquals("SENT_TO_HR", crmReturned.status());
        assertTrue(crmReturned.serviceNeeds().isEmpty());
        assertEquals(List.of(worker.getUserId()),
                staffing.detail(request.id(), hr).serviceNeeds().getFirst().assignedUserIds());
        var hrResubmitted = staffingHttpAction(crmReturned, "HR_SUBMITTED", null, hr);
        assertEquals("SHIP_REVIEWED", staffingHttpAction(hrResubmitted, "SHIP_CHECKED", null, selected).status());

        if (submitCompleteDossier) {
            var approved = submitCommercialDossier(crm, ops, otherOps);
            assertEquals("APPROVED", approved.path("planStatus").asText());
            assertEquals("OPS_APPROVED", staffing.detail(request.id(), ops).status());
            openDomesticSaleAndCheckQuote(ops);
            return;
        }

        var dossier = plans.get(cruiseId);
        String decision = staffingJson.writeValueAsString(
                new CruiseMainflowService.Action(dossier.revision(), null, dossier.fingerprint()));
        mvc.perform(post("/cruise-plans/{id}/submit", cruiseId).header("Authorization", token(crm))
                        .contentType("application/json").content(decision))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details.blockers", Matchers.hasItem("FARE_PLAN_SELECTION_REQUIRED")));
        mvc.perform(post("/cruise-plans/{id}/approve", cruiseId).header("Authorization", token(otherOps))
                        .contentType("application/json").content(decision))
                .andExpect(status().isForbidden());

        staffing.confirmForPlanSubmission(cruiseId, crm.getUserId(), true);
        staffing.returnForPlanRevision(cruiseId, ops.getUserId(), "QA review dossier");
        assertEquals("SHIP_REVIEWED", staffing.detail(request.id(), crm).status());
        staffing.confirmForPlanSubmission(cruiseId, crm.getUserId(), true);
        assertEquals("PLANNER_CONFIRMED", staffing.detail(request.id(), crm).status());
        // Model the received dossier only for read-scope assertions. The submit endpoint above
        // separately checks that an incomplete commercial fixture cannot be submitted.
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id,status,submitted_at,submitted_by,snapshot)
                VALUES (?, 'SUBMITTED', now(), ?, jsonb_build_object('activity', jsonb_build_object('area_object_id', ?::text)))
                """, cruiseId, crm.getUserId(), serviceAreaId.toString());
        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", token(crm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.submittedSnapshot.activity.area_object_id").doesNotExist());
        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", token(otherOps)))
                .andExpect(status().isForbidden());
        var opsReview = mvc.perform(get(workflow + "/review-details", request.id())
                        .header("Authorization", token(ops)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (UUID visibleId : List.of(worker.getUserId(), serviceAreaId, terminal)) {
            assertTrue(opsReview.contains(visibleId.toString()));
        }
        mvc.perform(get(workflow + "/review-details", request.id()).header("Authorization", token(otherOps)))
                .andExpect(status().isForbidden());
        for (String route : List.of("/cruise/{id}/service-locations", "/cruise/{id}/staff",
                "/cruise/{id}/staff/work-plan")) {
            mvc.perform(get(route, cruiseId).header("Authorization", token(ops))).andExpect(status().isOk());
            mvc.perform(get(route, cruiseId).header("Authorization", token(otherOps))).andExpect(status().isForbidden());
        }
        mvc.perform(post("/cruise/{id}/staff", cruiseId).header("Authorization", token(ops))
                        .contentType("application/json").content(staffingJson.writeValueAsString(
                                java.util.Map.of("userId", worker.getUserId(), "roleInCruise", "ONBOARD_STAFF"))))
                .andExpect(status().isForbidden());
        mvc.perform(put(workflow + "/area-pos/{area}", request.id(), serviceAreaId)
                        .header("Authorization", token(ops)).contentType("application/json")
                        .content(staffingJson.writeValueAsString(new AreaPosInput(terminal, hrResubmitted.revision()))))
                .andExpect(status().isForbidden());
        assertCode("STAFFING_OPS_SCOPE_FORBIDDEN",
                () -> staffing.approveForPlanReview(cruiseId, otherOps.getUserId(), null));
        staffing.approveForPlanReview(cruiseId, ops.getUserId(), null);
        assertEquals("OPS_APPROVED", staffing.detail(request.id(), ops).status());
        assertEquals(4, staffingNotifications(selected.getUserId()));
        assertEquals(0, staffingNotifications(vesselCreator.getUserId()));
        assertEquals(2, staffingNotifications(ops.getUserId()));
        assertEquals(0, staffingNotifications(otherOps.getUserId()));
    }

    private void prepareCommercialDossier(CasmsPrincipal crm, CasmsPrincipal asm) throws Exception {
        em.clear();
        var cruise = em.find(Cruise.class, cruiseId);
        cruise.setPlannedScope("DOMESTIC");
        cruise.setSaleCurrency("VND");
        var portFacts = com.casms.ship.dto.PortFacts.capture(cruise.getDeparturePort());
        var itinerary = em.find(Itinerary.class, itineraryId);
        itinerary.setDeparturePortFacts(portFacts);
        itinerary.setReturnPortFacts(portFacts);
        em.find(CruiseStop.class, stopId).setPortFacts(portFacts);
        em.flush();
        String terms = "/cruise-plans/{id}/commercial-terms/sale";
        mvc.perform(get(terms, cruiseId).header("Authorization", token(crm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("READY"));
        var version = staffingHttp(post("/cruise-package-templates/with-version"), asm, java.util.Map.of(
                "code", "QA-" + UUID.randomUUID(),
                "version", java.util.Map.of("expectedTemplateRevision", 0, "name", "QA domestic fare",
                        "sourceShipId", shipId, "cabinTypes", List.of("INTERIOR"), "benefits", List.of())));
        UUID versionId = UUID.fromString(version.path("version").path("id").asText());
        var published = staffingHttp(post("/cruise-package-templates/versions/{id}/publish", versionId), asm,
                java.util.Map.of("expectedRevision", version.path("version").path("revision").asLong()));
        var category = published.path("logicalCategoryReferences").get(0);
        String offerPath = "/cruise/{id}/cruise-package-offers";
        var salesWindow = plans.get(cruiseId).windows();
        var offer = staffingHttp(post(offerPath, cruiseId), asm, java.util.Map.of(
                "templateVersionId", versionId, "logicalCategory", category.path("name").asText(),
                "logicalCategoryId", category.path("id").asText(), "proposedCabinType", "INTERIOR",
                "salesStart", salesWindow.bookingOpensAt().toString(),
                "salesEnd", salesWindow.bookingClosesAt().toString()));
        UUID offerId = UUID.fromString(offer.path("offer").path("id").asText());
        var priced = staffingHttp(post(offerPath + "/{offer}/prices", cruiseId, offerId), asm,
                java.util.Map.of("expectedOfferRevision", offer.path("offer").path("revision").asLong(), "amount", 1000000));
        UUID priceId = UUID.fromString(priced.path("currentPreparationPriceRevisionId").asText());
        assertEquals("READY", priced.path("prices").get(0).path("status").asText());

        String selectionPath = "/cruise-plans/{id}/cruise-packages";
        var selection = mvc.perform(get(selectionPath, cruiseId).header("Authorization", token(crm)))
                .andExpect(status().isOk()).andReturn().getResponse();
        long selectionRevision = staffingJson.readTree(selection.getContentAsByteArray()).path("data").path("selectionRevision").asLong();
        staffingHttp(put(selectionPath, cruiseId), crm, new CruisePlanPackageSelectionService.Write(selectionRevision,
                List.of(new CruisePlanPackageSelectionService.Choice(offerId, priceId))));

    }

    private com.fasterxml.jackson.databind.JsonNode submitCommercialDossier(
            CasmsPrincipal crm, CasmsPrincipal ops, CasmsPrincipal otherOps) throws Exception {
        var submitted = staffingHttp(post("/cruise-plans/{id}/submit", cruiseId), crm, dossierAction(crm));
        assertEquals("SUBMITTED", submitted.path("planStatus").asText());
        String decisionPath = "/cruise-plans/{id}/approve";
        var decision = dossierAction(ops);
        mvc.perform(post(decisionPath, cruiseId).header("Authorization", token(otherOps))
                        .contentType("application/json").content(staffingJson.writeValueAsBytes(decision)))
                .andExpect(status().isForbidden());
        return staffingHttp(post(decisionPath, cruiseId), ops, decision);
    }

    private void openDomesticSaleAndCheckQuote(CasmsPrincipal ops) throws Exception {
        String termsRoute = "/cruise-plans/{id}/commercial-terms/sale";
        var termsResponse = mvc.perform(get(termsRoute, cruiseId).header("Authorization", token(ops)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andReturn().getResponse();
        var catalog = staffingJson.readTree(termsResponse.getContentAsByteArray()).path("data").path("catalog");
        BigDecimal portFees = new BigDecimal(catalog.path("totalFeePerPassenger").asText());
        assertEquals(0, new BigDecimal("176000").compareTo(portFees));
        staffingHttp(post("/cruise-plans/{id}/ready", cruiseId), ops, dossierAction(ops));

        var selectionResponse = mvc.perform(get("/cruise-plans/{id}/cruise-packages", cruiseId)
                        .header("Authorization", token(ops)))
                .andExpect(status().isOk()).andReturn().getResponse();
        var selected = staffingJson.readTree(selectionResponse.getContentAsByteArray()).path("data").path("selections").get(0);
        var offer = selected.path("offerId").asText();
        var price = selected.path("priceRevisionId").asText();
        var saleResponse = mvc.perform(get("/cruise/{id}/sale-readiness", cruiseId)
                        .param("saleScope", "WHOLE_CRUISE").param("selectedCruisePackageOfferIds", offer)
                        .header("Authorization", token(ops)))
                .andExpect(status().isOk()).andReturn().getResponse();
        var sale = staffingJson.readTree(saleResponse.getContentAsByteArray()).path("data");
        assertTrue(sale.path("ready").asBoolean(), sale::toPrettyString);
        var opened = staffingHttp(post("/cruise/{id}/open-sale", cruiseId), ops, java.util.Map.of(
                "expectedRevision", sale.path("cruiseRevision").asLong(), "saleScope", "WHOLE_CRUISE",
                "farePackageOfferIds", List.of(offer), "fingerprint", sale.path("fingerprint").asText(),
                "eventIdentity", UUID.randomUUID().toString()));

        assertEquals("VND", opened.path("saleCurrency").asText());
        var customer = createUser(Role.PASSENGER);
        customer.setEmail("qa-passenger@example.test");
        em.flush();
        var passenger = new CasmsPrincipal(customer, roles);
        var quote = staffingHttp(post("/booking/quotes"), passenger, java.util.Map.of(
                "cruiseId", cruiseId, "currency", "VND", "paymentPlan", "FULL",
                "passengers", List.of(java.util.Map.of("farePackageOfferId", offer,
                        "farePackagePriceRevisionId", price, "cabinSelectionMode", "CATEGORY_HOLD", "cabinGroupKey", "G1"))));
        assertEquals(0, new BigDecimal("1000000").compareTo(new BigDecimal(quote.path("subtotalAmount").asText())));
        assertEquals(0, new BigDecimal("100000").compareTo(new BigDecimal(quote.path("taxesAmount").asText())));
        assertEquals(0, portFees.compareTo(new BigDecimal(quote.path("portFeesAmount").asText())));
        assertEquals(0, new BigDecimal("1276000").compareTo(new BigDecimal(quote.path("totalAmount").asText())));

        var booking = staffingHttp(post("/booking").header("Idempotency-Key", UUID.randomUUID().toString()),
                passenger, java.util.Map.of(
                        "cruiseId", cruiseId, "quoteId", quote.path("quoteId").asText(),
                        "currency", "VND", "paymentPlan", "FULL",
                        "passengers", List.of(java.util.Map.of("fullName", "QA Domestic Passenger", "email", "qa-passenger@example.test",
                                "farePackageOfferId", offer, "farePackagePriceRevisionId", price,
                                "cabinSelectionMode", "CATEGORY_HOLD", "cabinGroupKey", "G1"))));
        String bookingId = booking.path("bookingId").asText();
        staffingHttp(post("/booking/{id}/contract/accept", bookingId), passenger, java.util.Map.of());
        var finance = actor(Role.FINANCE_OFFICER);
        var payment = staffingHttp(post("/payment/process"), finance, java.util.Map.of(
                "bookingId", bookingId, "requestedAmount", quote.path("totalAmount").decimalValue(),
                "paymentMethod", "Cash", "idempotencyKey", UUID.randomUUID().toString()));
        staffingHttp(post("/payment/{id}/confirm", payment.path("paymentId").asText()), finance,
                java.util.Map.of("confirmedAmount", quote.path("totalAmount").decimalValue(),
                        "processorReference", "QA-CASH-" + UUID.randomUUID()));
        var before = readDomesticBooking(bookingId, passenger);
        assertEquals("Confirmed", before.path("bookingStatus").asText());
        assertEquals(0, new BigDecimal("1276000").compareTo(before.path("agreedFareAmount").decimalValue()));
        var departureFee = departureCharges.resolve(cruiseId).fees().stream()
                .filter(line -> line.event() == PassengerChargeCatalogService.Event.DEPARTURE)
                .findFirst().orElseThrow().tariff();
        var replacement = new PassengerChargeCatalogService.FeeInput(departureFee.data().portId(),
                "QA-INTERNAL", "QA internal", "QA internal", PassengerChargeCatalogService.Traffic.DOMESTIC,
                PassengerChargeCatalogService.Passenger.CRUISE_PASSENGER, PassengerChargeCatalogService.Event.DEPARTURE,
                new BigDecimal("50000"), "VND", true, LocalDate.of(2029, 1, 1), null, true,
                "QA internal policy", null, "QA tariff replacement",
                PassengerChargeCatalogService.SourceKind.INTERNAL_POLICY);
        staffingHttp(put("/port-passenger-fees/{id}", departureFee.id()), ops, replacement);
        assertTrue(departureCharges.resolve(cruiseId).totalFeePerPassenger().compareTo(portFees) > 0);
        assertEquals(before, readDomesticBooking(bookingId, passenger));
        var frozen = mvc.perform(get(termsRoute, cruiseId).header("Authorization", token(ops)))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals(catalog, staffingJson.readTree(frozen.getContentAsByteArray()).path("data").path("catalog"));
    }

    private com.fasterxml.jackson.databind.JsonNode readDomesticBooking(String id, CasmsPrincipal passenger)
            throws Exception {
        var response = mvc.perform(get("/booking/{id}", id).header("Authorization", token(passenger)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return staffingJson.readTree(response.getContentAsByteArray()).path("data");
    }

    private CruiseMainflowService.Action dossierAction(CasmsPrincipal role) throws Exception {
        var response = mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", token(role)))
                .andExpect(status().isOk()).andReturn().getResponse();
        var dossier = staffingJson.readTree(response.getContentAsByteArray()).path("data");
        var revisions = new java.util.LinkedHashMap<String, Long>();
        for (var section : preparation.getPreparationDashboard(cruiseId).getSections()) {
            revisions.put(section.getSectionCode(), section.getRevision());
        }
        return new CruiseMainflowService.Action(dossier.path("revision").asLong(), null,
                dossier.path("fingerprint").asText(null), "QA commercial dossier evidence", revisions);
    }

    @Autowired com.fasterxml.jackson.databind.ObjectMapper staffingJson;

    private com.fasterxml.jackson.databind.JsonNode staffingHttp(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            CasmsPrincipal actor, Object body) throws Exception {
        var response = mvc.perform(request.header("Authorization", token(actor))
                        .contentType("application/json").content(staffingJson.writeValueAsString(body)))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse();
        return staffingJson.readTree(response.getContentAsByteArray()).path("data");
    }

    private Snapshot staffingHttpAction(Snapshot current, String action, String comment, CasmsPrincipal actor)
            throws Exception {
        var result = staffingHttp(post("/cruises/staffing-requests/{id}/{action}", current.id(), action),
                actor, new ReviewRequest(current.revision(), comment));
        return staffingJson.treeToValue(result, Snapshot.class);
    }

    private int staffingNotifications(UUID userId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM "Notification" WHERE recipient_user_id=? AND notification_type='STAFFING_WORKFLOW'
                """, Integer.class, userId);
    }

    @Test void operationsMayConfigureDraftWindowsWithCurrentRevision() throws Exception {
        String crm = coordinatorToken();
        String ops = token(actor(Role.OPERATIONS_MANAGER));
        UUID serviceId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,
                    requires_schedule,duration_minutes,capacity,created_at,updated_at)
                VALUES (?,?,'QA OPS window','FOOD','ACTIVE',true,60,3,now(),now())
                """, serviceId, "QA-" + serviceId);
        String body = """
                {"serviceId":"%s","startsAt":"%s","endsAt":"%s","requiredStaffCount":1}
                """.formatted(serviceId, departure.plusSeconds(3600), departure.plusSeconds(7200));
        String route = "/cruise-plans/{cruiseId}/operational-windows";
        long revisionBefore = revision();

        mvc.perform(post(route, cruiseId).header("Authorization", crm).header("If-Match", revisionBefore)
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(route, cruiseId).header("Authorization", ops).header("If-Match", revisionBefore)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());
        assertEquals(revisionBefore + 1, revision());
        UUID id = jdbc.queryForObject("""
                SELECT operational_window_id FROM "CruiseServiceOperationalWindow"
                WHERE cruise_id=? AND service_id=?
                """, UUID.class, cruiseId, serviceId);
        mvc.perform(put(route + "/{id}", cruiseId, id).header("Authorization", ops)
                        .header("If-Match", revisionBefore).contentType("application/json").content(body))
                .andExpect(status().isConflict());
        mvc.perform(delete(route + "/{id}", cruiseId, id).header("Authorization", ops)
                        .header("If-Match", revision()))
                .andExpect(status().isOk());
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseServiceOperationalWindow" WHERE operational_window_id=?
                """, Long.class, id));
    }

    @Test void fixedServiceSlotsGenerateDraftAndReuseStoredIds() {
        UUID serviceId = UUID.randomUUID();
        UUID windowId = UUID.randomUUID();
        Instant startsAt = departure.plusSeconds(3600);
        Instant endsAt = startsAt.plusSeconds(14 * 3600);
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,
                    requires_schedule,duration_minutes,capacity,created_at,updated_at)
                VALUES (?,?,'QA fixed slots','FOOD','ACTIVE',true,60,3,now(),now())
                """, serviceId, "QA-" + serviceId);
        jdbc.update("""
                INSERT INTO "CruiseServiceOperationalWindow"
                    (operational_window_id,cruise_id,service_id,starts_at,ends_at)
                VALUES (?,?,?,?,?)
                """, windowId, cruiseId, serviceId, Timestamp.from(startsAt), Timestamp.from(endsAt));

        assertEquals(14, fixedSlots.preview(cruiseId, windowId).size());
        assertTrue(fixedSlots.list(cruiseId, windowId).isEmpty());
        var generated = fixedSlots.generate(cruiseId, windowId, "QA room");
        assertEquals(14, generated.size());
        assertEquals(42L, generated.stream().mapToLong(slot -> slot.remaining()).sum());
        assertTrue(generated.stream().allMatch(slot -> "DRAFT".equals(slot.status()) && !slot.available()));
        assertEquals(generated, fixedSlots.generate(cruiseId, windowId, "QA room"));
        assertEquals(generated, fixedSlots.list(cruiseId, windowId));
        assertEquals(14L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceSchedule" WHERE operational_window_id=?
                """, Long.class, windowId));
        assertCode("FIXED_SLOT_NOT_BOOKABLE",
                () -> fixedSlots.setOpen(cruiseId, windowId, generated.getFirst().id(), true));
    }

    @Test void independentServicesCanOpenTogetherWhileSharedPlacementIsProtected() {
        var owner = actor(Role.CRUISE_MANAGER);
        UUID request = UUID.randomUUID();
        UUID otherArea = area(em.find(ShipModelObject.class, serviceAreaId).getShipModel(),
                em.getReference(Deck.class, serviceDeck()), "Independent service space");
        em.flush();
        jdbc.update("""
                UPDATE "ShipModelObject" SET area_usage='SERVICE' WHERE ship_model_object_id=?
                """, otherArea);
        em.flush();
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id,cruise_id,schedule_revision,requested_by)
                VALUES (?,?,?,?)
                """, request, cruiseId, revision(), owner.getUserId());
        for (UUID areaId : List.of(serviceAreaId, otherArea)) {
            UUID terminal = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO "PosTerminal" (terminal_id,ship_id,area_object_id,terminal_code,terminal_name,secret_hash)
                    VALUES (?,?,?,?,'QA terminal','unused')
                    """, terminal, shipId, areaId, "QA-" + terminal);
            jdbc.update("""
                    INSERT INTO "StaffingActiveArea" (request_id,area_id,terminal_id) VALUES (?,?,?)
                    """, request, areaId, terminal);
        }
        var start = departure.plusSeconds(3600);
        var first = poolFixture(request, serviceAreaId, start, 60, 2);
        var independent = poolFixture(request, otherArea, start, 90, 3);
        var shared = poolFixture(request, serviceAreaId, start.plusSeconds(1800), 30, 2);
        jdbc.update("UPDATE \"Cruise\" SET status='PUBLISHED' WHERE cruise_id=?", cruiseId);
        em.flush();
        em.clear();

        assertEquals(2, fixedSlots.setOpen(cruiseId, first.windowId(), first.slotId(), true).capacity());
        em.flush();
        assertEquals(3, fixedSlots.setOpen(cruiseId, independent.windowId(), independent.slotId(), true).capacity());
        em.flush();
        assertCode("FIXED_SLOT_SHARED_CAPACITY",
                () -> fixedSlots.setOpen(cruiseId, shared.windowId(), shared.slotId(), true));
    }

    private record PoolFixture(UUID serviceId, UUID windowId, UUID slotId) {}

    private PoolFixture poolFixture(UUID staffingRequest, UUID placementArea, Instant start, int minutes, int capacity) {
        UUID service = UUID.randomUUID(), window = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,
                    requires_schedule,duration_minutes,capacity,price,currency_code,unit_code,can_buy_pre_cruise,
                    created_at,updated_at)
                VALUES (?,?,'QA pool service','FOOD','ACTIVE',true,?,?,0,'VND','SESSION',true,now(),now())
                """, service, "QA-" + service, minutes, capacity);
        jdbc.update("""
                INSERT INTO "DeckServiceAssignment" (assignment_id,deck_id,service_id,created_at)
                VALUES (gen_random_uuid(),?,?,now())
                """, serviceDeck(), service);
        jdbc.update("""
                INSERT INTO "AreaServiceAssignment" (assignment_id,area_object_id,service_id,inherit_permissions)
                VALUES (gen_random_uuid(),?,?,true)
                """, placementArea, service);
        jdbc.update("""
                INSERT INTO "StaffingServicePlacement" (request_id,service_id,area_id)
                VALUES (?,?,?)
                """, staffingRequest, service, placementArea);
        jdbc.update("""
                INSERT INTO "CruiseServiceOperationalWindow"
                    (operational_window_id,cruise_id,service_id,starts_at,ends_at)
                VALUES (?,?,?,?,?)
                """, window, cruiseId, service, Timestamp.from(start),
                Timestamp.from(start.plusSeconds(minutes * 60L)));
        var slot = fixedSlots.generate(cruiseId, window, "QA common pool").getFirst();
        return new PoolFixture(service, window, slot.id());
    }

    @Test void concurrentFixedSlotBookingsAndRescheduleNeverExceedCapacity() throws Exception {
        var fixture = openFixedSlotFixture();
        UUID serviceId = fixture.serviceId();
        UUID firstSlot = fixture.firstSlot();
        UUID secondSlot = fixture.secondSlot();
        Instant start = fixture.start();
        UUID otherService = UUID.randomUUID();
        assertFalse(slotRepository.hasOverlappingSharedResource(cruiseId, otherService,
                start.plusSeconds(60), start.plusSeconds(120), true));
        assertFalse(slotRepository.hasOverlappingSharedResource(cruiseId, otherService,
                start.plusSeconds(7200), start.plusSeconds(10800), true));
        var firstBuyer = fixedSlotBuyer();
        var secondBuyer = fixedSlotBuyer();
        em.flush();
        UUID grant = seedFixedSlotEntitlement(firstBuyer, serviceId);
        TestTransaction.flagForCommit();
        TestTransaction.end();

        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        UUID firstRequest;
        UUID secondRequest;
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstResult = executor.submit(() -> raceForSlot(firstBuyer, serviceId, firstSlot, ready, go));
            var secondResult = executor.submit(() -> raceForSlot(secondBuyer, serviceId, firstSlot, ready, go));
            try {
                assertTrue(ready.await(15, TimeUnit.SECONDS));
            } finally {
                go.countDown();
            }
            firstRequest = firstResult.get(60, TimeUnit.SECONDS);
            secondRequest = secondResult.get(60, TimeUnit.SECONDS);
        }
        assertTrue((firstRequest == null) != (secondRequest == null), "One transaction must get the last seat");
        assertEquals(1L, reservedQuantity(firstSlot));
        assertEquals(0L, reservedQuantity(secondSlot));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceRequest" WHERE service_id=?
                """, Long.class, serviceId));

        UUID winnerRequest = firstRequest != null ? firstRequest : secondRequest;
        var winner = firstRequest != null ? firstBuyer : secondBuyer;
        var other = firstRequest != null ? secondBuyer : firstBuyer;
        String moveKey = UUID.randomUUID().toString();
        var moved = serviceRequests.reschedule(winnerRequest, winner.userId(), firstSlot, secondSlot, 1, moveKey);
        assertEquals(moved, serviceRequests.reschedule(winnerRequest, winner.userId(), firstSlot, secondSlot, 1, moveKey));
        assertCode("IDEMPOTENCY_CONFLICT",
                () -> serviceRequests.reschedule(winnerRequest, winner.userId(), firstSlot, secondSlot, 2, moveKey));
        assertEquals(0L, reservedQuantity(firstSlot));
        assertEquals(1L, reservedQuantity(secondSlot));

        serviceRequests.create(other.userId(), serviceId, other.bookingPassengerId(), firstSlot, 1, null,
                UUID.randomUUID().toString());
        assertCode("SERVICE_SCHEDULE_FULL",
                () -> serviceRequests.reschedule(winnerRequest, winner.userId(), secondSlot, firstSlot, 1,
                        UUID.randomUUID().toString()));
        assertEquals(secondSlot, jdbc.queryForObject("""
                SELECT service_schedule_id FROM "ServiceRequest" WHERE service_request_id=?
                """, UUID.class, winnerRequest));
        assertEquals(1L, reservedQuantity(firstSlot));
        assertEquals(1L, reservedQuantity(secondSlot));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceRequest"
                WHERE service_id=? AND fare_benefit_snapshot_id=?
                  AND status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')
                """, Long.class, serviceId, grant));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceRequest" WHERE service_id=? AND fare_benefit_snapshot_id IS NULL
                """, Long.class, serviceId));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceUsage" WHERE fare_benefit_snapshot_id=?
                """, Long.class, grant));
    }

    @Test void regenerationKeepsBookedSlotAndReplacesUnbookedFutureSlots() {
        var fixture = openFixedSlotFixture();
        em.clear();
        var buyer = fixedSlotBuyer();
        em.flush();
        UUID reserved = reserveFixedSlot(buyer, fixture.serviceId(), fixture.firstSlot());
        em.flush();
        UUID windowId = jdbc.queryForObject("""
                SELECT operational_window_id FROM "ServiceSchedule" WHERE service_schedule_id=?
                """, UUID.class, fixture.firstSlot());
        jdbc.update("""
                UPDATE "Service" SET duration_minutes=30 WHERE service_id=?
                """, fixture.serviceId());
        em.clear();

        var regenerated = fixedSlots.generate(cruiseId, windowId, "QA room", true);
        assertEquals(3, regenerated.size());
        assertEquals(fixture.firstSlot(), regenerated.getFirst().id());
        assertEquals(fixture.start().plusSeconds(3600), regenerated.getFirst().endsAt());
        assertEquals(1L, regenerated.getFirst().reserved());
        assertTrue(regenerated.subList(1, 3).stream()
                .allMatch(slot -> "DRAFT".equals(slot.status()) && !fixture.secondSlot().equals(slot.id())));
        assertEquals(regenerated, fixedSlots.generate(cruiseId, windowId, "QA room", true));
        assertEquals(fixture.firstSlot(), jdbc.queryForObject("""
                SELECT service_schedule_id FROM "ServiceRequest" WHERE service_request_id=?
                """, UUID.class, reserved));
    }

    @Test void cancellingAndRejectingReleaseGrantAndCompletionConsumesOnce() {
        var fixture = openFixedSlotFixture();
        var packageBuyer = fixedSlotBuyer();
        var staff = actor(Role.ONBOARD_STAFF);
        em.flush();
        UUID grant = seedFixedSlotEntitlement(packageBuyer, fixture.serviceId());
        TestTransaction.flagForCommit();
        TestTransaction.end();

        UUID first = reserveFixedSlot(packageBuyer, fixture.serviceId(), fixture.firstSlot());
        assertEquals(1L, reservedQuantity(fixture.firstSlot()));
        assertCode("ENTITLEMENT_EXHAUSTED",
                () -> reserveFixedSlot(packageBuyer, fixture.serviceId(), fixture.secondSlot()));
        assertEquals(0L, reservedQuantity(fixture.secondSlot()));

        serviceRequests.transitionFromRequestApi(first, packageBuyer.userId(), false, "cancel", null, null);
        assertEquals(0L, reservedQuantity(fixture.firstSlot()));
        UUID second = reserveFixedSlot(packageBuyer, fixture.serviceId(), fixture.firstSlot());
        serviceRequests.transitionFromRequestApi(second, staff.getUserId(), true, "reject", null, null);
        assertEquals(0L, reservedQuantity(fixture.firstSlot()));

        UUID third = reserveFixedSlot(packageBuyer, fixture.serviceId(), fixture.secondSlot());
        assertEquals(grant, jdbc.queryForObject("""
                SELECT fare_benefit_snapshot_id FROM "ServiceRequest" WHERE service_request_id=?
                """, UUID.class, third));
        assertEquals(List.of("CANCELLED", "REJECTED", "REQUESTED"), jdbc.queryForList("""
                SELECT status::text FROM "ServiceRequest" WHERE fare_benefit_snapshot_id=?
                ORDER BY request_time, service_request_id
                """, String.class, grant));
        assertEquals(1L, reservedQuantity(fixture.secondSlot()));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceUsage" WHERE fare_benefit_snapshot_id=?
                """, Long.class, grant));

        // Simulate the cruise and the reserved slot reaching their operational time.
        Instant runtime = Instant.now();
        jdbc.update("""
                UPDATE "Cruise" SET status='IN_PROGRESS', departure_datetime=? WHERE cruise_id=?
                """, Timestamp.from(runtime.minusSeconds(3600)), cruiseId);
        jdbc.update("""
                UPDATE "ServiceSchedule" SET starts_at=?, ends_at=? WHERE service_schedule_id=?
                """, Timestamp.from(runtime.minusSeconds(1800)), Timestamp.from(runtime.plusSeconds(1800)),
                fixture.secondSlot());

        serviceRequests.transition(third, staff.getUserId(), "assign");
        serviceRequests.transition(third, staff.getUserId(), "accept");
        serviceRequests.transition(third, staff.getUserId(), "start");
        assertEquals("COMPLETED", serviceRequests.transitionFromRequestApi(
                third, staff.getUserId(), true, "complete", 1, "SESSION").getStatus().name());
        assertEquals("COMPLETED", serviceRequests.transitionFromRequestApi(
                third, staff.getUserId(), true, "complete", 1, "SESSION").getStatus().name());

        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceUsage" WHERE fare_benefit_snapshot_id=?
                      AND service_request_id=? AND quantity=1 AND unit_code_snapshot='SESSION'
                """, Long.class, grant, third));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "ServiceUsage" WHERE fare_benefit_snapshot_id=?
                """, Long.class, grant));
    }

    private UUID reserveFixedSlot(FixedSlotBuyer buyer, UUID serviceId, UUID slotId) {
        return serviceRequests.create(buyer.userId(), serviceId, buyer.bookingPassengerId(), slotId,
                1, null, UUID.randomUUID().toString()).getServiceRequestId();
    }

    private record OpenFixedSlotFixture(UUID serviceId, UUID firstSlot, UUID secondSlot, Instant start) {}

    private OpenFixedSlotFixture openFixedSlotFixture() {
        UUID serviceId = UUID.randomUUID();
        UUID windowId = UUID.randomUUID();
        Instant start = departure.plusSeconds(3600);
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,
                    requires_schedule,duration_minutes,capacity,price,currency_code,unit_code,created_at,updated_at)
                VALUES (?,?,'QA fixed slot race','FOOD','ACTIVE',true,60,1,0,'VND','SESSION',now(),now())
                """, serviceId, "QA-" + serviceId);
        jdbc.update("""
                INSERT INTO "CruiseServiceOperationalWindow"
                    (operational_window_id,cruise_id,service_id,starts_at,ends_at)
                VALUES (?,?,?,?,?)
                """, windowId, cruiseId, serviceId, Timestamp.from(start), Timestamp.from(start.plusSeconds(7200)));
        jdbc.update("""
                INSERT INTO "DeckServiceAssignment" (assignment_id,deck_id,service_id,created_at)
                SELECT gen_random_uuid(), deck_id, ?, now() FROM "Deck" WHERE ship_id=?
                """, serviceId, shipId);
        var slots = fixedSlots.generate(cruiseId, windowId, "QA race room");
        assertEquals(2, slots.size());
        UUID firstSlot = slots.getFirst().id();
        UUID secondSlot = slots.getLast().id();
        em.flush();
        // Seed open inventory directly so this test isolates the passenger transaction.
        jdbc.update("""
                UPDATE "Cruise" SET status='PUBLISHED' WHERE cruise_id=?
                """, cruiseId);
        jdbc.update("""
                UPDATE "ServiceSchedule" SET status='OPEN' WHERE operational_window_id=?
                """, windowId);
        return new OpenFixedSlotFixture(serviceId, firstSlot, secondSlot, start);
    }

    private UUID seedFixedSlotEntitlement(FixedSlotBuyer buyer, UUID serviceId) {
        UUID template = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        UUID offer = UUID.randomUUID();
        UUID price = UUID.randomUUID();
        UUID benefit = UUID.randomUUID();
        UUID grant = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "FarePackageTemplate" (template_id,template_code,created_by,created_at)
                VALUES (?,?,?,now())
                """, template, "QA-" + template, buyer.userId());
        jdbc.update("""
                INSERT INTO "FarePackageTemplateVersion"
                    (template_version_id,template_id,version_number,name,logical_categories,status,created_at)
                VALUES (?,?,1,'QA package','[]','PUBLISHED',now())
                """, version, template);
        jdbc.update("""
                INSERT INTO "DepartureFarePackage" (offer_id,cruise_id,template_version_id,ship_id,
                    logical_category,proposed_cabin_type,sales_start,sales_end,status,created_at,created_by)
                VALUES (?,?,?,?,'QA','OCEAN_VIEW',now(),?,'PUBLISHED',now(),?)
                """, offer, cruiseId, version, shipId, Timestamp.from(departure), buyer.userId());
        jdbc.update("""
                INSERT INTO "DepartureFarePackagePrice" (price_revision_id,offer_id,template_version_id,
                    revision_number,offer_commercial_revision,amount,currency_code,price_unit,status,
                    created_by,created_at)
                VALUES (?,?,?,1,0,0,'VND','PERSON','DRAFT',?,now())
                """, price, offer, version, buyer.userId());
        jdbc.update("""
                INSERT INTO "FarePackageBenefit" (benefit_id,template_version_id,inclusion,service_id,
                    quantity_limit,eligibility,usage_unit,usage_policy,service_unit_code,requires_reservation)
                VALUES (?,?,'LIMITED_INCLUDED',?,1,'QA','SERVICE_UNIT','LIMITED','SESSION',true)
                """, benefit, version, serviceId);
        jdbc.update("""
                UPDATE "BookingPassenger" SET fare_offer_id=?, fare_price_revision_id=?, fare_template_version_id=?,
                    fare_cabin_category='QA', fare_selection_payload='{}'::jsonb, cabin_group_key='qa',
                    cabin_selection_mode='CATEGORY_HOLD' WHERE booking_passenger_id=?
                """, offer, price, version, buyer.bookingPassengerId());
        jdbc.update("""
                INSERT INTO "BookingFareSnapshot" (booking_passenger_id,booking_id,offer_id,template_version_id,
                    price_revision_id,ship_id,logical_category,cabin_type,amount,currency_code,price_unit,
                    template_name,purchased_at)
                SELECT booking_passenger_id,booking_id,?,?,?,?, 'QA','OCEAN_VIEW',0,'VND','PERSON','QA package',now()
                FROM "BookingPassenger" WHERE booking_passenger_id=?
                """, offer, version, price, shipId, buyer.bookingPassengerId());
        jdbc.update("""
                INSERT INTO "BookingFareBenefitSnapshot" (snapshot_benefit_id,booking_passenger_id,
                    source_benefit_id,inclusion,service_id,quantity_limit,eligibility,resource_name,
                    occurrence_bindings,usage_unit,usage_policy,service_unit_code,requires_reservation,
                    entitlement_granted_at)
                VALUES (?,?,?,'LIMITED_INCLUDED',?,1,'QA','QA service','[]','SERVICE_UNIT','LIMITED','SESSION',true,now())
                """, grant, buyer.bookingPassengerId(), benefit, serviceId);
        return grant;
    }

    private record FixedSlotBuyer(UUID userId, UUID bookingPassengerId) {}

    private FixedSlotBuyer fixedSlotBuyer() {
        var user = new User();
        user.setUsername("slot-race-" + UUID.randomUUID());
        user.setPasswordHash("not-used");
        user.setStatus(UserStatus.ACTIVE);
        em.persist(user);

        var passenger = new Passenger();
        passenger.setUser(user);
        passenger.setFullName("QA fixed slot passenger");
        em.persist(passenger);

        var booking = new Booking();
        booking.setCruise(em.getReference(Cruise.class, cruiseId));
        booking.setBookedByUser(user);
        booking.setBookingReference("slot-race-" + UUID.randomUUID());
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setAgreedFareAmount(BigDecimal.ZERO);
        booking.setRequiredDepositAmount(BigDecimal.ZERO);
        booking.setCurrency("VND");
        em.persist(booking);

        var bookingPassenger = new BookingPassenger();
        bookingPassenger.setBooking(booking);
        bookingPassenger.setPassenger(passenger);
        bookingPassenger.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        em.persist(bookingPassenger);
        return new FixedSlotBuyer(user.getUserId(), bookingPassenger.getBookingPassengerId());
    }

    private UUID raceForSlot(FixedSlotBuyer buyer, UUID serviceId, UUID slotId,
            CountDownLatch ready, CountDownLatch go) throws InterruptedException {
        ready.countDown();
        assertTrue(go.await(15, TimeUnit.SECONDS));
        try {
            return serviceRequests.create(buyer.userId(), serviceId, buyer.bookingPassengerId(), slotId, 1,
                    null, UUID.randomUUID().toString()).getServiceRequestId();
        } catch (IllegalStateException e) {
            assertEquals("Requested quantity exceeds remaining schedule capacity", e.getMessage());
            return null;
        }
    }

    private long reservedQuantity(UUID slotId) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(quantity),0) FROM "ServiceRequest"
                WHERE service_schedule_id=? AND status IN ('REQUESTED','ACCEPTED','IN_PROGRESS')
                """, Long.class, slotId);
    }

    @Test void activitySelectionUsesOnlyTheEffectiveReadyModel() throws Exception {
        String crm = coordinatorToken();
        var readyArea = em.find(ShipModelObject.class, areaId);
        UUID readyModel = readyArea.getShipModel().getShipModelId();
        var draft = new ShipModel();
        draft.setShip(em.getReference(Ship.class, shipId));
        draft.setVersion("new-draft");
        draft.setFileUri("/draft.glb");
        draft.setFileFormat("glb");
        em.persist(draft);
        UUID draftArea = area(draft, readyArea.getDeck(), "New activity space");
        em.flush();
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='ACTIVITY_SPACE' WHERE ship_model_object_id=?", draftArea);
        assertEquals(serviceDeck(), policy.requireActivityArea(areaId, cruiseId, false));
        assertCode("ACTIVITY_AREA_MODEL_MISMATCH", () -> policy.requireActivityArea(draftArea, cruiseId, false));
        mvc.perform(get("/cruise-plans/{id}/program-options", cruiseId).header("Authorization", crm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ship.modelId").value(readyModel.toString()))
                .andExpect(jsonPath("$.data.activityAreas.length()").value(1))
                .andExpect(jsonPath("$.data.activityAreas[0].id").value(areaId.toString()));
        jdbc.update("UPDATE \"ShipModel\" SET status='READY' WHERE ship_model_id=?", draft.getShipModelId());
        assertEquals(serviceDeck(), policy.requireActivityArea(draftArea, cruiseId, false));
        assertCode("ACTIVITY_AREA_MODEL_MISMATCH", () -> policy.requireActivityArea(areaId, cruiseId, false));
        mvc.perform(get("/cruise-plans/{id}/program-options", cruiseId).header("Authorization", crm))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ship.modelId").value(draft.getShipModelId().toString()))
                .andExpect(jsonPath("$.data.activityAreas.length()").value(1))
                .andExpect(jsonPath("$.data.activityAreas[0].id").value(draftArea.toString()));
    }

    @Test void asm02DraftClassificationAndValidatedReadinessGatePos() throws Exception {
        var draft = readModelFixture(em.getReference(Ship.class, shipId), ShipModelStatus.DRAFT);
        UUID target = area(draft, em.find(ShipModelObject.class, areaId).getDeck(), "Crew Washrooms");
        em.flush();
        String admin = token(Role.ADMIN);
        mvc.perform(get("/ships/{ship}/areas/usages", shipId).param("shipModelId", draft.getShipModelId().toString())
                .header("Authorization", admin)).andExpect(status().isOk());
        mvc.perform(put("/ships/{ship}/areas/{area}/usage", shipId, target).header("Authorization", admin)
                .contentType("application/json").content("{\"usage\":\"SERVICE\"}"))
                .andExpect(status().isOk());
        var input = new com.casms.pos.PosDtos.TerminalInput(target, "ASM02-"+UUID.randomUUID().toString().substring(0,8),
                "Service terminal", Set.of(com.casms.pos.PosPermission.SERVICE_READ), true);
        assertCode("POS_AREA_NOT_PUBLISHED", () -> pos.create(shipId, input));
        em.clear();
        shipModels.setReady(shipId, draft.getShipModelId());
        em.flush(); // The next real HTTP operation sees the committed readiness transition.
        var created = pos.create(shipId, input);
        assertEquals(target, created.terminal().areaId());
        assertEquals("SERVICE", jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?", String.class, target));
        mvc.perform(put("/ships/{ship}/areas/{area}/usage", shipId, target).header("Authorization", admin)
                .contentType("application/json").content("{\"usage\":\"ACTIVITY_SPACE\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SHIP_MODEL_NOT_DRAFT"));
    }

    @Test void budgetGateAndOptionalDeckUseThePublishedHttpContract() throws Exception {
        String crm = coordinatorToken();
        var asm = actor(Role.ACTIVITY_SERVICE_MANAGER);
        String budget = "/cruise/{id}/preparation/operating-budget";
        String request = "/cruises/{id}/staffing-requests";
        mvc.perform(post(request, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content("{\"scheduleRevision\":" + revision() + ",\"requirements\":[]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PREPARATION_BUDGET_REQUIRED"));
        mvc.perform(get(budget, cruiseId).header("Authorization", crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.canEdit").value(true));
        mvc.perform(put(budget, cruiseId).header("Authorization", crm).contentType("application/json")
                        .content("{\"expectedRevision\":" + revision() + ",\"amountVnd\":\"1000\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.amountVnd").value("1000"));
        mvc.perform(post(request, cruiseId).header("Authorization", crm)
                        .contentType("application/json").content("{\"scheduleRevision\":" + revision() + ",\"requirements\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING_ASM"));
        var task = handoffs.inbox(asm).stream().filter(row -> cruiseId.equals(row.cruiseId())).findFirst().orElseThrow();
        handoffs.respond(cruiseId, CruiseWorkHandoffService.Group.ASM,
                CruiseWorkHandoffService.Action.ACCEPT, task.revision(), null, asm);

        String locations = "/cruise/{id}/service-locations";
        mvc.perform(get(locations, cruiseId).header("Authorization", token(asm)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.shipId").value(shipId.toString()))
                .andExpect(jsonPath("$.data.deckBlocker").doesNotExist())
                .andExpect(jsonPath("$.data.canPropose").value(true));

        Ship emptyShip = new Ship();
        emptyShip.setShipCode("EMPTY-" + UUID.randomUUID().toString().substring(0, 8));
        emptyShip.setShipName("Test ship without decks");
        emptyShip.setStatus(ShipStatus.DRAFT);
        emptyShip.setTotalCapacity(100);
        emptyShip.setTotalDecks(1);
        em.persist(emptyShip);
        em.flush();
        jdbc.update("UPDATE \"Cruise\" SET ship_id=? WHERE cruise_id=?", emptyShip.getShipId(), cruiseId);
        em.clear();
        mvc.perform(get(locations, cruiseId).header("Authorization", token(asm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.deckBlocker").value("SHIP_DECK_REQUIRED"))
                .andExpect(jsonPath("$.data.canPropose").value(true));
        jdbc.update("UPDATE \"Cruise\" SET ship_id=NULL WHERE cruise_id=?", cruiseId);
        em.clear();
        mvc.perform(get(locations, cruiseId).header("Authorization", token(asm)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.deckBlocker").value("SHIP_REQUIRED"));
    }

    @Test void staffingV2ShipsWithoutServiceAreasAndTechnicalApprovalHasItsOwnRevision() throws Exception {
        var crm = actor(Role.CRUISE_MANAGER);
        var asm = actor(Role.ACTIVITY_SERVICE_MANAGER);
        var ship = actor(Role.SHIP_MANAGER, Role.OPERATIONS_MANAGER);
        var hr = actor(Role.HR_MANAGER);
        var ops = actor(Role.OPERATIONS_MANAGER);
        staffingFixture(crm, ship, hr, true);
        var pending = staffing.submit(cruiseId, new CreateRequest(revision(), List.of()), crm);
        assertEquals("PENDING_ASM", pending.status());
        jdbc.update("""
                UPDATE "StaffingRequest" SET hr_before_ship=false WHERE request_id=?
                """, pending.id());
        var shipReview = completeAsm(pending, asm, crm);
        assertTrue(staffing.inbox(ship).stream().anyMatch(item -> pending.id().equals(item.id())));
        assertTrue(staffing.inbox(actor(Role.SHIP_MANAGER)).stream().noneMatch(item -> pending.id().equals(item.id())));
        var empty = staffing.saveShipPlan(pending.id(), new ShipPlanInput(shipReview.revision(), List.of(), List.of()), ship);
        assertTrue(empty.shipPlanReady());
        assertTrue(empty.plannedServices().isEmpty());
        mvc.perform(get("/cruises/staffing-requests/{id}/review-details", pending.id())
                        .header("Authorization", token(ship)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.shipPlanReady").value(true))
                .andExpect(jsonPath("$.data.request.planResetImpact.assignmentsToClear").value(0));
        var checked = advance(empty.request(), "SHIP_CHECKED", ship);
        assertEquals("SENT_TO_HR", checked.status());

        var technical = preparation.getPreparationDashboard(cruiseId).getSections().stream()
                .filter(section -> "TECHNICAL_NAUTICAL".equals(section.getSectionCode())).findFirst().orElseThrow();
        assertEquals("READY", technical.getDataReadiness());
        assertEquals("NOT_SUBMITTED", technical.getSubmissionStatus());
        var submit = new CruisePreparationSubmitRequest();
        submit.setExpectedRevision(technical.getRevision());
        submit.setEvidence("QA technical inspection");
        var submitted = asActor(ship, () -> preparation.submitSection(
                cruiseId, technical.getSectionCode(), submit, ship.getUserId(), Set.of("SHIP_MANAGER")));
        assertEquals("PENDING", submitted.getApprovalStatus());
        assertEquals(submitted.getRevision(), submitted.getSubmittedRevision());
        var confirm = new CruisePreparationConfirmRequest();
        confirm.setExpectedRevision(submitted.getSubmittedRevision());
        assertCode("SELF_APPROVAL_FORBIDDEN",
                () -> asActor(ship, () -> preparation.confirmSection(
                        cruiseId, technical.getSectionCode(), confirm, ship.getUserId(), ship.getUsername())));
        var confirmed = asActor(ops, () -> preparation.confirmSection(
                cruiseId, technical.getSectionCode(), confirm, ops.getUserId(), ops.getUsername()));
        assertEquals("CONFIRMED", confirmed.getApprovalStatus());
        assertEquals(submitted.getRevision(), confirmed.getSubmittedRevision());
        assertEquals(ops.getUserId(), confirmed.getConfirmedByUserId());
        mvc.perform(get("/cruise/{id}/preparation", cruiseId).header("Authorization", token(ship)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sections[?(@.sectionCode == 'TECHNICAL_NAUTICAL')].approvalStatus",
                        Matchers.contains("CONFIRMED")))
                .andExpect(jsonPath("$.data.sections[?(@.sectionCode == 'TECHNICAL_NAUTICAL')].submittedRevision",
                        Matchers.contains(submitted.getSubmittedRevision().intValue())));

        var staffed = advance(checked, "HR_SUBMITTED", hr);
        assertEquals("HR_SUBMITTED", staffed.status());
        assertCode("STAFFING_REVIEW_IN_CRUISE_PLAN", () -> advance(staffed, "SHIP_CONFIRMED", ship));
        assertCode("STAFFING_REVIEW_IN_CRUISE_PLAN", () -> advance(staffed, "PLANNER_CONFIRMED", crm));
        assertCode("STAFFING_ROLE_REQUIRED", () -> advance(staffed, "PLANNER_CONFIRMED", ship));
        assertCode("STAFFING_PLANNER_SCOPE_FORBIDDEN", () -> advance(staffed, "PLANNER_CONFIRMED", actor(Role.CRUISE_MANAGER)));

        staffing.confirmForPlanSubmission(cruiseId, crm.getUserId(), true);
        var reviewed = staffing.detail(staffed.id(), crm);
        assertEquals("PLANNER_CONFIRMED", reviewed.status());
        assertCode("STAFFING_REVIEW_IN_CRUISE_PLAN", () -> advance(reviewed, "OPS_APPROVED", ops));
        staffing.approveForPlanReview(cruiseId, ops.getUserId(), null);
        assertEquals("OPS_APPROVED", staffing.detail(staffed.id(), ops).status());
        assertTrue(staffing.ready(cruiseId));

        var changedProgram = programs.assign(itineraryId, revision(), List.of(sourceActivity), List.of());
        // A catalog selection alone has no work window. Schedule the added
        // activity so this assertion exercises an actual staffing-plan change.
        programs.scheduleActivity(itineraryId, changedProgram.activityIds().getFirst(),
                changedProgram.revision(), activitySchedule(areaId));
        assertTrue(staffing.detail(pending.id(), crm).shipPlanStale());
        assertFalse(staffing.ready(cruiseId));
    }

    private <T> T asActor(CasmsPrincipal actor, Supplier<T> action) {
        var original = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(actor, null, actor.getAuthorities()));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(original);
        }
    }

    private Snapshot advance(Snapshot base, String action, CasmsPrincipal actor) {
        return staffing.transition(base.id(), action, new ReviewRequest(base.revision(), null), actor);
    }

    @Test void staffingEligibilityAndReturnUseLiveShipConfigurationWithoutGrantingPosAccess() throws Exception {
        var crm = actor(Role.CRUISE_MANAGER);
        var asm = actor(Role.ACTIVITY_SERVICE_MANAGER);
        var ship = actor(Role.SHIP_MANAGER);
        var hr = actor(Role.HR_MANAGER);
        var worker = actor(Role.ONBOARD_STAFF);
        var replacement = actor(Role.ONBOARD_STAFF);
        staffingFixture(crm, ship, hr);
        UUID service = UUID.randomUUID(), terminal = UUID.randomUUID(), deck = serviceDeck();
        jdbc.update("""
                INSERT INTO "Service" (service_id,service_code,service_name,service_type,status,
                    requires_schedule,created_at,updated_at)
                VALUES (?,?,'QA onboard service','FOOD','ACTIVE',true,now(),now())
                """, service, "QA-" + service);
        jdbc.update("""
                INSERT INTO "ServiceSchedule" (schedule_code,service_id,cruise_id,starts_at,ends_at,location,capacity)
                VALUES (?,?,?,?,?,'Fixture location',10)
                """, "QA-" + service, service, cruiseId, Timestamp.from(arrival), Timestamp.from(arrival.plusSeconds(900)));
        var pending = staffing.submit(cruiseId, new CreateRequest(revision(), List.of()), crm);
        jdbc.update("""
                UPDATE "StaffingRequest" SET hr_before_ship=false WHERE request_id=?
                """, pending.id());
        var shipReview = completeAsm(pending, asm, crm);
        assertCode("STAFFING_SHIP_SCOPE_FORBIDDEN", () -> staffing.saveShipPlan(pending.id(),
                new ShipPlanInput(shipReview.revision(), List.of(), List.of()), actor(Role.SHIP_MANAGER)));
        var needs = List.of(new NeedInput(serviceAreaId, "ONBOARD_STAFF", 1));
        var plan = staffing.saveShipPlan(pending.id(),
                new ShipPlanInput(shipReview.revision(), List.of(serviceAreaId), needs), ship);
        assertEquals("DECK_SERVICE_REQUIRED", plan.plannedServices().getFirst().placementBlocker());
        jdbc.update("""
                INSERT INTO "DeckServiceAssignment" (assignment_id,deck_id,service_id,created_at)
                VALUES (gen_random_uuid(),?,?,now())
                """, deck, service);
        assertEquals("AREA_SERVICE_REQUIRED", staffing.reviewDetails(pending.id(), ship).plannedServices().getFirst().placementBlocker());
        jdbc.update("""
                INSERT INTO "AreaServiceAssignment" (assignment_id,area_object_id,service_id,inherit_permissions)
                VALUES (gen_random_uuid(),?,?,true)
                """, serviceAreaId, service);
        assertEquals("SERVICE_AREA_POS_REQUIRED", staffing.reviewDetails(pending.id(), ship).plannedServices().getFirst().placementBlocker());
        jdbc.update("""
                INSERT INTO "PosTerminal" (terminal_id,ship_id,area_object_id,terminal_code,terminal_name,secret_hash)
                VALUES (?,?,?,?,'QA terminal','unused')
                """, terminal, shipId, serviceAreaId, "QA-" + terminal);
        jdbc.update("""
                INSERT INTO "PosTerminalArea" (terminal_id,area_object_id,enabled) VALUES (?,?,true)
                ON CONFLICT DO NOTHING
                """, terminal, serviceAreaId);
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy" (service_id,permissions) VALUES (?,ARRAY['SERVICE_READ'])
                ON CONFLICT (service_id) DO UPDATE SET permissions=excluded.permissions
                """, service);
        assertEquals("SERVICE_POS_PERMISSION_REQUIRED", staffing.reviewDetails(pending.id(), ship).plannedServices().getFirst().placementBlocker());
        jdbc.update("UPDATE \"PosTerminal\" SET permissions=ARRAY['SERVICE_READ'] WHERE terminal_id=?", terminal);
        var configured = staffing.reviewDetails(pending.id(), ship).plannedServices().getFirst();
        assertEquals(List.of(new Placement(serviceAreaId, terminal)), configured.configuredPlacements());
        assertTrue(configured.eligiblePlacements().isEmpty());
        var withTerminal = staffing.placeAreaPos(pending.id(), serviceAreaId, new AreaPosInput(terminal, plan.request().revision()), ship);
        assertEquals(configured.configuredPlacements(), withTerminal.plannedServices().getFirst().eligiblePlacements());
        mvc.perform(get("/cruises/staffing-requests/{id}/review-details", pending.id())
                        .header("Authorization", token(ship)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.plannedServices[0].eligiblePlacements[0].areaId").value(serviceAreaId.toString()))
                .andExpect(jsonPath("$.data.plannedServices[0].eligiblePlacements[0].terminalId").value(terminal.toString()));
        var withPlacement = staffing.placeService(pending.id(), service,
                new ServicePlacementInput(serviceAreaId, terminal, withTerminal.request().revision()), ship);
        var dispatched = advance(withPlacement.request(), "SHIP_CHECKED", ship);
        assertEquals("SENT_TO_HR", dispatched.status());
        UUID need = dispatched.needs().getFirst().needId();
        var assigned = staffing.assignNeed(pending.id(), need, worker.getUserId(), new NeedAssignmentInput(dispatched.revision(), true), hr);
        var unassigned = staffing.assignNeed(pending.id(), need, worker.getUserId(), new NeedAssignmentInput(assigned.revision(), false), hr);
        var replaced = staffing.assignNeed(pending.id(), need, replacement.getUserId(), new NeedAssignmentInput(unassigned.revision(), true), hr);
        assertEquals(List.of(replacement.getUserId()), replaced.needs().getFirst().assignedUserIds());
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "AreaStaffAssignment" a JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND a.enabled
                """, Long.class, cruiseId));
        var serviceAssigned = staffing.assignServiceNeed(pending.id(), service, worker.getUserId(),
                new NeedAssignmentInput(replaced.revision(), true), hr);
        assertEquals(List.of(worker.getUserId()), serviceAssigned.serviceNeeds().getFirst().assignedUserIds());
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "StaffServiceAssignment" ssa
                JOIN "AreaStaffAssignment" a USING (assignment_id)
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND cs.user_id=? AND ssa.service_id=? AND ssa.enabled AND ssa.inherit_permissions
                """, Long.class, cruiseId, worker.getUserId(), service));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseStaffDuty" d
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND cs.user_id=? AND d.service_id=? AND d.ended_at IS NULL
                """, Long.class, cruiseId, worker.getUserId(), service));
        assertEquals(new PlanResetImpact(1, 2), serviceAssigned.planResetImpact());
        jdbc.update("UPDATE \"PosTerminal\" SET permissions='{}' WHERE terminal_id=?", terminal);
        var stale = staffing.detail(pending.id(), hr);
        assertTrue(stale.shipPlanStale());
        assertTrue(stale.needs().getFirst().assignedUserIds().isEmpty());
        assertEquals(2, stale.planResetImpact().assignmentsToClear());
        var returned = staffing.transition(pending.id(), "HR_RETURN_SHIP", new ReviewRequest(stale.revision(), "QA correction"), hr);
        assertEquals("PENDING_SHIP_REVIEW", returned.status());
        assertEquals(0, returned.planResetImpact().assignmentsToClear());
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM "AreaStaffAssignment" a JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND a.enabled
                """, Long.class, cruiseId));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM "StaffServiceAssignment" ssa
                JOIN "AreaStaffAssignment" a USING (assignment_id)
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND ssa.enabled
                """, Long.class, cruiseId));
        assertEquals(0L, jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseStaffDuty" d
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND d.service_id=? AND d.ended_at IS NULL
                """, Long.class, cruiseId, service));
        var saved = staffing.saveShipPlan(pending.id(), new ShipPlanInput(returned.revision(), List.of(serviceAreaId), needs), ship);
        assertNotEquals(need, saved.request().needs().getFirst().needId());
        assertTrue(saved.request().needs().getFirst().assignedUserIds().isEmpty());
        assertEquals(2L, jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseStaff" WHERE cruise_id=? AND role_in_cruise='ONBOARD_STAFF' AND status='ACTIVE'
                """, Long.class, cruiseId));
        var toAsm = staffing.transition(pending.id(), "SHIP_RETURN_ASM",
                new ReviewRequest(saved.request().revision(), "QA program correction"), ship);
        assertEquals("PENDING_ASM", toAsm.status());
    }

    @Test void br14DecisionAllowsSharedAndAdjacentOnboardVenuesWithoutRetiredBuffers() {
        var first = programs.assign(itineraryId, revision(), List.of(sourceActivity), List.of());
        programs.scheduleActivity(itineraryId, first.activityIds().getFirst(), revision(), activitySchedule(areaId));
        var adjacent = programs.assign(itineraryId, revision(), List.of(sourceActivity), List.of());
        programs.scheduleActivity(itineraryId, adjacent.activityIds().getFirst(), revision(),
                new ItineraryProgramService.ActivitySchedule(arrival.plusSeconds(7200), arrival.plusSeconds(14400),
                        areaId, "Shared venue", 20, BigDecimal.ZERO));
        var overlapping = programs.assign(itineraryId, revision(), List.of(sourceActivity), List.of());
        programs.scheduleActivity(itineraryId, overlapping.activityIds().getFirst(), revision(), activitySchedule(areaId));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM \"OnboardActivity\" WHERE cruise_id=? AND area_object_id=?",
                Integer.class, cruiseId, areaId));
        assertDoesNotThrow(() -> policy.requireComplete(cruiseId));
        // This proves only the removed exclusive-venue rule, not aggregate capacity or staff availability.
    }

    @Test void stagedAssignmentCompletesOnlyAfterBothSchedulesAndAllowsConcurrentAreaActivities() {
        assertDoesNotThrow(()->policy.requireComplete(cruiseId)); // no catalog-wide requirement
        var assigned=assignBoth();
        assertNull(jdbc.queryForObject("SELECT start_time FROM \"OnboardActivity\" WHERE onboard_activity_id=?",Timestamp.class,assigned.activityIds().getFirst()));
        assertEquals(2,policy.issues(cruiseId).size());
        assertCode("ITINERARY_PROGRAMS_INCOMPLETE",()->policy.requireComplete(cruiseId));
        programs.scheduleActivity(itineraryId,assigned.activityIds().getFirst(),revision(),activitySchedule(areaId));
        programs.scheduleExcursion(itineraryId,assigned.excursionIds().getFirst(),revision(),
                new ItineraryProgramService.ExcursionSchedule(arrival.plusSeconds(3600),portDeparture.minusSeconds(7200),"Pier","Planned visit",20,BigDecimal.ZERO));
        var another=programs.assign(itineraryId,revision(),List.of(sourceActivity),List.of());
        programs.scheduleActivity(itineraryId,another.activityIds().getFirst(),revision(),activitySchedule(areaId));
        assertTrue(policy.issues(cruiseId).isEmpty());
        assertDoesNotThrow(()->policy.requireComplete(cruiseId));
        assertEquals(areaId,jdbc.queryForObject("SELECT area_object_id FROM \"OnboardActivity\" WHERE onboard_activity_id=?",UUID.class,another.activityIds().getFirst()));
        assertNotNull(programs.read(itineraryId).get("excursions"));
    }

    @Test void staleRevisionAndForeignPortCallDoNotCreatePrograms() {
        var assigned=assignBoth();
        assertCode("STALE_REVISION",()->programs.assign(itineraryId,assigned.revision()-1,List.of(sourceActivity),List.of()));
        assertCode("PORT_CALL_SCOPE_MISMATCH",()->programs.assign(itineraryId,revision(),List.of(),
                List.of(new ItineraryProgramService.ShoreSelection(sourceExcursion,UUID.randomUUID(),destinationId))));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM \"OnboardActivity\" WHERE cruise_id=?",Integer.class,cruiseId));
    }

    @Test void destinationMustBePlannedAtTheExactCall() {
        assertCode("EXCURSION_DESTINATION_NOT_PLANNED",()->programs.assign(itineraryId,revision(),List.of(),
                List.of(new ItineraryProgramService.ShoreSelection(sourceExcursion,stopId,UUID.randomUUID()))));
    }

    @Test void plannedDestinationCanBeVisitedWithoutPortAccessMapping() {
        jdbc.update("""
            DELETE FROM "PortDestinationAccess" WHERE destination_id=? AND port_id=
                (SELECT port_id FROM "CruiseStop" WHERE cruise_stop_id=?)
            """,destinationId,stopId);
        long before=revision();
        var result = programs.assign(itineraryId,before,List.of(),
                List.of(new ItineraryProgramService.ShoreSelection(sourceExcursion,stopId,destinationId)));
        assertEquals(before + 1,revision());
        assertEquals(1,result.excursionIds().size());
        assertEquals(1,jdbc.queryForObject(
                "SELECT count(*) FROM \"ShoreExcursion\" WHERE cruise_stop_id=?",Integer.class,stopId));
    }

    @Test void excursionPickerHonorsOptionalFiltersAndRolePermissions() throws Exception {
        String path = "/trip-planning/catalogs/sources/excursions";
        String manager = token(Role.CRUISE_MANAGER);
        String staff = token(Role.ONBOARD_STAFF);
        UUID portId = stopPortId();
        var assigned = assignExcursion(sourceExcursion, destinationId);
        String definitionId = sourceExcursion.toString();
        String occurrenceId = assigned.excursionIds().getFirst().toString();

        mvc.perform(get("/shore-excursions/definitions").header("Authorization", manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(Matchers.greaterThan(0)));
        mvc.perform(get(path).header("Authorization", staff)).andExpect(status().isForbidden());
        mvc.perform(get(path).header("Authorization", manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].excursionId", Matchers.hasItem(definitionId)))
                .andExpect(jsonPath("$.data[*].excursionId", Matchers.not(Matchers.hasItem(occurrenceId))));
        mvc.perform(get(path).header("Authorization", manager).param("portId", portId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].portId").value(portId.toString()));
        mvc.perform(get(path).header("Authorization", manager).param("destinationId", destinationId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].excursionId").value(definitionId))
                .andExpect(jsonPath("$.data[0].portId").doesNotExist());
        mvc.perform(get(path).header("Authorization", manager)
                        .param("destinationId", destinationId.toString()).param("portId", portId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].sourceExcursionId").value(definitionId))
                .andExpect(jsonPath("$.data[0].destinationId").value(destinationId.toString()));

        jdbc.update("DELETE FROM \"PortDestinationAccess\" WHERE port_id=? AND destination_id=?",
                portId, destinationId);
        mvc.perform(get(path).header("Authorization", manager).param("portId", portId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get(path).header("Authorization", manager)
                        .param("destinationId", destinationId.toString()).param("portId", portId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].sourceExcursionId").value(definitionId));
    }

    @Test void pendingSupplierBlocksPickerAndDirectAssignment() throws Exception {
        jdbc.update("""
                UPDATE "Supplier" SET verification_status='PENDING'
                WHERE supplier_id=(SELECT supplier_id FROM "ShoreExcursion" WHERE shore_excursion_id=?)
                """, sourceExcursion);
        assertSourceUnavailable();
    }

    @Test void inactiveDefinitionBlocksPickerAndDirectAssignment() throws Exception {
        jdbc.update("""
                UPDATE "ShoreExcursion" SET definition_status='INACTIVE' WHERE shore_excursion_id=?
                """, sourceExcursion);
        assertSourceUnavailable();
    }

    private void assertSourceUnavailable() throws Exception {
        mvc.perform(get("/trip-planning/catalogs/sources/excursions")
                        .header("Authorization", token(Role.CRUISE_MANAGER))
                        .param("destinationId", destinationId.toString())
                        .param("portId", stopPortId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        assertCode("EXCURSION_SOURCE_REQUIRED", () -> assignExcursion(sourceExcursion, destinationId));
    }

    @Test void alreadyAssignedExcursionCannotBecomeAnotherSource() {
        UUID occurrenceId = assignExcursion(sourceExcursion, destinationId).excursionIds().getFirst();
        assertCode("EXCURSION_SOURCE_REQUIRED", () -> assignExcursion(occurrenceId, destinationId));
    }

    @Test void sourceMustHaveDestinationAndMatchTheSelectedDestination() {
        var other = new Destination();
        other.setDestinationName("Another planned visit");
        other.setCountryCode("VN");
        other.setStatus(DestinationStatus.ACTIVE);
        em.persist(other);
        em.flush();
        jdbc.update("INSERT INTO \"PortDestinationAccess\" (port_id,destination_id) VALUES (?,?)",
                stopPortId(), other.getDestinationId());
        jdbc.update("UPDATE \"ShoreExcursion\" SET destination_id=? WHERE shore_excursion_id=?",
                other.getDestinationId(), sourceExcursion);
        assertCode("EXCURSION_SOURCE_DESTINATION_MISMATCH",
                () -> assignExcursion(sourceExcursion, destinationId));

        jdbc.update("UPDATE \"ShoreExcursion\" SET destination_id=NULL WHERE shore_excursion_id=?", sourceExcursion);
        assertCode("EXCURSION_SOURCE_REQUIRED", () -> assignExcursion(sourceExcursion, destinationId));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM \"ShoreExcursion\" WHERE cruise_stop_id=?", Integer.class, stopId));
    }

    @Test void excursionPickerOnlyReturnsTemplatesWithVerifiedSupplier() throws Exception {
        mvc.perform(get("/trip-planning/catalogs/sources/excursions")
                        .header("Authorization", token(Role.CRUISE_MANAGER))
                        .param("destinationId", destinationId.toString())
                        .param("portId", stopPortId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].sourceExcursionId").value(sourceExcursion.toString()))
                .andExpect(jsonPath("$.data[0].destinationId").value(destinationId.toString()));

        jdbc.update("""
                UPDATE "Supplier" SET verification_status='PENDING'
                WHERE supplier_id=(SELECT supplier_id FROM "ShoreExcursion" WHERE shore_excursion_id=?)
                """, sourceExcursion);
        mvc.perform(get("/trip-planning/catalogs/sources/excursions")
                        .header("Authorization", token(Role.CRUISE_MANAGER))
                        .param("destinationId", destinationId.toString())
                        .param("portId", stopPortId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
    }

    @Test void assignmentCopiesBusinessFieldsAndSchedulePreservesSourceAndCurrency() throws Exception {
        jdbc.update("""
                UPDATE "ShoreExcursion" SET description='Guided visit', estimated_duration_minutes=180,
                    minimum_participants=4, maximum_capacity=12, required_staff_count=3, price=125000,
                    currency_code='VND', notes='Bring a hat' WHERE shore_excursion_id=?
                """, sourceExcursion);
        String manager = coordinatorToken();
        mvc.perform(post("/itineraries/{id}/programs/assignments", itineraryId)
                        .header("Authorization", manager).header("If-Match", revision())
                        .contentType("application/json").content("""
                                {"activityIds":[],"excursions":[
                                    {"sourceExcursionId":"%s","cruiseStopId":"%s","destinationId":"%s"}]}
                                """.formatted(sourceExcursion, stopId, destinationId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.excursionIds.length()").value(1));
        var source = jdbc.queryForMap("""
                SELECT * FROM "ShoreExcursion" WHERE shore_excursion_id=?
                """, sourceExcursion);
        var occurrence = jdbc.queryForMap("""
                SELECT * FROM "ShoreExcursion" WHERE cruise_stop_id=? AND source_excursion_id=?
                """, stopId, sourceExcursion);
        for (String column : List.of("excursion_name", "description", "destination_id", "supplier_id",
                "estimated_duration_minutes", "meeting_point", "minimum_participants", "maximum_capacity",
                "required_staff_count", "price", "currency_code", "notes")) {
            assertEquals(source.get(column), occurrence.get(column), column);
        }
        assertEquals(stopPortId(), occurrence.get("port_id"));
        assertNull(occurrence.get("start_time"));
        assertNull(occurrence.get("planned_return_time"));

        UUID occurrenceId = (UUID) occurrence.get("shore_excursion_id");
        assertCode("EXCURSION_DURATION_BELOW_ESTIMATE", () -> programs.scheduleExcursion(
                itineraryId, occurrenceId, revision(), new ItineraryProgramService.ExcursionSchedule(
                        arrival.plusSeconds(3600), arrival.plusSeconds(10800), "New pier", "Visit", 10,
                        BigDecimal.valueOf(150000))));
        mvc.perform(put("/itineraries/{id}/programs/excursions/{excursionId}/schedule", itineraryId, occurrenceId)
                        .header("Authorization", manager).header("If-Match", revision())
                        .contentType("application/json").content("""
                                {"startsAt":"%s","returnsAt":"%s","meetingPoint":"New pier",
                                 "location":"Visit","capacity":10,"price":150000}
                                """.formatted(arrival.plusSeconds(3600), arrival.plusSeconds(14400))))
                .andExpect(status().isOk());
        assertEquals(source, jdbc.queryForMap("""
                SELECT * FROM "ShoreExcursion" WHERE shore_excursion_id=?
                """, sourceExcursion));
        assertEquals("VND", jdbc.queryForObject("""
                SELECT currency_code FROM "ShoreExcursion" WHERE shore_excursion_id=?
                """, String.class, occurrenceId));
    }

    @Test void sameDefinitionCanBeReusedOnASecondCruise() {
        UUID originalSource = sourceExcursion;
        UUID originalDestination = destinationId;
        UUID firstCruise = cruiseId;
        UUID firstOccurrence = assignExcursion(originalSource, originalDestination).excursionIds().getFirst();

        fixture();
        assertNotEquals(firstCruise, cruiseId);
        jdbc.update("INSERT INTO \"PortDestinationAccess\" (port_id,destination_id) VALUES (?,?)",
                stopPortId(), originalDestination);
        jdbc.update("UPDATE \"CruiseStop\" SET destination_id=? WHERE cruise_stop_id=?",
                originalDestination, stopId);
        UUID secondOccurrence = assignExcursion(originalSource, originalDestination).excursionIds().getFirst();

        assertNotEquals(firstOccurrence, secondOccurrence);
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(DISTINCT i.cruise_id) FROM "ShoreExcursion" e
                JOIN "CruiseStop" s USING (cruise_stop_id) JOIN "Itinerary" i USING (itinerary_id)
                WHERE e.source_excursion_id=?
                """, Integer.class, originalSource));
    }

    @Test void assignmentRejectsDurationBeyondThePortCall() {
        jdbc.update("""
                UPDATE "ShoreExcursion" SET estimated_duration_minutes=600 WHERE shore_excursion_id=?
                """, sourceExcursion);
        assertCode("EXCURSION_DISEMBARKATION_OVERLAP", () -> assignExcursion(sourceExcursion, destinationId));
    }

    @Test void normalPortCallMustFitCruiseWindowEvenWithoutExcursions() {
        jdbc.update("UPDATE \"CruiseStop\" SET planned_arrival=? WHERE cruise_stop_id=?",Timestamp.from(departure.minusSeconds(1)),stopId);
        assertTrue(policy.issues(cruiseId).stream().anyMatch(i -> i.code().equals("PORT_CALL_OUTSIDE_CRUISE")));
    }

    @Test void failedMixedBatchRollsBackEarlierOnboardCopiesAndRevision() {
        TestTransaction.flagForCommit(); TestTransaction.end(); // commit only synthetic fixtures in disposable DB
        long before=revision();
        assertCode("EXCURSION_DESTINATION_NOT_PLANNED",()->programs.assign(itineraryId,before,List.of(sourceActivity),
                List.of(new ItineraryProgramService.ShoreSelection(sourceExcursion,stopId,UUID.randomUUID()))));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM \"OnboardActivity\" WHERE cruise_id=?",Integer.class,cruiseId));
        assertEquals(before,revision());
    }

    @Test void rejectsServiceAndUnclassifiedAreasAndOutOfCruiseTimes() {
        var assigned=assignBoth(); UUID id=assigned.activityIds().getFirst();
        assertCode("ACTIVITY_AREA_INCOMPATIBLE",()->programs.scheduleActivity(itineraryId,id,revision(),activitySchedule(serviceAreaId)));
        assertCode("ACTIVITY_AREA_MODEL_MISMATCH",()->policy.requireActivityArea(areaId,UUID.randomUUID(),false));
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='OTHER' WHERE ship_model_object_id=?",areaId);
        // ASM-02: neither read validation nor scheduling may change classification.
        assertCode("ACTIVITY_AREA_INCOMPATIBLE",()->policy.requireActivityArea(areaId,cruiseId,false));
        assertCode("ACTIVITY_OUTSIDE_CRUISE",()->programs.scheduleActivity(itineraryId,id,revision(),
                new ItineraryProgramService.ActivitySchedule(departure.minusSeconds(1),arrival,areaId,"Deck",20,BigDecimal.ZERO)));
    }

    @Test void stagedSchedulingRejectsOtherWithoutChangingClassificationOrHistory() {
        var assigned=assignBoth(); UUID id=assigned.activityIds().getFirst();
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='OTHER' WHERE ship_model_object_id=?",areaId);
        long before=revision();
        assertCode("ACTIVITY_AREA_INCOMPATIBLE",()->programs.scheduleActivity(itineraryId,id,before,activitySchedule(areaId)));
        assertEquals(before,revision());
        assertEquals("OTHER",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,areaId));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id=? AND action='SHIP_AREA_USAGE_PROMOTED'",Integer.class,areaId));
        assertNull(jdbc.queryForObject("SELECT area_object_id FROM \"OnboardActivity\" WHERE onboard_activity_id=?",UUID.class,id));
    }

    @Test void failedStagedSchedulingRollsBackControlledPromotionAuditAndRevision() {
        var assigned=assignBoth(); UUID id=assigned.activityIds().getFirst();
        jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='OTHER' WHERE ship_model_object_id=?",areaId);
        TestTransaction.flagForCommit(); TestTransaction.end(); // only synthetic disposable-DB fixtures
        long before=revision();
        var valid=activitySchedule(areaId);
        assertCode("PROGRAM_DETAILS_REQUIRED",()->programs.scheduleActivity(itineraryId,id,before,
                new ItineraryProgramService.ActivitySchedule(valid.startsAt(),valid.endsAt(),areaId," ",valid.capacity(),valid.price())));
        assertEquals("OTHER",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,areaId));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id=? AND action='SHIP_AREA_USAGE_PROMOTED'",Integer.class,areaId));
        assertEquals(before,revision());
        assertNull(jdbc.queryForObject("SELECT area_object_id FROM \"OnboardActivity\" WHERE onboard_activity_id=?",UUID.class,id));
    }

    @Test void rejectsShoreReturnAtAllAboardAndMissingLocation() {
        var assigned=assignBoth(); UUID id=assigned.excursionIds().getFirst();
        assertCode("EXCURSION_OUTSIDE_PORT_CALL",()->programs.scheduleExcursion(itineraryId,id,revision(),
                new ItineraryProgramService.ExcursionSchedule(arrival,portDeparture.minusSeconds(3600),"Pier","Visit",20,BigDecimal.ZERO)));
        assertCode("PROGRAM_DETAILS_REQUIRED",()->programs.scheduleExcursion(itineraryId,id,revision(),
                new ItineraryProgramService.ExcursionSchedule(arrival,portDeparture.minusSeconds(7200),"Pier"," ",20,BigDecimal.ZERO)));
    }

    @Test void incompleteDraftProgramsCanBeRemoved() {
        var assigned=assignBoth();
        programs.remove(itineraryId,"activities",assigned.activityIds().getFirst(),revision());
        programs.remove(itineraryId,"excursions",assigned.excursionIds().getFirst(),revision());
        assertTrue(policy.issues(cruiseId).isEmpty());
    }

    @Test void databasePreventsReclassifyingAnAssignedActivitySpace() {
        var assigned=assignBoth();
        programs.scheduleActivity(itineraryId,assigned.activityIds().getFirst(),revision(),activitySchedule(areaId));
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update("UPDATE \"ShipModelObject\" SET area_usage='SERVICE' WHERE ship_model_object_id=?",areaId));
    }

    @Test void databaseRejectsLegacyActivityAssignmentToServiceArea() {
        assertThrows(DataIntegrityViolationException.class,()->jdbc.update("INSERT INTO \"AreaActivityAssignment\"(area_object_id,activity_id) VALUES (?,?)",serviceAreaId,sourceActivity));
    }

    @Test void databaseRejectsLegacyServiceAssignmentToActivitySpace() {
        var ex=assertThrows(DataIntegrityViolationException.class,()->jdbc.update(
                "INSERT INTO \"AreaServiceAssignment\"(area_object_id,service_id) VALUES (?,?)",areaId,UUID.randomUUID()));
        assertTrue(ex.getMostSpecificCause().getMessage().contains("Activity spaces cannot host service assignments"));
    }

    @Test
    void httpAssignmentReturnsOccurrenceAndReadUsesTextStatus() throws Exception {
        String authorization=coordinatorToken();
        mvc.perform(post("/itineraries/{id}/programs/assignments",itineraryId).header("Authorization",authorization).header("If-Match",revision())
                .contentType("application/json").content("{\"activityIds\":[\""+sourceActivity+"\"],\"excursions\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.activityIds.length()").value(1));
        mvc.perform(get("/itineraries/{id}/programs",itineraryId).header("Authorization",authorization)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activities[0].status").value("PLANNED"));
        mvc.perform(post("/itineraries/{id}/programs/assignments",itineraryId).header("Authorization",authorization).header("If-Match",revision())
                .contentType("application/json").content("{\"activityIds\":[],\"excursions\":[null]}"))
                .andExpect(status().isBadRequest());
    }

    @Test void httpOperationsSubmissionAndDirectItinerarySubmissionRejectIncompletePrograms() throws Exception {
        assignBoth(); String authorization=coordinatorToken();
        mvc.perform(post("/cruise-plans/{id}/submit",cruiseId).header("Authorization",authorization)
                .contentType("application/json").content("{\"expectedRevision\":0,\"fingerprint\":\""
                        + plans.get(cruiseId).fingerprint() + "\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PLAN_INCOMPLETE"))
                .andExpect(jsonPath("$.details.blockers",Matchers.hasItem("ACTIVITY_OUTSIDE_CRUISE")));
        mvc.perform(post("/itineraries/{id}/submit",itineraryId).header("Authorization",authorization))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("ITINERARY_PROGRAMS_INCOMPLETE"));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status::text FROM \"Itinerary\" WHERE itinerary_id=?",String.class,itineraryId));
    }

    @Test void exactModelReadsPreserveLegacyRowsAndRealJdbcJsonTypes() throws Exception {
        var ship = em.find(Ship.class, shipId);
        var deck = em.find(ShipModelObject.class, areaId).getDeck();
        UUID ready = em.find(ShipModelObject.class, areaId).getShipModel().getShipModelId();
        var draft = readModelFixture(ship, ShipModelStatus.DRAFT);
        UUID sameName = area(draft, deck, "Event space");
        UUID withoutDeck = area(draft, null, "Unmapped facility");
        var empty = readModelFixture(ship, ShipModelStatus.FAILED);
        em.flush();
        String admin = token(Role.ADMIN);
        assertTrue(readModels.existsByShipModelIdAndShip_ShipId(draft.getShipModelId(), shipId));
        mvc.perform(get("/ships/{ship}/areas", shipId).header("Authorization", admin)
                .param("shipModelId", draft.getShipModelId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].id").value(sameName.toString()));
        mvc.perform(get("/ships/{ship}/areas/usages", shipId).header("Authorization", admin)
                .param("shipModelId", draft.getShipModelId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[*].id", Matchers.containsInAnyOrder(sameName.toString(), withoutDeck.toString())))
                .andExpect(jsonPath("$.data[*].model_status", Matchers.everyItem(Matchers.is("DRAFT"))))
                .andExpect(jsonPath("$.data[*].has_services", Matchers.everyItem(Matchers.is(false))));
        mvc.perform(get("/ships/{ship}/areas/usages", shipId).header("Authorization", token(Role.CRUISE_MANAGER)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(4));
        mvc.perform(get("/ships/{ship}/areas", shipId).header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[*].id", Matchers.containsInAnyOrder(areaId.toString(), serviceAreaId.toString())));
        for (String suffix : List.of("/areas", "/areas/usages")) {
            mvc.perform(get("/ships/" + shipId + suffix).header("Authorization", admin)
                    .param("shipModelId", empty.getShipModelId().toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
            mvc.perform(get("/ships/" + shipId + suffix).header("Authorization", admin)
                    .param("shipModelId", ready.toString()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
        }
    }

    @Test void foreignAndMissingModelsFailRealRepositoryOwnershipAndHttpReads() throws Exception {
        var other = new Ship(); other.setShipCode("SH-" + UUID.randomUUID().toString().substring(0, 8)); other.setShipName("Other ship");
        other.setStatus(ShipStatus.DRAFT); other.setTotalCapacity(100); other.setTotalDecks(1); em.persist(other);
        var foreign = readModelFixture(other, ShipModelStatus.READY);
        em.flush();
        assertTrue(readModels.existsByShipModelIdAndShip_ShipId(foreign.getShipModelId(), other.getShipId()));
        assertFalse(readModels.existsByShipModelIdAndShip_ShipId(foreign.getShipModelId(), shipId));
        UUID missing = UUID.randomUUID();
        assertFalse(readModels.existsByShipModelIdAndShip_ShipId(missing, shipId));
        for (UUID id : List.of(foreign.getShipModelId(), missing)) {
            for (String suffix : List.of("/areas", "/areas/usages")) {
                mvc.perform(get("/ships/" + shipId + suffix).header("Authorization", token(Role.ADMIN))
                        .param("shipModelId", id.toString()))
                        .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            }
        }
    }

    @Test void exactReadPreservesRealJwtShipManagerScopeAndPermissions() throws Exception {
        var manager = actor(Role.SHIP_MANAGER);
        UUID model = em.find(ShipModelObject.class, areaId).getShipModel().getShipModelId();
        String authorization = token(manager);
        for (String suffix : List.of("/areas", "/areas/usages")) {
            mvc.perform(get("/ships/" + shipId + suffix).header("Authorization", authorization)
                    .param("shipModelId", model.toString())).andExpect(status().isForbidden());
        }
        var vessel = em.find(Ship.class, shipId); vessel.setCreatedByShipManagerId(manager.getUserId()); em.flush();
        for (String suffix : List.of("/areas", "/areas/usages")) {
            mvc.perform(get("/ships/" + shipId + suffix).header("Authorization", authorization)
                    .param("shipModelId", model.toString())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.length()").value(2));
            mvc.perform(get("/ships/" + shipId + suffix).header("Authorization", token(Role.HR_MANAGER))
                    .param("shipModelId", model.toString())).andExpect(status().isForbidden());
        }
    }

    private ShipModel readModelFixture(Ship ship, ShipModelStatus status) {
        var model = new ShipModel(); model.setShip(ship); model.setVersion(UUID.randomUUID().toString());
        model.setFileUri("/fixture.glb"); model.setFileFormat("glb"); model.setStatus(status); em.persist(model);
        return model;
    }

    @Test void httpAreaUsageRequiresModelUpdatePermissionWhileCrmCanRead() throws Exception {
        String crm=token(Role.CRUISE_MANAGER);
        mvc.perform(get("/ships/{ship}/areas/usages",shipId).header("Authorization",crm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2));
        mvc.perform(put("/ships/{ship}/areas/{area}/usage",shipId,areaId).header("Authorization",crm)
                .contentType("application/json").content("{\"usage\":\"OTHER\"}"))
                .andExpect(status().isForbidden());
        String manager=token(Role.SHIP_MANAGER);
        mvc.perform(put("/ships/{ship}/areas/{area}/usage",shipId,areaId).header("Authorization",manager)
                .contentType("application/json").content("{\"usage\":\"OTHER\"}"))
                .andExpect(status().isForbidden());
        String admin=token(Role.ADMIN);
        // UX06-DEC-07: READY model is read-only for manual area usage changes
        mvc.perform(put("/ships/{ship}/areas/{area}/usage",shipId,areaId).header("Authorization",admin)
                .contentType("application/json").content("{\"usage\":\"OTHER\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SHIP_MODEL_NOT_DRAFT"));
        // On a DRAFT model, ADMIN with SHIP_MODEL_UPDATE can update area usage
        var draftModel = readModelFixture(em.getReference(Ship.class, shipId), ShipModelStatus.DRAFT);
        UUID draftAreaId = area(draftModel, em.find(ShipModelObject.class, areaId).getDeck(), "Draft area");
        em.flush();
        mvc.perform(put("/ships/{ship}/areas/{area}/usage",shipId,draftAreaId).header("Authorization",admin)
                .contentType("application/json").content("{\"usage\":\"OTHER\"}"))
                .andExpect(status().isOk());
        assertEquals("OTHER",jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\" WHERE ship_model_object_id=?",String.class,draftAreaId));
    }

    @Test void readPermissionCannotMutatePrograms() throws Exception {
        jdbc.update("""
                INSERT INTO "CruisePlanReview" (cruise_id,status,submitted_at) VALUES (?,'SUBMITTED',now())
                """, cruiseId);
        String authorization=token(Role.OPERATIONS_MANAGER);
        mvc.perform(post("/itineraries/{id}/programs/assignments",itineraryId).header("Authorization",authorization).header("If-Match",revision())
                .contentType("application/json").content("{\"activityIds\":[\""+sourceActivity+"\"],\"excursions\":[]}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/itineraries/{id}/programs",itineraryId).header("Authorization",authorization)).andExpect(status().isOk());
    }

    @Test void planAndProgramGetsWorkOnCanonicalStaffingRequestSchema() throws Exception {
        Integer hasCreatedAt = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'StaffingRequest' AND column_name = 'created_at'
                """, Integer.class);
        Integer hasRequestedAt = jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'StaffingRequest' AND column_name = 'requested_at'
                """, Integer.class);
        assertEquals(0, hasCreatedAt);
        assertEquals(1, hasRequestedAt);

        var crm = actor(Role.CRUISE_MANAGER);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", crm.getUserId(), cruiseId);
        String auth = token(crm);

        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staffingApproval").value(Matchers.nullValue()));
        for (String suffix : List.of("/program-options", "/activities", "/excursions", "/serving-windows", "/operational-windows")) {
            mvc.perform(get("/cruise-plans/{id}" + suffix, cruiseId).header("Authorization", auth))
                    .andExpect(status().isOk());
        }

        UUID returnedId = UUID.randomUUID();
        UUID cancelledId = UUID.randomUUID();
        Instant t1 = Instant.parse("2030-01-01T08:00:00Z");
        Instant t2 = Instant.parse("2030-01-01T09:00:00Z");
        Instant t3 = Instant.parse("2030-01-01T12:00:00Z");
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id, cruise_id, schedule_revision, status, revision,
                    requested_by, requested_at, updated_at, workflow_version)
                VALUES (?, ?, ?, 'RETURNED', 1, ?, ?, ?, 'V2'),
                       (?, ?, ?, 'CANCELLED', 1, ?, ?, ?, 'V2')
                """,
                returnedId, cruiseId, revision(), crm.getUserId(), Timestamp.from(t1), Timestamp.from(t3),
                cancelledId, cruiseId, revision(), crm.getUserId(), Timestamp.from(t3), Timestamp.from(t3));

        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staffingApproval").value(Matchers.nullValue()));

        UUID activeId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id, cruise_id, schedule_revision, status, revision,
                    requested_by, requested_at, updated_at, workflow_version)
                VALUES (?, ?, ?, 'PENDING_ASM', 2, ?, ?, ?, 'V2')
                """, activeId, cruiseId, revision(), crm.getUserId(), Timestamp.from(t2), Timestamp.from(t2));

        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staffingApproval.requestId").value(activeId.toString()))
                .andExpect(jsonPath("$.data.staffingApproval.status").value("PENDING_ASM"))
                .andExpect(jsonPath("$.data.staffingApproval.revision").value(2))
                .andExpect(jsonPath("$.data.staffingApproval.workflowVersion").value("V2"));
    }

    @Test void staffingApprovalSummaryOrdersByRequestedAtNotUpdatedAt() throws Exception {
        var crm = actor(Role.CRUISE_MANAGER);
        jdbc.update("UPDATE \"Cruise\" SET preparation_coordinator_id=? WHERE cruise_id=?", crm.getUserId(), cruiseId);
        String auth = token(crm);

        // Temporarily relax the single-open-request index inside this rolled-back test transaction
        // so we can directly prove ORDER BY requested_at DESC, request_id DESC over multiple open rows.
        jdbc.execute("DROP INDEX staffing_one_open_request_per_cruise");

        UUID olderId = UUID.fromString("ffffffff-0000-4000-8000-000000000001");
        UUID newerLowerId = UUID.fromString("11111111-0000-4000-8000-000000000001");
        UUID newerHigherId = UUID.fromString("eeeeeeee-0000-4000-8000-000000000001");
        Instant t1 = Instant.parse("2030-01-01T08:00:00Z");
        Instant t2 = Instant.parse("2030-01-01T09:00:00Z");
        Instant t3 = Instant.parse("2030-01-01T15:00:00Z");

        // Older request was updated AFTER the newer request; requested_at must still win.
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id, cruise_id, schedule_revision, status, revision,
                    requested_by, requested_at, updated_at, workflow_version)
                VALUES (?, ?, ?, 'PENDING_ASM', 1, ?, ?, ?, 'V2'),
                       (?, ?, ?, 'SENT_TO_HR', 3, ?, ?, ?, 'V2')
                """,
                olderId, cruiseId, revision(), crm.getUserId(), Timestamp.from(t1), Timestamp.from(t3),
                newerLowerId, cruiseId, revision(), crm.getUserId(), Timestamp.from(t2), Timestamp.from(t2));

        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staffingApproval.requestId").value(newerLowerId.toString()))
                .andExpect(jsonPath("$.data.staffingApproval.status").value("SENT_TO_HR"));

        // Tie-break on identical requested_at must pick the higher request_id DESC.
        jdbc.update("""
                INSERT INTO "StaffingRequest" (request_id, cruise_id, schedule_revision, status, revision,
                    requested_by, requested_at, updated_at, workflow_version)
                VALUES (?, ?, ?, 'PENDING_SHIP_REVIEW', 4, ?, ?, ?, 'V2')
                """, newerHigherId, cruiseId, revision(), crm.getUserId(), Timestamp.from(t2), Timestamp.from(t1));

        mvc.perform(get("/cruise-plans/{id}", cruiseId).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.staffingApproval.requestId").value(newerHigherId.toString()))
                .andExpect(jsonPath("$.data.staffingApproval.status").value("PENDING_SHIP_REVIEW"));
    }
}
