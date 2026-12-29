package com.casms.coreiam;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import static com.casms.coreiam.TripOpsDtos.*;

@RestController
@RequestMapping("/api")
class TripOperationsApi {
    private static final String POS_HEADER = "X-Pos-Device-Token";

    private final TripOperationsService service;
    private final VoyagePortOperationsService portOps;

    TripOperationsApi(TripOperationsService service, VoyagePortOperationsService portOps) {
        this.service = service;
        this.portOps = portOps;
    }

    // --- BE06-A: Departure Readiness & Cruise Lifecycle ---
    @GetMapping("/cruises/{id}/departure-readiness")
    DepartureReadiness departureReadiness(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.departureReadiness(actor, id);
    }

    @PostMapping("/cruises/{id}/start")
    CruiseLifecycleView startCruise(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                    @RequestBody LifecycleCommand body) {
        return service.startCruise(actor, id, body);
    }

    @PostMapping("/cruises/{id}/complete")
    CruiseLifecycleView completeCruise(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                       @RequestBody LifecycleCommand body) {
        return service.completeCruise(actor, id, body);
    }

    // --- BE06-B: Passenger Check-in & Opaque QR ---
    @PostMapping("/cruises/{id}/passengers/{passengerId}/check-in")
    @ResponseStatus(HttpStatus.CREATED)
    CheckinView checkIn(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                        @PathVariable UUID passengerId, @RequestBody(required = false) CheckinRequest body) {
        return service.checkInPassenger(actor, id, passengerId, body);
    }

    @PostMapping("/bookings/{id}/passengers/{passengerId}/qr")
    @ResponseStatus(HttpStatus.CREATED)
    QrIssueResponse issueQr(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                            @PathVariable UUID passengerId) {
        return service.issuePassengerQr(actor, id, passengerId);
    }

    @PostMapping("/bookings/{id}/passengers/{passengerId}/qr/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revokeQr(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                  @PathVariable UUID passengerId) {
        service.revokePassengerQr(actor, id, passengerId);
    }

    // --- BE06-C: POS Device Credentials ---
    @PostMapping("/ships/{shipId}/pos-devices/{deviceId}/credentials")
    @ResponseStatus(HttpStatus.CREATED)
    DeviceCredentialResponse provisionDeviceCredential(@AuthenticationPrincipal CorePrincipal actor,
                                                       @PathVariable UUID shipId, @PathVariable UUID deviceId,
                                                       @RequestBody(required = false) DeviceCredentialRequest body) {
        return service.provisionDeviceCredential(actor, shipId, deviceId, body);
    }

    @PostMapping("/ships/{shipId}/pos-devices/{deviceId}/credentials/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revokeDeviceCredential(@AuthenticationPrincipal CorePrincipal actor,
                                @PathVariable UUID shipId, @PathVariable UUID deviceId) {
        service.revokeDeviceCredential(actor, shipId, deviceId);
    }

    // --- BE06-D: Onboard Service Usage & Reversal ---
    @PostMapping("/pos/service-usage")
    @ResponseStatus(HttpStatus.CREATED)
    ServiceUsageView recordServiceUsage(@RequestHeader(value = POS_HEADER, required = false) String deviceToken,
                                        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader,
                                        @RequestBody ServiceUsageRequest body) {
        return service.recordServiceUsage(deviceToken, authHeader, body);
    }

    @PostMapping("/pos/service-usage/{usageId}/reverse")
    @ResponseStatus(HttpStatus.CREATED)
    UsageReversalView reverseServiceUsage(@AuthenticationPrincipal CorePrincipal actor,
                                          @RequestHeader(value = POS_HEADER, required = false) String deviceToken,
                                          @PathVariable UUID usageId, @RequestBody UsageReversalRequest body) {
        return service.reverseServiceUsage(actor, deviceToken, usageId, body);
    }

    // --- BE06-E: Activity Attendance (ONBOARD & ONSHORE) ---
    @PostMapping("/cruises/{id}/attendance")
    @ResponseStatus(HttpStatus.CREATED)
    AttendanceView recordAttendance(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                    @RequestBody AttendanceRequest body) {
        return service.recordAttendance(actor, id, body);
    }

    // --- BE06-F: Offline Session & Batch Sync ---
    @PostMapping("/offline/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    OfflineSessionView createOfflineSession(@AuthenticationPrincipal CorePrincipal actor,
                                            @RequestHeader(value = POS_HEADER, required = false) String deviceToken,
                                            @RequestBody OfflineSessionRequest body) {
        return service.createOfflineSession(actor, deviceToken, body);
    }

