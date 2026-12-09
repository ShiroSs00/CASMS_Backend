package com.casms.activity.service;

import com.casms.activity.entity.*;
import com.casms.activity.enums.*;
import com.casms.activity.repository.*;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.servicepackage.repository.TourPackageActivityRepository;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Deck;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import com.casms.activity.controller.ActivityController;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.service.ActivityTimingPolicy;
import com.casms.ship.service.PortCallBookingPolicy;
import java.util.Objects;

/** Domain operations for onboard activities, registrations and attendance. */
@Service
@RequiredArgsConstructor
@Transactional
public class ActivityService {
    private final PortCallBookingPolicy portCallBooking;

    private static final String ENTITY_ACTIVITY = "Activity";
    private static final String ENTITY_REGISTRATION = "Registration";
    private static final String ENTITY_EXCURSION = "Excursion";
    private static final String FIELD_PATH = "fieldPath";

    private final OnboardActivityRepository activities;
    private final RegistrationRepository registrations;
    private final ParticipationRepository participations;
    private final BookingPassengerRepository bookingPassengers;
    private final CruiseRepository cruises;
    private final ShoreExcursionRepository excursions;
    private final TourPackageActivityRepository packageActivities;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final DeckRepository deckRepository;
    private final CabinRepository cabinRepository;
    private final AssignedOnboardWorkScope onboardWorkScope;
    private final com.casms.ship.service.ItineraryProgramPolicy activityAreas;

    @Transactional(readOnly = true)
    public List<OnboardActivity> listActivities() {
        var rows = activities.findByCatalogEntryFalse();
        return AssignedOnboardWorkScope.restricted() ? rows.stream().filter(a -> onboardWorkScope.activity(a.getOnboardActivityId())).toList() : rows;
    }

    @Transactional(readOnly = true)
    public List<OnboardActivity> listActivitiesForCruise(UUID cruiseId) {
        return activities.findByCruise_CruiseId(cruiseId);
    }

    @Transactional(readOnly = true)
    public OnboardActivity activity(UUID id) {
        return findActivityOrThrow(id);
    }

