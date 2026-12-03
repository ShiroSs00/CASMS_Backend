package com.casms.servicepackage.service;

import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.ship.service.CruisePlanOperationsAccess;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

/** Record scope complements endpoint permissions; being staff alone never grants global access. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ServiceRequestScope {
    private final ServiceRequestRepository requests;
    private final CruisePlanOperationsAccess cruises;

    public List<ServiceRequest> list(CasmsPrincipal actor) {
        if (actor.hasRole(Role.ADMIN)) return requests.findAll();
        if (actor.hasRole(Role.ONBOARD_STAFF) && !actor.hasRole(Role.OPERATIONS_MANAGER))
            return requests.findAssignedWork(actor.getUserId());
        if (!actor.isStaff()) return requests.findByPassenger_User_UserId(actor.getUserId());
        var visible = cruises.visibleCruises();
        if (visible == null || visible.isEmpty()) return List.of();
        return requests.findByBooking_Cruise_CruiseIdIn(visible);
    }

    public ServiceRequest get(UUID id, CasmsPrincipal actor) {
        var request = requests.findById(id).orElseThrow(() -> new EntityNotFoundException("Service request not found: " + id));
        require(request, actor);
        return request;
    }

    public void require(ServiceRequest request, CasmsPrincipal actor) {
        if (actor.hasRole(Role.ADMIN)) return;
        if (actor.hasRole(Role.ONBOARD_STAFF) && !actor.hasRole(Role.OPERATIONS_MANAGER)) {
            if (!requests.isAssignedWork(request.getServiceRequestId(), actor.getUserId())) throw denied();
            return;
        }
        if (!actor.isStaff()) {
            if (request.getPassenger().getUser() == null
                    || !actor.getUserId().equals(request.getPassenger().getUser().getUserId())) throw denied();
            return;
        }
        if (request.getBooking() == null || request.getBooking().getCruise() == null) throw denied();
        requireCruise(request.getBooking().getCruise().getCruiseId(), actor);
    }

    public void requireCruise(UUID cruiseId, CasmsPrincipal actor) {
        if (actor.hasRole(Role.ADMIN)) return;
        if (!actor.isStaff()) throw denied();
        var visible = cruises.visibleCruises();
        if (visible == null || !visible.contains(cruiseId)) throw denied();
    }

    private static AccessDeniedException denied() {
        return new AccessDeniedException("Yêu cầu dịch vụ ngoài phạm vi công việc hoặc hành khách của bạn.");
    }
}
