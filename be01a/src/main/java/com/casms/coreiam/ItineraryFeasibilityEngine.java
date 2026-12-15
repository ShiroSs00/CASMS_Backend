package com.casms.coreiam;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure deterministic ITX/HITX domain engine for maritime itinerary graph validation,
 * sailing leg feasibility, stop insertion (KEEP & SHIFT downstream), shore window calculation,
 * shore tour eligibility (strict supplier availability — never blind fallback),
 * and resource/capacity checks.
 */
final class ItineraryFeasibilityEngine {
    static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    enum FeasibilityStatus { FEASIBLE, BLOCKED, UNKNOWN }
    enum IssueSeverity { BLOCKER, WARNING, UNKNOWN, PASS }
    enum DurationBasis { TOTAL_INCLUSIVE, COMPONENT_BASED }
    enum InsertMode { KEEP_DOWNSTREAM_SCHEDULE, SHIFT_DOWNSTREAM_SCHEDULE }

    record FeasibilityIssue(
            String code,
            IssueSeverity severity,
            String gate,
            String entityType,
            UUID entityId,
            String field,
            Object actual,
            Object required,
            String unit,
            Long delta,
            List<UUID> affectedEntityIds,
            String suggestion
    ) {}

    record RouteSpec(
            UUID routeLegVersionId,
            UUID originPortId,
            UUID destinationPortId,
            UUID shipModelVersionId,
            UUID shipId,
            int version,
            int confirmedTravelMinutes,
            int planningBufferMinutes,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String status,
            String sourceReference,
            String confirmedByExternal
    ) {
        int requiredSailingMinutes() {
            return confirmedTravelMinutes + planningBufferMinutes;
        }
    }

    record StopNode(
            UUID stopId,
            int seq,
            UUID portId,
            String portCode,
            String countryCode,
            String portStatus,
            String pointKind,
            Instant arrivalAt,
            Instant departureAt
    ) {}

    record LegEvaluation(
            UUID legId,
            int seq,
            UUID fromStopId,
            UUID toStopId,
            UUID fromPortId,
            UUID toPortId,
            UUID routeLegVersionId,
            Instant plannedDepartureAt,
            Instant plannedArrivalAt,
            Integer confirmedTravelMinutes,
            Integer planningBufferMinutes,
            Integer requiredSailingMinutes,
            Instant planningEarliestArrivalAt,
            long allocatedSailingMinutes,
            Long slackMinutes,
            FeasibilityStatus status,
            List<FeasibilityIssue> issues
    ) {}

    record ShoreWindowEvaluation(
            UUID stopId,
            Instant plannedArrivalAt,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            Instant plannedDepartureAt,
            boolean shoreAccessApplicable,
            long portStayMinutes,
            Long shoreAvailableMinutes,
            FeasibilityStatus status,
            List<FeasibilityIssue> issues
    ) {}

    record TimeRange(Instant start, Instant end) {}

    record TourTermsSpec(
            UUID offeringId,
            UUID destinationPortId,
            DurationBasis durationBasis,
            Integer outboundTransferMinutes,
            Integer activityDurationMinutes,
            Integer returnTransferMinutes,
            int tourBufferMinutes,
            Integer totalDurationMinutes,
            Integer confirmedCapacity,
            List<TimeRange> supplierAvailabilityWindows,
            boolean tripSpecificConfirmed
    ) {}

    record TourEligibilityResult(
            UUID offeringId,
            FeasibilityStatus status,
            Integer requiredTourMinutes,
            Instant earliestStartAt,
            Instant latestStartAt,
            Instant proposedStartAt,
            Instant plannedReturnAt,
            Long slackMinutes,
            List<FeasibilityIssue> issues
    ) {}

    record InsertStopOption(
            InsertMode mode,
            FeasibilityStatus status,
            Instant candidateEarliestArrivalAt,
            Instant candidateLatestDepartureAt,
            Long maxStayMinutes,
            int requestedStayMinutes,
            Long remainingSlackMinutes,
            long downstreamShiftMinutes,
            Instant shiftedCruiseReturnAt,
            List<FeasibilityIssue> issues
    ) {}

