package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import com.casms.staffing.AssignedCruiseManagers;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class CruiseServiceLocationService {
    private final CruiseRepository cruises;
    private final DeckServiceAssignmentService deckServices;
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;

    public record Option(UUID id, String name) {}
    public record ActualPlacement(UUID deckId, String deckName, UUID areaId, String areaName,
                                  UUID terminalId, String terminalName, boolean valid) {}
    public record Request(UUID serviceId, String serviceName, String deckName,
                          String status, String note, String reviewNote, long revision,
                          ActualPlacement actualPlacement, UUID proposedDeckId) {
        public Request(UUID serviceId, String serviceName, String deckName,
                       String status, String note, String reviewNote, long revision) {
            this(serviceId, serviceName, deckName, status, note, reviewNote, revision, null, null);
        }
        public Request(UUID serviceId, String serviceName, String deckName,
                       String status, String note, String reviewNote, long revision, ActualPlacement placement) {
            this(serviceId, serviceName, deckName, status, note, reviewNote, revision, placement, null);
        }
    }
    public record View(boolean canPropose, boolean canReview, List<Option> decks,
                       List<Request> requests, String operatingBudgetVnd, boolean shipAssigned,
                       UUID shipId, String deckBlocker, Long cruiseRevision,
                       UUID assignmentRequestId, boolean canAssign, String assignmentBlocker) {
        public View(boolean canPropose, boolean canReview, List<Option> decks,
                    List<Request> requests, String operatingBudgetVnd, boolean shipAssigned,
                    UUID shipId, String deckBlocker, Long cruiseRevision) {
            this(canPropose, canReview, decks, requests, operatingBudgetVnd, shipAssigned, shipId,
                    deckBlocker, cruiseRevision, null, false, null);
        }
        public View(boolean canPropose, boolean canReview, List<Option> decks,
                    List<Request> requests, String operatingBudgetVnd, boolean shipAssigned,
                    UUID shipId, String deckBlocker) {
            this(canPropose, canReview, decks, requests, operatingBudgetVnd, shipAssigned, shipId,
                    deckBlocker, null, null, false, null);
        }
    }
    public record BatchItem(UUID serviceId, UUID deckId, String note) {}
    public record RowError(UUID serviceId, String code, String message) {}
    public record BatchResult(View view, List<RowError> rowErrors) {}
    public record InboxItem(UUID cruiseId, String name, String code, long pending,
                            UUID shipId, String shipName, Instant departureAt, Instant returnAt,
                            boolean canAssign, String assignmentBlocker, UUID assignmentRequestId, UUID recipientId) {
        public InboxItem(UUID cruiseId, String name, String code, long pending,
                         UUID shipId, String shipName, Instant departureAt, Instant returnAt) {
            this(cruiseId, name, code, pending, shipId, shipName, departureAt, returnAt,
                    false, null, null, null);
        }

        public InboxItem(UUID cruiseId, String name, String code, long pending) {
            this(cruiseId, name, code, pending, null, null, null, null);
        }
    }
    public record ServiceOption(UUID id, String name, String type, Integer capacity, Integer requiredStaff, Instant createdAt) {}
    public record ServiceOptions(List<ServiceOption> content, long totalElements, int totalPages, int page) {}
    private record OpenStaffingRequest(UUID requestId, String status, boolean asmProgramWorkflow) {}

    @Transactional(readOnly = true)
    public ServiceOptions serviceOptions(UUID cruiseId, int page, int size, String keyword, CasmsPrincipal actor) {
        if (!asm(actor) || !handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden();
        if (page < 0 || size < 1 || size > 50 || page > Integer.MAX_VALUE / size)
            throw conflict("INVALID_PAGE", "Trang không hợp lệ; mỗi trang tối đa 50 dịch vụ.");
        String search = keyword == null ? "" : keyword.strip();
        if (search.length() > 200) throw conflict("INVALID_SEARCH", "Từ khóa tối đa 200 ký tự.");
        String predicate = " FROM \"Service\" s WHERE status='ACTIVE' AND (position(lower(?) in lower(service_name))>0 OR position(lower(?) in lower(service_code))>0)";
        Long count=jdbc.queryForObject("SELECT count(*)"+predicate, Long.class, search, search);
        var rows=jdbc.query("SELECT service_id,service_name,service_type,capacity,CASE WHEN requires_staff THEN default_required_staff ELSE NULL END,created_at"+predicate
                + " ORDER BY created_at DESC NULLS LAST,service_name,service_id LIMIT ? OFFSET ?",
                (rs,i)->new ServiceOption(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),
                        rs.getObject(4,Integer.class),rs.getObject(5,Integer.class),rs.getTimestamp(6)==null?null:rs.getTimestamp(6).toInstant()),
                search,search,size,page*size);
        long total=count == null ? 0 : count;
        return new ServiceOptions(rows,total,(int)((total+size-1)/size),page);
    }

    @Transactional(readOnly = true)
    public List<InboxItem> inbox(UUID actorId) {
        return jdbc.query("""
                SELECT c.cruise_id,c.cruise_name,c.cruise_code,count(*),
                       c.ship_id,s.ship_name,c.departure_datetime,c.return_datetime,
                       coalesce(staffing.status='PENDING_SHIP_REVIEW',false),
                       CASE WHEN staffing.request_id IS NULL THEN 'STAFFING_REQUEST_REQUIRED'
                            WHEN staffing.status='PENDING_ASM' THEN 'ASM_COMPLETION_REQUIRED'
                            WHEN staffing.status<>'PENDING_SHIP_REVIEW' THEN 'STAFFING_STAGE_LOCKED'
                       END, staffing.request_id
                FROM "CruiseServiceLocationRequest" r
                JOIN "Cruise" c USING(cruise_id)
                JOIN "Ship" s USING(ship_id)
                LEFT JOIN "Deck" d ON d.deck_id=r.deck_id
                LEFT JOIN LATERAL (
                    SELECT request_id,status,hr_before_ship FROM "StaffingRequest"
                    WHERE cruise_id=c.cruise_id AND status NOT IN ('CANCELLED','RETURNED')
                    ORDER BY requested_at DESC, request_id DESC LIMIT 1
                ) staffing ON true
                WHERE r.status='PENDING' AND c.status='DRAFT'
                  AND (r.deck_id IS NULL OR d.ship_id=c.ship_id)
                  AND CASE WHEN staffing.hr_before_ship THEN staffing.status='PENDING_SHIP_REVIEW' AND %s ELSE %s END
                GROUP BY c.cruise_id,c.cruise_name,c.cruise_code,c.ship_id,s.ship_name,
                         c.departure_datetime,c.return_datetime,staffing.status,staffing.request_id
                ORDER BY c.departure_datetime,c.cruise_id
                """.formatted(AssignedCruiseManagers.exists("c.cruise_id", "?", "SHIP_MANAGER"),
                        ShipManagementScope.exists("c.ship_id", "manager.user_id=?")), (rs, i) -> new InboxItem(rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getString(3), rs.getLong(4),
                        rs.getObject(5, UUID.class), rs.getString(6),
                        rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant(),
                        rs.getTimestamp(8) == null ? null : rs.getTimestamp(8).toInstant(),
                        rs.getBoolean(9), rs.getString(10), rs.getObject(11, UUID.class), actorId), actorId, actorId);
    }

    private boolean asm(CasmsPrincipal actor) {
        return actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER) && actor.hasAuthority("TOUR_PACKAGE_MANAGE");
    }

    private boolean shipManager(UUID cruiseId, CasmsPrincipal actor) {
        return actor.hasRole(Role.SHIP_MANAGER) && actor.hasAuthority("CRUISE_PREPARATION_READ")
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "Cruise" c WHERE c.cruise_id=? AND
                    CASE WHEN EXISTS (SELECT 1 FROM "StaffingRequest" req WHERE req.cruise_id=c.cruise_id
                                      AND req.hr_before_ship AND req.status NOT IN ('CANCELLED','RETURNED'))
                        THEN %s ELSE %s END)
                """.formatted(AssignedCruiseManagers.exists("c.cruise_id", "?", "SHIP_MANAGER"),
                        ShipManagementScope.exists("c.ship_id", "manager.user_id=?")),
                Boolean.class, cruiseId, actor.getUserId(), actor.getUserId()));
    }

    @Transactional(readOnly = true)
    public View view(UUID cruiseId, CasmsPrincipal actor) {
        return view(cruises.findById(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId)), actor);
    }

    private View view(Cruise cruise, CasmsPrincipal actor) {
        UUID id = cruise.getCruiseId();
        boolean proposer = asm(actor) && handoffs.mayConfigurePrograms(id, actor);
        boolean programReader = asm(actor) && handoffs.mayReadPrograms(id, actor);
        boolean reviewer = shipManager(id, actor);
        boolean handedOff = reviewer && handoffs.asmHandoffCompleted(id);
        boolean opsReview = actor.hasRole(Role.OPERATIONS_MANAGER)
                && AssignedCruiseManagers.mayReadReceivedDossier(jdbc, id, actor.getUserId());
        boolean crmCoordinator = actor.hasRole(Role.CRUISE_MANAGER)
                && AssignedCruiseManagers.isCruiseCoordinator(jdbc, id, actor.getUserId());
        if (!proposer && !programReader && !reviewer && !opsReview && !crmCoordinator) throw forbidden();
        boolean editable = cruise.getStatus() == CruiseStatus.DRAFT && cruise.getShip() != null;
        OpenStaffingRequest openStaffing = latestOpenStaffingRequest(id);
        UUID shipId = cruise.getShip() == null ? null : cruise.getShip().getShipId();
        Map<UUID, ActualPlacement> actualPlacements = new LinkedHashMap<>();
        if (openStaffing != null && shipId != null) {
            jdbc.query("""
                    SELECT sp.service_id,
                           ad.deck_id,
                           COALESCE(ad.deck_name, 'Boong ' || ad.deck_number) AS deck_name,
                           sp.area_id,
                           COALESCE(sa.area_name, 'Khu vực ' || left(sp.area_id::text, 8)) AS area_name,
                           aa.terminal_id,
                           t.terminal_name,
                           EXISTS (
                               SELECT 1 FROM "StaffingPlannedServicePlacement" valid_p
                               WHERE valid_p.cruise_id=? AND valid_p.service_id=sp.service_id
                                 AND valid_p.area_id=sp.area_id AND valid_p.terminal_id=aa.terminal_id
                           ) AS valid_placement
                    FROM "StaffingServicePlacement" sp
                    JOIN "StaffingActiveArea" aa ON aa.request_id=sp.request_id AND aa.area_id=sp.area_id
                    JOIN "ShipModelObject" o ON o.ship_model_object_id=sp.area_id AND o.cabin_id IS NULL
                    JOIN "Deck" ad ON ad.deck_id=o.deck_id AND ad.ship_id=?
                    LEFT JOIN "StaffingServingArea" sa ON sa.cruise_id=? AND sa.area_id=sp.area_id
                    LEFT JOIN "PosTerminal" t ON t.terminal_id=aa.terminal_id
                    WHERE sp.request_id=?
                    """, rs -> {
                actualPlacements.put(rs.getObject(1, UUID.class), new ActualPlacement(
                        rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getObject(4, UUID.class), rs.getString(5),
                        rs.getObject(6, UUID.class), rs.getString(7),
                        rs.getBoolean(8)));
            }, id, shipId, id, openStaffing.requestId());
        }
        var requests = reviewer && !handedOff && !programReader && !proposer ? List.<Request>of() : jdbc.query("""
                SELECT r.service_id,s.service_name,
                       CASE WHEN r.deck_id IS NULL THEN NULL ELSE coalesce(d.deck_name,'Boong ' || d.deck_number) END,
                       CASE WHEN r.deck_id IS NOT NULL AND d.ship_id IS DISTINCT FROM c.ship_id THEN 'RETURNED' ELSE r.status END,
                       r.note,CASE WHEN r.deck_id IS NOT NULL AND d.ship_id IS DISTINCT FROM c.ship_id
                           THEN 'Tour đã đổi tàu. Chọn boong trên tàu mới.' ELSE r.review_note END,r.revision,r.deck_id
                FROM "CruiseServiceLocationRequest" r JOIN "Service" s USING(service_id) LEFT JOIN "Deck" d USING(deck_id)
                JOIN "Cruise" c ON c.cruise_id=r.cruise_id
                WHERE r.cruise_id=? AND r.status<>'WITHDRAWN' ORDER BY r.requested_at DESC, r.service_id
                """, (rs, i) -> {
                    UUID svcId = rs.getObject(1, UUID.class);
                    return new Request(svcId, rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getString(6), rs.getLong(7),
                            actualPlacements.get(svcId), rs.getObject(8, UUID.class));
                }, id);
        var decks = cruise.getShip() != null ? jdbc.query("""
                SELECT deck_id,coalesce(deck_name,'Boong ' || deck_number) FROM "Deck"
                WHERE ship_id=? ORDER BY deck_number
                """, (rs, i) -> new Option(rs.getObject(1, UUID.class), rs.getString(2)),
                cruise.getShip().getShipId()) : List.<Option>of();
        var budget = cruise.getOperatingBudgetVnd();
        boolean shipAssigned = reviewer || proposer && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "Cruise" c WHERE c.cruise_id=? AND %s)
                """.formatted(ShipManagementScope.exists("c.ship_id", "true")), Boolean.class, id));
        String deckBlocker = shipId == null ? "SHIP_REQUIRED" : decks.isEmpty() ? "SHIP_DECK_REQUIRED" : null;
        UUID assignmentRequestId = openStaffing == null ? null : openStaffing.requestId();
        boolean canAssign;
        String assignmentBlocker;
        if (openStaffing == null) {
            canAssign = false;
            assignmentBlocker = "STAFFING_REQUEST_REQUIRED";
        } else if ("PENDING_ASM".equals(openStaffing.status())) {
            canAssign = false;
            assignmentBlocker = "ASM_COMPLETION_REQUIRED";
        } else if ("PENDING_SHIP_REVIEW".equals(openStaffing.status())) {
            canAssign = reviewer && editable;
            assignmentBlocker = canAssign ? null
                    : (editable ? "SHIP_MANAGER_ASSIGNMENT_REQUIRED" : "CRUISE_NOT_EDITABLE");
        } else {
            canAssign = false;
            assignmentBlocker = "STAFFING_STAGE_LOCKED";
        }
        return new View(proposer && editable, handedOff && editable, decks, requests,
                budget == null ? null : budget.toPlainString(), shipAssigned, shipId, deckBlocker,
                cruise.getRevision(), assignmentRequestId, canAssign, assignmentBlocker);
    }

    private OpenStaffingRequest latestOpenStaffingRequest(UUID cruiseId) {
        return jdbc.query("""
                SELECT request_id, status, asm_program_workflow
                FROM "StaffingRequest"
                WHERE cruise_id=? AND status NOT IN ('CANCELLED','RETURNED')
                ORDER BY requested_at DESC, request_id DESC
                LIMIT 1
                """, (rs, i) -> new OpenStaffingRequest(
                        rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3)), cruiseId)
                .stream().findFirst().orElse(null);
    }

    @Transactional
    public View propose(UUID cruiseId, UUID serviceId, UUID deckId, String note, CasmsPrincipal actor) {
        if (!asm(actor)) throw forbidden();
        Cruise cruise = lockDraft(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden();
        UUID shipId = cruise.getShip().getShipId();
        boolean validService = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Service\" WHERE service_id=? AND status='ACTIVE')",
                Boolean.class, serviceId));
        boolean validDeck = deckId == null || Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Deck\" WHERE deck_id=? AND ship_id=?)",
                Boolean.class, deckId, shipId));
        if (!validService || !validDeck) {
            throw conflict("SERVICE_LOCATION_INVALID", "Chọn dịch vụ đang hoạt động và boong gợi ý hợp lệ (hoặc để trống boong gợi ý).");
        }
        int changed = jdbc.update("""
                INSERT INTO "CruiseServiceLocationRequest" AS r
                    (cruise_id,service_id,deck_id,requested_by,note,status)
                VALUES (?,?,?,?,?,'PENDING')
                ON CONFLICT (cruise_id, service_id) DO UPDATE SET
                    deck_id=excluded.deck_id, requested_by=excluded.requested_by, requested_at=now(),
                    note=excluded.note, status='PENDING', reviewed_by=NULL, review_note=NULL, revision=r.revision+1
                WHERE r.status IN ('RETURNED','WITHDRAWN') OR (r.deck_id IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM "Deck" d WHERE d.deck_id=r.deck_id AND d.ship_id=?))
                """, cruiseId, serviceId, deckId, actor.getUserId(), note, shipId);
        if (changed == 0) throw conflict("SERVICE_LOCATION_ALREADY_SENT", "Dịch vụ này đã có đề nghị bố trí.");
        return view(cruise, actor);
    }

    @Transactional
    public View updatePending(UUID cruiseId, UUID serviceId, UUID deckId, String note,
                              long expectedRevision, CasmsPrincipal actor) {
        if (!asm(actor)) throw forbidden();
        Cruise cruise = lockDraft(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden();
        if (note == null || note.isBlank() || note.length() > 500) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_LOCATION_NOTE_REQUIRED",
                    "Nhu cầu bố trí bắt buộc nhập (tối đa 500 ký tự).");
        }
        UUID shipId = cruise.getShip().getShipId();
        if (deckId != null && !Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Deck\" WHERE deck_id=? AND ship_id=?)",
                Boolean.class, deckId, shipId))) {
            throw conflict("SERVICE_LOCATION_INVALID", "Boong gợi ý không thuộc tàu của chuyến khởi hành này.");
        }
        int changed = jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET deck_id=?, note=?, requested_by=?, requested_at=now(), revision=revision+1
                WHERE cruise_id=? AND service_id=? AND status='PENDING' AND revision=?
                """, deckId, note.strip(), actor.getUserId(), cruiseId, serviceId, expectedRevision);
        if (changed != 1) {
            throw conflict("SERVICE_LOCATION_REVIEW_CHANGED",
                    "Đề nghị đã thay đổi hoặc không còn ở trạng thái chờ xử lý. Tải lại trước khi chỉnh sửa.");
        }
        return view(cruise, actor);
    }

    @Transactional
    public View withdraw(UUID cruiseId, UUID serviceId, long expectedRevision, CasmsPrincipal actor) {
        if (!asm(actor)) throw forbidden();
        Cruise cruise = lockDraft(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden();
        requireNoActiveDependencies(cruiseId, serviceId);
        int changed = jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET status='WITHDRAWN', requested_by=?, requested_at=now(), revision=revision+1
                WHERE cruise_id=? AND service_id=? AND status='PENDING' AND revision=?
                """, actor.getUserId(), cruiseId, serviceId, expectedRevision);
        if (changed != 1) {
            throw conflict("SERVICE_LOCATION_REVIEW_CHANGED",
                    "Đề nghị đã thay đổi hoặc không còn ở trạng thái chờ để thu hồi. Tải lại để kiểm tra.");
        }
        return view(cruise, actor);
    }

    /**
     * FLOW-02 (UX-BR-04, SL-BR-01): Atomic batch deck-level proposal by ASM.
     * Validates all items before persistence; if ANY item fails validation, throws HTTP 422 with rowErrors[]
     * and persists ZERO rows (full transaction rollback). Does NOT grant POS or create physical area placement.
     */
    @Transactional
    public BatchResult proposeBatch(UUID cruiseId, Long expectedCruiseRevision, String idempotencyKey,
                                    List<BatchItem> items, CasmsPrincipal actor) {
        if (!asm(actor)) throw forbidden();
        if (items == null || items.isEmpty() || items.size() > 50 || items.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_LOCATION_BATCH_SIZE_INVALID",
                    "Mỗi lô đề xuất phải có từ 1 đến 50 dịch vụ.");
        }
        Cruise cruise = lockDraft(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden();
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.strip();
        if (key != null && key.length() > 120)
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY", "Mã lần gửi không hợp lệ. Tải lại trước khi gửi đề nghị.");
        if (key != null) {
            String hash = batchHash(cruiseId, items);
            int inserted = jdbc.update("""
                    INSERT INTO "IdempotencyRecord" (idempotency_id,actor_id,operation,idempotency_key,request_hash,created_at)
                    VALUES (?,?,'SERVICE_LOCATION_BATCH',?,?,now())
                    ON CONFLICT (actor_id,operation,idempotency_key) DO NOTHING
                    """, UUID.randomUUID(), actor.getUserId(), key, hash);
            var receipt = jdbc.queryForMap("""
                    SELECT request_hash,response_payload FROM "IdempotencyRecord"
                    WHERE actor_id=? AND operation='SERVICE_LOCATION_BATCH' AND idempotency_key=? FOR UPDATE
                    """, actor.getUserId(), key);
            if (!hash.equals(receipt.get("request_hash")))
                throw new BusinessException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "Lần gửi này có nội dung khác bản đã ghi nhận. Giữ bản nháp để đối chiếu trước khi gửi tiếp.");
            if (inserted == 0) {
                if (!(receipt.get("response_payload") instanceof String json) || json.isBlank())
                    throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_LOCATION_BATCH_IN_PROGRESS", "Đề nghị đang được xử lý. Giữ bản nháp và kiểm tra lại kết quả.");
                try { return mapper.readValue(json, BatchResult.class); }
                catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalStateException("Cannot read service location batch receipt", ex); }
            }
        }
        if (expectedCruiseRevision != null && !Objects.equals(cruise.getRevision(), expectedCruiseRevision)) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Chuyến khởi hành đã thay đổi. Tải lại danh sách trước khi gửi lô đề xuất.",
                    Map.of("currentRevision", cruise.getRevision()));
        }

        UUID shipId = cruise.getShip().getShipId();
        List<RowError> rowErrors = new ArrayList<>();
        Set<UUID> seenServices = new HashSet<>();

        for (BatchItem item : items) {
            UUID svcId = item.serviceId();
            UUID deckId = item.deckId();
            String trimmedNote = item.note() == null ? "" : item.note().strip();
            if (svcId == null) {
                rowErrors.add(new RowError(null, "SERVICE_INACTIVE_OR_INVALID", "Thiếu mã dịch vụ."));
                continue;
            }
            if (!seenServices.add(svcId)) {
                rowErrors.add(new RowError(svcId, "DUPLICATE_SERVICE_IN_BATCH",
                        "Dịch vụ bị trùng lặp trong cùng lô đề xuất."));
                continue;
            }
            if (trimmedNote.isEmpty() || trimmedNote.length() > 500) {
                rowErrors.add(new RowError(svcId, "SERVICE_LOCATION_NOTE_REQUIRED",
                        "Nhu cầu bố trí bắt buộc nhập (tối đa 500 ký tự)."));
                continue;
            }
            Boolean serviceActive = jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM \"Service\" WHERE service_id=? AND status='ACTIVE')",
                    Boolean.class, svcId);
            if (!Boolean.TRUE.equals(serviceActive)) {
                rowErrors.add(new RowError(svcId, "SERVICE_INACTIVE_OR_INVALID",
                        "Dịch vụ không tồn tại hoặc đã ngừng hoạt động."));
                continue;
            }
            Boolean deckValid = deckId == null || Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM \"Deck\" WHERE deck_id=? AND ship_id=?)",
                    Boolean.class, deckId, shipId));
            if (!deckValid) {
                rowErrors.add(new RowError(svcId, "DECK_NOT_ON_CRUISE_SHIP",
                        "Boong đề xuất không thuộc tàu của chuyến khởi hành này."));
                continue;
            }
            Boolean alreadySent = jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "CruiseServiceLocationRequest" r
                        LEFT JOIN "Deck" d ON d.deck_id = r.deck_id
                        WHERE r.cruise_id = ? AND r.service_id = ?
                          AND r.status NOT IN ('RETURNED','WITHDRAWN')
                          AND (r.deck_id IS NULL OR d.ship_id = ?)
                    )
                    """, Boolean.class, cruiseId, svcId, shipId);
            if (Boolean.TRUE.equals(alreadySent)) {
                rowErrors.add(new RowError(svcId, "SERVICE_LOCATION_ALREADY_SENT",
                        "Dịch vụ này đã có đề nghị bố trí đang chờ hoặc đã xác nhận."));
            }
        }

        if (!rowErrors.isEmpty()) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "SERVICE_LOCATION_BATCH_VALIDATION_FAILED",
                    "Có dòng đề xuất không hợp lệ; chưa có đề xuất nào trong lô được lưu.",
                    Map.of("rowErrors", List.copyOf(rowErrors)));
        }

        for (BatchItem item : items) {
            int changed = jdbc.update("""
                    INSERT INTO "CruiseServiceLocationRequest" AS r
                        (cruise_id,service_id,deck_id,requested_by,note,status)
                    VALUES (?,?,?,?,?,'PENDING')
                    ON CONFLICT (cruise_id, service_id) DO UPDATE SET
                        deck_id=excluded.deck_id, requested_by=excluded.requested_by, requested_at=now(),
                        note=excluded.note, status='PENDING', reviewed_by=NULL, review_note=NULL, revision=r.revision+1
                    WHERE r.status IN ('RETURNED','WITHDRAWN') OR (r.deck_id IS NOT NULL AND NOT EXISTS (
                        SELECT 1 FROM "Deck" d WHERE d.deck_id=r.deck_id AND d.ship_id=?))
                    """, cruiseId, item.serviceId(), item.deckId(), actor.getUserId(), item.note().strip(), shipId);
            if (changed == 0) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "SERVICE_LOCATION_BATCH_VALIDATION_FAILED",
                        "Dịch vụ đã có đề nghị bố trí trong lúc xử lý.",
                        Map.of("rowErrors", List.of(new RowError(
                                item.serviceId(), "SERVICE_LOCATION_ALREADY_SENT", "Dịch vụ này đã có đề nghị bố trí."))));
            }
        }

        var result = new BatchResult(view(cruise, actor), List.of());
        if (key != null) {
            try {
                jdbc.update("""
                        UPDATE "IdempotencyRecord" SET resulting_id=?,response_payload=?
                        WHERE actor_id=? AND operation='SERVICE_LOCATION_BATCH' AND idempotency_key=?
                        """, cruiseId, mapper.writeValueAsString(result), actor.getUserId(), key);
            } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
                throw new IllegalStateException("Cannot store service location batch receipt", ex);
            }
        }
        return result;
    }

    private static String batchHash(UUID cruiseId, List<BatchItem> items) {
        String body = cruiseId + ":" + items.stream()
                .sorted(java.util.Comparator.comparing(item -> Objects.toString(item.serviceId(), "")))
                .map(item -> Objects.toString(item.serviceId(), "") + ":" + Objects.toString(item.deckId(), "") + ":"
                        + java.util.Base64.getEncoder().encodeToString(Objects.toString(item.note(), "").strip().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .collect(java.util.stream.Collectors.joining("|"));
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(body.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    @Transactional
    public View edit(UUID cruiseId, UUID serviceId, long expectedRevision, UUID deckId, String note, CasmsPrincipal actor) {
        Cruise cruise = lockPreparation(cruiseId, actor);
        requireProposalResource(cruise, serviceId, deckId);
        int changed = jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET deck_id=?,note=?,requested_by=?,requested_at=now(),status='PENDING',
                    reviewed_by=NULL,review_note=NULL,revision=revision+1
                WHERE cruise_id=? AND service_id=? AND revision=? AND status<>'WITHDRAWN'
                """, deckId, note, actor.getUserId(), cruiseId, serviceId, expectedRevision);
        requireProposalChanged(changed);
        return view(cruise, actor);
    }

    @Transactional
    public void remove(UUID cruiseId, UUID serviceId, long expectedRevision, CasmsPrincipal actor) {
        lockPreparation(cruiseId, actor);
        requireNoActiveDependencies(cruiseId, serviceId);
        int changed = jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET status='WITHDRAWN',revision=revision+1
                WHERE cruise_id=? AND service_id=? AND revision=? AND status<>'WITHDRAWN'
                """, cruiseId, serviceId, expectedRevision);
        requireProposalChanged(changed);
    }

    private void requireNoActiveDependencies(UUID cruiseId, UUID serviceId) {
        boolean hasPlacementOrBooking = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "StaffingRequest" sr
                    JOIN "StaffingServicePlacement" sp ON sp.request_id=sr.request_id
                    WHERE sr.cruise_id=? AND sr.status NOT IN ('CANCELLED','RETURNED') AND sp.service_id=?
                ) OR EXISTS (
                    SELECT 1 FROM "ServiceRequest" r
                    JOIN "Booking" b USING (booking_id)
                    WHERE b.cruise_id=? AND r.service_id=? AND r.status NOT IN ('CANCELLED','REJECTED')
                )
                """, Boolean.class, cruiseId, serviceId, cruiseId, serviceId));
        if (hasPlacementOrBooking) {
            throw conflict("SERVICE_LOCATION_HAS_ACTIVE_DEPENDENCIES",
                    "Không thể thu hồi đề nghị khi đã có phân công vị trí thực tế hoặc yêu cầu dịch vụ đang hoạt động.");
        }
    }

    private void requireProposalChanged(int changed) {
        if (changed != 1) throw conflict("SERVICE_LOCATION_CHANGED",
                "Không tìm thấy đề nghị hoặc đề nghị đã được cập nhật. Tải lại trước khi thao tác.");
    }

    private Cruise lockPreparation(UUID cruiseId, CasmsPrincipal actor) {
        if (!asm(actor)) throw forbidden();
        Cruise cruise = lockDraft(cruiseId);
        if (!handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden();
        return cruise;
    }

    private void requireProposalResource(Cruise cruise, UUID serviceId, UUID deckId) {
        boolean serviceValid = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Service\" WHERE service_id=? AND status='ACTIVE')",
                Boolean.class, serviceId));
        boolean deckValid = deckId == null || Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"Deck\" WHERE deck_id=? AND ship_id=?)",
                Boolean.class, deckId, cruise.getShip().getShipId()));
        if (!serviceValid || !deckValid) throw conflict("SERVICE_LOCATION_INVALID", "Chọn dịch vụ đang hoạt động và boong gợi ý thuộc tàu của chuyến, hoặc để trống boong gợi ý.");
    }

    @Transactional
    public View review(UUID cruiseId, UUID serviceId, long revision, boolean confirm, String note,
                       CasmsPrincipal actor) {
        if (!shipManager(cruiseId, actor)) throw forbidden();
        Cruise cruise = lockDraft(cruiseId);
        if (!shipManager(cruiseId, actor)) throw forbidden();
        if (!handoffs.asmHandoffCompleted(cruiseId)) {
            throw conflict("ASM_HANDOFF_REQUIRED", "Chờ ASM bàn giao chương trình trước khi rà soát đề nghị.");
        }
        if (!confirm && (note == null || note.isBlank())) {
            throw conflict("SERVICE_LOCATION_REASON_REQUIRED", "Nhập lý do để ASM biết nội dung cần bổ sung.");
        }
        if (confirm) {
            boolean hasVerifiedPlacement = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1
                        FROM "StaffingRequest" sr
                        JOIN "StaffingServicePlacement" sp ON sp.request_id=sr.request_id
                        JOIN "StaffingActiveArea" aa ON aa.request_id=sp.request_id AND aa.area_id=sp.area_id
                        JOIN "StaffingPlannedServicePlacement" vp
                          ON vp.cruise_id=sr.cruise_id AND vp.service_id=sp.service_id
                          AND vp.area_id=sp.area_id AND vp.terminal_id=aa.terminal_id
                        WHERE sr.cruise_id=? AND sr.status NOT IN ('CANCELLED','RETURNED')
                          AND sp.service_id=?
                    )
                    """, Boolean.class, cruiseId, serviceId));
            if (!hasVerifiedPlacement) {
                throw conflict("SERVICE_LOCATION_ASSIGNMENT_REQUIRED",
                        "Không thể xác nhận boong đề xuất riêng lẻ. Hãy phân công boong, khu vực và máy POS thực tế trong màn hình rà soát tàu.");
            }
        } else {
            OpenStaffingRequest openStaffing = latestOpenStaffingRequest(cruiseId);
            if (openStaffing != null && openStaffing.asmProgramWorkflow()
                    && !"PENDING_ASM".equals(openStaffing.status())) {
                throw new BusinessException(HttpStatus.CONFLICT, "HANDOFF_MANAGED_BY_STAFFING",
                        "Yêu cầu nhân sự đã qua bước ASM. Hãy dùng thao tác trả bổ sung ASM trong rà soát nhân sự để mở lại quyền chỉnh sửa cho ASM.",
                        Map.of("assignmentRequestId", openStaffing.requestId(), "staffingStatus", openStaffing.status()));
            }
        }
        int changed = jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET status=?, reviewed_by=?, review_note=?, revision=revision+1
                WHERE cruise_id=? AND service_id=? AND status='PENDING' AND revision=? AND requested_by<>?
                """, confirm ? "CONFIRMED" : "RETURNED", actor.getUserId(), note,
                cruiseId, serviceId, revision, actor.getUserId());
        if (changed == 0) throw conflict("SERVICE_LOCATION_REVIEW_CHANGED",
                "Đề nghị đã thay đổi hoặc do chính bạn gửi. Tải lại để kiểm tra.");
        return view(cruise, actor);
    }

    private Cruise lockDraft(UUID id) {
        Cruise cruise = cruises.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", id));
        if (cruise.getStatus() != CruiseStatus.DRAFT || cruise.getShip() == null) {
            throw conflict("SERVICE_LOCATION_TOUR_NOT_EDITABLE", "Chỉ bố trí dịch vụ cho tour đang chuẩn bị và đã có tàu.");
        }
        return cruise;
    }

    private BusinessException forbidden() {
        return new BusinessException(HttpStatus.FORBIDDEN, "SERVICE_LOCATION_FORBIDDEN",
                "Bạn không có quyền xử lý đề nghị bố trí dịch vụ của tour này.");
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }
}
