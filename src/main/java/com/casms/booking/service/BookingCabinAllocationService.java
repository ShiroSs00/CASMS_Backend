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
        boolean canAllocate =
                booking.getBookingStatus() == BookingStatus.Confirmed
                        && cruise.getStatus() != CruiseStatus.COMPLETED
                        && cruise.getStatus() != CruiseStatus.CANCELLED
                        && shipId != null;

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

            CabinType groupCabinType = null;
            String logicalCategory = null;
            Set<UUID> allowedCabinIds = null;
            for (BookingPassenger member : members) {
                CruisePackagePurchaseSelection selection = snapshots.intent(member);
                if (selection == null) continue;
                if (groupCabinType == null) {
                    groupCabinType = selection.cabinType();
                    logicalCategory = selection.logicalCategory();
                }
                if (allowedCabinIds == null) {
                    allowedCabinIds = new HashSet<>(selection.physicalCabinIds());
                } else {
                    allowedCabinIds.retainAll(selection.physicalCabinIds());
                }
            }

            UUID assignedCabinId = null;
            String assignedCabinNumber = null;
            Integer assignedDeckNumber = null;
            boolean allAllocated = !members.isEmpty();
            for (BookingPassenger member : members) {
                Optional<CabinAssignment> active =
                        cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                                member.getBookingPassengerId());
                if (active.isEmpty()) {
                    allAllocated = false;
                } else if (assignedCabinId == null) {
                    Cabin c = active.get().getCabin();
                    assignedCabinId = c.getCabinId();
                    assignedCabinNumber = c.getCabinNumber();
                    assignedDeckNumber = c.getDeck() != null ? c.getDeck().getDeckNumber() : null;
                }
            }

            List<AvailableCabinResponse> eligibleCabins = new ArrayList<>();
            if (canAllocate && !allAllocated && groupCabinType != null && allowedCabinIds != null) {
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
            }

            List<CabinAllocationOptionsResponse.GroupMember> memberDtos =
                    members.stream()
                            .map(
                                    m ->
                                            new CabinAllocationOptionsResponse.GroupMember(
                                                    m.getBookingPassengerId(),
                                                    m.getPassenger().getFullName(),
                                                    m.getParticipationStatus().name()))
                            .toList();

            groupOptions.add(
                    new CabinAllocationOptionsResponse.GroupOption(
                            groupKey,
                            groupCabinType,
                            logicalCategory,
                            allAllocated,
                            assignedCabinId,
                            assignedCabinNumber,
                            assignedDeckNumber,
                            memberDtos,
                            eligibleCabins));
        }

        return new CabinAllocationOptionsResponse(
                booking.getBookingId(),
                booking.getBookingReference(),
                booking.getBookingStatus(),
                cruise.getCruiseId(),
                shipId,
                ship != null ? ship.getShipName() : null,
                canAllocate,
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

        if (booking.getBookingStatus() != BookingStatus.Confirmed) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "BOOKING_NOT_CONFIRMED_FOR_ALLOCATION",
                    "Chỉ được phân cabin vật lý lần đầu sau khi đặt chỗ đã ở trạng thái Confirmed.");
        }
        if (cruise.getStatus() == CruiseStatus.COMPLETED || cruise.getStatus() == CruiseStatus.CANCELLED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CRUISE_CLOSED_FOR_ALLOCATION",
                    "Chuyến khởi hành đã kết thúc hoặc bị hủy; không thể phân cabin.");
        }
        if (cruise.getShip() == null) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SHIP_NOT_ASSIGNED",
                    "Chuyến khởi hành chưa có tàu được phân công.");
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

        // Idempotent retry vs already allocated to another cabin
        UUID requestedCabinId = request.cabinId();
        boolean allSameCabin = true;
        boolean anyAllocated = false;
        for (BookingPassenger member : lockedMembers) {
            Optional<CabinAssignment> existing =
                    cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(
                            member.getBookingPassengerId());
            if (existing.isPresent()) {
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
        // Newly flushed CabinAssignments are excluded from findActiveUnassignedFareHolds and counted
        // in occupied.slots, preventing double counting.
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