    @PostMapping("/offline/sync-batch")
    OfflineSyncBatchResponse syncOfflineBatch(@AuthenticationPrincipal CorePrincipal actor,
                                              @RequestHeader(value = POS_HEADER, required = false) String deviceToken,
                                              @RequestBody OfflineSyncBatchRequest body) {
        return service.syncOfflineBatch(actor, deviceToken, body);
    }

    // --- BE06-G: Operational Actual Costs, Usage Metrics & BE07 Settlement Handoff ---
    @PutMapping("/cruises/{id}/costs/{costId}/actual")
    CruiseDtos.CruiseCostView updateActualCost(@AuthenticationPrincipal CorePrincipal actor,
                                               @PathVariable UUID id, @PathVariable UUID costId,
                                               @RequestBody ActualCostUpdateRequest body) {
        return service.updateActualCost(actor, id, costId, body);
    }

    @GetMapping("/cruises/{id}/usage-metrics")
    List<OfferingUsageMetric> usageMetrics(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.usageMetrics(actor, id);
    }

    @GetMapping("/cruises/{id}/settlement-handoff")
    CruiseSettlementHandoff settlementHandoff(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.settlementHandoff(actor, id);
    }

    // --- BE06-B / SC01-F: Actual Stop Events, 3-Layer Operational Timeline & Narrow Timing Incidents ---
    @PostMapping("/cruises/{id}/stops/{stopId}/actual-events")
    @ResponseStatus(HttpStatus.CREATED)
    ActualStopEventView recordActualStopEvent(@AuthenticationPrincipal CorePrincipal actor,
                                              @PathVariable UUID id, @PathVariable UUID stopId,
                                              @RequestBody ActualStopEventInput body) {
        return portOps.recordActualStopEvent(actor, id, stopId, body);
    }

    @GetMapping("/cruises/{id}/actual-itinerary")
    List<ActualStopEventView> actualItinerary(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.listActualStopEvents(actor, id);
    }

    @GetMapping("/cruises/{id}/operational-timeline")
    OperationalTimelineResponse operationalTimeline(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return portOps.getOperationalTimeline(actor, id);
    }

    @PostMapping("/cruises/{id}/timing-incidents")
    @ResponseStatus(HttpStatus.CREATED)
    TimingIncidentView createTimingIncident(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id,
                                            @RequestBody TimingIncidentCreateRequest body) {
        return portOps.createTimingIncident(actor, id, body);
    }

    @PatchMapping("/cruises/{id}/timing-incidents/{incidentId}")
    TimingIncidentView updateTimingIncident(@AuthenticationPrincipal CorePrincipal actor,
                                            @PathVariable UUID id, @PathVariable UUID incidentId,
                                            @RequestBody TimingIncidentPatchRequest body) {
        return portOps.updateTimingIncident(actor, id, incidentId, body);
    }

    @PostMapping("/cruises/{id}/operational-estimates/preview")
    OperationalEstimatePreviewResponse previewOperationalEstimate(@AuthenticationPrincipal CorePrincipal actor,
                                                                  @PathVariable UUID id,
                                                                  @RequestBody OperationalEstimatePreviewRequest body) {
        return portOps.previewOperationalEstimate(actor, id, body);
    }

    @PostMapping("/cruises/{id}/operational-estimates")
    OperationalTimelineResponse commitOperationalEstimate(@AuthenticationPrincipal CorePrincipal actor,
                                                          @PathVariable UUID id,
                                                          @RequestBody OperationalEstimateCommitRequest body) {
        return portOps.commitOperationalEstimate(actor, id, body);
    }

    @GetMapping("/ships/{shipId}/pos-devices/{deviceId}/offering-scope")
    PosDeviceOfferingScopeView getDeviceOfferingScope(@AuthenticationPrincipal CorePrincipal actor,
                                                      @PathVariable UUID shipId, @PathVariable UUID deviceId) {
        return service.getDeviceOfferingScope(actor, shipId, deviceId);
    }

    @PutMapping("/ships/{shipId}/pos-devices/{deviceId}/offering-scope")
    PosDeviceOfferingScopeView setDeviceOfferingScope(@AuthenticationPrincipal CorePrincipal actor,
                                                      @PathVariable UUID shipId, @PathVariable UUID deviceId,
                                                      @RequestBody PosDeviceOfferingScopeInput body) {
        return service.setDeviceOfferingScope(actor, shipId, deviceId, body);
    }
}
