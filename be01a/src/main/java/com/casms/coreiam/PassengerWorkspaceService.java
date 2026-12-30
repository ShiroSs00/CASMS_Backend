package com.casms.coreiam;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.PASSENGER;
import static com.casms.coreiam.PassengerWorkspaceDtos.*;
import static org.springframework.http.HttpStatus.*;

@Service
class PassengerWorkspaceService {
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final CatalogStore store;
    private final JdbcTemplate jdbc;
    private final PassengerIdentityService identityService;
    private final BookingClock clock;

    PassengerWorkspaceService(CatalogStore store, JdbcTemplate jdbc,
                              PassengerIdentityService identityService, BookingClock clock) {
        this.store = store;
        this.jdbc = jdbc;
        this.identityService = identityService;
        this.clock = clock;
    }

    // --- P04.2-02: Passenger Home Workspace ---

    @Transactional(readOnly = true)
    PassengerHomeView home(CorePrincipal actor) {
        store.authorize(actor, PASSENGER);
        var profile = identityService.getMyProfile(actor);
        var trips = identityService.listMyPersonalTrips(actor);

        List<PassengerHomeTripCard> inProgressTrips = new ArrayList<>();
        List<PassengerHomeTripCard> upcomingTrips = new ArrayList<>();
        int completedCount = 0;
        int managedCompanionTotal = 0;
        int totalActiveEnts = 0;
        int qrEligibleCount = 0;
        int bookerOnlyCount = 0;

        for (var t : trips) {
            boolean isParticipant = t.myBookingPassengerId() != null;
            if (!isParticipant && t.isBooker()) {
                bookerOnlyCount++;
            }
            int entCnt = t.myEntitlements().size();
            totalActiveEnts += entCnt;
            managedCompanionTotal += t.managedCompanions().size();
            boolean qrEligible = PassengerQrPolicy.activeVoyage(t.cruiseStatus())
                    && personalQrEligible(t.bookingId(), actor.id());
            if (qrEligible) qrEligibleCount++;

            var card = new PassengerHomeTripCard(
                    t.bookingId(), t.bookingCode(), t.cruiseId(), t.cruiseCode(), t.cruiseTitle(),
                    t.cruiseStatus(), t.departureAt(), t.returnAt(), t.shipName(), t.modelVersionId(),
                    isParticipant, t.isBooker(), t.myCabinCode(), entCnt, qrEligible, t.managedCompanions().size());

            // P04.2-02 + BE-R3-08 + BE-G5-06: Scope both IN_PROGRESS and APPROVED (upcoming) trips consistently
            boolean eligibleHomeTrip = isParticipant || !t.managedCompanions().isEmpty();
            if ("IN_PROGRESS".equals(t.cruiseStatus()) && eligibleHomeTrip) {
                inProgressTrips.add(card);
            } else if ("APPROVED".equals(t.cruiseStatus()) && eligibleHomeTrip) {
                upcomingTrips.add(card);
            } else if ("COMPLETED".equals(t.cruiseStatus())) {
                completedCount++;
            }
        }

        upcomingTrips.sort((a, b) -> a.departureAt().compareTo(b.departureAt()));
        PassengerHomeTripCard currentTrip = inProgressTrips.isEmpty() ? null : inProgressTrips.getFirst();
        boolean currentConflict = inProgressTrips.size() > 1;
        PassengerHomeTripCard nearestUpcoming = upcomingTrips.isEmpty() ? null : upcomingTrips.getFirst();

        Integer pendingClaims = jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_passenger_account_link l
                JOIN casms_core.booking b ON b.id = l.booking_id
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                WHERE l.linked_user_id = ? AND l.link_status = 'PENDING_VERIFICATION'
                  AND b.booking_status = 'CONFIRMED' AND c.status <> 'CANCELLED'
                """, Integer.class, actor.id());

        return new PassengerHomeView(
                profile, currentTrip, currentConflict, nearestUpcoming,
                upcomingTrips.size(), completedCount, pendingClaims == null ? 0 : pendingClaims,
                managedCompanionTotal, totalActiveEnts, qrEligibleCount, bookerOnlyCount);
    }

    // --- P04.2-04..07, 11..15: Personal Scoped Trip Detail ---

    @Transactional(readOnly = true)
    PersonalTripDetailView tripDetail(CorePrincipal actor, UUID bookingId) {
        store.authorize(actor, PASSENGER);
        var ctx = authorizeAndLoadTripContext(actor, bookingId);
        Instant now = clock.now();

        LocalDate depLocal = ctx.departureAt().atZone(VN_ZONE).toLocalDate();
        LocalDate retLocal = ctx.returnAt().minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int durationDays = (int) Math.max(1L, ChronoUnit.DAYS.between(depLocal, retLocal) + 1L);

        // BE-03: startCruise records to_status = 'IN_PROGRESS' in cruise_audit_log
        Instant actualStart = queryLifecycleTimestamp(ctx.cruiseId(), "IN_PROGRESS");
        Instant actualComplete = queryLifecycleTimestamp(ctx.cruiseId(), "COMPLETED");

        // Planned itinerary + recorded actual stop events (never fabricated!)
        var itinerary = loadTripItinerary(ctx.cruiseId());

        // Personal entitlements (only if actor is an ACTIVE participant on this booking)
        var windowsByOffering = loadOfferingWindows(ctx.cruiseId());
        List<TripEntitlementDetail> entitlements = ctx.myBookingPassengerId() == null
                ? List.of()
                : loadPersonalEntitlements(ctx.myBookingPassengerId(), windowsByOffering, now);

        // Informational menus for entitled/commercial offerings (zero internal cost/commission!)
        Set<UUID> entitledOfferingIds = entitlements.stream()
                .map(TripEntitlementDetail::cruiseOfferingId).collect(Collectors.toSet());
        List<TripServiceMenuView> menus = loadInformationalMenus(ctx.cruiseId(), entitledOfferingIds);

        // Regulations snapshot
        var regulations = jdbc.queryForList("""
                SELECT regulation_code, regulation_version, scope_kind, title, body
                FROM casms_core.cruise_regulation
                WHERE cruise_id = ?
                ORDER BY scope_kind, regulation_code, regulation_version
                """, ctx.cruiseId()).stream().map(r -> new CruiseDtos.PublicRegulationView(
                string(r, "regulation_code"), integer(r, "regulation_version"),
                string(r, "scope_kind"), string(r, "title"), string(r, "body"))).toList();

        // Same-booking travel companions (privacy-safe: displayName + managed flag ONLY; zero phone/email/ID/QR!)
        var travelCompanions = jdbc.queryForList("""
                SELECT bp.id, bp.full_name,
                       EXISTS (SELECT 1 FROM casms_core.booking_passenger_account_link l
                               WHERE l.booking_passenger_id = bp.id AND l.link_kind = 'MANAGED_COMPANION' AND l.link_status = 'ACTIVE') AS is_managed
                FROM casms_core.booking_passenger bp
                WHERE bp.booking_id = ?
                ORDER BY bp.full_name, bp.id
                """, bookingId).stream().map(r -> new TravelCompanionView(
                uuid(r, "id"), string(r, "full_name"),
                Boolean.TRUE.equals(r.get("is_managed")),
                uuid(r, "id").equals(ctx.myBookingPassengerId()))).toList();

        // Managed children (ONLY if actor is the booking's booker!)
        List<PassengerIdentityDtos.ManagedCompanionSummary> managedCompanions = ctx.isBooker()
                ? loadManagedCompanions(bookingId, actor.id())
                : List.of();

        // QR metadata (never returns raw token; never auto-rotates!)
        QrWorkspaceMetadata qrMeta = loadQrMetadata(ctx, actor.id());

        // Synced personal usage & activity attendance (reversed = false only; honest syncCompleteness!)
        PersonalUsageHistorySummary usageHistory = ctx.myBookingPassengerId() == null
                ? new PersonalUsageHistorySummary(0, 0, resolveSyncCompleteness(ctx.cruiseId(), ctx.cruiseStatus(), false), null, List.of(), List.of())
                : loadUsageHistory(ctx.cruiseId(), ctx.myBookingPassengerId(), ctx.cruiseStatus());

        // Ship map & asset availability metadata (pinned to cruise.model_version_id!)
        var assetInfo = loadAssetInfo(ctx.modelVersionId());
        var cacheMeta = new TripCacheMetadata(
                ctx.cruiseId(), ctx.shipId(), ctx.modelVersionId(),
                assetInfo.manifestSha256(), assetInfo.passengerSafe() ? assetInfo.assetSha256() : null,
                assetInfo.availability(), now);

        return new PersonalTripDetailView(
                bookingId, ctx.bookingCode(),
                ctx.cruiseId(), ctx.cruiseCode(), ctx.cruiseTitle(), ctx.cruiseStatus(),
                ctx.departureAt(), ctx.returnAt(), actualStart, actualComplete,
                durationDays, ctx.scopeCountry(),
                new CruiseDtos.PublicShipSummary(ctx.shipId(), ctx.shipCode(), ctx.shipName(), ctx.shipCapacity()),
                ctx.isBooker(), ctx.myBookingPassengerId() != null,
                ctx.myBookingPassengerId(), ctx.myFullName(),
                ctx.myPassengerStatus(), ctx.myCheckinStatus(),
                ctx.myCabinCode(), ctx.myCabinTypeName(), ctx.myDeckCode(),
                ctx.packageName(), qrMeta, itinerary, entitlements, menus, regulations,
                travelCompanions, managedCompanions, usageHistory,
                assetInfo.deckCount() > 0, assetInfo.availability(), cacheMeta);
    }

    // --- P04.2-08..10: Scoped Ship Map & Service Location Mapping ---

    @Transactional(readOnly = true)
    ShipMapView shipMap(CorePrincipal actor, UUID bookingId) {
        store.authorize(actor, PASSENGER);
        var ctx = authorizeAndLoadTripContext(actor, bookingId);
        var assetInfo = loadAssetInfo(ctx.modelVersionId());

        // Decks & areas strictly from cruise.model_version_id (never live ship master version!)
        var deckRows = jdbc.queryForList("""
                SELECT code, ordinal, name
                FROM casms_core.ship_model_deck
                WHERE model_version_id = ?
                ORDER BY ordinal ASC, code ASC
                """, ctx.modelVersionId());
        var areaRows = jdbc.queryForList("""
                SELECT sma.id AS model_area_id, sa.id AS physical_area_id, sma.code, sma.name,
                       sma.area_type, sma.deck_code, COALESCE(sa.operating_capacity, sma.capacity) AS cap,
                       sma.geometry::text AS geom_json
                FROM casms_core.ship_model_area sma
                LEFT JOIN casms_core.ship_area sa
                  ON sa.model_area_id = sma.id AND sa.ship_id = ?
                WHERE sma.model_version_id = ?
                  AND UPPER(COALESCE(sma.area_type, '')) NOT IN ('TECH', 'TECHNICAL', 'CREW', 'CREW_ONLY', 'STAFF_ONLY', 'RESTRICTED')
                  AND UPPER(COALESCE(sma.code, '')) NOT LIKE 'TECH%'
                  AND UPPER(COALESCE(sma.code, '')) NOT LIKE '%BRIDGE%'
                  AND LOWER(COALESCE(sma.name, '')) NOT LIKE '%không cho khách%'
                  AND LOWER(COALESCE(sma.name, '')) NOT LIKE '%wheelhouse%'
                ORDER BY sma.deck_code, sma.code
                """, ctx.shipId(), ctx.modelVersionId());

        Map<String, List<ShipMapAreaView>> areasByDeck = new LinkedHashMap<>();
        for (var a : areaRows) {
            String dk = string(a, "deck_code");
            areasByDeck.computeIfAbsent(dk, k -> new ArrayList<>()).add(new ShipMapAreaView(
                    uuid(a, "model_area_id"), uuid(a, "physical_area_id"),
                    string(a, "code"), string(a, "name"), string(a, "area_type"), dk,
                    a.get("cap") == null ? null : ((Number) a.get("cap")).intValue(),
                    string(a, "geom_json")));
        }

        List<ShipMapDeckView> decks = deckRows.stream().map(d -> new ShipMapDeckView(
                string(d, "code"), integer(d, "ordinal"), string(d, "name"),
                areasByDeck.getOrDefault(string(d, "code"), List.of()))).toList();

        // Cabin markers: ONLY actor's own cabin + (if booker) managed companions' cabins (zero other passengers!)
        List<ShipMapCabinMarker> cabinMarkers = new ArrayList<>();
        if (ctx.myBookingPassengerId() != null) {
            cabinMarkers.add(new ShipMapCabinMarker(
                    ctx.myBookingPassengerId(), ctx.myFullName(), ctx.myCabinCode(),
                    ctx.myCabinTypeName(), ctx.myDeckCode(), false, ctx.myModelCabinCode()));
        }
        if (ctx.isBooker()) {
            var childCabins = jdbc.queryForList("""
                    SELECT bp.id, bp.full_name, br.cabin_code_snapshot, br.cabin_type_name_snapshot,
                           sc.deck_code, sc.model_cabin_code
                    FROM casms_core.booking_passenger_account_link l
                    JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
                    JOIN casms_core.booking_room br ON br.id = bp.booking_room_id
                    JOIN casms_core.cruise_cabin cc ON cc.id = br.cruise_cabin_id
                    JOIN casms_core.ship_cabin sc ON sc.id = cc.ship_cabin_id
                    WHERE l.booking_id = ? AND l.link_kind = 'MANAGED_COMPANION'
                      AND l.managed_by_booker_id = ? AND l.link_status = 'ACTIVE'
                    ORDER BY bp.full_name
                    """, bookingId, actor.id());
            for (var cc : childCabins) {
                cabinMarkers.add(new ShipMapCabinMarker(
                        uuid(cc, "id"), string(cc, "full_name"), string(cc, "cabin_code_snapshot"),
                        string(cc, "cabin_type_name_snapshot"), string(cc, "deck_code"), true,
                        string(cc, "model_cabin_code")));
            }
        }

        // Per-offering entitlement map for this passenger
        Map<UUID, String> entSourceByOffering = new LinkedHashMap<>();
        if (ctx.myBookingPassengerId() != null) {
            for (var e : jdbc.queryForList("""
                    SELECT cruise_offering_id, entitlement_source
                    FROM casms_core.passenger_entitlement
                    WHERE booking_passenger_id = ? AND status = 'ACTIVE'
                    """, ctx.myBookingPassengerId())) {
                entSourceByOffering.put(uuid(e, "cruise_offering_id"), string(e, "entitlement_source"));
            }
        }

        // Onboard service markers (strictly from V34 frozen snapshots!) & Shore activities (never mapped to ship deck!)
        var windowsByOffering = loadOfferingWindows(ctx.cruiseId());
        List<ShipMapOnboardServiceMarker> onboardServices = new ArrayList<>();
        List<ShipMapShoreActivityView> shoreActivities = new ArrayList<>();
        for (var co : jdbc.queryForList("""
                SELECT id, offering_name, source_kind, benefit_category_snapshot,
                       location_summary_snapshot, ship_area_id_snapshot, model_area_id_snapshot, deck_code_snapshot
                FROM casms_core.cruise_offering
                WHERE cruise_id = ?
                ORDER BY offering_name, id
                """, ctx.cruiseId())) {
            UUID coId = uuid(co, "id");
            String cat = string(co, "benefit_category_snapshot");
            if (cat == null) cat = "SHIP_INCLUDED".equals(string(co, "source_kind")) ? "SHIP_INCLUDED" : "ONBOARD_SERVICE";
            boolean hasEnt = entSourceByOffering.containsKey(coId);
            String entSrc = entSourceByOffering.get(coId);
            var wins = windowsByOffering.getOrDefault(coId, List.of());

            if ("SHORE_ACTIVITY".equals(cat)) {
                shoreActivities.add(new ShipMapShoreActivityView(
                        coId, string(co, "offering_name"), string(co, "location_summary_snapshot"), hasEnt, wins));
            } else {
                onboardServices.add(new ShipMapOnboardServiceMarker(
                        coId, cat, string(co, "offering_name"),
                        string(co, "deck_code_snapshot"), uuid(co, "ship_area_id_snapshot"),
                        uuid(co, "model_area_id_snapshot"), string(co, "location_summary_snapshot"),
                        hasEnt, entSrc, wins));
            }
        }

        var cacheMeta = new TripCacheMetadata(
                ctx.cruiseId(), ctx.shipId(), ctx.modelVersionId(),
                assetInfo.manifestSha256(), assetInfo.passengerSafe() ? assetInfo.assetSha256() : null,
                assetInfo.availability(), clock.now());

        return new ShipMapView(
                bookingId, ctx.cruiseId(), ctx.shipId(), assetInfo.shipModelId(), ctx.modelVersionId(),
                ctx.shipCode(), ctx.shipName(), assetInfo.manifestSha256(),
                assetInfo.availability(),
                assetInfo.passengerSafe() ? assetInfo.assetSha256() : null,
                assetInfo.passengerSafe() ? assetInfo.byteLength() : null,
                assetInfo.passengerSafe() ? "/api/passenger/me/trips/" + bookingId + "/ship-map/asset" : null,
                decks, cabinMarkers, onboardServices, shoreActivities, cacheMeta);
    }

    // --- P04.2-09: Passenger-Safe 3D Model Asset Download ---

    @Transactional(readOnly = true)
    FleetDtos.BinaryAsset shipMapAsset(CorePrincipal actor, UUID bookingId) {
        store.authorize(actor, PASSENGER);
        var ctx = authorizeAndLoadTripContext(actor, bookingId);
        var rows = jdbc.queryForList("""
                SELECT a.asset_reference, a.passenger_safe, b.sha256, b.mime_type, b.byte_length, b.content
                FROM casms_core.ship_model_version_asset a
                JOIN casms_core.ship_model_asset_blob b ON b.sha256 = a.asset_sha256
                WHERE a.model_version_id = ?
                """, ctx.modelVersionId());
        if (rows.isEmpty()) {
            throw error(NOT_FOUND);
        }
        var row = rows.getFirst();
        if (!Boolean.TRUE.equals(row.get("passenger_safe"))) {
            // Fail-closed: internal GLB model not cleared for passenger exposure!
            throw error(CONFLICT);
        }
        return new FleetDtos.BinaryAsset(
                string(row, "asset_reference"),
                string(row, "sha256"), string(row, "mime_type"),
                ((Number) row.get("byte_length")).longValue(), (byte[]) row.get("content"));
    }

    // --- Internal Helpers ---

    private record TripContext(
            UUID bookingId, String bookingCode, UUID bookerUserId, boolean isBooker,
            UUID cruiseId, String cruiseCode, String cruiseTitle, String cruiseStatus,
            Instant departureAt, Instant returnAt, String scopeCountry,
            UUID shipId, String shipCode, String shipName, int shipCapacity, UUID modelVersionId,
            String packageName,
            UUID myBookingPassengerId, String myFullName, String myPassengerStatus, String myCheckinStatus,
            String myCabinCode, String myCabinTypeName, String myDeckCode, String myModelCabinCode) {}

    private TripContext authorizeAndLoadTripContext(CorePrincipal actor, UUID bookingId) {
        var bRows = jdbc.queryForList("""
                SELECT b.id, b.booking_code, b.booker_user_id, b.booking_status,
                       c.id AS cruise_id, c.code AS cruise_code, c.title AS cruise_title, c.status AS cruise_status,
                       c.departure_at, c.return_at, c.scope_country, c.ship_id, c.model_version_id,
                       s.code AS ship_code, s.name AS ship_name, s.operating_capacity,
                       bps.package_name_snapshot
                FROM casms_core.booking b
                JOIN casms_core.cruise c ON c.id = b.cruise_id
                JOIN casms_core.ship s ON s.id = c.ship_id
                JOIN casms_core.booking_package_snapshot bps ON bps.booking_id = b.id
                WHERE b.id = ?
                """, bookingId);
        if (bRows.isEmpty()) throw error(NOT_FOUND);
        var b = bRows.getFirst();
        if (!"CONFIRMED".equals(string(b, "booking_status"))) throw error(CONFLICT);

        boolean isBooker = actor.id().equals(uuid(b, "booker_user_id"));
        var linkRows = jdbc.queryForList("""
                SELECT l.booking_passenger_id, bp.full_name, bp.passenger_status, bp.checkin_status,
                       br.cabin_code_snapshot, br.cabin_type_name_snapshot, sc.deck_code, sc.model_cabin_code
                FROM casms_core.booking_passenger_account_link l
                JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
                JOIN casms_core.booking_room br ON br.id = bp.booking_room_id
                JOIN casms_core.cruise_cabin cc ON cc.id = br.cruise_cabin_id
                JOIN casms_core.ship_cabin sc ON sc.id = cc.ship_cabin_id
                WHERE l.booking_id = ? AND l.linked_user_id = ? AND l.link_status = 'ACTIVE'
                LIMIT 1
                """, bookingId, actor.id());
        if (!isBooker && linkRows.isEmpty()) {
            throw error(FORBIDDEN);
        }
        UUID myPaxId = linkRows.isEmpty() ? null : uuid(linkRows.getFirst(), "booking_passenger_id");
        return new TripContext(
                bookingId, string(b, "booking_code"), uuid(b, "booker_user_id"), isBooker,
                uuid(b, "cruise_id"), string(b, "cruise_code"), string(b, "cruise_title"), string(b, "cruise_status"),
                instant(b, "departure_at"), instant(b, "return_at"), string(b, "scope_country"),
                uuid(b, "ship_id"), string(b, "ship_code"), string(b, "ship_name"),
                integer(b, "operating_capacity"), uuid(b, "model_version_id"),
                string(b, "package_name_snapshot"),
                myPaxId,
                myPaxId == null ? null : string(linkRows.getFirst(), "full_name"),
                myPaxId == null ? null : string(linkRows.getFirst(), "passenger_status"),
                myPaxId == null ? null : string(linkRows.getFirst(), "checkin_status"),
                myPaxId == null ? null : string(linkRows.getFirst(), "cabin_code_snapshot"),
                myPaxId == null ? null : string(linkRows.getFirst(), "cabin_type_name_snapshot"),
                myPaxId == null ? null : string(linkRows.getFirst(), "deck_code"),
                myPaxId == null ? null : string(linkRows.getFirst(), "model_cabin_code"));
    }

    private Instant queryLifecycleTimestamp(UUID cruiseId, String toStatus) {
        var rows = jdbc.queryForList("""
                SELECT created_at FROM casms_core.cruise_lifecycle_event
                WHERE cruise_id = ? AND to_status = ?
                ORDER BY created_at DESC LIMIT 1
                """, cruiseId, toStatus);
        return rows.isEmpty() ? null : instant(rows.getFirst(), "created_at");
    }

    private List<TripStopSchedule> loadTripItinerary(UUID cruiseId) {
        var stops = jdbc.queryForList("""
                SELECT cp.id, cp.seq, p.code AS port_code, p.name AS port_name, cp.country_code,
                       cp.arrival_at, cp.departure_at, cp.earliest_disembark_at, cp.all_aboard_deadline_at
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq
                """, cruiseId);
        List<TripStopSchedule> out = new ArrayList<>();
        for (var s : stops) {
            UUID stopId = uuid(s, "id");
            Instant plannedArr = instant(s, "arrival_at");
            Instant plannedDep = instant(s, "departure_at");
            var actuals = jdbc.queryForList("""
                    SELECT event_type, actual_at FROM casms_core.actual_stop_event
                    WHERE cruise_port_id = ? AND is_canonical = true
                    ORDER BY actual_at ASC
                    """, stopId);
            Instant actArr = null, actDep = null;
            for (var a : actuals) {
                String et = string(a, "event_type");
                if ("ACTUAL_ARRIVAL".equals(et)) actArr = instant(a, "actual_at");
                if ("ACTUAL_DEPARTURE".equals(et)) actDep = instant(a, "actual_at");
            }
            var estRows = jdbc.queryForList("""
                    SELECT estimated_arrival_at, estimated_departure_at, public_safe_reason, recorded_at
                    FROM casms_core.operational_stop_estimate
                    WHERE cruise_port_id = ? AND is_current = true
                    LIMIT 1
                    """, stopId);
            Instant estArr = null, estDep = null, estUpdatedAt = null;
            String publicSafeMsg = null;
            if (!estRows.isEmpty()) {
                var e = estRows.getFirst();
                estArr = instant(e, "estimated_arrival_at");
                estDep = instant(e, "estimated_departure_at");
                publicSafeMsg = string(e, "public_safe_reason");
                estUpdatedAt = instant(e, "recorded_at");
            }
            Instant effArr = actArr != null ? actArr : (estArr != null ? estArr : plannedArr);
            Instant effDep = actDep != null ? actDep : (estDep != null ? estDep : plannedDep);
            int arrDelay = (int) java.time.Duration.between(plannedArr, effArr).toMinutes();
            int depDelay = (int) java.time.Duration.between(plannedDep, effDep).toMinutes();
            int delayMin = Math.max(arrDelay, depDelay);
            String actualStatus = (actArr != null || actDep != null) ? "RECORDED" : "NOT_RECORDED";
            String timingStatus;
            if (actArr != null || actDep != null) {
                timingStatus = delayMin > 0 ? "ACTUAL_DELAYED" : "ACTUAL_RECORDED";
            } else if (!estRows.isEmpty() && delayMin > 0) {
                timingStatus = "DELAYED_ESTIMATE";
            } else {
                timingStatus = "ON_SCHEDULE";
            }
            out.add(new TripStopSchedule(
                    integer(s, "seq"), string(s, "port_code"), string(s, "port_name"),
                    string(s, "country_code"), plannedArr, plannedDep,
                    instant(s, "earliest_disembark_at"), instant(s, "all_aboard_deadline_at"),
                    actualStatus, actArr, actDep,
                    estArr, estDep, effArr, effDep,
                    timingStatus, delayMin, publicSafeMsg, estUpdatedAt));
        }
        return out;
    }

    private Map<UUID, List<TripOfferingWindowView>> loadOfferingWindows(UUID cruiseId) {
        Map<UUID, List<TripOfferingWindowView>> map = new LinkedHashMap<>();
        for (var w : jdbc.queryForList("""
                SELECT id, cruise_offering_id, cruise_port_id, seq, starts_at, ends_at, capacity
                FROM casms_core.offering_window
                WHERE cruise_id = ?
                ORDER BY starts_at ASC, seq ASC
                """, cruiseId)) {
            map.computeIfAbsent(uuid(w, "cruise_offering_id"), k -> new ArrayList<>())
                    .add(new TripOfferingWindowView(uuid(w, "id"), integer(w, "seq"),
                            uuid(w, "cruise_port_id"), instant(w, "starts_at"), instant(w, "ends_at"),
                            integer(w, "capacity")));
        }
        return map;
    }

    private List<TripEntitlementDetail> loadPersonalEntitlements(UUID paxId,
                                                                 Map<UUID, List<TripOfferingWindowView>> windows,
                                                                 Instant now) {
        Set<UUID> usedOfferingIds = new HashSet<>();
        for (var u : jdbc.queryForList("""
                SELECT DISTINCT cruise_offering_id
                FROM casms_core.service_usage_event
                WHERE booking_passenger_id = ? AND reversed = false
                """, paxId)) {
            usedOfferingIds.add(uuid(u, "cruise_offering_id"));
        }
        return jdbc.queryForList("""
                SELECT pe.id, pe.cruise_offering_id, pe.entitlement_source, pe.status, pe.valid_from, pe.valid_to,
                       co.offering_name, co.source_kind, co.benefit_category_snapshot, co.description_snapshot,
                       co.location_summary_snapshot, co.deck_code_snapshot, co.model_area_id_snapshot,
                       co.usage_conditions_snapshot
                FROM casms_core.passenger_entitlement pe
                JOIN casms_core.cruise_offering co ON co.id = pe.cruise_offering_id
                WHERE pe.booking_passenger_id = ?
                ORDER BY pe.entitlement_source, co.offering_name
                """, paxId).stream().map(r -> {
            UUID coId = uuid(r, "cruise_offering_id");
            String cat = string(r, "benefit_category_snapshot");
            if (cat == null) cat = "SHIP_INCLUDED".equals(string(r, "source_kind")) ? "SHIP_INCLUDED" : "ONBOARD_SERVICE";
            var wins = windows.getOrDefault(coId, List.of());
            boolean currentlyScheduled = wins.stream()
                    .anyMatch(w -> !now.isBefore(w.startsAt()) && now.isBefore(w.endsAt()));
            String entStatus = string(r, "status");
            Instant validTo = instant(r, "valid_to");
            String usageState;
            if (!"ACTIVE".equals(entStatus)) {
                usageState = "REVOKED";
            } else if (usedOfferingIds.contains(coId)) {
                usageState = "USED";
            } else if (validTo != null && !now.isBefore(validTo)) {
                usageState = "EXPIRED";
            } else {
                usageState = "HAS_ENTITLEMENT";
            }
            return new TripEntitlementDetail(
                    uuid(r, "id"), coId, cat, string(r, "offering_name"),
                    string(r, "description_snapshot"), string(r, "entitlement_source"),
                    entStatus, instant(r, "valid_from"), validTo,
                    string(r, "location_summary_snapshot"), string(r, "deck_code_snapshot"),
                    uuid(r, "model_area_id_snapshot"), string(r, "usage_conditions_snapshot"),
                    usageState, currentlyScheduled, wins);
        }).toList();
    }

    private List<TripServiceMenuView> loadInformationalMenus(UUID cruiseId, Set<UUID> entitledOfferingIds) {
        if (entitledOfferingIds.isEmpty()) return List.of();
        var menuRows = jdbc.queryForList("""
                SELECT co.id AS cruise_offering_id, co.offering_name, co.location_summary_snapshot,
                       sm.id AS menu_id, sm.name AS menu_name, sm.version
                FROM casms_core.cruise_offering co
                JOIN casms_core.supplier_menu sm ON sm.id = co.menu_id
                WHERE co.cruise_id = ? AND co.menu_id IS NOT NULL
                ORDER BY co.offering_name
                """, cruiseId);
        List<TripServiceMenuView> out = new ArrayList<>();
        for (var m : menuRows) {
            UUID coId = uuid(m, "cruise_offering_id");
            if (!entitledOfferingIds.contains(coId)) continue;
            UUID menuId = uuid(m, "menu_id");
            var items = jdbc.queryForList("""
                    SELECT id, display_name, portion_description, sort_order, enabled
                    FROM casms_core.supplier_menu_item
                    WHERE menu_id = ? AND enabled = true
                    ORDER BY sort_order ASC, display_name ASC
                    """, menuId).stream().map(i -> new TripMenuItemView(
                    uuid(i, "id"), string(i, "display_name"), string(i, "portion_description"),
                    integer(i, "sort_order"), Boolean.TRUE.equals(i.get("enabled")))).toList();
            out.add(new TripServiceMenuView(menuId, coId, string(m, "offering_name"),
                    string(m, "menu_name"), integer(m, "version"),
                    string(m, "location_summary_snapshot"), "CURRENT_INFORMATIONAL", items));
        }
        return out;
    }

    private List<PassengerIdentityDtos.ManagedCompanionSummary> loadManagedCompanions(UUID bookingId, UUID bookerId) {
        return jdbc.queryForList("""
                SELECT bp.id, bp.full_name, bp.date_of_birth, bp.nationality,
                       br.cabin_code_snapshot, bp.passenger_status, bp.checkin_status,
                       (SELECT count(*) FROM casms_core.passenger_entitlement pe
                        WHERE pe.booking_passenger_id = bp.id AND pe.status = 'ACTIVE') AS ent_cnt
                FROM casms_core.booking_passenger_account_link l
                JOIN casms_core.booking_passenger bp ON bp.id = l.booking_passenger_id
                JOIN casms_core.booking_room br ON br.id = bp.booking_room_id
                WHERE l.booking_id = ? AND l.link_kind = 'MANAGED_COMPANION'
                  AND l.managed_by_booker_id = ? AND l.link_status = 'ACTIVE'
                ORDER BY bp.full_name
                """, bookingId, bookerId).stream().map(c -> new PassengerIdentityDtos.ManagedCompanionSummary(
                uuid(c, "id"), string(c, "full_name"),
                ((Date) c.get("date_of_birth")).toLocalDate(), string(c, "nationality"),
                string(c, "cabin_code_snapshot"), string(c, "passenger_status"),
                string(c, "checkin_status"), ((Number) c.get("ent_cnt")).intValue())).toList();
    }

    private boolean personalQrEligible(UUID bookingId, UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.booking b
                    JOIN casms_core.booking_passenger bp ON bp.booking_id = b.id
                    JOIN casms_core.booking_passenger_account_link l ON l.booking_passenger_id = bp.id AND l.booking_id = b.id
                    WHERE b.id = ? AND b.booking_status = 'CONFIRMED' AND b.payment_status = 'PAID'
                      AND bp.passenger_status = 'CONFIRMED' AND l.link_status = 'ACTIVE'
                      AND (l.linked_user_id = ? OR (l.link_kind = 'MANAGED_COMPANION'
                           AND b.booker_user_id = ? AND l.managed_by_booker_id = ?))
                )
                """, Boolean.class, bookingId, userId, userId, userId));
    }

    private QrWorkspaceMetadata loadQrMetadata(TripContext ctx, UUID userId) {
        boolean eligible = PassengerQrPolicy.activeVoyage(ctx.cruiseStatus())
                && personalQrEligible(ctx.bookingId(), userId);
        String activeStatus = null;
        Instant activeExp = null;
        if (ctx.myBookingPassengerId() != null) {
            var qrs = jdbc.queryForList("""
                    SELECT status, expires_at FROM casms_core.passenger_qr_credential
                    WHERE booking_passenger_id = ? AND status = 'ACTIVE' AND expires_at > ?
                    ORDER BY issued_at DESC LIMIT 1
                    """, ctx.myBookingPassengerId(), Timestamp.from(clock.now()));
            if (!qrs.isEmpty()) {
                activeStatus = string(qrs.getFirst(), "status");
                activeExp = instant(qrs.getFirst(), "expires_at");
            }
        }
        List<String> actions = eligible
                ? (activeStatus != null ? List.of("ROTATE_QR", "REVOKE_QR") : List.of("ISSUE_QR"))
                : List.of();
        return new QrWorkspaceMetadata(eligible, activeStatus, activeExp, actions);
    }

    private PersonalUsageHistorySummary loadUsageHistory(UUID cruiseId, UUID paxId, String cruiseStatus) {
        // Strictly exclude reversed usage events!
        var usages = jdbc.queryForList("""
                SELECT u.id, u.cruise_offering_id, co.offering_name, u.occurred_at, u.received_at,
                       u.sync_status, co.location_summary_snapshot
                FROM casms_core.service_usage_event u
                JOIN casms_core.cruise_offering co ON co.id = u.cruise_offering_id
                WHERE u.booking_passenger_id = ? AND u.reversed = false
                ORDER BY u.occurred_at DESC
                """, paxId).stream().map(r -> new PersonalUsageEventView(
                uuid(r, "id"), uuid(r, "cruise_offering_id"), string(r, "offering_name"),
                instant(r, "occurred_at"), instant(r, "received_at"),
                string(r, "sync_status"), string(r, "location_summary_snapshot"))).toList();

        var attRows = jdbc.queryForList("""
                SELECT a.id, a.cruise_offering_id, co.offering_name, a.offering_window_id,
                       a.location_context, a.attendance_status, a.occurred_at, a.received_at
                FROM casms_core.activity_attendance a
                JOIN casms_core.cruise_offering co ON co.id = a.cruise_offering_id
                WHERE a.booking_passenger_id = ? AND a.attendance_status = 'ATTENDED'
                ORDER BY a.occurred_at DESC
                """, paxId);
        var attendances = attRows.stream().map(r -> new PersonalAttendanceView(
                uuid(r, "id"), uuid(r, "cruise_offering_id"), string(r, "offering_name"),
                uuid(r, "offering_window_id"), string(r, "location_context"),
                string(r, "attendance_status"), instant(r, "occurred_at"))).toList();

        Instant lastUsageSync = usages.stream().map(PersonalUsageEventView::receivedAt)
                .filter(i -> i != null).max(Instant::compareTo).orElse(null);
        Instant lastAttSync = attRows.stream().map(r -> instant(r, "received_at"))
                .filter(i -> i != null).max(Instant::compareTo).orElse(null);
        Instant lastSyncedAt = (lastUsageSync == null) ? lastAttSync
                : (lastAttSync == null || lastUsageSync.isAfter(lastAttSync) ? lastUsageSync : lastAttSync);

        String completeness = resolveSyncCompleteness(cruiseId, cruiseStatus, !usages.isEmpty() || !attendances.isEmpty());
        return new PersonalUsageHistorySummary(usages.size(), attendances.size(), completeness, lastSyncedAt, usages, attendances);
    }

    private String resolveSyncCompleteness(UUID cruiseId, String cruiseStatus, boolean hasEvents) {
        if ("APPROVED".equals(cruiseStatus)) {
            return "NOT_STARTED";
        }
        if ("IN_PROGRESS".equals(cruiseStatus)) {
            return "IN_PROGRESS_SYNC_INCOMPLETE";
        }
        if ("COMPLETED".equals(cruiseStatus)) {
            var states = jdbc.queryForList(
                    "SELECT sync_status, source_inventory_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
            if (!states.isEmpty()) {
                String st = string(states.getFirst(), "sync_status");
                String inv = string(states.getFirst(), "source_inventory_status");
                if ("LEGACY_PRE_V36".equals(inv)) {
                    return hasEvents ? "COMPLETED_VOYAGE" : "COMPLETED_NO_RECORDED_EVENTS";
                }
                return switch (st) {
                    case "CLOSED" -> "SYNCHRONIZED_AND_CLOSED";
                    case "REVIEW_REQUIRED" -> "UNDER_RECONCILIATION";
                    default -> "COMPLETED_AWAITING_POS_SYNC";
                };
            }
            return "COMPLETED_SYNC_STATUS_UNKNOWN";
        }
        return "NO_RECORDED_EVENTS_SYNC_UNKNOWN";
    }

    private record AssetInfo(UUID shipModelId, String manifestSha256, int deckCount,
                             boolean hasAsset, boolean passengerSafe, String assetSha256, Long byteLength) {
        String availability() {
            if (!hasAsset) return "NO_ASSET";
            return passengerSafe ? "AVAILABLE" : "PASSENGER_SAFE_ASSET_PENDING";
        }
    }

    private AssetInfo loadAssetInfo(UUID modelVersionId) {
        var ver = store.one("SELECT model_id, manifest_sha256 FROM casms_core.ship_model_version WHERE id = ?", modelVersionId);
        int decks = jdbc.queryForObject("SELECT count(*) FROM casms_core.ship_model_deck WHERE model_version_id = ?",
                Integer.class, modelVersionId);
        var assets = jdbc.queryForList("""
                SELECT a.passenger_safe, a.asset_sha256, b.byte_length
                FROM casms_core.ship_model_version_asset a
                JOIN casms_core.ship_model_asset_blob b ON b.sha256 = a.asset_sha256
                WHERE a.model_version_id = ?
                """, modelVersionId);
        if (assets.isEmpty()) {
            return new AssetInfo(uuid(ver, "model_id"), string(ver, "manifest_sha256"), decks, false, false, null, null);
        }
        var a = assets.getFirst();
        return new AssetInfo(uuid(ver, "model_id"), string(ver, "manifest_sha256"), decks, true,
                Boolean.TRUE.equals(a.get("passenger_safe")), string(a, "asset_sha256"),
                ((Number) a.get("byte_length")).longValue());
    }

    private static UUID uuid(Map<String, Object> r, String k) { return (UUID) r.get(k); }
    private static String string(Map<String, Object> r, String k) { return r.get(k) == null ? null : r.get(k).toString(); }
    private static int integer(Map<String, Object> r, String k) { return ((Number) r.get(k)).intValue(); }
    private static Instant instant(Map<String, Object> r, String k) {
        Object v = r.get(k);
        return v == null ? null : ((Timestamp) v).toInstant();
    }
}