    /**
     * HITX-01: Validate the COMPLETE itinerary graph — stop sequence, boundary coverage,
     * exact adjacency (stops[i-1] -> stops[i]), no missing/duplicate/disconnected legs,
     * and exact planned departure/arrival alignment between stops and legs.
     */
    static List<FeasibilityIssue> evaluateItineraryGraph(
            UUID cruiseId,
            List<StopNode> stops,
            List<LegEvaluation> legs,
            String scopeCountry,
            Instant cruiseDepartureAt,
            Instant cruiseReturnAt
    ) {
        List<FeasibilityIssue> issues = new ArrayList<>();
        if (stops == null || stops.isEmpty()) {
            issues.add(new FeasibilityIssue("CRUISE_PORTS_MISSING", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE", cruiseId, "stops", 0, ">=1", "COUNT", -1L, List.of(cruiseId),
                    "Cần ít nhất một điểm dừng hợp lệ trong lịch trình."));
            return issues;
        }

        List<StopNode> ordered = stops.stream().sorted(Comparator.comparingInt(StopNode::seq)).toList();
        int expectedSeq = 1;
        Instant prevDep = null;
        for (StopNode s : ordered) {
            if (s.seq() != expectedSeq++) {
                issues.add(new FeasibilityIssue("ITINERARY_STOP_SEQUENCE_INVALID", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", s.stopId(), "seq", s.seq(), expectedSeq - 1, "SEQ", null,
                        List.of(s.stopId()), "Thứ tự điểm dừng phải liên tục từ 1..N."));
            }
            if (s.arrivalAt().isBefore(cruiseDepartureAt) || s.departureAt().isAfter(cruiseReturnAt)
                    || s.departureAt().isBefore(s.arrivalAt()) || (prevDep != null && s.arrivalAt().isBefore(prevDep))) {
                issues.add(new FeasibilityIssue("LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", s.stopId(), "arrivalAt/departureAt",
                        s.arrivalAt() + ".." + s.departureAt(), cruiseDepartureAt + ".." + cruiseReturnAt,
                        "TIMESTAMP", null, List.of(s.stopId()),
                        "Mốc thời gian điểm dừng nằm ngoài khung chuyến hoặc chồng lấn điểm trước."));
            }
            if (scopeCountry != null && !scopeCountry.equals(s.countryCode())) {
                issues.add(new FeasibilityIssue("PORT_SCOPE_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", s.stopId(), "countryCode", s.countryCode(), scopeCountry, "COUNTRY", null,
                        List.of(s.stopId()), "Cảng ngoài phạm vi nội địa " + scopeCountry + "."));
            }
            if (!"ACTIVE".equals(s.portStatus()) || "WAYPOINT".equals(s.pointKind())) {
                issues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", s.stopId(), "status/pointKind", s.portStatus() + "/" + s.pointKind(),
                        "ACTIVE/PORT|ANCHORAGE", "STATUS", null, List.of(s.stopId()),
                        "Điểm dừng không hợp lệ hoặc đã ngừng hoạt động."));
            }
            prevDep = s.departureAt();
        }

        // For any multi-stop voyage (N >= 2), verify EXACT N-1 adjacent legs matching stops[i-1] -> stops[i]!
        List<LegEvaluation> safeLegs = legs == null ? List.of() : legs;
        int expectedLegCount = Math.max(0, ordered.size() - 1);
        if (ordered.size() >= 2) {
            Set<UUID> matchedLegIds = new LinkedHashSet<>();
            for (int i = 0; i < expectedLegCount; i++) {
                StopNode from = ordered.get(i);
                StopNode to = ordered.get(i + 1);
                List<LegEvaluation> matching = safeLegs.stream()
                        .filter(l -> l.fromStopId().equals(from.stopId()) && l.toStopId().equals(to.stopId()))
                        .toList();
                if (matching.isEmpty()) {
                    issues.add(new FeasibilityIssue("ITINERARY_LEG_MISSING", IssueSeverity.BLOCKER, "SUBMIT",
                            "CRUISE", cruiseId, "legs", safeLegs.size(), expectedLegCount, "COUNT",
                            (long) safeLegs.size() - expectedLegCount,
                            List.of(from.stopId(), to.stopId()),
                            "Thiếu chặng di chuyển nối từ điểm " + from.portCode() + " (seq " + from.seq()
                                    + ") tới " + to.portCode() + " (seq " + to.seq() + ")."));
                } else {
                    if (matching.size() > 1) {
                        issues.add(new FeasibilityIssue("ITINERARY_LEG_DUPLICATE", IssueSeverity.BLOCKER, "SUBMIT",
                                "CRUISE", cruiseId, "legs", matching.size(), 1, "COUNT",
                                (long) matching.size() - 1, List.of(from.stopId(), to.stopId()),
                                "Tồn tại nhiều hơn một chặng nối cùng cặp điểm dừng liền kề."));
                    }
                    LegEvaluation leg = matching.get(0);
                    matchedLegIds.add(leg.legId());
                    if (!leg.plannedDepartureAt().equals(from.departureAt())
                            || !leg.plannedArrivalAt().equals(to.arrivalAt())) {
                        issues.add(new FeasibilityIssue("ITINERARY_LEG_TIME_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                                "CRUISE_LEG", leg.legId(), "plannedDepartureAt/plannedArrivalAt",
                                leg.plannedDepartureAt() + ".." + leg.plannedArrivalAt(),
                                from.departureAt() + ".." + to.arrivalAt(), "TIMESTAMP", null,
                                List.of(from.stopId(), to.stopId()),
                                "Thời gian chặng không khớp giờ rời điểm trước hoặc giờ đến điểm kế tiếp."));
                    }
                    issues.addAll(leg.issues());
                }
            }
            for (LegEvaluation l : safeLegs) {
                if (!matchedLegIds.contains(l.legId())) {
                    issues.add(new FeasibilityIssue("ITINERARY_LEG_DISCONNECTED", IssueSeverity.BLOCKER, "SUBMIT",
                            "CRUISE_LEG", l.legId(), "fromStopId/toStopId",
                            l.fromStopId() + "->" + l.toStopId(), "ADJACENT_STOPS", "LEG", null,
                            List.of(l.fromStopId(), l.toStopId()),
                            "Chặng không nối hai điểm dừng liền kề hợp lệ trong hành trình."));
                }
            }
        } else if (!safeLegs.isEmpty()) {
            issues.add(new FeasibilityIssue("ITINERARY_LEG_DISCONNECTED", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE", cruiseId, "legs", safeLegs.size(), 0, "COUNT", (long) safeLegs.size(),
                    List.of(cruiseId), "Hành trình chỉ có 1 điểm dừng nhưng lại tồn tại chặng di chuyển."));
        }
        return issues;
    }

    /**
     * ITX-02 / ITX-03: Evaluate a single sailing leg from actual fromPortId to actual toPortId.
     */
    static LegEvaluation evaluateLeg(
            UUID legId,
            int seq,
            UUID fromStopId,
            UUID toStopId,
            UUID fromPortId,
            UUID toPortId,
            Instant plannedDepartureAt,
            Instant plannedArrivalAt,
            RouteSpec route,
            UUID cruiseShipId,
            UUID cruiseModelVersionId
    ) {
        List<FeasibilityIssue> issues = new ArrayList<>();
        long allocated = Duration.between(plannedDepartureAt, plannedArrivalAt).toMinutes();

        if (allocated <= 0) {
            issues.add(new FeasibilityIssue(
                    "LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_LEG", legId, "plannedArrivalAt",
                    allocated, 1, "MINUTE", allocated - 1,
                    List.of(fromStopId, toStopId),
                    "Giờ đến phải sau giờ khởi hành của chặng trước."
            ));
            return new LegEvaluation(legId, seq, fromStopId, toStopId, fromPortId, toPortId,
                    route == null ? null : route.routeLegVersionId(),
                    plannedDepartureAt, plannedArrivalAt,
                    route == null ? null : route.confirmedTravelMinutes(),
                    route == null ? null : route.planningBufferMinutes(),
                    route == null ? null : route.requiredSailingMinutes(),
                    route == null ? null : plannedDepartureAt.plusSeconds(route.requiredSailingMinutes() * 60L),
                    allocated, null, FeasibilityStatus.BLOCKED, List.copyOf(issues));
        }

        if (route == null) {
            issues.add(new FeasibilityIssue(
                    "ROUTE_NOT_CONFIRMED", IssueSeverity.UNKNOWN, "SUBMIT",
                    "CRUISE_LEG", legId, "routeLegVersionId",
                    null, "CONFIRMED_ROUTE", "ROUTE", null,
                    List.of(fromStopId, toStopId),
                    "Chưa có dữ liệu tuyến đã xác nhận theo chiều đi từ cảng xuất phát đến cảng đích."
            ));
            return new LegEvaluation(legId, seq, fromStopId, toStopId, fromPortId, toPortId,
                    null, plannedDepartureAt, plannedArrivalAt,
                    null, null, null, null, allocated, null, FeasibilityStatus.UNKNOWN, List.copyOf(issues));
        }

        boolean directionMatch = route.originPortId().equals(fromPortId) && route.destinationPortId().equals(toPortId);
        boolean confirmed = "CONFIRMED".equals(route.status());
        boolean shipApplicable = (route.shipId() == null || route.shipId().equals(cruiseShipId))
                && (route.shipModelVersionId() == null || route.shipModelVersionId().equals(cruiseModelVersionId));
        LocalDate depDateVn = plannedDepartureAt.atZone(VN_ZONE).toLocalDate();
        boolean dateValid = !depDateVn.isBefore(route.effectiveFrom()) && !depDateVn.isAfter(route.effectiveTo());

        if (!directionMatch || !confirmed || !shipApplicable || !dateValid) {
            String reason = !directionMatch ? "Hướng chặng không khớp tuyến xác nhận (không tự đảo chiều)."
                    : !confirmed ? "Phiên bản tuyến không ở trạng thái CONFIRMED."
                    : !shipApplicable ? "Tuyến không áp dụng cho tàu hoặc phiên bản mẫu tàu của chuyến."
                    : "Tuyến đã hết hiệu lực tại ngày khởi hành " + depDateVn + ".";
            issues.add(new FeasibilityIssue(
                    "ROUTE_NOT_APPLICABLE", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_LEG", legId, "routeLegVersionId",
                    route.routeLegVersionId(), "APPLICABLE_CONFIRMED_ROUTE", "ROUTE", null,
                    List.of(fromStopId, toStopId), reason
            ));
        }

        int req = route.requiredSailingMinutes();
        Instant earliestArr = plannedDepartureAt.plusSeconds(req * 60L);
        long slack = allocated - req;
        if (slack < 0) {
            issues.add(new FeasibilityIssue(
                    "LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_LEG", legId, "plannedArrivalAt",
                    allocated, req, "MINUTE", slack,
                    List.of(fromStopId, toStopId),
                    "Giờ đến sớm nhất có thể lập kế hoạch là " + earliestArr.atZone(VN_ZONE) + " (thiếu " + (-slack) + " phút)."
            ));
        }

        FeasibilityStatus status = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED : FeasibilityStatus.FEASIBLE;
        return new LegEvaluation(legId, seq, fromStopId, toStopId, fromPortId, toPortId,
                route.routeLegVersionId(), plannedDepartureAt, plannedArrivalAt,
                route.confirmedTravelMinutes(), route.planningBufferMinutes(),
                req, earliestArr, allocated, slack, status, List.copyOf(issues));
    }

    /**
     * HITX-02: Evaluate inserting candidate stop B between adjacent stops A and C,
     * passing ACTUAL port IDs (fromPortId -> candidatePortId -> toPortId) to evaluateLeg(),
     * evaluating B->C on its actual sailing date, and validating downstream shift impacts.
     */
    static List<InsertStopOption> evaluateInsertStop(
            UUID fromStopId,
            UUID fromPortId,
            Instant fromDepartureAt,
            UUID toStopId,
            UUID toPortId,
            Instant toArrivalAt,
            UUID candidatePortId,
            String candidatePointKind,
            String candidatePortStatus,
            String candidatePortCountry,
            String cruiseScopeCountry,
            int requestedStayMinutes,
            RouteSpec routeAB,
            RouteSpec routeBC,
            UUID cruiseShipId,
            UUID cruiseModelVersionId,
            Instant cruiseReturnAt,
            List<TimeRange> otherCommittedShipCruises,
            List<FeasibilityIssue> extraShiftImpacts
    ) {
        List<FeasibilityIssue> baseIssues = new ArrayList<>();
        if (!"ACTIVE".equals(candidatePortStatus)) {
            baseIssues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                    "CANDIDATE_STOP", candidatePortId, "status", candidatePortStatus, "ACTIVE", "STATUS", null,
                    List.of(fromStopId, toStopId), "Điểm dừng đã ngừng sử dụng, không thể chọn cho kế hoạch mới."));
        }
        if ("WAYPOINT".equals(candidatePointKind)) {
            baseIssues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                    "CANDIDATE_STOP", candidatePortId, "pointKind", candidatePointKind, "PORT|ANCHORAGE", "KIND", null,
                    List.of(fromStopId, toStopId), "Waypoint không phải điểm ghé dừng hoặc xuống bờ."));
        }
        if (cruiseScopeCountry != null && !cruiseScopeCountry.equals(candidatePortCountry)) {
            baseIssues.add(new FeasibilityIssue("PORT_SCOPE_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                    "CANDIDATE_STOP", candidatePortId, "countryCode", candidatePortCountry, cruiseScopeCountry, "COUNTRY", null,
                    List.of(fromStopId, toStopId), "Cảng ngoài phạm vi nội địa của chuyến (" + cruiseScopeCountry + ")."));
        }
        if (routeAB == null) {
            baseIssues.add(new FeasibilityIssue("ROUTE_NOT_CONFIRMED", IssueSeverity.BLOCKER, "SUBMIT",
                    "CANDIDATE_LEG_AB", null, "routeAB", null, "CONFIRMED_ROUTE", "ROUTE", null,
                    List.of(fromStopId), "Thiếu dữ liệu tuyến đã xác nhận cho chặng A→B."));
        }
        if (routeBC == null) {
            baseIssues.add(new FeasibilityIssue("ROUTE_NOT_CONFIRMED", IssueSeverity.BLOCKER, "SUBMIT",
                    "CANDIDATE_LEG_BC", null, "routeBC", null, "CONFIRMED_ROUTE", "ROUTE", null,
                    List.of(toStopId), "Thiếu dữ liệu tuyến đã xác nhận cho chặng B→C."));
        }
        if (!baseIssues.isEmpty()) {
            return List.of(new InsertStopOption(
                    InsertMode.KEEP_DOWNSTREAM_SCHEDULE, FeasibilityStatus.BLOCKED,
                    null, null, null, requestedStayMinutes, null, 0L, cruiseReturnAt, List.copyOf(baseIssues)
            ));
        }

        // HITX-02 Fix: Pass ACTUAL endpoints (fromPortId -> candidatePortId and candidatePortId -> toPortId)!
        Instant earliestArrB = fromDepartureAt.plusSeconds(routeAB.requiredSailingMinutes() * 60L);
        Instant latestDepB = toArrivalAt.minusSeconds(routeBC.requiredSailingMinutes() * 60L);
        LegEvaluation evalAB = evaluateLeg(null, 1, fromStopId, candidatePortId,
                fromPortId, candidatePortId,
                fromDepartureAt, earliestArrB, routeAB, cruiseShipId, cruiseModelVersionId);
        Instant depBForBC = earliestArrB.plusSeconds(requestedStayMinutes * 60L);
        LegEvaluation evalBC = evaluateLeg(null, 2, candidatePortId, toStopId,
                candidatePortId, toPortId,
                depBForBC, depBForBC.plusSeconds(routeBC.requiredSailingMinutes() * 60L),
                routeBC, cruiseShipId, cruiseModelVersionId);

        List<FeasibilityIssue> routeIssues = new ArrayList<>();
        evalAB.issues().stream().filter(i -> !"LEG_TIME_INSUFFICIENT".equals(i.code())).forEach(routeIssues::add);
        evalBC.issues().stream().filter(i -> !"LEG_TIME_INSUFFICIENT".equals(i.code())).forEach(routeIssues::add);

        long maxStay = Duration.between(earliestArrB, latestDepB).toMinutes();
        long remainingSlack = maxStay - requestedStayMinutes;

        // Option 1: KEEP_DOWNSTREAM_SCHEDULE
        List<FeasibilityIssue> keepIssues = new ArrayList<>(routeIssues);
        if (remainingSlack < 0) {
            keepIssues.add(new FeasibilityIssue(
                    "STOP_STAY_EXCEEDS_AVAILABLE_TIME", IssueSeverity.BLOCKER, "SUBMIT",
                    "CANDIDATE_STOP", null, "requestedStayMinutes",
                    requestedStayMinutes, Math.max(0L, maxStay), "MINUTE", remainingSlack,
                    List.of(toStopId),
                    "Giảm thời gian ghé xuống tối đa " + Math.max(0L, maxStay)
                            + " phút hoặc xem trước phương án dời lịch các điểm phía sau."
            ));
        }
        InsertStopOption keepOpt = new InsertStopOption(
                InsertMode.KEEP_DOWNSTREAM_SCHEDULE,
                keepIssues.isEmpty() ? FeasibilityStatus.FEASIBLE : FeasibilityStatus.BLOCKED,
                earliestArrB, latestDepB, maxStay, requestedStayMinutes, remainingSlack,
                0L, cruiseReturnAt, List.copyOf(keepIssues)
        );

        // Option 2: SHIFT_DOWNSTREAM_SCHEDULE (evaluated with ship schedule + downstream impacts!)
        long shiftMinutes = remainingSlack < 0 ? -remainingSlack : 0L;
        Instant shiftedReturn = cruiseReturnAt.plusSeconds(shiftMinutes * 60L);
        List<FeasibilityIssue> shiftIssues = new ArrayList<>(routeIssues);
        if (extraShiftImpacts != null) {
            shiftIssues.addAll(extraShiftImpacts);
        }
        if (shiftMinutes > 0 && otherCommittedShipCruises != null) {
            for (TimeRange other : otherCommittedShipCruises) {
                if (fromDepartureAt.isBefore(other.end()) && shiftedReturn.isAfter(other.start())) {
                    shiftIssues.add(new FeasibilityIssue(
                            "RESOURCE_TIME_CONFLICT", IssueSeverity.BLOCKER, "SUBMIT",
                            "SHIP_SCHEDULE", cruiseShipId, "returnAt",
                            shiftedReturn.toString(), other.start().toString(), "TIMESTAMP",
                            -Duration.between(other.start(), shiftedReturn).toMinutes(),
                            List.of(toStopId),
                            "Dời lịch phía sau thêm " + shiftMinutes + " phút sẽ trùng lịch tàu đã cam kết."
                    ));
                }
            }
        }
        FeasibilityStatus shiftStatus = shiftIssues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED
                : (shiftIssues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN)
                        ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);
        InsertStopOption shiftOpt = new InsertStopOption(
                InsertMode.SHIFT_DOWNSTREAM_SCHEDULE, shiftStatus,
                earliestArrB, latestDepB.plusSeconds(shiftMinutes * 60L),
                maxStay + shiftMinutes, requestedStayMinutes, 0L,
                shiftMinutes, shiftedReturn, List.copyOf(shiftIssues)
        );

        return List.of(keepOpt, shiftOpt);
    }

    /**
     * ITX-05 / ITX-06: Evaluate port stay and shore access window.
     */
    static ShoreWindowEvaluation evaluateShoreWindow(
            UUID stopId,
            Instant plannedArrivalAt,
            Instant earliestDisembarkAt,
            Instant allAboardDeadlineAt,
            Instant plannedDepartureAt,
            boolean shoreAccessApplicable
    ) {
        List<FeasibilityIssue> issues = new ArrayList<>();
        List<UUID> stopRef = stopId == null ? List.of() : List.of(stopId);
        long portStay = Duration.between(plannedArrivalAt, plannedDepartureAt).toMinutes();
        if (portStay < 0) {
            issues.add(new FeasibilityIssue("LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_PORT", stopId, "departureAt", portStay, 0, "MINUTE", portStay,
                    stopRef, "Giờ rời cảng không thể trước giờ đến cảng."));
        }
        if (!shoreAccessApplicable) {
            return new ShoreWindowEvaluation(stopId, plannedArrivalAt, null, null, plannedDepartureAt,
                    false, portStay, 0L, issues.isEmpty() ? FeasibilityStatus.FEASIBLE : FeasibilityStatus.BLOCKED,
                    List.copyOf(issues));
        }
        if (earliestDisembarkAt == null || allAboardDeadlineAt == null) {
            issues.add(new FeasibilityIssue("SHORE_WINDOW_UNKNOWN", IssueSeverity.UNKNOWN, "TOUR_ELIGIBILITY",
                    "CRUISE_PORT", stopId, "earliestDisembarkAt/allAboardDeadlineAt",
                    null, "CONFIRMED_SHORE_WINDOW", "MINUTE", null,
                    stopRef, "Chưa xác nhận mốc xuống bờ và hạn quay lại tàu (không dùng toàn bộ thời gian lưu cảng)."));
            return new ShoreWindowEvaluation(stopId, plannedArrivalAt, earliestDisembarkAt, allAboardDeadlineAt,
                    plannedDepartureAt, true, portStay, null, FeasibilityStatus.UNKNOWN, List.copyOf(issues));
        }
        if (earliestDisembarkAt.isBefore(plannedArrivalAt) || allAboardDeadlineAt.isAfter(plannedDepartureAt)
                || allAboardDeadlineAt.isBefore(earliestDisembarkAt)) {
            issues.add(new FeasibilityIssue("SHORE_WINDOW_INVALID", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_PORT", stopId, "shoreWindow",
                    earliestDisembarkAt + ".." + allAboardDeadlineAt,
                    plannedArrivalAt + ".." + plannedDepartureAt, "TIMESTAMP", null,
                    stopRef, "Vi phạm bất biến plannedArrival <= earliestDisembark <= allAboardDeadline <= plannedDeparture."));
            return new ShoreWindowEvaluation(stopId, plannedArrivalAt, earliestDisembarkAt, allAboardDeadlineAt,
                    plannedDepartureAt, true, portStay, null, FeasibilityStatus.BLOCKED, List.copyOf(issues));
        }
        long shoreAvail = Duration.between(earliestDisembarkAt, allAboardDeadlineAt).toMinutes();
        return new ShoreWindowEvaluation(stopId, plannedArrivalAt, earliestDisembarkAt, allAboardDeadlineAt,
                plannedDepartureAt, true, portStay, shoreAvail,
                issues.isEmpty() ? FeasibilityStatus.FEASIBLE : FeasibilityStatus.BLOCKED, List.copyOf(issues));
    }

    /**
     * HITX-05: Strict Supplier Availability evaluation.
     * - If supplierAvailabilityWindows is non-empty -> evaluate each window independently (never bridge!).
     * - Else if tripSpecificConfirmed == true -> confirmed for the stop's shore window.
     * - Else -> return FeasibilityStatus.UNKNOWN with SUPPLIER_AVAILABILITY_UNCONFIRMED (NEVER FEASIBLE!).
     */
    static TourEligibilityResult evaluateTourEligibility(
            UUID stopPortId,
            ShoreWindowEvaluation shoreWindow,
            TourTermsSpec terms,
            Instant proposedStartAt,
            Integer requestedHeadcount
    ) {
        List<FeasibilityIssue> issues = new ArrayList<>();
        if (!shoreWindow.shoreAccessApplicable()) {
            issues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                    "CRUISE_PORT", shoreWindow.stopId(), "shoreAccessApplicable", false, true, "BOOLEAN", null,
                    List.of(shoreWindow.stopId()), "Điểm dừng/điểm neo chưa có phương án tiếp cận bờ được xác nhận."));
            return new TourEligibilityResult(terms.offeringId(), FeasibilityStatus.BLOCKED,
                    null, null, null, proposedStartAt, null, null, List.copyOf(issues));
        }
        if (terms.destinationPortId() == null || !terms.destinationPortId().equals(stopPortId)) {
            issues.add(new FeasibilityIssue("TOUR_LOCATION_MISMATCH", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                    "OFFERING", terms.offeringId(), "destinationPortId",
                    terms.destinationPortId(), stopPortId, "UUID", null,
                    List.of(shoreWindow.stopId()), "Địa điểm tour không thuộc cùng cảng với điểm dừng của chuyến."));
        }
        if (shoreWindow.earliestDisembarkAt() == null || shoreWindow.allAboardDeadlineAt() == null
                || shoreWindow.status() != FeasibilityStatus.FEASIBLE) {
            issues.add(new FeasibilityIssue("SHORE_WINDOW_UNKNOWN", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                    "CRUISE_PORT", shoreWindow.stopId(), "shoreWindow",
                    null, "CONFIRMED_SHORE_WINDOW", "MINUTE", null,
                    List.of(shoreWindow.stopId()), "Chưa có khung giờ xuống bờ/quay lại tàu hợp lệ tại điểm dừng."));
            return new TourEligibilityResult(terms.offeringId(), FeasibilityStatus.BLOCKED,
                    null, null, null, proposedStartAt, null, null, List.copyOf(issues));
        }

        Integer requiredMinutes;
        if (terms.durationBasis() == DurationBasis.TOTAL_INCLUSIVE) {
            if (terms.totalDurationMinutes() == null || terms.totalDurationMinutes() <= 0) {
                issues.add(new FeasibilityIssue("TOUR_DURATION_MISSING", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                        "OFFERING", terms.offeringId(), "totalDurationMinutes", null, ">0", "MINUTE", null,
                        List.of(shoreWindow.stopId()), "Thiếu tổng thời lượng tour xác nhận từ nhà cung cấp."));
                return new TourEligibilityResult(terms.offeringId(), FeasibilityStatus.BLOCKED,
                        null, null, null, proposedStartAt, null, null, List.copyOf(issues));
            }
            requiredMinutes = terms.totalDurationMinutes() + terms.tourBufferMinutes();
        } else {
            if (terms.outboundTransferMinutes() == null || terms.activityDurationMinutes() == null
                    || terms.returnTransferMinutes() == null || terms.activityDurationMinutes() <= 0) {
                issues.add(new FeasibilityIssue("TOUR_DURATION_MISSING", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                        "OFFERING", terms.offeringId(), "outbound/activity/return", null, "COMPLETE_COMPONENTS", "MINUTE", null,
                        List.of(shoreWindow.stopId()), "Thiếu dữ liệu thời lượng đi/hoạt động/về của tour."));
                return new TourEligibilityResult(terms.offeringId(), FeasibilityStatus.BLOCKED,
                        null, null, null, proposedStartAt, null, null, List.copyOf(issues));
            }
            requiredMinutes = terms.outboundTransferMinutes()
                    + terms.activityDurationMinutes()
                    + terms.returnTransferMinutes()
                    + terms.tourBufferMinutes();
        }

        if (requestedHeadcount != null && terms.confirmedCapacity() != null && requestedHeadcount > terms.confirmedCapacity()) {
            issues.add(new FeasibilityIssue("CAPACITY_EXCEEDED", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                    "OFFERING", terms.offeringId(), "confirmedCapacity",
                    requestedHeadcount, terms.confirmedCapacity(), "PASSENGER",
                    (long) terms.confirmedCapacity() - requestedHeadcount,
                    List.of(shoreWindow.stopId()), "Số khách yêu cầu vượt sức chứa xác nhận của nhà cung cấp."));
        }

        // HITX-05 Fix: NEVER blindly fallback to full shore window when availability is missing & not trip-specific confirmed!
        boolean hasExplicitWindows = terms.supplierAvailabilityWindows() != null && !terms.supplierAvailabilityWindows().isEmpty();
        if (!hasExplicitWindows && !terms.tripSpecificConfirmed()) {
            issues.add(new FeasibilityIssue("SUPPLIER_AVAILABILITY_UNCONFIRMED", IssueSeverity.UNKNOWN, "TOUR_ELIGIBILITY",
                    "OFFERING", terms.offeringId(), "supplierAvailabilityWindows",
                    null, "CONFIRMED_AVAILABILITY_OR_TRIP_CONFIRMATION", "WINDOW", null,
                    List.of(shoreWindow.stopId()),
                    "Nhà cung cấp chưa xác nhận khung giờ phục vụ hoặc xác nhận theo chuyến (không mặc định sẵn sàng toàn bộ khung xuống bờ)."));
            FeasibilityStatus st = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                    ? FeasibilityStatus.BLOCKED : FeasibilityStatus.UNKNOWN;
            return new TourEligibilityResult(terms.offeringId(), st, requiredMinutes,
                    null, null, proposedStartAt, null, null, List.copyOf(issues));
        }

        List<TimeRange> supplierRanges = hasExplicitWindows
                ? terms.supplierAvailabilityWindows().stream().sorted(Comparator.comparing(TimeRange::start)).toList()
                : List.of(new TimeRange(shoreWindow.earliestDisembarkAt(), shoreWindow.allAboardDeadlineAt()));

        Instant bestEarliestStart = null;
        Instant bestLatestStart = null;
        long bestSlack = Long.MIN_VALUE;
        boolean proposedValid = false;

        for (TimeRange sr : supplierRanges) {
            Instant ws = shoreWindow.earliestDisembarkAt().isAfter(sr.start())
                    ? shoreWindow.earliestDisembarkAt() : sr.start();
            Instant we = shoreWindow.allAboardDeadlineAt().isBefore(sr.end())
                    ? shoreWindow.allAboardDeadlineAt() : sr.end();
            long avail = Duration.between(ws, we).toMinutes();
            long slack = avail - requiredMinutes;
            if (slack > bestSlack) {
                bestSlack = slack;
                bestEarliestStart = ws;
                bestLatestStart = we.minusSeconds(requiredMinutes * 60L);
            }
            if (proposedStartAt != null) {
                Instant proposedEnd = proposedStartAt.plusSeconds(requiredMinutes * 60L);
                if (!proposedStartAt.isBefore(ws) && !proposedEnd.isAfter(we)) {
                    proposedValid = true;
                }
            }
        }

        Instant plannedReturn = proposedStartAt == null ? null : proposedStartAt.plusSeconds(requiredMinutes * 60L);
        if (bestSlack < 0) {
            issues.add(new FeasibilityIssue("TOUR_RETURN_DEADLINE_EXCEEDED", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                    "OFFERING", terms.offeringId(), "requiredTourMinutes",
                    requiredMinutes, requiredMinutes + bestSlack, "MINUTE", bestSlack,
                    List.of(shoreWindow.stopId()),
                    "Quỹ thời gian khả dụng không đủ cho tour (thiếu " + (-bestSlack) + " phút)."));
        } else if (proposedStartAt != null && !proposedValid) {
            long overrun = bestLatestStart != null
                    ? Duration.between(bestLatestStart, proposedStartAt).toMinutes() : 0L;
            issues.add(new FeasibilityIssue("TOUR_RETURN_DEADLINE_EXCEEDED", IssueSeverity.BLOCKER, "TOUR_ELIGIBILITY",
                    "OFFERING", terms.offeringId(), "proposedStartAt",
                    proposedStartAt.toString(),
                    bestEarliestStart + ".." + bestLatestStart, "TIMESTAMP",
                    overrun > 0 ? -overrun : null,
                    List.of(shoreWindow.stopId()),
                    "Giờ bắt đầu đề xuất làm tour vượt quá khung phục vụ hoặc hạn quay lại tàu."));
        }

        FeasibilityStatus status = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED
                : (issues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN)
                        ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);
        return new TourEligibilityResult(terms.offeringId(), status, requiredMinutes,
                bestEarliestStart, bestLatestStart, proposedStartAt, plannedReturn,
                bestSlack == Long.MIN_VALUE ? null : bestSlack, List.copyOf(issues));
    }

    private ItineraryFeasibilityEngine() {}
}
