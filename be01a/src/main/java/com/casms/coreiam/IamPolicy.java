package com.casms.coreiam;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class IamPolicy {
    public void requireAdministration(CorePrincipal actor) {
        require(actor, HumanRole.ADMIN);
    }

    public void requireSupplierAdministration(CorePrincipal actor) {
        require(actor, HumanRole.ACTIVITY_SERVICE_MANAGER);
    }

    public void requireSupplierAggregate(CorePrincipal actor) {
        require(actor, HumanRole.ACTIVITY_SERVICE_MANAGER);
    }

    public void requireSupplierRead(CorePrincipal actor, UUID supplierId) {
        if (actor != null && actor.role() == HumanRole.ACTIVITY_SERVICE_MANAGER) {
            return;
        }
        requireSupplierWrite(actor, supplierId);
    }

    public void requireSupplierWrite(CorePrincipal actor, UUID supplierId) {
        require(actor, HumanRole.SUPPLIER);
        if (actor.supplierId() == null || !actor.supplierId().equals(supplierId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private void require(CorePrincipal actor, HumanRole allowed) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (actor.role() != allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
