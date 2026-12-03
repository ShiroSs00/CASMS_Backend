package com.casms.servicepackage.service;

import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ServiceRosterService {
    private final ServiceRequestScope scope;
    private final ServiceScheduleRepository schedules;
    private final ServiceRequestRepository requests;
    private final ServiceRequestService commands;

    @Transactional(readOnly = true)
    public Page<ServiceRequest> list(UUID cruiseId, UUID scheduleId, CasmsPrincipal actor, int page, int size) {
        requireSchedule(cruiseId, scheduleId, actor);
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Trang phải từ 0 và kích thước từ 1 đến 100.");
        return requests.findScheduleRoster(scheduleId,
                actor.hasRole(Role.ONBOARD_STAFF) && !actor.hasRole(Role.ADMIN)
                        && !actor.hasRole(Role.OPERATIONS_MANAGER) ? actor.getUserId() : null,
                PageRequest.of(page, size));
    }

    @Transactional
    public ServiceRequest noShow(UUID cruiseId, UUID scheduleId, UUID requestId, CasmsPrincipal actor) {
        requireSchedule(cruiseId, scheduleId, actor);
        var request = requests.lockById(requestId)
                .orElseThrow(() -> new EntityNotFoundException("Service request not found: " + requestId));
        scope.require(request, actor);
        if (request.getServiceSchedule() == null
                || !scheduleId.equals(request.getServiceSchedule().getServiceScheduleId())) throw denied();
        return commands.markNoShow(requestId, actor.getUserId());
    }

    private void requireSchedule(UUID cruiseId, UUID scheduleId, CasmsPrincipal actor) {
        scope.requireCruise(cruiseId, actor);
        var schedule = schedules.findById(scheduleId)
                .orElseThrow(() -> new EntityNotFoundException("Service schedule not found: " + scheduleId));
        if (schedule.getCruise() == null || !cruiseId.equals(schedule.getCruise().getCruiseId())) throw denied();
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Lượt đặt hoặc yêu cầu không thuộc chuyến đang xử lý.");
    }
}