    private OnboardActivity findActivityOrThrow(UUID id) {
        if (AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireActivity(id);
        return activities.findById(id).orElseThrow(() -> missing(ENTITY_ACTIVITY, id));
    }

    public record ActivityAvailabilityDetail(
            UUID activityId,
            Integer capacity,
            Integer availableSeats,
            String status,
            Integer physicalRemaining,
            boolean acceptingRegistrations,
            String registrationBlocker,
            boolean canManageLifecycle,
            String lifecycleBlocker,
            String cruiseStatus) {}

    @Transactional(readOnly = true)
    public int availableSeats(UUID id) {
        return availabilityDetail(id).availableSeats();
    }

    @Transactional(readOnly = true)
    public ActivityAvailabilityDetail availabilityDetail(UUID id) {
        OnboardActivity a = findActivityOrThrow(id);
        int capacity = a.getCapacity() != null ? a.getCapacity() : 0;
        long used = occupied(id);
        int physicalRemaining = (int) Math.max(0, capacity - used);
        String cruiseStatus = a.getCruise() != null && a.getCruise().getStatus() != null
                ? a.getCruise().getStatus().name()
                : null;
        boolean inPreparation = a.getCruise() != null && a.getCruise().getStatus() == CruiseStatus.DRAFT;

        boolean accepting;
        String registrationBlocker;
        int available;
        if (a.isCatalogEntry()) {
            accepting = false;
            registrationBlocker = "CATALOG_ENTRY";
            available = 0;
        } else if (inPreparation) {
            accepting = false;
            registrationBlocker = "CRUISE_IN_PREPARATION";
            available = 0;
        } else if (a.getStatus() == OnboardActivityStatus.CANCELLED) {
            accepting = false;
            registrationBlocker = "ACTIVITY_CANCELLED";
            available = 0;
        } else if (a.getStatus() == OnboardActivityStatus.COMPLETED) {
            accepting = false;
            registrationBlocker = "ACTIVITY_COMPLETED";
            available = 0;
        } else if (a.getStatus() != OnboardActivityStatus.OPEN) {
            accepting = false;
            registrationBlocker = a.getStatus() == OnboardActivityStatus.FULL ? "CAPACITY_FULL" : "ACTIVITY_NOT_OPEN";
            available = 0;
        } else if (a.getEndTime() == null || !a.getEndTime().isAfter(Instant.now())) {
            accepting = false;
            registrationBlocker = "ACTIVITY_EXPIRED";
            available = 0;
        } else if (physicalRemaining <= 0) {
            accepting = false;
            registrationBlocker = "CAPACITY_FULL";
            available = 0;
        } else {
            accepting = true;
            registrationBlocker = null;
            available = physicalRemaining;
        }

        boolean canManageLifecycle = !a.isCatalogEntry() && !inPreparation;
        String lifecycleBlocker = a.isCatalogEntry()
                ? "CATALOG_ENTRY"
                : inPreparation ? "CRUISE_IN_PREPARATION" : null;

        return new ActivityAvailabilityDetail(
                id,
                a.getCapacity(),
                available,
                a.getStatus().name(),
                physicalRemaining,
                accepting,
                registrationBlocker,
                canManageLifecycle,
                lifecycleBlocker,
                cruiseStatus);
    }

    @Transactional(readOnly = true)
    public List<OnboardActivity> catalog() {
        return activities.findByCatalogEntryTrue();
    }

    public OnboardActivity saveCatalog(UUID id, OnboardActivity input) {
        OnboardActivity a = id == null ? new OnboardActivity()
                : activities.lockActivity(id).orElseThrow(() -> missing(ENTITY_ACTIVITY, id));
        if (id != null && !a.isCatalogEntry()) {
            throw new IllegalArgumentException("Use the occurrence update API for scheduled activities");
        }
        if (id == null) {
            a.setActivityCode(businessCodeGenerator.next("AC"));
        }
        if (input.getActivityName() == null || input.getActivityName().isBlank()
                || input.getCapacity() == null || input.getCapacity() < 1) {
            throw new IllegalArgumentException("Activity name and positive capacity are required");
        }
        String currency = activityCurrency(input.getCurrencyCode(), a.getCurrencyCode());
        if (input.getPrice() != null && input.getPrice().signum() < 0) {
            throw new IllegalArgumentException("Price must be non-negative");
        }
        a.setCatalogEntry(true);
        a.setActivityName(input.getActivityName());
        a.setDescription(input.getDescription());
        a.setCategory(input.getCategory());
        a.setCapacity(input.getCapacity());
        if (input.getRequiredStaffCount() != null) {
            if (input.getRequiredStaffCount() < 1) throw new IllegalArgumentException("Số nhân viên phục vụ phải từ 1 trở lên.");
            a.setRequiredStaffCount(input.getRequiredStaffCount());
        } else if (a.getRequiredStaffCount() == null || a.getRequiredStaffCount() < 1) {
            a.setRequiredStaffCount(1);
        }
        a.setPrice(input.getPrice() == null ? BigDecimal.ZERO : input.getPrice());
        a.setCurrencyCode(currency);
        a.setStatus(OnboardActivityStatus.PLANNED);
        return activities.save(a);
    }

    public OnboardActivity scheduleCatalog(UUID cruiseId,
            ActivityController.ActivityScheduleRequest input) {
        var source = activities.lockActivity(input.sourceActivityId())
                .orElseThrow(() -> missing(ENTITY_ACTIVITY, input.sourceActivityId()));
        if (!source.isCatalogEntry() || source.getStatus() != OnboardActivityStatus.PLANNED) {
            throw new IllegalArgumentException("Select an active independent activity catalog entry");
        }
        var a = new OnboardActivity();
        a.setSourceActivityId(source.getOnboardActivityId());
        a.setActivityName(source.getActivityName());
        a.setDescription(source.getDescription());
        a.setCategory(source.getCategory());
        a.setPrice(source.getPrice() == null ? BigDecimal.ZERO : source.getPrice());
        a.setCurrencyCode(source.getCurrencyCode());
        a.setCapacity(input.capacity() == null ? source.getCapacity() : input.capacity());
        int staffNeeded = input.requiredStaffCount() != null
                ? input.requiredStaffCount()
                : (source.getRequiredStaffCount() != null && source.getRequiredStaffCount() >= 1 ? source.getRequiredStaffCount() : 1);
        a.setRequiredStaffCount(staffNeeded);
        a.setStartTime(input.startTime());
        a.setEndTime(input.endTime());
        a.setLocation(input.location());
        a.setMeetingPoint(input.meetingPoint() == null || input.meetingPoint().isBlank()
                ? null : input.meetingPoint().trim());
        return doCreateActivity(a, cruiseId, input.deckId(), input.cabinId());
    }

    /** Reusable content; no invented date, venue, capacity or component price. */
    public OnboardActivity createDefinition(String name, String description) {
        var a = new OnboardActivity();
        a.setActivityCode(businessCodeGenerator.next("AC"));
        a.setCatalogEntry(true);
        a.setActivityName(name.trim());
        a.setDescription(description);
        a.setStatus(OnboardActivityStatus.PLANNED);
        return activities.save(a);
    }

    public OnboardActivity createActivity(OnboardActivity a, UUID cruiseId) {
        return doCreateActivity(a, cruiseId, null, null);
    }

    public OnboardActivity createActivity(
            OnboardActivity a, UUID cruiseId, UUID deckId, UUID cabinId) {
        return doCreateActivity(a, cruiseId, deckId, cabinId);
    }

    private OnboardActivity doCreateActivity(
            OnboardActivity a, UUID cruiseId, UUID deckId, UUID cabinId) {
        a.setCurrencyCode(activityCurrency(a.getCurrencyCode(), null));
        a.setCruise(cruises.findById(cruiseId).orElseThrow(() -> missing("Cruise", cruiseId)));
        a.setActivityCode(businessCodeGenerator.next("AC"));
        if (a.getPrice() == null) {
            a.setPrice(BigDecimal.ZERO);
        }
        if (a.getRequiredStaffCount() == null || a.getRequiredStaffCount() < 1) {
            a.setRequiredStaffCount(1);
        }
        resolveDeckAndCabin(a, deckId, cabinId);
        if (a.getMeetingPoint() != null) {
            a.setMeetingPoint(a.getMeetingPoint().isBlank() ? null : a.getMeetingPoint().trim());
        }
        validateActivity(a, null);
        requireActivitySlot(a);
        a.setStatus(OnboardActivityStatus.PLANNED);
        return activities.save(a);
    }

    public OnboardActivity updateActivity(UUID id, OnboardActivity input) {
        return doUpdateActivity(
                id,
                input,
                input.getDeck() != null ? input.getDeck().getDeckId() : null,
                input.getCabin() != null ? input.getCabin().getCabinId() : null);
    }

    public OnboardActivity updateActivity(
            UUID id, OnboardActivity input, UUID deckId, UUID cabinId) {
        return doUpdateActivity(id, input, deckId, cabinId);
    }

    private OnboardActivity doUpdateActivity(
            UUID id, OnboardActivity input, UUID deckId, UUID cabinId) {
        String requestedCurrency = input.getCurrencyCode();
        String currency = requestedCurrency == null || requestedCurrency.isBlank()
                ? null : activityCurrency(requestedCurrency, null);
        OnboardActivity a = activities.lockActivity(id).orElseThrow(() -> missing(ENTITY_ACTIVITY, id));
        if (a.isCatalogEntry()) {
            throw new IllegalArgumentException("Use PUT /activities/catalog/{id} to edit catalog metadata");
        }
        if (a.getStatus() != OnboardActivityStatus.PLANNED) {
            throw new IllegalStateException("Only planned activities can be edited");
        }
        if (currency == null) currency = activityCurrency(null, a.getCurrencyCode());
        long allocated = occupied(id);
        if (input.getCapacity() != null && input.getCapacity() < allocated) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CAPACITY_BELOW_ALLOCATED",
                    "Activity capacity cannot be below reserved participants",
                    Map.of(FIELD_PATH, "capacity", "allocatedParticipants", allocated));
        }
        OnboardActivity venue = new OnboardActivity();
        venue.setCruise(a.getCruise());
        resolveDeckAndCabin(venue, deckId, cabinId);
        a.setActivityName(input.getActivityName());
        a.setDescription(input.getDescription());
        boolean timeChanged = !Objects.equals(a.getStartTime(), input.getStartTime())
                || !Objects.equals(a.getEndTime(), input.getEndTime());
        a.setStartTime(input.getStartTime());
        a.setEndTime(input.getEndTime());
        a.setLocation(input.getLocation());
        if (input.getMeetingPoint() != null) {
            a.setMeetingPoint(input.getMeetingPoint().isBlank() ? null : input.getMeetingPoint().trim());
        }
        a.setCapacity(input.getCapacity());
        if (input.getRequiredStaffCount() != null) {
            if (input.getRequiredStaffCount() < 1) throw new IllegalArgumentException("Số nhân viên phục vụ phải từ 1 trở lên.");
            a.setRequiredStaffCount(input.getRequiredStaffCount());
        } else if (a.getRequiredStaffCount() == null || a.getRequiredStaffCount() < 1) {
            a.setRequiredStaffCount(1);
        }
        a.setPrice(input.getPrice());
        a.setCurrencyCode(currency);
        a.setDeck(venue.getDeck());
        a.setCabin(venue.getCabin());
        validateActivity(a, id);
        if (timeChanged) requireActivitySlot(a);
        return a;
    }

    private static String activityCurrency(String requested, String existing) {
        String currency = requested == null || requested.isBlank() ? existing : requested;
        if (currency == null || currency.isBlank()) return "USD";
        if ("USD".equals(currency) || "VND".equals(currency)) return currency;
        throw new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "ACTIVITY_CURRENCY_UNSUPPORTED",
                "Onboard activity currency must be VND or USD");
    }

    private static void requireActivitySlot(OnboardActivity activity) {
        ActivityTimingPolicy.requireNewSlot(
                activity.getStartTime(), activity.getEndTime(),
                activity.getCruise().getReturnDatetime(), Instant.now());
    }

    private void resolveDeckAndCabin(OnboardActivity a, UUID deckId, UUID cabinId) {
        UUID shipId = extractShipId(a);
        Deck deck = resolveDeck(shipId, deckId);
        Cabin cabin = resolveCabin(shipId, deckId, cabinId);
        a.setDeck(deck != null ? deck : (cabin != null ? cabin.getDeck() : null));
        a.setCabin(cabin);
    }

    private static UUID extractShipId(OnboardActivity a) {
        if (a.getCruise() != null && a.getCruise().getShip() != null) {
            return a.getCruise().getShip().getShipId();
        }
        return null;
    }

    private Deck resolveDeck(UUID shipId, UUID deckId) {
        if (deckId == null) {
            return null;
        }
        Deck deck = deckRepository.findById(deckId)
                .orElseThrow(() -> new EntityNotFoundException("Deck not found: " + deckId));
        if (shipId == null || deck.getShip() == null || !shipId.equals(deck.getShip().getShipId())) {
            throw venueMismatch("deckId");
        }
        return deck;
    }

    private Cabin resolveCabin(UUID shipId, UUID deckId, UUID cabinId) {
        if (cabinId == null) {
            return null;
        }
        Cabin cabin = cabinRepository.findById(cabinId)
                .orElseThrow(() -> new EntityNotFoundException("Cabin not found: " + cabinId));
        if (!isCabinValidForShipAndDeck(cabin, shipId, deckId)) {
            throw venueMismatch("cabinId");
        }
        return cabin;
    }

    private static boolean isCabinValidForShipAndDeck(Cabin cabin, UUID shipId, UUID deckId) {
        if (shipId == null || cabin.getShip() == null || !shipId.equals(cabin.getShip().getShipId())) {
            return false;
        }
        if (cabin.getDeck() == null || cabin.getDeck().getShip() == null
                || !shipId.equals(cabin.getDeck().getShip().getShipId())) {
            return false;
        }
        return deckId == null || deckId.equals(cabin.getDeck().getDeckId());
    }

    private static BusinessException venueMismatch(String field) {
        return new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "ACTIVITY_VENUE_MISMATCH",
                "Activity venue must belong to the assigned ship and selected deck",
                Map.of(FIELD_PATH, field));
    }

    public void deleteActivity(UUID id) {
        OnboardActivity a = findActivityOrThrow(id);
        if (a.getStatus() != OnboardActivityStatus.PLANNED
                || registrations.existsByOnboardActivity_OnboardActivityId(id)
                || packageActivities.existsByOnboardActivity_OnboardActivityId(id)
                || activities.isReferencedSource(id)) {
            throw new IllegalStateException("Only an unused planned activity can be deleted");
        }
        activities.delete(a);
    }

    public OnboardActivity lifecycle(UUID id, String action) {
        OnboardActivity a = findActivityOrThrow(id);
        if (a.isCatalogEntry()) {
            throw new IllegalArgumentException("Schedule the catalog activity on a cruise before lifecycle actions");
        }
        switch (action) {
            case "open" -> handleOpenLifecycle(a, id);
            case "close" -> throw new UnsupportedOperationException(
                    "OnboardActivity has no CLOSED status; closing registrations cannot be represented without changing the approved schema");
            case "start" -> handleStartLifecycle(a);
            case "complete" -> handleCompleteLifecycle(a);
            case "cancel" -> handleCancelLifecycle(a);
            default -> throw new IllegalArgumentException("Unsupported activity action");
        }
        return a;
    }

    private void handleOpenLifecycle(OnboardActivity a, UUID id) {
        if (a.getCruise() != null && a.getCruise().getStatus() == CruiseStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_OPEN_FORBIDDEN_IN_PREPARATION",
                    "Không thể mở đăng ký hoạt động khi chuyến khởi hành đang trong giai đoạn chuẩn bị.");
        }
        if (a.getStatus() != OnboardActivityStatus.PLANNED) {
            invalid();
        }
        validateActivity(a, id);
        a.setStatus(OnboardActivityStatus.OPEN);
    }

    private static void handleStartLifecycle(OnboardActivity a) {
        if (a.getCruise() != null && a.getCruise().getStatus() == CruiseStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_OPEN_FORBIDDEN_IN_PREPARATION",
                    "Không thể vận hành hoạt động khi chuyến khởi hành đang trong giai đoạn chuẩn bị.");
        }
        if (a.getStatus() != OnboardActivityStatus.OPEN && a.getStatus() != OnboardActivityStatus.FULL) {
            invalid();
        }
        if (a.getStartTime().isAfter(Instant.now())) {
            invalid();
        }
        a.setStatus(OnboardActivityStatus.IN_PROGRESS);
    }

    private static void handleCompleteLifecycle(OnboardActivity a) {
        if (a.getStatus() != OnboardActivityStatus.IN_PROGRESS) {
            invalid();
        }
        a.setStatus(OnboardActivityStatus.COMPLETED);
    }

    private void handleCancelLifecycle(OnboardActivity a) {
        if (a.getStatus() == OnboardActivityStatus.COMPLETED || a.getStatus() == OnboardActivityStatus.CANCELLED) {
            invalid();
        }
        a.setStatus(OnboardActivityStatus.CANCELLED);
        List<Registration> existing = registrations.findByOnboardActivity_OnboardActivityId(a.getOnboardActivityId());
        if (existing != null) {
            for (Registration reg : existing) {
                if (reg.getStatus() == RegistrationStatus.PENDING
                        || reg.getStatus() == RegistrationStatus.CONFIRMED) {
                    reg.setStatus(RegistrationStatus.CANCELLED);
                    registrations.save(reg);
                }
            }
        }
    }

    public void validateActivity(OnboardActivity a, UUID exclude) {
        validateActivityBasicInfo(a);
        validateActivitySchedule(a);
        validateActivityPricing(a);
        validateUniqueActivityCode(a.getActivityCode(), exclude);
        if (a.getAreaObjectId() != null && a.getCruise() != null) {
            UUID areaDeck = activityAreas.requireActivityArea(a.getAreaObjectId(), a.getCruise().getCruiseId(), true);
            if (a.getDeck() == null || !areaDeck.equals(a.getDeck().getDeckId()))
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_DECK_MISMATCH",
                        "Khu vực hoạt động không thuộc boong đang chọn. Giữ lịch hiện tại và chọn lại khu vực phù hợp.");
        }
    }

    private static void validateActivityBasicInfo(OnboardActivity a) {
        if (a.getActivityCode() == null || a.getActivityCode().isBlank()
                || a.getActivityName() == null || a.getActivityName().isBlank()) {
            throw new IllegalArgumentException("Activity code and name are required");
        }
        if (a.getCapacity() == null || a.getCapacity() < 1) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
    }

    private static void validateActivitySchedule(OnboardActivity a) {
        if (a.getStartTime() == null || a.getEndTime() == null || !a.getEndTime().isAfter(a.getStartTime())) {
            throw new IllegalArgumentException("Activity end must be after start");
        }
        if (a.getCruise() != null) {
            var departure = a.getCruise().getDepartureDatetime();
            var end = a.getCruise().getReturnDatetime();
            if (departure == null || end == null || a.getStartTime().isBefore(departure) || a.getEndTime().isAfter(end)) {
                String errorField = (departure == null || a.getStartTime().isBefore(departure)) ? "startTime" : "endTime";
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "ACTIVITY_OUTSIDE_CRUISE",
                        "Activity must fit the Cruise schedule",
                        Map.of(FIELD_PATH, errorField));
            }
        }
    }

    private static void validateActivityPricing(OnboardActivity a) {
        if (a.getPrice() != null && (a.getPrice().signum() < 0 || a.getCurrencyCode() == null || a.getCurrencyCode().isBlank())) {
            throw new IllegalArgumentException("A non-negative price requires a currency");
        }
    }

    private void validateUniqueActivityCode(String activityCode, UUID exclude) {
        activities.findByActivityCode(activityCode)
                .filter(x -> !x.getOnboardActivityId().equals(exclude))
                .ifPresent(x -> {
                    throw new IllegalArgumentException("Activity code already exists");
                });
    }

    /** Activity spaces are shared venues: simultaneous activities are permitted. */
    @Transactional(readOnly = true)
    public long scheduleConflicts(UUID id) {
        findActivityOrThrow(id);
        return 0;
    }

    @Transactional(readOnly = true)
    public List<Registration> listRegistrations(UUID activityId) {
        return findRegistrationsByActivity(activityId);
    }

    private List<Registration> findRegistrationsByActivity(UUID activityId) {
        var result = activityId == null
                ? registrations.findAll()
                : registrations.findByOnboardActivity_OnboardActivityId(activityId);
        return AssignedOnboardWorkScope.restricted() ? result.stream().filter(this::assignedRegistration).toList() : result;
    }

    @Transactional(readOnly = true)
    public List<Registration> listRegistrations(UUID activityId, UUID userId, boolean staff) {
        if (staff) {
            return findRegistrationsByActivity(activityId);
        }
        if (activityId == null) {
            return registrations.findByBookingPassenger_Passenger_User_UserId(userId);
        }
        return registrations.findByBookingPassenger_Passenger_User_UserId(userId).stream()
                .filter(r -> r.getOnboardActivity() != null
                        && r.getOnboardActivity().getOnboardActivityId().equals(activityId))
                .toList();
    }

    @Transactional(readOnly = true)
    public Registration registration(UUID id) {
        return findRegistrationOrThrow(id);
    }

    private Registration findRegistrationOrThrow(UUID id) {
        var result = registrations.findById(id).orElseThrow(() -> missing(ENTITY_REGISTRATION, id));
        if (AssignedOnboardWorkScope.restricted() && !assignedRegistration(result))
            throw new AccessDeniedException("Đăng ký không thuộc hoạt động được phân công của bạn.");
        return result;
    }

    private boolean assignedRegistration(Registration row) {
        return row.getOnboardActivity() != null
                ? onboardWorkScope.activity(row.getOnboardActivity().getOnboardActivityId())
                : row.getShoreExcursion() != null && onboardWorkScope.excursion(row.getShoreExcursion().getShoreExcursionId());
    }

    private boolean assignedParticipation(Participation row) {
        return row.getOnboardActivity() != null
                ? onboardWorkScope.activity(row.getOnboardActivity().getOnboardActivityId())
                : row.getShoreExcursion() != null && onboardWorkScope.excursion(row.getShoreExcursion().getShoreExcursionId());
    }

    private void requireAssignedParticipation(Participation row) {
        if (AssignedOnboardWorkScope.restricted() && !assignedParticipation(row))
            throw new AccessDeniedException("Lượt tham gia không thuộc hoạt động được phân công của bạn.");
    }

    public Registration updatePending(
            UUID id, Integer quantity, String notes, UUID userId, boolean staff) {
        Registration r = registrations.lockById(id).orElseThrow(() -> missing(ENTITY_REGISTRATION, id));
        assertRegistrationOwner(r, userId, staff);
        if (r.getStatus() != RegistrationStatus.PENDING) {
            invalid();
        }
        if (quantity == null || quantity < 1) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
        if (r.getOnboardActivity() != null) {
            updatePendingOnboardActivity(r, quantity, notes);
        } else if (r.getShoreExcursion() != null) {
            updatePendingShoreExcursion(r, quantity, notes);
        } else {
            throw new IllegalStateException("Registration has no supported target");
        }
        return r;
    }

    private void updatePendingOnboardActivity(Registration r, int quantity, String notes) {
        UUID activityId = r.getOnboardActivity().getOnboardActivityId();
        OnboardActivity a = activities.lockActivity(activityId)
                .orElseThrow(() -> missing(ENTITY_ACTIVITY, activityId));
        long other = occupied(activityId) - r.getQuantity();
        if (other + quantity > a.getCapacity()) {
            throw new IllegalStateException("Activity capacity exceeded");
        }
        r.setQuantity(quantity);
        r.setNotes(notes);
        if (other + quantity >= a.getCapacity()) {
            a.setStatus(OnboardActivityStatus.FULL);
        } else if (a.getStatus() == OnboardActivityStatus.FULL) {
            a.setStatus(OnboardActivityStatus.OPEN);
        }
    }

    private void updatePendingShoreExcursion(Registration r, int quantity, String notes) {
        UUID excursionId = r.getShoreExcursion().getShoreExcursionId();
        ShoreExcursion e = excursions.lockById(excursionId)
                .orElseThrow(() -> missing(ENTITY_EXCURSION, excursionId));
        requireScheduledOccurrence(e);
        long other = occupiedExcursion(excursionId) - r.getQuantity();
        if (other + quantity > e.getMaximumCapacity()) {
            throw new IllegalStateException("Excursion capacity exceeded");
        }
        r.setQuantity(quantity);
        r.setNotes(notes);
        if (other + quantity >= e.getMaximumCapacity()) {
            e.setStatus(ShoreExcursionStatus.FULL);
        } else if (e.getStatus() == ShoreExcursionStatus.FULL) {
            e.setStatus(ShoreExcursionStatus.OPEN);
        }
    }

    public Registration getRegistration(UUID id, UUID userId, boolean staff) {
        Registration r = findRegistrationOrThrow(id);
        assertRegistrationOwner(r, userId, staff);
        return r;
    }

    public Registration register(
            UUID bookingPassengerId,
            UUID activityId,
            Integer quantity,
            UUID userId,
            boolean staff) {
        BookingPassenger bp = bookingPassengers.findById(bookingPassengerId)
                .orElseThrow(() -> missing("Booking passenger", bookingPassengerId));
        int effectiveQuantity = (quantity == null || quantity < 1) ? 1 : quantity;
        assertBookingPassengerOwner(bp, userId, staff);
        if (bp.getBooking().getBookingStatus() != BookingStatus.Confirmed
                || bp.getParticipationStatus() != BookingPassengerParticipationStatus.Active) {
            throw new IllegalStateException("An active passenger on a confirmed booking is required");
        }
        OnboardActivity a = activities.lockActivity(activityId)
                .orElseThrow(() -> missing(ENTITY_ACTIVITY, activityId));
        if (a.getCruise() == null
                || bp.getBooking().getCruise() == null
                || !bp.getBooking().getCruise().getCruiseId().equals(a.getCruise().getCruiseId())) {
            throw new IllegalStateException("Activity does not belong to the passenger's booking cruise");
        }
        var now = Instant.now();
        if (a.getCruise().getStatus() == CruiseStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_REGISTRATION_FORBIDDEN_IN_PREPARATION",
                    "Chuyến khởi hành đang trong giai đoạn chuẩn bị, chưa tiếp nhận đăng ký hoạt động.");
        }
        if (a.getCruise().getStatus() == CruiseStatus.CANCELLED
                || a.getCruise().getStatus() == CruiseStatus.COMPLETED) {
            throw new IllegalStateException("Activity booking cruise is no longer active");
        }
        portCallBooking.requireOnboardBooking(a.getCruise(), now);
        if (a.getStatus() != OnboardActivityStatus.OPEN || !a.getEndTime().isAfter(now)) {
            throw new IllegalStateException("Activity is not open for registration");
        }
        if (registrations.existsByBookingPassenger_BookingPassengerIdAndOnboardActivity_OnboardActivityIdAndStatusIn(
                bookingPassengerId,
                activityId,
                List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED))) {
            throw new IllegalStateException("Passenger is already registered");
        }
        if (occupied(activityId) + effectiveQuantity > a.getCapacity()) {
            throw new IllegalStateException("Activity capacity exceeded");
        }
        Registration r = new Registration();
        r.setPassenger(bp.getPassenger());
        r.setBookingPassenger(bp);
        r.setOnboardActivity(a);
        r.setRegistrationTime(Instant.now());
        r.setQuantity(effectiveQuantity);
        r.setStatus(RegistrationStatus.PENDING);
        UUID cruiseId = bp.getBooking() != null && bp.getBooking().getCruise() != null
                ? bp.getBooking().getCruise().getCruiseId() : null;
        if (edgeOwnershipService != null && cruiseId != null) {
            edgeOwnershipService.requireWriteAllowed(cruiseId);
        }
        Registration saved = registrations.save(r);
        if (occupied(activityId) >= a.getCapacity()) {
            a.setStatus(OnboardActivityStatus.FULL);
        }
        if (edgeSyncService != null && cruiseId != null && saved.getRegistrationId() != null) {
            edgeSyncService.recordOutboxEvent(
                    cruiseId, "ACTIVITY_REGISTERED", "REGISTRATION", saved.getRegistrationId(), 1L, userId,
                    java.util.Map.of(
                            "registrationId", saved.getRegistrationId().toString(),
                            "activityId", activityId.toString(),
                            "bookingPassengerId", bookingPassengerId.toString(),
                            "quantity", effectiveQuantity,
                            "status", saved.getStatus().name()));
        }
        return saved;
    }

    public Registration registerExcursion(
            UUID bookingPassengerId,
            UUID excursionId,
            Integer quantity,
            UUID userId,
            boolean staff) {
        BookingPassenger bp = bookingPassengers.findById(bookingPassengerId)
                .orElseThrow(() -> missing("Booking passenger", bookingPassengerId));
        assertBookingPassengerOwner(bp, userId, staff);
        if (bp.getBooking().getBookingStatus() != BookingStatus.Confirmed
                || bp.getParticipationStatus() != BookingPassengerParticipationStatus.Active) {
            throw new IllegalStateException("An active passenger on a confirmed booking is required");
        }
        int effectiveQuantity = (quantity == null || quantity < 1) ? 1 : quantity;
        var e = excursions.lockById(excursionId)
                .orElseThrow(() -> missing(ENTITY_EXCURSION, excursionId));
        requireScheduledOccurrence(e);
        if (!bp.getBooking().getCruise().getCruiseId().equals(e.getCruiseStop().getItinerary().getCruise().getCruiseId())) {
            throw new IllegalStateException("Excursion does not belong to the passenger's booking cruise");
        }
        var now = Instant.now();
        var cruise = bp.getBooking().getCruise();
        if (cruise.getStatus() == CruiseStatus.CANCELLED
                || cruise.getStatus() == CruiseStatus.COMPLETED
                || (cruise.getReturnDatetime() != null && !cruise.getReturnDatetime().isAfter(now))) {
            throw new IllegalStateException("Excursion booking cruise is no longer active");
        }
        if (e.getStatus() != ShoreExcursionStatus.OPEN || !e.getPlannedReturnTime().isAfter(now)) {
            throw new IllegalStateException("Excursion is not open for registration");
        }
        if (registrations.existsByBookingPassenger_BookingPassengerIdAndShoreExcursion_ShoreExcursionIdAndStatusIn(
                bookingPassengerId,
                excursionId,
                List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED))) {
            throw new IllegalStateException("Passenger is already registered");
        }
        if (occupiedExcursion(excursionId) + effectiveQuantity > e.getMaximumCapacity()) {
            throw new IllegalStateException("Excursion capacity exceeded");
        }
        Registration r = new Registration();
        r.setPassenger(bp.getPassenger());
        r.setBookingPassenger(bp);
        r.setShoreExcursion(e);
        r.setRegistrationTime(Instant.now());
        r.setQuantity(effectiveQuantity);
        r.setStatus(RegistrationStatus.PENDING);
        Registration saved = registrations.save(r);
        if (occupiedExcursion(excursionId) >= e.getMaximumCapacity()) {
            e.setStatus(ShoreExcursionStatus.FULL);
        }
        return saved;
    }

    public Registration confirmRegistration(UUID id, UUID userId, boolean staff) {
        Registration r = registrations.lockById(id).orElseThrow(() -> missing(ENTITY_REGISTRATION, id));
        assertRegistrationOwner(r, userId, staff);
        if (r.getStatus() != RegistrationStatus.PENDING) {
            invalid();
        }
        OnboardActivity a = r.getOnboardActivity();
        ShoreExcursion excursion = r.getShoreExcursion();
        if (a != null) {
            a = lockAndValidateActivityForConfirmation(a.getOnboardActivityId());
        } else if (excursion != null) {
            excursion = lockAndValidateExcursionForConfirmation(excursion.getShoreExcursionId());
        } else {
            throw new IllegalStateException("Registration has no supported target");
        }
        r.setStatus(RegistrationStatus.CONFIRMED);
        ensureParticipationRegistered(r, a, excursion, id);
        return r;
    }

    private OnboardActivity lockAndValidateActivityForConfirmation(UUID activityId) {
        OnboardActivity a = activities.lockActivity(activityId)
                .orElseThrow(() -> missing(ENTITY_ACTIVITY, activityId));
        if (a.getStatus() != OnboardActivityStatus.OPEN && a.getStatus() != OnboardActivityStatus.FULL) {
            throw new IllegalStateException("Activity is not open for confirmation");
        }
        if (!a.getEndTime().isAfter(Instant.now())) {
            throw new IllegalStateException("Activity has ended");
        }
        if (occupied(activityId) > a.getCapacity()) {
            throw new IllegalStateException("Activity capacity exceeded");
        }
        return a;
    }

    private ShoreExcursion lockAndValidateExcursionForConfirmation(UUID excursionId) {
        ShoreExcursion e = excursions.lockById(excursionId)
                .orElseThrow(() -> missing(ENTITY_EXCURSION, excursionId));
        requireScheduledOccurrence(e);
        if (e.getStatus() != ShoreExcursionStatus.OPEN && e.getStatus() != ShoreExcursionStatus.FULL) {
            throw new IllegalStateException("Excursion is not open for confirmation");
        }
        if (!e.getPlannedReturnTime().isAfter(Instant.now())) {
            throw new IllegalStateException("Excursion has ended");
        }
        if (occupiedExcursion(excursionId) > e.getMaximumCapacity()) {
            throw new IllegalStateException("Excursion capacity exceeded");
        }
        return e;
    }

    private void requireScheduledOccurrence(ShoreExcursion excursion) {
        if (excursion.getCruiseStop() == null || excursion.getStartTime() == null
                || excursion.getPlannedReturnTime() == null || excursion.getMaximumCapacity() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "SCHEDULED_EXCURSION_REQUIRED",
                    "Chỉ có thể đăng ký vào tour đã được bố trí vào một điểm dừng cảng.");
        }
    }

    private void ensureParticipationRegistered(Registration r, OnboardActivity a, ShoreExcursion excursion, UUID id) {
        if (participations.findByRegistration_RegistrationId(id).isEmpty()) {
            Participation p = new Participation();
            p.setRegistration(r);
            p.setPassenger(r.getPassenger());
            p.setOnboardActivity(a);
            p.setShoreExcursion(excursion);
            p.setStatus(ParticipationStatus.REGISTERED);
            participations.save(p);
        }
    }

    public Registration cancelRegistration(UUID id, String reason, UUID userId, boolean staff) {
        Registration r = registrations.lockById(id).orElseThrow(() -> missing(ENTITY_REGISTRATION, id));
        assertRegistrationOwner(r, userId, staff);
        if (r.getStatus() != RegistrationStatus.PENDING && r.getStatus() != RegistrationStatus.CONFIRMED) {
            invalid();
        }
        validateNotStartedBeforeCancellation(r);
        r.setStatus(RegistrationStatus.CANCELLED);
        r.setCancellationReason(reason);
        participations.findByRegistration_RegistrationId(id)
                .ifPresent(p -> p.setStatus(ParticipationStatus.CANCELLED));
        reopenTargetIfCapacityBecameAvailable(r);
        UUID cruiseId = r.getBookingPassenger() != null && r.getBookingPassenger().getBooking() != null
                && r.getBookingPassenger().getBooking().getCruise() != null
                ? r.getBookingPassenger().getBooking().getCruise().getCruiseId() : null;
        if (edgeOwnershipService != null && cruiseId != null) {
            edgeOwnershipService.requireWriteAllowed(cruiseId);
        }
        if (edgeSyncService != null && cruiseId != null && r.getRegistrationId() != null) {
            edgeSyncService.recordOutboxEvent(
                    cruiseId, "ACTIVITY_REGISTRATION_CANCELLED", "REGISTRATION", r.getRegistrationId(), 1L, userId,
                    java.util.Map.of(
                            "registrationId", r.getRegistrationId().toString(),
                            "status", r.getStatus().name(),
                            "reason", reason != null ? reason : ""));
        }
        return r;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.casms.edge.EdgeOwnershipService edgeOwnershipService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.casms.edge.EdgeSyncService edgeSyncService;

    private static void validateNotStartedBeforeCancellation(Registration r) {
        Instant now = Instant.now();
        if (r.getOnboardActivity() != null && !r.getOnboardActivity().getStartTime().isAfter(now)) {
            throw new IllegalStateException("Activity has started");
        }
        if (r.getShoreExcursion() != null && !r.getShoreExcursion().getStartTime().isAfter(now)) {
            throw new IllegalStateException("Excursion has started");
        }
    }

    private void reopenTargetIfCapacityBecameAvailable(Registration r) {
        if (r.getOnboardActivity() != null) {
            var a = r.getOnboardActivity();
            if (a.getStatus() == OnboardActivityStatus.FULL && occupied(a.getOnboardActivityId()) < a.getCapacity()) {
                a.setStatus(OnboardActivityStatus.OPEN);
            }
        }
        if (r.getShoreExcursion() != null) {
            var e = r.getShoreExcursion();
            if (e.getStatus() == ShoreExcursionStatus.FULL && occupiedExcursion(e.getShoreExcursionId()) < e.getMaximumCapacity()) {
                e.setStatus(ShoreExcursionStatus.OPEN);
            }
        }
    }

    @Transactional(readOnly = true)
    public List<Participation> listParticipations() {
        var rows = participations.findAll();
        return AssignedOnboardWorkScope.restricted() ? rows.stream().filter(this::assignedParticipation).toList() : rows;
    }

    @Transactional(readOnly = true)
    public Participation participation(UUID id) {
        var result = participations.findById(id).orElseThrow(() -> missing("Participation", id));
        requireAssignedParticipation(result);
        return result;
    }

    public Participation attendance(UUID id, String action) {
        Participation p = participations.lockById(id).orElseThrow(() -> missing("Participation", id));
        if (p.getShoreExcursion() != null) requireScheduledOccurrence(p.getShoreExcursion());
        requireAssignedParticipation(p);
        Instant now = Instant.now();
        switch (action) {
            case "check-in" -> handleCheckIn(p, now);
            case "checkout" -> handleCheckOut(p, now);
            case "complete" -> handleCompleteAttendance(p);
            case "no-show" -> handleNoShow(p, now);
            default -> throw new IllegalArgumentException("Unsupported participation action");
        }
        return p;
    }

    private static void handleCheckIn(Participation p, Instant now) {
        if (p.getStatus() != ParticipationStatus.REGISTERED
                || p.getRegistration().getStatus() != RegistrationStatus.CONFIRMED) {
            invalid();
        }
        if (p.getOnboardActivity() != null && p.getOnboardActivity().getStatus() != OnboardActivityStatus.IN_PROGRESS) {
            invalid();
        }
        if (p.getShoreExcursion() != null && p.getShoreExcursion().getStatus() != ShoreExcursionStatus.IN_PROGRESS) {
            invalid();
        }
        p.setStatus(ParticipationStatus.CHECKED_IN);
        p.setCheckInTime(now);
    }

    private static void handleCheckOut(Participation p, Instant now) {
        if (p.getStatus() != ParticipationStatus.CHECKED_IN) {
            invalid();
        }
        p.setStatus(ParticipationStatus.IN_PROGRESS);
        p.setCheckOutTime(now);
    }

    private static void handleCompleteAttendance(Participation p) {
        if (p.getStatus() != ParticipationStatus.IN_PROGRESS) {
            invalid();
        }
        p.setStatus(ParticipationStatus.COMPLETED);
        p.getRegistration().setStatus(RegistrationStatus.COMPLETED);
    }

    private static void handleNoShow(Participation p, Instant now) {
        if (p.getStatus() != ParticipationStatus.REGISTERED
                || (p.getOnboardActivity() != null && p.getOnboardActivity().getEndTime().isAfter(now))
                || (p.getShoreExcursion() != null && p.getShoreExcursion().getPlannedReturnTime().isAfter(now))) {
            invalid();
        }
        p.setStatus(ParticipationStatus.NO_SHOW);
        p.getRegistration().setStatus(RegistrationStatus.COMPLETED);
    }

    private long occupied(UUID id) {
        return registrations.sumOnboardParticipants(
                id, List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED));
    }

    private long occupiedExcursion(UUID id) {
        return registrations.sumParticipants(
                id, List.of(RegistrationStatus.PENDING, RegistrationStatus.CONFIRMED));
    }

    private void assertRegistrationOwner(Registration r, UUID userId, boolean staff) {
        assertBookingPassengerOwner(r.getBookingPassenger(), userId, staff);
        if (!r.getPassenger().getPassengerId().equals(r.getBookingPassenger().getPassenger().getPassengerId())) {
            throw new IllegalStateException("Registration passenger does not match booking passenger");
        }
    }

    private void assertBookingPassengerOwner(BookingPassenger bp, UUID userId, boolean staff) {
        if (!staff && (bp.getPassenger().getUser() == null || !bp.getPassenger().getUser().getUserId().equals(userId))) {
            throw new AccessDeniedException(
                    "Booking passenger belongs to another passenger");
        }
    }

    private static void invalid() {
        throw new IllegalStateException("Invalid lifecycle transition");
    }

    private static EntityNotFoundException missing(String type, UUID id) {
        return new EntityNotFoundException(type + " not found: " + id);
    }
}
