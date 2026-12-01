package com.casms.booking.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.casms.booking.cancellation.entity.CancellationCase.Scenario;
import com.casms.booking.cancellation.entity.CancellationCase.Status;
import com.casms.booking.cancellation.service.CancellationWorkflowService;
import com.casms.booking.dto.request.BookingCreateRequest;
import com.casms.booking.dto.request.BookingQuoteRequest;
import com.casms.booking.dto.request.PassengerBookingItemRequest;
import com.casms.booking.dto.request.PassengerQuoteItem;
import com.casms.booking.repository.BookingRepository;
import com.casms.ship.dto.request.CruisePricingPolicyRequest;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruisePricingPolicyService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.RolePermissionRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.repository.CruiseRepository;
import com.casms.payment.dto.request.RefundLineRequest;
import org.springframework.security.access.AccessDeniedException;
import com.casms.common.exception.BusinessException;
import com.casms.payment.dto.request.RefundCreateRequest;
import com.casms.payment.service.RefundService;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "CASMS_CANCELLATION_TEST_URL",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/casms_cancellation_check")
@SpringBootTest(properties = {
        "spring.datasource.url=${CASMS_CANCELLATION_TEST_URL}",
        "spring.flyway.url=${CASMS_CANCELLATION_TEST_URL}",
        "casms.booking.cancellation-workflow.enabled=true"
})
@ActiveProfiles("cancellation-test")
@AutoConfigureMockMvc
class CommercialTermsPostgresTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BookingRepository bookings;
    @Autowired private TransactionTemplate transaction;
    @Autowired private RefundService refunds;
    @Autowired private CruiseRepository cruises;
    @Autowired private CancellationWorkflowService cancellations;
    @Autowired private RolePermissionRepository permissions;
    @Autowired private MockMvc mvc;
    @Autowired private BookingService bookingService;
    @Autowired private CruisePricingPolicyService pricing;
    @SpyBean private CruiseMainflowService mainflow;

    @Test
    void preservesSnapshotWhileBookingChangesAndRollsBackRejectedMutation() {
        transaction.executeWithoutResult(status -> {
            var fixture = seedBookingContext();
            UUID booking = createBooking(fixture.user(), fixture.cruise(), "{\"schemaVersion\":1}");
            UUID legacy = createBooking(fixture.user(), fixture.cruise(), null);

            assertNull(bookings.findById(legacy).orElseThrow().getCommercialTermsSnapshot());
            var row = bookings.findById(booking).orElseThrow();
            assertTrue(row.getCommercialTermsSnapshot().contains("schemaVersion"));
            row.setCancellationReason("Fixture note");
            bookings.saveAndFlush(row);

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    UPDATE "Booking" SET commercial_terms_snapshot = '{"schemaVersion":2}'::jsonb
                    WHERE booking_id = ?
                    """, booking));
            status.setRollbackOnly();
        });
    }

    @Test
    void concurrentManualRefundRequestsCannotBothReserveTheSamePayment() throws Exception {
        var fixture = seedBookingContext();
        UUID booking = createBooking(fixture.user(), fixture.cruise(), null);
        UUID payment = createPayment(booking);

        var entered = new CountDownLatch(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> reserve(payment, null, entered));
            var second = workers.submit(() -> reserve(payment, null, entered));
            var results = new java.util.HashSet<>(java.util.List.of(
                    first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)));
            assertEquals(java.util.Set.of("RESERVED", "REFUND_EXCEEDS_PAYMENT"), results);
        }
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM \"Refund\" WHERE original_payment_id = ?", Long.class, payment));
    }

    @Test
    void sameInvoiceLineIsReservedOnlyOnceAcrossDifferentPayments() throws Exception {
        var fixture = seedBookingContext();
        UUID booking = createBooking(fixture.user(), fixture.cruise(), null);
        UUID firstPayment = createPayment(booking);
        UUID secondPayment = createPayment(booking);
        UUID invoice = jdbc.queryForObject("""
                INSERT INTO "Invoice"(invoice_id, booking_id, invoice_reference, document_type, version_no,
                    issued_at, source_cutoff_at, currency, snapshot_total_amount, snapshot_net_amount_due, status)
                VALUES (gen_random_uuid(), ?, ?, 'BookingInvoice', 1, now(), now(), 'USD', 100, 100, 'Issued')
                RETURNING invoice_id
                """, UUID.class, booking, UUID.randomUUID().toString());
        UUID line = jdbc.queryForObject("""
                INSERT INTO "InvoiceLine"(invoice_line_id, invoice_id, line_no, description_snapshot, quantity_snapshot,
                    base_amount_snapshot, tax_amount_snapshot, total_amount_snapshot, booking_fare_amount_snapshot)
                VALUES (gen_random_uuid(), ?, 1, 'Test fare', 1, 100, 0, 100, 100)
                RETURNING invoice_line_id
                """, UUID.class, invoice);
        var entered = new CountDownLatch(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> reserve(firstPayment, line, entered));
            var second = workers.submit(() -> reserve(secondPayment, line, entered));
            var results = new java.util.HashSet<>(java.util.List.of(
                    first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)));
            assertEquals(java.util.Set.of("RESERVED", "REFUND_LINE_EXCEEDS_BALANCE"), results);
        }
    }

    @Test
    void cancellationIsScopedIdempotentAndAppliesOnlyAfterFinanceApproval() {
        var fixture = seedBookingContext();
        UUID id = createBooking(fixture.user(), fixture.cruise(), null);
        var inventory = seedCancellationInventory(id, fixture.user());
        var owner = principal(fixture.user(), Role.PASSENGER);
        var outsider = principal(seedBookingContext().user(), Role.PASSENGER);
        var finance = principal(seedBookingContext().user(), Role.FINANCE_OFFICER);
        var request = cancellations.request(id, Scenario.CUSTOMER, "Fixture request", null, "repeat", owner);
        assertEquals(Status.PENDING_FINANCE, request.status());
        assertBookingEffects(id, inventory, false);
        assertEquals(request.caseId(), cancellations.request(
                id, Scenario.CUSTOMER, "Fixture request", null, "repeat", owner).caseId());
        assertThrows(AccessDeniedException.class, () -> cancellations.history(id, outsider));
        assertThrows(AccessDeniedException.class, () -> cancellations.transition(
                request.caseId(), "approve", request.revision(), "Unauthorised", owner));
        var completed = cancellations.transition(request.caseId(), "approve", request.revision(), "Reviewed", finance);
        assertEquals(Status.COMPLETED, completed.status());
        assertBookingEffects(id, inventory, true);
        var releasedAt = jdbc.queryForObject(
                "SELECT valid_to FROM \"CabinAssignment\" WHERE cabin_assignment_id=?", java.sql.Timestamp.class,
                inventory.assignment());
        assertEquals("CANCELLATION_STALE_REVISION", assertThrows(BusinessException.class, () ->
                cancellations.transition(request.caseId(), "approve", request.revision(), "Replay", finance)).getCode());
        assertEquals(releasedAt, jdbc.queryForObject(
                "SELECT valid_to FROM \"CabinAssignment\" WHERE cabin_assignment_id=?", java.sql.Timestamp.class,
                inventory.assignment()));
    }

    @Test
    void rejectedAndWithdrawnCasesPreserveCabinContractAndHistory() {
        var fixture = seedBookingContext();
        UUID booking = createBooking(fixture.user(), fixture.cruise(), null);
        var inventory = seedCancellationInventory(booking, fixture.user());
        var owner = principal(fixture.user(), Role.PASSENGER);
        var finance = principal(seedBookingContext().user(), Role.FINANCE_OFFICER);
        var first = cancellations.request(booking, Scenario.CUSTOMER, "First request", null, "first", owner);
        var rejected = cancellations.transition(first.caseId(), "reject", first.revision(), "Finance reason", finance);
        assertEquals(Status.REJECTED, rejected.status());
        assertEquals("Finance reason", rejected.decisionReason());
        assertBookingEffects(booking, inventory, false);
        var second = cancellations.request(booking, Scenario.CUSTOMER, "Second request", null, "second", owner);
        assertEquals(Status.WITHDRAWN,
                cancellations.transition(second.caseId(), "withdraw", second.revision(), null, owner).status());
        assertEquals(java.util.List.of(Status.WITHDRAWN, Status.REJECTED),
                cancellations.history(booking, owner).stream().map(CancellationWorkflowService.CaseView::status).toList());
        assertBookingEffects(booking, inventory, false);
    }

    @Test
    void incidentCancellationRequiresAssignedOpsEvidenceBeforeFinanceApproval() {
        var fixture = seedBookingContext();
        UUID booking = createBooking(fixture.user(), fixture.cruise(), null);
        var inventory = seedCancellationInventory(booking, fixture.user());
        var agent = principal(seedBookingContext().user(), Role.BOOKING_AGENT);
        var ops = principal(seedBookingContext().user(), Role.OPERATIONS_MANAGER);
        var unrelatedOps = principal(seedBookingContext().user(), Role.OPERATIONS_MANAGER);
        var finance = principal(seedBookingContext().user(), Role.FINANCE_OFFICER);
        jdbc.update("UPDATE \"Cruise\" SET ship_id=? WHERE cruise_id=?", inventory.ship(), fixture.cruise());
        UUID issue = jdbc.queryForObject("""
                INSERT INTO "OperationalIssue"(issue_id, issue_code, cruise_id, ship_id, issue_type, severity,
                    description, reported_at, status, reported_by, assigned_to, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'WEATHER', 'HIGH', 'Test weather incident', now(),
                    'OPEN', ?, ?, now(), now()) RETURNING issue_id
                """, UUID.class, "QA-" + UUID.randomUUID().toString().substring(0, 12),
                fixture.cruise(), inventory.ship(), ops.getUserId(), ops.getUserId());
        assertThrows(AccessDeniedException.class, () -> cancellations.request(
                booking, Scenario.OPERATIONAL_DISRUPTION, "Test incident", issue, "incident", agent));
        jdbc.update("""
                INSERT INTO "CruiseStaff"(cruise_staff_id, cruise_id, user_id, role_in_cruise, status)
                VALUES (gen_random_uuid(), ?, ?, 'BOOKING_AGENT', 'ACTIVE')
                """, fixture.cruise(), agent.getUserId());
        var pending = cancellations.request(
                booking, Scenario.OPERATIONAL_DISRUPTION, "Test incident", issue, "incident", agent);
        assertEquals(Status.PENDING_OPS, pending.status());
        assertTrue(cancellations.queue(0, 20, issue, unrelatedOps).isEmpty());
        assertEquals(pending.caseId(), cancellations.queue(0, 20, issue, ops).getContent().getFirst().caseId());
        assertEquals(pending.caseId(), cancellations.queue(0, 20, null, ops).getContent().getFirst().caseId());
        assertThrows(AccessDeniedException.class, () ->
                cancellations.transition(pending.caseId(), "verify", pending.revision(), null, unrelatedOps));
        assertThrows(BusinessException.class, () ->
                cancellations.transition(pending.caseId(), "approve", pending.revision(), "Decision", finance));
        assertEquals("CANCELLATION_ISSUE_NOT_VERIFIED", assertThrows(BusinessException.class, () ->
                cancellations.transition(pending.caseId(), "verify", pending.revision(), null, ops)).getCode());
        assertBookingEffects(booking, inventory, false);
        jdbc.update("""
                UPDATE "OperationalIssue" SET verified_at=now(), verified_by=?, resolution='Fixture resolution'
                WHERE issue_id=?
                """, ops.getUserId(), issue);
        var reviewed = cancellations.transition(pending.caseId(), "verify", pending.revision(), null, ops);
        assertEquals(Status.PENDING_FINANCE, reviewed.status());
        assertBookingEffects(booking, inventory, false);
        assertEquals(Status.COMPLETED, cancellations.transition(
                reviewed.caseId(), "approve", reviewed.revision(), "Finance approved", finance).status());
        assertBookingEffects(booking, inventory, true);
    }

    @Test
    void concurrentIntakeAllowsOnlyOneActiveCase() throws Exception {
        var fixture = seedBookingContext();
        UUID booking = createBooking(fixture.user(), fixture.cruise(), null);
        var owner = principal(fixture.user(), Role.PASSENGER);
        var entered = new CountDownLatch(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<String> intake = () -> {
                entered.countDown();
                await(entered);
                try {
                    cancellations.request(booking, Scenario.CUSTOMER, "Fixture request", null,
                            UUID.randomUUID().toString(), owner);
                    return "CREATED";
                } catch (BusinessException conflict) {
                    return conflict.getCode();
                }
            };
            var first = workers.submit(intake);
            var second = workers.submit(intake);
            var outcomes = new java.util.HashSet<>(java.util.List.of(
                    first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)));
            assertEquals(java.util.Set.of("CREATED", "CANCELLATION_ALREADY_ACTIVE"), outcomes);
        }
        assertEquals(1, cancellations.history(booking, owner).size());
    }

    @Test
    void competingCruiseTermsWriteWaitsForCommitLock() throws Exception {
        var fixture = seedBookingContext();
        var locked = new CountDownLatch(1);
        var writerStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var commitment = workers.submit(() -> transaction.executeWithoutResult(status -> {
                cruises.findByIdForUpdate(fixture.cruise()).orElseThrow();
                locked.countDown();
                await(release);
            }));
            var publication = workers.submit(() -> {
                await(locked);
                writerStarted.countDown();
                return jdbc.update("UPDATE \"Cruise\" SET updated_at=now() WHERE cruise_id=?", fixture.cruise());
            });
            try {
                await(writerStarted);
                assertThrows(java.util.concurrent.TimeoutException.class, () -> publication.get(300, TimeUnit.MILLISECONDS));
            } finally {
                release.countDown();
            }
            commitment.get(10, TimeUnit.SECONDS);
            assertEquals(1, publication.get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void guestCommitRollsBackQuoteAndInventoryThenRetriesWithTheSameTerms() {
        var fixture = seedCommercialCruise();
        var quote = bookingService.createQuote(BookingQuoteRequest.builder().cruiseId(fixture.context().cruise())
                .currency("USD").passengers(List.of(new PassengerQuoteItem(fixture.cabin(), null))).build(), null);
        var request = bookingRequest(fixture);
        request.setQuoteId(quote.getQuoteId());
        request.setQuoteGuestToken(quote.getGuestToken());

        UUID rolledBack = transaction.execute(status -> {
            var created = bookingService.createBooking(request, null);
            assertNotNull(bookings.findById(created.getBookingId()).orElseThrow().getCommercialTermsSnapshot());
            status.setRollbackOnly();
            return created.getBookingId();
        });
        assertFalse(bookings.existsById(rolledBack));
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM \"BookingQuote\" WHERE quote_id=?",
                String.class, quote.getQuoteId()));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM \"CabinAssignment\" WHERE cabin_id=?",
                Long.class, fixture.cabin()));

        var committed = bookingService.createBooking(request, null);
        assertEquals(0, quote.getTotalAmount().compareTo(committed.getAgreedFareAmount()));
        assertEquals(0, quote.getDepositAmount().compareTo(committed.getRequiredDepositAmount()));
        assertEquals("COMMITTED", jdbc.queryForObject("SELECT status FROM \"BookingQuote\" WHERE quote_id=?",
                String.class, quote.getQuoteId()));
        assertTrue(bookings.findById(committed.getBookingId()).orElseThrow().getCommercialTermsSnapshot()
                .contains(quote.getQuoteId().toString()));
    }

    @Test
    void pricingRevisionBlocksBookingCommitAndPreservesAcceptedSnapshot() throws Exception {
        var fixture = seedCommercialCruise();
        var staff = principal(fixture.context().user(), Role.ADMIN);
        var direct = bookingService.createBooking(bookingRequest(fixture), staff);
        String acceptedSnapshot = bookings.findById(direct.getBookingId()).orElseThrow().getCommercialTermsSnapshot();
        assertNotNull(acceptedSnapshot);
        assertTrue(acceptedSnapshot.contains("MVP-V1"));

        var quoteRequest = BookingQuoteRequest.builder().cruiseId(fixture.context().cruise())
                .currency("USD").passengers(List.of(new PassengerQuoteItem(fixture.cabin(), null))).build();
        quoteRequest.setCurrency("VND");
        assertEquals("CURRENCY_MISMATCH", assertThrows(BusinessException.class,
                () -> bookingService.createQuote(quoteRequest, null)).getCode());
        quoteRequest.setCurrency("USD");
        var quote = bookingService.createQuote(quoteRequest, null);
        assertFalse(quote.getGuestToken().isBlank());
        var commitRequest = bookingRequest(fixture);
        commitRequest.setQuoteId(quote.getQuoteId());
        commitRequest.setQuoteGuestToken(quote.getGuestToken());

        var maker = principal(seedBookingContext().user(), Role.CRUISE_MANAGER);
        var draftRequest = new CruisePricingPolicyRequest();
        draftRequest.setExpectedRevision(1L);
        draftRequest.setCurrency("USD");
        draftRequest.setInteriorBaseFare(new BigDecimal("200"));
        draftRequest.setPortFeePerPassenger(BigDecimal.ZERO);
        draftRequest.setTaxRate(BigDecimal.ZERO);
        draftRequest.setDepositPercentage(new BigDecimal("0.30"));
        draftRequest.setFinalPaymentDueDays(5);
        draftRequest.setFullPaymentCutoffDays(4);

        var revised = new CountDownLatch(1);
        var committingPid = new CompletableFuture<Integer>();
        var publish = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var revision = workers.submit(() -> {
                SecurityContextHolder.getContext().setAuthentication(asUser(maker));
                try {
                    transaction.executeWithoutResult(status -> {
                        assertEquals(2L, pricing.savePricingPolicy(
                                fixture.context().cruise(), draftRequest, maker.getUserId()).getRevision());
                        revised.countDown();
                        await(publish);
                    });
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            var committing = workers.submit(() -> {
                await(revised);
                return assertThrows(BusinessException.class, () -> transaction.execute(status -> {
                    committingPid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return bookingService.createBooking(commitRequest, null);
                })).getCode();
            });
            try {
                int pid = committingPid.get(10, TimeUnit.SECONDS);
                awaitPostgresBlock(pid);
                assertFalse(committing.isDone());
            } finally {
                publish.countDown();
            }
            revision.get(10, TimeUnit.SECONDS);
            assertEquals("QUOTE_INVALIDATED", committing.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM \"Booking\" WHERE cruise_id=?",
                Long.class, fixture.context().cruise()));
        assertEquals(acceptedSnapshot,
                bookings.findById(direct.getBookingId()).orElseThrow().getCommercialTermsSnapshot());
    }

    private void awaitPostgresBlock(int pid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0",
                    Boolean.class, pid))) return;
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        fail("Booking transaction did not wait on the pricing revision");
    }

    private record CommercialCruise(BookingContext context, UUID cabin) {}

    private CommercialCruise seedCommercialCruise() {
        var fixture = seedBookingContext();
        UUID ship = seedShip();
        UUID cabin = seedCabin(ship);
        jdbc.update("""
                UPDATE "Cruise" SET ship_id=?, status='PUBLISHED', opened_for_sale_at=now(), sale_currency='USD'
                WHERE cruise_id=?
                """, ship, fixture.cruise());
        jdbc.update("""
                INSERT INTO "Itinerary"(itinerary_id, cruise_id, start_date, end_date, itinerary_type, status,
                    created_at, updated_at)
                VALUES (gen_random_uuid(), ?, current_date + 10, current_date + 12, 'ROUND_TRIP',
                    'OPEN_FOR_SALE', now(), now())
                """, fixture.cruise());
        jdbc.update("""
                INSERT INTO "CruisePricingPolicy"(cruise_id, policy_version, revision, currency, interior_base_fare,
                    port_fee_per_passenger, tax_rate, deposit_percentage, final_payment_due_days,
                    full_payment_cutoff_days, status, approved_by, approved_at)
                VALUES (?, 'MVP-V1', 1, 'USD', 100, 5, 0.10, 0.30, 5, 4, 'APPROVED', ?, now())
                """, fixture.cruise(), fixture.user());
        // Departure readiness belongs to the sale lifecycle. The real Booking and pricing services
        // still resolve terms, lock rows, check quote ownership and persist their own changes.
        org.mockito.Mockito.doNothing().when(mainflow).requireBookable(fixture.cruise());
        return new CommercialCruise(fixture, cabin);
    }

    private BookingCreateRequest bookingRequest(CommercialCruise fixture) {
        var passenger = new PassengerBookingItemRequest();
        passenger.setFullName("MVP Test Passenger");
        passenger.setEmail("mvp-" + UUID.randomUUID() + "@example.invalid");
        passenger.setCabinId(fixture.cabin());
        var request = new BookingCreateRequest();
        request.setCruiseId(fixture.context().cruise());
        request.setCurrency("USD");
        request.setPassengers(List.of(passenger));
        return request;
    }

    @Test
    void enabledApiDisablesDirectCancelAndScopesHistoryAndApproval() throws Exception {
        var fixture = seedBookingContext();
        UUID id = createBooking(fixture.user(), fixture.cruise(), null);
        var owner = principal(fixture.user(), Role.PASSENGER);
        var outsider = principal(seedBookingContext().user(), Role.PASSENGER);
        var finance = principal(seedBookingContext().user(), Role.FINANCE_OFFICER);
        String bookingPath = "/booking/" + id;
        mvc.perform(post(bookingPath + "/cancel").with(authentication(asUser(owner)))
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"Fixture request"}
                        """)).andExpect(status().isConflict());
        mvc.perform(get(bookingPath + "/cancellations")).andExpect(status().is4xxClientError());
        mvc.perform(post(bookingPath + "/cancellations").with(authentication(asUser(owner)))
                .header("Idempotency-Key", "api-fixture")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"scenario":"CUSTOMER","reason":"Fixture request"}
                        """)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_FINANCE"));
        mvc.perform(get(bookingPath + "/cancellations").with(authentication(asUser(outsider))))
                .andExpect(status().isForbidden());
        var cancellation = cancellations.history(id, owner).getFirst();
        String approvalPath = "/cancellations/" + cancellation.caseId() + "/approve";
        String decision = """
                {"revision":%d,"reason":"Finance approved"}
                """.formatted(cancellation.revision());
        mvc.perform(post(approvalPath).with(authentication(asUser(owner))).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(decision)).andExpect(status().isForbidden());
        mvc.perform(post(approvalPath).with(authentication(asUser(finance))).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(decision)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));
    }

    private static UsernamePasswordAuthenticationToken asUser(CasmsPrincipal actor) {
        return UsernamePasswordAuthenticationToken.authenticated(actor, null, actor.getAuthorities());
    }

    @Test
    void reportEndpointsUseSeparateRolesAndAuditTheExportedFilter() throws Exception {
        var ops = principal(seedBookingContext().user(), Role.OPERATIONS_MANAGER);
        var finance = principal(seedBookingContext().user(), Role.FINANCE_OFFICER);
        String regulationPath = "/operational-regulations/compliance-summary";
        String at = "2026-11-18T00:00:00Z";
        mvc.perform(get(regulationPath).with(authentication(asUser(finance))).param("at", at))
                .andExpect(status().isForbidden());
        mvc.perform(get(regulationPath).with(authentication(asUser(ops))).param("at", at).param("scope", "SHIP"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].scope").value("SHIP"));
        mvc.perform(post(regulationPath + "/export").with(authentication(asUser(ops))).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"at":"%s","scope":"SHIP"}
                        """.formatted(at))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.containsString("\r\nSHIP,")));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM audit_log
                WHERE actor_user_id=? AND action='REGULATION_COMPLIANCE_EXPORT' AND detail LIKE '%scope SHIP'
                """, Long.class, ops.getUserId()));
        mvc.perform(get("/refunds/report").with(authentication(asUser(finance)))
                .param("from", "2026-11-01T00:00:00Z").param("until", "2026-12-01T00:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        mvc.perform(get("/refunds/report").with(authentication(asUser(ops)))
                .param("from", "2026-11-01T00:00:00Z").param("until", "2026-12-01T00:00:00Z"))
                .andExpect(status().isForbidden());
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture worker did not respond");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private CasmsPrincipal principal(UUID id, Role role) {
        var user = new User();
        user.setUserId(id);
        user.setRoles(java.util.Set.of(role));
        return new CasmsPrincipal(user, permissions);
    }

    private UUID createPayment(UUID booking) {
        return jdbc.queryForObject("""
                INSERT INTO "Payment"(payment_id, booking_id, operation_type, payment_method, requested_amount,
                    confirmed_amount, currency, requested_at, confirmed_at, status, idempotency_key)
                VALUES (gen_random_uuid(), ?, 'Collect', 'Cash', 100, 100, 'USD', now(), now(), 'Confirmed', ?)
                RETURNING payment_id
                """, UUID.class, booking, UUID.randomUUID().toString());
    }

    private String reserve(UUID payment, UUID lineId, CountDownLatch entered) throws InterruptedException {
        entered.countDown();
        if (!entered.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Workers did not start");
        var request = new RefundCreateRequest();
        request.setOriginalPaymentId(payment);
        request.setIdempotencyKey(UUID.randomUUID().toString());
        request.setRefundReason("Fixture partial refund");
        request.setRequestedAmount(new BigDecimal("70"));
        if (lineId != null) {
            var line = new RefundLineRequest();
            line.setInvoiceLineId(lineId);
            line.setBaseRefundAmount(new BigDecimal("70"));
            line.setTaxRefundAmount(BigDecimal.ZERO);
            request.setLines(java.util.List.of(line));
        }
        try {
            refunds.createRefund(request);
            return "RESERVED";
        } catch (BusinessException conflict) {
            return conflict.getCode();
        }
    }

    private record BookingContext(UUID user, UUID cruise) {}

    private record CancellationInventory(UUID ship, UUID passenger, UUID assignment) {}

    private UUID seedShip() {
        return jdbc.queryForObject("""
                INSERT INTO "Ship"(ship_id, ship_code, ship_name, status, total_capacity, total_decks, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, 'Test Ship', 'DRAFT', 2, 1, now(), now()) RETURNING ship_id
                """, UUID.class, "QA-" + UUID.randomUUID().toString().substring(0, 12));
    }

    private UUID seedCabin(UUID ship) {
        UUID deck = jdbc.queryForObject("""
                INSERT INTO "Deck"(deck_id, ship_id, deck_number, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, 1, now(), now()) RETURNING deck_id
                """, UUID.class, ship);
        return jdbc.queryForObject("""
                INSERT INTO "Cabin"(cabin_id, ship_id, deck_id, cabin_number, cabin_type, capacity,
                    status, is_accessible, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, ?, '101', 'INTERIOR', 2, 'AVAILABLE', false, now(), now())
                RETURNING cabin_id
                """, UUID.class, ship, deck);
    }

    private CancellationInventory seedCancellationInventory(UUID booking, UUID user) {
        UUID ship = seedShip();
        UUID cabin = seedCabin(ship);
        UUID passenger = jdbc.queryForObject("""
                INSERT INTO "Passenger"(passenger_id, full_name, created_at)
                VALUES (gen_random_uuid(), 'Test Passenger', now()) RETURNING passenger_id
                """, UUID.class);
        UUID bookingPassenger = jdbc.queryForObject("""
                INSERT INTO "BookingPassenger"(booking_passenger_id, booking_id, passenger_id, participation_status)
                VALUES (gen_random_uuid(), ?, ?, 'Active') RETURNING booking_passenger_id
                """, UUID.class, booking, passenger);
        UUID assignment = jdbc.queryForObject("""
                INSERT INTO "CabinAssignment"(cabin_assignment_id, booking_passenger_id, cabin_id, valid_from,
                    assigned_by_user_id)
                VALUES (gen_random_uuid(), ?, ?, now(), ?) RETURNING cabin_assignment_id
                """, UUID.class, bookingPassenger, cabin, user);
        jdbc.update("""
                INSERT INTO "BookingContract"(booking_contract_id, booking_id, contract_reference, document_reference,
                    status)
                VALUES (gen_random_uuid(), ?, ?, 'Fixture contract', 'Draft')
                """, booking, UUID.randomUUID().toString());
        return new CancellationInventory(ship, bookingPassenger, assignment);
    }

    private void assertBookingEffects(UUID booking, CancellationInventory inventory, boolean cancelled) {
        assertEquals(cancelled ? "Cancelled" : "Draft",
                jdbc.queryForObject("SELECT booking_status::text FROM \"Booking\" WHERE booking_id=?", String.class, booking));
        assertEquals(cancelled ? "Cancelled" : "Draft",
                jdbc.queryForObject("SELECT status::text FROM \"BookingContract\" WHERE booking_id=?", String.class, booking));
        assertEquals(cancelled ? "Cancelled" : "Active", jdbc.queryForObject(
                "SELECT participation_status::text FROM \"BookingPassenger\" WHERE booking_passenger_id=?",
                String.class, inventory.passenger()));
        assertEquals(cancelled, jdbc.queryForObject(
                "SELECT valid_to IS NOT NULL FROM \"CabinAssignment\" WHERE cabin_assignment_id=?",
                Boolean.class, inventory.assignment()));
    }

    private BookingContext seedBookingContext() {
        UUID user = jdbc.queryForObject("""
                INSERT INTO "User"(user_id, username, password_hash, status, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, '{noop}fixture', 'ACTIVE', now(), now()) RETURNING user_id
                """, UUID.class, "terms-fixture-" + UUID.randomUUID());
        UUID port = jdbc.queryForObject("""
                INSERT INTO "Port"(port_id, port_code, port_name, country_code, time_zone_id, status, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, 'Fixture Port', 'VN', 'Asia/Ho_Chi_Minh', 'ACTIVE', now(), now())
                RETURNING port_id
                """, UUID.class, "VN-TERMS-" + UUID.randomUUID());
        UUID cruise = jdbc.queryForObject("""
                INSERT INTO "Cruise"(cruise_id, cruise_code, cruise_name, cruise_type, departure_datetime,
                  return_datetime, departure_port_id, return_port_id, status, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, 'Fixture Cruise', 'MULTI_DAYS', now() + interval '10 days',
                  now() + interval '12 days', ?, ?, 'DRAFT', now(), now()) RETURNING cruise_id
                """, UUID.class, UUID.randomUUID().toString().substring(0, 12), port, port);
        return new BookingContext(user, cruise);
    }

    private UUID createBooking(UUID user, UUID cruise, String snapshot) {
        return jdbc.queryForObject("""
                INSERT INTO "Booking"(booking_id, booking_reference, cruise_id, booked_by_user_id, booking_status,
                  agreed_fare_amount, currency, required_deposit_amount, created_at, commercial_terms_snapshot)
                VALUES (gen_random_uuid(), ?, ?, ?, 'Draft', 100, 'USD', 30, now(), CAST(? AS jsonb))
                RETURNING booking_id
                """, UUID.class, "TERMS-" + UUID.randomUUID(), cruise, user, snapshot);
    }
}
