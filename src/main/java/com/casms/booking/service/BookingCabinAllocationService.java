package com.casms.booking.service;

import com.casms.booking.dto.request.InitialCabinAllocationRequest;
import com.casms.booking.dto.response.AvailableCabinResponse;
import com.casms.booking.dto.response.BookingDetailResponse;
import com.casms.booking.dto.response.CabinAllocationOptionsResponse;
import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.CabinSelectionMode;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.cruisepackage.dto.CruisePackagePurchaseSelection;
import com.casms.cruisepackage.service.CruisePackagePurchaseSnapshotService;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.service.CruiseAuditService;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dedicated initial physical cabin allocation workflow for Confirmed CATEGORY_HOLD bookings.
 * Preserves CATEGORY_HOLD selection mode, purchased snapshot mapping, pricing, contract and entitlements,
 * and never bypasses FARE_CABIN_CHANGE_NOT_SUPPORTED on change-cabin.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookingCabinAllocationService {

    private static final String INCONSISTENT_GROUP_MESSAGE =
            "Thông tin phân bổ cabin của nhóm chưa nhất quán. Cần đối chiếu hồ sơ trước khi tiếp tục.";

    private record AllocationBlocker(String code, String message) {}

    private final BookingRepository bookingRepository;
    private final BookingPassengerRepository bookingPassengerRepository;
    private final CabinAssignmentRepository cabinAssignmentRepository;
    private final CruiseRepository cruiseRepository;
    private final CabinRepository cabinRepository;
    private final UserRepository userRepository;
    private final CruisePackagePurchaseSnapshotService snapshots;
    private final FareHoldInventory fareHoldInventory;
    private final CruiseAuditService cruiseAuditService;
    private final BookingService bookingService;

    /**
     * Authoritative pre-departure lifecycle predicate shared by getOptions() and allocateInitialCabin().
     * Initial cabin allocation belongs to booking-to-boarding preparation before actual cruise departure
     * (IN_PROGRESS is operational workflow only; COMPLETED/CANCELLED are closed).
     */
    static boolean isCruiseOpenForInitialAllocation(CruiseStatus status) {
        return status != null
                && status != CruiseStatus.IN_PROGRESS
                && status != CruiseStatus.COMPLETED
                && status != CruiseStatus.CANCELLED;
    }

    private static AllocationBlocker resolveBookingAllocationBlocker(Booking booking, Cruise cruise) {
        if (booking.getBookingStatus() != BookingStatus.Confirmed) {
            return new AllocationBlocker(
                    "BOOKING_NOT_CONFIRMED_FOR_ALLOCATION",
                    "Chỉ được phân cabin vật lý lần đầu sau khi đặt chỗ đã ở trạng thái Confirmed.");
        }
        CruiseStatus cruiseStatus = cruise.getStatus();
        if (!isCruiseOpenForInitialAllocation(cruiseStatus)) {
            String msg =
                    cruiseStatus == CruiseStatus.IN_PROGRESS
                            ? "Chuyến khởi hành đã bắt đầu (IN_PROGRESS); không thể phân bổ cabin lần đầu."
                            : "Chuyến khởi hành đã kết thúc hoặc bị hủy; không thể phân cabin.";
            return new AllocationBlocker("CRUISE_CLOSED_FOR_ALLOCATION", msg);
        }
        if (cruise.getShip() == null) {
            return new AllocationBlocker(
                    "SHIP_NOT_ASSIGNED",
                    "Chuyến khởi hành chưa có tàu được phân công.");
        }
        return null;
    }

    @Transactional(readOnly = true)
    public CabinAllocationOptionsResponse getOptions(UUID bookingId, CasmsPrincipal principal) {
        Booking booking =
                bookingRepository
                        .findById(bookingId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
        Cruise cruise = booking.getCruise();
        bookingService.requireAssignedCruise(cruise.getCruiseId(), principal);

        Ship ship = cruise.getShip();
        UUID shipId = ship != null ? ship.getShipId() : null;
        AllocationBlocker bookingBlocker = resolveBookingAllocationBlocker(booking, cruise);
        boolean canAllocate = bookingBlocker == null;

        List<BookingPassenger> allPassengers = bookingPassengerRepository.findByBookingBookingId(bookingId);
        Map<String, List<BookingPassenger>> byGroup = new LinkedHashMap<>();
        for (BookingPassenger bp : allPassengers) {
            if (bp.getParticipationStatus() != BookingPassengerParticipationStatus.Active) continue;
            if (bp.getFareOfferId() == null || bp.getCabinSelectionMode() != CabinSelectionMode.CATEGORY_HOLD) {
                continue;
            }
            String key = bp.getCabinGroupKey();
            if (key == null || key.isBlank()) continue;
            byGroup.computeIfAbsent(key, ignored -> new ArrayList<>()).add(bp);
        }

        List<Cabin> shipCabins =
                shipId == null
                        ? List.of()
                        : cabinRepository.findByShipShipIdOrderByDeckDeckNumberAscCabinNumberAsc(shipId);
        Map<UUID, Cabin> cabinById = new HashMap<>();
        for (Cabin cabin : shipCabins) {
            cabinById.put(cabin.getCabinId(), cabin);
        }

        List<CabinAllocationOptionsResponse.GroupOption> groupOptions = new ArrayList<>();
        for (var entry : byGroup.entrySet()) {
            String groupKey = entry.getKey();
            List<BookingPassenger> members = entry.getValue();
            members.sort(Comparator.comparing(BookingPassenger::getBookingPassengerId));

            // 1. Validate purchased selection evidence for EVERY active member (synchronize read & write invariants)
            CabinType groupCabinType = null;
            String logicalCategory = null;
            Set<UUID> allowedCabinIds = null;
            boolean missingPurchaseSelection = false;
            boolean cabinTypeMismatch = false;
            for (BookingPassenger member : members) {
                CruisePackagePurchaseSelection selection;
                try {
                    selection = snapshots.intent(member);
                } catch (BusinessException ex) {
                    selection = null;
                }
                if (selection == null
                        || selection.cabinType() == null
                        || selection.physicalCabinIds() == null
                        || selection.physicalCabinIds().isEmpty()) {
                    missingPurchaseSelection = true;
                    continue;
                }
                if (groupCabinType == null) {
                    groupCabinType = selection.cabinType();
                    logicalCategory = selection.logicalCategory();
                } else if (groupCabinType != selection.cabinType()) {
                    cabinTypeMismatch = true;
                }
                if (allowedCabinIds == null) {
                    allowedCabinIds = new HashSet<>(selection.physicalCabinIds());
                } else {
                    allowedCabinIds.retainAll(selection.physicalCabinIds());
                }
            }

            // 2. Inspect active assignments across ALL members to detect full, partial, or split assignments
            UUID firstAssignedCabinId = null;
            String firstAssignedCabinNumber = null;
            Integer firstAssignedDeckNumber = null;
            Set<UUID> distinctAssignedCabinIds = new LinkedHashSet<>();
            int assignedCount = 0;
            Map<UUID, Cabin> memberAssignedCabin = new HashMap<>();
            for (BookingPassenger member : members) {
                Optional<CabinAssignment> active =
                        cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                                member.getBookingPassengerId());
                if (active.isPresent() && active.get().getCabin() != null) {
                    Cabin c = active.get().getCabin();
                    assignedCount++;
                    distinctAssignedCabinIds.add(c.getCabinId());
                    memberAssignedCabin.put(member.getBookingPassengerId(), c);
                    if (firstAssignedCabinId == null) {
                        firstAssignedCabinId = c.getCabinId();
                        firstAssignedCabinNumber = c.getCabinNumber();
                        firstAssignedDeckNumber = c.getDeck() != null ? c.getDeck().getDeckNumber() : null;
                    }
                }
            }

            boolean fullyConsistentAllocated =
                    !members.isEmpty()
                            && assignedCount == members.size()
                            && distinctAssignedCabinIds.size() == 1;
            boolean partiallyAllocated = assignedCount > 0 && assignedCount < members.size();
            boolean splitAcrossCabins = distinctAssignedCabinIds.size() > 1;

            String groupBlockerCode = null;
            String groupBlockerMessage = null;
            if (splitAcrossCabins) {
                groupBlockerCode = "CABIN_GROUP_ASSIGNMENT_INCONSISTENT";
                groupBlockerMessage = INCONSISTENT_GROUP_MESSAGE;
            } else if (partiallyAllocated) {
                groupBlockerCode = "CABIN_GROUP_PARTIALLY_ALLOCATED";
                groupBlockerMessage = INCONSISTENT_GROUP_MESSAGE;
            } else if (!fullyConsistentAllocated && missingPurchaseSelection) {
                groupBlockerCode = "FARE_PURCHASE_INTENT_INVALID";
                groupBlockerMessage =
                        "Thiếu snapshot gói du thuyền đã mua cho một hoặc nhiều hành khách trong nhóm; chưa thể phân bổ cabin.";
            } else if (!fullyConsistentAllocated && cabinTypeMismatch) {
                groupBlockerCode = "CABIN_CATEGORY_MISMATCH";
                groupBlockerMessage =
                        "Các hành khách trong nhóm không có cùng hạng phòng đã mua; cần đối chiếu hồ sơ trước khi phân bổ.";
            }

            // 3. Only completely unallocated, consistent groups with complete purchase selection receive eligible cabins
            List<AvailableCabinResponse> eligibleCabins = new ArrayList<>();
            if (canAllocate
                    && assignedCount == 0
                    && groupBlockerCode == null
                    && groupCabinType != null
                    && allowedCabinIds != null) {
                for (UUID candidateId : allowedCabinIds) {
                    Cabin cabin = cabinById.get(candidateId);
                    if (cabin == null
                            || cabin.getStatus() != CabinStatus.AVAILABLE
                            || cabin.getCabinType() != groupCabinType
                            || cabin.getCapacity() < members.size()) {
                        continue;
                    }
                    long occupied =
                            cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(
                                    candidateId, cruise.getCruiseId());
                    int remaining = (int) Math.max(0, cabin.getCapacity() - occupied);
                    // Fare-managed group requires an unoccupied cabin with sufficient capacity
                    // and feasibility for all remaining CATEGORY_HOLD groups.
                    if (occupied != 0 || remaining < members.size()) continue;
                    if (!fareHoldInventory.canFitWithAllocation(
                            cruise, bookingId, groupKey, candidateId, members.size())) {
                        continue;
                    }
                    AvailableCabinResponse dto = new AvailableCabinResponse();
                    dto.setCabinId(cabin.getCabinId());
                    dto.setCabinNumber(cabin.getCabinNumber());
                    dto.setDeckId(cabin.getDeck() != null ? cabin.getDeck().getDeckId() : null);
                    dto.setDeckNumber(cabin.getDeck() != null ? cabin.getDeck().getDeckNumber() : null);
                    dto.setDeckName(cabin.getDeck() != null ? cabin.getDeck().getDeckName() : null);
                    dto.setCabinType(cabin.getCabinType());
                    dto.setCapacity(cabin.getCapacity());
                    dto.setRemainingCapacity(remaining);
                    dto.setIsAccessible(cabin.getIsAccessible());
                    eligibleCabins.add(dto);
                }
                eligibleCabins.sort(
                        Comparator.comparing(
                                        AvailableCabinResponse::getDeckNumber,
                                        Comparator.nullsLast(Comparator.naturalOrder()))
                                .thenComparing(
                                        AvailableCabinResponse::getCabinNumber,
                                        Comparator.nullsLast(Comparator.naturalOrder())));
                if (eligibleCabins.isEmpty()) {
                    groupBlockerCode = "NO_ELIGIBLE_CABIN";
                    groupBlockerMessage =
                            "Hiện không có phòng trống đúng hạng đáp ứng đủ sức chứa cho nhóm khách này.";
                }
            }

            List<CabinAllocationOptionsResponse.GroupMember> memberDtos =
                    members.stream()
                            .map(
                                    m -> {
                                        Cabin assigned = memberAssignedCabin.get(m.getBookingPassengerId());
                                        return new CabinAllocationOptionsResponse.GroupMember(
                                                m.getBookingPassengerId(),
                                                m.getPassenger().getFullName(),
                                                m.getParticipationStatus().name(),
                                                assigned != null ? assigned.getCabinId() : null,
                                                assigned != null ? assigned.getCabinNumber() : null);
                                    })
                            .toList();

            groupOptions.add(
                    new CabinAllocationOptionsResponse.GroupOption(
                            groupKey,
                            groupCabinType,
                            logicalCategory,
                            fullyConsistentAllocated,
                            fullyConsistentAllocated ? firstAssignedCabinId : null,
                            fullyConsistentAllocated ? firstAssignedCabinNumber : null,
                            fullyConsistentAllocated ? firstAssignedDeckNumber : null,
                            groupBlockerCode,
                            groupBlockerMessage,
                            memberDtos,
                            eligibleCabins));
        }

        return new CabinAllocationOptionsResponse(
                booking.getBookingId(),
                booking.getBookingReference(),
                booking.getBookingStatus(),
                cruise.getCruiseId(),
                cruise.getStatus(),
                shipId,
                ship != null ? ship.getShipName() : null,
                canAllocate,
                bookingBlocker != null ? bookingBlocker.code() : null,
                bookingBlocker != null ? bookingBlocker.message() : null,
                groupOptions);
    }

    @Transactional
    public BookingDetailResponse allocateInitialCabin(
            UUID bookingId,
            String groupKey,
            InitialCabinAllocationRequest request,
            CasmsPrincipal principal) {
        if (principal == null || principal.getUserId() == null) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "AUTH_REQUIRED",
                    "Yêu cầu đăng nhập để thực hiện phân cabin.");
        }
        if (groupKey == null || groupKey.isBlank()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "CABIN_GROUP_KEY_REQUIRED",
                    "Thiếu mã nhóm cabin cần phân bổ.");
        }

        // Preserve consistent lock order: Booking -> Cruise -> BookingPassengers (sorted)
        Booking booking =
                bookingRepository
                        .findByIdForUpdate(bookingId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking", bookingId));
        UUID cruiseId = booking.getCruise().getCruiseId();
        bookingService.requireAssignedCruise(cruiseId, principal);

        Cruise cruise =
                cruiseRepository
                        .findByIdForUpdate(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        // Booking must be Confirmed before inspecting/replaying allocation
        if (booking.getBookingStatus() != BookingStatus.Confirmed) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "BOOKING_NOT_CONFIRMED_FOR_ALLOCATION",
                    "Chỉ được phân cabin vật lý lần đầu sau khi đặt chỗ đã ở trạng thái Confirmed.");
        }

        List<BookingPassenger> groupMembers =
                bookingPassengerRepository.findByBookingBookingId(bookingId).stream()
                        .filter(bp -> bp.getParticipationStatus() == BookingPassengerParticipationStatus.Active)
                        .filter(bp -> bp.getFareOfferId() != null)
                        .filter(bp -> bp.getCabinSelectionMode() == CabinSelectionMode.CATEGORY_HOLD)
                        .filter(bp -> groupKey.equals(bp.getCabinGroupKey()))
                        .sorted(Comparator.comparing(BookingPassenger::getBookingPassengerId))
                        .toList();

        if (groupMembers.isEmpty()) {
            // Check cruise lifecycle blocker before 404 when cruise is already closed
            AllocationBlocker lifecycleBlocker = resolveBookingAllocationBlocker(booking, cruise);
            if (lifecycleBlocker != null) {
                throw new BusinessException(
                        HttpStatus.CONFLICT, lifecycleBlocker.code(), lifecycleBlocker.message());
            }
            throw new BusinessException(
                    HttpStatus.NOT_FOUND,
                    "CABIN_GROUP_NOT_FOUND",
                    "Không tìm thấy nhóm giữ chỗ CATEGORY_HOLD đang hoạt động: " + groupKey);
        }

        // Lock every active passenger in the group deterministically
        List<BookingPassenger> lockedMembers = new ArrayList<>(groupMembers.size());
        for (BookingPassenger member : groupMembers) {
            lockedMembers.add(
                    bookingPassengerRepository
                            .lockById(member.getBookingPassengerId())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "BookingPassenger",
                                                    member.getBookingPassengerId())));
        }

        // Idempotent readback of an already completed identical assignment is preserved even if cruise
        // has transitioned (never reinterprets a historical assignment as a new mutation).
        UUID requestedCabinId = request.cabinId();
        boolean allSameCabin = true;
        boolean anyAllocated = false;
        for (BookingPassenger member : lockedMembers) {
            Optional<CabinAssignment> existing =
                    cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                            member.getBookingPassengerId());
            if (existing.isPresent() && existing.get().getCabin() != null) {
                anyAllocated = true;
                if (!requestedCabinId.equals(existing.get().getCabin().getCabinId())) {
                    allSameCabin = false;
                }
            } else {
                allSameCabin = false;
            }
        }
        if (allSameCabin) {
            return bookingService.detail(bookingId, principal);
        }

        // Enforce authoritative pre-departure lifecycle predicate for any NEW initial allocation mutation
        AllocationBlocker blocker = resolveBookingAllocationBlocker(booking, cruise);
        if (blocker != null) {
            throw new BusinessException(HttpStatus.CONFLICT, blocker.code(), blocker.message());
        }

        if (anyAllocated) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CABIN_GROUP_ALREADY_ALLOCATED",
                    "Nhóm hành khách này đã được phân cabin vật lý. Không dùng API phân bổ lần đầu để đổi cabin.");
        }

        Cabin targetCabin =
                cabinRepository
                        .findById(requestedCabinId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cabin", requestedCabinId));
        UUID shipId = cruise.getShip().getShipId();
        if (targetCabin.getDeck() == null
                || targetCabin.getDeck().getShip() == null
                || !shipId.equals(targetCabin.getDeck().getShip().getShipId())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CABIN_SHIP_MISMATCH",
                    "Cabin được chọn không thuộc con tàu hiện đang phục vụ chuyến khởi hành.");
        }
        if (targetCabin.getStatus() != CabinStatus.AVAILABLE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CABIN_NOT_AVAILABLE",
                    "Cabin " + targetCabin.getCabinNumber() + " hiện không ở trạng thái AVAILABLE.");
        }

        // Verify purchased cabin type and purchase snapshot physical cabin mapping for every member
        for (BookingPassenger member : lockedMembers) {
            CruisePackagePurchaseSelection selection = snapshots.intent(member);
            if (selection == null) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "FARE_PURCHASE_INTENT_INVALID",
                        "Thiếu snapshot gói du thuyền đã mua cho hành khách " + member.getBookingPassengerId());
            }
            if (targetCabin.getCabinType() != selection.cabinType()) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "CABIN_CATEGORY_MISMATCH",
                        "Cabin "
                                + targetCabin.getCabinNumber()
                                + " ("
                                + targetCabin.getCabinType()
                                + ") không khớp hạng phòng đã mua ("
                                + selection.cabinType()
                                + ").");
            }
            if (selection.physicalCabinIds() == null
                    || !selection.physicalCabinIds().contains(requestedCabinId)) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "CABIN_NOT_IN_PURCHASED_MAPPING",
                        "Cabin "
                                + targetCabin.getCabinNumber()
                                + " không nằm trong danh sách cabin đã khóa của gói vé.");
            }
        }

        long occupiedSlots =
                cabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise(requestedCabinId, cruiseId);
        if (occupiedSlots > 0 || targetCabin.getCapacity() < lockedMembers.size()) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CABIN_INSUFFICIENT_CAPACITY",
                    "Cabin "
                            + targetCabin.getCabinNumber()
                            + " không đủ chỗ trống cho toàn bộ nhóm "
                            + lockedMembers.size()
                            + " hành khách.");
        }

        User actor =
                userRepository
                        .findById(principal.getUserId())
                        .orElseThrow(() -> new ResourceNotFoundException("User", principal.getUserId()));
        Instant now = Instant.now();
        String auditReason =
                request.reason() != null && !request.reason().isBlank()
                        ? request.reason().trim()
                        : "Phân bổ cabin vật lý lần đầu cho nhóm CATEGORY_HOLD " + groupKey;

        for (BookingPassenger member : lockedMembers) {
            CabinAssignment assignment = new CabinAssignment();
            assignment.setBookingPassenger(member);
            assignment.setCabin(targetCabin);
            assignment.setValidFrom(now);
            assignment.setValidTo(null);
            assignment.setAssignedByUser(actor);
            assignment.setChangeReason(auditReason);
            cabinAssignmentRepository.save(assignment);
        }
        cabinAssignmentRepository.flush();

        // Re-verify remaining unassigned CATEGORY_HOLD groups on this cruise can still be accommodated.
        fareHoldInventory.verify(cruise, List.of());

        if (cruiseAuditService != null) {
            cruiseAuditService.recordEvent(
                    cruise,
                    "INITIAL_CABIN_ALLOCATION",
                    "EVT-ALLOC-" + booking.getBookingReference() + "-" + groupKey + "-" + targetCabin.getCabinNumber(),
                    principal.getUserId(),
                    "BOOKING_AGENT",
                    "BOOKING_CABIN_ASSIGN",
                    booking.getBookingReference() + ":" + groupKey,
                    "Mode=CATEGORY_HOLD, Cabin=UNALLOCATED",
                    "Mode=CATEGORY_HOLD, Cabin=" + targetCabin.getCabinNumber() + ", GroupSize=" + lockedMembers.size(),
                    auditReason,
                    "BookingId=" + bookingId + ", CabinId=" + requestedCabinId);
        }

        log.info(
                "Allocated initial cabin {} to CATEGORY_HOLD group {} ({} passengers) on booking {}",
                targetCabin.getCabinNumber(),
                groupKey,
                lockedMembers.size(),
                booking.getBookingReference());

        return bookingService.detail(bookingId, principal);
    }
}
