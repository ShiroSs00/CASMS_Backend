package com.casms.coreiam;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Pure deterministic ITX domain engine for maritime leg travel feasibility,
 * stop insertion (KEEP & SHIFT downstream), shore window calculation,
 * shore tour eligibility (disjoint supplier windows + inclusive/component duration),
 * and resource/capacity conflict checks.
 *
 * Zero HTTP/JDBC dependency — shared identically by Preview, Draft Validation,
 * Submit, Approve, and Readiness gates.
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
            List<TimeRange> supplierAvailabilityWindows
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
     * ITX-02 / ITX-03: Evaluate a single sailing leg from A to B.
     * Exact boundary: slackMinutes == 0 -> FEASIBLE; slackMinutes == -1 -> BLOCKED.
     * Supports overnight crossings via Instant arithmetic (e.g. 23:30 + 150m = 02:00 next day).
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

        // Check directionality, status, ship/model applicability, and effective date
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
     * ITX-04: Evaluate inserting candidate stop B between A and C, returning both
     * KEEP_DOWNSTREAM_SCHEDULE and SHIFT_DOWNSTREAM_SCHEDULE options.
     */
    static List<InsertStopOption> evaluateInsertStop(
            UUID fromStopId,
            Instant fromDepartureAt,
            UUID toStopId,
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
            List<TimeRange> otherCommittedShipCruises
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

        // Validate route applicability on both A->B and B->C
        LegEvaluation evalAB = evaluateLeg(null, 1, fromStopId, candidatePortId, routeAB.originPortId(), routeAB.destinationPortId(),
                fromDepartureAt, fromDepartureAt.plusSeconds(routeAB.requiredSailingMinutes() * 60L), routeAB, cruiseShipId, cruiseModelVersionId);
        Instant earliestArrB = fromDepartureAt.plusSeconds(routeAB.requiredSailingMinutes() * 60L);
        Instant latestDepB = toArrivalAt.minusSeconds(routeBC.requiredSailingMinutes() * 60L);
        LegEvaluation evalBC = evaluateLeg(null, 2, candidatePortId, toStopId, routeBC.originPortId(), routeBC.destinationPortId(),
                earliestArrB.plusSeconds(requestedStayMinutes * 60L),
                earliestArrB.plusSeconds((requestedStayMinutes + routeBC.requiredSailingMinutes()) * 60L),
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

        // Option 2: SHIFT_DOWNSTREAM_SCHEDULE (only meaningful when keepOpt has negative slack)
        long shiftMinutes = remainingSlack < 0 ? -remainingSlack : 0L;
        Instant shiftedReturn = cruiseReturnAt.plusSeconds(shiftMinutes * 60L);
        List<FeasibilityIssue> shiftIssues = new ArrayList<>(routeIssues);
        if (shiftMinutes > 0 && otherCommittedShipCruises != null) {
            for (TimeRange other : otherCommittedShipCruises) {
                if (cruiseReturnAt.isBefore(other.end()) && shiftedReturn.isAfter(other.start())
                        || !shiftedReturn.isBefore(other.start()) && other.start().isAfter(fromDepartureAt)) {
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
        }
        InsertStopOption shiftOpt = new InsertStopOption(
                InsertMode.SHIFT_DOWNSTREAM_SCHEDULE,
                shiftIssues.isEmpty() ? FeasibilityStatus.FEASIBLE : FeasibilityStatus.BLOCKED,
                earliestArrB, latestDepB.plusSeconds(shiftMinutes * 60L),
                maxStay + shiftMinutes, requestedStayMinutes, 0L,
                shiftMinutes, shiftedReturn, List.copyOf(shiftIssues)
        );

        return List.of(keepOpt, shiftOpt);
    }

    /**
     * ITX-05 / ITX-06: Evaluate port stay and shore access window.
     * Never defaults port stay to shore window when disembark/all-aboard times are missing.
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
        long portStay = Duration.between(plannedArrivalAt, plannedDepartureAt).toMinutes();
        if (portStay < 0) {
            issues.add(new FeasibilityIssue("LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_PORT", stopId, "departureAt", portStay, 0, "MINUTE", portStay,
                    List.of(stopId), "Giờ rời cảng không thể trước giờ đến cảng."));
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
                    List.of(stopId), "Chưa xác nhận mốc xuống bờ và hạn quay lại tàu (không dùng toàn bộ thời gian lưu cảng)."));
            return new ShoreWindowEvaluation(stopId, plannedArrivalAt, earliestDisembarkAt, allAboardDeadlineAt,
                    plannedDepartureAt, true, portStay, null, FeasibilityStatus.UNKNOWN, List.copyOf(issues));
        }
        if (earliestDisembarkAt.isBefore(plannedArrivalAt) || allAboardDeadlineAt.isAfter(plannedDepartureAt)
                || allAboardDeadlineAt.isBefore(earliestDisembarkAt)) {
            issues.add(new FeasibilityIssue("SHORE_WINDOW_INVALID", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE_PORT", stopId, "shoreWindow",
                    earliestDisembarkAt + ".." + allAboardDeadlineAt,
                    plannedArrivalAt + ".." + plannedDepartureAt, "TIMESTAMP", null,
                    List.of(stopId), "Vi phạm bất biến plannedArrival <= earliestDisembark <= allAboardDeadline <= plannedDeparture."));
            return new ShoreWindowEvaluation(stopId, plannedArrivalAt, earliestDisembarkAt, allAboardDeadlineAt,
                    plannedDepartureAt, true, portStay, null, FeasibilityStatus.BLOCKED, List.copyOf(issues));
        }
        long shoreAvail = Duration.between(earliestDisembarkAt, allAboardDeadlineAt).toMinutes();
        return new ShoreWindowEvaluation(stopId, plannedArrivalAt, earliestDisembarkAt, allAboardDeadlineAt,
                plannedDepartureAt, true, portStay, shoreAvail,
                issues.isEmpty() ? FeasibilityStatus.FEASIBLE : FeasibilityStatus.BLOCKED, List.copyOf(issues));
    }

    /**
     * ITX-05 / ITX-07: Evaluate shore tour eligibility at a specific stop.
     * Supports TOTAL_INCLUSIVE vs COMPONENT_BASED (no double transfer counting),
     * disjoint supplier availability windows (never bridged), exact all-aboard boundary,
     * and capacity check.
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

        // Compute required tour duration without double-counting transfer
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

        // Evaluate each supplier availability window independently (never bridge disjoint windows!)
        List<TimeRange> supplierRanges = (terms.supplierAvailabilityWindows() == null || terms.supplierAvailabilityWindows().isEmpty())
                ? List.of(new TimeRange(shoreWindow.earliestDisembarkAt(), shoreWindow.allAboardDeadlineAt()))
                : terms.supplierAvailabilityWindows().stream()
                        .sorted(Comparator.comparing(TimeRange::start))
                        .toList();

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

        FeasibilityStatus status = issues.isEmpty() ? FeasibilityStatus.FEASIBLE : FeasibilityStatus.BLOCKED;
        return new TourEligibilityResult(terms.offeringId(), status, requiredMinutes,
                bestEarliestStart, bestLatestStart, proposedStartAt, plannedReturn,
                bestSlack == Long.MIN_VALUE ? null : bestSlack, List.copyOf(issues));
    }

    private static IssueSeverity BLOCKED_OR_BLOCKER() {
        return IssueSeverity.BLOCKER;
    }

    private ItineraryFeasibilityEngine() {}
}
