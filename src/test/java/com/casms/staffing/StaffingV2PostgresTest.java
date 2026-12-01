package com.casms.staffing;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.pos.PosAccessService;
import com.casms.pos.PosService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.service.CruiseStaffService;
import com.casms.ship.service.CruiseStaffWorkService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.DeckServiceAssignmentService;
import com.casms.ship.service.ItineraryProgramPolicy;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "CASMS_STAFFING_PG_QA_PORT", matches = "[0-9]{4,5}")
class StaffingV2PostgresTest {
    @Test
    void selectsOnlyOpenAreasAndRequiresCrmDispatchAndApproval() {
        var source = source("casms_staffing_fresh");
        Flyway.configure().dataSource(source).load().migrate();
        var jdbc = new JdbcTemplate(source);
        var transactional = new TransactionTemplate(new DataSourceTransactionManager(source));
        var handoffs = new CruiseWorkHandoffService(jdbc, new ItineraryProgramPolicy(jdbc));
        var workflow = new StaffingWorkflowService(jdbc, handoffs, mock(PosAccessService.class),
                mock(PosService.class), mock(DeckServiceAssignmentService.class), mock(CruiseStaffService.class),
                mock(CruiseStaffWorkService.class));
        transactional.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            var fixture = seed(jdbc);
            var planner = principal(fixture.planner(), Role.CRUISE_MANAGER, "CRUISE_PREPARATION_SUBMIT");
            var ship = principal(fixture.shipManager(), Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ");
            var outsider = principal(fixture.crew(), Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ");
            var asm = principal(user(jdbc, "ACTIVITY_SERVICE_MANAGER"), Role.ACTIVITY_SERVICE_MANAGER, "TOUR_PACKAGE_MANAGE");
            jdbc.update("""
                    INSERT INTO "CruiseServiceLocationRequest"
                        (cruise_id,service_id,deck_id,requested_by,note,status)
                    SELECT ?,?,deck_id,?,'Phục vụ nhóm khách ASM','PENDING'
                    FROM "ShipModelObject" WHERE ship_model_object_id=?
                    """, fixture.cruise(), fixture.service(), asm.getUserId(), fixture.open());
            var hr = principal(fixture.hr(), Role.HR_MANAGER, "CRUISE_STAFF_ASSIGN");
            var ops = principal(fixture.ops(), Role.OPERATIONS_MANAGER, "CRUISE_VALIDATE");
            long sourceRevision = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?",
                    Long.class, fixture.cruise());
            var start = workflow.submit(fixture.cruise(),
                    new StaffingWorkflowService.CreateRequest(sourceRevision, List.of()), planner);
            assertEquals("PENDING_ASM", start.status());
            assertEquals("V2", start.workflowVersion());
            var id = start.id();
            assertFalse(workflow.inbox(ship).stream().anyMatch(row -> row.id().equals(id)));
            var asmTask = handoffs.inbox(asm).stream().filter(task -> fixture.cruise().equals(task.cruiseId()))
                    .findFirst().orElseThrow();
            var accepted = handoffs.respond(fixture.cruise(), CruiseWorkHandoffService.Group.ASM,
                    CruiseWorkHandoffService.Action.ACCEPT, asmTask.revision(), null, asm);
            jdbc.queryForList("SELECT invalidate_staffing_legacy_plan(?)", fixture.cruise());
            assertEquals("PENDING_ASM", workflow.detail(id, planner).status());
            handoffs.respond(fixture.cruise(), CruiseWorkHandoffService.Group.ASM,
                    CruiseWorkHandoffService.Action.COMPLETE, accepted.revision(), "Chương trình đã kiểm tra", asm);
            var pending = workflow.detail(id, ship);
            assertTrue(workflow.inbox(ship).stream().anyMatch(row -> row.id().equals(id)));
            assertFalse(workflow.inbox(hr).stream().anyMatch(row -> row.id().equals(id)));
            assertThrows(BusinessException.class, () -> workflow.detail(id, outsider));
            var input = new StaffingWorkflowService.ShipPlanInput(pending.revision(), List.of(fixture.open()),
                    List.of());
            assertThrows(BusinessException.class, () -> workflow.saveShipPlan(id, input, hr));
            var draft = workflow.saveShipPlan(id, input, ship);
            assertEquals(List.of(fixture.open()), draft.request().activeAreaIds());
            assertTrue(draft.canReturnToAsm());
            assertEquals(new StaffingWorkflowService.ServiceProposal("Boong 1", "Phục vụ nhóm khách ASM", "PENDING"),
                    draft.plannedServices().getFirst().proposal());
            assertThrows(BusinessException.class, () -> workflow.saveShipPlan(id, input, ship));
            assertEquals("STAFFING_SHIP_PLAN_INCOMPLETE", assertThrows(BusinessException.class,
                    () -> workflow.transition(id, "SHIP_CHECKED", review(draft.request()), ship)).getCode());
            var placed = workflow.placeAreaPos(id, fixture.open(),
                    new StaffingWorkflowService.AreaPosInput(fixture.pos(), draft.request().revision()), ship);
            assertEquals("STAFFING_SHIP_PLAN_INCOMPLETE", assertThrows(BusinessException.class,
                    () -> workflow.transition(id, "SHIP_CHECKED", review(placed.request()), ship)).getCode());
            var servicePlaced = workflow.placeService(id, fixture.service(), new StaffingWorkflowService.ServicePlacementInput(
                    fixture.open(), fixture.pos(), placed.request().revision()), ship);
            assertEquals(1, servicePlaced.plannedServices().getFirst().placements().size());
            var sent = workflow.transition(id, "SHIP_CHECKED", review(servicePlaced.request()), ship);
            assertEquals("SENT_TO_HR", sent.status());
            assertTrue(workflow.inbox(hr).stream().anyMatch(row -> row.id().equals(id)));
            assertThrows(BusinessException.class, () -> workflow.detail(id, ops));
            assertEquals("STAFFING_CREW_SHORTAGE", assertThrows(BusinessException.class,
                    () -> workflow.transition(id, "HR_SUBMITTED", review(sent), hr)).getCode());
            assertThrows(BusinessException.class, () -> workflow.assignServiceNeed(id, fixture.service(), fixture.shipManager(),
                    new StaffingWorkflowService.NeedAssignmentInput(sent.revision(), true), hr));
            var assigned = workflow.assignServiceNeed(id, fixture.service(), fixture.crew(),
                    new StaffingWorkflowService.NeedAssignmentInput(sent.revision(), true), hr);
            assertEquals(List.of(fixture.crew()), assigned.serviceNeeds().getFirst().assignedUserIds());
            var submitted = workflow.transition(id, "HR_SUBMITTED", review(assigned), hr);
            assertThrows(BusinessException.class, () -> workflow.transition(id, "PLANNER_CONFIRMED", review(submitted), planner));
            assertTrue(workflow.inbox(ship).stream().anyMatch(row -> row.id().equals(id)));
            assertFalse(workflow.inbox(planner).stream().anyMatch(row -> row.id().equals(id)));
            assertThrows(BusinessException.class, () -> workflow.transition(id, "SHIP_CONFIRMED", review(submitted), outsider));
            assertEquals("STAFFING_RETURN_REASON_REQUIRED", assertThrows(BusinessException.class,
                    () -> workflow.transition(id, "RETURNED", review(submitted), ship)).getCode());
            var returnedForStaffing = workflow.transition(id, "RETURNED",
                    new StaffingWorkflowService.ReviewRequest(submitted.revision(), "Đối chiếu lại phân công"), ship);
            assertEquals("SENT_TO_HR", returnedForStaffing.status());
            assertEquals(List.of(fixture.crew()), returnedForStaffing.serviceNeeds().getFirst().assignedUserIds());
            var resubmitted = workflow.transition(id, "HR_SUBMITTED", review(returnedForStaffing), hr);
            assertThrows(BusinessException.class, () -> workflow.transition(id, "SHIP_CONFIRMED", review(submitted), ship));
            var shipConfirmed = workflow.transition(id, "SHIP_CONFIRMED", review(resubmitted), ship);
            assertEquals("SHIP_CONFIRMED", shipConfirmed.status());
            assertTrue(workflow.inbox(planner).stream().anyMatch(row -> row.id().equals(id)));
            assertThrows(BusinessException.class, () -> workflow.transition(id, "OPS_APPROVED", review(shipConfirmed), ops));
            var confirmed = workflow.transition(id, "PLANNER_CONFIRMED", review(shipConfirmed), planner);
            var approved = workflow.transition(id, "OPS_APPROVED", review(confirmed), ops);
            assertEquals("OPS_APPROVED", approved.status());
            assertTrue(workflow.ready(fixture.cruise()));
            assertEquals(fixture.shipManager(), jdbc.queryForObject(
                    "SELECT ship_confirmed_by FROM \"StaffingRequest\" WHERE request_id=?", UUID.class, id));
            jdbc.update("UPDATE \"PosTerminal\" SET enabled=false WHERE terminal_id=?", fixture.pos());
            assertFalse(workflow.ready(fixture.cruise()));
            var returned = workflow.transition(id, "CRM_RETURN_SHIP",
                    new StaffingWorkflowService.ReviewRequest(approved.revision(), "Máy POS cần thay"), planner);
            assertEquals("PENDING_SHIP_REVIEW", returned.status());
            assertEquals("Máy POS cần thay", returned.returnReason());
            assertTrue(returned.serviceNeeds().getFirst().assignedUserIds().isEmpty());
            jdbc.update("""
                    UPDATE "Cruise" SET departure_datetime=departure_datetime+interval '1 minute' WHERE cruise_id=?
                    """, fixture.cruise());
            assertEquals("CANCELLED", workflow.detail(id, planner).status());
        });
    }

    @Test
    void concurrentEditorsCannotSaveTheSameRevisionTwice() throws Exception {
        var source = source("casms_staffing_fresh");
        Flyway.configure().dataSource(source).load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var handoffs = new CruiseWorkHandoffService(jdbc, new ItineraryProgramPolicy(jdbc));
        var workflow = new StaffingWorkflowService(jdbc, handoffs, mock(PosAccessService.class),
                mock(PosService.class), mock(DeckServiceAssignmentService.class), mock(CruiseStaffService.class),
                mock(CruiseStaffWorkService.class));
        var fixture = seed(jdbc);
        jdbc.update("""
                INSERT INTO "CruiseWorkHandoff"(cruise_id,work_group,requested_by,request_text,status)
                VALUES (?,'ASM',?,'QA program','COMPLETED')
                """, fixture.cruise(), fixture.planner());
        var planner = principal(fixture.planner(), Role.CRUISE_MANAGER, "CRUISE_PREPARATION_SUBMIT");
        var ship = principal(fixture.shipManager(), Role.SHIP_MANAGER, "CRUISE_PREPARATION_READ");
        long revision = jdbc.queryForObject("SELECT revision FROM \"Cruise\" WHERE cruise_id=?",
                Long.class, fixture.cruise());
        var request = tx.execute(status -> workflow.submit(fixture.cruise(),
                new StaffingWorkflowService.CreateRequest(revision, List.of()), planner));
        assertNotNull(request);
        assertEquals("PENDING_SHIP_REVIEW", request.status());
        var input = new StaffingWorkflowService.ShipPlanInput(request.revision(), List.of(fixture.open()),
                List.of(new StaffingWorkflowService.NeedInput(fixture.open(), "ONBOARD_STAFF", 1)));
        var ready = new CountDownLatch(2);
        var write = new CountDownLatch(1);
        Callable<String> editor = () -> {
            ready.countDown();
            assertTrue(write.await(10, TimeUnit.SECONDS));
            try {
                tx.executeWithoutResult(status -> workflow.saveShipPlan(request.id(), input, ship));
                return "SAVED";
            } catch (BusinessException error) {
                return error.getCode();
            }
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(editor);
            var second = workers.submit(editor);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            write.countDown();
            assertEquals(List.of("SAVED", "STAFFING_REVISION_CONFLICT"),
                    List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)).stream().sorted().toList());
        }
        assertEquals(request.revision() + 1, workflow.detail(request.id(), planner).revision());
    }

    @Test
    void upgradesV135AndPreservesLegacyRequest() {
        var source = source("casms_staffing_upgrade");
        Flyway.configure().dataSource(source).target("135").load().migrate();
        var jdbc = new JdbcTemplate(source);
        var fixture = seed(jdbc);
        UUID request = jdbc.queryForObject("""
                INSERT INTO "StaffingRequest" (cruise_id,schedule_revision,requested_by,status,revision,
                    ship_review_workflow,asm_program_workflow)
                VALUES (?,0,?,'SENT_TO_HR',7,true,true) RETURNING request_id
                """, UUID.class, fixture.cruise(), fixture.planner());
        var upgraded = Flyway.configure().dataSource(source).load();
        upgraded.migrate();
        upgraded.validate();
        assertEquals("144", upgraded.info().current().getVersion().getVersion());
        assertEquals("LEGACY|SENT_TO_HR|7", jdbc.queryForObject("""
                SELECT concat_ws('|',workflow_version,status,revision) FROM "StaffingRequest" WHERE request_id=?
                """, String.class, request));
    }

    private DriverManagerDataSource source(String database) {
        String prefix = System.getenv("CASMS_STAFFING_PG_QA_DATABASE_PREFIX");
        if (prefix != null && prefix.matches("[a-z0-9_]+")) {
            database = prefix + (database.endsWith("_upgrade") ? "_upgrade" : "_fresh");
        }
        return new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"
                + System.getenv("CASMS_STAFFING_PG_QA_PORT") + "/" + database, "postgres",
                System.getenv().getOrDefault("CASMS_STAFFING_PG_QA_PASSWORD", "staffing_test_local"));
    }

    private StaffingWorkflowService.ReviewRequest review(StaffingWorkflowService.Snapshot snapshot) {
        return new StaffingWorkflowService.ReviewRequest(snapshot.revision(), null);
    }

    private CasmsPrincipal principal(UUID id, Role role, String permission) {
        var actor = mock(CasmsPrincipal.class);
        when(actor.getUserId()).thenReturn(id);
        when(actor.isEnabled()).thenReturn(true);
        when(actor.isAccountNonLocked()).thenReturn(true);
        when(actor.hasRole(role)).thenReturn(true);
        when(actor.hasAuthority(permission)).thenReturn(true);
        return actor;
    }

    private record Fixture(UUID planner, UUID shipManager, UUID hr, UUID ops, UUID crew, UUID cruise,
                           UUID open, UUID pos, UUID service) {}

    private Fixture seed(JdbcTemplate jdbc) {
        UUID planner = user(jdbc, "CRUISE_MANAGER");
        UUID shipManager = user(jdbc, "SHIP_MANAGER");
        UUID hr = user(jdbc, "HR_MANAGER");
        UUID ops = user(jdbc, "OPERATIONS_MANAGER");
        UUID crew = user(jdbc, "ONBOARD_STAFF");
        UUID ship = UUID.randomUUID();
        UUID deck = UUID.randomUUID();
        UUID port = UUID.randomUUID();
        UUID cruise = UUID.randomUUID();
        UUID open = UUID.randomUUID();
        UUID closed = UUID.randomUUID();
        UUID terminal = UUID.randomUUID();
        UUID service = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "Port"(port_id,port_name,country_code,time_zone_id,status,created_at,updated_at)
                VALUES (?,'Staffing QA Port','VN','Asia/Ho_Chi_Minh','ACTIVE',now(),now())
                """, port);
        jdbc.update("""
                INSERT INTO "Ship"(ship_id,ship_code,ship_name,status,total_capacity,total_decks,created_at,updated_at)
                VALUES (?,?,'Staffing QA Ship','READY',10,1,now(),now())
                """, ship, code(ship));
        jdbc.update("""
                INSERT INTO "Deck"(deck_id,ship_id,deck_number,created_at,updated_at) VALUES (?,?,1,now(),now())
                """, deck, ship);
        jdbc.update("""
                INSERT INTO "Cabin"(cabin_id,ship_id,deck_id,cabin_number,cabin_type,capacity,status,is_accessible,created_at,updated_at)
                VALUES (gen_random_uuid(),?,?,'001','INTERIOR',2,'AVAILABLE',false,now(),now())
                """, ship, deck);
        jdbc.update("""
                INSERT INTO "Cruise"(cruise_id,cruise_code,cruise_name,cruise_type,ship_id,
                    departure_datetime,return_datetime,departure_port_id,return_port_id,status,
                    preparation_coordinator_id,operating_budget_vnd,created_at,updated_at)
                VALUES (?,?,'Staffing QA Cruise','ONE_DAY',?,now()+interval '2 days',now()+interval '3 days',
                    ?,?,'DRAFT',?,1000,now(),now())
                """, cruise, code(cruise), ship, port, port, planner);
        var model = jdbc.queryForObject("""
                INSERT INTO "ShipModel"(ship_id,version,file_uri,file_format,status)
                VALUES (?,'1','qa.glb','glb','READY') RETURNING ship_model_id
                """, UUID.class, ship);
        jdbc.update("""
                INSERT INTO "ShipModelObject"(ship_model_object_id,ship_model_id,node_key,display_name,object_type,deck_id,area_usage)
                VALUES (?,?,'open','Open','FACILITY',?,'SERVICE'), (?,?,'closed','Closed','FACILITY',?,'SERVICE')
                """, open, model, deck, closed, model, deck);
        jdbc.update("""
                INSERT INTO "PosTerminal"(terminal_id,ship_id,area_object_id,terminal_code,terminal_name,secret_hash,permissions)
                VALUES (?,?,?,?,'QA Terminal','fixture-only',ARRAY['SERVICE_READ'])
                """, terminal, ship, open, code(terminal));
        jdbc.update("""
                INSERT INTO "PosTerminalArea"(terminal_id,area_object_id) VALUES (?,?)
                """, terminal, open);
        jdbc.update("""
                INSERT INTO "CruiseStaff"(cruise_staff_id,cruise_id,user_id,role_in_cruise,status)
                VALUES (gen_random_uuid(),?,?,'SHIP_MANAGER','ACTIVE'),
                    (gen_random_uuid(),?,?,'ONBOARD_STAFF','ACTIVE')
                """, cruise, shipManager, cruise, crew);
        jdbc.update("""
                INSERT INTO "Service"(service_id,service_code,service_name,service_type,status,requires_schedule,created_at,updated_at)
                VALUES (?,?,'QA onboard service','FOOD_BEVERAGE','ACTIVE',true,now(),now())
                """, service, code(service));
        jdbc.update("""
                INSERT INTO "ServiceOperationPolicy"(service_id,permissions) VALUES (?,ARRAY['SERVICE_READ'])
                ON CONFLICT (service_id) DO UPDATE SET permissions=excluded.permissions
                """, service);
        jdbc.update("""
                INSERT INTO "DeckServiceAssignment"(assignment_id,deck_id,service_id,created_at)
                VALUES (gen_random_uuid(),?,?,now())
                """, deck, service);
        jdbc.update("""
                INSERT INTO "AreaServiceAssignment"(assignment_id,area_object_id,service_id,inherit_permissions)
                VALUES (gen_random_uuid(),?,?,true)
                """, open, service);
        jdbc.update("""
                INSERT INTO "ServiceSchedule"(schedule_code,service_id,cruise_id,starts_at,ends_at,location,capacity)
                SELECT ?,?,cruise_id,departure_datetime+interval '1 hour',departure_datetime+interval '2 hours','Open',5
                FROM "Cruise" WHERE cruise_id=?
                """, code(service), service, cruise);
        return new Fixture(planner, shipManager, hr, ops, crew, cruise, open, terminal, service);
    }

    private UUID user(JdbcTemplate jdbc, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "User"(user_id,username,password_hash,status,created_at,updated_at)
                VALUES (?,?,'fixture-only','ACTIVE',now(),now())
                """, id, "staffing-qa-" + id);
        jdbc.update("INSERT INTO \"UserRole\"(user_id,role) VALUES (?,?)", id, role);
        return id;
    }

    private String code(UUID id) {
        return "QA" + id.toString().substring(0, 8);
    }
}
