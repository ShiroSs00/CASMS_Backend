package com.casms.coreiam;

import com.casms.coreiam.WeatherMonitoringService.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class WeatherMonitoringApi {
    private final WeatherMonitoringService service;

    WeatherMonitoringApi(WeatherMonitoringService service) {
        this.service = service;
    }

    @PostMapping("/ops/weather-monitoring/run")
    WeatherMonitoringRunResult runMonitoring(@AuthenticationPrincipal CorePrincipal actor) {
        return service.runMonitoringSweep(actor);
    }

    @GetMapping("/ops/weather-bulletins")
    List<WeatherBulletinView> listBulletins(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) String status) {
        return service.listOfficialBulletins(actor, status);
    }

    @PostMapping("/ops/weather-bulletins")
    @ResponseStatus(HttpStatus.CREATED)
    WeatherBulletinView createBulletin(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestBody WeatherBulletinCreate body) {
        return service.createOfficialBulletin(actor, body);
    }

    @PostMapping("/ops/weather-bulletins/{id}/retract")
    WeatherBulletinView retractBulletin(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody(required = false) WeatherBulletinRetract body) {
        return service.retractOfficialBulletin(actor, id, body);
    }

    @GetMapping("/ops/weather-alerts")
    WeatherAlertPage listAlerts(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) UUID cruiseId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.listOpsAlerts(actor, status, priority, cruiseId, from, to, page, size);
    }

    @GetMapping("/ops/weather-alerts/{id}/history")
    List<WeatherAlertHistoryItem> alertHistory(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id) {
        return service.listAlertHistory(actor, id);
    }

    @PostMapping("/ops/weather-alerts/{id}/acknowledge")
    WeatherAlertView acknowledgeAlert(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody(required = false) WeatherAlertAcknowledge body) {
        return service.acknowledgeAlert(actor, id, body);
    }

    @PostMapping("/ops/weather-alerts/{id}/review")
    WeatherAlertView reviewAlert(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody WeatherAlertReviewRequest body) {
        return service.reviewAlert(actor, id, body);
    }

    @PostMapping("/cruises/{id}/weather-reschedule-preview")
    WeatherReschedulePreviewResponse previewReschedule(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody WeatherReschedulePreviewRequest body) {
        return service.previewWeatherReschedule(actor, id, body);
    }
}
